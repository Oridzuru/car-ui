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
# 单点触摸入口守卫：封死壁纸左右滑复活后门，并在第 2 页双指命中虚拟屏时绕过原版 60dp 垂直劫持。
method(activity,'.method public final dispatchTouchEvent(Landroid/view/MotionEvent;)Z',lambda body:re.sub(r'(    \.locals \d+\n)',r'\1'+'''
    invoke-static/range {p0 .. p1}, Lcom/xy/launcher/mode2/ModernDesktop;->dispatchTouch(Landroid/app/Activity;Landroid/view/MotionEvent;)Z
    move-result v0
    if-eqz v0, :mode2_original_dispatch_touch
    return v0
    :mode2_original_dispatch_touch
''',body,count=1))
registry=ROOT/'smali/o/mu0.smali'
old='    sput-object v1, Lo/mu0;->ϓ:[[Ljava/lang/String;'
once(registry,old,'    invoke-static {v1}, Lcom/xy/launcher/mode2/Policy;->extendOptions([[Ljava/lang/String;)[[Ljava/lang/String;\n    move-result-object v1\n\n'+old)
# 原版小部件栏在第二桌面隐藏态下禁止开启 LAYER_TYPE_HARDWARE 离屏显存层；传 null 避免误置旧 PiP 激活标记。
method(registry,'.method public final ξ()V',lambda body:re.sub(r'(    \.locals \d+\n)',r'\1'+'''
    const/4 v0, 0x0
    invoke-static {v0}, Lcom/xy/launcher/mode2/LegacyPip;->allowed(Landroid/content/Context;)Z
    move-result v0
    if-nez v0, :mode2_widget_layer_allowed
    return-void
    :mode2_widget_layer_allowed
''',body,count=1))
# The original card reads this getter directly, independently of mode2's preferences.
# Use the shared persisted default; stored user selections remain authoritative.
method(registry,'.method public static Π(Landroid/content/Context;)Ljava/lang/String;',lambda body:''' .method public static Π(Landroid/content/Context;)Ljava/lang/String;
    .locals 1
    invoke-static {p0}, Lcom/xy/launcher/mode2/MapBridge;->selected(Landroid/content/Context;)Ljava/lang/String;
    move-result-object v0
    return-object v0
.end method'''.lstrip())
# Coexisting-map hooks take priority; other original map branches are unchanged.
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
# 方向盘快捷键（navi_home / navi_company）同步接入共存地图与车道导航，复用主屏所有权交接。
method(ROOT/'smali/com/xy/launcher/NavBarService.smali','.method public final onKeyEvent(Landroid/view/KeyEvent;)Z',lambda body:body.replace('    invoke-static/range {p0 .. p0}, Lo/mu0;->Π(Landroid/content/Context;)Ljava/lang/String;','''    move-object/from16 v2, p0
    invoke-static {v2, v0}, Lcom/xy/launcher/mode2/MapBridge;->navigateClone(Landroid/content/Context;Z)Z
    move-result v2
    if-eqz v2, :mode2_original_key_navi
    goto/16 :goto_f
    :mode2_original_key_navi
    invoke-static/range {p0 .. p0}, Lo/mu0;->Π(Landroid/content/Context;)Ljava/lang/String;''',1))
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
# Old PiP's component preference is independent of map_app_package. Seed only a
# missing component, then retain its existing validation and presentation flow.
method(ROOT/'smali/o/q60.smali','.method public final Φ()Ljava/lang/String;',lambda body:body.replace('    iget-object v0, p0, Lo/q60;->ˋ:Landroid/content/Context;','    iget-object v0, p0, Lo/q60;->ˋ:Landroid/content/Context;\n    invoke-static {v0}, Lcom/xy/launcher/mode2/MapBridge;->selected(Landroid/content/Context;)Ljava/lang/String;',1))
# The original touch listener has no fallback when byd.launcher.touch is absent.
# Wrap only its Surface listener; the wrapper pins each gesture to Binder or Core.
method(ROOT/'smali/o/q60.smali','.method public final ͼ()V',lambda body:body.replace('    invoke-virtual {v0, v1}, Landroid/view/View;->setOnTouchListener(Landroid/view/View$OnTouchListener;)V','''    invoke-static {p0, v1}, Lcom/xy/launcher/mode2/LegacyTouch;->wrap(Ljava/lang/Object;Landroid/view/View$OnTouchListener;)Landroid/view/View$OnTouchListener;
    move-result-object v1
    invoke-virtual {v0, v1}, Landroid/view/View;->setOnTouchListener(Landroid/view/View$OnTouchListener;)V''',1))
method(ROOT/'smali/o/q60.smali','.method public final Π()V',lambda body:re.sub(r'(    \.locals \d+\n)',r'\1\n    invoke-static {p0}, Lcom/xy/launcher/mode2/LegacyTouch;->release(Ljava/lang/Object;)V\n',body,count=1))
method(ROOT/'smali/o/q60.smali','.method public final ΰ(Z)V',lambda body:re.sub(r'(    \.locals \d+\n)',r'\1\n    if-eqz p1, :mode2_legacy_touch_show\n    invoke-static {p0}, Lcom/xy/launcher/mode2/LegacyTouch;->cancel(Ljava/lang/Object;)V\n    :mode2_legacy_touch_show\n',body,count=1))
# 原版壁纸加载器构造 Adapter 前合并内置精选壁纸，直接将 offscreenPageLimit 压为 -1 避免冷启多解 2 张废壁纸，并在 setAdapter 后通知 mode2。
old_rs0='    new-instance v9, Lo/rs0;'
once(ROOT/'smali/o/ag.smali',old_rs0,'    invoke-static {v0, v1}, Lcom/xy/launcher/mode2/ModernDesktop;->prepareWallpapers(Landroid/content/Context;Ljava/util/List;)V\n\n'+old_rs0)
old='    invoke-virtual {v10, v9}, Landroidx/viewpager2/widget/ViewPager2;->setAdapter(Lo/sb0;)V'
once(ROOT/'smali/o/ag.smali',old,old+'\n    invoke-static {v0}, Lcom/xy/launcher/mode2/ModernDesktop;->wallpaperReady(Landroid/content/Context;)V\n')
old_offscreen='    invoke-virtual {v10, v5}, Landroidx/viewpager2/widget/ViewPager2;->setOffscreenPageLimit(I)V'
once(ROOT/'smali/o/ag.smali',old_offscreen,'    const/4 v11, -0x1\n    invoke-virtual {v10, v11}, Landroidx/viewpager2/widget/ViewPager2;->setOffscreenPageLimit(I)V')
ns='http://schemas.android.com/apk/res/android';ET.register_namespace('android',ns)
manifest=ROOT/'AndroidManifest.xml';tree=ET.parse(manifest);root=tree.getroot()
# Launcher-query visibility for the explicit user-operated application picker; no new permission.
queries=ET.SubElement(root,'queries')
intent=ET.SubElement(queries,'intent');ET.SubElement(intent,'action',{f'{{{ns}}}name':'android.intent.action.MAIN'});ET.SubElement(intent,'category',{f'{{{ns}}}name':'android.intent.category.LAUNCHER'})
ET.SubElement(queries,'package',{f'{{{ns}}}name':'com.autonavi.amapautoclone'})
ET.SubElement(queries,'package',{f'{{{ns}}}name':'com.autonavi.laneguide'})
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

# Original PiP must yield presentation ownership to mode two/fullscreen handoffs.
# Keep original settings and all original branches when the gate allows legacy mode.
def pip_guard(body,load,boolean=False):
 code='\n'+load+'\n    invoke-static {v0}, Lcom/xy/launcher/mode2/LegacyPip;->allowed(Landroid/content/Context;)Z\n    move-result v0\n    if-nez v0, :mode2_legacy_allowed\n    '+('return v0' if boolean else 'return-void')+'\n    :mode2_legacy_allowed\n'
 return re.sub(r'(    \.locals \d+\n)',lambda m:m[1]+code,body,count=1)
service=ROOT/'smali/com/xy/launcher/NavBarService.smali'
method(service,'.method public final S0()V',lambda body:pip_guard(body,'    move-object/from16 v0, p0'))
method(service,'.method public final ϩ(Ljava/lang/String;)Z',lambda body:pip_guard(body,'    move-object/from16 v0, p0',True))
for signature in ['Κ(ILjava/lang/String;Ljava/lang/String;Z)V','Ο()V']:
 method(ROOT/'smali/o/q60.smali','.method public final '+signature,lambda body:pip_guard(body,'    iget-object v0, p0, Lo/q60;->ˋ:Landroid/content/Context;'))
worker=ROOT/'smali/o/s50.smali'
method(worker,'.method public final run()V',lambda body:pip_guard(body,'    iget-object v0, p0, Lo/s50;->ˏ:Lo/q60;\n    iget-object v0, v0, Lo/q60;->ˋ:Landroid/content/Context;').replace('Lo/na;->execAdbCmd','Lcom/xy/launcher/mode2/LegacyPip;->execAdbCmd').replace('invoke-virtual {v2, v8}, Lo/q60;->Ή(I)V','invoke-static {v2, v8}, Lcom/xy/launcher/mode2/LegacyPip;->focus(Ljava/lang/Object;I)V'))
# A cold legacy launch may already have queued its home fallback before suspension.
once(ROOT/'smali/o/z50.smali','    :cond_13\n    new-instance v1, Landroid/content/Intent;', '''    :cond_13
    iget-object v1, v0, Lo/q60;->ˋ:Landroid/content/Context;
    invoke-static {v1}, Lcom/xy/launcher/mode2/LegacyPip;->allowed(Landroid/content/Context;)Z
    move-result v1
    if-nez v1, :mode2_legacy_home_allowed
    return-void
    :mode2_legacy_home_allowed
    new-instance v1, Landroid/content/Intent;''')
# Task controls resolve alternative HOME apps without changing defaults or adding permissions.
tree=ET.parse(manifest);root=tree.getroot();queries=root.find('queries')
intent=ET.SubElement(queries,'intent');ET.SubElement(intent,'action',{f'{{{ns}}}name':'android.intent.action.MAIN'});ET.SubElement(intent,'category',{f'{{{ns}}}name':'android.intent.category.HOME'})
tree.write(manifest,encoding='utf-8',xml_declaration=True)

# Guard delayed show and recovery callbacks at execution, before restoring old visibility.
method(service,'.method public final S0()V',lambda body:body.replace('    invoke-direct {v1, p0, v2, v0}, Lo/a4;-><init>(Ljava/lang/Object;ILjava/lang/Object;)V','    invoke-direct {v1, p0, v2, v0}, Lo/a4;-><init>(Ljava/lang/Object;ILjava/lang/Object;)V\n    invoke-static {p0, v1}, Lcom/xy/launcher/mode2/LegacyPip;->guard(Ljava/lang/Object;Ljava/lang/Runnable;)Ljava/lang/Runnable;\n    move-result-object v1').replace('    invoke-virtual {v1}, Lo/a4;->run()V','    invoke-interface {v1}, Ljava/lang/Runnable;->run()V'))
method(ROOT/'smali/o/z50.smali','.method public final run()V',lambda body:re.sub(r'(    \.locals \d+\n)',r'\1'+"""
    iget-object v0, p0, Lo/z50;->Ͱ:Lo/q60;
    iget-object v0, v0, Lo/q60;->ˋ:Landroid/content/Context;
    iget v1, p0, Lo/z50;->ˏ:I
    invoke-static {v0, v1}, Lcom/xy/launcher/mode2/LegacyPip;->callbackAllowed(Landroid/content/Context;I)Z
    move-result v0
    if-nez v0, :mode2_legacy_callback_allowed
    return-void
    :mode2_legacy_callback_allowed
""",body,count=1))

# 用户自启动回桌面位于常驻服务线程，退出/最小化或全屏期间拦截回拉，同时保留普通自启动。
method(ROOT/'smali/o/m70.smali','.method public final run()V',lambda body:re.sub(r'(    \.locals \d+\n)',r'\1'+"""
    iget v0, p0, Lo/m70;->ˏ:I
    iget-object v1, p0, Lo/m70;->Ͱ:Landroid/content/Context;
    invoke-static {v1, v0}, Lcom/xy/launcher/mode2/LegacyPip;->homeCallbackAllowed(Landroid/content/Context;I)Z
    move-result v0
    if-nez v0, :mode2_legacy_autostart_allowed
    return-void
    :mode2_legacy_autostart_allowed
""",body,count=1))
# BootReceiver 经 o/c7->o/d80 调度的 0/700/2000/5000ms 拉起 MainActivity 分支（仅 ˏ==3）加同源门禁。
once(ROOT/'smali/o/d80.smali','    :goto_1\n    iget-object v0, p0, Lo/d80;->Ͱ:Ljava/lang/Object;\n\n    .line 85\n    .line 86\n    check-cast v0, Landroid/content/Context;','''    :goto_1
    iget-object v0, p0, Lo/d80;->Ͱ:Ljava/lang/Object;

    .line 85
    .line 86
    check-cast v0, Landroid/content/Context;
    invoke-static {v0}, Lcom/xy/launcher/mode2/LegacyPip;->bootHomeAllowed(Landroid/content/Context;)Z
    move-result v1
    if-nez v1, :mode2_legacy_boot_home_allowed
    return-void
    :mode2_legacy_boot_home_allowed''')
# 退出智UI期间临时隐藏底栏、顶栏及顶部 50dp 触摸拦截条，不修改原版持久化偏好；重进智UI时恢复。
method(service,'.method public final N()V',lambda body:before_returns(body,'''
    invoke-static {}, Lcom/xy/launcher/mode2/LegacyPip;->barsHidden()Z
    move-result v0
    if-eqz v0, :mode2_bars_visible
    const/4 v0, 0x1
    iput-boolean v0, p0, Lcom/xy/launcher/NavBarService;->j:Z
    iput-boolean v0, p0, Lcom/xy/launcher/NavBarService;->k:Z
    :mode2_bars_visible'''))
def bars_guard(body):
 code='''
    invoke-static {}, Lcom/xy/launcher/mode2/LegacyPip;->barsHidden()Z
    move-result v0
    if-eqz v0, :mode2_bars_allowed
    return-void
    :mode2_bars_allowed
'''
 return re.sub(r'(    \.locals \d+\n)',lambda m:m[1]+code,body,count=1)
for signature in ['Ξ(ZZ)V','ͳ()V','Π()V','Ύ()V','Ϗ()V','Β()V']:
 method(service,'.method public final '+signature,bars_guard)
# 旋转屏/看门狗重建底栏(T0)与关闭底栏编辑器(φ)返回前统一收口隐藏，防止退出智UI后悬浮栏复活。
for signature in ['T0()V','φ()V']:
 method(service,'.method public final '+signature,lambda body:before_returns(body,'\n    invoke-static/range {p0 .. p0}, Lcom/xy/launcher/mode2/LegacyPip;->syncBarsIfHidden(Ljava/lang/Object;)V'))

# PiP close must still remove/release its old window; gate only its HOME side effects.
method(ROOT/'smali/o/q60.smali','.method public final Α()V',lambda body:body.replace('invoke-virtual {v4, v3}, Landroid/content/Context;->startActivity(Landroid/content/Intent;)V','invoke-static {v4, v3}, Lcom/xy/launcher/mode2/LegacyPip;->closeHome(Landroid/content/Context;Landroid/content/Intent;)V'))
method(ROOT/'smali/o/s10.smali','.method public final run()V',lambda body:re.sub(r'(    \.locals \d+\n)',r'\1'+"""
    iget-object v0, p0, Lo/s10;->Ͱ:Lo/q00;
    iget-object v0, v0, Lo/q00;->Ͱ:Lcom/xy/launcher/NavBarService;
    iget v1, p0, Lo/s10;->ˏ:I
    invoke-static {v0, v1}, Lcom/xy/launcher/mode2/LegacyPip;->cleanupCallbackAllowed(Landroid/content/Context;I)Z
    move-result v0
    if-nez v0, :mode2_legacy_cleanup_allowed
    return-void
    :mode2_legacy_cleanup_allowed
""",body,count=1))

# Observe actual Core injection rather than treating a successful socket write as a click.
core=ROOT/'smali/com/xy/launcher/CoreService.smali'
def core_touch_diagnostics(body):
 body=body.replace('    .locals 24\n','    .locals 24\n\n    move-object/from16 v0, p0\n    invoke-static {v0}, Lcom/xy/launcher/mode2/CoreInput;->begin(Ljava/lang/String;)V\n',1)
 old='    invoke-virtual {v3, v4, v5}, Ljava/lang/reflect/Method;->invoke(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;'
 assert body.count(old)==1
 return body.replace(old,'    invoke-static {v3, v4, v5}, Lcom/xy/launcher/mode2/CoreInput;->inject(Ljava/lang/reflect/Method;Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;',1).replace('Lcom/xy/launcher/CoreService;->α()V','Lcom/xy/launcher/mode2/CoreInput;->pilfer()V')
method(core,'.method public static ˏ(Ljava/lang/String;)V',core_touch_diagnostics)
