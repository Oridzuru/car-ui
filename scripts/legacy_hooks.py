"""Exercise the shipped smali ownership gates before allowing original side effects."""
from pathlib import Path
import re

def method_text(path,signature):
 text=path.read_text();start=text.index(signature);return text[start:text.index('.end method',start)]
def touch_hooks(smali):
 def code(signature):return [line.strip() for line in method_text(smali/'o/q60.smali',signature).splitlines() if line.strip() and not line.strip().startswith(('.','#'))]
 touch=code('.method public final ͼ()V');release=code('.method public final Π()V');hide=code('.method public final ΰ(Z)V')
 wrap=[i for i,line in enumerate(touch) if 'LegacyTouch;->wrap(' in line]
 touch_ok=len(wrap)==1 and touch[wrap[0]+1:wrap[0]+3]==['move-result-object v1','invoke-virtual {v0, v1}, Landroid/view/View;->setOnTouchListener(Landroid/view/View$OnTouchListener;)V']
 releases=[i for i,line in enumerate(release) if 'LegacyTouch;->release(' in line]
 display_releases=[i for i,line in enumerate(release) if 'Landroid/hardware/display/VirtualDisplay;->release(' in line]
 # Apktool renames labels and inserts debug directives on the signed round trip.
 branch=re.fullmatch(r'if-eqz p1, (:\w+)',hide[0]) if hide else None
 hide_ok=bool(branch) and len(hide)>2 and 'LegacyTouch;->cancel(Ljava/lang/Object;)V' in hide[1] and hide[2]==branch[1]
 return {'old_pip_surface_touch_wrapped':touch_ok,'old_pip_release_cancels_touch_before_display':len(releases)==1 and bool(display_releases) and releases[0]<display_releases[0],'old_pip_hide_cancels_touch':hide_ok}
def execute_gate(body,allowed,expected_policy=None):
 code=[line.strip() for line in body.splitlines() if line.strip() and not line.strip().startswith(('.','#'))]
 labels={line:i for i,line in enumerate(code) if line.startswith(':')}
 regs={'p0':object()};last=None;pc=0
 for _ in range(30):
  line=code[pc];pc+=1
  if line.startswith(':mode2_legacy_'):return 'original'
  if line.startswith('move-object/from16 '):a,b=line.split(' ',1)[1].split(', ');regs[a]=regs[b]
  elif line.startswith(('iget-object ','iget ')):regs[line.split(' ',1)[1].split(',')[0]]=object()
  elif line.startswith('invoke-static '):
   policies=[expected_policy] if expected_policy else ['allowed','callbackAllowed','homeCallbackAllowed','cleanupCallbackAllowed']
   if not any('LegacyPip;->'+name+'(' in line for name in policies):raise RuntimeError('Unexpected ownership policy')
   last=allowed
  elif line.startswith('move-result '):regs[line.split(' ',1)[1]]=last
  elif line.startswith('if-nez '):
   register,label=line.split(' ',1)[1].split(', ')
   if regs[register]:
    if labels[label]!=pc+1 or not code[pc].startswith('return'):raise RuntimeError('Guard jumps before cleanup/return')
    return 'original'
  elif line=='return-void' or line.startswith('return '):return 'blocked'
  else:raise RuntimeError('Original side effect reached before gate: '+line)
 raise RuntimeError('Guard did not terminate')

def boot_home_hook(smali):
 body=method_text(smali/'o/d80.smali','.method public final run()V')
 code=[line.strip() for line in body.splitlines() if line.strip() and not line.strip().startswith(('.','#'))]
 ctx_checks=[i for i,line in enumerate(code) if line=='check-cast v0, Landroid/content/Context;']
 if len(ctx_checks)!=1:return False
 idx=ctx_checks[0]+1
 if idx+4>=len(code):return False
 branch=re.fullmatch(r'if-nez v1, (:\w+)',code[idx+2])
 return ('LegacyPip;->bootHomeAllowed(Landroid/content/Context;)Z' in code[idx]
  and code[idx+1]=='move-result v1'
  and bool(branch)
  and code[idx+3]=='return-void'
  and code[idx+4]==branch[1])

def bar_hide_hooks(smali):
 nav=smali/'com/xy/launcher/NavBarService.smali'
 load=method_text(nav,'.method public final N()V')
 n_ok=('LegacyPip;->barsHidden()Z' in load
  and 'iput-boolean v0, p0, Lcom/xy/launcher/NavBarService;->j:Z' in load
  and 'iput-boolean v0, p0, Lcom/xy/launcher/NavBarService;->k:Z' in load)
 checks={'nav_bars_pref_override':n_ok}
 for sig in ['Ξ(ZZ)V','ͳ()V','Π()V','Ύ()V','Ϗ()V','Β()V']:
  body=method_text(nav,'.method public final '+sig)
  code=[line.strip() for line in body.splitlines() if line.strip() and not line.strip().startswith(('.','#'))]
  branch=re.fullmatch(r'if-eqz v0, (:\w+)',code[2]) if len(code)>4 else None
  checks['nav_bars_guard_'+sig]=(len(code)>4
   and 'LegacyPip;->barsHidden()Z' in code[0]
   and code[1]=='move-result v0'
   and bool(branch)
   and code[3]=='return-void'
   and code[4]==branch[1])
 for sig in ['T0()V','φ()V']:
  body=method_text(nav,'.method public final '+sig)
  code=[line.strip() for line in body.splitlines() if line.strip() and not line.strip().startswith(('.','#'))]
  returns=[i for i,line in enumerate(code) if line=='return-void']
  checks['nav_bars_sync_'+sig]=bool(returns) and all(i>0 and 'LegacyPip;->syncBarsIfHidden(Ljava/lang/Object;)V' in code[i-1] for i in returns)
 return checks

def key_navi_hook(smali):
 body=method_text(smali/'com/xy/launcher/NavBarService.smali','.method public final onKeyEvent(Landroid/view/KeyEvent;)Z')
 code=[line.strip() for line in body.splitlines() if line.strip() and not line.strip().startswith(('.','#'))]
 hits=[i for i,line in enumerate(code) if 'MapBridge;->navigateClone(Landroid/content/Context;Z)Z' in line]
 if len(hits)!=1:return False
 i=hits[0]
 return (i>=1 and i+5<len(code)
  and code[i-1]=='move-object/from16 v2, p0'
  and code[i+1]=='move-result v2'
  and bool(re.fullmatch(r'if-eqz v2, :\w+',code[i+2]))
  and code[i+3].startswith('goto')
  and 'Lo/mu0;->Π(Landroid/content/Context;)Ljava/lang/String;' in code[i+5])

def verify_hooks(smali):
 locations=[('com/xy/launcher/NavBarService.smali','.method public final S0()V'),('com/xy/launcher/NavBarService.smali','.method public final ϩ(Ljava/lang/String;)Z'),('o/q60.smali','.method public final Κ(ILjava/lang/String;Ljava/lang/String;Z)V'),('o/q60.smali','.method public final Ο()V'),('o/s50.smali','.method public final run()V'),('o/z50.smali','.method public final run()V'),('o/m70.smali','.method public final run()V'),('o/s10.smali','.method public final run()V')]
 checks={}
 for relative,signature in locations:
  body=method_text(smali/relative,signature)
  policy={'o/z50.smali':'callbackAllowed','o/m70.smali':'homeCallbackAllowed','o/s10.smali':'cleanupCallbackAllowed'}.get(relative,'allowed')
  checks[relative+':'+signature]=execute_gate(body,False,policy)=='blocked' and execute_gate(body,True,policy)=='original'
 show=method_text(smali/'com/xy/launcher/NavBarService.smali','.method public final S0()V')
 checks['delayed_show_wrapped_before_scheduling']='LegacyPip;->guard(Ljava/lang/Object;Ljava/lang/Runnable;)' in show and show.index('LegacyPip;->guard(')<show.index('Lo/mu0;->έ(Ljava/lang/Runnable;)') and 'invoke-interface {v1}, Ljava/lang/Runnable;->run()V' in show
 worker=method_text(smali/'o/s50.smali','.method public final run()V')
 checks['old_worker_commands_use_gate']=worker.count('LegacyPip;->execAdbCmd(')==3 and 'Lo/na;->execAdbCmd(' not in worker
 checks['old_worker_focus_uses_same_barrier']='LegacyPip;->focus(Ljava/lang/Object;I)V' in worker and 'Lo/q60;->Ή(I)V' not in worker
 close=method_text(smali/'o/q60.smali','.method public final Α()V')
 checks['old_pip_close_home_uses_gate']='LegacyPip;->closeHome(Landroid/content/Context;Landroid/content/Intent;)V' in close and 'Landroid/content/Context;->startActivity(' not in close
 checks['boot_home_callback_guarded']=boot_home_hook(smali)
 checks['steering_key_navi_bridged']=key_navi_hook(smali)
 checks.update(bar_hide_hooks(smali))
 checks.update(touch_hooks(smali))
 if not all(checks.values()):raise RuntimeError('Legacy ownership hooks failed: '+str(checks))
 return checks
if __name__=='__main__':
 import sys,json
 print(json.dumps(verify_hooks(Path(sys.argv[1])),ensure_ascii=False,indent=2))
