package com.xy.launcher.mode2;
import android.content.Context;
import android.os.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
/** 归属桌面生命周期的外部全屏启动器；支持无存活 Activity 时的一次性自动释放模式。 */
final class ExternalLaunch {
 /** 车机冷启动百兆地图可能需要数秒才提交首帧并触发源 Activity onStop()，给足宽裕窗口避免误拉回。 */
 static final long FULLSCREEN_STOP_TIMEOUT_MS=8000L;
 static final long FULLSCREEN_RECHECK_MS=4000L;
 private final Context context;private final boolean oneshot;
 private final Handler main=new Handler(Looper.getMainLooper());
 private final ExecutorService worker=createIdleWorker();private final SessionState state=new SessionState();
 private static ExecutorService createIdleWorker(){
  ThreadPoolExecutor pool=new ThreadPoolExecutor(1,1,30L,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
  pool.allowCoreThreadTimeOut(true);
  return pool;
 }
 private LegacyPip.Lease lease;private boolean closed;
 ExternalLaunch(Context context){this(context,false);}
 private ExternalLaunch(Context context,boolean oneshot){this.context=context;this.oneshot=oneshot;}
 /** 无存活 MainActivity 时使用，执行完毕后立即转交全屏保护并关闭线程池，避免线程和租约泄漏。 */
 static ExternalLaunch oneshot(Context context){return new ExternalLaunch(context.getApplicationContext(),true);}
 void open(String pkg,BooleanSupplier action,boolean ownerVisible){
  if(closed)return;state.select(pkg);int ticket=state.beginFullscreen();release();lease=LegacyPip.acquire(context);
  worker.execute(()->{LegacyPip.drain();main.post(()->{
   if(!state.current(ticket))return;boolean success=false;
   try{success=action.getAsBoolean();}catch(Throwable error){android.util.Log.w("ZhuiMode2","external launch",error);}
   if(!state.finishFullscreen(ticket,success))return;
   if(oneshot){
    if(success)LegacyPip.retainFullscreen();
    close(false);
    return;
   }
   if(!success)release();
   else if(!ownerVisible)state.desktopStopped();
   else main.postDelayed(()->{if(!closed&&state.fullscreenStalled(ticket)){state.cancelFullscreen();release();}},FULLSCREEN_STOP_TIMEOUT_MS);
  });if(oneshot)worker.shutdown();});
 }
 void stopped(){state.desktopStopped();if(!state.fullscreen())release();}
 boolean returned(){if(!state.desktopReturned())return false;release();return true;}
 void cancelFullscreen(){state.cancelFullscreen();release();}
 private void release(){if(lease!=null){lease.close();lease=null;}}
 void close(){close(false);}
 void close(boolean retainPresentation){if(closed)return;if(retainPresentation&&state.fullscreen())LegacyPip.retainFullscreen();closed=true;state.close();release();main.removeCallbacksAndMessages(null);worker.shutdownNow();}
}
