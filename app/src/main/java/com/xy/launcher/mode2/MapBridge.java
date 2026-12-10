package com.xy.launcher.mode2;
import android.content.*;
import android.net.Uri;
import android.widget.Toast;
/** 原版桌面与第二桌面共享的地图选择、启动与收藏路线桥接。 */
public final class MapBridge {
 private static final String DEFAULT_BYD_MAP="com.byd.automap";
 private static final String CLONE_MAIN_ACTIVITY="com.autonavi.amapauto.MainMapActivity";
 public static String selected(Context context){
  SharedPreferences prefs=context.getSharedPreferences("launcher_prefs",0);
  String pkg=prefs.getString("map_app_package",null);
  if(pkg==null||pkg.isEmpty()){
   pkg=fallbackMap(context);
   prefs.edit().putString("map_app_package",pkg).apply();
  }
  seedLegacyCard(context,pkg);return pkg;
 }
 /** 当已保存地图被真实卸载时，寻找下一个可用的已安装默认地图。 */
 static String fallbackMap(Context context){
  String found=firstInstalledMap(context);
  return found!=null?found:DEFAULT_BYD_MAP;
 }
 static String firstInstalledMap(Context context){
  for(String candidate:new String[]{Policy.LANE_GUIDE,Policy.CLONE,DEFAULT_BYD_MAP,"com.autonavi.amapauto","com.baidu.naviauto","com.baidu.BaiduMap"}){
   if(installed(context,candidate))return candidate;
  }
  return null;
 }
 /** 解析应用启动 Intent；兼容不含 CATEGORY_LAUNCHER 的 8.1.0.600185 社区共存版。 */
 static Intent launchIntent(Context context,String pkg){
  try{
   Intent launch=context.getPackageManager().getLaunchIntentForPackage(pkg);
   if(launch!=null)return launch;
   if(Policy.CLONE.equals(pkg)){
    Intent direct=new Intent(Intent.ACTION_MAIN).setClassName(pkg,CLONE_MAIN_ACTIVITY);
    if(context.getPackageManager().resolveActivity(direct,0)!=null)return direct;
   }
  }catch(Exception ignored){}
  return null;
 }
 private static void seedLegacyCard(Context context,String pkg){
  if(!bridged(pkg))return;
  SharedPreferences prefs=context.getSharedPreferences("pip_manager_prefs",0);String saved=prefs.getString("pip_right_app",null);
  if(saved!=null&&!saved.isEmpty())return;
  Intent launch=launchIntent(context,pkg);
  if(launch!=null&&launch.getComponent()!=null)prefs.edit().putString("pip_right_app",launch.getComponent().flattenToString()).apply();
 }
 static boolean installed(Context context,String pkg){return launchIntent(context,pkg)!=null;}
 static String selectedModern(Context context){
  SharedPreferences prefs=context.getSharedPreferences("mode2_prefs",0);String saved=prefs.getString("map_package",null);
  if(saved!=null&&!saved.isEmpty())return saved;
  String pkg=selected(context);prefs.edit().putString("map_package",pkg).apply();return pkg;
 }
 private static boolean bridged(String pkg){return Policy.CLONE.equals(pkg)||Policy.LANE_GUIDE.equals(pkg);}
 public static boolean openClone(Context context){
  String pkg=selected(context);if(!bridged(pkg))return false;
  open(context,pkg);return true;
 }
 static boolean startMain(Context context,Intent intent){
  try{
   intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
   if(android.os.Build.VERSION.SDK_INT>=26){android.app.ActivityOptions options=android.app.ActivityOptions.makeBasic();options.setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY);context.startActivity(intent,options.toBundle());}
   else context.startActivity(intent);return true;
  }catch(Exception error){return false;}
 }
 public static boolean open(Context context,String pkg){
  Intent intent=launchIntent(context,pkg);
  if(intent==null){Toast.makeText(context,"无法打开所选应用，请检查安装状态",Toast.LENGTH_LONG).show();return false;}
  return ModernDesktop.openOnMainScreen(context,pkg,()->{
   boolean opened=startMain(context,intent);
   if(!opened)Toast.makeText(context,"无法打开所选应用，请检查安装状态",Toast.LENGTH_LONG).show();
   return opened;
  });
 }
 /** 供原版方向盘快捷键（onKeyEvent）调用的回家/去公司便捷重载。 */
 public static boolean navigateClone(Context context,boolean home){
  return navigateClone(context,home?"home":"company");
 }
 public static boolean navigateClone(Context context,String destination){
  String pkg=selected(context);if(!bridged(pkg))return false;
  String protocol=Policy.savedProtocol(pkg,destination),uri=Policy.destination(pkg,destination);if(protocol==null&&uri==null)return false;
  // 车道导航包的 EmptyJumpActivity 冷启动会强制回主屏，直接调真实 MainActivity 协议入口。
  Intent route=protocol!=null?new Intent(Intent.ACTION_VIEW).setClassName(pkg,"com.byd.automap.activity.MainActivity").putExtra("protocol_type",protocol):new Intent(Intent.ACTION_VIEW,Uri.parse(uri)).setPackage(pkg);
  ModernDesktop.openOnMainScreen(context,pkg,()->{
   if(startMain(context,route))return true;
   Toast.makeText(context,"此版地图未能打开收藏地点，请在地图内选择",Toast.LENGTH_LONG).show();
   Intent fallback=launchIntent(context,pkg);
   return fallback!=null&&startMain(context,fallback);
  });
  return true;
 }
}
