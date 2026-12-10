"""Verify the signed coexist artifact against its original, not just build logs."""
from pathlib import Path
import sys,zipfile,json,hashlib,xml.etree.ElementTree as ET,re
HERE=Path(__file__).resolve().parent
PROJECT=HERE.parents[1]
sys.path.insert(0,str(PROJECT/'scripts'))
from project import run,BT,JAVA_HOME,APKTOOL,BUILD,ANDROID,reset_generated
from patch import patch_native_paths,patch_smali,canonical_smali,PACKAGE,ROOT,OLD_PACKAGE,OLD_ROOT,AUTHORITIES,PERMISSION
NS='{http://schemas.android.com/apk/res/android}'
def digest(b):return hashlib.sha256(b).hexdigest()
def verify(apk):
 apk=Path(apk).resolve();out=apk.parent
 record=json.loads((out/'build-record.json').read_text())
 assert digest(apk.read_bytes())==record['apk_sha256']
 original=PROJECT/'inputs/maps/Auto_9.5.0.600013_release_signed.apk'
 assert digest(original.read_bytes())==record['official_sha256']
 with (out/'signature.txt').open('w') as log:run([BT/'apksigner','verify','--verbose','--print-certs',apk],stdout=log)
 assert '7398e8724d863102ed99c9d14e2625dc94d69bc3f79c5d5c1da0bda61fc4cad7' in (out/'signature.txt').read_text()
 run([BT/'zipalign','-c','-p','4',apk])
 with (out/'metadata.txt').open('w') as log:run([BT/'aapt2','dump','badging',apk],stdout=log)
 # Independently compile the added identity implementation; constants alone do
 # not establish that the actual APK retains its rejection branches.
 identity_classes=BUILD/'amap95-verify-classes';reset_generated(identity_classes)
 identity_dex=BUILD/'amap95-verify-dex';reset_generated(identity_dex)
 run([JAVA_HOME/'bin/javac','-source','8','-target','8','-Xlint:-options','-encoding','UTF-8','-cp',ANDROID,'-d',identity_classes,*sorted((HERE/'src').rglob('*.java'))])
 run([BT/'d8','--min-api','21','--lib',ANDROID,'--output',identity_dex,*sorted(identity_classes.rglob('*.class'))])
 protected=0
 with zipfile.ZipFile(original) as source,zipfile.ZipFile(apk) as target:
  assert target.testzip() is None
  assert len(target.namelist())==len(set(target.namelist()))
  assert target.read('classes2.dex')==(identity_dex/'classes.dex').read_bytes(),'Added identity DEX differs from verified source'
  for name in source.namelist():
   if not name.startswith(('assets/','lib/')):continue
   before=source.read(name);after=target.read(name);expected=before
   if name.startswith('lib/') and name.endswith('.so'):
    if before.startswith(b'\x7fELF'):expected,_=patch_native_paths(before)
    for encoding in ['utf-8','utf-16le']:
     for path in [OLD_ROOT,'/data/data/'+OLD_PACKAGE,'/Android/data/'+OLD_PACKAGE]:assert path.encode(encoding) not in after,(name,path,encoding)
   elif name=='assets/ProjConfig.json' or name in ['assets/res/HmiRes/broadcast_day.txt','assets/res/HmiRes/broadcast_night.txt','assets/res/HmiRes/broadcast_en_day.txt','assets/res/HmiRes/broadcast_en_night.txt']:expected=before.replace(OLD_ROOT.encode(),ROOT.encode()).replace(('/data/data/'+OLD_PACKAGE).encode(),('/data/data/'+PACKAGE).encode())
   assert after==expected,name
   protected+=1
 decoded=BUILD/'amap95-final-audit';reset_generated(decoded)
 run([JAVA_HOME/'bin/java','-jar',APKTOOL,'d','-f','--no-assets',apk,'-o',decoded])
 source=BUILD/'amap95-original'
 tree=ET.parse(decoded/'AndroidManifest.xml');manifest=tree.getroot()
 assert manifest.get('package')==PACKAGE
 application=manifest.find('application')
 assert application.get(NS+'name')==OLD_PACKAGE+'.app.MapApplicationProxy'
 providers=[p.get(NS+'authorities') for p in application.findall('provider')]
 assert len(providers)==4 and all(p.startswith(PACKAGE+'.') for p in providers),providers
 for service in application.findall('service'):
  if service.get(NS+'name')==OLD_PACKAGE+'.bootstrap.UpdateSevices':assert service.get(NS+'enabled')=='false'
 startup=next(p for p in application.findall('receiver') if p.get(NS+'name')==OLD_PACKAGE+'.controller.AutoStartupReceiver')
 assert startup.get(NS+'enabled')=='false'
 original_manifest=ET.parse(source/'AndroidManifest.xml').getroot()
 def permission_rows(m):
  return [(e.tag,tuple(sorted(e.attrib.items()))) for e in m if e.tag in ['uses-permission','permission','uses-feature','uses-sdk']]
 for e in original_manifest.iter():
  for key,value in list(e.attrib.items()):
   if value==PERMISSION:e.set(key,PACKAGE+'.permission.WRITE_CONTENTPROVIDER')
 assert permission_rows(manifest)==permission_rows(original_manifest),'Permissions/SDK/features changed'
 components=lambda app:[(e.tag,e.get(NS+'name')) for e in app if e.tag in ['activity','activity-alias','receiver','service','provider']]
 assert components(application)==components(original_manifest.find('application')),'Component classes changed'
 original_providers=original_manifest.find('application').findall('provider')
 for before,after in zip(original_providers,application.findall('provider')):
  expected={k:AUTHORITIES.get(v,v) for k,v in before.attrib.items()}
  assert after.attrib==expected,'Provider attributes changed beyond identity'
 def ids(root):return {(e.get('type'),e.get('name')):e.get('id') for e in ET.parse(root/'res/values/public.xml').getroot()}
 assert ids(source)==ids(decoded),'Original public resource IDs changed'
 old_classes={p.relative_to(source).as_posix() for p in source.glob('smali/**/*.smali')}
 new_classes={p.relative_to(decoded).as_posix() for p in decoded.glob('smali/**/*.smali')}
 assert old_classes==new_classes,'Original classes missing or renamed'
 changed=[]
 for relative in sorted(old_classes):
  before=(source/relative).read_text();expected=patch_smali(before,relative)
  if expected!=before:changed.append(relative)
  assert canonical_smali(expected)==canonical_smali((decoded/relative).read_text()),relative
 assert changed==sorted(record['changed_smali'])
 extra={p.relative_to(decoded/'smali_classes2').as_posix() for p in decoded.glob('smali_classes2/**/*.smali')}
 assert extra=={'com/carui/amapcompat/OwnIdentity.smali'},extra
 q3=(decoded/'smali/q3.smali').read_text()
 assert 'Lcom/carui/amapcompat/OwnIdentity;->verify' in q3
 assert 'Lcom/autonavi/common/tool/b;->O()V' in q3
 assert PACKAGE in q3
 identity=(decoded/'smali_classes2/com/carui/amapcompat/OwnIdentity.smali').read_text()
 assert PACKAGE in identity and '7398e8724d863102ed99c9d14e2625dc94d69bc3f79c5d5c1da0bda61fc4cad7' in identity
 assert not any(OLD_ROOT in p.read_text() for p in decoded.glob('smali*/**/*.smali'))
 result={'apk_sha256':record['apk_sha256'],'signature_alignment_crc':'PASS','added_identity_dex_recompiled':'PASS','protected_members_checked':protected,'original_class_bodies_checked':len(old_classes),'bounded_modified_classes':len(changed),'public_resource_ids_preserved':len(ids(source)),'provider_authorities':providers,'native_old_data_paths_remaining':0,'copy_boot_receiver':'DISABLED','runtime':'NOT_CHECKED'}
 (out/'verification.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
 print(json.dumps(result,ensure_ascii=False,indent=2))
if __name__=='__main__':verify(sys.argv[1])
