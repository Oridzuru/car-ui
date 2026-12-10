import sys,unittest,tempfile
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from legacy_hooks import execute_gate,touch_hooks,boot_home_hook,bar_hide_hooks,key_navi_hook
class LegacyGateTests(unittest.TestCase):
 def touch_result(self,transform=lambda text:text):
  text='''.method public final ͼ()V
 .locals 5
 invoke-static {p0, v1}, Lcom/xy/launcher/mode2/LegacyTouch;->wrap(Ljava/lang/Object;Landroid/view/View$OnTouchListener;)Landroid/view/View$OnTouchListener;

 .line 102
 move-result-object v1

 invoke-virtual {v0, v1}, Landroid/view/View;->setOnTouchListener(Landroid/view/View$OnTouchListener;)V
 .end method
 .method public final Π()V
 .locals 3
 invoke-static {p0}, Lcom/xy/launcher/mode2/LegacyTouch;->release(Ljava/lang/Object;)V
 invoke-virtual {v0}, Landroid/hardware/display/VirtualDisplay;->release()V
 .end method
 .method public final ΰ(Z)V
 .locals 7
 if-eqz p1, :cond_0
 invoke-static {p0}, Lcom/xy/launcher/mode2/LegacyTouch;->cancel(Ljava/lang/Object;)V
 .line 1
 :cond_0
 return-void
 .end method'''
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);(root/'o').mkdir();(root/'o/q60.smali').write_text(transform(text));return touch_hooks(root)
 def test_signed_roundtrip_touch_hooks_allow_renamed_labels_and_debug_lines(self):self.assertTrue(all(self.touch_result().values()))
 def test_touch_hook_rejects_discarded_wrapper(self):self.assertFalse(self.touch_result(lambda text:text.replace('move-result-object v1','move-result-object v2'))['old_pip_surface_touch_wrapped'])
 def test_touch_hook_rejects_inverted_hide_branch(self):self.assertFalse(self.touch_result(lambda text:text.replace('if-eqz p1','if-nez p1'))['old_pip_hide_cancels_touch'])
 def test_guard_rejects_suspended_owner_and_enters_original_for_classic(self):
  body='''.method public final S0()V
.locals 8
move-object/from16 v0, p0
invoke-static {v0}, Lcom/xy/launcher/mode2/LegacyPip;->allowed(Landroid/content/Context;)Z
move-result v0
if-nez v0, :cond_0
return-void
:cond_0
invoke-virtual {p0}, Lsome/Original;->show()V
.end method'''
  self.assertEqual('blocked',execute_gate(body,False));self.assertEqual('original',execute_gate(body,True))
 def test_missing_gate_fails_before_original_effects(self):
  with self.assertRaisesRegex(RuntimeError,'Original side effect'):execute_gate('.method public run()V\n.locals 1\ninvoke-virtual {p0}, Loriginal/Manager;->show()V\n.end method',False)
 def test_allowed_branch_cannot_jump_over_unchecked_cleanup(self):
  body='''.method public run()V
.locals 2
invoke-static {v0}, Lcom/xy/launcher/mode2/LegacyPip;->allowed(Landroid/content/Context;)Z
move-result v0
if-nez v0, :late
return-void
:earlier
invoke-virtual {p0}, Loriginal/Manager;->show()V
:late
return-void
.end method'''
  with self.assertRaisesRegex(RuntimeError,'Guard jumps'):execute_gate(body,True)
 def test_consumer_cannot_use_wrong_ownership_policy(self):
  body='''.method public run()V
.locals 2
invoke-static {v0}, Lcom/xy/launcher/mode2/LegacyPip;->allowed(Landroid/content/Context;)Z
move-result v0
if-nez v0, :original
return-void
:original
return-void
.end method'''
  with self.assertRaisesRegex(RuntimeError,'policy'):execute_gate(body,False,expected_policy='homeCallbackAllowed')
 def test_boot_home_hook_accepts_guarded_context_branch_and_rejects_inverted(self):
  text='''.method public final run()V
.locals 8
:goto_1
iget-object v0, p0, Lo/d80;->Ͱ:Ljava/lang/Object;
check-cast v0, Landroid/content/Context;
invoke-static {v0}, Lcom/xy/launcher/mode2/LegacyPip;->bootHomeAllowed(Landroid/content/Context;)Z
move-result v1
if-nez v1, :cond_9
return-void
:cond_9
sget-object v1, Lo/c7;->ˋ:Ljava/lang/String;
return-void
.end method'''
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);(root/'o').mkdir();(root/'o/d80.smali').write_text(text)
   self.assertTrue(boot_home_hook(root))
   (root/'o/d80.smali').write_text(text.replace('if-nez v1','if-eqz v1'))
   self.assertFalse(boot_home_hook(root))
 def test_bar_hide_and_steering_key_hooks(self):
  nav='''.method public final N()V
.locals 5
invoke-static {}, Lcom/xy/launcher/mode2/LegacyPip;->barsHidden()Z
move-result v0
if-eqz v0, :cond_0
const/4 v0, 0x1
iput-boolean v0, p0, Lcom/xy/launcher/NavBarService;->j:Z
iput-boolean v0, p0, Lcom/xy/launcher/NavBarService;->k:Z
:cond_0
return-void
.end method
'''+''.join(f'''.method public final {sig}
.locals 4
invoke-static {{}}, Lcom/xy/launcher/mode2/LegacyPip;->barsHidden()Z
move-result v0
if-eqz v0, :cond_0
return-void
:cond_0
return-void
.end method
''' for sig in ['Ξ(ZZ)V','ͳ()V','Π()V','Ύ()V','Ϗ()V','Β()V'])+''.join(f'''.method public final {sig}
.locals 18
invoke-static/range {{p0 .. p0}}, Lcom/xy/launcher/mode2/LegacyPip;->syncBarsIfHidden(Ljava/lang/Object;)V
return-void
.end method
''' for sig in ['T0()V','φ()V'])+'''.method public final onKeyEvent(Landroid/view/KeyEvent;)Z
.locals 22
move-object/from16 v2, p0
invoke-static {v2, v0}, Lcom/xy/launcher/mode2/MapBridge;->navigateClone(Landroid/content/Context;Z)Z
move-result v2
if-eqz v2, :cond_0
goto/16 :goto_f
:cond_0
invoke-static/range {p0 .. p0}, Lo/mu0;->Π(Landroid/content/Context;)Ljava/lang/String;
return v10
.end method'''
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);(root/'com/xy/launcher').mkdir(parents=True);p=root/'com/xy/launcher/NavBarService.smali'
   p.write_text(nav)
   self.assertTrue(all(bar_hide_hooks(root).values()))
   self.assertTrue(key_navi_hook(root))
   p.write_text(nav.replace('move-object/from16 v2, p0','move-object v2, p0'))
   self.assertFalse(key_navi_hook(root))
if __name__=='__main__':unittest.main()
