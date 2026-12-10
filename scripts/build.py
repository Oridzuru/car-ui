"""Fresh, isolated, signed APK build. Preflight signing before resetting generated work."""
from project import *
from release import OUTPUT,APK_NAME,VERSION_CODE
import zipfile

def build():
 key,password,alias=signing()
 require([JAVA_HOME/'bin/javac',JAVA_HOME/'bin/java',ANDROID,BT/'d8',BT/'zipalign',BT/'apksigner',APKTOOL])
 from prepare import prepare
 prepare()
 classes=BUILD/'classes';reset_generated(classes)
 sources=sorted(SOURCE.rglob('*.java'))+sorted(STUBS.rglob('*.java'))
 run([JAVA_HOME/'bin/javac','-source','8','-target','8','-Xlint:-options','-encoding','UTF-8','-cp',ANDROID,'-d',classes,*sources])
 stubs=BUILD/'compile-only.jar'
 with zipfile.ZipFile(stubs,'w') as z:
  for p in classes.rglob('*.class'):
   if not p.relative_to(classes).as_posix().startswith('com/xy/launcher/mode2/'):z.write(p,p.relative_to(classes))
 dex=BUILD/'dex';reset_generated(dex)
 run([BT/'d8','--min-api','24','--lib',ANDROID,'--classpath',stubs,'--output',dex,*sorted((classes/'com/xy/launcher/mode2').rglob('*.class'))])
 shutil.copy2(dex/'classes.dex',APK_WORK/'classes2.dex')
 run([JAVA_HOME/'bin/java','-jar',APKTOOL,'b','-f',APK_WORK,'-o',BUILD/'unsigned.apk'])
 run([BT/'zipalign','-f','-p','4',BUILD/'unsigned.apk',BUILD/'aligned.apk'])
 OUTPUT.mkdir(parents=True,exist_ok=True)
 run([BT/'apksigner','sign','--ks',key,'--ks-key-alias',alias,'--ks-pass','file:'+str(password),'--v1-signing-enabled','false','--v2-signing-enabled','true','--v3-signing-enabled','false','--out',OUTPUT/APK_NAME,BUILD/'aligned.apk'])
 print('APK:',OUTPUT/APK_NAME,'SHA256:',digest(OUTPUT/APK_NAME))
if __name__=='__main__':build()
