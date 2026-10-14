"""Project paths and explicit machine-local tool configuration; no signing secrets."""
from pathlib import Path
import os,json,subprocess,hashlib,shutil
PROJECT=Path(__file__).resolve().parents[1]
CONFIG_PATH=PROJECT/'local.config.json'
CONFIG=json.loads(CONFIG_PATH.read_text()) if CONFIG_PATH.exists() else {}
def setting(env,key,default=''):
 return os.environ.get(env) or CONFIG.get(key,default)
JAVA_HOME=Path(setting('JAVA_HOME','java_home',str(Path(shutil.which('javac')).resolve().parents[1]) if shutil.which('javac') else '')).expanduser()
SDK=Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or CONFIG.get('android_sdk',str(Path.home()/'Library/Android/sdk'))).expanduser()
BT=SDK/'build-tools'/str(setting('CAR_UI_BUILD_TOOLS','build_tools','36.1.0'))
ANDROID=SDK/'platforms'/str(setting('CAR_UI_ANDROID_PLATFORM','android_platform','android-35'))/'android.jar'
APKTOOL=PROJECT/'tools/apktool_3.0.3.jar'
SOURCE=PROJECT/'app/src/main/java';STUBS=PROJECT/'app/src/compileOnly/java'
ASSETS=PROJECT/'app/src/main/assets';RESOURCE_OVERRIDES=PROJECT/'app/src/main/resource-overrides'
TESTS=PROJECT/'tests';BUILD=PROJECT/'build';CACHE=PROJECT/'cache/robolectric'
APK_WORK=BUILD/'apk';BASELINE=BUILD/'baseline'
ORIGINAL=PROJECT/'inputs/智UI_V1.0.apk'
ORIGINAL_SHA='8de54288291788738eb67ac0c9dc99c872ee22bd28b349284b06e4f7978c1e45'
ENV=os.environ.copy();ENV['JAVA_HOME']=str(JAVA_HOME);ENV['PATH']=str(JAVA_HOME/'bin')+os.pathsep+ENV.get('PATH','')
def run(args,**kwargs):
 args=[str(a) for a in args];print('Run:',Path(args[0]).name,flush=True)
 return subprocess.run(args,check=True,env=ENV,cwd=PROJECT,**kwargs)
def digest(path):
 with Path(path).open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def require(paths):
 missing=[str(p) for p in paths if not Path(p).is_file()]
 if missing:raise RuntimeError('Missing required files: '+', '.join(missing))
def signing():
 key=setting('CAR_UI_SIGNING_KEY','signing_key');password=setting('CAR_UI_SIGNING_PASS_FILE','signing_pass_file')
 if not key or not password:raise RuntimeError('Configure signing_key and signing_pass_file in ignored local.config.json or CAR_UI_SIGNING_* environment variables')
 paths=(Path(key).expanduser(),Path(password).expanduser());require(paths)
 return *paths,str(setting('CAR_UI_SIGNING_ALIAS','signing_alias','mapfix'))
def require_baseline():
 require([BASELINE/'input.sha256',BASELINE/'smali/o/na.smali',BASELINE/'resources/res/values/public.xml',BASELINE/'resources/AndroidManifest.xml'])
 if (BASELINE/'input.sha256').read_text().strip()!=digest(ORIGINAL):raise RuntimeError('Baseline does not match original input')
 if len(list((BASELINE/'smali').rglob('*.smali')))<100:raise RuntimeError('Incomplete original class baseline')
def reset_generated(path):
 path=Path(path).absolute()
 if BUILD.is_symlink():raise ValueError('Refusing symlinked build root')
 if path.parent!=BUILD:raise ValueError('Only direct build/ children may be reset')
 if path.is_symlink():raise ValueError('Refusing generated symlink')
 if path.exists():shutil.rmtree(path)
 path.mkdir(parents=True)
