package com.xy.launcher.mode2;
import android.content.Context;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
/** 原版画中画所有权与系统栏临时隐藏门禁；不修改任何原版持久化偏好。 */
public final class LegacyPip {
 private static volatile Context context;
 private static volatile Boolean modern;
 private static volatile boolean dismissed,retainedFullscreen,barsHidden,legacyActivatedOnPage0;
 private static final AtomicInteger leases=new AtomicInteger();
 private LegacyPip(){}
 static void mode(Context owner,boolean value){context=owner.getApplicationContext();modern=value;if(value)LegacyTouch.cancelAll();}
 static void clearMode(){modern=null;legacyActivatedOnPage0=false;}
 /** 记录第 1 页曾激活旧画中画，用于滑回第 2 页时强制夺回被抢占的 singleTask 地图任务。 */
 static void markLegacyActivated(){legacyActivatedOnPage0=true;}
 static boolean consumeLegacyActivated(){boolean was=legacyActivatedOnPage0;legacyActivatedOnPage0=false;return was;}
 public static boolean allowed(Context owner){
  if(owner!=null)context=owner.getApplicationContext();
  if(leases.get()>0||dismissed||retainedFullscreen)return false;
  Boolean current=modern;if(current!=null)return !current;
  Context app=context;return app==null||!Policy.modern(app.getSharedPreferences("mode2_prefs",0).getString("desktop_mode","classic"));
 }
 static final class Lease implements AutoCloseable {
  private boolean closed;
  Lease(Context owner){context=owner.getApplicationContext();leases.incrementAndGet();LegacyTouch.cancelAll();}
  @Override public synchronized void close(){if(!closed){closed=true;leases.decrementAndGet();}}
 }
 static Lease acquire(Context owner){return new Lease(owner);}
 static void dismissHome(){dismissed=true;LegacyTouch.cancelAll();}
 static void cancelDismissHome(){dismissed=false;}
 static void retainFullscreen(){retainedFullscreen=true;LegacyTouch.cancelAll();}
 static boolean desktopReturned(Context owner){context=owner.getApplicationContext();boolean returning=dismissed||retainedFullscreen;dismissed=retainedFullscreen=false;return returning;}
 /** 退出智UI期间隐藏原版顶底悬浮栏，不改动原版设置项。 */
 public static boolean barsHidden(){return barsHidden;}
 static void hideBars(){barsHidden=true;}
 static boolean restoreBarsIfHidden(){if(!barsHidden)return false;barsHidden=false;return true;}
 /** 供 NavBarService 重建底栏(T0)或收起编辑器(φ)返回前统一收口隐藏，防止退出后悬浮栏复活。 */
 public static void syncBarsIfHidden(Object service){
  if(!barsHidden||service==null)return;
  try{service.getClass().getMethod("Κ").invoke(service);}catch(Exception error){android.util.Log.w("ZhuiMode2","sync hidden bars",error);}
 }
 /** 保留普通自启动与无关后台任务；拦截已最小化/退出或全屏期间拉回桌面。 */
 public static boolean homeCallbackAllowed(Context owner,int kind){if(owner!=null)context=owner.getApplicationContext();return kind>=0&&kind<3||leases.get()==0&&!dismissed&&!retainedFullscreen;}
 /** 拦截 BootReceiver 经 o/c7->o/d80 调度的延迟拉起 MainActivity 回调。 */
 public static boolean bootHomeAllowed(Context owner){if(owner!=null)context=owner.getApplicationContext();return leases.get()==0&&!dismissed&&!retainedFullscreen;}
 public static boolean cleanupCallbackAllowed(Context owner,int kind){return kind!=6||allowed(owner);}
 public static void closeHome(Context owner,android.content.Intent intent){if(allowed(owner))owner.startActivity(intent);}
 /** 切入第二桌面时隐藏已打开的原版画中画及其独立 SurfaceView，避免穿透或悬浮遮挡。 */
 static void suspendVisible(){
  try{
   Object manager=legacyManager();
   if(manager==null||!manager.getClass().getField("Θ").getBoolean(manager))return;
   boolean wasVisible=true;
   LegacyTouch.cancel(manager);
   try{
    boolean alreadyHidden=manager.getClass().getField("Ϋ").getBoolean(manager);
    wasVisible=!alreadyHidden;
    if(!alreadyHidden){
     Method hide=manager.getClass().getMethod("ΰ",boolean.class);
     hide.invoke(manager,true);
    }
   }catch(NoSuchFieldException|NoSuchMethodException ignored){}
   if(wasVisible)markLegacyActivated();
   try{
    Object surface=manager.getClass().getField("Ε").get(manager);
    if(surface instanceof View&&((View)surface).getVisibility()==View.VISIBLE)((View)surface).setVisibility(View.INVISIBLE);
   }catch(NoSuchFieldException ignored){}
  }catch(Exception error){android.util.Log.w("ZhuiMode2","suspend existing legacy PiP",error);}
 }
 /** 仅恢复已经处于开启状态的原版画中画；不创建新画中画，也不修改原版设置。 */
 static void restoreVisible(Context owner){
  if(!allowed(owner))return;
  try{
   Object manager=legacyManager();
   if(manager!=null&&manager.getClass().getField("Θ").getBoolean(manager)&&allowed(owner)){
    // 真实恢复可见旧画中画后才记录激活，避免无旧 PiP 的普通切页误触 reclaimTask。
    markLegacyActivated();
    try{
     Object surface=manager.getClass().getField("Ε").get(manager);
     if(surface instanceof View&&((View)surface).getVisibility()!=View.VISIBLE)((View)surface).setVisibility(View.VISIBLE);
    }catch(NoSuchFieldException ignored){}
    try{
     Field hidden=manager.getClass().getField("Ϋ");
     if(hidden.getBoolean(manager))manager.getClass().getMethod("ΰ",boolean.class).invoke(manager,false);
    }catch(NoSuchFieldException|NoSuchMethodException ignored){}
    // 显式切回旧版桌面时绕过原版自动恢复冷却时间。
    manager.getClass().getField("Π").setLong(manager,android.os.SystemClock.uptimeMillis()-2500L);
    manager.getClass().getMethod("Ο").invoke(manager);
   }
  }catch(Exception error){android.util.Log.w("ZhuiMode2","restore existing legacy PiP",error);}
 }
 private static Object legacyManager() throws Exception {
  Class<?> serviceType=Class.forName("com.xy.launcher.NavBarService");
  Object service=serviceType.getField("u1").get(null);
  return service==null?null:service.getClass().getField("β").get(service);
 }
 public static Runnable guard(Object service,Runnable action){return ()->{if(allowed(null)){markLegacyActivated();action.run();}else if(service instanceof com.xy.launcher.NavBarService)((com.xy.launcher.NavBarService)service).ϛ=false;};}
 public static boolean callbackAllowed(Context owner,int kind){return kind>=0&&kind<10&&kind!=3&&kind!=5||allowed(owner);}
 /** 焦点切换与原版 ADB 命令串行，确保 drain 同步覆盖最后一次焦点操作。 */
 public static void focus(Object manager,int display){synchronized(o.na.class){if(!allowed(null))return;markLegacyActivated();try{manager.getClass().getMethod("Ή",int.class).invoke(manager,display);}catch(Exception error){android.util.Log.w("ZhuiMode2","legacy focus",error);}}}
 /** 在非 UI 线程等待原版同步 ADB 锁释放。 */
 static void drain(){synchronized(o.na.class){}}
 /** 旧版工作线程在原版同步锁内校验所有权，并禁止强停地图进程。 */
 public static String execAdbCmd(String command,int timeout){
  synchronized(o.na.class){
   if(!allowed(null))return "Error: legacy PiP presentation suspended";
   if(command.startsWith("am start-activity "))markLegacyActivated();
   String[] words=command.trim().split("\\s+");String pkg=words[words.length-1].replace("'","").split("/",2)[0];
   if(Policy.isMap(pkg)){
    if(command.startsWith("am force-stop "))return "Skipped: keep navigation running";
    if(command.startsWith("am start-activity "))command=command.replace(" -S "," ");
   }
   return o.na.execAdbCmd(command,timeout);
  }
 }
}
