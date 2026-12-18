package com.xy.launcher.mode2;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 融合双桌面总控器（精简编排层）：
 * 1) 默认第 1 页为原版桌面，左滑进入第 2 页地图工作台，双向循环翻页；
 * 2) 主题渲染委托 DesktopTheme（带脏检查），弹窗与选应用委托 DesktopDialogs（日/夜统一圆角风格）；
 * 3) 44dp 融色 5 键主次分层地图底条、宽热区页码胶囊、长按分割柄比例气泡与磁吸刻度。
 */
public final class ModernDesktop {
 private static final long HIBERNATE_DELAY_MS=30000L;
 private static final long DIVIDER_HOLD_MS=160L;
 private static final long NAV_DEBOUNCE_MS=1500L;
 private static final float[] RATIO_SNAPS={0.50f,0.60f,0.72f,0.78f,0.82f};
 private static final Map<Activity,ModernDesktop> instances=new WeakHashMap<>();
 private static ExternalLaunch backgroundLaunch;
 /** 静态缓存字重，避免切页/主题刷新时反复 Typeface.create。 */
 private static final Typeface MEDIUM=Typeface.create("sans-serif-medium",Typeface.NORMAL),REGULAR=Typeface.create("sans-serif",Typeface.NORMAL);
 private static final float CLOCK_DIP=22f;
 /** 页码指示器透明触控热区高度（dp）。 */
 private static final int INDICATOR_TOUCH_H=36;

 private final Activity activity;
 private final SharedPreferences prefs;
 private final Wallpaper wallpaper;
 private final DesktopTheme theme;
 private final DesktopDialogs dialogs;
 private final Policy.ReturnGate returnGate=new Policy.ReturnGate();
 private final Handler handler=new Handler(Looper.getMainLooper());
 private final ExternalLaunch externalLaunch;
 private final SharedPreferences.OnSharedPreferenceChangeListener themeListener=(p,key)->{
  if("theme_mode".equals(key)||"light_mode".equals(key))handler.post(()->refreshTheme(true));
 };
 private final int originalSoftInputMode;
 private final ViewGroup content;
 private final View dimOverlay;
 private final DesktopPager pager;
 private final FrameLayout pageIndicatorTouch;
 private final LinearLayout pageIndicator;
 private final View dot0,dot1;
 private final GradientDrawable dot0Bg,dot1Bg;
 private final Map<View,ViewGroup.LayoutParams> reparentedPage0=new LinkedHashMap<>();

 private View originalClock,originalPip,originalWidgets;
 private int clockVisibility=View.VISIBLE;

 private LinearLayout root,body,sidePanel,railHeader,sideHeader,mapBar;
 private FrameLayout mapPanel,sideBody,divider;
 private View dividerHandle;
 private TextView ratioBadge;
 private AppHost mapHost,secondHost;
 private MediaCard media;
 private TyreCard tyres;
 private MapTheme mapTheme;
 private TextView musicTab,splitTab,expandButton,dateLabel;
 private boolean modern,split,expanded,swapped,showTyres,visible,destroyed,wallpaperInitialized,twoFingerBypass,initialized,skipPersistNextSettle,page1ChromeShown,compactSideHeight;
 private float ratio;
 private int lastInsetL=-1,lastInsetT=-1,lastInsetR=-1,lastInsetB=-1;
 private String mapPackage,secondPackage;
 private LegacyPip.Lease legacyTransition;
 private int modeEpoch;
 private boolean legacyReady;
 private long lastNavTime;
 private String lastNavPlace;
 private final Runnable startupWallpaper=this::applyInitialWallpaper;
 private final Runnable hibernateTask=this::hibernateDisplays;
 private final Runnable suppressVideoTask=this::suppressVideoNow;
 private boolean idlePrewarmScheduled;
 /** 第 2 页外壳显隐是否已作用到当前 root（build 后重置），用于 setPage1ChromeVisible 脏检查。 */
 private boolean chromeApplied;
 /** 本次第 1 页起手拖动是否暂停过原版画中画（回弹回第 1 页时需对称恢复）。 */
 private boolean pipSuspendedByDrag;
 private Drawable segmentThumbBg;
 private int pipRightPanelId=-1,pipDividerId=-1;

 public static void attach(Activity activity){
  if(instances.containsKey(activity)||activity.isDestroyed())return;
  try{instances.put(activity,new ModernDesktop(activity));}
  catch(Throwable e){Log.e("ZhuiMode2","desktop attach",e);Toast.makeText(activity,"双桌面未能初始化，继续使用原版桌面",Toast.LENGTH_LONG).show();}
 }

 public static void resumed(Activity activity){
  try{
   boolean retained=LegacyPip.desktopReturned(activity);
   if(LegacyPip.restoreBarsIfHidden())LegacyStyle.syncBars();
   if(backgroundLaunch!=null){backgroundLaunch.close();backgroundLaunch=null;}
   attach(activity);
   ModernDesktop ui=instances.get(activity);
   if(ui!=null)ui.resume(retained);
  }catch(Throwable e){Log.e("ZhuiMode2","resume",e);}
 }

 public static void configured(Activity activity){
  ModernDesktop ui=instances.get(activity);
  if(ui!=null){
   ui.refreshTheme(false);
   if(ui.mapHost!=null)ui.mapHost.refreshDisplayMetrics();
   if(ui.secondHost!=null)ui.secondHost.refreshDisplayMetrics();
  }
 }
 public static void stopped(Activity activity){ModernDesktop ui=instances.get(activity);if(ui!=null)ui.stop();}
 public static void destroyed(Activity activity){ModernDesktop ui=instances.remove(activity);if(ui!=null)ui.close();}

 /** 单点触摸守卫（挂载在 MainActivity.dispatchTouchEvent 入口）。 */
 public static boolean dispatchTouch(Activity activity,MotionEvent event){
  ModernDesktop ui=instances.get(activity);
  if(ui==null||ui.destroyed||event==null)return false;
  return ui.onActivityDispatchTouch(event);
 }

 /** 将任务迁至主屏前先排空待执行的虚拟屏启动命令。 */
 static boolean openOnMainScreen(Context caller,String pkg,java.util.function.BooleanSupplier action){
  if(caller instanceof Activity)attach((Activity)caller);
  for(ModernDesktop ui:new ArrayList<>(instances.values())){
   if(ui==null||ui.activity.isDestroyed())continue;
   AppHost host=ui.mapHost!=null&&pkg.equals(ui.mapHost.target())?ui.mapHost:ui.secondHost!=null&&pkg.equals(ui.secondHost.target())?ui.secondHost:null;
   if(host!=null){host.openFullscreenChecked(action,ui::updateActive,ui.visible);return true;}
  }
  for(ModernDesktop ui:new ArrayList<>(instances.values()))if(ui!=null&&!ui.destroyed){ui.externalLaunch.open(pkg,action,ui.visible);return true;}
  if(backgroundLaunch!=null)backgroundLaunch.close();
  backgroundLaunch=ExternalLaunch.oneshot(caller);
  backgroundLaunch.open(pkg,action,false);
  return true;
 }

 /** 原版 o/ag 构造 WallpaperAdapter 前注入内置精选壁纸，确保外置目录非空时新壁纸仍生效。 */
 public static void prepareWallpapers(Context context,List<String> list){
  Wallpaper.mergeBuiltIn(context,list);
 }

 public static void wallpaperReady(Context context){
  if(context instanceof Activity){
   ModernDesktop ui=instances.get((Activity)context);
   if(ui!=null){
    // 延迟至主线程下条消息执行，在原版 o/ag 完成 setAdapter 后剥离冗余背景并压回预加载（补丁已将 setOffscreenPageLimit 改为 -1）。
    ui.handler.post(ui.wallpaper::optimizePager);
    ui.initialWallpaper();
   }
  }
 }

 private ModernDesktop(Activity activity){
  this.originalSoftInputMode=activity.getWindow().getAttributes().softInputMode;
  this.activity=activity;
  this.externalLaunch=new ExternalLaunch(activity);
  MediaCard.defaultMusic(activity);
  this.prefs=activity.getSharedPreferences("mode2_prefs",0);
  this.wallpaper=new Wallpaper(activity);
  this.theme=new DesktopTheme(activity);
  this.dialogs=new DesktopDialogs(activity,theme,prefs,createDialogHost());
  ViewGroup host=(ViewGroup)activity.findViewById(android.R.id.content);
  View wpPager=wallpaper.pager();
  this.content=wpPager!=null&&wpPager.getParent() instanceof FrameLayout?(ViewGroup)wpPager.getParent():host;
  ratio=Policy.ratio(prefs.getFloat("map_ratio",Policy.DEFAULT_RATIO));
  split=prefs.getBoolean("split",false);
  swapped=prefs.getBoolean("swapped",false);
  showTyres=prefs.getBoolean("show_tyres",true);
  activity.getSharedPreferences("launcher_prefs",0).registerOnSharedPreferenceChangeListener(themeListener);
  mapTheme=new MapTheme(activity);

  dimOverlay=new View(activity);
  dimOverlay.setBackground(theme.backdrop());
  dimOverlay.setAlpha(0f);
  dimOverlay.setClickable(false);
  dimOverlay.setFocusable(false);

  pager=new DesktopPager(activity,new DesktopPager.Listener(){
   @Override public void onDragStart(){handleDragStart();}
   @Override public void onScrollProgress(int fromPage,int toPage,float progress,int direction){handleScrollProgress(fromPage,toPage,progress,direction);}
   @Override public void onPageSettled(int page){handlePageSettled(page);}
   @Override public void onBlankDoubleTap(){handleBlankDoubleTap();}
   @Override public boolean isEdgeSwipeZone(float x,float y){return false;}
   @Override public boolean isPage0GestureBlocked(float x,float y){return pager.hitView(originalWidgets,x,y)||hitVisibleLegacyPip(x,y,true);}
   @Override public boolean isPage1DirectSwipeAllowed(float x,float y){return isTouchInPage1SwipeRail(x,y);}
   @Override public boolean isPage0BlankTap(float x,float y){return !pager.hitView(originalWidgets,x,y)&&!hitVisibleLegacyPip(x,y,false)&&!pager.hitView(originalClock,x,y);}
  });

  // 底部居中 16dp 视觉页码胶囊 + 外包 96x36dp 透明宽触控热区，便于行车盲操一键切页。
  pageIndicatorTouch=new FrameLayout(activity);
  pageIndicatorTouch.setContentDescription("页面切换指示器");
  pageIndicatorTouch.setFocusable(true);
  pageIndicatorTouch.setOnClickListener(v->{if(!pager.isTransitioning())switchToPage(modern?0:1,true);});
  pageIndicator=new LinearLayout(activity);
  pageIndicator.setOrientation(LinearLayout.HORIZONTAL);
  pageIndicator.setGravity(Gravity.CENTER);
  pageIndicator.setPadding(dp(8),dp(4),dp(8),dp(4));
  pageIndicator.setBackground(theme.pageIndicatorBackground());
  dot0=new View(activity);
  dot1=new View(activity);
  dot0Bg=theme.pill(0xffffffff);dot1Bg=theme.pill(0x80ffffff);
  dot0.setBackground(dot0Bg);dot1.setBackground(dot1Bg);
  LinearLayout.LayoutParams d0=new LinearLayout.LayoutParams(dp(18),dp(6));d0.rightMargin=dp(6);
  LinearLayout.LayoutParams d1=new LinearLayout.LayoutParams(dp(6),dp(6));
  pageIndicator.addView(dot0,d0);pageIndicator.addView(dot1,d1);
  FrameLayout.LayoutParams pillPos=new FrameLayout.LayoutParams(-2,dp(16),Gravity.TOP|Gravity.CENTER_HORIZONTAL);
  pillPos.topMargin=dp(3);
  pageIndicatorTouch.addView(pageIndicator,pillPos);

  int insert=findPagerInsertIndex();
  content.addView(dimOverlay,insert,new FrameLayout.LayoutParams(-1,-1));
  content.addView(pager,insert+1,new FrameLayout.LayoutParams(-1,-1));
  FrameLayout.LayoutParams indPos=new FrameLayout.LayoutParams(dp(96),dp(INDICATOR_TOUCH_H),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
  indPos.bottomMargin=dp(56);
  content.addView(pageIndicatorTouch,insert+2,indPos);

  adoptPage0Views();
  wallpaper.lockPagerSwipe();
  boolean startModern=Policy.modern(prefs.getString("desktop_mode","classic"));
  if(startModern){
   build();
   pager.setCurrentPageImmediate(1);
  }else{
   pager.setCurrentPageImmediate(0);
   scheduleIdlePrewarm();
  }
  initialized=true;
  updateIndicator(startModern?1:0);
 }

 private DesktopDialogs.Host createDialogHost(){
  return new DesktopDialogs.Host(){
   @Override public float currentRatio(){return ratio;}
   @Override public boolean isSwapped(){return swapped;}
   @Override public boolean isShowTyres(){return showTyres;}
   @Override public String mapPackage(){return mapPackage;}
   @Override public String secondPackage(){return secondPackage;}
   @Override public String packageVersion(){return readPackageVersion();}
   @Override public void onRatioSelected(float next){ratio=Policy.ratio(next);prefs.edit().putFloat("map_ratio",ratio).apply();weights();}
   @Override public void onToggleSwapped(){swapped=!swapped;prefs.edit().putBoolean("swapped",swapped).apply();reorder();}
   @Override public void onToggleTyres(){showTyres=!showTyres;prefs.edit().putBoolean("show_tyres",showTyres).apply();layout();}
   @Override public void onRetryMap(){if(mapHost!=null)mapHost.retry();}
   @Override public void onOpenAppList(){openInternal("com.xy.launcher.AppLauncherActivity");}
   @Override public void onMapSelected(String pkg){
    if(pkg.equals(secondPackage)){Toast.makeText(activity,"同一应用无法同时占用两个显示区，请先更换第二应用",Toast.LENGTH_LONG).show();return;}
    mapPackage=pkg;prefs.edit().putString("map_package",pkg).apply();
    MapBridge.syncSelected(activity,pkg);
    if(mapHost!=null)mapHost.select(pkg);
    updateActive();syncMapTheme(false);
   }
   @Override public void onSecondSelected(String pkg){
    secondPackage=pkg;prefs.edit().putString("second_package",pkg).putBoolean("split",true).apply();
    split=true;expanded=false;layout();
    if(secondHost!=null)secondHost.select(pkg);
   }
   @Override public void onRetrySecond(){if(secondHost!=null&&secondPackage!=null&&!secondPackage.isEmpty()){secondHost.select(secondPackage);secondHost.retry();}}
   @Override public void onFullscreenSecond(){if(secondPackage!=null&&!secondPackage.isEmpty())openFullscreen(secondPackage);}
   @Override public void onReturnPage0Temporary(){skipPersistNextSettle=true;switchToPage(0,false);}
   @Override public void onExitDesktop(){exitDesktop();}
   @Override public void onThemeChanged(){refreshTheme(true);}
   @Override public void onMapThemeSyncChanged(boolean sync){syncMapTheme(true);}
   @Override public void onMapScaleChanged(float scale){if(mapHost!=null)mapHost.setUiScale(scale);}
   @Override public void onLaneScaleModeChanged(String mode){if(mapHost!=null)mapHost.setLaneScaleMode(mode);}
   @Override public void onRandomizeWallpaper(){wallpaper.randomize(ModernDesktop.this::suppressVideoNow);}
  };
 }

 private int findPagerInsertIndex(){
  int insert=content.getChildCount();
  for(int i=0;i<content.getChildCount();i++){
   View child=content.getChildAt(i);
   int id=child.getId();
   if(id==View.NO_ID)continue;
   String name;
   try{name=activity.getResources().getResourceEntryName(id);}catch(Exception ignored){continue;}
   if(!"startup_wallpaper_preview".equals(name)&&!"wallpaper_pager".equals(name)){insert=i;break;}
  }
  return insert;
 }

 private void adoptPage0Views(){
  originalClock=findNamed("clock_widget");
  if(originalClock!=null)clockVisibility=originalClock.getVisibility();
  originalPip=findNamed("pip_container");
  originalWidgets=findNamed("widget_bar_container");
  for(View child:new View[]{originalClock,originalPip,originalWidgets}){
   if(child!=null&&child.getParent()==content){
    ViewGroup.LayoutParams lp=child.getLayoutParams();
    reparentedPage0.put(child,lp);
    content.removeView(child);
    pager.page0.addView(child,lp);
   }
  }
 }

 private View findNamed(String name){
  int id=activity.getResources().getIdentifier(name,"id",activity.getPackageName());
  return id==0?null:activity.findViewById(id);
 }

 private void scheduleIdlePrewarm(){
  if(idlePrewarmScheduled||root!=null)return;
  idlePrewarmScheduled=true;
  try{
   Looper.myQueue().addIdleHandler(()->{
    if(!destroyed&&root==null){build();setPage1ChromeVisible(false);}
    return false;
   });
  }catch(Throwable ignored){}
 }

 private boolean onActivityDispatchTouch(MotionEvent event){
  int action=event.getActionMasked();
  if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)wallpaper.lockPagerSwipe();
  int pointers=event.getPointerCount();
  // 三指以上始终交还原版 MainActivity 处理空调风量/温度手势。
  if(pointers>=3){
   twoFingerBypass=false;
   if(pager.isTransitioning())pager.cancelActiveDrag();
   return false;
  }
  if(action==MotionEvent.ACTION_DOWN)twoFingerBypass=false;
  // 第 2 页及翻页过渡期内任意双指均直透 Window，防止误触原版 60dp 画中画开关。
  if(modern||pager.isTransitioning()||twoFingerBypass){
   if(pointers==2&&(action==MotionEvent.ACTION_POINTER_DOWN||twoFingerBypass)){
    twoFingerBypass=true;
    if(!activity.getWindow().superDispatchTouchEvent(event))activity.onTouchEvent(event);
    if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)twoFingerBypass=false;
    return true;
   }else if(twoFingerBypass){
    if(!activity.getWindow().superDispatchTouchEvent(event))activity.onTouchEvent(event);
    if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||pointers<=1)twoFingerBypass=false;
    return true;
   }
  }
  if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)twoFingerBypass=false;
  return false;
 }

 /** 精准判定原版画中画真实可见态，防止收起/关闭后的全屏 match_parent 空壳锁死翻页。 */
 private boolean hitVisibleLegacyPip(float x,float y,boolean swipeBlockOnly){
  if(originalPip==null||originalPip.getVisibility()!=View.VISIBLE)return false;
  if(!(originalPip instanceof ViewGroup))return pager.hitView(originalPip,x,y);
  ViewGroup container=(ViewGroup)originalPip;
  if(container.getChildCount()==0)return false;
  View pipRoot=container.getChildAt(0);
  int w=pager.getWidth()>0?pager.getWidth():activity.getResources().getDisplayMetrics().widthPixels;
  if(pipRoot.getVisibility()!=View.VISIBLE||pipRoot.getAlpha()<=0.05f||Math.abs(pipRoot.getTranslationX())>=Math.max(1,w)*0.8f)return false;
  if(swipeBlockOnly){
   if(pipRightPanelId<0)pipRightPanelId=activity.getResources().getIdentifier("pip_right_panel","id",activity.getPackageName());
   if(pipDividerId<0)pipDividerId=activity.getResources().getIdentifier("pip_divider","id",activity.getPackageName());
   View rightPanel=pipRightPanelId==0?null:container.findViewById(pipRightPanelId);
   View pipDivider=pipDividerId==0?null:container.findViewById(pipDividerId);
   if(rightPanel!=null||pipDivider!=null)return pager.hitView(rightPanel,x,y)||pager.hitView(pipDivider,x,y);
  }
  return pager.hitView(pipRoot,x,y);
 }

 /** 第 2 页全天候翻页滑轨：44dp 融色地图底条 + 非虚拟屏侧翼栏。 */
 private boolean isTouchInPage1SwipeRail(float x,float y){
  if(root==null)return true;
  if(pager.hitView(mapBar,x,y))return true;
  if(pager.hitView(mapHost,x,y))return false;
  if(split&&!expanded&&pager.hitView(secondHost,x,y))return false;
  return true;
 }

 private void handleBlankDoubleTap(){
  if(destroyed||modern)return;
  wallpaper.randomize(()->{
   View wp=wallpaper.pager();
   if(wp!=null){wp.animate().cancel();wp.setAlpha(0.75f);wp.animate().alpha(1f).setDuration(180).start();}
  });
 }

 private void handleDragStart(){
  if(destroyed)return;
  handler.removeCallbacks(hibernateTask);
  if(mapHost!=null)mapHost.cancelGesture();
  if(secondHost!=null)secondHost.cancelGesture();
  pager.page0.setVisibility(View.VISIBLE);
  if(root==null)build();
  setPage1ChromeVisible(true);
  setSidePanelLayer(true);
  if(!modern){
   LegacyPip.suspendVisible();
   pipSuspendedByDrag=true;
   if(mapHost!=null)mapHost.wakeSurface();
   if(split&&!expanded&&secondHost!=null)secondHost.wakeSurface();
  }
 }

 private void handleScrollProgress(int fromPage,int toPage,float progress,int direction){
  if(destroyed)return;
  float dimAlpha=fromPage==1?(1f-progress):(toPage==1?progress:0f);
  // 壁纸保持静止（移除 6% 视差平移），避免露边与全屏逐帧合成。
  dimOverlay.setAlpha(dimAlpha);
 }

 /** 滑页拖拽期间仅对侧翼栏开临时硬件层；分屏时侧翼栏含 SurfaceView，开层会使挖洞区被合成遮挡，故跳过。 */
 private void setSidePanelLayer(boolean on){
  if(sidePanel==null)return;
  int type=on&&!split?View.LAYER_TYPE_HARDWARE:View.LAYER_TYPE_NONE;
  if(sidePanel.getLayerType()!=type)sidePanel.setLayerType(type,null);
 }

 private void handlePageSettled(int page){
  if(destroyed)return;
  setSidePanelLayer(false);
  boolean dragPip=pipSuspendedByDrag;pipSuspendedByDrag=false;
  boolean skipPersist=skipPersistNextSettle;
  skipPersistNextSettle=false;
  boolean next=page==1;
  boolean wasModern=modern;
  if(wasModern!=next)modeEpoch++;
  if(initialized&&wasModern!=next&&!skipPersist)prefs.edit().putString("desktop_mode",next?"modern":"classic").apply();
  if(wasModern&&!next){releaseLegacyTransition();legacyTransition=LegacyPip.acquire(activity);}
  modern=next;
  LegacyPip.mode(activity,next);
  if(next)releaseLegacyTransition();
  if(wasModern!=next){
   externalLaunch.cancelFullscreen();
   if(mapHost!=null)mapHost.cancelFullscreen();
   if(secondHost!=null)secondHost.cancelFullscreen();
  }
  int softInput=next?(originalSoftInputMode&~WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING:originalSoftInputMode;
  if(activity.getWindow().getAttributes().softInputMode!=softInput)activity.getWindow().setSoftInputMode(softInput);
  dimOverlay.setAlpha(next?1f:0f);
  View wp=wallpaper.pager();
  if(wp!=null)wp.setTranslationX(0f);
  updateIndicator(page);
  if(next){
   handler.removeCallbacks(hibernateTask);
   LegacyPip.suspendVisible();
   if(root==null)build();
   setPage1ChromeVisible(true);
   pager.page0.setVisibility(View.INVISIBLE);
   boolean stolen=LegacyPip.consumeLegacyActivated();
   if(stolen&&mapHost!=null&&mapHost.target()!=null)mapHost.reclaimTask();
   else mapHost.select(mapPackage);
   if(split&&secondPackage!=null&&!secondPackage.isEmpty())secondHost.select(secondPackage);
   updateActive();
   wallpaper.suppressBackgroundVideo();
   handler.removeCallbacks(suppressVideoTask);
   handler.postDelayed(suppressVideoTask,750L);
  }else{
   handler.removeCallbacks(suppressVideoTask);
   pager.page0.setVisibility(View.VISIBLE);
   if(originalClock!=null){
    boolean showClock=activity.getSharedPreferences("launcher_prefs",0).getBoolean("clock_visible",clockVisibility==View.VISIBLE);
    originalClock.setVisibility(showClock?View.VISIBLE:View.GONE);
   }
   setPage1ChromeVisible(false);
   updateActive();
   if(!wasModern&&dragPip){
    // 短滑/取消/多指打断回弹：恢复拖动起手时暂停的原版画中画，并让已唤醒的虚拟屏重新进入休眠倒计时。
    if(visible)LegacyPip.restoreVisible(activity);
    scheduleHibernate();
   }
   if(wasModern){
    scheduleHibernate();
    final int epoch=modeEpoch;
    Runnable finishTransition=()->{
     if(destroyed||modern||epoch!=modeEpoch)return;
     releaseLegacyTransition();
     if(visible)LegacyPip.restoreVisible(activity);
     else legacyReady=true;
    };
    if(mapHost!=null&&secondHost!=null)mapHost.afterCommands(()->secondHost.afterCommands(finishTransition));
    else if(mapHost!=null)mapHost.afterCommands(finishTransition);
    else finishTransition.run();
   }
   wallpaper.resumeVideoIfNeeded();
  }
 }

 private void setPage1ChromeVisible(boolean shown){
  if(root!=null&&chromeApplied&&page1ChromeShown==shown)return;
  page1ChromeShown=shown;
  if(root==null)return;
  chromeApplied=true;
  int vis=shown?View.VISIBLE:View.INVISIBLE;
  if(mapBar!=null)mapBar.setVisibility(vis);
  if(divider!=null)divider.setVisibility(shown&&!expanded?View.VISIBLE:View.INVISIBLE);
  if(railHeader!=null)railHeader.setVisibility(vis);
  if(sideHeader!=null)sideHeader.setVisibility(vis);
  if(media!=null)media.setVisibility(shown&&!split&&!expanded?View.VISIBLE:View.INVISIBLE);
  if(tyres!=null)tyres.setVisibility(tyreVisibility());
  pager.page1.setImportantForAccessibility(shown?View.IMPORTANT_FOR_ACCESSIBILITY_AUTO:View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
 }

 private int tyreVisibility(){
  if(!showTyres||expanded||compactSideHeight)return View.GONE;
  return page1ChromeShown?View.VISIBLE:View.INVISIBLE;
 }

 private void scheduleHibernate(){handler.removeCallbacks(hibernateTask);handler.postDelayed(hibernateTask,HIBERNATE_DELAY_MS);}
 private void hibernateDisplays(){if(destroyed||modern||pager.isTransitioning())return;if(mapHost!=null)mapHost.hibernateSurface();if(secondHost!=null)secondHost.hibernateSurface();}
 void switchToPage(int page,boolean animate){if(destroyed)return;if(animate)pager.smoothScrollToPage(page,page==1?-1:1);else pager.setCurrentPageImmediate(page);}

 private void updateIndicator(int page){
  boolean p0=page==0;
  int w0=dp(p0?18:6),w1=dp(p0?6:18);
  dot0Bg.setColor(p0?0xffffffff:0x80ffffff);
  dot1Bg.setColor(p0?0x80ffffff:0xffffffff);
  if(dot0.getLayoutParams().width!=w0||dot1.getLayoutParams().width!=w1){dot0.getLayoutParams().width=w0;dot1.getLayoutParams().width=w1;pageIndicator.requestLayout();}
 }

 int dp(float value){return theme.dp(value);}

 /** 主题脏检查：明暗未变且非强制刷新时跳过整树 Drawable 重建，消除 onResume 冗余重绘。 */
 private void refreshTheme(boolean force){
  if(destroyed)return;
  boolean changed=theme.refreshPalette();
  if(force||changed){
   dimOverlay.setBackground(theme.backdrop());
   pageIndicator.setBackground(theme.pageIndicatorBackground());
   segmentThumbBg=null;
   if(root!=null){
    if(media!=null)media.invalidateIconCache();
    theme.recolor(root);
    updateSegmentTabs();
    if(tyres!=null)tyres.refreshStyles();
    if(dividerHandle!=null)dividerHandle.setBackground(theme.dividerHandle(false));
    if(ratioBadge!=null){ratioBadge.setBackground(theme.ratioBadgeBackground());ratioBadge.setTextColor(theme.ink);}
    theme.markApplied();
   }
  }
  syncMapTheme(false);
 }

 /** 居中图标与自适应窄屏文字标签（仅地图底栏与播控键使用）：空间充裕时图标+文字居中，窄地图大字体下自动收起图标并微缩字号防省略。 */
 private final class IconLabel extends TextView {
  private int lastAvailW=-1,lastTextHash;private float lastScaled=-1f;
  IconLabel(){super(activity);}
  /** 外部（如主题 recolor）改动图标后作废测量缓存，下次测量重新判定图标显隐。 */
  @Override public void setCompoundDrawables(Drawable left,Drawable top,Drawable right,Drawable bottom){super.setCompoundDrawables(left,top,right,bottom);lastAvailW=-1;}
  @Override protected void onMeasure(int w,int h){
   if("map-action".equals(getTag(DesktopTheme.TAG_ROLE))&&MeasureSpec.getMode(w)==MeasureSpec.EXACTLY){
    int availW=MeasureSpec.getSize(w);
    float scaled=getResources().getDisplayMetrics().scaledDensity;
    int textHash=getText().hashCode();
    // 仅宽度、字体缩放或文案变化时重算，且一次求出最终字号，避免先放大再缩小反复重建 Layout。
    if(availW!=lastAvailW||scaled!=lastScaled||textHash!=lastTextHash){
     fitMapAction(availW,scaled);
     lastAvailW=availW;lastScaled=scaled;lastTextHash=textHash;
    }
   }
   super.onMeasure(w,h);
  }
  private void fitMapAction(int availW,float scaled){
   Object iconObj=getTag(DesktopTheme.TAG_ICON);
   boolean primary="map-primary".equals(getTag());
   float basePx=(primary?12f:11f)*scaled;
   float current=Math.max(1f,getTextSize());
   float textW=getPaint().measureText(getText().toString())*(basePx/current);
   int iconW=iconObj instanceof String?dp(15)+dp(4):0;
   float targetPx=basePx;int pad;
   if(iconObj instanceof String&&textW+iconW+dp(6)<=availW){
    if(getCompoundDrawables()[0]==null)theme.applyMapIcon(this,(String)iconObj,primary);
    pad=Math.max(dp(3),(availW-(int)Math.ceil(textW+iconW))/2);
   }else{
    if(getCompoundDrawables()[0]!=null)setCompoundDrawables(null,null,null,null);
    pad=dp(1);
    int textAvail=Math.max(1,availW-pad*2-dp(2));
    if(textW>textAvail)targetPx=basePx*Math.max(0.55f,textAvail/textW*0.96f);
   }
   if(Math.abs(current-targetPx)>0.5f)setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,targetPx);
   if(getPaddingLeft()!=pad||getPaddingRight()!=pad)setPadding(pad,getPaddingTop(),pad,getPaddingBottom());
  }
  @Override protected void onDraw(Canvas canvas){
   Drawable icon=getCompoundDrawables()[1];
   if("transport".equals(getTag(DesktopTheme.TAG_ROLE))||"transport-primary".equals(getTag(DesktopTheme.TAG_ROLE))||"transport-aux".equals(getTag(DesktopTheme.TAG_ROLE))){
    if(icon==null)return;
    Rect bounds=icon.getBounds();
    canvas.save();canvas.translate((getWidth()-bounds.width())/2f-bounds.left,(getHeight()-bounds.height())/2f-bounds.top);icon.draw(canvas);canvas.restore();
   }else super.onDraw(canvas);
  }
 }

 /** 普通文字标签（标准 TextView，无自定义测量开销）。 */
 TextView text(String label,int size,boolean bold){return styleText(new TextView(activity),label,size,bold);}
 private TextView iconText(String label,int size,boolean bold){return styleText(new IconLabel(),label,size,bold);}
 private TextView styleText(TextView v,String label,int size,boolean bold){
  v.setText(label);v.setTextColor(theme.ink);v.setTextSize(size);v.setIncludeFontPadding(false);
  v.setGravity(Gravity.CENTER_VERTICAL);v.setFontFeatureSettings("tnum");v.setMaxLines(1);v.setEllipsize(android.text.TextUtils.TruncateAt.END);
  if(bold)v.setTypeface(MEDIUM);
  return v;
 }

 /** L2 文字按钮（背景由主题 recolor 按 glass-control 统一下发）。 */
 TextView button(String label,Runnable action){return decorateButton(text(label,12,false),label,action);}
 private TextView decorateButton(TextView v,String label,Runnable action){
  v.setGravity(Gravity.CENTER);v.setPadding(dp(8),dp(4),dp(8),dp(4));
  v.setTag("glass-control");v.setBackground(theme.control());v.setMinHeight(dp(44));
  v.setOnClickListener(w->action.run());v.setContentDescription(label);return v;
 }

 LinearLayout.LayoutParams actionParams(int height){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(height),1);p.setMargins(dp(3),0,dp(3),0);return p;}
 /** 纯图标播控键：默认无底 ghost 样式 + 22dp 图标；播放主胶囊由调用方改 tag/role 为 primary-control/transport-primary。 */
 TextView transportButton(String label,String icon,Runnable action){
  TextView view=decorateButton(iconText("",12,false),label,action);
  view.setTextSize(0);
  view.setTag("ghost-control");view.setBackground(theme.ghostControl());
  view.setTag(DesktopTheme.TAG_ICON,icon);view.setTag(DesktopTheme.TAG_ROLE,"transport");
  view.setCompoundDrawables(null,theme.transportIcon(icon,false),null,null);
  return view;
 }
 /** 供 MediaCard 等组件直接取用主题工厂。 */
 DesktopTheme theme(){return theme;}

 private FrameLayout headerButton(String label,String icon,Runnable action,Runnable longAction){
  FrameLayout touch=new FrameLayout(activity);
  touch.setContentDescription(label);touch.setFocusable(true);touch.setOnClickListener(v->action.run());
  if(longAction!=null)touch.setOnLongClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);longAction.run();return true;});
  View glyph=new View(activity){
   private Drawable cachedSymbol;private int cachedSize,cachedColor;
   @Override protected void onDraw(Canvas canvas){
    super.onDraw(canvas);
    int size=Math.min(dp(18),Math.max(0,Math.min(getWidth(),getHeight())-dp(8)));
    if(size==0)return;
    if(cachedSymbol==null||cachedSize!=size||cachedColor!=theme.ink){cachedSymbol=DesktopIcon.create(activity,icon,size,theme.ink);cachedSize=size;cachedColor=theme.ink;}
    canvas.save();canvas.translate((getWidth()-size)/2f,(getHeight()-size)/2f);cachedSymbol.draw(canvas);canvas.restore();
   }
  };
  glyph.setTag("glass-control");
  glyph.setClickable(false);glyph.setFocusable(false);glyph.setContentDescription(null);glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);glyph.setDuplicateParentStateEnabled(true);glyph.setTag(DesktopTheme.TAG_HEADER,"header");
  touch.addView(glyph,new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER));
  return touch;
 }

 /** 卡片只打标签与圆角裁剪，背景由 build 末尾 refreshTheme(true) 统一构建一次。 */
 private void markCard(View card){card.setTag("glass-card");card.setClipToOutline(true);}

 private void addSectionDivider(LinearLayout parent){View rule=new View(activity);rule.setTag("section-divider");LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(1),dp(16));size.gravity=Gravity.CENTER_VERTICAL;parent.addView(rule,size);}

 /** 添加地图底条操作按钮：高频导航项采用高亮主操作胶囊，右侧工具项采用轻质感次级按钮。 */
 private TextView addMapBarAction(LinearLayout parent,String label,String icon,boolean primary,Runnable action){
  if(parent.getChildCount()>0&&!primary){
   View prev=parent.getChildAt(parent.getChildCount()-1);
   if(!"section-divider".equals(prev.getTag()))addSectionDivider(parent);
  }
  TextView item=iconText(label,primary?12:11,primary);
  item.setGravity(Gravity.CENTER);
  item.setPadding(dp(4),0,dp(4),0);
  item.setMinHeight(dp(44));
  item.setContentDescription(label);
  item.setTag(primary?"map-primary":"map-secondary");
  item.setTag(DesktopTheme.TAG_ICON,icon);
  item.setTag(DesktopTheme.TAG_ROLE,"map-action");
  item.setOnClickListener(v->action.run());
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),1);
  parent.addView(item,lp);
  return item;
 }

 private void syncMapTheme(boolean force){if(mapTheme!=null)mapTheme.apply(mapPackage,theme.dark,visible&&modern&&mapHost!=null&&mapHost.isStarted(),prefs.getBoolean("map_theme_sync",true),force);}

 private void applyRootInsets(){
  if(root==null)return;
  int[] insets=LegacyStyle.safeInsets(activity,root);
  // 底部留白至少容纳 36dp 页码热区，保证热区与地图底栏矩形不相交（不抢底栏按钮触摸）。
  int l=insets[0]+dp(8),t=insets[1]+dp(6),r=insets[2]+dp(8),b=Math.max(insets[3]+dp(22),dp(INDICATOR_TOUCH_H));
  if(l!=lastInsetL||t!=lastInsetT||r!=lastInsetR||b!=lastInsetB){
   lastInsetL=l;lastInsetT=t;lastInsetR=r;lastInsetB=b;
   root.setPadding(l,t,r,b);
   if(pageIndicatorTouch.getLayoutParams() instanceof FrameLayout.LayoutParams){
    FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)pageIndicatorTouch.getLayoutParams();
    int nextBottom=b-dp(INDICATOR_TOUCH_H);
    if(p.bottomMargin!=nextBottom){p.bottomMargin=nextBottom;pageIndicatorTouch.setLayoutParams(p);}
   }
  }
 }

 /** 构建第二桌面：沉浸地图 + 44dp 5 键主次分层底条 + 宽热区比例分割柄 + 2+1 呼吸感侧翼栏。 */
 private void build(){
  if(root!=null)return;
  chromeApplied=false;
  root=new LinearLayout(activity){@Override protected void onMeasure(int w,int h){applyRootInsets();super.onMeasure(w,h);}};
  root.setOrientation(LinearLayout.VERTICAL);
  root.setOnApplyWindowInsetsListener((v,insets)->{lastInsetL=-1;applyRootInsets();return insets;});
  pager.page1.addView(root,new FrameLayout.LayoutParams(-1,-1));

  body=new LinearLayout(activity);body.setGravity(Gravity.CENTER_VERTICAL);
  root.addView(body,new LinearLayout.LayoutParams(-1,0,1));

  // 1. 左侧地图面板：顶部与右上角 100% 清空，底部 44dp 融色 5 键主次分层操作条。
  mapPanel=new FrameLayout(activity);
  mapPanel.setTag("map-panel");
  mapPanel.setClipToOutline(true);

  mapHost=new AppHost(activity);
  mapHost.setUiScale(prefs.getFloat("map_ui_scale",1f));
  mapHost.setLaneScaleMode(Policy.laneScaleMode(prefs.getString("lane_ui_scale_mode",Policy.LANE_SCALE_AUTO)));
  mapHost.setOnStarted(()->syncMapTheme(true));
  mapHost.setOnPackageRemoved(this::handleMapRemoved);
  FrameLayout.LayoutParams mapViewport=new FrameLayout.LayoutParams(-1,-1);
  mapViewport.bottomMargin=dp(44);
  mapPanel.addView(mapHost,mapViewport);

  mapBar=new LinearLayout(activity);
  mapBar.setTag("map-bar");
  mapBar.setGravity(Gravity.CENTER_VERTICAL);
  mapBar.setPadding(dp(4),0,dp(4),0);
  mapBar.setContentDescription("地图操作底条");
  addMapBarAction(mapBar,"回家","home",true,()->navigate("home"));
  addMapBarAction(mapBar,"去公司","work",true,()->navigate("company"));
  addSectionDivider(mapBar);
  addMapBarAction(mapBar,"全屏打开","open",false,()->openFullscreen(mapPackage));
  addMapBarAction(mapBar,"选地图","map",false,()->pickApplication(true));
  expandButton=addMapBarAction(mapBar,"放大","expand",false,()->{expanded=!expanded;layout();});
  mapPanel.addView(mapBar,new FrameLayout.LayoutParams(-1,dp(44),Gravity.BOTTOM));

  // 2. 右侧 2+1 呼吸感侧翼栏。
  sidePanel=new LinearLayout(activity){
   private int lastW=-1,lastH=-1;
   @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
    super.onSizeChanged(w,h,oldw,oldh);
    if(w==lastW&&h==lastH)return;
    lastW=w;lastH=h;
    compactSideHeight=h>0&&h<dp(240);
    if(tyres!=null)tyres.setVisibility(tyreVisibility());
   }
  };
  sidePanel.setOrientation(LinearLayout.VERTICAL);

  // 2.1 46dp 极简顶栏：大号等宽时钟 + 并排日期 + [随机壁纸 / 设置 / 最小化(长按退出)]
  railHeader=new LinearLayout(activity);
  railHeader.setGravity(Gravity.CENTER_VERTICAL);
  railHeader.setPadding(dp(10),0,dp(4),0);
  markCard(railHeader);
  final TextClock clock=new TextClock(activity);
  clock.setSingleLine(true);clock.setFormat12Hour("HH:mm");clock.setFormat24Hour("HH:mm");
  clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,CLOCK_DIP);clock.setIncludeFontPadding(false);
  clock.setFontFeatureSettings("tnum");
  clock.setTypeface(MEDIUM);
  dateLabel=text(currentDateText(),11,false);dateLabel.setTag("muted");
  LinearLayout identity=new LinearLayout(activity){
   private int lastW=-1,lastDateHash;private float lastScaled=-1f;
   @Override protected void onMeasure(int wSpec,int hSpec){
    int availW=MeasureSpec.getSize(wSpec);
    float scaled=getResources().getDisplayMetrics().scaledDensity;
    int dateHash=dateLabel.getText().hashCode();
    // 仅宽度、字体缩放或日期文案变化时重算；一次求出时钟最终字号，避免每次测量先复位再缩小。
    if(availW>0&&(availW!=lastW||scaled!=lastScaled||dateHash!=lastDateHash)){
     lastW=availW;lastScaled=scaled;lastDateHash=dateHash;
     float basePx=CLOCK_DIP*getResources().getDisplayMetrics().density;
     float cw=clock.getPaint().measureText("00:00")*(basePx/Math.max(1f,clock.getTextSize()));
     float dw=dateLabel.getPaint().measureText(dateLabel.getText().toString())+dp(6);
     boolean fitsDate=cw+dw<=availW&&dateLabel.getPaint().getFontSpacing()<=dp(42);
     int vis=fitsDate?VISIBLE:GONE;
     if(dateLabel.getVisibility()!=vis)dateLabel.setVisibility(vis);
     float target=!fitsDate&&cw>availW?basePx*Math.max(0.6f,availW/cw):basePx;
     if(Math.abs(clock.getTextSize()-target)>0.5f)clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,target);
    }
    super.onMeasure(wSpec,hSpec);
   }
  };
  identity.setOrientation(LinearLayout.HORIZONTAL);
  identity.setGravity(Gravity.CENTER_VERTICAL);
  identity.addView(clock,new LinearLayout.LayoutParams(-2,-2));
  LinearLayout.LayoutParams datePos=new LinearLayout.LayoutParams(0,-2,1);datePos.leftMargin=dp(6);
  identity.addView(dateLabel,datePos);
  railHeader.addView(identity,new LinearLayout.LayoutParams(0,-1,1));
  railHeader.addView(headerButton("随机壁纸","wallpaper",()->wallpaper.randomize(this::suppressVideoNow),null),new LinearLayout.LayoutParams(dp(34),dp(44)));
  railHeader.addView(headerButton("设置","layout",dialogs::showSettings,null),new LinearLayout.LayoutParams(dp(34),dp(44)));
  railHeader.addView(headerButton("最小化智UI","minimize",this::minimizeDesktop,this::exitDesktop),new LinearLayout.LayoutParams(dp(34),dp(44)));
  sidePanel.addView(railHeader,new LinearLayout.LayoutParams(-1,dp(46)));

  // 2.2 核心主功能卡：顶部 [音乐 | 应用分屏] 分段切换胶囊 + [应用选项]
  LinearLayout playback=new LinearLayout(activity);
  playback.setOrientation(LinearLayout.VERTICAL);
  markCard(playback);
  sideHeader=new LinearLayout(activity);
  sideHeader.setGravity(Gravity.CENTER_VERTICAL);
  sideHeader.setPadding(dp(8),dp(4),dp(6),dp(2));
  LinearLayout segment=new LinearLayout(activity);
  segment.setGravity(Gravity.CENTER_VERTICAL);
  segment.setTag("segment-track");
  segment.setPadding(dp(2),dp(2),dp(2),dp(2));
  musicTab=text("音乐",12,true);musicTab.setGravity(Gravity.CENTER);musicTab.setContentDescription("音乐卡片");
  musicTab.setOnClickListener(v->setSplitMode(false));
  splitTab=text("应用分屏",12,false);splitTab.setGravity(Gravity.CENTER);splitTab.setContentDescription("应用分屏");
  splitTab.setOnClickListener(v->setSplitMode(true));
  splitTab.setOnLongClickListener(v->{pickApplication(false);return true;});
  segment.addView(musicTab,new LinearLayout.LayoutParams(0,dp(30),1));
  segment.addView(splitTab,new LinearLayout.LayoutParams(0,dp(30),1));
  sideHeader.addView(segment,new LinearLayout.LayoutParams(0,dp(34),1));
  TextView optBtn=button("应用选项",dialogs::showSecondOptions);
  optBtn.setTextSize(11);optBtn.setMinHeight(0);optBtn.setPadding(dp(4),0,dp(4),0);
  LinearLayout.LayoutParams optPos=new LinearLayout.LayoutParams(dp(60),dp(34));optPos.leftMargin=dp(6);
  sideHeader.addView(optBtn,optPos);
  playback.addView(sideHeader,new LinearLayout.LayoutParams(-1,dp(42)));

  sideBody=new FrameLayout(activity);
  playback.addView(sideBody,new LinearLayout.LayoutParams(-1,0,1));
  media=new MediaCard(activity,this);
  sideBody.addView(media,new FrameLayout.LayoutParams(-1,-1));
  secondHost=new AppHost(activity);
  secondHost.setOnPackageRemoved(this::handleSecondRemoved);
  sideBody.addView(secondHost,new FrameLayout.LayoutParams(-1,-1));
  LinearLayout.LayoutParams playPos=new LinearLayout.LayoutParams(-1,0,1);playPos.topMargin=dp(8);
  sidePanel.addView(playback,playPos);

  // 2.3 底部 64dp 紧凑胎压胶囊条。
  tyres=new TyreCard(activity,this);
  markCard(tyres);
  LinearLayout.LayoutParams tyrePos=new LinearLayout.LayoutParams(-1,dp(64));tyrePos.topMargin=dp(8);
  sidePanel.addView(tyres,tyrePos);

  // 3. 16dp 宽热区分割柄 + 中央 4dp 精致细条 + 拖动实时比例气泡与刻度磁吸。
  divider=new FrameLayout(activity);
  divider.setContentDescription("长按拖动调整地图与应用比例");
  dividerHandle=new View(activity);
  divider.addView(dividerHandle,new FrameLayout.LayoutParams(dp(4),dp(52),Gravity.CENTER));

  ratioBadge=text("78 : 22",14,true);
  ratioBadge.setGravity(Gravity.CENTER);
  ratioBadge.setPadding(dp(16),dp(8),dp(16),dp(8));
  ratioBadge.setElevation(dp(8));
  ratioBadge.setClickable(false);
  ratioBadge.setFocusable(false);
  ratioBadge.setVisibility(View.GONE);
  FrameLayout.LayoutParams badgePos=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
  badgePos.topMargin=dp(72);
  pager.page1.addView(ratioBadge,badgePos);

  divider.setOnTouchListener(new View.OnTouchListener(){
   private boolean armed;
   private float startX,startY;
   private final int[] origin=new int[2];private int bodyLeft;
   private final Runnable armTask=()->{
    armed=true;
    body.getLocationOnScreen(origin);bodyLeft=origin[0];
    divider.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    dividerHandle.getLayoutParams().width=dp(6);
    dividerHandle.setBackground(theme.dividerHandle(true));
    dividerHandle.requestLayout();
    showRatioBadge();
    mapHost.cancelGesture();secondHost.cancelGesture();
    mapHost.setResizing(true);secondHost.setResizing(true);
    body.requestDisallowInterceptTouchEvent(true);
   };
   @Override public boolean onTouch(View view,MotionEvent event){
    int action=event.getActionMasked();
    if(action==MotionEvent.ACTION_DOWN){
     armed=false;startX=event.getRawX();startY=event.getRawY();
     handler.removeCallbacks(armTask);
     handler.postDelayed(armTask,DIVIDER_HOLD_MS);
     return true;
    }
    if(action==MotionEvent.ACTION_MOVE){
     if(!armed){
      if(Math.abs(event.getRawX()-startX)>dp(12)||Math.abs(event.getRawY()-startY)>dp(12)){
       handler.removeCallbacks(armTask);
       return false;
      }
      return true;
     }
     float fraction=(event.getRawX()-bodyLeft)/Math.max(1,body.getWidth());
     float next=snapRatio(Policy.ratio(swapped?1f-fraction:fraction));
     if(Math.abs(next-ratio)>0.01f){ratio=next;weights();showRatioBadge();}
     return true;
    }
    handler.removeCallbacks(armTask);
    if(armed){
     armed=false;
     resetDividerVisual();
     prefs.edit().putFloat("map_ratio",ratio).apply();
     body.requestDisallowInterceptTouchEvent(false);
     mapHost.setResizing(false);secondHost.setResizing(false);
    }
    return true;
   }
  });

  mapPackage=MapBridge.selectedModern(activity);
  secondPackage=prefs.getString("second_package","");
  if(mapPackage.equals(secondPackage)){secondPackage="";prefs.edit().remove("second_package").apply();}
  reorder();
  theme.invalidate();
  refreshTheme(true);
 }

 private static float snapRatio(float raw){
  for(float snap:RATIO_SNAPS)if(Math.abs(raw-snap)<0.014f)return snap;
  return raw;
 }

 private void showRatioBadge(){
  if(ratioBadge==null)return;
  int pct=Math.round(ratio*100);
  ratioBadge.setText(pct+" : "+(100-pct));
  if(ratioBadge.getVisibility()!=View.VISIBLE){ratioBadge.setVisibility(View.VISIBLE);ratioBadge.bringToFront();}
 }

 private void resetDividerVisual(){
  if(dividerHandle!=null){
   dividerHandle.getLayoutParams().width=dp(4);
   dividerHandle.setBackground(theme.dividerHandle(false));
   dividerHandle.requestLayout();
  }
  if(ratioBadge!=null)ratioBadge.setVisibility(View.GONE);
 }

 private static String currentDateText(){
  try{return new SimpleDateFormat("M月d日 E",Locale.CHINA).format(new Date());}
  catch(Exception ignored){return "";}
 }

 private void updateSegmentTabs(){
  if(musicTab==null||splitTab==null)return;
  if(segmentThumbBg==null)segmentThumbBg=theme.segmentThumb();
  TextView active=split?splitTab:musicTab,idle=split?musicTab:splitTab;
  // 先从旧载体摘除再挂到新载体，避免同一 Drawable 的回调被后摘除的 View 清空。
  if(idle.getBackground()!=null)idle.setBackground(null);
  if(active.getBackground()!=segmentThumbBg)active.setBackground(segmentThumbBg);
  active.setTextColor(theme.ink);idle.setTextColor(theme.muted);
  if(active.getTypeface()!=MEDIUM)active.setTypeface(MEDIUM);
  if(idle.getTypeface()!=REGULAR)idle.setTypeface(REGULAR);
 }

 private void setSplitMode(boolean nextSplit){
  if(nextSplit&&(secondPackage==null||secondPackage.isEmpty())){pickApplication(false);return;}
  if(split==nextSplit&&!expanded)return;
  split=nextSplit;expanded=false;
  prefs.edit().putBoolean("split",split).apply();
  layout();
  if(split)secondHost.select(secondPackage);
 }

 private void reorder(){
  if(body==null)return;
  mapHost.cancelGesture();secondHost.cancelGesture();
  body.removeAllViews();
  LinearLayout.LayoutParams space=new LinearLayout.LayoutParams(dp(14),-1);
  body.addView(swapped?sidePanel:mapPanel,new LinearLayout.LayoutParams(0,-1,1));
  body.addView(divider,space);
  body.addView(swapped?mapPanel:sidePanel,new LinearLayout.LayoutParams(0,-1,1));
  layout();
 }

 private void weights(){
  if(mapPanel==null)return;
  ((LinearLayout.LayoutParams)mapPanel.getLayoutParams()).weight=expanded?1f:ratio;
  ((LinearLayout.LayoutParams)sidePanel.getLayoutParams()).weight=expanded?0f:1f-ratio;
  body.requestLayout();
 }

 private void layout(){
  if(root==null)return;
  sidePanel.setVisibility(expanded?View.GONE:View.VISIBLE);
  divider.setVisibility(expanded||!page1ChromeShown?View.INVISIBLE:View.VISIBLE);
  expandButton.setText(expanded?"还原":"放大");
  media.setVisibility(page1ChromeShown&&!split&&!expanded?View.VISIBLE:View.INVISIBLE);
  secondHost.setVisibility(split&&!expanded?View.VISIBLE:View.GONE);
  if(tyres!=null)tyres.setVisibility(tyreVisibility());
  updateSegmentTabs();
  weights();
  updateActive();
 }

 // 保留包私有委托方法供组件与自动化测试直接调起。
 void pickApplication(boolean map){dialogs.pickApplication(map);}
 void pickMusicApplication(){dialogs.pickMusicApplication();}
 private void appearanceDialog(){dialogs.showAppearance();}
 private void mapScaleDialog(){dialogs.showMapScale();}

 private void navigate(String place){
  long now=SystemClock.uptimeMillis();
  if(place.equals(lastNavPlace)&&now-lastNavTime<NAV_DEBOUNCE_MS&&lastNavTime>0)return;
  if(Policy.savedProtocol(mapPackage,place)!=null){
   lastNavTime=now;lastNavPlace=place;
   Toast.makeText(activity,"home".equals(place)?"正在导航回家…":"正在导航去公司…",Toast.LENGTH_SHORT).show();
   mapHost.navigateSaved(place);
   return;
  }
  String uri=Policy.destination(mapPackage,place);
  if(uri==null){Toast.makeText(activity,Policy.isProjection(mapPackage)?"互联投屏请在手机或投屏内发起导航":"此地图未适配收藏地点，请在地图内操作",Toast.LENGTH_LONG).show();return;}
  lastNavTime=now;lastNavPlace=place;
  Toast.makeText(activity,"home".equals(place)?"正在导航回家…":"正在导航去公司…",Toast.LENGTH_SHORT).show();
  mapHost.navigate(uri);
 }

 private String readPackageVersion(){try{String name=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;if(name!=null&&!name.isEmpty())return name;}catch(Exception ignored){}return "1.1-mode2";}
 private void cancelAllFullscreen(){externalLaunch.cancelFullscreen();if(mapHost!=null)mapHost.cancelFullscreen();if(secondHost!=null)secondHost.cancelFullscreen();}
 private void releaseDisplays(){if(mapHost!=null)mapHost.releaseDisplay();if(secondHost!=null)secondHost.releaseDisplay();}
 private void releaseLegacyTransition(){legacyReady=false;if(legacyTransition!=null){legacyTransition.close();legacyTransition=null;}}

 private void minimizeDesktop(){
  cancelAllFullscreen();
  if(DesktopTasks.minimize(activity)){
   releaseDisplays();
   handler.postDelayed(()->{if(!destroyed&&visible&&activity.hasWindowFocus())LegacyPip.cancelDismissHome();},1500L);
  }
 }

 private void exitDesktop(){cancelAllFullscreen();if(DesktopTasks.exit(activity))releaseDisplays();}

 private void handleMapRemoved(){
  if(destroyed)return;
  String next=MapBridge.fallbackMap(activity);
  if(next.equals(mapPackage))return;
  if(next.equals(secondPackage)){secondPackage="";split=false;prefs.edit().remove("second_package").putBoolean("split",false).apply();}
  mapPackage=next;prefs.edit().putString("map_package",next).apply();
  MapBridge.syncSelected(activity,next);
  if(mapHost!=null){mapHost.select(next);layout();syncMapTheme(false);}
 }

 private void handleSecondRemoved(){
  if(destroyed)return;
  secondPackage="";split=false;prefs.edit().remove("second_package").putBoolean("split",false).apply();
  layout();
 }

 private void openInternal(String className){try{activity.startActivity(new Intent().setClassName(activity.getPackageName(),className));}catch(Exception e){Toast.makeText(activity,"应用列表入口不可用",Toast.LENGTH_SHORT).show();}}
 private void openFullscreen(String pkg){MapBridge.open(activity,pkg);}

 private void updateActive(){
  boolean shown=visible&&modern;
  if(mapHost!=null)mapHost.setActive(shown);
  if(secondHost!=null)secondHost.setActive(shown&&split&&!expanded);
  if(media!=null){if(shown&&!split&&!expanded)media.start();else media.stop();}
  if(tyres!=null){if(shown&&showTyres&&!expanded)tyres.start();else tyres.stop();}
  syncMapTheme(false);
 }

 private void initialWallpaper(){if(wallpaperInitialized||!visible)return;handler.removeCallbacks(startupWallpaper);handler.postDelayed(startupWallpaper,120);}
 private void applyInitialWallpaper(){
  if(!visible||destroyed)return;
  int policy=prefs.getInt("wallpaper_policy",2);
  if(policy==0){wallpaperInitialized=true;return;}
  if(!prefs.getBoolean("official_wp_seeded_v3",false)){
   wallpaper.selectPreferredOfficial(matched->{
    wallpaperInitialized=true;
    if(matched)prefs.edit().putBoolean("official_wp_seeded_v3",true).apply();
    suppressVideoNow();
   });
  }else{
   wallpaper.randomize(()->{wallpaperInitialized=true;suppressVideoNow();});
  }
 }

 private void resume(boolean retained){
  if(destroyed)return;
  boolean returningExternal=retained|externalLaunch.returned();
  if(mapHost!=null)returningExternal|=mapHost.desktopReturned();
  if(secondHost!=null)returningExternal|=secondHost.desktopReturned();
  wallpaper.lockPagerSwipe();
  refreshTheme(false);
  boolean wasVisible=visible;visible=true;
  boolean returned=returnGate.resume(SystemClock.uptimeMillis());
  if(dateLabel!=null)dateLabel.setText(currentDateText());
  if(modern){
   updateActive();
   wallpaper.suppressBackgroundVideo();
   handler.removeCallbacks(suppressVideoTask);
   handler.postDelayed(suppressVideoTask,750L);
  }else{
   if(originalClock!=null){
    boolean showClock=activity.getSharedPreferences("launcher_prefs",0).getBoolean("clock_visible",clockVisibility==View.VISIBLE);
    originalClock.setVisibility(showClock?View.VISIBLE:View.GONE);
   }
   updateActive();
   if((returningExternal||legacyReady)&&legacyTransition==null){legacyReady=false;LegacyPip.restoreVisible(activity);}
  }
  initialWallpaper();
  if(wallpaperInitialized&&!wasVisible&&returned&&prefs.getInt("wallpaper_policy",2)==2){
   handler.postDelayed(()->wallpaper.randomize(this::suppressVideoNow),180);
  }
 }

 private void stop(){
  visible=false;
  if(pager.isTransitioning())pager.cancelActiveDrag();
  setSidePanelLayer(false);
  resetDividerVisual();
  externalLaunch.stopped();
  if(mapHost!=null){mapHost.setResizing(false);mapHost.desktopStopped();}
  if(secondHost!=null){secondHost.setResizing(false);secondHost.desktopStopped();}
  PowerManager power=(PowerManager)activity.getSystemService(Context.POWER_SERVICE);
  returnGate.stop(power==null||power.isInteractive(),activity.isChangingConfigurations());
  wallpaper.cancelPending();
  handler.removeCallbacksAndMessages(null);
  updateActive();
 }

 private void suppressVideoNow(){if(!destroyed&&visible&&modern)wallpaper.suppressBackgroundVideo();}

 private void close(){
  activity.getWindow().setSoftInputMode(originalSoftInputMode);
  destroyed=true;
  activity.getSharedPreferences("launcher_prefs",0).unregisterOnSharedPreferenceChangeListener(themeListener);
  dialogs.dismissAll();
  stop();
  pager.close();
  wallpaper.close();
  if(mapHost!=null)mapHost.close(true);
  if(secondHost!=null)secondHost.close(true);
  mapTheme.close();
  externalLaunch.close(true);
  releaseLegacyTransition();
  for(Map.Entry<View,ViewGroup.LayoutParams> entry:reparentedPage0.entrySet()){
   View child=entry.getKey();
   if(child.getParent()==pager.page0){
    pager.page0.removeView(child);
    content.addView(child,entry.getValue());
   }
  }
  reparentedPage0.clear();
  LegacyStyle.detachActivityContainers(activity);
  LegacyPip.clearMode();
  content.removeView(dimOverlay);
  content.removeView(pager);
  content.removeView(pageIndicatorTouch);
 }
}
