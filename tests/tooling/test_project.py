"""Fail-closed rebuild and artifact handling regressions, without Android tooling."""
from pathlib import Path
import importlib.util,os,sys,tempfile,unittest,subprocess,json
from unittest.mock import patch
SCRIPTS=Path(__file__).resolve().parents[2]/'scripts'
sys.path.insert(0,str(SCRIPTS))
import project
import package_sources
class ProjectTests(unittest.TestCase):
 def test_paths_do_not_depend_on_working_directory(self):
  with tempfile.TemporaryDirectory() as elsewhere:
   command=[sys.executable,'-c',f'import sys;sys.path.insert(0,{str(SCRIPTS)!r});import project;print(project.SOURCE)']
   result=subprocess.check_output(command,cwd=elsewhere,text=True).strip()
  self.assertEqual(Path(result),SCRIPTS.parent/'app/src/main/java')
 def test_android_sdk_root_environment_overrides_machine_config(self):
  env=os.environ.copy();env.pop('ANDROID_HOME',None);env['ANDROID_SDK_ROOT']='/explicit/test-sdk'
  code=f'import sys;sys.path.insert(0,{str(SCRIPTS)!r});import project;print(project.SDK)'
  result=subprocess.check_output([sys.executable,'-c',code],env=env,text=True).strip()
  self.assertEqual('/explicit/test-sdk',result)
 def test_env_overrides_machine_configuration(self):
  with patch.dict(project.CONFIG,{'test_tool':'local'}),patch.dict(os.environ,{'CAR_UI_TEST_TOOL':'environment'}):
   self.assertEqual(project.setting('CAR_UI_TEST_TOOL','test_tool'),'environment')
 def test_reset_refuses_external_or_symlinked_directory(self):
  with tempfile.TemporaryDirectory() as tmp:
   base=Path(tmp);build=base/'build';build.mkdir();external=base/'personal';external.mkdir();sentinel=external/'keep';sentinel.write_text('data')
   link=build/'linked';link.symlink_to(external,target_is_directory=True)
   with patch.object(project,'BUILD',build):
    for path in [external,link,build/'nested/dir']:
     with self.assertRaises(ValueError):project.reset_generated(path)
   self.assertEqual(sentinel.read_text(),'data')
 def test_reset_refuses_symlinked_build_root(self):
  with tempfile.TemporaryDirectory() as tmp:
   base=Path(tmp);external=base/'external';external.mkdir();target=external/'apk';target.mkdir();sentinel=target/'keep';sentinel.write_text('data')
   build=base/'build';build.symlink_to(external,target_is_directory=True)
   with patch.object(project,'BUILD',build):
    with self.assertRaises(ValueError):project.reset_generated(build/'apk')
   self.assertEqual('data',sentinel.read_text())
 def test_baseline_rejects_missing_and_empty_class_trees(self):
  with tempfile.TemporaryDirectory() as tmp:
   base=Path(tmp);original=base/'original.apk';original.write_bytes(b'input');baseline=base/'baseline'
   with patch.object(project,'ORIGINAL',original),patch.object(project,'BASELINE',baseline):
    with self.assertRaises(RuntimeError):project.require_baseline()
    for name in ['input.sha256','smali/o/na.smali','resources/res/values/public.xml','resources/AndroidManifest.xml']:
     p=baseline/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(project.digest(original) if name=='input.sha256' else 'test')
    with self.assertRaisesRegex(RuntimeError,'Incomplete'):project.require_baseline()
    (baseline/'input.sha256').write_text('stale')
    with self.assertRaisesRegex(RuntimeError,'match'):project.require_baseline()
 def test_signing_requires_explicit_paths_and_existing_files(self):
  with patch.dict(os.environ,{},clear=True),patch.object(project,'CONFIG',{}):
   with self.assertRaisesRegex(RuntimeError,'Configure'):project.signing()
  with patch.dict(os.environ,{},clear=True),patch.object(project,'CONFIG',{'signing_key':'/missing/key','signing_pass_file':'/missing/password'}):
   with self.assertRaisesRegex(RuntimeError,'Missing'):project.signing()
 def test_source_archive_allowlist_excludes_private_and_generated(self):
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp)
   private={'tests/device/VehicleProbe.java','tests/device/evidence.png','docs/reviews/git-state.json'}
   for name in package_sources.SOURCE_FILES+['app/src/A.java','scripts/a.py','tests/t.py','docs/a.md','cache/a.jar','build/A.class','archive/evidence.png','local.config.json','outputs/a.apk',*private]:
    path=root/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text('test')
   with patch.object(package_sources,'PROJECT',root):
    names={str(p.relative_to(root)) for p in package_sources.source_files()}
    self.assertTrue({'app/src/A.java','scripts/a.py','tests/t.py','docs/a.md'}.issubset(names))
    self.assertFalse(names & {'cache/a.jar','build/A.class','archive/evidence.png','local.config.json','outputs/a.apk'})
    self.assertFalse(names & private)
    key=root/'app/leaked.jks';key.write_text('test')
    with self.assertRaisesRegex(RuntimeError,'Forbidden'):package_sources.source_files()
if __name__=='__main__':unittest.main()
