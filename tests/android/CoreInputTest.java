package com.xy.launcher.mode2;
import android.view.InputEvent;
import android.view.MotionEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=29)
public class CoreInputTest {
 @After public void clear(){CoreInput.begin("");}
 @Test public void modernGestureDoesNotStealHostPointers(){CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":12}}");assertFalse(CoreInput.shouldPilfer());}
 @Test public void legacyAndMalformedPacketsResetModernPolicy(){CoreInput.begin("{\"params\":{\"mode2Input\":true}}");CoreInput.begin("{\"params\":{\"mode2Input\":false}}");assertTrue(CoreInput.shouldPilfer());CoreInput.begin("malformed");assertTrue(CoreInput.shouldPilfer());}
 @Test public void anotherClientThreadRetainsLegacyPolicy()throws Exception{CoreInput.begin("{\"params\":{\"mode2Input\":true}}");AtomicBoolean legacy=new AtomicBoolean();Thread other=new Thread(()->legacy.set(CoreInput.shouldPilfer()));other.start();other.join();assertTrue(legacy.get());assertFalse(CoreInput.shouldPilfer());}
 public static class Injector {
  int calls,lastMode,lastPointerCount;boolean accept;MotionEvent last;long lastDownTime,lastEventTime;
  public boolean inject(MotionEvent event,int mode){calls++;last=event;lastMode=mode;lastDownTime=event.getDownTime();lastEventTime=event.getEventTime();lastPointerCount=event.getPointerCount();return accept;}
 }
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

 /** 显式声明 forceFocus:false 时，ACTION_DOWN 复用服务端缓存 taskId 跳过强制重查任务栈。 */
 @Test public void forceFocusFalseReusesCachedTaskFocus()throws Exception{
  com.xy.launcher.CoreService.display=-1;com.xy.launcher.CoreService.calls=0;com.xy.launcher.CoreService.lastRefresh=true;
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":22,\"forceFocus\":false}}");
  FocusedInjector target=new FocusedInjector();Method method=FocusedInjector.class.getMethod("inject",MotionEvent.class,int.class);
  MotionEvent down=MotionEvent.obtain(10,20,MotionEvent.ACTION_DOWN,4,5,0);
  try{assertEquals(true,CoreInput.inject(method,target,new Object[]{down,2}));}finally{down.recycle();}
  assertEquals(1,com.xy.launcher.CoreService.calls);
  assertFalse("forceFocus:false 必须透传 forceRefresh=false",com.xy.launcher.CoreService.lastRefresh);
 }

 /** 跨进程排队 500ms 的短点击应重锚时间轴并还原 60ms 真实按压时长，避免误判长按。 */
 @Test public void queuedTapRealignsTimelineWithoutFalseLongPress()throws Exception{
  Injector target=new Injector();target.accept=true;Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":7,\"downTime\":10000,\"eventTime\":10000}}");
  MotionEvent down=MotionEvent.obtain(10000,10500,MotionEvent.ACTION_DOWN,120,240,0);
  try{
   assertEquals(true,CoreInput.inject(method,target,new Object[]{down,2}));
   assertNotSame("排队超 30ms 必须重建对齐",down,target.last);
   assertEquals(10500L,target.lastDownTime);assertEquals(10500L,target.lastEventTime);
  }finally{down.recycle();}
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":7,\"downTime\":10000,\"eventTime\":10060}}");
  MotionEvent up=MotionEvent.obtain(10000,10580,MotionEvent.ACTION_UP,120,240,0);
  try{
   assertEquals(true,CoreInput.inject(method,target,new Object[]{up,2}));
   assertNotSame(up,target.last);
   assertEquals(10500L,target.lastDownTime);assertEquals(10560L,target.lastEventTime);
   assertEquals(60L,target.lastEventTime-target.lastDownTime);
  }finally{up.recycle();}
 }

 /** DOWN 与 UP 积压后几乎同时抵达服务端时，UP 时间戳不得超前服务端当前时间。 */
 @Test public void burstDownAndUpNeverInjectsFutureEventTime()throws Exception{
  Injector target=new Injector();target.accept=true;Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":7,\"downTime\":30000,\"eventTime\":30000}}");
  MotionEvent down=MotionEvent.obtain(30000,30600,MotionEvent.ACTION_DOWN,50,50,0);
  try{CoreInput.inject(method,target,new Object[]{down,2});assertEquals(30600L,target.lastDownTime);assertEquals(30600L,target.lastEventTime);}finally{down.recycle();}
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":7,\"downTime\":30000,\"eventTime\":30060}}");
  MotionEvent up=MotionEvent.obtain(30000,30605,MotionEvent.ACTION_UP,50,50,0);
  try{CoreInput.inject(method,target,new Object[]{up,2});assertEquals(30600L,target.lastDownTime);assertEquals(30605L,target.lastEventTime);}finally{up.recycle();}
 }

 /** 仅 UP 发生排队时，低延迟 DOWN 保持零分配直通，UP 保留原 downTime 并回调事件时间。 */
 @Test public void onlyUpQueuedPreservesOriginalDownTime()throws Exception{
  Injector target=new Injector();target.accept=true;Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":9,\"downTime\":20000,\"eventTime\":20000}}");
  MotionEvent down=MotionEvent.obtain(20000,20010,MotionEvent.ACTION_DOWN,80,90,0);
  try{CoreInput.inject(method,target,new Object[]{down,2});assertSame("低延迟 DOWN 必须零分配直通",down,target.last);}finally{down.recycle();}
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":9,\"downTime\":20000,\"eventTime\":20050}}");
  MotionEvent up=MotionEvent.obtain(20000,20550,MotionEvent.ACTION_UP,80,90,0);
  try{
   CoreInput.inject(method,target,new Object[]{up,2});
   assertNotSame(up,target.last);
   assertEquals(20000L,target.lastDownTime);assertEquals(20050L,target.lastEventTime);
  }finally{up.recycle();}
 }

 /** 真实 600ms 长按在无跨进程排队漂移时应原样直通，不被错误截短。 */
 @Test public void genuineLongPressIsPreservedIntact()throws Exception{
  Injector target=new Injector();target.accept=true;Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":9,\"downTime\":40000,\"eventTime\":40000}}");
  MotionEvent down=MotionEvent.obtain(40000,40008,MotionEvent.ACTION_DOWN,80,90,0);
  try{CoreInput.inject(method,target,new Object[]{down,2});assertSame(down,target.last);}finally{down.recycle();}
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":9,\"downTime\":40000,\"eventTime\":40600}}");
  MotionEvent up=MotionEvent.obtain(40000,40610,MotionEvent.ACTION_UP,80,90,0);
  try{CoreInput.inject(method,target,new Object[]{up,2});assertSame(up,target.last);assertEquals(610L,target.lastEventTime-target.lastDownTime);}finally{up.recycle();}
 }

 /** 多点触控在时间轴对齐重建后保留全部触点与一致的 downTime。 */
 @Test public void multiTouchPinchMaintainsPointersAndAlignedTimeline()throws Exception{
  Injector target=new Injector();target.accept=true;Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":7,\"downTime\":50000,\"eventTime\":50000}}");
  MotionEvent down=MotionEvent.obtain(50000,50200,MotionEvent.ACTION_DOWN,100,100,0);
  try{CoreInput.inject(method,target,new Object[]{down,2});assertEquals(50200L,target.lastDownTime);}finally{down.recycle();}
  MotionEvent.PointerProperties[] pp=new MotionEvent.PointerProperties[]{new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties()};
  pp[0].id=0;pp[1].id=1;
  MotionEvent.PointerCoords[] cc=new MotionEvent.PointerCoords[]{new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()};
  cc[0].x=100;cc[0].y=100;cc[1].x=300;cc[1].y=300;
  MotionEvent move=MotionEvent.obtain(50000,50260,MotionEvent.ACTION_MOVE,2,pp,cc,0,0,1f,1f,0,0,0,0);
  try{
   CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":7,\"downTime\":50000,\"eventTime\":50040}}");
   CoreInput.inject(method,target,new Object[]{move,2});
   assertEquals(2,target.lastPointerCount);assertEquals(50200L,target.lastDownTime);assertEquals(50240L,target.lastEventTime);
  }finally{move.recycle();}
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":7,\"downTime\":50000,\"eventTime\":50080}}");
  MotionEvent up=MotionEvent.obtain(50000,50300,MotionEvent.ACTION_UP,100,100,0);
  try{CoreInput.inject(method,target,new Object[]{up,2});assertEquals(50200L,target.lastDownTime);assertEquals(50280L,target.lastEventTime);}finally{up.recycle();}
 }

 private static final List<Integer> recordedDisplayIds=new ArrayList<>();
 public static void recordDisplayId(int id){recordedDisplayIds.add(id);}
 public static boolean slowFocus(int display,boolean refresh){
  com.xy.launcher.CoreService.Ν(display,refresh);
  ShadowSystemClock.advanceBy(Duration.ofMillis(180));
  return true;
 }

 /** 验证重建对齐事件必带目标 displayId，且 displayId<=0 时拒绝重建以防误投主屏。 */
 @Test public void rebuiltEventAppliesDisplayIdAndSkipsInvalidDisplayId()throws Exception{
  Injector target=new Injector();target.accept=true;Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);
  // 先触发反射解析，验证默认解析结果精确命中 InputEvent.setDisplayId(int)。
  CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":7,\"downTime\":70000,\"eventTime\":70000}}");
  MotionEvent warmup=MotionEvent.obtain(70000,70500,MotionEvent.ACTION_DOWN,10,10,0);
  try{CoreInput.inject(method,target,new Object[]{warmup,2});}finally{warmup.recycle();}
  Field displayMethodField=CoreInput.class.getDeclaredField("setDisplayIdMethod");
  displayMethodField.setAccessible(true);
  Method original=(Method)displayMethodField.get(null);
  assertEquals(InputEvent.class.getMethod("setDisplayId",int.class),original);

  recordedDisplayIds.clear();
  displayMethodField.set(null,CoreInputTest.class.getMethod("recordDisplayId",int.class));
  try{
   CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":11,\"downTime\":71000,\"eventTime\":71000}}");
   MotionEvent down=MotionEvent.obtain(71000,71500,MotionEvent.ACTION_DOWN,30,40,0);
   try{CoreInput.inject(method,target,new Object[]{down,2});assertNotSame(down,target.last);}finally{down.recycle();}
   CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":11,\"downTime\":71000,\"eventTime\":71050}}");
   MotionEvent up=MotionEvent.obtain(71000,71560,MotionEvent.ACTION_UP,30,40,0);
   try{CoreInput.inject(method,target,new Object[]{up,2});assertNotSame(up,target.last);}finally{up.recycle();}
   assertEquals("DOWN 与 UP 重建后均须回写 displayId=11",java.util.Arrays.asList(11,11),recordedDisplayIds);

   // displayId<=0 禁止重建，保持原事件直通。
   recordedDisplayIds.clear();
   CoreInput.begin("{\"params\":{\"mode2Input\":true,\"displayId\":0,\"downTime\":72000,\"eventTime\":72000}}");
   MotionEvent invalid=MotionEvent.obtain(72000,72500,MotionEvent.ACTION_DOWN,30,40,0);
   try{CoreInput.inject(method,target,new Object[]{invalid,2});assertSame(invalid,target.last);}finally{invalid.recycle();}
   assertTrue(recordedDisplayIds.isEmpty());
  }finally{
   displayMethodField.set(null,original);
  }
 }

 /** 验证聚焦 IPC 耗时在 focusMethod.invoke 之后重采并顺延时间轴，同时兼容 JSON 冒号后空格。 */
 @Test public void focusDelayIsIncludedInTimelineRealignmentAndSupportsSpacedJson()throws Exception{
  Injector target=new Injector();target.accept=true;Method method=Injector.class.getMethod("inject",MotionEvent.class,int.class);
  // 触发一次反射初始化后再注入耗时聚焦桩。
  com.xy.launcher.CoreService.display=-1;com.xy.launcher.CoreService.calls=0;com.xy.launcher.CoreService.lastRefresh=true;
  CoreInput.begin("{\"params\": {\"mode2Input\": true, \"displayId\": 7}}");
  MotionEvent init=MotionEvent.obtain(10,10,MotionEvent.ACTION_DOWN,1,1,0);
  try{CoreInput.inject(method,target,new Object[]{init,2});}finally{init.recycle();}

  Field focusField=CoreInput.class.getDeclaredField("focusMethod");
  focusField.setAccessible(true);
  Method originalFocus=(Method)focusField.get(null);
  focusField.set(null,CoreInputTest.class.getMethod("slowFocus",int.class,boolean.class));
  try{
   com.xy.launcher.CoreService.calls=0;com.xy.launcher.CoreService.lastRefresh=true;
   // 冒号后带空格 + forceFocus: false；原事件仅差 5ms，但聚焦耗时 180ms 使其总漂移达 185ms。
   CoreInput.begin("{\"params\": {\"mode2Input\": true, \"displayId\": 7, \"forceFocus\": false, \"downTime\": 60000, \"eventTime\": 60000}}");
   MotionEvent down=MotionEvent.obtain(60000,60005,MotionEvent.ACTION_DOWN,50,60,0);
   try{
    CoreInput.inject(method,target,new Object[]{down,2});
    assertEquals(1,com.xy.launcher.CoreService.calls);
    assertFalse("带空格的 forceFocus: false 必须生效",com.xy.launcher.CoreService.lastRefresh);
    assertNotSame("聚焦耗时 180ms 超过阈值后必须重锚时间轴",down,target.last);
    assertEquals(60185L,target.lastDownTime);
    assertEquals(60185L,target.lastEventTime);
   }finally{down.recycle();}

   CoreInput.begin("{\"params\": {\"mode2Input\": true, \"displayId\": 7, \"downTime\": 60000, \"eventTime\": 60050}}");
   MotionEvent up=MotionEvent.obtain(60000,60250,MotionEvent.ACTION_UP,50,60,0);
   try{
    CoreInput.inject(method,target,new Object[]{up,2});
    assertEquals(60185L,target.lastDownTime);
    assertEquals(60235L,target.lastEventTime);
    assertEquals("后续 UP 时长应精准还原为 50ms",50L,target.lastEventTime-target.lastDownTime);
   }finally{up.recycle();}
  }finally{
   focusField.set(null,originalFocus);
  }
 }

}
