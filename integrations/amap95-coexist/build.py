"""Build a separate, locally signed copy; never modify installed maps or original APK."""
from pathlib import Path
import sys,hashlib,shutil,zipfile,json,xml.etree.ElementTree as ET,re
HERE=Path(__file__).resolve().parent
PROJECT=HERE.parents[1]
sys.path.insert(0,str(PROJECT/'scripts'))
from project import JAVA_HOME,ANDROID,BT,APKTOOL,ENV,signing,run,reset_generated
from patch import OLD_PACKAGE,PACKAGE,OLD_ROOT,ROOT,patch_native_paths,patch_smali,AUTHORITIES,PERMISSION

INPUT=PROJECT/'inputs/maps/Auto_9.5.0.600013_release_signed.apk'
INPUT_SHA='f2855369c11b346756ff828fa453447c812563b0cda678fcc6a36326d385fa00'
BASE=PROJECT/'build/amap95-original'
TRIAL=sys.argv[1] if len(sys.argv)>1 else 'test1'
if not re.fullmatch(r'test[1-9][0-9]*',TRIAL):raise RuntimeError('Expected an explicit testN release')
WORK=PROJECT/('build/amap95-coexist-'+TRIAL)
OUT=PROJECT/('outputs/amap95-coexist/'+TRIAL)
NAME='高德地图-9.5.0.600013-独立共存-'+TRIAL+'.apk'
ANDROID_NS='{http://schemas.android.com/apk/res/android}'

def sha(data):return hashlib.sha256(data).hexdigest()
def build():
 key,password,alias=signing()
 if sha(INPUT.read_bytes())!=INPUT_SHA:raise RuntimeError('Wrong official input')
 if (OUT/NAME).exists():raise RuntimeError('Keep completed prototype; use a fresh release name')
 certificate=PROJECT/'build/amap95-cert.der';certificate.parent.mkdir(parents=True,exist_ok=True)
 run([JAVA_HOME/'bin/keytool','-exportcert','-keystore',key,'-alias',alias,'-storepass:file',password,'-file',certificate])
 if sha(certificate.read_bytes())!='7398e8724d863102ed99c9d14e2625dc94d69bc3f79c5d5c1da0bda61fc4cad7':raise RuntimeError('Wrong local signing certificate')
 # Derive every build from the hash-validated input, never trust a mutable decode.
 reset_generated(BASE)
 run([JAVA_HOME/'bin/java','-jar',APKTOOL,'d','-f','--no-assets',INPUT,'-o',BASE])
 if WORK.exists():reset_generated(WORK)
 OUT.mkdir(parents=True,exist_ok=True)
 shutil.copytree(BASE,WORK,ignore=shutil.ignore_patterns('assets','lib','original'),dirs_exist_ok=True)
 tree=ET.parse(WORK/'AndroidManifest.xml');manifest=tree.getroot();manifest.set('package',PACKAGE)
 application=manifest.find('application');application.set(ANDROID_NS+'label','高德地图 9.5 共存测试版')
 for element in manifest.iter():
  for attr,value in list(element.attrib.items()):
   if value in AUTHORITIES:element.set(attr,AUTHORITIES[value])
   elif value==PERMISSION:element.set(attr,PACKAGE+'.permission.WRITE_CONTENTPROVIDER')
  if element.tag=='receiver' and element.get(ANDROID_NS+'name')==OLD_PACKAGE+'.controller.AutoStartupReceiver':element.set(ANDROID_NS+'enabled','false')
  if element.tag=='service' and element.get(ANDROID_NS+'name')==OLD_PACKAGE+'.bootstrap.UpdateSevices':element.set(ANDROID_NS+'enabled','false')
 ET.register_namespace('android',ANDROID_NS[1:-1]);tree.write(WORK/'AndroidManifest.xml',encoding='utf-8',xml_declaration=True)
 changed=[]
 for path in WORK.glob('smali*/**/*.smali'):
  before=path.read_text();after=patch_smali(before,path.relative_to(WORK).as_posix())
  if after!=before:path.write_text(after);changed.append(path.relative_to(WORK).as_posix())
 paths=WORK/'res/xml/provider_paths.xml';paths.write_text(paths.read_text().replace(OLD_ROOT,ROOT))
 classes=PROJECT/'build/amap95-coexist-classes';reset_generated(classes)
 run([JAVA_HOME/'bin/javac','-source','8','-target','8','-Xlint:-options','-encoding','UTF-8','-cp',ANDROID,'-d',classes,*sorted((HERE/'src').rglob('*.java'))])
 dex=PROJECT/'build/amap95-coexist-dex';reset_generated(dex)
 run([BT/'d8','--min-api','21','--lib',ANDROID,'--output',dex,*sorted(classes.rglob('*.class'))])
 with zipfile.ZipFile(INPUT) as original:
  if 'classes2.dex' in original.namelist():raise RuntimeError('Unexpected extra original DEX')
 shutil.copy2(dex/'classes.dex',WORK/'classes2.dex')
 compiled=PROJECT/'build/amap95-coexist-compiled.apk'
 run([JAVA_HOME/'bin/java','-jar',APKTOOL,'b','-f',WORK,'-o',compiled])
 unsigned=PROJECT/'build/amap95-coexist-unsigned.apk';protected=[];native_changes=[]
 with zipfile.ZipFile(INPUT) as original,zipfile.ZipFile(compiled) as rebuilt,zipfile.ZipFile(unsigned,'w') as output:
  replacements={name:rebuilt.read(name) for name in rebuilt.namelist() if name=='AndroidManifest.xml' or name=='resources.arsc' or name.startswith('res/') or re.fullmatch(r'classes\d*\.dex',name)}
  for info in original.infolist():
   name=info.filename
   if name.startswith('META-INF/') and (name.endswith(('.RSA','.DSA','.EC','.SF')) or name=='META-INF/MANIFEST.MF'):continue
   data=original.read(name)
   if name.startswith('lib/') and name.endswith('.so'):
    if name in ['lib/arm64-v8a/libsgmain.so','lib/arm64-v8a/libsgmainso.version.so']:
     if OLD_ROOT.encode() in data or ('/data/data/'+OLD_PACKAGE).encode() in data:raise RuntimeError('Unexpected path in opaque plugin')
     patched,changes=data,[]
    else:patched,changes=patch_native_paths(data)
    if changes:native_changes.append({'path':name,'changes':changes,'before':sha(data),'after':sha(patched)})
    data=patched
   elif name=='assets/ProjConfig.json' or name in ['assets/res/HmiRes/broadcast_day.txt','assets/res/HmiRes/broadcast_night.txt','assets/res/HmiRes/broadcast_en_day.txt','assets/res/HmiRes/broadcast_en_night.txt']:data=data.replace(OLD_ROOT.encode(),ROOT.encode()).replace(('/data/data/'+OLD_PACKAGE).encode(),('/data/data/'+PACKAGE).encode())
   if name in replacements:data=replacements.pop(name)
   output.writestr(info,data)
   if name.startswith(('assets/','lib/')):protected.append({'path':name,'sha256':sha(data)})
  for name,data in replacements.items():output.writestr(name,data,compress_type=zipfile.ZIP_DEFLATED)
 aligned=PROJECT/'build/amap95-coexist-aligned.apk'
 run([BT/'zipalign','-f','-p','4',unsigned,aligned])
 apk=OUT/NAME
 run([BT/'apksigner','sign','--ks',key,'--ks-key-alias',alias,'--ks-pass','file:'+str(password),'--v1-signing-enabled','true','--v2-signing-enabled','true','--v3-signing-enabled','false','--out',apk,aligned])
 (OUT/'build-record.json').write_text(json.dumps({'official_sha256':INPUT_SHA,'package':PACKAGE,'external_root':ROOT,'apk_sha256':sha(apk.read_bytes()),'changed_smali':changed,'native_rodata_path_changes':native_changes,'protected_members':protected},ensure_ascii=False,indent=2)+'\n')
 print('Built:',apk,'SHA256',sha(apk.read_bytes()),'changed smali',len(changed),'native path files',len(native_changes))
if __name__=='__main__':build()
