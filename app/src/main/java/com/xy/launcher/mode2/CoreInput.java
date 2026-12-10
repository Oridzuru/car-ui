package com.xy.launcher.mode2;

import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import java.lang.reflect.Method;
import org.json.JSONObject;

/** Bounded timing of the real Core injection, without retaining text or coordinates. */
public final class CoreInput {
 private static final ThreadLocal<JSONObject> packet=new ThreadLocal<>();
 private static int reports;
 public static void begin(String raw){
  packet.remove();
  try{JSONObject root=new JSONObject(raw);JSONObject params=root.optJSONObject("params");if(params!=null&&params.optBoolean("mode2Input"))packet.set(params);}catch(Exception ignored){}
 }
 public static Object inject(Method method,Object target,Object[] args) throws Exception {
  JSONObject input=packet.get();
  // 每次 ACTION_DOWN 强制刷新虚拟屏当前顶层任务焦点，避免切地图或全屏往返后命中旧 taskId 缓存。
  if(input!=null&&input.optInt("displayId",-1)>0&&args.length>0&&args[0] instanceof MotionEvent&&((MotionEvent)args[0]).getActionMasked()==MotionEvent.ACTION_DOWN){
   try{Class.forName("com.xy.launcher.CoreService").getMethod("Ν",int.class,boolean.class).invoke(null,input.optInt("displayId"),true);}
   catch(Exception error){Log.w("ZhuiCoreInput","embedded task focus",error);}
  }
  // WAIT_FOR_RESULT retains admission/focus checks, but does not serialize
  // every MOVE behind the application's rendering as WAIT_FOR_FINISH does.
  if(packet.get()!=null&&args.length>1&&Integer.valueOf(2).equals(args[1])){args=args.clone();args[1]=1;}
  long start=SystemClock.uptimeMillis();Object result=null;boolean completed=false;
  try{result=method.invoke(target,args);completed=true;return result;}
  finally{JSONObject p=packet.get();if(p!=null){long elapsed=SystemClock.uptimeMillis()-start;if(reports++<64||!completed||Boolean.FALSE.equals(result)||elapsed>200){
   MotionEvent event=args.length>0&&args[0] instanceof MotionEvent?(MotionEvent)args[0]:null;
   Log.i("ZhuiCoreInput","action="+(event==null?-1:event.getActionMasked())+" display="+p.optInt("displayId",-1)+" mode="+(args.length>1?args[1]:-1)+" elapsedMs="+elapsed+" eventAgeMs="+(event==null?-1:start-event.getEventTime())+" sourceAgeMs="+(start-p.optLong("eventTime",start))+" accepted="+(completed?result:"exception"));
  }}}
 }
 public static boolean shouldPilfer(){return packet.get()==null;}
 public static void pilfer(){if(shouldPilfer())try{Class.forName("com.xy.launcher.CoreService").getMethod("α").invoke(null);}catch(Exception error){Log.w("ZhuiCoreInput","legacy pilfer",error);}}
 private CoreInput(){}
}
