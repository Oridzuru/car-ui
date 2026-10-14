from pathlib import Path
import os,sys,tempfile,subprocess,unittest
SCRIPTS=Path(__file__).resolve().parents[2]/'scripts';sys.path.insert(0,str(SCRIPTS))
from artifact_checks import *
class ArtifactChecksTests(unittest.TestCase):
 def test_missing_original_class_is_never_excused_by_modification_whitelist(self):
  with tempfile.TemporaryDirectory() as tmp:
   base=Path(tmp)/'baseline';rebuilt=Path(tmp)/'rebuilt';(base/'o').mkdir(parents=True);(rebuilt/'o').mkdir(parents=True)
   (base/'o/mu0.smali').write_text('.class public Lo/mu0;\noriginal');self.assertFalse(original_classes_retained(base,rebuilt))
   (rebuilt/'o/mu0.smali').write_text('.class public Lo/mu0;\npatched');self.assertTrue(original_classes_retained(base,rebuilt))
   self.assertFalse(original_classes_retained(base/'empty',rebuilt))
 def test_class_identity_survives_case_collision_filename_permutation(self):
  with tempfile.TemporaryDirectory() as tmp:
   base=Path(tmp)/'baseline';after=Path(tmp)/'after';base.mkdir();after.mkdir()
   upper='.class public Lo/Foo;\n.super Ljava/lang/Object;\n';lower='.class public Lo/foo;\n.super Ljava/lang/Object;\n'
   (base/'Foo.smali').write_text(upper);(base/'foo.1.smali').write_text(lower)
   (after/'Foo.smali').write_text(lower);(after/'foo.1.smali').write_text(upper)
   self.assertTrue(original_classes_retained(base,after));self.assertEqual([],changed_classes(base,after,Path.read_text))
   (after/'foo.1.smali').write_text(upper+'changed')
   self.assertEqual(['o/Foo.smali'],changed_classes(base,after,Path.read_text))
 def test_package_private_and_inner_class_descriptors(self):
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);(root/'Pending.smali').write_text('.class Lcom/example/Client$Pending;\n.super Ljava/lang/Object;\n')
   self.assertEqual({'Lcom/example/Client$Pending;'},set(class_index(root)))
 def test_extra_dex_cannot_bypass_stub_exclusion(self):
  original=['classes.dex','assets/data'];rebuilt=original+['classes2.dex']
  self.assertTrue(expected_dex_members(original,rebuilt));self.assertFalse(expected_dex_members(original,rebuilt+['classes3.dex']))
  self.assertFalse(expected_dex_members(original,original));self.assertFalse(expected_dex_members(original+['classes2.dex'],rebuilt))
 def test_release_failure_stays_fatal_with_optimized_python(self):
  code=f'import sys;sys.path.insert(0,{str(SCRIPTS)!r});from artifact_checks import require_checks;require_checks({{"signature":False}},["signature"])'
  result=subprocess.run([sys.executable,'-O','-c',code],capture_output=True,text=True)
  self.assertNotEqual(0,result.returncode);self.assertIn('signature',result.stderr)
if __name__=='__main__':unittest.main()
