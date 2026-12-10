package com.xy.launcher.mode2;
import android.view.MotionEvent;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=29)
public class CoreInputTest {
 @After public void clear(){CoreInput.begin("");}
 @Test public void modernGestureDoesNotStealHostPointers(){CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":12}}");assertFalse(CoreInput.shouldPilfer());}
 @Test public void legacyAndMalformedPacketsResetModernPolicy(){CoreInput.begin("{\"params\":{\"mode2Input\":true}}");CoreInput.begin("{\"params\":{\"mode2Input\":false}}");assertTrue(CoreInput.shouldPilfer());CoreInput.begin("malformed");assertTrue(CoreInput.shouldPilfer());}
 @Test public void anotherClientThreadRetainsLegacyPolicy()throws Exception{CoreInput.begin("{\"params\":{\"mode2Input\":true}}");AtomicBoolean legacy=new AtomicBoolean();Thread other=new Thread(()->legacy.set(CoreInput.shouldPilfer()));other.start();other.join();assertTrue(legacy.get());assertFalse(CoreInput.shouldPilfer());}
 public static class Injector {int calls,lastMode;boolean accept;MotionEvent last;public boolean inject(MotionEvent event,int mode){calls++;last=event;lastMode=mode;return accept;}}
 @Test public void realInjectionResultAndTerminalEventArePreserved()throws Exception{
  CoreInput.begin("{\"params\":{\"mode2Input\":true}}");Injector target=new Injector();Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);MotionEvent event=MotionEvent.obtain(10,20,MotionEvent.ACTION_UP,4,5,0);
  try{assertEquals(false,CoreInput.inject(method,target,new Object[]{event,2}));target.accept=true;assertEquals(true,CoreInput.inject(method,target,new Object[]{event,2}));assertEquals(2,target.calls);assertSame(event,target.last);assertEquals(MotionEvent.ACTION_UP,target.last.getActionMasked());}finally{event.recycle();}
 }
 @Test public void modernInjectionChecksAdmissionWithoutWaitingForAppHandling()throws Exception{
  Injector target=new Injector();target.accept=true;Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);
  CoreInput.begin("{\"params\":{\"mode2Input\":true}}");
  for(int action:new int[]{0,2,1,3}){MotionEvent event=MotionEvent.obtain(10,20,action,4,5,0);try{assertEquals(true,CoreInput.inject(method,target,new Object[]{event,2}));assertEquals("modern events must not wait for application completion",1,target.lastMode);assertSame(event,target.last);}finally{event.recycle();}}
  CoreInput.begin("");MotionEvent event=MotionEvent.obtain(10,20,0,4,5,0);try{CoreInput.inject(method,target,new Object[]{event,2});assertEquals("legacy callers retain synchronization",2,target.lastMode);}finally{event.recycle();}
 }

 public static class FocusedInjector {public boolean inject(MotionEvent event,int mode){return com.xy.launcher.CoreService.display==22;}}
 @Test public void coreTouchFocusesEmbeddedTaskBeforeDeliveringFirstDown()throws Exception{
  com.xy.launcher.CoreService.display=-1;com.xy.launcher.CoreService.calls=0;com.xy.launcher.CoreService.lastRefresh=false;CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":22}}");FocusedInjector target=new FocusedInjector();Method method=FocusedInjector.class.getMethod("inject",MotionEvent.class,int.class);
  for(int action:new int[]{0,2,1}){MotionEvent event=MotionEvent.obtain(10,20,action,4,5,0);try{assertEquals("embedded editor needs focus before its first click",true,CoreInput.inject(method,target,new Object[]{event,2}));}finally{event.recycle();}}
  assertEquals("do not refocus on every MOVE",1,com.xy.launcher.CoreService.calls);
  assertTrue("ACTION_DOWN 必须传 forceRefresh=true 刷新虚拟屏真实顶层任务",com.xy.launcher.CoreService.lastRefresh);
 }

}
