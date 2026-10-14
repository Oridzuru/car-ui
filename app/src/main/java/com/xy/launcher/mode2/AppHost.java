package com.xy.launcher.mode2;

import android.app.Activity;
import android.content.*;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.*;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import com.xy.launcher.ipc.CoreServiceClient;
import java.util.concurrent.*;

/** One external application, one display, one input stream. Never force-stops an app. */
final class AppHost extends FrameLayout implements SurfaceHolder.Callback, View.OnTouchListener {
 private final Activity activity;
 private final SurfaceView surface;
 private final View placeholder;
 private final TextView message;
 private final Handler main=new Handler(Looper.getMainLooper());
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private final SessionState state=new SessionState();
 private VirtualDisplay display;
 private IBinder injector;
 private String target;
 private int width,height,dpi,displayId=-1;
 private float uiScale=1f;
 private volatile boolean closed,active=true;
 private boolean gesture,useCore;
 private final CoreTouch coreTouch=new CoreTouch(new Handler(Looper.getMainLooper()),new CoreTouch.Listener(){
  public void accepted(){if(!closed&&active&&state.started())ready();}
  public void failed(){if(!closed&&active&&state.started())touchFailure();}
 });
 private MotionEvent lastEvent;
 private String deferredUri;
 private Runnable onStarted;

 AppHost(Activity activity){
  super(activity);this.activity=activity;setBackgroundColor(Color.rgb(226,233,231));
  surface=new SurfaceView(activity);surface.getHolder().setFormat(-1);surface.getHolder().addCallback(this);
  surface.setOnTouchListener(this);surface.setFocusable(true);surface.setFocusableInTouchMode(true);
  addView(surface,new FrameLayout.LayoutParams(-1,-1));
  placeholder=new View(activity);addView(placeholder,new FrameLayout.LayoutParams(-1,-1));
  message=new TextView(activity){@Override protected void onMeasure(int w,int h){int limit=MeasureSpec.getSize(h);setTextSize(limit>0&&limit<dp(100)?12:15);setMaxLines(limit>0?Math.max(1,Math.min(6,(int)((limit-getCompoundPaddingTop()-getCompoundPaddingBottom())/getPaint().getFontSpacing()))):6);super.onMeasure(w,h);}};message.setTextColor(Color.rgb(44,65,59));message.setTextSize(15);message.setGravity(Gravity.CENTER);message.setIncludeFontPadding(false);message.setEllipsize(android.text.TextUtils.TruncateAt.END);
  message.setPadding(dp(8),dp(6),dp(8),dp(6));
  GradientDrawable panel=new GradientDrawable();panel.setColor(0xeeedf3ef);panel.setCornerRadius(dp(16));message.setBackground(panel);
  FrameLayout.LayoutParams note=new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER);note.setMargins(dp(6),dp(6),dp(6),dp(6));
  addView(message,note);refreshTheme((getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES);status("选择应用后显示实时画面");
 }
 void refreshTheme(boolean dark){
  placeholder.setBackgroundColor(dark?0xff142238:0xffdee8f3);
  setBackgroundColor(dark?0xff142238:0xffdee8f3);setClipToOutline(true);android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();shape.setColor(dark?0xff142238:0xffdee8f3);shape.setCornerRadius(dp(18));setBackground(shape);
  message.setTextColor(dark?0xffedf5ff:0xff203b53);message.setTextSize(15);android.graphics.drawable.GradientDrawable glass=new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,dark?new int[]{0xee344963,0xe61b2a42}:new int[]{0xf4ffffff,0xe8e1edf8});glass.setCornerRadius(dp(18));glass.setStroke(dp(1),dark?0x7088b7db:0xeeffffff);message.setBackground(glass);
 }
 private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
 void select(String pkg){
  if(closed)return;
  if(pkg==null||pkg.isEmpty()){status("尚未选择应用");return;}
  if(!pkg.equals(target)){cancelGesture();target=pkg;deferredUri=null;state.select(pkg);status("正在准备应用画面…");}
  ensureDisplay();launchIfNeeded();
 }
 void setUiScale(float value){
  if(closed)return;float next=Policy.mapScale(value);if(next==uiScale)return;cancelGesture();uiScale=next;ensureDisplay();
 }
 void setActive(boolean next){
  if(closed)return;
  if(!next){active=false;cancelGesture();state.cancelPending();deferredUri=null;}
  else if(!active){active=true;configureIme();ensureDisplay();}
 }
 void openFullscreen(Runnable action){
  if(closed)return;setActive(false);state.retry();final int ticket=state.token();status("正在打开全屏…");
  // Drain an already-issued ADB launch before main-display startActivity, so it cannot pull the task back.
  worker.execute(()->main.post(()->{if(state.current(ticket)){ready();action.run();}}));
 }
 String target(){return target;}
 int displayId(){return displayId;}
 boolean isStarted(){return state.started();}
 void setOnStarted(Runnable action){onStarted=action;}
 private void status(String text){if(closed)return;message.setText(text);message.setContentDescription(text);placeholder.setVisibility(state.started()?GONE:VISIBLE);message.setVisibility(VISIBLE);message.bringToFront();}
 private void ready(){if(!closed){placeholder.setVisibility(GONE);message.setVisibility(GONE);}}
 private void fail(String where,Throwable error){Log.w("ZhuiMode2",where,error);status(error!=null&&"ADB 无响应".equals(error.getMessage())?"桌面 ADB 未连接\n请先完成原版 ADB 授权\n或使用“全屏打开”":where+"\n可点“重试”，或打开全屏");}
 @Override public void surfaceCreated(SurfaceHolder holder){ensureDisplay();}
 @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){
  if(closed||w<100||h<100)return;
  if(width!=w||height!=h)cancelGesture();
  ensureDisplay();
 }
 @Override public void surfaceDestroyed(SurfaceHolder holder){
  cancelGesture();if(display!=null)try{display.setSurface(null);}catch(Exception e){Log.w("ZhuiMode2","detach",e);}
 }
 private void ensureDisplay(){
  if(closed||!active||surface.getWidth()<100||surface.getHeight()<100||surface.getHolder().getSurface()==null||!surface.getHolder().getSurface().isValid())return;
  int nextWidth=surface.getWidth(),nextHeight=surface.getHeight(),nextDpi=Policy.displayDensity(getResources().getDisplayMetrics().densityDpi,uiScale);
  if(display!=null){
   try{
    if(width!=nextWidth||height!=nextHeight||dpi!=nextDpi){cancelGesture();display.resize(nextWidth,nextHeight,nextDpi);width=nextWidth;height=nextHeight;dpi=nextDpi;}
    display.setSurface(surface.getHolder().getSurface());launchIfNeeded();
   }catch(Exception e){fail("画面调整或重新绑定失败",e);}return;
  }
  width=nextWidth;height=nextHeight;
  dpi=nextDpi;
  DisplayManager manager=(DisplayManager)activity.getSystemService(Context.DISPLAY_SERVICE);
  Throwable last=null;
  for(int flags:new int[]{7179,3083,2059,2058,10}){
   try{display=manager.createVirtualDisplay("Zhui-Mode2-"+System.identityHashCode(this),width,height,dpi,surface.getHolder().getSurface(),flags);if(display!=null)break;}
   catch(Exception e){last=e;}
  }
  if(display==null){fail("系统未允许创建应用显示区",last==null?new IllegalStateException("VirtualDisplay unavailable"):last);return;}
  displayId=display.getDisplay().getDisplayId();
  configureIme();
  launchIfNeeded();
 }
 private void configureIme(){if(displayId<0)return;
  try{if(!CoreServiceClient.getInstance().isConnected())CoreServiceClient.getInstance().connect();CoreServiceClient.getInstance().sendRaw("{\"command\":\"setDisplayImePolicy\",\"params\":{\"displayId\":"+displayId+",\"policy\":0}}");}catch(Throwable e){Log.w("ZhuiMode2","IME policy",e);}
 }
 private String component(String pkg){
  // This exported Activity was read from the supplied 8.1.0.600185 clone manifest.
  if(Policy.CLONE.equals(pkg))return pkg+"/com.autonavi.amapauto.MainMapActivity";
  Intent intent=activity.getPackageManager().getLaunchIntentForPackage(pkg);
  if(intent==null||intent.getComponent()==null)throw new IllegalStateException("应用未安装或没有启动入口");
  return intent.getComponent().flattenToString();
 }
 private void launchIfNeeded(){
  if(closed||!active||displayId<0||target==null)return;
  final int ticket=state.begin();if(ticket<0)return;
  final String pkg=target;final int id=displayId;
  status("正在打开 "+label(pkg)+"…\n首次使用需先完成原版的 ADB 与辅助功能授权");
  worker.execute(()->{
   try{
    String component=component(pkg);
    if(!state.current(ticket))return;
    String result=o.na.execAdbCmd("am start-activity -W --display "+id+" -n "+Policy.quote(component),7000);
    if(result==null||(!result.contains("Status: ok")&&!result.contains("Warning: Activity not started")))throw new IllegalStateException(result==null?"ADB 无响应":brief(result));
    main.post(()->{if(state.finish(ticket,true)){ready();if(onStarted!=null)onStarted.run();if(deferredUri!=null){String uri=deferredUri;deferredUri=null;navigate(uri);}}});
   }catch(Throwable error){main.post(()->{if(state.finish(ticket,false))fail("应用启动失败："+label(pkg),error);});}
  });
 }
 private static String brief(String s){return s.length()>180?s.substring(0,180):s;}
 private String label(String pkg){try{return activity.getPackageManager().getApplicationLabel(activity.getPackageManager().getApplicationInfo(pkg,0)).toString();}catch(Exception e){return pkg;}}
 void retry(){if(closed)return;cancelGesture();injector=null;state.retry();configureIme();ensureDisplay();launchIfNeeded();}
 void navigate(String uri){
  if(closed||!active||target==null||uri==null)return;
  if(displayId<0||!state.started()){deferredUri=uri;ensureDisplay();launchIfNeeded();return;}
  final String pkg=target;final int id=displayId;final int ticket=state.token();
  worker.execute(()->{
   try{
    if(!state.current(ticket))return;
    String result=o.na.execAdbCmd("am start-activity -W --display "+id+" -a android.intent.action.VIEW -d "+Policy.quote(uri)+" -p "+Policy.quote(pkg),7000);
    if(result==null||result.contains("Error:")||result.contains("Exception"))throw new IllegalStateException(result==null?"ADB 无响应":brief(result));
   }catch(Throwable error){main.post(()->{if(state.current(ticket))Toast.makeText(activity,"地图未能打开收藏地点，请在高德内设置回家/公司",Toast.LENGTH_LONG).show();});Log.w("ZhuiMode2","saved destination",error);}
  });
 }
 @Override public boolean onTouch(View view,MotionEvent event){
  if(closed||!active||displayId<0)return false;
  if(!state.started())return true; // A failed launch has no input target; preserve its error.
  int action=event.getActionMasked();
  if(action==MotionEvent.ACTION_DOWN){
   if(gesture)cancelGesture();gesture=true;view.getParent().requestDisallowInterceptTouchEvent(true);view.requestFocus();
   if(injector==null||!injector.isBinderAlive())try{injector=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"byd.launcher.touch");}catch(Exception e){injector=null;}
   useCore=injector==null;
   if(injector!=null){Parcel focus=Parcel.obtain();try{focus.writeInterfaceToken("com.xy.launcher.ITouchInjector");focus.writeInt(displayId);injector.transact(5,focus,null,IBinder.FLAG_ONEWAY);}catch(Exception e){Log.w("ZhuiMode2","focus",e);}finally{focus.recycle();}}
  }
  if(!gesture)return true;
  if(lastEvent!=null)lastEvent.recycle();lastEvent=MotionEvent.obtain(event);
  if(!inject(event))touchFailure();else if(!useCore)ready();
  if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){gesture=false;view.getParent().requestDisallowInterceptTouchEvent(false);if(lastEvent!=null){lastEvent.recycle();lastEvent=null;}}
  return true;
 }
 private void touchFailure(){gesture=false;surface.getParent().requestDisallowInterceptTouchEvent(false);if(lastEvent!=null){lastEvent.recycle();lastEvent=null;}status("触摸通道尚未连接\n请完成原版 ADB / 辅助功能授权后点“重试”");}
 private boolean inject(MotionEvent event){
  if(useCore)return coreTouch.send(event,displayId,surface.getWidth(),surface.getHeight(),width,height);
  if(injector==null||displayId<0||event.getPointerCount()>10)return false;
  MotionEvent.PointerProperties[] properties=new MotionEvent.PointerProperties[event.getPointerCount()];
  MotionEvent.PointerCoords[] coords=new MotionEvent.PointerCoords[event.getPointerCount()];
  float sx=(float)width/Math.max(1,surface.getWidth()),sy=(float)height/Math.max(1,surface.getHeight());
  for(int i=0;i<coords.length;i++){
   properties[i]=new MotionEvent.PointerProperties();coords[i]=new MotionEvent.PointerCoords();event.getPointerProperties(i,properties[i]);event.getPointerCoords(i,coords[i]);
   coords[i].x=Policy.coordinate(coords[i].x,surface.getWidth(),width);coords[i].y=Policy.coordinate(coords[i].y,surface.getHeight(),height);
   coords[i].touchMajor*=sx;coords[i].touchMinor*=sy;coords[i].toolMajor*=sx;coords[i].toolMinor*=sy;
  }
  MotionEvent mapped=MotionEvent.obtain(event.getDownTime(),event.getEventTime(),event.getAction(),coords.length,properties,coords,event.getMetaState(),event.getButtonState(),event.getXPrecision()*sx,event.getYPrecision()*sy,event.getDeviceId(),event.getEdgeFlags(),InputDevice.SOURCE_TOUCHSCREEN,event.getFlags());
  Parcel data=Parcel.obtain(),reply=Parcel.obtain();
  try{
   data.writeInterfaceToken("com.xy.launcher.ITouchInjector");data.writeInt(displayId);data.writeInt(1);mapped.writeToParcel(data,0);
   boolean move=event.getActionMasked()==MotionEvent.ACTION_MOVE;
   boolean sent=injector.transact(2,data,move?null:reply,move?IBinder.FLAG_ONEWAY:0);
   if(sent&&!move)reply.readException();if(!sent)injector=null;return sent;
  }catch(Exception e){Log.w("ZhuiMode2","touch",e);injector=null;return false;}
  finally{mapped.recycle();data.recycle();reply.recycle();}
 }
 void cancelGesture(){if(gesture&&!useCore&&lastEvent!=null){MotionEvent cancel=MotionEvent.obtain(lastEvent);cancel.setAction(MotionEvent.ACTION_CANCEL);inject(cancel);cancel.recycle();}coreTouch.cancel();gesture=false;surface.getParent().requestDisallowInterceptTouchEvent(false);if(lastEvent!=null){lastEvent.recycle();lastEvent=null;}}
 void close(){if(closed)return;cancelGesture();coreTouch.close();closed=true;state.close();main.removeCallbacksAndMessages(null);if(display!=null){try{display.release();}catch(Exception ignored){}display=null;}displayId=-1;worker.shutdownNow();}
}
