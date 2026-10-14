package com.xy.launcher.mode2;
import android.app.Activity;
import android.content.*;
import android.content.res.Configuration;
import android.view.*;
/** Matches original jk0 theme choice and nav-bar tint, preserving vehicle control behavior. */
final class LegacyStyle {
 static boolean dark(Context context){
  SharedPreferences prefs=context.getSharedPreferences("launcher_prefs",0);
  if(prefs.getInt("theme_mode",2)!=2)return !prefs.getBoolean("light_mode",false);
  return (context.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
 }
 static int dockTint(boolean dark){return dark?0x55000000:0x90f6f8fb;}
 // Reuses the original settings path: NavBarService.Ω(Z)V, verified in shipped smali.
 static void refreshVehicleBars(boolean light){try{Class<?> type=Class.forName("com.xy.launcher.NavBarService");Object service=type.getField("u1").get(null);if(service!=null)type.getMethod("Ω",boolean.class).invoke(service,light);}catch(Exception e){android.util.Log.w("ZhuiMode2","original bar theme refresh",e);}}
 static int dimension(Activity activity,String name,int fallback){int id=activity.getResources().getIdentifier(name,"dimen","android");return id==0?fallback:activity.getResources().getDimensionPixelSize(id);}
 static int[] safeInsets(Activity activity,View view){
  int top=0,bottom=0,left=0,right=0;
  WindowInsets insets=view.getRootWindowInsets();
  if(insets!=null){top=insets.getSystemWindowInsetTop();bottom=insets.getSystemWindowInsetBottom();left=insets.getSystemWindowInsetLeft();right=insets.getSystemWindowInsetRight();}
  // Original top touch overlay is 50dp; visible status bar alone underestimates its interception area.
  try{if(Class.forName("com.xy.launcher.NavBarService").getField("u1").get(null)!=null){float density=activity.getResources().getDisplayMetrics().density;top=Math.max(top,Math.max(Math.round(50*density),dimension(activity,"status_bar_height",Math.round(24*density))));bottom=Math.max(bottom,dimension(activity,"navigation_bar_height",Math.round(48*density)));}}catch(Exception ignored){}
  return new int[]{left,top,right,bottom};
 }
}
