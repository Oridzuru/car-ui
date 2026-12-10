package com.xy.launcher.mode2;

import android.os.Handler;
import android.view.MotionEvent;
import com.xy.launcher.ipc.CoreServiceClient;
import java.util.ArrayDeque;
import java.util.concurrent.*;
import org.json.*;

/** Original no-reply touch fast path, serialized off the UI thread. */
final class CoreTouch {
 interface Listener {void accepted();void failed();}
 private static final class Sample {final JSONObject params;final int epoch;Sample(JSONObject p,int e){params=p;epoch=e;}}
 private final Handler main;
 private final Listener listener;
 private final boolean modern;
 private final ExecutorService io=Executors.newSingleThreadExecutor();
 private final ArrayDeque<Sample> queue=new ArrayDeque<>();
 private JSONObject last,pendingCancel;
 private boolean draining,accepting,closed;
 private int generation,awaitingConfirmation;
 CoreTouch(Handler main,Listener listener){this(main,listener,true);}
 CoreTouch(Handler main,Listener listener,boolean modern){this.main=main;this.listener=listener;this.modern=modern;}
 synchronized boolean send(MotionEvent event,int displayId,int viewWidth,int viewHeight,int width,int height){
  if(closed)return false;
  if(event.getActionMasked()==MotionEvent.ACTION_DOWN){if(accepting)cancel();generation++;accepting=true;}
  if(!accepting)return false;
  if(!CoreServiceClient.getInstance().isConnected()){CoreServiceClient.getInstance().connect();failure(generation);return false;}
  if(event.getPointerCount()>10){cancel();listener.failed();return false;}
  try{
   JSONObject params=new JSONObject().put("displayId",displayId).put("action",event.getAction()).put("downTime",event.getDownTime()).put("eventTime",event.getEventTime()).put("mode2Input",modern);
   JSONArray pointers=new JSONArray();
   for(int i=0;i<event.getPointerCount();i++)pointers.put(new JSONObject().put("id",event.getPointerId(i)).put("x",Policy.coordinate(event.getX(i),viewWidth,width)).put("y",Policy.coordinate(event.getY(i),viewHeight,height)).put("p",event.getPressure(i)));
   params.put("pointers",pointers);last=params;
   if(event.getActionMasked()==MotionEvent.ACTION_MOVE&&!queue.isEmpty()&&queue.peekLast().params.optInt("action")==MotionEvent.ACTION_MOVE)queue.removeLast();
   if(queue.size()>=32){cancel();listener.failed();return false;}
   queue.addLast(new Sample(params,generation));
   if(event.getActionMasked()==MotionEvent.ACTION_UP||event.getActionMasked()==MotionEvent.ACTION_CANCEL)accepting=false;
   schedule();return true;
  }catch(Exception error){cancel();listener.failed();return false;}
 }
 private synchronized void schedule(){if(!draining&&!queue.isEmpty()){draining=true;io.execute(this::drain);}}
 private void drain(){
  while(true){
   final Sample sample;
   synchronized(this){if(pendingCancel!=null&&CoreServiceClient.getInstance().isConnected()){sample=new Sample(pendingCancel,generation);pendingCancel=null;}else sample=queue.pollFirst();if(sample==null){draining=false;return;}}
   try{
    CoreServiceClient client=CoreServiceClient.getInstance();
    if(!client.isConnected())throw new IllegalStateException("CoreService disconnected");
    // Original qd.run recognizes this exact prefix and injects immediately, without a response.
    // sendRawDirect writes on this worker; shared PrintWriter.println is internally synchronized.
    client.sendRawDirect("{\"command\":\"injectTouch\",\"params\":"+sample.params.toString()+"}");
    if(!client.isConnected())throw new IllegalStateException("CoreService disconnected");
    // The original client posts PrintWriter failures to this same main queue.
    // Confirm after that callback, retaining a terminal cancellation on failure.
    synchronized(this){awaitingConfirmation++;}
    main.post(()->{synchronized(CoreTouch.this){try{
     if(closed)return;
     if(!client.isConnected()||client!=CoreServiceClient.getInstance()){pendingCancel=cancellation(sample.params);failure(generation);return;}
     int action=sample.params.optInt("action")&MotionEvent.ACTION_MASK;
     if((action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)&&last==sample.params)last=null;
     if(sample.epoch==generation&&action!=MotionEvent.ACTION_CANCEL)listener.accepted();
    }finally{awaitingConfirmation--;}}});
   }catch(Throwable error){android.util.Log.w("ZhuiMode2","Core touch send failed",error);synchronized(this){pendingCancel=cancellation(sample.params);failure(generation);draining=false;}return;}
  }
 }
 private static JSONObject cancellation(JSONObject params){try{return new JSONObject(params.toString()).put("action",MotionEvent.ACTION_CANCEL);}catch(Exception ignored){return null;}}
 private synchronized void failure(int epoch){
  if(epoch!=generation)return;
  accepting=false;queue.clear();if(last!=null)pendingCancel=cancellation(last);last=null;final int ticket=++generation;
  main.post(()->{synchronized(CoreTouch.this){if(!closed&&ticket==generation)listener.failed();}});
 }
 synchronized void cancel(){
  if(closed)return;
  generation++;accepting=false;
  if(last==null){if(pendingCancel!=null&&CoreServiceClient.getInstance().isConnected()){queue.addLast(new Sample(pendingCancel,generation));pendingCancel=null;schedule();}return;} // Keep a cancellation already queued by an earlier lifecycle callback.
  queue.clear();try{JSONObject params=new JSONObject(last.toString()).put("action",MotionEvent.ACTION_CANCEL);queue.addLast(new Sample(params,generation));}catch(Exception ignored){}last=null;schedule();
 }
 synchronized void close(){if(closed)return;cancel();closed=true;io.shutdown();}
 /** A new Binder gesture must not overtake an earlier Core terminal or write check. */
 synchronized boolean settled(){return !closed&&!draining&&!accepting&&queue.isEmpty()&&last==null&&pendingCancel==null&&awaitingConfirmation==0;}
}
