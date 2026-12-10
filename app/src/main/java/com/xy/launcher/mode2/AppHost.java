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
import java.lang.reflect.Method;
import java.util.concurrent.*;

/** 单个外部应用的虚拟显示区与输入流宿主，永不强停目标应用。 */
final class AppHost extends FrameLayout implements SurfaceHolder.Callback, View.OnTouchListener {
 private static final long INJECTOR_RETRY_MS=5000L;
 private static volatile Method serviceLookup;
 private static volatile boolean serviceLookupResolved;
 private final Activity activity;
 private final SurfaceView surface;
 private final View placeholder;
 private final TextView message;
 private final Handler main=new Handler(Looper.getMainLooper());
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private final SessionState state=new SessionState();
 private VirtualDisplay display;
 private IBinder injector;
 private long nextInjectorProbe;
 private String target;
 private int width,height,dpi,displayId=-1;
 private float uiScale=1f;
 private volatile boolean closed,active=true;
 private boolean gesture,useCore,resizing,resizeFailed,displayReleased;
 private int launchRetries;
 private final BroadcastReceiver packages=new BroadcastReceiver(){public void onReceive(Context c,Intent intent){
  if(closed||target==null||intent.getData()==null||!target.equals(intent.getData().getSchemeSpecificPart()))return;
  String action=intent.getAction();
  if(Intent.ACTION_PACKAGE_REMOVED.equals(action)){
   if(intent.getBooleanExtra(Intent.EXTRA_REPLACING,false))return;
   releaseDisplay();
   if(onPackageRemoved!=null)onPackageRemoved.run();
   return;
  }
  // 覆盖安装会销毁旧 Activity，即使当前卡片仍可见也需重新拉起。
  if(active&&!state.fullscreen())retry();else state.retry();
 }};
 private final CoreTouch coreTouch=new CoreTouch(new Handler(Looper.getMainLooper()),new CoreTouch.Listener(){
  public void accepted(){if(!closed&&active&&state.started())ready();}
  public void failed(){if(!closed&&active&&state.started())touchFailure();}
 });
 private MotionEvent lastEvent;
 private String deferredUri,deferredProtocol;
 private Runnable onStarted,onPackageRemoved;
 private LegacyPip.Lease presentationLease;

 AppHost(Activity activity){
  super(activity);this.activity=activity;IntentFilter updates=new IntentFilter(Intent.ACTION_PACKAGE_REPLACED);updates.addAction(Intent.ACTION_PACKAGE_REMOVED);updates.addDataScheme("package");activity.registerReceiver(packages,updates);setBackgroundColor(Color.rgb(226,233,231));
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
  displayReleased=false;
  if(!pkg.equals(target)){cancelGesture();releasePresentation();target=pkg;launchRetries=0;deferredUri=null;deferredProtocol=null;state.select(pkg);status("正在准备应用画面…");}
  ensureDisplay();launchIfNeeded();
 }
 void setUiScale(float value){
  if(closed)return;float next=Policy.mapScale(value);if(next==uiScale)return;cancelGesture();uiScale=next;ensureDisplay();
 }
 void setActive(boolean next){
  if(closed)return;
  if(next&&state.fullscreen())return;
  if(!next){active=false;cancelGesture();state.cancelPending();deferredUri=null;deferredProtocol=null;}
  else if(!active||displayReleased){
   // 外部快捷入口可能将 singleTask 应用移到主屏，最小化也可能主动释放虚拟屏；返回前台时统一重建校验。
   active=true;displayReleased=false;launchRetries=0;state.retry();configureIme();ensureDisplay();
  }
 }
 void openFullscreen(Runnable action){openFullscreenChecked(()->{action.run();return true;},()->setActive(true));}
 void openFullscreenChecked(java.util.function.BooleanSupplier action,Runnable failed){openFullscreenChecked(action,failed,true);}
 void openFullscreenChecked(java.util.function.BooleanSupplier action,Runnable failed,boolean ownerVisible){
  if(closed)return;setActive(false);int ticket=state.beginFullscreen();releasePresentation();presentationLease=LegacyPip.acquire(activity);status("正在打开全屏…");
  worker.execute(()->{LegacyPip.drain();main.post(()->{
   if(!state.current(ticket)||!state.fullscreen())return;
   boolean opened=false;try{opened=action.getAsBoolean();}catch(Throwable error){Log.w("ZhuiMode2","fullscreen",error);}
   if(!state.finishFullscreen(ticket,opened))return;
   if(opened){
    ready();
    if(!ownerVisible)state.desktopStopped();
    // 若系统拦截或地图未能盖住桌面（超时仍未触发 onStop），自动解除全屏锁死；焦点已切离桌面时再宽限复核一次。
    else scheduleFullscreenWatchdog(ticket,failed,true);
   }else{releasePresentation();status("全屏打开失败，请重试");failed.run();}
  });});
 }
 private void scheduleFullscreenWatchdog(int ticket,Runnable failed,boolean allowRecheck){
  main.postDelayed(()->{
   if(closed||!state.fullscreenStalled(ticket))return;
   if(allowRecheck&&!activity.hasWindowFocus()){scheduleFullscreenWatchdog(ticket,failed,false);return;}
   cancelFullscreen();
   status("全屏打开未生效，已恢复桌面卡片");
   failed.run();
  },allowRecheck?ExternalLaunch.FULLSCREEN_STOP_TIMEOUT_MS:ExternalLaunch.FULLSCREEN_RECHECK_MS);
 }
 private void releasePresentation(){if(presentationLease!=null){presentationLease.close();presentationLease=null;}}
 void desktopStopped(){state.desktopStopped();if(!state.fullscreen())releasePresentation();}
 boolean desktopReturned(){if(!state.desktopReturned())return false;releasePresentation();return true;}
 void cancelFullscreen(){state.cancelFullscreen();releasePresentation();}
 /** 拖动分割线期间暂停频繁 resize 虚拟屏，松手后再按最终尺寸一次性更新。 */
 void setResizing(boolean value){if(closed||resizing==value)return;resizing=value;if(!value)ensureDisplay();}
 /** 释放虚拟显示区句柄并暂止自动重建（直至 onResume 或用户手动重试），防止最小化过渡期竞态拉回地图。 */
 void releaseDisplay(){if(closed)return;displayReleased=true;cancelGesture();state.retry();releaseDisplayHandle();status("已释放显示区，点“重试”恢复画面");}
 private void releaseDisplayHandle(){if(display!=null){try{display.release();}catch(Exception ignored){}display=null;}displayId=-1;width=0;height=0;dpi=0;resizeFailed=false;}
 void returnToClassic(){setActive(false);cancelFullscreen();releaseDisplay();}
 void afterCommands(Runnable action){if(!closed)worker.execute(()->{LegacyPip.drain();main.post(()->{if(!closed)action.run();});});}
 String target(){return target;}
 int displayId(){return displayId;}
 boolean isStarted(){return state.started();}
 void setOnStarted(Runnable action){onStarted=action;}
 void setOnPackageRemoved(Runnable action){onPackageRemoved=action;}
 private void status(String text){if(closed)return;message.setText(text);message.setContentDescription(text);placeholder.setVisibility(state.started()?GONE:VISIBLE);message.setVisibility(VISIBLE);message.bringToFront();}
 private void ready(){if(!closed){placeholder.setVisibility(GONE);message.setVisibility(GONE);}}
 private void fail(String where,Throwable error){
  Log.w("ZhuiMode2",where,error);
  String detail=error==null?null:error.getMessage();
  if("ADB 无响应".equals(detail))status("桌面 ADB 未连接\n请先完成原版 ADB 授权\n或使用“全屏打开”");
  else if("应用未安装或没有启动入口".equals(detail))status("所选应用未安装\n请点“选地图”重新选择或安装");
  else status(where+"\n可点“重试”，或打开全屏");
 }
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
  if(closed||!active||displayReleased||state.fullscreen()||surface.getWidth()<100||surface.getHeight()<100||surface.getHolder().getSurface()==null||!surface.getHolder().getSurface().isValid())return;
  int nextWidth=surface.getWidth(),nextHeight=surface.getHeight(),nextDpi=Policy.displayDensity(getResources().getDisplayMetrics().densityDpi,uiScale);
  if(display!=null){
   try{
    if(!resizing&&(width!=nextWidth||height!=nextHeight||dpi!=nextDpi)){cancelGesture();display.resize(nextWidth,nextHeight,nextDpi);width=nextWidth;height=nextHeight;dpi=nextDpi;resizeFailed=false;}
    display.setSurface(surface.getHolder().getSurface());launchIfNeeded();return;
   }catch(Exception e){
    // 首次 resize 异常保留显示区供重试恢复；若连续失败说明句柄已损坏，释放并重置启动态走重建自愈。
    if(!resizeFailed){resizeFailed=true;fail("画面调整或重新绑定失败",e);return;}
    Log.w("ZhuiMode2","recreate damaged virtual display",e);
    releaseDisplayHandle();
    state.retry();
   }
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
    main.post(()->{if(state.finish(ticket,true)){launchRetries=0;ready();if(onStarted!=null)onStarted.run();if(deferredUri!=null||deferredProtocol!=null){String uri=deferredUri,protocol=deferredProtocol;deferredUri=null;deferredProtocol=null;navigate(uri,protocol);}}});
   }catch(Throwable error){main.post(()->{if(state.finish(ticket,false))launchFailed(ticket,pkg,error);});}
  });
 }
 private void launchFailed(int ticket,String pkg,Throwable error){
  String detail=error.getMessage();
  boolean transientFailure="CmdTools未初始化，请先调用initialize()".equals(detail)||"ADB 无响应".equals(detail)||detail!=null&&(detail.trim().isEmpty()||detail.contains("Starting: Intent")&&!detail.contains("Error:")&&!detail.contains("Exception"));
  if(active&&transientFailure&&launchRetries<3){
   int delay=1000<<launchRetries++;
   status("正在等待桌面连接，自动重试…");
   Log.i("ZhuiMode2","launch pending; retry="+launchRetries+" delayMs="+delay);
   main.postDelayed(()->{if(!closed&&active&&!state.fullscreen()&&state.current(ticket)){configureIme();launchIfNeeded();}},delay);
  }else fail("应用启动失败："+label(pkg),error);
 }
 private static String brief(String s){return s.length()>180?s.substring(0,180):s;}
 private String label(String pkg){try{return activity.getPackageManager().getApplicationLabel(activity.getPackageManager().getApplicationInfo(pkg,0)).toString();}catch(Exception e){return pkg;}}
 void retry(){if(closed||state.fullscreen())return;displayReleased=false;launchRetries=0;cancelGesture();injector=null;nextInjectorProbe=0;state.retry();configureIme();ensureDisplay();launchIfNeeded();}
 void navigate(String uri){navigate(uri,null);}
 void navigateSaved(String place){String protocol=Policy.savedProtocol(target,place);if(protocol!=null)navigate(null,protocol);}
 private void navigate(String uri,String protocol){
  if(closed||!active||target==null||(uri==null&&protocol==null))return;
  if(displayId<0||!state.started()){deferredUri=uri;deferredProtocol=protocol;ensureDisplay();launchIfNeeded();return;}
  final String pkg=target;final int id=displayId;final int ticket=state.token();
  final String resolvedUri=uri!=null&&uri.startsWith("baidumap://")&&!uri.contains("&t=")&&!uri.contains("?t=")?uri+(uri.contains("?")?"&t=":"?t=")+System.currentTimeMillis():uri;
  worker.execute(()->{
   try{
    if(!state.current(ticket))return;
    // 车道导航包的 EmptyJumpActivity 冷启动会强制回主屏，直接调真实 MainActivity 入口。
    String endpoint=Policy.LANE_GUIDE.equals(pkg)?" -n "+Policy.quote(component(pkg)):" -p "+Policy.quote(pkg);
    String payload=protocol!=null?" --es protocol_type "+Policy.quote(protocol):" -d "+Policy.quote(resolvedUri);
    String result=o.na.execAdbCmd("am start-activity -W --display "+id+" -a android.intent.action.VIEW"+payload+endpoint,7000);
    if(result==null||(!result.contains("Status: ok")&&!result.contains("Warning: Activity not started")))throw new IllegalStateException(result==null?"ADB 无响应":brief(result));
   }catch(Throwable error){main.post(()->{if(state.current(ticket))Toast.makeText(activity,"地图未能打开收藏地点，请在高德内设置回家/公司",Toast.LENGTH_LONG).show();});Log.w("ZhuiMode2","saved destination",error);}
  });
 }
 private static IBinder lookupInjector(){
  if(!serviceLookupResolved){
   serviceLookupResolved=true;
   try{serviceLookup=Class.forName("android.os.ServiceManager").getMethod("getService",String.class);}catch(Exception ignored){serviceLookup=null;}
  }
  if(serviceLookup==null)return null;
  try{return (IBinder)serviceLookup.invoke(null,"byd.launcher.touch");}catch(Exception ignored){return null;}
 }
 @Override public boolean onTouch(View view,MotionEvent event){
  if(closed||!active||state.fullscreen()||displayId<0)return false;
  if(!state.started())return true; // 启动失败时保留错误提示，不注入触摸。
  int action=event.getActionMasked();
  if(action==MotionEvent.ACTION_DOWN){
   if(gesture)cancelGesture();gesture=true;view.getParent().requestDisallowInterceptTouchEvent(true);view.requestFocus();
   if(injector==null||!injector.isBinderAlive()){
    injector=null;
    long now=SystemClock.uptimeMillis();
    if(now>=nextInjectorProbe){
     injector=lookupInjector();
     nextInjectorProbe=injector==null?now+INJECTOR_RETRY_MS:0;
    }
   }
   // 切回 Binder 前必须等待前一段 Core 手势完全结算，避免新点击超越排队中的终止事件。
   useCore=injector==null||!coreTouch.settled();
   if(!useCore){Parcel focus=Parcel.obtain();try{focus.writeInterfaceToken("com.xy.launcher.ITouchInjector");focus.writeInt(displayId);injector.transact(5,focus,null,IBinder.FLAG_ONEWAY);}catch(Exception e){Log.w("ZhuiMode2","focus",e);}finally{focus.recycle();}}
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
 void close(){close(false);}
 void close(boolean retainPresentation){if(closed)return;if(retainPresentation&&state.fullscreen())LegacyPip.retainFullscreen();cancelGesture();coreTouch.close();closed=true;try{activity.unregisterReceiver(packages);}catch(IllegalArgumentException ignored){}state.close();releasePresentation();main.removeCallbacksAndMessages(null);if(display!=null){try{display.release();}catch(Exception ignored){}display=null;}displayId=-1;worker.shutdownNow();}
}
