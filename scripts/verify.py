from pathlib import Path
import hashlib,json,zipfile,subprocess,os,re,xml.etree.ElementTree as ET
from release import OUTPUT,APK_NAME,VERSION_CODE,VERSION_NAME
from project import *
from artifact_checks import require_checks,original_classes_retained,expected_dex_members,changed_classes
root=BUILD
output=OUTPUT;apk=output/APK_NAME
original=ORIGINAL;bt=BT;env=ENV
require_baseline()
if digest(original)!=ORIGINAL_SHA:raise RuntimeError('Original input mismatch')
# Always decode the exact signed artifact. Never consume a previous manual decode.
verify=BUILD/'verify-apk';reset_generated(verify)
run([JAVA_HOME/'bin/java','-jar',APKTOOL,'d','-f',apk,'-o',verify])
results={}
with zipfile.ZipFile(original) as before,zipfile.ZipFile(apk) as after:
 results['zip_crc_ok']=after.testzip() is None
 protected=[n for n in before.namelist() if n.startswith(('assets/','lib/')) and not n.endswith('/')]
 changed=[n for n in protected if n not in after.namelist() or before.read(n)!=after.read(n)]
 results['original_assets_native_unchanged']=len(changed)==0;results['protected_file_count']=len(protected);results['changed_protected_files']=changed
 results['added_wallpapers']=[n for n in after.namelist() if n.startswith('assets/wallpaper/mode2-')]
 results['dex_members']=[n for n in after.namelist() if re.fullmatch(r'classes\d*\.dex',n)]
 results['expected_dex_members']=expected_dex_members(before.namelist(),after.namelist())
 results['sha256']=hashlib.sha256(apk.read_bytes()).hexdigest();results['original_sha256']=hashlib.sha256(original.read_bytes()).hexdigest()
 results['size_bytes']=apk.stat().st_size
 results['injected_dex_matches_build']=after.read('classes2.dex')==(root/'apk/classes2.dex').read_bytes()
signature=subprocess.run([str(bt/'apksigner'),'verify','--verbose','--print-certs',str(apk)],text=True,capture_output=True,env=env)
(output/'signature.txt').write_text(signature.stdout+signature.stderr)
# 严格比对签名证书完整 64 位 SHA-256 指纹：若本机已配置签名则仅校验该指定签名，未配置时回退默认发布指纹。
default_digest='7398e8724d863102ed99c9d14e2625dc94d69bc3f79c5d5c1da0bda61fc4cad7'
configured_signing=None
try:configured_signing=signing()
except RuntimeError:configured_signing=None
if configured_signing is not None:
 key,password,alias=configured_signing
 kt=subprocess.run([str(JAVA_HOME/'bin/keytool'),'-list','-v','-keystore',str(key),'-alias',alias,'-storepass:file',str(password)],text=True,capture_output=True,env=env)
 m=re.search(r'SHA256:\s*([0-9A-Fa-f:]+)',kt.stdout)
 parsed=m.group(1).replace(':','').lower() if m else ''
 expected_digest=parsed if len(parsed)==64 else ''
else:
 expected_digest=default_digest
actual_digests={m.group(1).lower() for m in re.finditer(r'certificate SHA-256 digest:\s*([0-9a-fA-F]{64})',signature.stdout)}
results['signature_verified']=signature.returncode==0 and bool(expected_digest) and actual_digests=={expected_digest}
align=subprocess.run([str(bt/'zipalign'),'-c','-p','4',str(apk)],capture_output=True,text=True);results['zipalign_verified']=align.returncode==0
badging=subprocess.check_output([str(bt/'aapt'),'dump','badging',str(apk)],text=True);(output/'apk-metadata.txt').write_text(badging)
results['package_version_ok']=f"name='com.xy.launcher' versionCode='{VERSION_CODE}' versionName='{VERSION_NAME}'" in badging
results['min_target_sdk_preserved']="sdkVersion:'24'" in badging and "targetSdkVersion:'34'" in badging
verify=BUILD/'verify-apk'
expected={'MainActivity.smali':['->attach(Landroid/app/Activity;)V','->resumed(Landroid/app/Activity;)V','->stopped(Landroid/app/Activity;)V','->destroyed(Landroid/app/Activity;)V','->configured(Landroid/app/Activity;)V','->dispatchTouch(Landroid/app/Activity;Landroid/view/MotionEvent;)Z'], 'NavBarService.smali':['->navigateClone(Landroid/content/Context;Ljava/lang/String;)Z','->navigateClone(Landroid/content/Context;Z)Z','->barsHidden()Z','->syncBarsIfHidden(Ljava/lang/Object;)V']}
results['roundtrip_lifecycle_hooks']=all(all(h in (verify/'smali/com/xy/launcher'/n).read_text() for h in hooks) for n,hooks in expected.items())
# 校验 o/ag.smali（壁纸合并、就绪回调与 offscreenPageLimit=-1）与 o/mu0.smali（ξ()V 离屏硬件层守卫）。
def smali_ops(text):return [line.strip() for line in text.splitlines() if line.strip() and not line.strip().startswith(('.','#'))]
ag_ops=smali_ops((verify/'smali/o/ag.smali').read_text())
ag_prepare_ok=any('Lcom/xy/launcher/mode2/ModernDesktop;->prepareWallpapers(Landroid/content/Context;Ljava/util/List;)V' in op for op in ag_ops)
ag_ready_ok=any('Lcom/xy/launcher/mode2/ModernDesktop;->wallpaperReady(Landroid/content/Context;)V' in op for op in ag_ops)
ag_offscreen_ok=any(ag_ops[i]=='const/4 v11, -0x1' and ag_ops[i+1]=='invoke-virtual {v10, v11}, Landroidx/viewpager2/widget/ViewPager2;->setOffscreenPageLimit(I)V' for i in range(len(ag_ops)-1))
mu0_text=(verify/'smali/o/mu0.smali').read_text()
mu0_sig='.method public final ξ()V'
mu0_start=mu0_text.find(mu0_sig)
mu0_ops=smali_ops(mu0_text[mu0_start:mu0_text.index('.end method',mu0_start)]) if mu0_start>=0 else []
mu0_branch=re.fullmatch(r'if-nez v0, (:\w+)',mu0_ops[3]) if len(mu0_ops)>5 else None
mu0_layer_guard_ok=(len(mu0_ops)>5 and mu0_ops[0]=='const/4 v0, 0x0' and 'Lcom/xy/launcher/mode2/LegacyPip;->allowed(Landroid/content/Context;)Z' in mu0_ops[1] and mu0_ops[2]=='move-result v0' and bool(mu0_branch) and mu0_ops[4]=='return-void' and mu0_ops[5]==mu0_branch[1])
results['roundtrip_perf_hooks_details']={'ag_prepare_wallpapers':ag_prepare_ok,'ag_wallpaper_ready':ag_ready_ok,'ag_offscreen_limit_minus_one':ag_offscreen_ok,'mu0_widget_layer_guard':mu0_layer_guard_ok}
results['roundtrip_perf_hooks']=all(results['roundtrip_perf_hooks_details'].values())
results['roundtrip_injected_classes']=all((verify/'smali_classes2/com/xy/launcher/mode2'/f'{name}.smali').exists() for name in ['ModernDesktop','DesktopTheme','DesktopDialogs','DesktopPager','AppHost','MediaCard','Wallpaper','Policy','SessionState','MapBridge','LegacyStyle','DesktopIcon','MapTheme','TyreCard','ReceiverCompat','CoreInput','CoreTouch','LyricTimeline','LegacyPip','LegacyTouch','DesktopTasks','ExternalLaunch'])
results['compile_only_stubs_excluded']=all(p.relative_to(verify/'smali_classes2').as_posix().startswith('com/xy/launcher/mode2/') for p in (verify/'smali_classes2').rglob('*.smali')) and not any(p.stem.endswith('Test') for p in (verify/'smali_classes2').rglob('*.smali'))
# All untouched original dex classes must decode to identical text. Resource IDs are preserved by Apktool.
allowed={'com/xy/launcher/MainActivity.smali','com/xy/launcher/NavBarService.smali','o/mu0.smali','o/m10.smali','o/q60.smali','o/ag.smali','o/mz.smali','o/s50.smali','o/z50.smali','o/m70.smali','o/s10.smali','o/d80.smali'}
# Compare against the patched build's smali; rewritten reference indexes can change only assembly, not class text.
results['all_original_classes_retained']=original_classes_retained(BASELINE/'smali',verify/'smali')
def normalized_smali(path):
 # Smali omits explicit default static field values on assembly; null/false/zero equal DEX defaults.
 text=re.sub(r'(?m)^(\.field [^\n]+) = (?:null|false|0x0L|0x0)$',r'\1',path.read_text())
 return text
baseline=BASELINE/'smali'
changed=changed_classes(baseline,verify/'smali',normalized_smali)
results['changed_original_classes']=changed
results['unrelated_original_classes_unchanged']=not (set(changed)-allowed)
# Limit the additional Core edit to this one touch method and the three reviewed hooks.
core_path='com/xy/launcher/CoreService.smali'
before_core=normalized_smali(baseline/core_path)
after_core=normalized_smali(verify/'smali'/core_path)
entry='    move-object/from16 v0, p0\n\n    invoke-static {v0}, Lcom/xy/launcher/mode2/CoreInput;->begin(Ljava/lang/String;)V\n\n'
restored=after_core.replace(entry,'',1).replace('Lcom/xy/launcher/mode2/CoreInput;->pilfer()V','Lcom/xy/launcher/CoreService;->α()V').replace('invoke-static {v3, v4, v5}, Lcom/xy/launcher/mode2/CoreInput;->inject(Ljava/lang/reflect/Method;Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;','invoke-virtual {v3, v4, v5}, Ljava/lang/reflect/Method;->invoke(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;')
# DEX array payloads require four-byte alignment after the inserted instructions.
restored=restored.replace('    :goto_7\n    return-void\n\n    nop\n','    :goto_7\n    return-void\n',1)
results['core_touch_patch_scoped']=restored==before_core and after_core.count(entry)==1 and after_core.count('CoreInput;->pilfer()V')==2 and after_core.count('CoreInput;->inject(')==1
results['unrelated_original_classes_unchanged']=not (set(changed)-(allowed|{core_path})) and results['core_touch_patch_scoped']
from legacy_hooks import verify_hooks
results['legacy_pip_hook_details']=verify_hooks(verify/'smali')
results['legacy_pip_ownership_guards']=all(results['legacy_pip_hook_details'].values())
results['original_adb_class_unchanged']=normalized_smali(baseline/'o/na.smali')==normalized_smali(verify/'smali/o/na.smali')
results['injected_no_phone_adb_address']=not any('192.168.0.131' in p.read_text() for p in (verify/'smali_classes2').rglob('*.smali'))

def public_ids(path):return {(e.attrib['type'],e.attrib['name']):e.attrib['id'] for e in ET.parse(path).getroot()}
before_ids=public_ids(BASELINE/'resources/res/values/public.xml');after_ids=public_ids(verify/'res/values/public.xml')
results['resource_id_count']=len(before_ids);results['resource_ids_preserved']=all(after_ids.get(k)==v for k,v in before_ids.items())
def permission_names(path):return {e.attrib.get('{http://schemas.android.com/apk/res/android}name') for e in ET.parse(path).getroot().findall('uses-permission')}
results['original_permissions_preserved']=permission_names(BASELINE/'resources/AndroidManifest.xml')==permission_names(verify/'AndroidManifest.xml')
usage='本软件目前免费使用，功能按个人及部分用户的使用场景实现，需要 adb 权限。不同车机上的效果可能不一致，请见谅。'
notice=(verify/'res/layout/dialog_usage_notice.xml').read_text()
settings=(verify/'res/layout/dialog_settings.xml').read_text()
promo=('公众号','喝杯咖啡','offical_account','ic_reward_qrcode','请作者')
results['usage_notice_plain']=usage in notice and not any(term in notice for term in promo)
results['about_plain']=usage in settings and not any(term in settings for term in promo)
output.joinpath('verification.json').write_text(json.dumps(results,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(results,ensure_ascii=False,indent=2))
checks=['legacy_pip_ownership_guards','expected_dex_members','injected_dex_matches_build','zip_crc_ok','original_assets_native_unchanged','signature_verified','zipalign_verified','package_version_ok','min_target_sdk_preserved','roundtrip_lifecycle_hooks','roundtrip_perf_hooks','roundtrip_injected_classes','compile_only_stubs_excluded','all_original_classes_retained','resource_ids_preserved','original_permissions_preserved','unrelated_original_classes_unchanged','original_adb_class_unchanged','injected_no_phone_adb_address','usage_notice_plain','about_plain']
require_checks(results,checks+['core_touch_patch_scoped'])

(verify/'verified.sha256').write_text(results['sha256']+'\n')
