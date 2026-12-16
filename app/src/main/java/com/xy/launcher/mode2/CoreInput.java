package com.xy.launcher.mode2;

import android.os.SystemClock;
import android.util.Log;
import android.view.InputEvent;
import android.view.MotionEvent;
import java.lang.reflect.Method;

/** 轻量级 Core 触摸注入诊断、焦点前置与时间轴自愈：复用 ThreadLocal 零分配解析，并在跨进程排队超 30ms 时重对齐 MotionEvent 防止短点击误判长按。 */
public final class CoreInput {
 private static final long TIMELINE_DRIFT_THRESHOLD_MS=30L;
 private static final class Meta {
  boolean active;
  boolean forceFocus;
  boolean gestureShifted;
  int displayId;
  long downTime;
  long eventTime;
  long gestureClientDown=Long.MIN_VALUE;
  long gestureServerDown;
  long gestureLastEvent;
  MotionEvent.PointerProperties[][] propsPool;
  MotionEvent.PointerCoords[][] coordsPool;
 }
 private static final Integer WAIT_FOR_RESULT=1;
 // 复用每线程 Meta 实例，避免 60~120Hz 触摸路径反复 new Meta() 与 ThreadLocal remove/set。
 private static final ThreadLocal<Meta> packet=new ThreadLocal<Meta>(){@Override protected Meta initialValue(){return new Meta();}};
 private static volatile boolean reflectionResolved;
 private static volatile Method focusMethod,pilferMethod,setDisplayIdMethod;
 private static int reports;

 private static void ensureMethods(){
  if(reflectionResolved)return;
  synchronized(CoreInput.class){
   if(reflectionResolved)return;
   try{
    Class<?> core=Class.forName("com.xy.launcher.CoreService");
    focusMethod=core.getMethod("Ν",int.class,boolean.class);
    pilferMethod=core.getMethod("α");
   }catch(Exception ignored){}
   try{setDisplayIdMethod=InputEvent.class.getMethod("setDisplayId",int.class);}catch(Exception ignored){setDisplayIdMethod=null;}
   // 全部静态反射字段赋值完毕后再通过 volatile 写安全发布给其他连接线程。
   reflectionResolved=true;
  }
 }

 /** 轻量字符串扫描替代每帧 new JSONObject(raw)，兼容冒号后空格，识别 mode2Input=true 并提取 displayId/downTime/eventTime/forceFocus。 */
 public static void begin(String raw){
  Meta meta=packet.get();
  if(raw==null||raw.isEmpty()||!parseBooleanField(raw,"\"mode2Input\":",false)){
   meta.active=false;
   return;
  }
  meta.active=true;
  meta.displayId=(int)parseLongField(raw,"\"displayId\":",-1L);
  meta.downTime=parseLongField(raw,"\"downTime\":",-1L);
  meta.eventTime=parseLongField(raw,"\"eventTime\":",-1L);
  // 未显式声明 forceFocus:false 时默认强制刷新，确保首触、切地图、全屏往返与单测行为完全一致。
  meta.forceFocus=parseBooleanField(raw,"\"forceFocus\":",true);
 }

 private static boolean parseBooleanField(String raw,String key,boolean fallback){
  int idx=raw.indexOf(key);
  if(idx<0)return fallback;
  int i=idx+key.length(),len=raw.length();
  while(i<len&&raw.charAt(i)==' ')i++;
  if(raw.startsWith("true",i))return true;
  if(raw.startsWith("false",i))return false;
  return fallback;
 }

 private static long parseLongField(String raw,String key,long fallback){
  int idx=raw.indexOf(key);
  if(idx<0)return fallback;
  int i=idx+key.length(),len=raw.length();
  while(i<len&&raw.charAt(i)==' ')i++;
  boolean neg=false;
  if(i<len&&raw.charAt(i)=='-'){neg=true;i++;}
  long val=0;boolean digits=false;
  while(i<len){
   char c=raw.charAt(i);
   if(c<'0'||c>'9')break;
   digits=true;val=val*10+(c-'0');i++;
  }
  return digits?(neg?-val:val):fallback;
 }

 /**
  * 校正原版 CoreService 用客户端旧 downTime 混拼服务端当前 uptimeMillis() 引发的时间轴撕裂：
  * 仅当跨进程排队拉长超过 30ms 或倒挂时才重建对齐事件（全程保持同手势 downTime 一致且 eventTime 不超前 now），正常低延迟路径零分配。
  */
 private static MotionEvent alignTimeline(MotionEvent ev,Meta input,long now){
  if(input.downTime<0||input.eventTime<input.downTime)return null;
  int masked=ev.getActionMasked();
  long clientSpan=input.eventTime-input.downTime;
  long actualSpan=now-ev.getDownTime();
  boolean drifted=actualSpan-clientSpan>TIMELINE_DRIFT_THRESHOLD_MS||actualSpan<0L;
  long alignedDown,alignedEvent;
  boolean needRebuild=false;
  if(masked==MotionEvent.ACTION_DOWN){
   input.gestureClientDown=input.downTime;
   if(drifted){
    ensureMethods();
    if(setDisplayIdMethod!=null&&input.displayId>0){
     input.gestureShifted=true;
     input.gestureServerDown=now;
     input.gestureLastEvent=now;
     alignedDown=now;
     alignedEvent=now;
     needRebuild=true;
    }else{
     input.gestureShifted=false;
     input.gestureServerDown=ev.getDownTime();
     input.gestureLastEvent=now;
     alignedDown=ev.getDownTime();
     alignedEvent=now;
    }
   }else{
    input.gestureShifted=false;
    input.gestureServerDown=ev.getDownTime();
    input.gestureLastEvent=now;
    alignedDown=ev.getDownTime();
    alignedEvent=now;
   }
  }else if(input.downTime==input.gestureClientDown){
   if(input.gestureShifted){
    alignedDown=input.gestureServerDown;
    alignedEvent=Math.max(input.gestureLastEvent,Math.min(now,alignedDown+clientSpan));
    input.gestureLastEvent=alignedEvent;
    needRebuild=true;
   }else if(drifted){
    ensureMethods();
    alignedDown=ev.getDownTime();
    alignedEvent=Math.max(input.gestureLastEvent,Math.min(now,alignedDown+clientSpan));
    input.gestureLastEvent=alignedEvent;
    needRebuild=alignedEvent!=now&&setDisplayIdMethod!=null&&input.displayId>0;
   }else{
    if(now>input.gestureLastEvent)input.gestureLastEvent=now;
    alignedDown=ev.getDownTime();
    alignedEvent=now;
   }
  }else{
   alignedDown=ev.getDownTime();
   alignedEvent=now;
  }
  if(masked==MotionEvent.ACTION_UP||masked==MotionEvent.ACTION_CANCEL){
   input.gestureShifted=false;
   input.gestureClientDown=Long.MIN_VALUE;
  }
  if(!needRebuild)return null;
  int count=ev.getPointerCount();
  if(count<=0||count>10)return null;
  if(input.propsPool==null){
   input.propsPool=new MotionEvent.PointerProperties[11][];
   input.coordsPool=new MotionEvent.PointerCoords[11][];
  }
  if(input.propsPool[count]==null){
   MotionEvent.PointerProperties[] pp=new MotionEvent.PointerProperties[count];
   MotionEvent.PointerCoords[] cc=new MotionEvent.PointerCoords[count];
   for(int i=0;i<count;i++){pp[i]=new MotionEvent.PointerProperties();cc[i]=new MotionEvent.PointerCoords();}
   input.propsPool[count]=pp;input.coordsPool[count]=cc;
  }
  MotionEvent.PointerProperties[] pp=input.propsPool[count];
  MotionEvent.PointerCoords[] cc=input.coordsPool[count];
  for(int i=0;i<count;i++){ev.getPointerProperties(i,pp[i]);ev.getPointerCoords(i,cc[i]);}
  MotionEvent rebuilt=MotionEvent.obtain(alignedDown,alignedEvent,ev.getAction(),count,pp,cc,ev.getMetaState(),ev.getButtonState(),ev.getXPrecision(),ev.getYPrecision(),ev.getDeviceId(),ev.getEdgeFlags(),ev.getSource(),ev.getFlags());
  try{
   setDisplayIdMethod.invoke(rebuilt,input.displayId);
   return rebuilt;
  }catch(Exception error){
   rebuilt.recycle();
   if(masked==MotionEvent.ACTION_DOWN)input.gestureShifted=false;
   Log.w("ZhuiCoreInput","align setDisplayId failed",error);
   return null;
  }
 }

 public static Object inject(Method method,Object target,Object[] args) throws Exception {
  Meta input=packet.get();
  boolean active=input.active;
  MotionEvent rebuilt=null;
  boolean clonedArgs=false;
  if(active&&args.length>0&&args[0] instanceof MotionEvent){
   MotionEvent ev=(MotionEvent)args[0];
   long focusElapsed=0L;
   // ACTION_DOWN 按 forceFocus 决定强制重查任务栈或复用 CoreService 缓存 taskId，降低连续操作 IPC 延迟。
   if(input.displayId>0&&ev.getActionMasked()==MotionEvent.ACTION_DOWN){
    ensureMethods();
    if(focusMethod!=null){
     long focusStart=SystemClock.uptimeMillis();
     try{focusMethod.invoke(null,input.displayId,input.forceFocus);}
     catch(Exception error){Log.w("ZhuiCoreInput","embedded task focus",error);}
     // 聚焦调用完成后立即采样耗时并顺延对齐基准，避免同步切焦点耗时拖长首触时间轴。
     focusElapsed=Math.max(0L,SystemClock.uptimeMillis()-focusStart);
    }
   }
   rebuilt=alignTimeline(ev,input,ev.getEventTime()+focusElapsed);
   if(rebuilt!=null){args=args.clone();clonedArgs=true;args[0]=rebuilt;}
  }
  // WAIT_FOR_RESULT 保留准入与焦点校验，但不像 WAIT_FOR_FINISH 那样阻塞等待应用逐帧渲染。
  if(active&&args.length>1&&args[1] instanceof Integer&&((Integer)args[1])==2){if(!clonedArgs){args=args.clone();}args[1]=WAIT_FOR_RESULT;}
  long start=active?SystemClock.uptimeMillis():0L;Object result=null;boolean completed=false;
  try{result=method.invoke(target,args);completed=true;return result;}
  finally{
   if(active){
    long elapsed=SystemClock.uptimeMillis()-start;
    if(reports++<64||!completed||Boolean.FALSE.equals(result)||elapsed>200){
     MotionEvent event=args.length>0&&args[0] instanceof MotionEvent?(MotionEvent)args[0]:null;
     long srcTime=input.eventTime>=0?input.eventTime:start;
     Log.i("ZhuiCoreInput","action="+(event==null?-1:event.getActionMasked())+" display="+input.displayId+" mode="+(args.length>1?args[1]:-1)+" elapsedMs="+elapsed+" eventAgeMs="+(event==null?-1:start-event.getEventTime())+" sourceAgeMs="+(start-srcTime)+" aligned="+(rebuilt!=null)+" accepted="+(completed?result:"exception"));
    }
   }
   if(rebuilt!=null)rebuilt.recycle();
  }
 }

 public static boolean shouldPilfer(){return !packet.get().active;}

 public static void pilfer(){
  if(!shouldPilfer())return;
  ensureMethods();
  if(pilferMethod!=null){
   try{pilferMethod.invoke(null);}
   catch(Exception error){Log.w("ZhuiCoreInput","legacy pilfer",error);}
  }
 }
 private CoreInput(){}
}
