package com.xy.launcher.mode2;
import android.app.Activity;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import com.xy.launcher.ipc.CoreServiceClient;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=29)
@LooperMode(LooperMode.Mode.PAUSED)
public class LegacyTouchTest {
 public static class Manager {
  public boolean Θ=true,Ϋ;
  public int Η=2,ι=1000,κ=500;
  public SurfaceView Ε;
  public FrameLayout έ;
  public IBinder Μ,reconnected;
  public int connections;
  public void ͺ(){connections++;Μ=reconnected;}
 }
 private Activity activity;private ActivityController<Activity> lifecycle;private Manager manager;private View.OnTouchListener listener;
 private final List<Integer> original=new ArrayList<>();
 private Class<?> bridge()throws Exception{try{return Class.forName("com.xy.launcher.mode2.LegacyTouch");}catch(ClassNotFoundException missing){fail("Original PiP has no Core touch fallback");return null;}}
 private Object invoke(String name,Class<?>[] signature,Object...args)throws Exception{return bridge().getMethod(name,signature).invoke(null,args);}
 private Object field(Object owner,String name)throws Exception{Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
 private CoreTouch core()throws Exception{return (CoreTouch)field(listener,"core");}
 private ExecutorService io(CoreTouch core)throws Exception{return (ExecutorService)field(core,"io");}
 private void drain()throws Exception{CoreTouch core=core();if(core!=null){ExecutorService io=io(core);if(!io.isShutdown())io.submit(()->{}).get(3,TimeUnit.SECONDS);else assertTrue(io.awaitTermination(3,TimeUnit.SECONDS));}Shadows.shadowOf(Looper.getMainLooper()).idle();}
 private JSONObject params(int index)throws Exception{return new JSONObject(CoreServiceClient.direct.get(index)).getJSONObject("params");}
 private void input(int action,float x,float y){MotionEvent e=MotionEvent.obtain(10,20,action,x,y,0);try{assertTrue(listener.onTouch(manager.Ε,e));}finally{e.recycle();}}
 @Before public void setup()throws Exception{
  lifecycle=Robolectric.buildActivity(Activity.class).setup();activity=lifecycle.get();LegacyPip.mode(activity,false);LegacyPip.desktopReturned(activity);
  CoreServiceClient.connected=true;CoreServiceClient.direct.clear();CoreServiceClient.rejectDirectOnce=false;CoreServiceClient.asyncRejectDirectOnce=false;
  manager=new Manager();manager.Ε=new SurfaceView(activity);manager.Ε.layout(0,0,200,100);
  listener=(View.OnTouchListener)invoke("wrap",new Class<?>[]{Object.class,View.OnTouchListener.class},manager,(View.OnTouchListener)(v,e)->{original.add(e.getAction());return true;});
 }
 @After public void cleanup()throws Exception{if(listener!=null){CoreTouch old=core();invoke("release",new Class<?>[]{Object.class},manager);if(old!=null)assertTrue(io(old).awaitTermination(3,TimeUnit.SECONDS));Shadows.shadowOf(Looper.getMainLooper()).idle();}if(manager!=null&&manager.Ε.getHolder().getSurface()!=null)manager.Ε.getHolder().getSurface().release();LegacyPip.mode(activity,false);LegacyPip.desktopReturned(activity);if(lifecycle!=null)lifecycle.pause().stop().destroy();}
 @Test public void missingBinderForwardsRealScaledTap()throws Exception{
  input(0,40,20);input(1,40,20);drain();assertTrue(original.isEmpty());assertEquals(2,CoreServiceClient.direct.size());
  assertEquals(2,params(0).getInt("displayId"));assertEquals(0,params(0).getInt("action"));assertEquals(1,params(1).getInt("action"));assertEquals(10,params(0).getLong("downTime"));
  assertTrue("旧版 PiP 走 Core 回退必须携带 mode2Input=true",params(0).getBoolean("mode2Input"));
  assertEquals(200,params(0).getJSONArray("pointers").getJSONObject(0).getDouble("x"),.001);assertEquals(100,params(0).getJSONArray("pointers").getJSONObject(0).getDouble("y"),.001);
 }
 @Test public void originalBinderStaysOnOriginalChannelEvenIfItDies()throws Exception{
  manager.reconnected=new Binder();input(0,40,20);manager.Μ=null;input(2,60,30);input(1,60,30);drain();assertEquals(Arrays.asList(0,2,1),original);assertTrue(CoreServiceClient.direct.isEmpty());
 }
 @Test public void restoredBinderCannotSplitCoreGesture()throws Exception{
  input(0,40,20);manager.Μ=new Binder();input(2,60,30);input(1,60,30);drain();assertTrue(original.isEmpty());assertEquals(3,CoreServiceClient.direct.size());
  input(0,40,20);input(1,40,20);drain();assertEquals(Arrays.asList(0,1),original);assertEquals(3,CoreServiceClient.direct.size());
 }
 @Test public void restoredBinderWaitsUntilEarlierCoreTapHasDrained()throws Exception{
  input(0,40,20);drain();CountDownLatch release=new CountDownLatch(1);io(core()).execute(()->{try{release.await();}catch(InterruptedException ignored){}});
  try{input(1,40,20);manager.Μ=new Binder();input(0,60,30);input(1,60,30);assertTrue("queued Core UP must precede next gesture on the same display",original.isEmpty());release.countDown();drain();assertEquals(4,CoreServiceClient.direct.size());for(int i=0;i<4;i++)assertEquals(i%2,params(i).getInt("action"));}finally{release.countDown();}
 }
 @Test public void twoRapidCoreTapsPreserveBothTerminals()throws Exception{
  input(0,40,20);input(1,40,20);input(0,60,30);input(1,60,30);drain();assertEquals(4,CoreServiceClient.direct.size());for(int i=0;i<4;i++)assertEquals(i%2,params(i).getInt("action"));
 }
 @Test public void restoredBinderWaitsForCoreCancelMainThreadConfirmation()throws Exception{
  input(0,40,20);drain();invoke("cancel",new Class<?>[]{Object.class},manager);io(core()).submit(()->{}).get(3,TimeUnit.SECONDS);
  manager.Μ=new Binder();input(0,60,30);input(1,60,30);assertTrue("Core CANCEL has not yet passed its asynchronous write-failure check",original.isEmpty());drain();assertEquals(4,CoreServiceClient.direct.size());assertEquals(3,params(1).getInt("action"));assertEquals(0,params(2).getInt("action"));
 }
 @Test public void displayChangeCancelsOldGestureAndRequiresNewDown()throws Exception{
  input(0,40,20);drain();manager.Η=9;input(2,60,30);input(1,60,30);drain();assertEquals(2,CoreServiceClient.direct.size());assertEquals(3,params(1).getInt("action"));assertEquals(2,params(1).getInt("displayId"));
  input(0,40,20);input(1,40,20);drain();assertEquals(9,params(2).getInt("displayId"));assertEquals(0,params(2).getInt("action"));
 }
 @Test public void releaseDropsQueuedMoveAndEndsOldDisplayBeforeNextDown()throws Exception{
  input(0,40,20);drain();CoreTouch old=core();CountDownLatch release=new CountDownLatch(1);io(old).execute(()->{try{release.await();}catch(InterruptedException ignored){}});
  try{input(2,60,30);invoke("release",new Class<?>[]{Object.class},manager);manager.Η=9;release.countDown();assertTrue(io(old).awaitTermination(3,TimeUnit.SECONDS));Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(2,CoreServiceClient.direct.size());assertEquals(3,params(1).getInt("action"));
   input(2,70,30);assertEquals(2,CoreServiceClient.direct.size());input(0,40,20);input(1,40,20);drain();assertEquals(9,params(2).getInt("displayId"));assertEquals(0,params(2).getInt("action"));
  }finally{release.countDown();}
 }
 @Test public void modernModeCancelsAndBlocksForwardingUntilNewClassicDown()throws Exception{
  input(0,40,20);drain();LegacyPip.mode(activity,true);drain();input(2,60,30);input(1,60,30);drain();assertEquals(2,CoreServiceClient.direct.size());assertEquals(3,params(1).getInt("action"));
  LegacyPip.mode(activity,false);input(2,60,30);input(0,40,20);input(1,40,20);drain();assertEquals(4,CoreServiceClient.direct.size());
 }
 @Test public void fullscreenLeaseCancelsBothCoreAndOriginalGestures()throws Exception{
  input(0,40,20);drain();LegacyPip.Lease lease=LegacyPip.acquire(activity);drain();assertEquals(3,params(1).getInt("action"));input(1,40,20);lease.close();
  manager.Μ=new Binder();input(0,40,20);lease=LegacyPip.acquire(activity);assertEquals(Arrays.asList(0,3),original);lease.close();
 }
 @Test public void fullscreenCancelsTerminalEventStillQueuedOnCore()throws Exception{
  input(0,40,20);drain();CountDownLatch release=new CountDownLatch(1);io(core()).execute(()->{try{release.await();}catch(InterruptedException ignored){}});
  LegacyPip.Lease lease=null;try{input(1,40,20);lease=LegacyPip.acquire(activity);release.countDown();drain();assertEquals(2,CoreServiceClient.direct.size());assertEquals("queued UP must not complete a tap after fullscreen takes ownership",3,params(1).getInt("action"));}finally{release.countDown();if(lease!=null)lease.close();}
 }
 @Test public void disconnectNeverStartsBinderHalfwayAndNewDownRecovers()throws Exception{
  CoreServiceClient.connected=false;input(0,40,20);manager.Μ=new Binder();input(2,60,30);input(1,60,30);drain();assertTrue(original.isEmpty());assertTrue(CoreServiceClient.direct.isEmpty());
  CoreServiceClient.connected=true;manager.Μ=null;input(0,40,20);input(1,40,20);drain();assertEquals(2,CoreServiceClient.direct.size());
 }
 @Test public void hiddenOrZeroSizedPipNeverInjects()throws Exception{
  manager.Ϋ=true;input(0,40,20);input(1,40,20);manager.Ϋ=false;manager.Ε.layout(0,0,0,0);input(0,40,20);input(1,40,20);drain();assertTrue(original.isEmpty());assertTrue(CoreServiceClient.direct.isEmpty());
 }
}
