package com.xy.launcher.mode2;
import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.widget.Toast;
import java.util.*;
/** 用户触发的任务控制：不强停进程、不篡改默认桌面设置。 */
final class DesktopTasks {
 private DesktopTasks(){}
 static boolean otherHome(Activity activity){
  try{
   Intent query=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
   List<ResolveInfo> homes=activity.getPackageManager().queryIntentActivities(query,0);
   List<ResolveInfo> candidates=new ArrayList<>();
   for(ResolveInfo candidate:homes){
    if(candidate.activityInfo==null)continue;
    String pkg=candidate.activityInfo.packageName,name=candidate.activityInfo.name;
    if(pkg==null||name==null||activity.getPackageName().equals(pkg))continue;
    if(name.contains("FallbackHome")||"com.android.settings".equals(pkg))continue;
    candidates.add(candidate);
   }
   // 优先选择原厂 launcher3，其次优先选择已导出的桌面组件，依次尝试直到启动成功。
   candidates.sort((a,b)->Integer.compare(priority(b),priority(a)));
   for(ResolveInfo chosen:candidates){
    Intent launch=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
     .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
     .setComponent(new ComponentName(chosen.activityInfo.packageName,chosen.activityInfo.name));
    if(MapBridge.startMain(activity,launch))return true;
   }
   return false;
  }catch(Exception error){android.util.Log.w("ZhuiMode2","other HOME",error);return false;}
 }
 private static int priority(ResolveInfo info){
  int score=0;
  if("com.android.launcher3".equals(info.activityInfo.packageName))score+=2;
  if(info.activityInfo.exported)score+=1;
  return score;
 }
 static boolean minimize(Activity activity){
  LegacyPip.dismissHome();
  try{if(activity.moveTaskToBack(true))return true;}catch(Exception error){android.util.Log.w("ZhuiMode2","minimize",error);}
  if(otherHome(activity))return true;
  LegacyPip.cancelDismissHome();
  Toast.makeText(activity,"系统暂不允许最小化，且未找到其他桌面",Toast.LENGTH_LONG).show();return false;
 }
 static boolean exit(Activity activity){
  // 先拦截自启动并隐藏智UI悬浮底栏/顶栏，再跳回原桌面，避免退出瞬间发生竞态拉回。
  LegacyPip.dismissHome();
  LegacyStyle.detachActivityContainers(activity);
  LegacyPip.hideBars();
  LegacyStyle.syncBars();
  if(!otherHome(activity)){
   LegacyPip.cancelDismissHome();
   if(LegacyPip.restoreBarsIfHidden())LegacyStyle.syncBars();
   Toast.makeText(activity,"未找到可返回的其他桌面，已保留当前界面",Toast.LENGTH_LONG).show();
   return false;
  }
  activity.finishAndRemoveTask();
  return true;
 }
}
