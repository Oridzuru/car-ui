package com.xy.launcher.mode2;

import android.os.Handler;
import android.view.MotionEvent;
import com.xy.launcher.ipc.CoreServiceClient;
import java.util.ArrayDeque;
import java.util.concurrent.*;

/** 原版无回执触摸快速通道：可超时回收单线程 + StringBuilder 零分配直拼 JSON + 高频 MOVE 免主线程投递。 */
final class CoreTouch {
 interface Listener {void accepted();void failed();}
 private static final class Sample {
  final String json;
  final int action;
  final int epoch;
  Sample(String j,int a,int e){json=j;action=a;epoch=e;}
 }
 private final Handler main;
 private final Listener listener;
 private final boolean modern;
 // 非空单线程执行器，允许核心线程超时回收：未触发 Core 回退时不启动 OS 线程，同时保持与单测反射兼容。
 private final ExecutorService io;
 private final ArrayDeque<Sample> queue=new ArrayDeque<>();
 private final StringBuilder jsonBuf=new StringBuilder(256);
 private String lastJson,pendingCancelJson;
 private boolean draining,accepting,closed,acceptedNotified;
 private int generation,awaitingConfirmation;
 CoreTouch(Handler main,Listener listener){this(main,listener,true);}
 CoreTouch(Handler main,Listener listener,boolean modern){
  this.main=main;this.listener=listener;this.modern=modern;
  ThreadPoolExecutor pool=new ThreadPoolExecutor(1,1,30L,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
  pool.allowCoreThreadTimeOut(true);
  this.io=pool;
 }
 synchronized boolean send(MotionEvent event,int displayId,int viewWidth,int viewHeight,int width,int height){
  return send(event,displayId,viewWidth,viewHeight,width,height,true);
 }
 synchronized boolean send(MotionEvent event,int displayId,int viewWidth,int viewHeight,int width,int height,boolean forceFocus){
  if(closed)return false;
  int masked=event.getActionMasked();
  if(masked==MotionEvent.ACTION_DOWN){if(accepting)cancel();generation++;accepting=true;acceptedNotified=false;}
  if(!accepting)return false;
  if(!CoreServiceClient.getInstance().isConnected()){CoreServiceClient.getInstance().connect();failure(generation);return false;}
  int count=event.getPointerCount();
  if(count>10){cancel();listener.failed();return false;}
  try{
   String params=buildParamsJson(event,displayId,viewWidth,viewHeight,width,height,count,masked==MotionEvent.ACTION_DOWN?forceFocus:true);
   lastJson=params;
   if(masked==MotionEvent.ACTION_MOVE&&!queue.isEmpty()&&queue.peekLast().action==MotionEvent.ACTION_MOVE)queue.removeLast();
   if(queue.size()>=32){cancel();listener.failed();return false;}
   queue.addLast(new Sample(params,event.getAction(),generation));
   if(masked==MotionEvent.ACTION_UP||masked==MotionEvent.ACTION_CANCEL)accepting=false;
   schedule();return true;
  }catch(Exception error){cancel();listener.failed();return false;}
 }
 /** 使用预分配 StringBuilder 与整数化定点格式直拼触摸 JSON，消除 60~120Hz MOVE 期间 Formatter/JSONObject 分配。 */
 private String buildParamsJson(MotionEvent event,int displayId,int viewWidth,int viewHeight,int width,int height,int count,boolean forceFocus){
  long downTime=event.getDownTime();
  // 保障客户端时间戳单调非负，配合 CoreInput 服务端跨进程排队时间轴对齐。
  long eventTime=Math.max(downTime,event.getEventTime());
  StringBuilder sb=jsonBuf;sb.setLength(0);
  sb.append("{\"displayId\":").append(displayId)
    .append(",\"action\":").append(event.getAction())
    .append(",\"downTime\":").append(downTime)
    .append(",\"eventTime\":").append(eventTime)
    .append(",\"mode2Input\":").append(modern);
  if(modern&&!forceFocus)sb.append(",\"forceFocus\":false");
  sb.append(",\"pointers\":[");
  for(int i=0;i<count;i++){
   if(i>0)sb.append(',');
   float x=Policy.coordinate(event.getX(i),viewWidth,width);
   float y=Policy.coordinate(event.getY(i),viewHeight,height);
   float p=event.getPressure(i);
   sb.append("{\"id\":").append(event.getPointerId(i)).append(",\"x\":");
   appendFixed2(sb,x);
   sb.append(",\"y\":");
   appendFixed2(sb,y);
   sb.append(",\"p\":");
   appendFixed2(sb,p);
   sb.append('}');
  }
  sb.append("]}");
  return sb.toString();
 }
 /** 零分配追加最多两位小数的浮点数，替代 String.format("%.2f") 避免每次触点正则解析与装箱。 */
 private static void appendFixed2(StringBuilder sb,float v){
  if(Float.isNaN(v)||Float.isInfinite(v)){sb.append('0');return;}
  long scaled=Math.round(v*100.0);
  if(scaled<0){sb.append('-');scaled=-scaled;}
  long whole=scaled/100;
  int frac=(int)(scaled%100);
  sb.append(whole);
  if(frac!=0){
   sb.append('.').append((char)('0'+frac/10));
   int tail=frac%10;
   if(tail!=0)sb.append((char)('0'+tail));
  }
 }
 private synchronized void schedule(){if(!draining&&!queue.isEmpty()){draining=true;io.execute(this::drain);}}
 private void drain(){
  while(true){
   final Sample sample;
   synchronized(this){
    if(pendingCancelJson!=null&&CoreServiceClient.getInstance().isConnected()){sample=new Sample(pendingCancelJson,MotionEvent.ACTION_CANCEL,generation);pendingCancelJson=null;}
    else sample=queue.pollFirst();
    if(sample==null){draining=false;return;}
   }
   try{
    CoreServiceClient client=CoreServiceClient.getInstance();
    if(!client.isConnected())throw new IllegalStateException("CoreService disconnected");
    client.sendRawDirect("{\"command\":\"injectTouch\",\"params\":"+sample.json+"}");
    if(!client.isConnected())throw new IllegalStateException("CoreService disconnected");
    int masked=sample.action&MotionEvent.ACTION_MASK;
    // 60~120Hz 高频 MOVE 在首触已通知上层后跳过主线程投递，保留 DOWN/POINTER/UP/CANCEL 完整异步确认与回滚语义。
    boolean needMainConfirm;
    synchronized(this){
     needMainConfirm=masked!=MotionEvent.ACTION_MOVE||!acceptedNotified;
     if(needMainConfirm)awaitingConfirmation++;
    }
    if(needMainConfirm){
     main.post(()->{synchronized(CoreTouch.this){try{
      if(closed)return;
      if(!client.isConnected()||client!=CoreServiceClient.getInstance()){pendingCancelJson=cancellation(sample.json);failure(generation);return;}
      if((masked==MotionEvent.ACTION_UP||masked==MotionEvent.ACTION_CANCEL)&&sample.json.equals(lastJson))lastJson=null;
      if(sample.epoch==generation&&masked!=MotionEvent.ACTION_CANCEL){acceptedNotified=true;listener.accepted();}
     }finally{awaitingConfirmation--;}}});
    }
   }catch(Throwable error){android.util.Log.w("ZhuiMode2","Core touch send failed",error);synchronized(this){pendingCancelJson=cancellation(sample.json);failure(generation);draining=false;}return;}
  }
 }
 private static String cancellation(String paramsJson){
  if(paramsJson==null)return null;
  int start=paramsJson.indexOf("\"action\":");
  if(start<0)return paramsJson;
  int valStart=start+9;
  int end=paramsJson.indexOf(',',valStart);
  if(end<0)end=paramsJson.indexOf('}',valStart);
  if(end<0)return paramsJson;
  return paramsJson.substring(0,valStart)+MotionEvent.ACTION_CANCEL+paramsJson.substring(end);
 }
 private synchronized void failure(int epoch){
  if(epoch!=generation)return;
  accepting=false;acceptedNotified=false;queue.clear();if(lastJson!=null)pendingCancelJson=cancellation(lastJson);lastJson=null;final int ticket=++generation;
  main.post(()->{synchronized(CoreTouch.this){if(!closed&&ticket==generation)listener.failed();}});
 }
 synchronized void cancel(){
  if(closed)return;
  generation++;accepting=false;acceptedNotified=false;
  if(lastJson==null){if(pendingCancelJson!=null&&CoreServiceClient.getInstance().isConnected()){queue.addLast(new Sample(pendingCancelJson,MotionEvent.ACTION_CANCEL,generation));pendingCancelJson=null;schedule();}return;}
  queue.clear();String cancelled=cancellation(lastJson);if(cancelled!=null)queue.addLast(new Sample(cancelled,MotionEvent.ACTION_CANCEL,generation));lastJson=null;schedule();
 }
 synchronized void close(){if(closed)return;cancel();closed=true;io.shutdown();}
 /** 切回 Binder 前确保前一段 Core 终结事件与写回校验完全结算。 */
 synchronized boolean settled(){return !closed&&!draining&&!accepting&&queue.isEmpty()&&lastJson==null&&pendingCancelJson==null&&awaitingConfirmation==0;}
}
