package com.xy.launcher.mode2;
import android.content.*;
import android.net.Uri;
import android.widget.Toast;
/** 原版桌面与第二桌面共享的地图选择、启动与收藏路线桥接。 */
public final class MapBridge {
 private static final String DEFAULT_BYD_MAP="com.byd.automap";
 private static final String CLONE_MAIN_ACTIVITY="com.autonavi.amapauto.MainMapActivity";
 private static final String LANE_MAIN_ACTIVITY="com.byd.automap.activity.MainActivity";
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
  for(String candidate:new String[]{Policy.LANE_GUIDE,Policy.CLONE,DEFAULT_BYD_MAP,"com.autonavi.amapauto",Policy.BAIDU_AUTO,Policy.BAIDU_MAP_AUTO,"com.baidu.BaiduMap"}){
   if(installed(context,candidate))return candidate;
  }
  return null;
 }
 /** 解析应用启动 Intent：兼容不含 CATEGORY_LAUNCHER 的社区共存版，并对车道导航优先直达 MainActivity 绕过 EmptyJumpActivity 且显式锁包。 */
 static Intent launchIntent(Context context,String pkg){
  try{
   Intent launch=context.getPackageManager().getLaunchIntentForPackage(pkg);
   if(Policy.LANE_GUIDE.equals(pkg)){
    // 车道导航原包 EmptyJumpActivity 会强制回主屏并增加冷启动中转，能直达真实 MainActivity 时优先使用。
    if(launch==null||launch.getComponent()==null||!LANE_MAIN_ACTIVITY.equals(launch.getComponent().getClassName())){
     Intent direct=new Intent(Intent.ACTION_MAIN).setClassName(pkg,LANE_MAIN_ACTIVITY).setPackage(pkg);
     if(context.getPackageManager().resolveActivity(direct,0)!=null)return direct;
    }
   }
   if(launch!=null){
    if(launch.getPackage()==null)launch.setPackage(pkg);
    return launch;
   }
   if(Policy.CLONE.equals(pkg)){
    Intent direct=new Intent(Intent.ACTION_MAIN).setClassName(pkg,CLONE_MAIN_ACTIVITY).setPackage(pkg);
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
 static boolean installed(Context context,String pkg){
  try{context.getPackageManager().getPackageInfo(pkg,0);}catch(Exception ignored){return false;}
  return launchIntent(context,pkg)!=null;
 }
 /** 当用户在第二桌面显式切换导航或已选导航卸载回退时，同步第 1 页导航快捷卡片偏好。 */
 static void syncSelected(Context context,String pkg){
  if(pkg==null||pkg.isEmpty())return;
  context.getSharedPreferences("launcher_prefs",0).edit().putString("map_app_package",pkg).apply();
  seedLegacyCard(context,pkg);
 }
 static String selectedModern(Context context){
  SharedPreferences prefs=context.getSharedPreferences("mode2_prefs",0);String saved=prefs.getString("map_package",null);
  if(saved!=null&&!saved.isEmpty())return saved;
  String pkg=selected(context);prefs.edit().putString("map_package",pkg).apply();return pkg;
 }
 private static boolean bridged(String pkg){return Policy.CLONE.equals(pkg)||Policy.LANE_GUIDE.equals(pkg);}
 /** 三轨导航与互联宿主（高德共存、百度车机、手机互联投屏）统一交接主屏所有权，避免与虚拟屏抢占任务。 */
 private static boolean managedTrack(String pkg){return bridged(pkg)||Policy.BAIDU_AUTO.equals(pkg)||Policy.BAIDU_MAP_AUTO.equals(pkg)||Policy.isProjection(pkg);}
 /** 第 1 页地图快捷入口优先直连当前已选且已安装的导航软件，兼容任意选定导航应用。 */
 public static boolean openClone(Context context){
  String pkg=selected(context);
  if(!managedTrack(pkg)&&!installed(context,pkg))return false;
  open(context,pkg);return true;
 }
 static boolean startMain(Context context,Intent intent){
  return startOnDisplay(context,intent,android.view.Display.DEFAULT_DISPLAY);
 }
 /** 显式指定目标 DisplayId 启动外部 Activity，防止主屏/虚拟屏切换或共存包跳转逃逸到错误屏幕。 */
 static boolean startOnDisplay(Context context,Intent intent,int displayId){
  try{
   intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
   if(android.os.Build.VERSION.SDK_INT>=26){android.app.ActivityOptions options=android.app.ActivityOptions.makeBasic();options.setLaunchDisplayId(displayId);context.startActivity(intent,options.toBundle());}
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
  String pkg=selected(context);
  boolean supported=managedTrack(pkg)||installed(context,pkg);
  if(!supported)return false;
  // 互联投屏宿主无通用收藏地点协议，点击回家/去公司时直接切入主屏投屏界面。
  if(Policy.isProjection(pkg))return open(context,pkg);
  String protocol=Policy.savedProtocol(pkg,destination),uri=Policy.destination(pkg,destination);
  // 所选第三方导航无内置回家/公司协议时，直接打开该导航主界面。
  if(protocol==null&&uri==null)return installed(context,pkg)&&open(context,pkg);
  String resolvedUri=uri!=null&&uri.startsWith("baidumap://")&&!uri.contains("&t=")&&!uri.contains("?t=")?uri+(uri.contains("?")?"&t=":"?t=")+System.currentTimeMillis():uri;
  // 车道导航包的 EmptyJumpActivity 冷启动会强制回主屏，直接调真实 MainActivity 协议入口并显式锁包隔离原厂地图。
  Intent route=protocol!=null?new Intent(Intent.ACTION_VIEW).setClassName(pkg,LANE_MAIN_ACTIVITY).setPackage(pkg).putExtra("protocol_type",protocol):new Intent(Intent.ACTION_VIEW,Uri.parse(resolvedUri)).setPackage(pkg);
  ModernDesktop.openOnMainScreen(context,pkg,()->{
   if(startMain(context,route))return true;
   Toast.makeText(context,"此版地图未能打开收藏地点，请在地图内选择",Toast.LENGTH_LONG).show();
   Intent fallback=launchIntent(context,pkg);
   return fallback!=null&&startMain(context,fallback);
  });
  return true;
 }
}
