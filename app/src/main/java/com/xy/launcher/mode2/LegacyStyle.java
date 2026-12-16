package com.xy.launcher.mode2;
import android.app.Activity;
import android.content.*;
import android.content.res.Configuration;
import android.view.*;
import java.lang.reflect.Field;
/** 复用原版主题、系统栏刷新与面板容器解绑，保持原车控服务兼容。 */
final class LegacyStyle {
 static boolean dark(Context context){
  SharedPreferences prefs=context.getSharedPreferences("launcher_prefs",0);
  if(prefs.getInt("theme_mode",2)!=2)return !prefs.getBoolean("light_mode",false);
  return (context.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
 }
 static int dockTint(boolean dark){return dark?0x55000000:0x90f6f8fb;}
 // 复用原版设置入口：NavBarService.Ω(Z)V。
 static void refreshVehicleBars(boolean light){try{Class<?> type=Class.forName("com.xy.launcher.NavBarService");Object service=type.getField("u1").get(null);if(service!=null)type.getMethod("Ω",boolean.class).invoke(service,light);}catch(Exception e){android.util.Log.w("ZhuiMode2","original bar theme refresh",e);}}
 /** 触发原版 NavBarService.Κ() 同步底栏、顶栏与顶部 50dp 触摸拦截条的可见性。 */
 static void syncBars(){
  try{
   Class<?> type=Class.forName("com.xy.launcher.NavBarService");
   Object service=type.getField("u1").get(null);
   if(service!=null)type.getMethod("Κ").invoke(service);
  }catch(NoSuchFieldException|NoSuchMethodException ignored){}
  catch(Exception e){android.util.Log.w("ZhuiMode2","sync original bars",e);}
 }
 /** 销毁 MainActivity 前解绑原版车控(ho0)、快捷面板(y80)与底栏编辑器(l1)对当前窗口容器的引用。 */
 static void detachActivityContainers(Activity activity){
  if(activity==null)return;
  try{
   Class<?> type=Class.forName("com.xy.launcher.NavBarService");
   Object service=type.getField("u1").get(null);
   if(service==null)return;
   if(detachPanel(service,"ή","ͱ","ͷ","Ͳ","Σ",null,activity)){
    // 直接同步调 ho0.Σ() 会跳过动画结束回调，手动同步清零车控打开标记 ό。
    try{service.getClass().getField("ό").setBoolean(service,false);}catch(NoSuchFieldException ignored){}
   }
   detachPanel(service,"α","ͷ","Έ","ͻ","Β","Φ",activity);
   detachEditor(service,activity);
  }catch(NoSuchFieldException ignored){}
  catch(Exception e){android.util.Log.w("ZhuiMode2","detach activity containers",e);}
 }
 private static void detachEditor(Object service,Activity activity){
  try{
   Object editor=service.getClass().getField("l1").get(service);
   if(editor instanceof View&&belongsToActivity((View)editor,activity)){
    service.getClass().getMethod("φ").invoke(service);
   }
  }catch(NoSuchFieldException|NoSuchMethodException ignored){}
  catch(Exception e){android.util.Log.w("ZhuiMode2","detach nav editor",e);}
 }
 private static boolean detachPanel(Object service,String panelField,String containerField,String openField,String viewField,String closeMethod,String fallbackMethod,Activity activity){
  try{
   Object panel=service.getClass().getField(panelField).get(service);
   if(panel==null)return false;
   Field holder=panel.getClass().getField(containerField);
   Object raw=holder.get(panel);
   if(!(raw instanceof ViewGroup))return false;
   ViewGroup container=(ViewGroup)raw;
   if(!belongsToActivity(container,activity))return false;
   boolean open=false;
   try{open=panel.getClass().getField(openField).getBoolean(panel);}catch(NoSuchFieldException ignored){}
   Object panelView=null;
   try{panelView=panel.getClass().getField(viewField).get(panel);}catch(NoSuchFieldException ignored){}
   // 仅在面板挂在当前容器上时同步收起，随后清空容器引用让后续打开回退到 WindowManager 悬浮窗。
   if(open||panelView!=null){
    if(!invokeNoArg(panel,closeMethod)&&!invokeNoArg(panel,fallbackMethod)){
     container.removeAllViews();container.setVisibility(View.GONE);
     try{panel.getClass().getField(openField).setBoolean(panel,false);}catch(Exception ignoredAgain){}
    }
   }
   holder.set(panel,null);
   return true;
  }catch(NoSuchFieldException ignored){return false;}
  catch(Exception e){android.util.Log.w("ZhuiMode2","detach panel "+panelField,e);return false;}
 }
 private static boolean invokeNoArg(Object target,String name){
  if(name==null)return false;
  try{target.getClass().getMethod(name).invoke(target);return true;}catch(Exception ignored){return false;}
 }
 private static boolean belongsToActivity(View view,Activity activity){
  Context current=view.getContext();
  while(current instanceof ContextWrapper){
   if(current instanceof Activity)return current==activity;
   current=((ContextWrapper)current).getBaseContext();
  }
  if(current instanceof Activity)return current==activity;
  return !view.isAttachedToWindow();
 }
 /** 缓存 NavBarService.u1 反射字段与系统栏资源 ID，避免 onMeasure 期间反复反射。 */
 private static volatile boolean navServiceResolved;
 private static volatile Field navServiceInstanceField;
 private static int cachedStatusBarResId=-1,cachedNavBarResId=-1;
 private static Object navBarService(){
  if(!navServiceResolved){
   synchronized(LegacyStyle.class){
    if(!navServiceResolved){
     try{navServiceInstanceField=Class.forName("com.xy.launcher.NavBarService").getField("u1");}catch(Exception ignored){navServiceInstanceField=null;}
     // 静态反射字段赋值完毕后再发布已解析标记，防止多线程读到未初始化字段。
     navServiceResolved=true;
    }
   }
  }
  if(navServiceInstanceField==null)return null;
  try{return navServiceInstanceField.get(null);}catch(Exception ignored){return null;}
 }
 static int dimension(Activity activity,String name,int fallback){
  int id;
  if("status_bar_height".equals(name)){if(cachedStatusBarResId<0)cachedStatusBarResId=activity.getResources().getIdentifier(name,"dimen","android");id=cachedStatusBarResId;}
  else if("navigation_bar_height".equals(name)){if(cachedNavBarResId<0)cachedNavBarResId=activity.getResources().getIdentifier(name,"dimen","android");id=cachedNavBarResId;}
  else id=activity.getResources().getIdentifier(name,"dimen","android");
  return id==0?fallback:activity.getResources().getDimensionPixelSize(id);
 }
 static int[] safeInsets(Activity activity,View view){
  int top=0,bottom=0,left=0,right=0;
  WindowInsets insets=view.getRootWindowInsets();
  if(insets!=null){top=insets.getSystemWindowInsetTop();bottom=insets.getSystemWindowInsetBottom();left=insets.getSystemWindowInsetLeft();right=insets.getSystemWindowInsetRight();}
  // 原版顶部触摸拦截层高 50dp、底栏车控条高 56dp，按较大值留出安全边距防止压盖底部指示器。
  if(navBarService()!=null){float density=activity.getResources().getDisplayMetrics().density;top=Math.max(top,Math.max(Math.round(50*density),dimension(activity,"status_bar_height",Math.round(24*density))));bottom=Math.max(bottom,Math.max(Math.round(56*density),dimension(activity,"navigation_bar_height",Math.round(48*density))));}
  return new int[]{left,top,right,bottom};
 }
}
