package com.xy.launcher.mode2;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Opt-in second desktop layered over the original wallpaper; original vehicle services stay intact. */
public final class ModernDesktop {
 private static final Map<Activity,ModernDesktop> instances=new WeakHashMap<>();
 private final Activity activity;
 private final SharedPreferences prefs;
 private final List<AlertDialog> dialogs=new ArrayList<>();
 private final Map<String,View> classicLayers=new LinkedHashMap<>();
 private static final class LayerState {final float alpha,translationZ;final int accessibility;LayerState(View view){alpha=view.getAlpha();translationZ=view.getTranslationZ();accessibility=view.getImportantForAccessibility();}}
 private final Map<View,LayerState> hiddenLayers=new IdentityHashMap<>();
 private final ViewTreeObserver.OnPreDrawListener classicMask=()->{if(this.modern&&!this.destroyed)maskClassicLayers();return true;};
 private final Handler handler=new Handler(Looper.getMainLooper());
 private final Policy.ReturnGate returnGate=new Policy.ReturnGate();
 private final Wallpaper wallpaper;
 private final ViewGroup content;
 private final TextView classicEntry;
 private LinearLayout root,body,sidePanel,dock;
 private FrameLayout mapPanel;
 private FrameLayout sideBody;
 private View divider;
 private AppHost mapHost,secondHost;
 private MediaCard media;
 private TyreCard tyres;
 private MapTheme mapTheme;
 private final ExternalLaunch externalLaunch;
 private static ExternalLaunch backgroundLaunch;
 private LegacyPip.Lease legacyTransition;private int modeEpoch;private boolean legacyReady;
 private final SharedPreferences.OnSharedPreferenceChangeListener themeListener=(preferences,key)->{if("theme_mode".equals(key)||"light_mode".equals(key))refreshTheme();};
 private TextView secondTitle,splitButton,expandButton;
 private boolean modern,split,expanded,swapped,visible,destroyed,wallpaperInitialized;
 private float ratio;
 private int ink,paper,muted,accent;
 private boolean dark;
 private final Runnable startupWallpaper=this::applyInitialWallpaper;
 private String mapPackage,secondPackage;
 private View originalClock;
 private int clockVisibility=View.VISIBLE;
 private final int originalSoftInputMode;

 public static void attach(Activity activity){
  if(instances.containsKey(activity)||activity.isDestroyed())return;
  try{instances.put(activity,new ModernDesktop(activity));}catch(Throwable e){Log.e("ZhuiMode2","desktop attach",e);Toast.makeText(activity,"第二模式未能初始化，继续使用旧版桌面",Toast.LENGTH_LONG).show();}
 }
 public static void resumed(Activity activity){try{boolean retained=LegacyPip.desktopReturned(activity);if(LegacyPip.restoreBarsIfHidden())LegacyStyle.syncBars();if(backgroundLaunch!=null){backgroundLaunch.close();backgroundLaunch=null;}attach(activity);ModernDesktop ui=instances.get(activity);if(ui!=null)ui.resume(retained);}catch(Throwable e){Log.e("ZhuiMode2","resume",e);}}
 public static void configured(Activity activity){ModernDesktop ui=instances.get(activity);if(ui!=null)ui.refreshTheme();}
 public static void stopped(Activity activity){ModernDesktop ui=instances.get(activity);if(ui!=null)ui.stop();}
 public static void destroyed(Activity activity){ModernDesktop ui=instances.remove(activity);if(ui!=null)ui.close();}
 /** 将任务迁至主屏前先排空待执行的虚拟屏启动命令。 */
 static boolean openOnMainScreen(android.content.Context caller,String pkg,java.util.function.BooleanSupplier action){
  if(caller instanceof Activity)attach((Activity)caller);
  for(ModernDesktop ui:new java.util.ArrayList<>(instances.values())){
   if(ui==null||ui.activity.isDestroyed())continue;
   AppHost host=ui.mapHost!=null&&pkg.equals(ui.mapHost.target())?ui.mapHost:ui.secondHost!=null&&pkg.equals(ui.secondHost.target())?ui.secondHost:null;
   if(host!=null){host.openFullscreenChecked(action,ui::updateActive,ui.visible);return true;}
  }
  for(ModernDesktop ui:new java.util.ArrayList<>(instances.values()))if(ui!=null&&!ui.destroyed){ui.externalLaunch.open(pkg,action,ui.visible);return true;}
  // 无存活 MainActivity 时使用一次性后台调度器，执行完自动交接全屏保护并关闭线程池。
  if(backgroundLaunch!=null)backgroundLaunch.close();backgroundLaunch=ExternalLaunch.oneshot(caller);backgroundLaunch.open(pkg,action,false);return true;
 }
 public static void wallpaperReady(android.content.Context context){if(context instanceof Activity){ModernDesktop ui=instances.get((Activity)context);if(ui!=null)ui.initialWallpaper();}}

 private ModernDesktop(Activity activity){
  originalSoftInputMode=activity.getWindow().getAttributes().softInputMode;
  this.activity=activity;externalLaunch=new ExternalLaunch(activity);MediaCard.defaultMusic(activity);prefs=activity.getSharedPreferences("mode2_prefs",0);wallpaper=new Wallpaper(activity);
  ViewGroup host=(ViewGroup)activity.findViewById(android.R.id.content);
  int wallpaperId=activity.getResources().getIdentifier("wallpaper_pager","id",activity.getPackageName());View pager=wallpaperId==0?null:activity.findViewById(wallpaperId);
  content=pager!=null&&pager.getParent() instanceof FrameLayout?(ViewGroup)pager.getParent():host;
  content.getViewTreeObserver().addOnPreDrawListener(classicMask);
  palette();
  ratio=Policy.ratio(prefs.getFloat("map_ratio",Policy.DEFAULT_RATIO));split=prefs.getBoolean("split",false);swapped=prefs.getBoolean("swapped",false);
  activity.getSharedPreferences("launcher_prefs",0).registerOnSharedPreferenceChangeListener(themeListener);
  mapTheme=new MapTheme(activity);
  classicEntry=button("桌面模式",this::modeDialog);
  FrameLayout.LayoutParams entry=new FrameLayout.LayoutParams(dp(112),dp(44),Gravity.TOP|Gravity.RIGHT);entry.topMargin=dp(82);entry.rightMargin=dp(20);
  content.addView(classicEntry,entry);classicEntry.setElevation(dp(8));
  int clockId=activity.getResources().getIdentifier("clock_widget","id",activity.getPackageName());originalClock=activity.findViewById(clockId);if(originalClock!=null)clockVisibility=originalClock.getVisibility();
  show(Policy.modern(prefs.getString("desktop_mode","classic")),false);
 }
 int dp(float value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
 GradientDrawable panel(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
 private void palette(){
  dark=LegacyStyle.dark(activity);
  ink=dark?0xfff1f6ff:0xff142b43;paper=dark?0xc5213047:0xd8f4f8ff;muted=dark?0xffafc0d8:0xff526a80;accent=dark?0xff85d6ff:0xff176f9a;
 }
 private GradientDrawable glass(boolean control){
  int[] colors=dark?(control?new int[]{0x58445770,0x3224354d}:new int[]{0xb32d4059,0x991b293f}):(control?new int[]{0x90ffffff,0x50f2f7ff}:new int[]{0xc2ffffff,0xa6e4edf8});
  GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,colors);d.setCornerRadius(dp(control?10:16));d.setStroke(Math.max(1,dp(0.5f)),dark?0x487ea8ce:0x88ffffff);return d;
 }
 private Drawable control(){return new RippleDrawable(android.content.res.ColorStateList.valueOf(dark?0x4464c9ff:0x303182ad),glass(true),null);}
 private Drawable backdrop(){return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,dark?new int[]{0x18203048,0x500b1526}:new int[]{0x18ebf3fc,0x30c9d9eb});}
 private void decorateCard(View card){card.setTag("glass-card");card.setBackground(glass(false));card.setElevation(dp(6));card.setClipToOutline(true);}
 private void recolor(View view){
  if(view instanceof AppHost){((AppHost)view).refreshTheme(dark);return;}
  Object tag=view.getTag();if(view instanceof TextView){TextView text=(TextView)view;text.setTextColor("muted".equals(tag)?muted:"lyric-current".equals(tag)?accent:ink);Object icon=view.getTag(0x7f7e0001);if(icon instanceof String){if("transport".equals(view.getTag(0x7f7e0002)))text.setCompoundDrawables(null,DesktopIcon.create(activity,(String)icon,("header".equals(view.getTag(0x7f7e0003))||"play".equals(icon)||"pause".equals(icon)||"previous".equals(icon)||"next".equals(icon)?dp(18):dp(22)),ink),null,null);else if("map-action".equals(view.getTag(0x7f7e0002)))applyMapIcon(text,(String)icon);else applyIcon(text,(String)icon);}}
  if("map-capsule".equals(tag))view.setBackground(capsuleBackground());else if("section-divider".equals(tag))view.setBackgroundColor(dark?0x28dce8f5:0x2843586e);else if("tyre-cell".equals(tag))view.setBackground(insetSurface());else if("glass-card".equals(tag))view.setBackground(glass(false));else if("glass-control".equals(tag))view.setBackground(control());else if("glass-cover".equals(tag))view.setBackground(glass(true));else if("legacy-dock".equals(tag))view.setBackground(panel(LegacyStyle.dockTint(dark),12));else if("dock-item".equals(tag))view.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(dark?0x3364c9ff:0x223182ad),null,panel(0xffffffff,8)));
  if("header".equals(view.getTag(0x7f7e0003)))view.invalidate();
  if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)recolor(group.getChildAt(i));}
 }
 private void refreshTheme(){if(destroyed)return;palette();recolor(classicEntry);if(root!=null){root.setBackground(backdrop());recolor(root);divider.setBackground(panel(dark?0x557da9c9:0x44526c87,4));}syncMapTheme(false);}
 // Center the icon and label as one unit, including wide equal-width dock cells.
 private final class IconLabel extends TextView {
  IconLabel(){super(activity);}
  @Override protected void onMeasure(int w,int h){Drawable left=getCompoundDrawables()[0];if(left!=null&&MeasureSpec.getMode(w)==MeasureSpec.EXACTLY&&(getGravity()&Gravity.HORIZONTAL_GRAVITY_MASK)==Gravity.CENTER_HORIZONTAL){int needed=(int)Math.ceil(getPaint().measureText(getText().toString()))+left.getBounds().width()+getCompoundDrawablePadding();int pad=Math.max(dp(4),(MeasureSpec.getSize(w)-needed)/2);if(getPaddingLeft()!=pad||getPaddingRight()!=pad)setPadding(pad,getPaddingTop(),pad,getPaddingBottom());}super.onMeasure(w,h);}
  @Override protected void onDraw(Canvas canvas){Drawable icon=getCompoundDrawables()[1];if("transport".equals(getTag(0x7f7e0002))&&icon!=null){Rect bounds=icon.getBounds();canvas.save();canvas.translate((getWidth()-bounds.width())/2f-bounds.left,(getHeight()-bounds.height())/2f-bounds.top);icon.draw(canvas);canvas.restore();}else super.onDraw(canvas);}
 }
 TextView text(String label,int size,boolean bold){TextView v=new IconLabel();v.setText(label);v.setTextColor(ink);v.setTextSize(size);v.setIncludeFontPadding(false);v.setGravity(Gravity.CENTER_VERTICAL);v.setFontFeatureSettings("tnum");v.setMaxLines(1);v.setEllipsize(android.text.TextUtils.TruncateAt.END);if(bold)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return v;}
 TextView button(String label,Runnable action){TextView v=text(label,12,false);v.setGravity(Gravity.CENTER);v.setPadding(dp(8),dp(4),dp(8),dp(4));v.setTag("glass-control");v.setBackground(control());v.setMinHeight(dp(44));v.setOnClickListener(w->action.run());v.setContentDescription(label);return v;}
 LinearLayout.LayoutParams actionParams(int height){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(height),1);p.setMargins(dp(3),0,dp(3),0);return p;}
 private void show(boolean next,boolean persist){
  if(destroyed)return;
  if(persist)prefs.edit().putString("desktop_mode",next?"modern":"classic").apply();
  boolean wasModern=modern;if(wasModern!=next)modeEpoch++;
  if(wasModern&&!next){releaseLegacyTransition();legacyTransition=LegacyPip.acquire(activity);}
  modern=next;LegacyPip.mode(activity,next);if(next)releaseLegacyTransition();
  if(persist||wasModern!=next){externalLaunch.cancelFullscreen();if(mapHost!=null)mapHost.cancelFullscreen();if(secondHost!=null)secondHost.cancelFullscreen();}
  activity.getWindow().setSoftInputMode(next?(originalSoftInputMode&~WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING:originalSoftInputMode);
  if(next){
   LegacyPip.suspendVisible();
   if(root==null)build();maskClassicLayers();root.setVisibility(View.VISIBLE);classicEntry.setVisibility(View.GONE);
   if(originalClock!=null)originalClock.setVisibility(View.GONE);
   mapHost.select(mapPackage);if(split&&secondPackage!=null&&!secondPackage.isEmpty())secondHost.select(secondPackage);updateActive();
  }else{
   if(root!=null)root.setVisibility(View.GONE);restoreClassicLayers();classicEntry.setVisibility(View.VISIBLE);classicEntry.bringToFront();
   if(originalClock!=null)originalClock.setVisibility(activity.getSharedPreferences("launcher_prefs",0).getBoolean("clock_visible",clockVisibility==View.VISIBLE)?View.VISIBLE:View.GONE);updateActive();if(wasModern)restoreClassicAfterCommands();
  }
 }
 private void releaseLegacyTransition(){legacyReady=false;if(legacyTransition!=null){legacyTransition.close();legacyTransition=null;}}
 private void restoreClassicIfReady(){if(legacyReady&&visible&&!modern&&!destroyed&&!activity.isFinishing()){releaseLegacyTransition();LegacyPip.restoreVisible(activity);}}
 private void restoreClassicAfterCommands(){
  final int ticket=modeEpoch;mapHost.returnToClassic();secondHost.returnToClassic();
  mapHost.afterCommands(()->secondHost.afterCommands(()->{if(!destroyed&&!modern&&ticket==modeEpoch){legacyReady=true;restoreClassicIfReady();}}));
 }
 private void maskClassicLayers(){
  for(String name:new String[]{"clock_widget","widget_bar_container","pip_container"})if(!classicLayers.containsKey(name)){int id=activity.getResources().getIdentifier(name,"id",activity.getPackageName());View view=id==0?null:activity.findViewById(id);if(view!=null)classicLayers.put(name,view);}
  for(View view:classicLayers.values()){if(!hiddenLayers.containsKey(view))hiddenLayers.put(view,new LayerState(view));view.setAlpha(0);view.setTranslationZ(-view.getElevation()-1f);view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);}
 }
 private void restoreClassicLayers(){for(Map.Entry<View,LayerState> item:hiddenLayers.entrySet()){item.getKey().setAlpha(item.getValue().alpha);item.getKey().setTranslationZ(item.getValue().translationZ);item.getKey().setImportantForAccessibility(item.getValue().accessibility);}hiddenLayers.clear();}
 private final class DesktopDialogBuilder extends AlertDialog.Builder {
  DesktopDialogBuilder(){super(activity);}
  @Override public AlertDialog show(){AlertDialog dialog=super.show();dialogs.add(dialog);dialog.setOnDismissListener(d->dialogs.remove(dialog));return dialog;}
 }
 private void modeDialog(){
  new DesktopDialogBuilder().setTitle("默认桌面模式")
   .setSingleChoiceItems(new String[]{"旧版桌面","第二桌面模式"},Policy.modern(prefs.getString("desktop_mode","classic"))?1:0,(dialog,index)->{dialog.dismiss();show(index==1,true);})
   .setNeutralButton("壁纸设置",(dialog,index)->wallpaperDialog()).setNegativeButton("取消",null).show();
 }
 private void applyIcon(TextView view,String kind){view.setCompoundDrawables(DesktopIcon.create(activity,kind,dp(18),ink),null,null,null);view.setCompoundDrawablePadding(dp(6));}
 TextView iconButton(String label,String icon,Runnable action){TextView view=button(label,action);view.setTag(0x7f7e0001,icon);applyIcon(view,icon);return view;}
 TextView transportButton(String label,String icon,Runnable action){TextView view=button("",action);view.setContentDescription(label);view.setTextSize(0);view.setTag(0x7f7e0001,icon);view.setCompoundDrawables(null,DesktopIcon.create(activity,icon,("header".equals(view.getTag(0x7f7e0003))||"play".equals(icon)||"pause".equals(icon)||"previous".equals(icon)||"next".equals(icon)?dp(18):dp(22)),ink),null,null);view.setTag(0x7f7e0002,"transport");return view;}
 private FrameLayout headerButton(String label,String icon,Runnable action){
  FrameLayout touch=new FrameLayout(activity){@Override protected void onMeasure(int w,int h){if(getChildCount()>0){int size=Math.min(dp(30),Math.max(0,MeasureSpec.getSize(w)-dp(4)));getChildAt(0).getLayoutParams().width=size;getChildAt(0).getLayoutParams().height=size;}super.onMeasure(w,h);}};touch.setContentDescription(label);touch.setFocusable(true);touch.setOnClickListener(v->action.run());
  // 缓存顶栏按钮图标 Drawable，仅在尺寸或主题色变化时重建，避免 onDraw 每帧扫描位图。
  View glyph=new View(activity){
   private Drawable cachedSymbol;private int cachedSize,cachedColor;
   @Override protected void onDraw(Canvas canvas){
    super.onDraw(canvas);
    int size=Math.min(dp(18),Math.max(0,Math.min(getWidth(),getHeight())-dp(8)));
    if(size==0)return;
    if(cachedSymbol==null||cachedSize!=size||cachedColor!=ink){cachedSymbol=DesktopIcon.create(activity,icon,size,ink);cachedSize=size;cachedColor=ink;}
    canvas.save();canvas.translate((getWidth()-size)/2f,(getHeight()-size)/2f);cachedSymbol.draw(canvas);canvas.restore();
   }
  };glyph.setTag("glass-control");glyph.setBackground(control());
  glyph.setClickable(false);glyph.setFocusable(false);glyph.setContentDescription(null);glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);glyph.setDuplicateParentStateEnabled(true);glyph.setTag(0x7f7e0003,"header");
  touch.addView(glyph,new FrameLayout.LayoutParams(dp(30),dp(30),Gravity.CENTER));return touch;
 }
 private void addSectionDivider(LinearLayout parent){View rule=new View(activity);rule.setTag("section-divider");LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(1),dp(18));size.gravity=Gravity.CENTER_VERTICAL;parent.addView(rule,size);}
 private TextView addDock(String label,String icon,Runnable action){if(dock.getChildCount()>0)addSectionDivider(dock);TextView item=iconButton(label,icon,action);item.setTag("dock-item");item.setPadding(dp(6),0,dp(6),0);dock.addView(item,new LinearLayout.LayoutParams(0,dp(44),1));return item;}
 private Drawable capsuleBackground(){return new InsetDrawable(glass(false),0,dp(5),0,dp(5)){@Override public boolean getPadding(Rect padding){padding.setEmpty();return false;}};}
 Drawable insetSurface(){GradientDrawable tile=panel(dark?0x303d5774:0x40ffffff,8);tile.setStroke(Math.max(1,dp(0.5f)),dark?0x304c6a88:0x55ffffff);return new InsetDrawable(tile,0,dp(1),0,dp(1)){@Override public boolean getPadding(Rect padding){padding.setEmpty();return false;}};}
 private LinearLayout mapCapsule(){LinearLayout strip=new LinearLayout(activity);strip.setGravity(Gravity.CENTER_VERTICAL);strip.setTag("map-capsule");strip.setBackground(capsuleBackground());strip.setElevation(dp(3));strip.setClipToOutline(true);return strip;}
 private void applyMapIcon(TextView view,String kind){view.setCompoundDrawables(DesktopIcon.create(activity,kind,dp(16),ink),null,null,null);view.setCompoundDrawablePadding(dp(4));}
 private TextView addMapAction(LinearLayout parent,String label,String icon,Runnable action){if(parent.getChildCount()>0)addSectionDivider(parent);TextView item=text(label,11,false);item.setGravity(Gravity.CENTER);item.setPadding(dp(4),dp(4),dp(4),dp(4));item.setMinHeight(dp(44));item.setContentDescription(label);item.setTag(0x7f7e0001,icon);item.setTag(0x7f7e0002,"map-action");applyMapIcon(item,icon);item.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(dark?0x3364c9ff:0x223182ad),null,panel(0xffffffff,0)));item.setOnClickListener(v->action.run());parent.addView(item,new LinearLayout.LayoutParams(0,dp(44),1));return item;}
 private void syncMapTheme(boolean force){if(mapTheme!=null)mapTheme.apply(mapPackage,dark,visible&&modern&&mapHost!=null&&mapHost.isStarted(),prefs.getBoolean("map_theme_sync",true),force);}
 private void build(){
  root=new LinearLayout(activity){@Override protected void onMeasure(int w,int h){int[] insets=LegacyStyle.safeInsets(activity,this);setPadding(insets[0]+dp(6),insets[1]+dp(6),insets[2]+dp(6),insets[3]+dp(4));super.onMeasure(w,h);}};root.setOrientation(LinearLayout.VERTICAL);root.setBackground(backdrop());root.setClickable(true);root.setOnApplyWindowInsetsListener((v,insets)->{v.requestLayout();return insets;});
  // Keep original interactive overlays (climate, quick settings, vehicle controls) above the desktop.
  int insert=content.getChildCount();for(int i=0;i<content.getChildCount();i++){View child=content.getChildAt(i);if(child==classicEntry)continue;int id=child.getId();if(id!=View.NO_ID){String name;try{name=activity.getResources().getResourceEntryName(id);}catch(Exception ignored){continue;}if(!name.equals("startup_wallpaper_preview")&&!name.equals("wallpaper_pager")){insert=i;break;}}}
  content.addView(root,insert,new FrameLayout.LayoutParams(-1,-1));
  body=new LinearLayout(activity);body.setGravity(Gravity.CENTER_VERTICAL);root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
  mapPanel=new FrameLayout(activity);mapPanel.setBackground(panel(dark?0xff142238:0xffdee8f3,16));mapPanel.setClipToOutline(true);
  mapHost=new AppHost(activity);mapHost.setUiScale(prefs.getFloat("map_ui_scale",1f));mapHost.setOnStarted(()->syncMapTheme(true));mapHost.setOnPackageRemoved(this::handleMapRemoved);
  // Keep native map controls above the 44dp shortcut strip, its 8dp bottom inset and an 8dp gap.
  FrameLayout.LayoutParams mapViewport=new FrameLayout.LayoutParams(-1,-1);mapViewport.bottomMargin=dp(60);mapPanel.addView(mapHost,mapViewport);
  LinearLayout tools=mapCapsule();tools.setContentDescription("地图操作");
  addMapAction(tools,"选地图","map",()->pickApplication(true));
  addMapAction(tools,"重试","refresh",()->mapHost.retry());
  expandButton=addMapAction(tools,"放大","expand",()->{expanded=!expanded;layout();});
  FrameLayout.LayoutParams toolPos=new FrameLayout.LayoutParams(dp(218),dp(44),Gravity.TOP|Gravity.RIGHT);toolPos.setMargins(dp(10),dp(8),dp(10),0);mapPanel.addView(tools,toolPos);
  LinearLayout mapActions=mapCapsule();mapActions.setContentDescription("地图快捷入口");
  addMapAction(mapActions,"回家","home",()->navigate("home"));
  addMapAction(mapActions,"去公司","work",()->navigate("company"));
  addMapAction(mapActions,"全屏打开","expand",()->openFullscreen(mapPackage));
  FrameLayout.LayoutParams shortcutPos=new FrameLayout.LayoutParams(dp(260),dp(44),Gravity.BOTTOM|Gravity.LEFT);shortcutPos.setMargins(dp(10),0,dp(10),dp(8));mapPanel.addView(mapActions,shortcutPos);
  sidePanel=new LinearLayout(activity){@Override protected void onMeasure(int w,int h){boolean compact=MeasureSpec.getSize(h)<dp(320);View header=getChildAt(0);header.getLayoutParams().height=dp(compact?44:58);((ViewGroup)((ViewGroup)header).getChildAt(0)).getChildAt(1).setVisibility(compact?GONE:VISIBLE);View playHeader=((ViewGroup)getChildAt(1)).getChildAt(0);playHeader.getLayoutParams().height=dp(compact?28:36);for(int i=0;i<((ViewGroup)playHeader).getChildCount();i++)((ViewGroup)playHeader).getChildAt(i).getLayoutParams().height=dp(compact?28:36);getChildAt(3).setVisibility(compact?GONE:VISIBLE);super.onMeasure(w,h);}};sidePanel.setOrientation(LinearLayout.VERTICAL);
  LinearLayout railHeader=new LinearLayout(activity){@Override protected void onMeasure(int w,int h){int available=MeasureSpec.getSize(w)-getPaddingLeft()-getPaddingRight();int width=Math.min(dp(38),Math.max(0,(available-dp(62)-dp(12))/4));for(int i=1;i<getChildCount();i++){LinearLayout.LayoutParams p=(LinearLayout.LayoutParams)getChildAt(i).getLayoutParams();p.width=width;p.leftMargin=dp(i==1?6:4);}super.onMeasure(w,h);}};railHeader.setGravity(Gravity.CENTER_VERTICAL);railHeader.setPadding(dp(8),0,dp(6),0);decorateCard(railHeader);
  LinearLayout identity=new LinearLayout(activity);identity.setOrientation(LinearLayout.VERTICAL);identity.setGravity(Gravity.CENTER_VERTICAL);
  TextClock clock=new TextClock(activity){@Override protected void onMeasure(int w,int h){setTextSize(28);int available=MeasureSpec.getSize(w)-getCompoundPaddingLeft()-getCompoundPaddingRight();float required=getPaint().measureText("00:00");if(available>0&&required>available)setTextSize(28*available/required);super.onMeasure(w,h);}};clock.setSingleLine(true);clock.setFormat12Hour("HH:mm");clock.setFormat24Hour("HH:mm");clock.setTextSize(28);clock.setTextColor(ink);clock.setIncludeFontPadding(false);clock.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL));identity.addView(clock);
  TextView subtitle=text("第二桌面",11,false);subtitle.setTag("muted");identity.addView(subtitle);railHeader.addView(identity,new LinearLayout.LayoutParams(0,-1,1));
  railHeader.addView(headerButton("最小化智UI","minimize",this::minimizeDesktop),new LinearLayout.LayoutParams(dp(40),dp(44)));
  railHeader.addView(headerButton("退出智UI","exit",this::exitDesktop),new LinearLayout.LayoutParams(dp(40),dp(44)));
  railHeader.addView(headerButton("随机壁纸","wallpaper",()->wallpaper.randomize()),new LinearLayout.LayoutParams(dp(40),dp(44)));
  railHeader.addView(headerButton("设置","settings",this::settingsDialog),new LinearLayout.LayoutParams(dp(40),dp(44)));
  sidePanel.addView(railHeader,new LinearLayout.LayoutParams(-1,dp(58)));
  LinearLayout playback=new LinearLayout(activity);playback.setOrientation(LinearLayout.VERTICAL);decorateCard(playback);
  LinearLayout sideHeader=new LinearLayout(activity);sideHeader.setGravity(Gravity.CENTER_VERTICAL);sideHeader.setPadding(dp(10),0,dp(6),0);
  secondTitle=text("音乐",13,true);sideHeader.addView(secondTitle,new LinearLayout.LayoutParams(0,dp(36),1));sideHeader.addView(button("应用选项",this::secondOptions),new LinearLayout.LayoutParams(dp(68),dp(36)));playback.addView(sideHeader);
  sideBody=new FrameLayout(activity);playback.addView(sideBody,new LinearLayout.LayoutParams(-1,0,1));media=new MediaCard(activity,this);sideBody.addView(media,new FrameLayout.LayoutParams(-1,-1));secondHost=new AppHost(activity);secondHost.setOnPackageRemoved(this::handleSecondRemoved);sideBody.addView(secondHost,new FrameLayout.LayoutParams(-1,-1));
  LinearLayout.LayoutParams playPos=new LinearLayout.LayoutParams(-1,0,1);playPos.topMargin=dp(8);sidePanel.addView(playback,playPos);
  tyres=new TyreCard(activity,this);decorateCard(tyres);LinearLayout.LayoutParams tyrePos=new LinearLayout.LayoutParams(-1,dp(112));tyrePos.topMargin=dp(8);sidePanel.addView(tyres,tyrePos);
  TextView applications=iconButton("选择应用并分屏","split",()->pickApplication(false));LinearLayout.LayoutParams appsPos=new LinearLayout.LayoutParams(-1,dp(44));appsPos.topMargin=dp(8);sidePanel.addView(applications,appsPos);
  divider=new View(activity);divider.setContentDescription("拖动调整地图与应用比例");
  divider.setOnTouchListener((view,event)->{
   int action=event.getActionMasked();if(action==MotionEvent.ACTION_DOWN){mapHost.cancelGesture();secondHost.cancelGesture();mapHost.setResizing(true);secondHost.setResizing(true);body.requestDisallowInterceptTouchEvent(true);}
   if(action==MotionEvent.ACTION_MOVE){int[] origin=new int[2];body.getLocationOnScreen(origin);float fraction=(event.getRawX()-origin[0])/Math.max(1,body.getWidth());float next=Policy.ratio(swapped?1-fraction:fraction);if(Math.abs(next-ratio)>0.02f){ratio=next;weights();}}
   if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){prefs.edit().putFloat("map_ratio",ratio).apply();body.requestDisallowInterceptTouchEvent(false);mapHost.setResizing(false);secondHost.setResizing(false);}return true;
  });
  dock=new LinearLayout(activity);dock.setGravity(Gravity.CENTER_VERTICAL);dock.setTag("legacy-dock");dock.setPadding(dp(10),0,dp(10),0);
  addDock("应用列表","apps",()->openInternal("com.xy.launcher.AppLauncherActivity"));
  splitButton=addDock("应用分屏","split",this::toggleSplit);
  addDock("比例","ratio",this::ratioDialog);addDock("左右交换","swap",()->{swapped=!swapped;prefs.edit().putBoolean("swapped",swapped).apply();reorder();});
  addDock("原版设置","settings",this::originalSettings);addDock("桌面模式","mode",this::modeDialog);
  LinearLayout.LayoutParams dockPos=new LinearLayout.LayoutParams(-1,dp(48));dockPos.topMargin=dp(6);root.addView(dock,dockPos);
  mapPackage=MapBridge.selectedModern(activity);secondPackage=prefs.getString("second_package","");
  if(mapPackage.equals(secondPackage)){secondPackage="";prefs.edit().remove("second_package").apply();}
  reorder();refreshTheme();
 }
 private LinearLayout.LayoutParams headerAction(int width){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(width),dp(44));p.leftMargin=dp(4);return p;}
 private void addHeader(LinearLayout parent,String label,Runnable action){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(82),dp(44));p.leftMargin=dp(8);parent.addView(button(label,action),p);}
 private void reorder(){
  if(body==null)return;mapHost.cancelGesture();secondHost.cancelGesture();body.removeAllViews();
  LinearLayout.LayoutParams space=new LinearLayout.LayoutParams(dp(10),dp(52));space.setMargins(dp(2),0,dp(2),0);
  body.addView(swapped?sidePanel:mapPanel,new LinearLayout.LayoutParams(0,-1,1));body.addView(divider,space);body.addView(swapped?mapPanel:sidePanel,new LinearLayout.LayoutParams(0,-1,1));layout();
 }
 private void weights(){
  if(mapPanel==null)return;((LinearLayout.LayoutParams)mapPanel.getLayoutParams()).weight=expanded?1:ratio;((LinearLayout.LayoutParams)sidePanel.getLayoutParams()).weight=expanded?0:1-ratio;body.requestLayout();
 }
 private void layout(){
  sidePanel.setVisibility(expanded?View.GONE:View.VISIBLE);divider.setVisibility(expanded?View.GONE:View.VISIBLE);expandButton.setText(expanded?"还原":"放大");splitButton.setText(split?"音乐卡片":"应用分屏");
  media.setVisibility(split?View.GONE:View.VISIBLE);secondHost.setVisibility(split?View.VISIBLE:View.GONE);secondTitle.setText(split?(secondPackage==null||secondPackage.isEmpty()?"选择分屏应用":label(secondPackage)):"音乐");
  weights();updateActive();
 }
 private void toggleSplit(){
  if(!split&&(secondPackage==null||secondPackage.isEmpty())){pickApplication(false);return;}
  split=!split;expanded=false;prefs.edit().putBoolean("split",split).apply();layout();if(split)secondHost.select(secondPackage);
 }
 private void secondOptions(){
  new DesktopDialogBuilder().setTitle("第二应用").setItems(new String[]{"重试第二应用","全屏打开第二应用","选择其他应用","选择音乐应用"},(dialog,index)->{
   if(index==3){pickMusicApplication();return;}
   if(index==2||secondPackage==null||secondPackage.isEmpty()){pickApplication(false);return;}
   if(index==0){secondHost.select(secondPackage);secondHost.retry();}else openFullscreen(secondPackage);
  }).setNegativeButton("取消",null).show();
 }
 private void ratioDialog(){new DesktopDialogBuilder().setTitle("地图与应用比例").setItems(new String[]{"70 : 30","60 : 40","50 : 50","80 : 20","默认比例"},(dialog,index)->{ratio=new float[]{0.7f,0.6f,0.5f,0.8f,Policy.DEFAULT_RATIO}[index];prefs.edit().putFloat("map_ratio",ratio).apply();weights();}).show();}
 void pickApplication(boolean map){
  List<ResolveInfo> found=activity.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0);
  LinkedHashMap<String,String> apps=new LinkedHashMap<>();
  if(map&&installed(Policy.LANE_GUIDE))apps.put(Policy.LANE_GUIDE,label(Policy.LANE_GUIDE)+" · 人工驾驶车道导航");
  if(map&&installed(Policy.CLONE))apps.put(Policy.CLONE,label(Policy.CLONE)+" · 社区版");
  found.sort((a,b)->a.loadLabel(activity.getPackageManager()).toString().compareTo(b.loadLabel(activity.getPackageManager()).toString()));
  for(ResolveInfo app:found){String pkg=app.activityInfo.packageName;if(pkg.equals(activity.getPackageName())||(!map&&pkg.equals(mapPackage)))continue;apps.put(pkg,app.loadLabel(activity.getPackageManager()).toString());}
  if(apps.isEmpty()){Toast.makeText(activity,"没有找到可启动应用",Toast.LENGTH_LONG).show();return;}
  String[] packages=apps.keySet().toArray(new String[0]);String[] labels=new String[packages.length];for(int i=0;i<labels.length;i++)labels[i]=apps.get(packages[i])+"\n"+packages[i];
  new DesktopDialogBuilder().setTitle(map?"选择桌面地图（优先车道导航）":"选择第二应用").setItems(labels,(dialog,index)->{
   String pkg=packages[index];
   if(map){
    if(pkg.equals(secondPackage)){Toast.makeText(activity,"同一应用无法同时占用两个显示区，请先更换第二应用",Toast.LENGTH_LONG).show();return;}
    mapPackage=pkg;prefs.edit().putString("map_package",pkg).apply();mapHost.select(pkg);updateActive();syncMapTheme(false);
   }else{secondPackage=pkg;prefs.edit().putString("second_package",pkg).putBoolean("split",true).apply();split=true;expanded=false;layout();secondHost.select(pkg);}
  }).setNegativeButton("取消",null).show();
 }
 void pickMusicApplication(){
  List<ResolveInfo> all=activity.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0);LinkedHashMap<String,String> apps=new LinkedHashMap<>();
  // Original notification listener explicitly supports the QQ car package; keep it easy to find.
  if(installed("com.tencent.qqmusiccar"))apps.put("com.tencent.qqmusiccar",label("com.tencent.qqmusiccar"));
  for(ResolveInfo app:all){String pkg=app.activityInfo.packageName;if(!pkg.equals(activity.getPackageName())&&!Policy.isMap(pkg))apps.put(pkg,app.loadLabel(activity.getPackageManager()).toString());}
  if(apps.isEmpty()){Toast.makeText(activity,"未找到音乐应用，请先安装或在原版设置中选择",Toast.LENGTH_LONG).show();return;}
  String[] packages=apps.keySet().toArray(new String[0]);new DesktopDialogBuilder().setTitle("选择音乐应用").setItems(apps.values().toArray(new String[0]),(dialog,index)->{String pkg=packages[index];activity.getSharedPreferences("launcher_prefs",0).edit().putString("music_app_package",pkg).apply();if(!MapBridge.open(activity,pkg))Toast.makeText(activity,"音乐应用无法打开",Toast.LENGTH_SHORT).show();}).setNegativeButton("取消",null).show();
 }
 private boolean installed(String pkg){try{activity.getPackageManager().getApplicationInfo(pkg,0);return true;}catch(Exception e){return false;}}
 private String label(String pkg){try{return activity.getPackageManager().getApplicationLabel(activity.getPackageManager().getApplicationInfo(pkg,0)).toString();}catch(Exception e){return pkg;}}
 private void navigate(String place){if(Policy.savedProtocol(mapPackage,place)!=null){mapHost.navigateSaved(place);return;}String uri=Policy.destination(mapPackage,place);if(uri==null){Toast.makeText(activity,"此地图未适配收藏地点，请在地图内操作",Toast.LENGTH_LONG).show();return;}mapHost.navigate(uri);}
 private void settingsDialog(){new DesktopDialogBuilder().setTitle("第二桌面设置").setItems(new String[]{"默认桌面模式","随机壁纸策略","选择地图应用","选择分屏应用","打开系统设置","外观：日间 / 夜间 / 跟随系统","高德地图主题联动","选择音乐应用","地图界面缩放","关于测试版"},(dialog,index)->{switch(index){case 0:modeDialog();break;case 1:wallpaperDialog();break;case 2:pickApplication(true);break;case 3:pickApplication(false);break;case 4:try{activity.startActivity(new Intent(Settings.ACTION_SETTINGS));}catch(Exception e){Toast.makeText(activity,"系统设置入口不可用",Toast.LENGTH_SHORT).show();}break;case 5:appearanceDialog();break;case 6:mapThemeDialog();break;case 7:pickMusicApplication();break;case 8:mapScaleDialog();break;default:new DesktopDialogBuilder().setTitle("智UI · "+packageVersion()).setMessage("地图画面由所选应用实时提供。嵌入和触摸沿用原版 ADB / 辅助功能通道。\n\n外观与原桌面共享，支持高德日夜主题联动；胎压使用原车辆服务，未知读数显示 --。\n\n本包尚未通过驱逐舰05实机验收。").setPositiveButton("知道了",null).show();}}).show();}
 private String packageVersion(){try{String name=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;if(name!=null&&!name.isEmpty())return name;}catch(Exception ignored){}return "1.1-mode2";}
 private void cancelAllFullscreen(){externalLaunch.cancelFullscreen();if(mapHost!=null)mapHost.cancelFullscreen();if(secondHost!=null)secondHost.cancelFullscreen();}
 private void releaseDisplays(){if(mapHost!=null)mapHost.releaseDisplay();if(secondHost!=null)secondHost.releaseDisplay();}
 /** 最小化仅退后台并释放虚拟屏，不手动置 visible=false；若短时间内未真正切离前台则回滚 dismissed 门禁。 */
 private void minimizeDesktop(){
  cancelAllFullscreen();
  if(DesktopTasks.minimize(activity)){
   releaseDisplays();
   handler.postDelayed(()->{if(!destroyed&&visible&&activity.hasWindowFocus())LegacyPip.cancelDismissHome();},1500L);
  }
 }
 /** 退出前先取消挂起全屏防止误留 retainedFullscreen，并释放虚拟屏与隐藏原版悬浮栏。 */
 private void exitDesktop(){cancelAllFullscreen();if(DesktopTasks.exit(activity))releaseDisplays();}
 private void handleMapRemoved(){
  if(destroyed)return;
  String next=MapBridge.fallbackMap(activity);
  if(next.equals(mapPackage))return;
  if(next.equals(secondPackage)){secondPackage="";split=false;prefs.edit().remove("second_package").putBoolean("split",false).apply();}
  mapPackage=next;prefs.edit().putString("map_package",next).apply();
  if(mapHost!=null){mapHost.select(next);layout();syncMapTheme(false);}
 }
 private void handleSecondRemoved(){
  if(destroyed)return;
  secondPackage="";split=false;prefs.edit().remove("second_package").putBoolean("split",false).apply();
  layout();
 }
 private void appearanceDialog(){SharedPreferences original=activity.getSharedPreferences("launcher_prefs",0);int mode=original.getInt("theme_mode",2);new DesktopDialogBuilder().setTitle("桌面外观（与旧版共用）").setSingleChoiceItems(new String[]{"夜间","日间","跟随系统"},mode>=0&&mode<=2?mode:2,(dialog,index)->{boolean light=index==1||index==2&&(activity.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)!=Configuration.UI_MODE_NIGHT_YES;original.edit().putInt("theme_mode",index).putBoolean("light_mode",light).apply();LegacyStyle.refreshVehicleBars(light);dialog.dismiss();refreshTheme();}).setNegativeButton("取消",null).show();}
 private void mapScaleDialog(){
  float current=Policy.mapScale(prefs.getFloat("map_ui_scale",1f));new DesktopDialogBuilder().setTitle("地图界面缩放")
   .setSingleChoiceItems(new String[]{"85%","100%（原始大小，推荐）"},current==1f?1:0,(dialog,index)->{float scale=index==0?0.85f:1f;prefs.edit().putFloat("map_ui_scale",scale).apply();mapHost.setUiScale(scale);dialog.dismiss();})
   .setNegativeButton("取消",null).show();
 }
 private void mapThemeDialog(){new DesktopDialogBuilder().setTitle("高德地图主题联动").setSingleChoiceItems(new String[]{"跟随桌面日夜模式","保留高德自己的设置"},prefs.getBoolean("map_theme_sync",true)?0:1,(dialog,index)->{prefs.edit().putBoolean("map_theme_sync",index==0).apply();dialog.dismiss();syncMapTheme(true);if(index==1)Toast.makeText(activity,"已停止桌面联动，可在高德内调整地图主题",Toast.LENGTH_LONG).show();}).setNegativeButton("取消",null).show();}
 private void wallpaperDialog(){int value=prefs.getInt("wallpaper_policy",2);new DesktopDialogBuilder().setTitle("壁纸切换策略").setSingleChoiceItems(new String[]{"记住上次壁纸","仅启动时随机","每次返回桌面随机"},value,(dialog,index)->{prefs.edit().putInt("wallpaper_policy",index).apply();dialog.dismiss();}).setNeutralButton("立即随机",(dialog,index)->wallpaper.randomize()).setNegativeButton("取消",null).show();}
 private void originalSettings(){
  // Switch back first so existing service-owned settings/vehicle overlays remain reachable.
  show(false,false);Toast.makeText(activity,"已临时显示旧版设置入口；返回桌面后恢复默认模式",Toast.LENGTH_LONG).show();
 }
 private void openInternal(String className){try{activity.startActivity(new Intent().setClassName(activity.getPackageName(),className));}catch(Exception e){Toast.makeText(activity,"应用列表入口不可用",Toast.LENGTH_LONG).show();}}
 private void openFullscreen(String pkg){MapBridge.open(activity,pkg);}
 private void updateActive(){
  boolean shown=visible&&modern;
  if(mapHost!=null)mapHost.setActive(shown);if(secondHost!=null)secondHost.setActive(shown&&split&&!expanded);
  if(media!=null){if(shown&&!split&&!expanded)media.start();else media.stop();}
  if(tyres!=null){if(shown&&!expanded)tyres.start();else tyres.stop();}syncMapTheme(false);
 }
 private void initialWallpaper(){if(wallpaperInitialized||!visible)return;handler.removeCallbacks(startupWallpaper);handler.postDelayed(startupWallpaper,120);}
 private void applyInitialWallpaper(){if(!visible||destroyed)return;if(prefs.getInt("wallpaper_policy",2)==0)wallpaperInitialized=true;else wallpaper.randomize(()->wallpaperInitialized=true);}
 private void resume(boolean retained){
  if(destroyed)return;boolean returningExternal=retained|externalLaunch.returned();if(mapHost!=null)returningExternal|=mapHost.desktopReturned();if(secondHost!=null)returningExternal|=secondHost.desktopReturned();refreshTheme();boolean wasVisible=visible;visible=true;boolean returned=returnGate.resume(SystemClock.uptimeMillis());
  show(Policy.modern(prefs.getString("desktop_mode","classic")),false);
  restoreClassicIfReady();
  if(returningExternal&&!modern&&legacyTransition==null)LegacyPip.restoreVisible(activity);
  initialWallpaper();
  if(wallpaperInitialized&&!wasVisible&&returned&&prefs.getInt("wallpaper_policy",2)==2)handler.postDelayed(wallpaper::randomize,180);
 }
 private void stop(){
  visible=false;externalLaunch.stopped();if(mapHost!=null)mapHost.desktopStopped();if(secondHost!=null)secondHost.desktopStopped();PowerManager power=(PowerManager)activity.getSystemService(Context.POWER_SERVICE);returnGate.stop(power==null||power.isInteractive(),activity.isChangingConfigurations());wallpaper.cancelPending();handler.removeCallbacksAndMessages(null);
  updateActive();
 }
 private void close(){activity.getWindow().setSoftInputMode(originalSoftInputMode);destroyed=true;restoreClassicLayers();if(content.getViewTreeObserver().isAlive())content.getViewTreeObserver().removeOnPreDrawListener(classicMask);activity.getSharedPreferences("launcher_prefs",0).unregisterOnSharedPreferenceChangeListener(themeListener);for(AlertDialog dialog:new ArrayList<>(dialogs))dialog.dismiss();dialogs.clear();stop();wallpaper.close();if(mapHost!=null)mapHost.close(true);if(secondHost!=null)secondHost.close(true);mapTheme.close();externalLaunch.close(true);releaseLegacyTransition();LegacyStyle.detachActivityContainers(activity);LegacyPip.clearMode();if(root!=null)content.removeView(root);content.removeView(classicEntry);}
}
