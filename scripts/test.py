"""Local JVM/Android/native/smali regressions; no ADB or installs."""
from project import *
from release import OUTPUT
import sys,zipfile

def jvm():
 out=BUILD/'jvm-tests';reset_generated(out)
 run([JAVA_HOME/'bin/javac','-encoding','UTF-8','-d',out,*[SOURCE/'com/xy/launcher/mode2'/f'{n}.java' for n in ['Policy','SessionState','LyricTimeline']],*sorted((TESTS/'jvm').glob('*.java'))])
 for name in ['PolicyTest','SessionStateTest','LyricTimelineTest']:run([JAVA_HOME/'bin/java','-cp',out,'com.xy.launcher.mode2.'+name])
def android(render=False,touch=False):
 require([ANDROID,JAVA_HOME/'bin/javac',CACHE/'android/android-all-instrumented-10-robolectric-5803371-i7.jar'])
 lib=CACHE/'lib'
 if not (lib/'junit-4.13.2.jar').exists():raise RuntimeError('Prepare test dependencies; see docs/REBUILD.md')
 prod=BUILD/'test-production';reset_generated(prod)
 run([JAVA_HOME/'bin/javac','-source','8','-target','8','-Xlint:-options','-encoding','UTF-8','-cp',ANDROID,'-d',prod,*sorted(SOURCE.rglob('*.java')),*sorted(STUBS.rglob('*.java'))])
 for aar in lib.glob('*.aar'):
  with zipfile.ZipFile(aar) as z:
   if 'classes.jar' in z.namelist():aar.with_suffix('.jar').write_bytes(z.read('classes.jar'))
 cp=os.pathsep.join(map(str,[ANDROID,prod,*sorted(lib.glob('*.jar'))]))
 out=BUILD/'android-tests';reset_generated(out)
 run([JAVA_HOME/'bin/javac','-encoding','UTF-8','-cp',cp,'-d',out,*sorted((TESTS/'android').glob('*.java')),*sorted((TESTS/'android/fakes').rglob('*.java'))])
 service=out/'META-INF/services/org.robolectric.pluginapi.SdkProvider';service.parent.mkdir(parents=True,exist_ok=True);service.write_text('com.xy.launcher.mode2.HeadUnitSdkProvider\n')
 OUTPUT.mkdir(parents=True,exist_ok=True)
 run([JAVA_HOME/'bin/java','-Drobolectric.offline=true','-Drobolectric.dependency.dir='+str(CACHE/'android'),'-Dcarui.assets='+str(ASSETS),'-Dcarui.apk='+str(APK_WORK),'-Dcarui.output='+str(OUTPUT),'-cp',str(out)+os.pathsep+cp,'org.junit.runner.JUnitCore',*(['com.xy.launcher.mode2.RenderTest'] if render else ['com.xy.launcher.mode2.LegacyTouchTest'] if touch else ['com.xy.launcher.mode2.DesktopTest','com.xy.launcher.mode2.FullscreenTest','com.xy.launcher.mode2.LegacyTouchTest','com.xy.launcher.mode2.CoreInputTest'])])
if __name__=='__main__':
 mode=sys.argv[1] if len(sys.argv)>1 else 'logic'
 if mode=='jvm':jvm()
 elif mode in ['logic','render']:android(mode=='render')
 elif mode=='touch':android(touch=True)
 elif mode=='smali':run([sys.executable,TESTS/'smali/LegacyMapGuardTest.py',BUILD/'verify-apk/smali/o/q60.smali'])
 elif mode=='tooling':run([sys.executable,'-m','unittest','discover','-s',TESTS/'tooling','-v'])
 else:raise SystemExit('Usage: python3 scripts/test.py [logic|touch|render|jvm|smali|tooling]')
