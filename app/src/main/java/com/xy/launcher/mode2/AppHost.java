package com.xy.launcher.mode2;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.*;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import com.xy.launcher.ipc.CoreServiceClient;
import java.lang.reflect.Method;
import java.util.concurrent.*;

/** 单个外部应用的虚拟显示区与输入流宿主：保留 SurfaceView 零拷贝管线，支持离屏 30s 预截图休眠与无 GC 触摸复用。 */
final class AppHost extends FrameLayout implements SurfaceHolder.Callback, View.OnTouchListener {
 private static final long INJECTOR_RETRY_MS=5000L;
 private static final long WAKE_COVER_MS=100L;
 private static volatile Method serviceLookup;
 private static volatile boolean serviceLookupResolved;
 private final Activity activity;
 private final SurfaceView surface;
 private final ImageView placeholder;
 private final TextView message;
 private final Handler main=new Handler(Looper.getMainLooper());
 private final ExecutorService worker=createIdleWorker();
 private static ExecutorService createIdleWorker(){
  ThreadPoolExecutor pool=new ThreadPoolExecutor(1,1,30L,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
  pool.allowCoreThreadTimeOut(true);
  return pool;
 }
 private final SessionState state=new SessionState();
 // 触摸注入热路径按实际触点数懒初始化复用池，避免未用分屏或高触点数冷启预分配。
 private final MotionEvent.PointerProperties[][] propsPool=new MotionEvent.PointerProperties[11][];
 private final MotionEvent.PointerCoords[][] coordsPool=new MotionEvent.PointerCoords[11][];
 private VirtualDisplay display;
 private Surface boundSurface;
 private IBinder injector;
 private long nextInjectorProbe;
 private String target,cachedLabelPkg,cachedLabelText;
 private int width,height,dpi,displayId=-1;
 private float uiScale=1f;
 private String laneScaleMode;
 private volatile boolean closed,active=true;
 private boolean gesture,useCore,resizing,resizeFailed,displayReleased,hibernated,backgrounded,darkTheme,receiverRegistered,needFocusRefresh=true,recheckPending,returningFromFullscreen;
 private int launchRetries,hibernateToken;
 private Bitmap snapshotBitmap;
 private final Runnable clearWakeCover=this::clearWakeCoverNow;
 private final Runnable deferredEnsureDisplay=this::ensureDisplay;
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
  super(activity);this.activity=activity;
  setBackgroundColor(Color.rgb(226,233,231));
  surface=new SurfaceView(activity);surface.getHolder().setFormat(-1);surface.getHolder().addCallback(this);
  surface.setOnTouchListener(this);surface.setFocusable(true);surface.setFocusableInTouchMode(true);
  addView(surface,new FrameLayout.LayoutParams(-1,-1));
  placeholder=new ImageView(activity);placeholder.setScaleType(ImageView.ScaleType.FIT_XY);addView(placeholder,new FrameLayout.LayoutParams(-1,-1));
  message=new TextView(activity){@Override protected void onMeasure(int w,int h){int limit=MeasureSpec.getSize(h);setTextSize(limit>0&&limit<dp(100)?12:15);setMaxLines(limit>0?Math.max(1,Math.min(6,(int)((limit-getCompoundPaddingTop()-getCompoundPaddingBottom())/getPaint().getFontSpacing()))):6);super.onMeasure(w,h);}};message.setTextColor(Color.rgb(44,65,59));message.setTextSize(15);message.setGravity(Gravity.CENTER);message.setIncludeFontPadding(false);message.setEllipsize(android.text.TextUtils.TruncateAt.END);
  message.setPadding(dp(14),dp(10),dp(14),dp(10));
  message.setOnClickListener(v->{if(!closed&&active&&target!=null&&!state.fullscreen())retry();});
  GradientDrawable panel=new GradientDrawable();panel.setColor(0xeeedf3ef);panel.setCornerRadius(dp(16));message.setBackground(panel);
  FrameLayout.LayoutParams note=new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER);note.setMargins(dp(6),dp(6),dp(6),dp(6));
  addView(message,note);refreshTheme((getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES);status("选择应用后显示实时画面");
 }
 void refreshTheme(boolean dark){
  darkTheme=dark;
  placeholder.setBackgroundColor(dark?0xff101c30:0xffdee8f3);
  setBackgroundColor(dark?0xff101c30:0xffdee8f3);
  message.setTextColor(dark?0xffedf5ff:0xff203b53);message.setTextSize(15);
  GradientDrawable glass=new GradientDrawable(GradientDrawable.Orientation.TL_BR,dark?new int[]{0xee273a55,0xe6152238}:new int[]{0xf4ffffff,0xe8e1edf8});
  glass.setCornerRadius(dp(16));glass.setStroke(dp(1),dark?0x6688b7db:0xeeffffff);message.setBackground(glass);
 }
 private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
 private void ensurePackageReceiver(){
  if(receiverRegistered||closed)return;
  IntentFilter updates=new IntentFilter(Intent.ACTION_PACKAGE_REPLACED);updates.addAction(Intent.ACTION_PACKAGE_REMOVED);updates.addDataScheme("package");
  activity.registerReceiver(packages,updates);
  receiverRegistered=true;
 }
 private void ensurePointerPool(int count){
  if(propsPool[count]!=null)return;
  MotionEvent.PointerProperties[] props=new MotionEvent.PointerProperties[count];
  MotionEvent.PointerCoords[] coords=new MotionEvent.PointerCoords[count];
  for(int i=0;i<count;i++){props[i]=new MotionEvent.PointerProperties();coords[i]=new MotionEvent.PointerCoords();}
  propsPool[count]=props;coordsPool[count]=coords;
 }
 private void bindDisplaySurface(Surface next){
  if(display==null)return;
  if(next==boundSurface)return;
  display.setSurface(next);
  boundSurface=next;
 }
 void select(String pkg){
  if(closed)return;
  if(pkg==null||pkg.isEmpty()){status("尚未选择应用");return;}
  ensurePackageReceiver();
  displayReleased=false;hibernated=false;hibernateToken++;
  if(!pkg.equals(target)){cancelGesture();releasePresentation();placeholder.setImageDrawable(null);recycleSnapshot();target=pkg;cachedLabelPkg=null;cachedLabelText=null;needFocusRefresh=true;recheckPending=false;returningFromFullscreen=false;launchRetries=0;deferredUri=null;deferredProtocol=null;state.select(pkg);status("正在准备应用画面…");}
  ensureDisplay();launchIfNeeded();
 }
 void setUiScale(float value){
  if(closed)return;float next=Policy.mapScale(value);if(next==uiScale)return;cancelGesture();uiScale=next;ensureDisplay();
 }
 /** 仅主地图宿主使用：为高德车道导航应用独立自适应/手动缩放模式，不影响其他地图与投屏宿主。 */
 void setLaneScaleMode(String mode){
  if(closed)return;String next=mode==null?null:Policy.laneScaleMode(mode);
  if(java.util.Objects.equals(next,laneScaleMode))return;
  cancelGesture();laneScaleMode=next;ensureDisplay();
 }
 void setActive(boolean next){
  if(closed)return;
  if(next&&state.fullscreen())return;
  if(!next){active=false;needFocusRefresh=true;recheckPending=false;returningFromFullscreen=false;cancelGesture();state.cancelPending();deferredUri=null;deferredProtocol=null;}
  else if(!active||displayReleased||hibernated||backgrounded){
   boolean silent=backgrounded&&!displayReleased&&display!=null&&state.started();
   boolean needRelaunch=backgrounded||displayReleased||display==null||!state.started();
   active=true;backgrounded=false;displayReleased=false;launchRetries=0;needFocusRefresh=true;hibernateToken++;
   if(!needRelaunch){
    // 前台双页来回切换（含 30s 休眠唤醒）：虚拟屏与地图进程仍健康存活，直接重绑/保持画面，零遮罩零 ADB。
    recheckPending=false;
    wakeSurface();
    ensureDisplay();
   }else if(silent){
    // 非地图全屏切出再返回：保持 started=true 绝不吞触摸，先无遮罩重绑实时 Surface，再后台静默复核虚拟屏栈顶任务。
    hibernated=false;
    wakeSurface();
    configureIme();
    ensureDisplay();
    recheckTask();
   }else{
    hibernated=false;
    recheckPending=false;
    state.retry();configureIme();ensureDisplay();
   }
  }
 }

 /** 离屏停放满 30 秒前先异步 PixelCopy 截帧盖住，无论截帧成功与否均保底 setSurface(null) 降载 GPU，永不 release() 虚拟屏；投屏宿主跳过断 Surface 防止视频流掉线。 */
 void hibernateSurface(){
  if(closed||active||hibernated||display==null||!state.started()||Policy.isProjection(target))return;
  Surface s=surface.getHolder().getSurface();
  if(s==null||!s.isValid()||surface.getWidth()<100||surface.getHeight()<100)return;
  final int token=++hibernateToken;
  final VirtualDisplay capturedDisplay=display;
  if(Build.VERSION.SDK_INT>=24){
   Bitmap frame=null;
   try{
    // 0.5x 分辨率 + RGB_565 仅用于唤醒瞬间 100ms 垫底，显存与位图占用直降 ~87%。
    int sw=Math.max(1,surface.getWidth()/2),sh=Math.max(1,surface.getHeight()/2);
    frame=Bitmap.createBitmap(sw,sh,Bitmap.Config.RGB_565);
    final Bitmap targetFrame=frame;
    PixelCopy.request(surface,targetFrame,result->{
     if(closed||active||hibernated||display==null||display!=capturedDisplay||token!=hibernateToken){targetFrame.recycle();return;}
     if(result==PixelCopy.SUCCESS){
      placeholder.setImageDrawable(null);
      recycleSnapshot();
      snapshotBitmap=targetFrame;
      placeholder.setImageDrawable(new BitmapDrawable(getResources(),targetFrame));
      placeholder.setVisibility(VISIBLE);
     }else{
      targetFrame.recycle();
     }
     detachForHibernate(token,capturedDisplay);
    },main);
    return;
   }catch(Throwable error){
    if(frame!=null&&!frame.isRecycled())frame.recycle();
    Log.w("ZhuiMode2","hibernate pixelcopy",error);
   }
  }
  detachForHibernate(token,capturedDisplay);
 }
 private void detachForHibernate(int token,VirtualDisplay expected){
  if(closed||active||hibernated||display==null||display!=expected||token!=hibernateToken)return;
  hibernated=true;
  try{bindDisplaySurface(null);}catch(Exception e){Log.w("ZhuiMode2","hibernate detach",e);}
 }

 /** 拖拽进入第 2 页起手瞬间立即重绑 Surface，并保留截图过渡 100ms 避免 EGL 重绑首帧闪黑或永久盖死。 */
 void wakeSurface(){
  if(closed)return;
  hibernated=false;
  hibernateToken++;
  main.removeCallbacks(clearWakeCover);
  if(display!=null){
   Surface s=surface.getHolder().getSurface();
   if(s!=null&&s.isValid()){
    try{bindDisplaySurface(s);}catch(Exception e){Log.w("ZhuiMode2","wake attach",e);}
   }
  }
  if(state.started()){
   if(snapshotBitmap!=null&&!snapshotBitmap.isRecycled()){
    placeholder.setVisibility(VISIBLE);
    main.postDelayed(clearWakeCover,WAKE_COVER_MS);
   }else{
    ready();
   }
  }else{
   ensureDisplay();
  }
 }

 /** 若第 1 页期间曾开启旧版画中画抢走了 singleTask 地图，滑回第 2 页时强制重新拉回当前虚拟屏。 */
 void reclaimTask(){
  if(closed||target==null||state.fullscreen())return;
  hibernated=false;
  hibernateToken++;
  displayReleased=false;
  needFocusRefresh=true;
  recheckPending=false;
  returningFromFullscreen=false;
  state.retry();
  ensureDisplay();
  launchIfNeeded();
 }

 private void recycleSnapshot(){
  if(snapshotBitmap!=null){if(!snapshotBitmap.isRecycled())snapshotBitmap.recycle();snapshotBitmap=null;}
 }

 void openFullscreen(Runnable action){openFullscreenChecked(()->{action.run();return true;},()->setActive(true));}
 void openFullscreenChecked(java.util.function.BooleanSupplier action,Runnable failed){openFullscreenChecked(action,failed,true);}
 void openFullscreenChecked(java.util.function.BooleanSupplier action,Runnable failed,boolean ownerVisible){
  if(closed)return;hibernateToken++;recheckPending=false;returningFromFullscreen=false;setActive(false);int ticket=state.beginFullscreen();releasePresentation();presentationLease=LegacyPip.acquire(activity);status("正在打开全屏…");
  worker.execute(()->{LegacyPip.drain();main.post(()->{
   if(!state.current(ticket)||!state.fullscreen())return;
   boolean opened=false;try{opened=action.getAsBoolean();}catch(Throwable error){Log.w("ZhuiMode2","fullscreen",error);}
   if(!state.finishFullscreen(ticket,opened))return;
   if(opened){
    ready();
    if(!ownerVisible)state.desktopStopped();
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
 void desktopStopped(){backgrounded=true;needFocusRefresh=true;state.desktopStopped();if(!state.fullscreen())releasePresentation();}
 boolean desktopReturned(){if(!state.desktopReturned())return false;needFocusRefresh=true;recheckPending=false;returningFromFullscreen=true;releasePresentation();return true;}
 void cancelFullscreen(){state.cancelFullscreen();needFocusRefresh=true;recheckPending=false;returningFromFullscreen=false;releasePresentation();}
 /** 系统配置变更时延至本帧布局落地后再一次性校核虚拟屏尺寸与 DPI，避免过渡期旧宽高 + 新 DPI 二次 resize。 */
 void refreshDisplayMetrics(){if(!closed)postDeferredEnsureDisplay();}
 /** 拖动分割线期间暂停频繁 resize 虚拟屏，松手后再按最终尺寸一次性更新。 */
 void setResizing(boolean value){if(closed||resizing==value)return;resizing=value;if(!value)ensureDisplay();}
 /** 释放虚拟显示区句柄并暂止自动重建（直至 onResume 或用户手动重试），防止最小化过渡期竞态拉回地图。 */
 void releaseDisplay(){if(closed)return;main.removeCallbacks(deferredEnsureDisplay);displayReleased=true;hibernated=false;hibernateToken++;recheckPending=false;returningFromFullscreen=false;needFocusRefresh=true;cancelGesture();state.retry();releaseDisplayHandle();placeholder.setImageDrawable(null);recycleSnapshot();status("已释放显示区，点此重试恢复画面");}
 private void releaseDisplayHandle(){if(display!=null){try{display.release();}catch(Exception ignored){}display=null;}boundSurface=null;displayId=-1;width=0;height=0;dpi=0;resizeFailed=false;returningFromFullscreen=false;}
 void returnToClassic(){setActive(false);cancelFullscreen();releaseDisplay();}
 void afterCommands(Runnable action){if(!closed)worker.execute(()->{LegacyPip.drain();main.post(()->{if(!closed)action.run();});});}
 String target(){return target;}
 int displayId(){return displayId;}
 boolean isStarted(){return state.started();}
 void setOnStarted(Runnable action){onStarted=action;}
 void setOnPackageRemoved(Runnable action){onPackageRemoved=action;}
 private void status(String text){if(closed)return;message.setText(text);message.setContentDescription(text);placeholder.setVisibility(state.started()?GONE:VISIBLE);message.setVisibility(VISIBLE);message.bringToFront();}
 /** 60~120Hz 触摸热路径首行短路：无遮罩与待清理截帧时零锁零 View 操作。 */
 private void ready(){if(closed)return;if(placeholder.getVisibility()==GONE&&message.getVisibility()==GONE&&snapshotBitmap==null)return;main.removeCallbacks(clearWakeCover);placeholder.setImageDrawable(null);recycleSnapshot();placeholder.setVisibility(GONE);message.setVisibility(GONE);}
 private void fail(String where,Throwable error){
  Log.w("ZhuiMode2",where,error);
  String detail=error==null?null:error.getMessage();
  if("ADB 无响应".equals(detail))status("桌面 ADB 未连接\n请完成授权后点此重试\n或使用“全屏打开”");
  else if("应用未安装或没有启动入口".equals(detail))status("所选应用未安装\n请点“选地图”重新选择或安装");
  else status(where+"\n点此重试，或打开全屏");
 }
 /** 检查 Surface 自身是否仍有待完成的布局请求，防止过渡尺寸提前触发虚拟屏 resize。 */
 private boolean hasPendingLayout(){
  return surface.isLayoutRequested();
 }
 private void postDeferredEnsureDisplay(){
  main.removeCallbacks(deferredEnsureDisplay);
  main.post(deferredEnsureDisplay);
 }
 @Override public void surfaceCreated(SurfaceHolder holder){
  boundSurface=null;needFocusRefresh=true;
  if(hasPendingLayout())postDeferredEnsureDisplay();
  else{main.removeCallbacks(deferredEnsureDisplay);ensureDisplay();}
 }
 @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){
  if(closed||w<100||h<100)return;
  if(width!=w||height!=h)cancelGesture();
  if(hasPendingLayout())postDeferredEnsureDisplay();
  else{main.removeCallbacks(deferredEnsureDisplay);ensureDisplay(w,h);}
 }
 @Override public void surfaceDestroyed(SurfaceHolder holder){
  main.removeCallbacks(deferredEnsureDisplay);
  cancelGesture();
  if(display!=null){
   try{bindDisplaySurface(null);}catch(Exception e){Log.w("ZhuiMode2","detach",e);}
   finally{boundSurface=null;}
  }else boundSurface=null;
 }
 /** 复核实际 VirtualDisplay 底层输出尺寸与密度，防止本地缓存与系统显示配置漂移。 */
 private boolean displayConfigDrifted(int expectedW,int expectedH,int expectedDpi){
  if(display==null)return false;
  try{
   Display d=display.getDisplay();
   if(d==null)return false;
   android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
   d.getRealMetrics(dm);
   return dm.widthPixels>0&&dm.heightPixels>0&&dm.densityDpi>0
    &&(dm.widthPixels!=expectedW||dm.heightPixels!=expectedH||dm.densityDpi!=expectedDpi);
  }catch(Throwable ignored){return false;}
 }
 private void ensureDisplay(){ensureDisplay(surface.getWidth(),surface.getHeight());}
 private void ensureDisplay(int nextWidth,int nextHeight){
  Surface currentSurface=surface.getHolder().getSurface();
  if(closed||!active||displayReleased||hibernated||state.fullscreen()||nextWidth<100||nextHeight<100||currentSurface==null||!currentSurface.isValid())return;
  // 互联投屏宿主使用原始 DPI；高德车道导航在主地图宿主下走专用自适应/手动缩放，其余应用沿用原缩放策略。
  int deviceDpi=getResources().getDisplayMetrics().densityDpi;
  int nextDpi=Policy.isProjection(target)?deviceDpi
   :(Policy.LANE_GUIDE.equals(target)&&laneScaleMode!=null
    ?Policy.laneDisplayDensity(deviceDpi,nextWidth,nextHeight,laneScaleMode)
    :Policy.displayDensity(deviceDpi,uiScale));
  if(display!=null){
   try{
    if(!resizing&&(width!=nextWidth||height!=nextHeight||dpi!=nextDpi||displayConfigDrifted(nextWidth,nextHeight,nextDpi))){cancelGesture();display.resize(nextWidth,nextHeight,nextDpi);width=nextWidth;height=nextHeight;dpi=nextDpi;resizeFailed=false;}
    bindDisplaySurface(currentSurface);launchIfNeeded();return;
   }catch(Exception e){
    if(!resizeFailed){resizeFailed=true;fail("画面调整或重新绑定失败",e);return;}
    Log.w("ZhuiMode2","recreate damaged virtual display",e);
    releaseDisplayHandle();
    state.retry();
   }
  }
  width=nextWidth;height=nextHeight;dpi=nextDpi;
  DisplayManager manager=(DisplayManager)activity.getSystemService(Context.DISPLAY_SERVICE);
  Throwable last=null;
  for(int flags:new int[]{7179,3083,2059,2058,10}){
   try{display=manager.createVirtualDisplay("Zhui-Mode2-"+System.identityHashCode(this),width,height,dpi,currentSurface,flags);if(display!=null)break;}
   catch(Exception e){last=e;}
  }
  if(display==null){fail("系统未允许创建应用显示区",last==null?new IllegalStateException("VirtualDisplay unavailable"):last);return;}
  boundSurface=currentSurface;
  displayId=display.getDisplay().getDisplayId();
  needFocusRefresh=true;
  configureIme();
  launchIfNeeded();
 }
 private void configureIme(){if(displayId<0)return;
  try{if(!CoreServiceClient.getInstance().isConnected())CoreServiceClient.getInstance().connect();CoreServiceClient.getInstance().sendRaw("{\"command\":\"setDisplayImePolicy\",\"params\":{\"displayId\":"+displayId+",\"policy\":0}}");}catch(Throwable e){Log.w("ZhuiMode2","IME policy",e);}
 }
 /** 复用 MapBridge 启动解析，确保车道导航绕过 EmptyJumpActivity 直达 MainActivity，同时保留共存版测试兜底。 */
 private String component(String pkg){
  Intent intent=MapBridge.launchIntent(activity,pkg);
  if(intent!=null&&intent.getComponent()!=null)return intent.getComponent().flattenToString();
  if(Policy.CLONE.equals(pkg))return pkg+"/com.autonavi.amapauto.MainMapActivity";
  throw new IllegalStateException("应用未安装或没有启动入口");
 }
 /** 后台切回时在不清除 started 的前提下静默复核虚拟屏栈顶任务，保证触摸立即生效，仅复核失败才回退重试。 */
 private void recheckTask(){
  if(closed||!active||displayId<0||target==null||!state.started()||recheckPending)return;
  final int ticket=state.token();
  final String pkg=target;final int id=displayId;
  recheckPending=true;
  worker.execute(()->{
   try{
    String component=component(pkg);
    if(closed||!state.current(ticket))return;
    String result=o.na.execAdbCmd("am start-activity -W --display "+id+" -n "+Policy.quote(component),7000);
    if(result==null||(!result.contains("Status: ok")&&!result.contains("Warning: Activity not started")))throw new IllegalStateException(result==null?"ADB 无响应":brief(result));
    main.post(()->{
     if(!state.current(ticket))return;
     recheckPending=false;
     if(!closed&&active){
      launchRetries=0;needFocusRefresh=true;ready();
      if(deferredUri!=null||deferredProtocol!=null){String uri=deferredUri,protocol=deferredProtocol;deferredUri=null;deferredProtocol=null;navigate(uri,protocol);}
     }
    });
   }catch(Throwable error){
    main.post(()->{
     if(!state.current(ticket))return;
     recheckPending=false;
     if(!closed&&active&&!state.fullscreen()){
      state.retry();
      int failTicket=state.begin();
      if(failTicket>=0&&state.finish(failTicket,false))launchFailed(failTicket,pkg,error);
     }
    });
   }
  });
 }
 private void launchIfNeeded(){
  if(closed||!active||displayId<0||target==null)return;
  final int ticket=state.begin();if(ticket<0)return;
  final String pkg=target;final int id=displayId;
  // 从全屏热迁回已有存活虚拟屏时免盖黑底占位遮罩，失败时仍由 fail() 展示提示。
  boolean warmReturn=returningFromFullscreen&&display!=null&&boundSurface!=null;
  returningFromFullscreen=false;
  if(!warmReturn)status("正在打开 "+label(pkg)+"…\n首次使用需先完成原版的 ADB 与辅助功能授权");
  worker.execute(()->{
   try{
    String component=component(pkg);
    if(!state.current(ticket))return;
    String result=o.na.execAdbCmd("am start-activity -W --display "+id+" -n "+Policy.quote(component),7000);
    if(result==null||(!result.contains("Status: ok")&&!result.contains("Warning: Activity not started")))throw new IllegalStateException(result==null?"ADB 无响应":brief(result));
    main.post(()->{if(state.finish(ticket,true)){launchRetries=0;needFocusRefresh=true;ready();if(onStarted!=null)onStarted.run();if(deferredUri!=null||deferredProtocol!=null){String uri=deferredUri,protocol=deferredProtocol;deferredUri=null;deferredProtocol=null;navigate(uri,protocol);}}});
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
 private String label(String pkg){
  if(pkg!=null&&pkg.equals(cachedLabelPkg)&&cachedLabelText!=null)return cachedLabelText;
  try{String text=activity.getPackageManager().getApplicationLabel(activity.getPackageManager().getApplicationInfo(pkg,0)).toString();cachedLabelPkg=pkg;cachedLabelText=text;return text;}
  catch(Exception e){return pkg;}
 }
 void retry(){if(closed||state.fullscreen())return;displayReleased=false;hibernated=false;hibernateToken++;recheckPending=false;returningFromFullscreen=false;needFocusRefresh=true;launchRetries=0;cancelGesture();injector=null;nextInjectorProbe=0;state.retry();configureIme();ensureDisplay();launchIfNeeded();}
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
    String endpoint=Policy.LANE_GUIDE.equals(pkg)?" -n "+Policy.quote(component(pkg)):" -p "+Policy.quote(pkg);
    String payload=protocol!=null?" --es protocol_type "+Policy.quote(protocol):" -d "+Policy.quote(resolvedUri);
    String result=o.na.execAdbCmd("am start-activity -W --display "+id+" -a android.intent.action.VIEW"+payload+endpoint,7000);
    if(result==null||(!result.contains("Status: ok")&&!result.contains("Warning: Activity not started")))throw new IllegalStateException(result==null?"ADB 无响应":brief(result));
   }catch(Throwable error){String tip=Policy.isBaiduMap(pkg)?"未能打开收藏地点，请在百度地图内设置回家/公司":"地图未能打开收藏地点，请在高德内设置回家/公司";main.post(()->{if(state.current(ticket))Toast.makeText(activity,tip,Toast.LENGTH_LONG).show();});Log.w("ZhuiMode2","saved destination",error);}
  });
 }
 private static IBinder lookupInjector(){
  if(!serviceLookupResolved){
   synchronized(AppHost.class){
    if(!serviceLookupResolved){
     try{serviceLookup=Class.forName("android.os.ServiceManager").getMethod("getService",String.class);}catch(Exception ignored){serviceLookup=null;}
     serviceLookupResolved=true;
    }
   }
  }
  if(serviceLookup==null)return null;
  try{return (IBinder)serviceLookup.invoke(null,"byd.launcher.touch");}catch(Exception ignored){return null;}
 }
 @Override public boolean onTouch(View view,MotionEvent event){
  if(closed||!active||state.fullscreen()||displayId<0)return false;
  if(!state.started())return true;
  int action=event.getActionMasked();
  if(action==MotionEvent.ACTION_DOWN){
   if(gesture)cancelGesture();gesture=true;view.requestFocus();
   if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(true);
   if(injector==null||!injector.isBinderAlive()){
    injector=null;
    long now=SystemClock.uptimeMillis();
    if(now>=nextInjectorProbe){
     injector=lookupInjector();
     nextInjectorProbe=injector==null?now+INJECTOR_RETRY_MS:0;
    }
   }
   useCore=injector==null||!coreTouch.settled();
   if(!useCore){Parcel focus=Parcel.obtain();try{focus.writeInterfaceToken("com.xy.launcher.ITouchInjector");focus.writeInt(displayId);injector.transact(5,focus,null,IBinder.FLAG_ONEWAY);}catch(Exception e){Log.w("ZhuiMode2","focus",e);}finally{focus.recycle();}}
  }
  if(!gesture)return true;
  if(lastEvent!=null)lastEvent.recycle();lastEvent=MotionEvent.obtain(event);
  if(!inject(event))touchFailure();else if(!useCore)ready();
  if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){gesture=false;if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);if(lastEvent!=null){lastEvent.recycle();lastEvent=null;}}
  return true;
 }
 private void touchFailure(){gesture=false;needFocusRefresh=true;if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);if(lastEvent!=null){lastEvent.recycle();lastEvent=null;}status("触摸通道尚未连接\n请完成授权后点此重试");}
 private boolean inject(MotionEvent event){
  if(useCore){
   boolean forceFocus=event.getActionMasked()==MotionEvent.ACTION_DOWN&&needFocusRefresh;
   boolean sent=coreTouch.send(event,displayId,surface.getWidth(),surface.getHeight(),width,height,forceFocus);
   if(sent&&forceFocus)needFocusRefresh=false;
   return sent;
  }
  int count=event.getPointerCount();
  if(injector==null||displayId<0||count<=0||count>10)return false;
  ensurePointerPool(count);
  MotionEvent.PointerProperties[] properties=propsPool[count];
  MotionEvent.PointerCoords[] coords=coordsPool[count];
  float sx=(float)width/Math.max(1,surface.getWidth()),sy=(float)height/Math.max(1,surface.getHeight());
  for(int i=0;i<count;i++){
   event.getPointerProperties(i,properties[i]);event.getPointerCoords(i,coords[i]);
   coords[i].x=Policy.coordinate(coords[i].x,surface.getWidth(),width);coords[i].y=Policy.coordinate(coords[i].y,surface.getHeight(),height);
   coords[i].touchMajor*=sx;coords[i].touchMinor*=sy;coords[i].toolMajor*=sx;coords[i].toolMinor*=sy;
  }
  MotionEvent mapped=MotionEvent.obtain(event.getDownTime(),event.getEventTime(),event.getAction(),count,properties,coords,event.getMetaState(),event.getButtonState(),event.getXPrecision()*sx,event.getYPrecision()*sy,event.getDeviceId(),event.getEdgeFlags(),InputDevice.SOURCE_TOUCHSCREEN,event.getFlags());
  boolean move=event.getActionMasked()==MotionEvent.ACTION_MOVE;
  Parcel data=Parcel.obtain(),reply=move?null:Parcel.obtain();
  try{
   data.writeInterfaceToken("com.xy.launcher.ITouchInjector");data.writeInt(displayId);data.writeInt(1);mapped.writeToParcel(data,0);
   boolean sent=injector.transact(2,data,reply,move?IBinder.FLAG_ONEWAY:0);
   if(sent&&!move)reply.readException();if(!sent)injector=null;return sent;
  }catch(Exception e){Log.w("ZhuiMode2","touch",e);injector=null;return false;}
  finally{mapped.recycle();data.recycle();if(reply!=null)reply.recycle();}
 }
 void cancelGesture(){if(gesture&&!useCore&&lastEvent!=null){MotionEvent cancel=MotionEvent.obtain(lastEvent);cancel.setAction(MotionEvent.ACTION_CANCEL);inject(cancel);cancel.recycle();}coreTouch.cancel();gesture=false;if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);if(lastEvent!=null){lastEvent.recycle();lastEvent=null;}}
 private void clearWakeCoverNow(){
  if(closed||hibernated||!state.started())return;
  placeholder.setImageDrawable(null);
  placeholder.setVisibility(GONE);
  recycleSnapshot();
 }
 void close(){close(false);}
 void close(boolean retainPresentation){if(closed)return;if(retainPresentation&&state.fullscreen())LegacyPip.retainFullscreen();cancelGesture();coreTouch.close();closed=true;hibernateToken++;recheckPending=false;returningFromFullscreen=false;if(receiverRegistered){receiverRegistered=false;try{activity.unregisterReceiver(packages);}catch(IllegalArgumentException ignored){}}state.close();releasePresentation();main.removeCallbacksAndMessages(null);placeholder.setImageDrawable(null);recycleSnapshot();releaseDisplayHandle();worker.shutdownNow();}
}
