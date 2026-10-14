package com.xy.launcher.mode2;
import android.content.*;
import android.net.Uri;
import android.widget.Toast;
/** Compatibility for the original desktop's clone-map buttons. */
public final class MapBridge {
 public static String selected(Context context){return context.getSharedPreferences("launcher_prefs",0).getString("map_app_package","com.byd.automap");}
 public static boolean openClone(Context context){
  String pkg=selected(context);if(!Policy.CLONE.equals(pkg))return false;
  open(context,pkg);return true;
 }
 private static boolean startMain(Context context,Intent intent){
  try{
   intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
   if(android.os.Build.VERSION.SDK_INT>=26){android.app.ActivityOptions options=android.app.ActivityOptions.makeBasic();options.setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY);context.startActivity(intent,options.toBundle());}
   else context.startActivity(intent);return true;
  }catch(Exception error){return false;}
 }
 public static boolean open(Context context,String pkg){
  Intent intent=context.getPackageManager().getLaunchIntentForPackage(pkg);
  if(intent==null){Toast.makeText(context,"无法打开所选应用，请检查安装状态",Toast.LENGTH_LONG).show();return false;}
  return ModernDesktop.openOnMainScreen(pkg,()->{
   boolean opened=startMain(context,intent);
   if(!opened)Toast.makeText(context,"无法打开所选应用，请检查安装状态",Toast.LENGTH_LONG).show();
   return opened;
  });
 }
 public static boolean navigateClone(Context context,String destination){
  String pkg=selected(context);if(!Policy.CLONE.equals(pkg))return false;
  String uri=Policy.destination(pkg,destination);if(uri==null)return false;
  ModernDesktop.openOnMainScreen(pkg,()->{
   if(startMain(context,new Intent(Intent.ACTION_VIEW,Uri.parse(uri)).setPackage(pkg)))return true;
   Toast.makeText(context,"此版地图未能打开收藏地点，请在地图内选择",Toast.LENGTH_LONG).show();
   Intent fallback=context.getPackageManager().getLaunchIntentForPackage(pkg);
   return fallback!=null&&startMain(context,fallback);
  });
  return true;
 }
}
