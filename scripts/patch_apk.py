from pathlib import Path
import re,xml.etree.ElementTree as ET
from release import VERSION_CODE,VERSION_NAME
from project import APK_WORK as ROOT

def once(path,old,new):
 s=path.read_text()
 if s.count(old)!=1:raise RuntimeError(f'Patch anchor mismatch: {path}, count={s.count(old)}')
 path.write_text(s.replace(old,new))
def method(path,signature,transform):
 s=path.read_text();start=s.index(signature);end=s.index('.end method',start)+len('.end method');body=s[start:end];updated=transform(body)
 if updated==body:raise RuntimeError(f'Unchanged patch method: {path}, {signature}')
 path.write_text(s[:start]+updated+s[end:])
def before_returns(body,code):
 if '\n    return-void' not in body:raise RuntimeError('Missing return instruction for hook')
 return body.replace('\n    return-void',code+'\n    return-void')
activity=ROOT/'smali/com/xy/launcher/MainActivity.smali'
for signature,hook in [('onCreate(Landroid/os/Bundle;)V','attach'),('onResume()V','resumed'),('onConfigurationChanged(Landroid/content/res/Configuration;)V','configured')]:
 method(activity,'.method public final '+signature,lambda body,h=hook:before_returns(body,'\n    invoke-static/range {p0 .. p0}, Lcom/xy/launcher/mode2/ModernDesktop;->'+h+'(Landroid/app/Activity;)V\n'))
for signature,hook in [('onStop()V','stopped'),('onDestroy()V','destroyed')]:
 method(activity,'.method public final '+signature,lambda body,h=hook:re.sub(r'(    \.locals \d+\n)',r'\1\n    invoke-static/range {p0 .. p0}, Lcom/xy/launcher/mode2/ModernDesktop;->'+h+'(Landroid/app/Activity;)V\n',body,count=1))
registry=ROOT/'smali/o/mu0.smali'
old='    sput-object v1, Lo/mu0;->ϓ:[[Ljava/lang/String;'
once(registry,old,'    invoke-static {v1}, Lcom/xy/launcher/mode2/Policy;->extendOptions([[Ljava/lang/String;)[[Ljava/lang/String;\n    move-result-object v1\n\n'+old)
# Clone-specific hooks take priority; other original map branches are unchanged.
method(ROOT/'smali/o/m10.smali','.method public onMapClick(Landroid/view/View;)V',lambda body:body.replace('    invoke-virtual {v0}, Lcom/xy/launcher/NavBarService;->ϭ()V','''    invoke-virtual {v0}, Lcom/xy/launcher/NavBarService;->ϭ()V
    invoke-static {v0}, Lcom/xy/launcher/mode2/MapBridge;->openClone(Landroid/content/Context;)Z
    move-result v1
    if-eqz v1, :mode2_original_map
    return-void
    :mode2_original_map''',1))
method(ROOT/'smali/com/xy/launcher/NavBarService.smali','.method public static Ͱ(Lcom/xy/launcher/NavBarService;Ljava/lang/String;Ljava/lang/String;Landroid/view/View;)V',lambda body:body.replace('    invoke-virtual {p0}, Lcom/xy/launcher/NavBarService;->ϭ()V','''    invoke-virtual {p0}, Lcom/xy/launcher/NavBarService;->ϭ()V
    invoke-static {p0, p1}, Lcom/xy/launcher/mode2/MapBridge;->navigateClone(Landroid/content/Context;Ljava/lang/String;)Z
    move-result v0
    if-eqz v0, :mode2_original_place
    return-void
    :mode2_original_place''',1))
# Android 14+ requires an export flag for the mixed SCREEN_ON/BYD wake filter.
# Keep the old external BYD signal semantics; system-only registrations stay untouched.
method(ROOT/'smali/com/xy/launcher/NavBarService.smali','.method public onServiceConnected()V',lambda body:body.replace('    invoke-virtual {p0, v0, v3}, Landroid/content/Context;->registerReceiver(Landroid/content/BroadcastReceiver;Landroid/content/IntentFilter;)Landroid/content/Intent;','    invoke-static {p0, v0, v3}, Lcom/xy/launcher/mode2/ReceiverCompat;->registerVehicleWake(Landroid/content/Context;Landroid/content/BroadcastReceiver;Landroid/content/IntentFilter;)Landroid/content/Intent;',1))
# Old PiP has separate map eligibility and process-preservation predicates.
# Keep them consistent so every newly admitted map is also exempt from force-stop.
for predicate in ['Δ','Ε']:
 method(ROOT/'smali/o/q60.smali','.method public static '+predicate+'(Ljava/lang/String;)Z',lambda body,p=predicate:(''' .method public static PREDICATE(Ljava/lang/String;)Z
    .locals 1
    invoke-static {p0}, Lcom/xy/launcher/mode2/Policy;->isMap(Ljava/lang/String;)Z
    move-result v0
    return v0
.end method'''.lstrip()).replace('PREDICATE',p))
# The existing async wallpaper loader tells the new module when its actual file list is ready.
old='    invoke-virtual {v10, v9}, Landroidx/viewpager2/widget/ViewPager2;->setAdapter(Lo/sb0;)V'
once(ROOT/'smali/o/ag.smali',old,old+'\n    invoke-static {v0}, Lcom/xy/launcher/mode2/ModernDesktop;->wallpaperReady(Landroid/content/Context;)V\n')
ns='http://schemas.android.com/apk/res/android';ET.register_namespace('android',ns)
manifest=ROOT/'AndroidManifest.xml';tree=ET.parse(manifest);root=tree.getroot()
# Launcher-query visibility for the explicit user-operated application picker; no new permission.
queries=ET.SubElement(root,'queries')
intent=ET.SubElement(queries,'intent');ET.SubElement(intent,'action',{f'{{{ns}}}name':'android.intent.action.MAIN'});ET.SubElement(intent,'category',{f'{{{ns}}}name':'android.intent.category.LAUNCHER'})
ET.SubElement(queries,'package',{f'{{{ns}}}name':'com.autonavi.amapautoclone'})
tree.write(manifest,encoding='utf-8',xml_declaration=True)
metadata=ROOT/'apktool.yml';s=metadata.read_text();s=re.sub(r'(?m)^  versionCode: 1$','  versionCode: '+str(VERSION_CODE),s);s=re.sub(r'(?m)^  versionName: 1\.0$','  versionName: '+VERSION_NAME,s);metadata.write_text(s)
print('Applied scoped hooks: lifecycle, mode picker, wallpaper readiness, original clone-map entries and PiP preservation')

# Delayed original navbar theme callbacks can outlive the removed root.
once(ROOT/'smali/o/mz.smali','    :goto_2\n    invoke-static {v7}','    :goto_2\n    iget-object v10, v1, Lcom/xy/launcher/NavBarService;->ͱ:Landroid/view/View;\n    if-eqz v10, :goto_a\n    invoke-static {v7}')
once(ROOT/'smali/o/mz.smali','    :goto_b\n    sget-object v1, Lcom/xy/launcher/NavBarService;->u1:Lcom/xy/launcher/NavBarService;','    :goto_b\n    iget-object v1, v0, Lo/mz;->Ͱ:Lcom/xy/launcher/NavBarService;\n    iget-object v7, v1, Lcom/xy/launcher/NavBarService;->ͱ:Landroid/view/View;\n    if-eqz v7, :cond_1c\n    sget-object v1, Lcom/xy/launcher/NavBarService;->u1:Lcom/xy/launcher/NavBarService;')

# Versioned UI resource overrides are part of the reproducible patch.
from project import RESOURCE_OVERRIDES
import shutil
for source in RESOURCE_OVERRIDES.rglob("*"):
 if source.is_file():
  target=ROOT/source.relative_to(RESOURCE_OVERRIDES);target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target)
