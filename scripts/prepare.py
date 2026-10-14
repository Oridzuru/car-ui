"""Recreate the APK and validation baseline from the verified pristine input."""
from project import *
import sys

def prepare():
 require([ORIGINAL,APKTOOL,JAVA_HOME/'bin/java'])
 if digest(ORIGINAL)!=ORIGINAL_SHA:raise RuntimeError('Original APK SHA256 mismatch')
 # Separate baseline and build trees: verification must never compare patched code to itself.
 reset_generated(BASELINE)
 run([JAVA_HOME/'bin/java','-jar',APKTOOL,'d','-f',ORIGINAL,'-o',BASELINE/'resources'])
 shutil.copytree(BASELINE/'resources/smali',BASELINE/'smali')
 (BASELINE/'input.sha256').write_text(ORIGINAL_SHA+'\n')
 reset_generated(APK_WORK)
 shutil.copytree(BASELINE/'resources',APK_WORK,dirs_exist_ok=True)
 run([sys.executable,PROJECT/'scripts/patch_apk.py'])
 shutil.copytree(ASSETS,APK_WORK/'assets',dirs_exist_ok=True)
 (APK_WORK/'prepared.json').write_text(json.dumps({'original_sha256':ORIGINAL_SHA,'version_code':__import__('release').VERSION_CODE}))
if __name__=='__main__':prepare()
