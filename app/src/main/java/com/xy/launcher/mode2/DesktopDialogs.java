package com.xy.launcher.mode2;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 第二桌面统一日/夜圆角玻璃弹窗与带图标应用选择器：
 * 1) 所有弹窗统一 r24 玻璃底板、无分隔线列表与 r12 圆角按压态，夜间不再弹出刺眼原生白底；
 * 2) 主设置菜单内置实时状态摘要胶囊（比例、布局、胎压、外观、壁纸），高频项一键直达；
 * 3) 应用选择器后台单线程按可见行加载真实 App 图标并缓存，主线程不再同步 loadIcon，
 *    同时保持标准 AlertDialog.ListView 语义与列表文案兼容。
 */
final class DesktopDialogs {
 interface Host {
  float currentRatio();
  boolean isSwapped();
  boolean isShowTyres();
  String mapPackage();
  String secondPackage();
  String packageVersion();
  void onRatioSelected(float ratio);
  void onToggleSwapped();
  void onToggleTyres();
  void onRetryMap();
  void onOpenAppList();
  void onMapSelected(String pkg);
  void onSecondSelected(String pkg);
  void onRetrySecond();
  void onFullscreenSecond();
  void onReturnPage0Temporary();
  void onExitDesktop();
  void onThemeChanged();
  void onMapThemeSyncChanged(boolean sync);
  void onMapScaleChanged(float scale);
  void onLaneScaleModeChanged(String mode);
  void onRandomizeWallpaper();
 }

 private final Activity activity;
 private final DesktopTheme theme;
 private final SharedPreferences prefs;
 private final Host host;
 private final List<AlertDialog> openDialogs=new ArrayList<>();
 /** 应用图标有界 LRU 缓存、同包在途合并表（仅主线程读写）与代次号（dismissAll 递增作废在途回调）。 */
 private static final int ICON_CACHE_LIMIT=96;
 private final Map<String,Drawable> iconCache=new LinkedHashMap<String,Drawable>(32,0.75f,true){
  @Override protected boolean removeEldestEntry(Map.Entry<String,Drawable> eldest){return size()>ICON_CACHE_LIMIT;}
 };
 private final Map<String,List<WeakReference<ImageView>>> inFlight=new HashMap<>();
 private final Handler main=new Handler(Looper.getMainLooper());
 private int generation;
 /** 单线程低优先级图标加载器：空闲 30s 自动回收线程，不常驻。 */
 private static ThreadPoolExecutor iconLoader;

 DesktopDialogs(Activity activity,DesktopTheme theme,SharedPreferences prefs,Host host){
  this.activity=activity;
  this.theme=theme;
  this.prefs=prefs;
  this.host=host;
 }

 private AlertDialog showThemed(AlertDialog.Builder builder,String title){
  builder.setCustomTitle(buildDialogTitle(title));
  AlertDialog dialog=builder.show();
  openDialogs.add(dialog);
  dialog.setOnDismissListener(d->openDialogs.remove(d));
  applyDialogWindowStyle(dialog);
  return dialog;
 }

 private AlertDialog.Builder themedBuilder(){
  int style=theme.dark?android.R.style.Theme_DeviceDefault_Dialog_Alert:android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
  return new AlertDialog.Builder(activity,style);
 }

 private View buildDialogTitle(String title){
  LinearLayout box=new LinearLayout(activity);
  box.setOrientation(LinearLayout.VERTICAL);
  box.setPadding(theme.dp(24),theme.dp(20),theme.dp(24),theme.dp(8));
  TextView label=new TextView(activity);
  label.setText(title);
  label.setTextSize(17);
  label.setTextColor(theme.ink);
  label.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
  label.setIncludeFontPadding(false);
  box.addView(label);
  View rule=new View(activity);
  rule.setBackgroundColor(theme.hairline);
  LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,theme.stroke());
  rp.topMargin=theme.dp(14);
  box.addView(rule,rp);
  return box;
 }

 private void applyDialogWindowStyle(AlertDialog dialog){
  try{
   Window w=dialog.getWindow();
   if(w!=null){
    w.setBackgroundDrawable(theme.dialogBackground());
    w.setDimAmount(theme.dark?0.62f:0.40f);
   }
   ListView list=dialog.getListView();
   if(list!=null){
    // 去掉分隔线，改用行间留白 + r12 圆角按压态区分条目。
    list.setDivider(null);
    list.setDividerHeight(0);
    list.setSelector(theme.listRowSelector());
    list.setPadding(theme.dp(8),theme.dp(4),theme.dp(8),theme.dp(12));
    list.setClipToPadding(false);
   }
   for(int which:new int[]{DialogInterface.BUTTON_POSITIVE,DialogInterface.BUTTON_NEGATIVE,DialogInterface.BUTTON_NEUTRAL}){
    Button b=dialog.getButton(which);
    if(b!=null){b.setTextColor(which==DialogInterface.BUTTON_NEGATIVE?theme.muted:theme.accent);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));}
   }
  }catch(Throwable ignored){}
 }

 /** 构建带左侧标题与右侧胶囊状态摘要的紧凑行适配器，保持 getItem() 为可读字符串。 */
 private ArrayAdapter<String> summaryAdapter(String[] items){
  return new ArrayAdapter<String>(activity,android.R.layout.simple_list_item_1,items){
   @Override public View getView(int position,View convertView,ViewGroup parent){
    LinearLayout row=convertView instanceof LinearLayout?(LinearLayout)convertView:null;
    TextView left,right;
    if(row==null){
     row=new LinearLayout(activity);
     row.setOrientation(LinearLayout.HORIZONTAL);
     row.setGravity(Gravity.CENTER_VERTICAL);
     row.setMinimumHeight(theme.dp(52));
     row.setPadding(theme.dp(16),theme.dp(12),theme.dp(16),theme.dp(12));
     left=new TextView(activity);
     left.setTextSize(14);
     left.setSingleLine(true);
     left.setEllipsize(TextUtils.TruncateAt.END);
     left.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
     row.addView(left,new LinearLayout.LayoutParams(0,-2,1));
     right=new TextView(activity);
     right.setTextSize(12);
     right.setSingleLine(true);
     right.setFontFeatureSettings("tnum");
     right.setPadding(theme.dp(10),theme.dp(4),theme.dp(10),theme.dp(4));
     LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-2,-2);
     rp.leftMargin=theme.dp(8);
     row.addView(right,rp);
    }else{
     left=(TextView)row.getChildAt(0);
     right=(TextView)row.getChildAt(1);
    }
    String raw=getItem(position);
    if(raw==null)raw="";
    int sep=raw.indexOf(" · ");
    boolean danger=raw.startsWith("退出智UI");
    if(sep>0){
     left.setText(raw.substring(0,sep));
     right.setText(raw.substring(sep+3));
     right.setVisibility(View.VISIBLE);
     right.setTextColor(theme.accent);
     right.setBackground(theme.summaryChip());
    }else{
     left.setText(raw);
     right.setVisibility(View.GONE);
    }
    left.setTextColor(danger?theme.dangerColor():theme.ink);
    return row;
   }
  };
 }

 /** 构建带真实 App 图标、名称与副标题的应用选择列表适配器；图标按可见行异步加载。 */
 private ArrayAdapter<String> appListAdapter(String[] items,String[] packages){
  return new ArrayAdapter<String>(activity,android.R.layout.simple_list_item_1,items){
   @Override public View getView(int position,View convertView,ViewGroup parent){
    LinearLayout row=convertView instanceof LinearLayout?(LinearLayout)convertView:null;
    ImageView iconView;TextView nameView,subView;
    if(row==null){
     row=new LinearLayout(activity);
     row.setOrientation(LinearLayout.HORIZONTAL);
     row.setGravity(Gravity.CENTER_VERTICAL);
     row.setMinimumHeight(theme.dp(60));
     row.setPadding(theme.dp(16),theme.dp(10),theme.dp(16),theme.dp(10));
     iconView=new ImageView(activity);
     iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
     LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(theme.dp(40),theme.dp(40));
     ip.rightMargin=theme.dp(14);
     row.addView(iconView,ip);
     LinearLayout texts=new LinearLayout(activity);
     texts.setOrientation(LinearLayout.VERTICAL);
     nameView=new TextView(activity);
     nameView.setTextSize(14);
     nameView.setSingleLine(true);
     nameView.setEllipsize(TextUtils.TruncateAt.END);
     nameView.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
     texts.addView(nameView,new LinearLayout.LayoutParams(-1,-2));
     subView=new TextView(activity);
     subView.setTextSize(11);
     subView.setSingleLine(true);
     subView.setEllipsize(TextUtils.TruncateAt.END);
     texts.addView(subView,new LinearLayout.LayoutParams(-1,-2));
     row.addView(texts,new LinearLayout.LayoutParams(0,-2,1));
    }else{
     iconView=(ImageView)row.getChildAt(0);
     LinearLayout texts=(LinearLayout)row.getChildAt(1);
     nameView=(TextView)texts.getChildAt(0);
     subView=(TextView)texts.getChildAt(1);
    }
    String raw=getItem(position);
    if(raw==null)raw="";
    int nl=raw.indexOf('\n');
    nameView.setText(nl>0?raw.substring(0,nl):raw);
    nameView.setTextColor(theme.ink);
    if(nl>0){
     subView.setText(raw.substring(nl+1));
     subView.setTextColor(theme.muted);
     subView.setVisibility(View.VISIBLE);
    }else{
     subView.setVisibility(View.GONE);
    }
    bindIcon(iconView,position<packages.length?packages[position]:null);
    return row;
   }
  };
 }

 /** 命中缓存直接显示；否则先放占位图标并登记等待，同包名只发起一次后台读取，完成后回主线程写缓存并刷新仍绑定该包名的行。 */
 private void bindIcon(ImageView view,String pkg){
  view.setTag(pkg);
  Drawable cached=pkg==null?null:iconCache.get(pkg);
  if(cached!=null){view.setImageDrawable(cached);return;}
  view.setImageDrawable(DesktopIcon.create(activity,"apps",theme.dp(24),theme.muted));
  if(pkg==null)return;
  List<WeakReference<ImageView>> waiters=inFlight.get(pkg);
  if(waiters!=null){waiters.add(new WeakReference<>(view));return;}
  waiters=new ArrayList<>();waiters.add(new WeakReference<>(view));inFlight.put(pkg,waiters);
  // 只持有 Application 级 PackageManager 与弱引用，后台任务不延长 Activity 生命周期。
  PackageManager pm=activity.getApplicationContext().getPackageManager();
  WeakReference<DesktopDialogs> owner=new WeakReference<>(this);
  Handler mainHandler=main;
  int ticket=generation;
  iconLoader().execute(()->{
   Drawable icon=appIcon(pm,pkg);
   mainHandler.post(()->{DesktopDialogs dialogs=owner.get();if(dialogs!=null)dialogs.iconLoaded(ticket,pkg,icon);});
  });
 }

 private void iconLoaded(int ticket,String pkg,Drawable icon){
  if(ticket!=generation)return;
  List<WeakReference<ImageView>> waiters=inFlight.remove(pkg);
  if(icon==null||waiters==null)return;
  iconCache.put(pkg,icon);
  for(WeakReference<ImageView> ref:waiters){
   ImageView view=ref.get();
   if(view!=null&&pkg.equals(view.getTag()))view.setImageDrawable(icon);
  }
 }

 private static synchronized ThreadPoolExecutor iconLoader(){
  if(iconLoader==null){
   iconLoader=new ThreadPoolExecutor(1,1,30L,TimeUnit.SECONDS,new LinkedBlockingQueue<>(),r->{Thread t=new Thread(r,"ZhuiDialogIcons");t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);return t;});
   iconLoader.allowCoreThreadTimeOut(true);
  }
  return iconLoader;
 }

 void showSettings(){
  int pct=Math.round(host.currentRatio()*100);
  SharedPreferences orig=activity.getSharedPreferences("launcher_prefs",0);
  int themeMode=orig.getInt("theme_mode",2);
  String themeSummary=themeMode==0?"夜间":themeMode==1?"日间":"跟随系统";
  int wpPolicy=prefs.getInt("wallpaper_policy",2);
  String wpSummary=wpPolicy==0?"记住上次":wpPolicy==1?"启动随机":"返回随机";
  String scaleSummary;
  if(Policy.LANE_GUIDE.equals(host.mapPackage())){
   String laneMode=Policy.laneScaleMode(prefs.getString("lane_ui_scale_mode",Policy.LANE_SCALE_AUTO));
   scaleSummary=Policy.LANE_SCALE_AUTO.equals(laneMode)?"自动适配":Policy.LANE_SCALE_85.equals(laneMode)?"85%":"100%";
  }else{
   scaleSummary=Policy.mapScale(prefs.getFloat("map_ui_scale",1f))==1f?"100%":"85%";
  }
  String mapThemeSummary=prefs.getBoolean("map_theme_sync",true)?"联动":"独立";
  String[] items=new String[]{
   "地图与应用比例 · "+pct+":"+(100-pct),
   "左右交换布局 · "+(host.isSwapped()?"左卡右图":"左图右卡"),
   (host.isShowTyres()?"隐藏右侧胎压条 · 显示中":"显示右侧胎压条 · 已隐藏"),
   "重试地图画面",
   "应用列表",
   "选择地图应用",
   "选择分屏应用",
   "选择音乐应用",
   "随机壁纸策略 · "+wpSummary,
   "外观 · "+themeSummary,
   "高德地图主题联动 · "+mapThemeSummary,
   "地图界面缩放 · "+scaleSummary,
   "返回第 1 页（原版桌面/设置）",
   "打开系统设置",
   "退出智UI",
   "关于版本 · "+host.packageVersion()
  };
  AlertDialog.Builder b=themedBuilder().setAdapter(summaryAdapter(items),(dialog,index)->{
   switch(index){
    case 0:showRatio();break;
    case 1:host.onToggleSwapped();break;
    case 2:host.onToggleTyres();break;
    case 3:host.onRetryMap();break;
    case 4:host.onOpenAppList();break;
    case 5:pickApplication(true);break;
    case 6:pickApplication(false);break;
    case 7:pickMusicApplication();break;
    case 8:showWallpaperPolicy();break;
    case 9:showAppearance();break;
    case 10:showMapTheme();break;
    case 11:showMapScale();break;
    case 12:host.onReturnPage0Temporary();break;
    case 13:try{activity.startActivity(new Intent(Settings.ACTION_SETTINGS));}catch(Exception e){Toast.makeText(activity,"系统设置入口不可用",Toast.LENGTH_SHORT).show();}break;
    case 14:host.onExitDesktop();break;
    default:showAbout();
   }
  });
  showThemed(b,"桌面布局与设置");
 }

 void showSecondOptions(){
  String[] items=new String[]{"重试第二应用","全屏打开第二应用","选择分屏应用","选择音乐应用"};
  AlertDialog.Builder b=themedBuilder().setAdapter(summaryAdapter(items),(dialog,index)->{
   if(index==3){pickMusicApplication();return;}
   if(index==2||host.secondPackage()==null||host.secondPackage().isEmpty()){pickApplication(false);return;}
   if(index==0)host.onRetrySecond();
   else host.onFullscreenSecond();
  }).setNegativeButton("取消",null);
  showThemed(b,"应用与分屏选项");
 }

 void showRatio(){
  String[] items=new String[]{"78 : 22（默认比例）","72 : 28","60 : 40","50 : 50","82 : 18（超宽地图）"};
  AlertDialog.Builder b=themedBuilder().setAdapter(summaryAdapter(items),(dialog,index)->{
   host.onRatioSelected(new float[]{Policy.DEFAULT_RATIO,0.72f,0.6f,0.5f,0.82f}[index]);
  });
  showThemed(b,"地图与应用比例");
 }

 void pickApplication(boolean map){
  PackageManager pm=activity.getPackageManager();
  List<ResolveInfo> found=pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0);
  Map<ResolveInfo,String> labelCache=new IdentityHashMap<>(found.size());
  for(ResolveInfo app:found)labelCache.put(app,app.loadLabel(pm).toString());
  found.sort((a,b)->labelCache.get(a).compareTo(labelCache.get(b)));
  LinkedHashMap<String,String> apps=new LinkedHashMap<>();
  // 选择桌面地图时按三轨顺序置顶已安装候选：高德共存 / 百度车机 / 手机互联投屏（百度与投屏额外校验存在启动入口）。
  if(map&&installed(pm,Policy.LANE_GUIDE))apps.put(Policy.LANE_GUIDE,appLabel(pm,Policy.LANE_GUIDE)+" · 人工驾驶车道导航");
  if(map&&installed(pm,Policy.CLONE))apps.put(Policy.CLONE,appLabel(pm,Policy.CLONE)+" · 社区版");
  if(map&&MapBridge.installed(activity,Policy.BAIDU_AUTO))apps.put(Policy.BAIDU_AUTO,appLabel(pm,Policy.BAIDU_AUTO)+" · 百度车道级");
  if(map&&MapBridge.installed(activity,Policy.BAIDU_MAP_AUTO))apps.put(Policy.BAIDU_MAP_AUTO,appLabel(pm,Policy.BAIDU_MAP_AUTO)+" · 百度车道级");
  if(map){
   for(String proj:Policy.PROJECTION_PACKAGES){
    if(MapBridge.installed(activity,proj))apps.put(proj,appLabel(pm,proj)+" · 手机互联投屏");
   }
  }
  for(ResolveInfo app:found){
   String pkg=app.activityInfo.packageName;
   if(pkg.equals(activity.getPackageName())||(!map&&pkg.equals(host.mapPackage())))continue;
   if(!apps.containsKey(pkg))apps.put(pkg,labelCache.get(app));
  }
  if(apps.isEmpty()){Toast.makeText(activity,"没有找到可启动应用",Toast.LENGTH_LONG).show();return;}
  String[] packages=apps.keySet().toArray(new String[0]);
  String[] labels=new String[packages.length];
  for(int i=0;i<labels.length;i++)labels[i]=apps.get(packages[i])+"\n"+packages[i];
  AlertDialog.Builder b=themedBuilder().setAdapter(appListAdapter(labels,packages),(dialog,index)->{
   String pkg=packages[index];
   if(map)host.onMapSelected(pkg);
   else host.onSecondSelected(pkg);
  }).setNegativeButton("取消",null);
  showThemed(b,map?"选择桌面地图（优先车道导航）":"选择第二应用");
 }

 void pickMusicApplication(){
  PackageManager pm=activity.getPackageManager();
  List<ResolveInfo> all=pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0);
  LinkedHashMap<String,String> apps=new LinkedHashMap<>();
  if(installed(pm,"com.tencent.qqmusiccar"))apps.put("com.tencent.qqmusiccar",appLabel(pm,"com.tencent.qqmusiccar"));
  for(ResolveInfo app:all){
   String pkg=app.activityInfo.packageName;
   if(!pkg.equals(activity.getPackageName())&&!Policy.isMap(pkg)&&!apps.containsKey(pkg))apps.put(pkg,app.loadLabel(pm).toString());
  }
  if(apps.isEmpty()){Toast.makeText(activity,"未找到音乐应用，请先安装或在原版设置中选择",Toast.LENGTH_LONG).show();return;}
  String[] packages=apps.keySet().toArray(new String[0]);
  String[] labels=apps.values().toArray(new String[0]);
  AlertDialog.Builder b=themedBuilder().setAdapter(appListAdapter(labels,packages),(dialog,index)->{
   String pkg=packages[index];
   activity.getSharedPreferences("launcher_prefs",0).edit().putString("music_app_package",pkg).apply();
   if(!MapBridge.open(activity,pkg))Toast.makeText(activity,"音乐应用无法打开",Toast.LENGTH_SHORT).show();
  }).setNegativeButton("取消",null);
  showThemed(b,"选择音乐应用");
 }

 void showAppearance(){
  SharedPreferences original=activity.getSharedPreferences("launcher_prefs",0);
  int mode=original.getInt("theme_mode",2);
  AlertDialog.Builder b=themedBuilder().setSingleChoiceItems(new String[]{"夜间","日间","跟随系统"},mode>=0&&mode<=2?mode:2,(dialog,index)->{
   boolean light=index==1||index==2&&(activity.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)!=Configuration.UI_MODE_NIGHT_YES;
   original.edit().putInt("theme_mode",index).putBoolean("light_mode",light).apply();
   LegacyStyle.refreshVehicleBars(light);dialog.dismiss();host.onThemeChanged();
  }).setNegativeButton("取消",null);
  showThemed(b,"桌面外观（与原版共用）");
 }

 void showMapScale(){
  if(Policy.LANE_GUIDE.equals(host.mapPackage())){
   String current=Policy.laneScaleMode(prefs.getString("lane_ui_scale_mode",Policy.LANE_SCALE_AUTO));
   int checked=Policy.LANE_SCALE_AUTO.equals(current)?0:Policy.LANE_SCALE_85.equals(current)?1:2;
   String[] labels=new String[]{"自动适配（完整显示设置页，推荐）","85%（小窗口可能裁切）","100%（原始大小，小窗口可能裁切）"};
   AlertDialog.Builder b=themedBuilder().setSingleChoiceItems(labels,checked,(dialog,index)->{
    String mode=index==0?Policy.LANE_SCALE_AUTO:index==1?Policy.LANE_SCALE_85:Policy.LANE_SCALE_100;
    prefs.edit().putString("lane_ui_scale_mode",mode).apply();
    host.onLaneScaleModeChanged(mode);dialog.dismiss();
   }).setNegativeButton("取消",null);
   showThemed(b,"地图界面缩放");
   return;
  }
  float current=Policy.mapScale(prefs.getFloat("map_ui_scale",1f));
  AlertDialog.Builder b=themedBuilder().setSingleChoiceItems(new String[]{"85%","100%（原始大小，推荐）"},current==1f?1:0,(dialog,index)->{
   float scale=index==0?0.85f:1f;prefs.edit().putFloat("map_ui_scale",scale).apply();
   host.onMapScaleChanged(scale);dialog.dismiss();
  }).setNegativeButton("取消",null);
  showThemed(b,"地图界面缩放");
 }

 void showMapTheme(){
  AlertDialog.Builder b=themedBuilder().setSingleChoiceItems(new String[]{"跟随桌面日夜模式","保留高德自己的设置"},prefs.getBoolean("map_theme_sync",true)?0:1,(dialog,index)->{
   boolean sync=index==0;prefs.edit().putBoolean("map_theme_sync",sync).apply();dialog.dismiss();host.onMapThemeSyncChanged(sync);
   if(!sync)Toast.makeText(activity,"已停止桌面联动，可在高德内调整地图主题",Toast.LENGTH_LONG).show();
  }).setNegativeButton("取消",null);
  showThemed(b,"高德地图主题联动");
 }

 void showWallpaperPolicy(){
  int value=prefs.getInt("wallpaper_policy",2);
  AlertDialog.Builder b=themedBuilder().setSingleChoiceItems(new String[]{"记住上次壁纸","仅启动时随机","每次返回第 1 页随机"},value,(dialog,index)->{
   prefs.edit().putInt("wallpaper_policy",index).apply();dialog.dismiss();
  }).setNeutralButton("立即随机",(dialog,index)->host.onRandomizeWallpaper()).setNegativeButton("取消",null);
  showThemed(b,"壁纸切换策略（双击空白随时换图）");
 }

 private void showAbout(){
  AlertDialog.Builder b=themedBuilder().setMessage("双桌面已融合为双向循环翻页：第 1 页默认桌面，第 2 页地图分屏工作台；双击空白壁纸可随机切图，长按分割柄可拖拽调比例。\n\n外观与原桌面共享，支持高德日夜主题联动与胎压异常预警。").setPositiveButton("知道了",null);
  showThemed(b,"智UI · "+host.packageVersion());
 }

 private static boolean installed(PackageManager pm,String pkg){try{pm.getApplicationInfo(pkg,0);return true;}catch(Exception e){return false;}}
 private static String appLabel(PackageManager pm,String pkg){try{return pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString();}catch(Exception e){return pkg;}}
 private static Drawable appIcon(PackageManager pm,String pkg){try{return pm.getApplicationIcon(pkg);}catch(Exception e){return null;}}

 void dismissAll(){
  for(AlertDialog dialog:new ArrayList<>(openDialogs))dialog.dismiss();
  openDialogs.clear();
  // 作废在途图标回调并释放缓存，避免 Activity 销毁后仍写入旧行。
  generation++;
  main.removeCallbacksAndMessages(null);
  inFlight.clear();
  iconCache.clear();
 }
}
