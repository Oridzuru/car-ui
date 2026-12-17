package com.xy.launcher.mode2;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.media.*;
import android.media.session.*;
import android.media.session.MediaController;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/**
 * 第二桌面实时音乐卡片（5 行渐隐沉浸歌词 + 5 键对称播控 + QQ 音乐车机版零权限协议直连）：
 * 1) 播控行支持 [播放模式] [上一首] [播放/暂停主胶囊] [下一首] [收藏红心]，窄卡或非 QQ 音源自动退回 3 键对称；
 * 2) 事件驱动监听会话与 QQ 广播，握手内置时间窗去重，消除冷启连发与 30s 盲轮询刺激 QQ 音乐刷盘；
 * 3) 歌词缓存与瞬态播放进度解耦，短切后台保留同曲歌词防闪屏，同时严格以 MediaController 最新播放态防状态倒挂；
 * 4) 歌词单次解析缓存（含无时间戳文本空结果缓存）+ 帧级事件对齐唤醒 + 跨 IPC 像素采样封面脏检查。
 */
final class MediaCard extends LinearLayout {
 private static final long QQ_PROGRESS_TTL_MS=60000L;
 private static final long POLL_WITH_LISTENER_MS=30000L;
 private static final long POLL_FALLBACK_MS=10000L;
 private static final long QQ_SYNC_FALLBACK_MS=1500L;
 private static final long QQ_HANDSHAKE_DEDUP_MS=1200L;
 private static final long FAV_DEBOUNCE_MS=500L;
 private static final long FAV_ROLLBACK_MS=1500L;

 private static final String QQ="com.tencent.qqmusiccar";
 private static final String QQ_ACTION="com.tencent.qqmusiccar.action";
 private static final String QQ_RECEIVER="com.tencent.qqmusiccar.app.reciver.BroadcastReceiverCenterForThird";
 private static final String QQ_INFO="com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD";
 private static final String PREF_MODE2="mode2_prefs";
 private static final String KEY_QQ_PLAY_MODE="qq_play_mode";

 // QQ 音乐 PlayDefine.PlayMode 标准模式码：列表循环 103、单曲循环 101、随机播放 105。
 private static final int MODE_LIST=103,MODE_ONE=101,MODE_SHUFFLE=105;
 private static final LyricTimeline EMPTY_LYRICS=LyricTimeline.parse(null,true);

 private final Activity activity;
 private final ModernDesktop ui;
 private final DesktopTheme theme;
 private final Handler handler=new Handler(Looper.getMainLooper());

 // 保持反射测试契约字段名不变。
 private final TextView title,artist,lyricFarPrevious,lyricPrevious,lyric,lyricNext,lyricFarNext,play,placeholder;
 private final TextView modeButton,prevButton,nextButton,favButton;
 private final ImageView art;
 private final FrameLayout album;
 private final LinearLayout controls,metadata,lyricArea,progressArea;
 private final ProgressBar progress;
 private final TextView progressTime;
 private final StringBuilder timeBuffer=new StringBuilder(16);

 private boolean progressRegistered,sessionListenerRegistered;
 private long qqPosition=-1,qqDuration,qqReceived;
 private int qqState;
 private String qqTrack="";
 private boolean qqBroadcastActive;
 private long lastQqBroadcastAt=-10000L,qqControlSentAt=-10000L,lastQqHandshakeAt=-10000L;
 private MediaSession.Token lastQqSessionToken;

 // QQ 收藏红心与播放模式状态（支持串行 pending 保护、500ms 防抖、乐观更新与 1.5s 无回包自动回滚）。
 private boolean qqFav,qqFavConfirmed,qqFavPending;
 private long lastFavClickAt=-10000L;
 private int qqPlayMode=MODE_LIST;

 private static boolean defaultChecked;
 private final BroadcastReceiver progressReceiver=new BroadcastReceiver(){
  @Override public void onReceive(Context context,Intent intent){receiveQqProgress(intent);}
 };
 private final MediaSessionManager.OnActiveSessionsChangedListener sessionListener=controllers->onSessionsChanged();

 private LyricTimeline lyrics=EMPTY_LYRICS,qqLyricParsed=EMPTY_LYRICS,lastParsedSessionTimeline=EMPTY_LYRICS;
 private String lyricPackage="",lyricTrack="",lyricRaw="",ownedLyric="",lyricOwner="";
 private String lastParsedSessionRaw="",qqLyricRaw="",qqLyricCheckedRaw="",qqLyricTrack="";
 private PlaybackState lyricState;
 private boolean hasLyricMetadata;
 private long lyricDuration;
 private MediaController controller;
 private MediaController.Callback callback;
 private boolean running,permissionDenied;

 // 渲染与测量脏检查缓存（封面采用跨 IPC 稳定的尺寸+像素特征指纹，避免每次 Binder 反序列化重建 Shader）。
 private long lastCoverFp=-1L;
 private Boolean lastPlayingState,lastFavVisual;
 private int lastPlayModeVisual=-1;
 private String lastRenderSignature="";
 private int lastMeasuredWidth=-1,lastMeasuredHeight=-1,lastProgressSecond=-1,lastDurationSecond=-1;
 private float lastFontScale=-1f;
 private boolean lastHasLyric,lastSyncedLyric,lastPlaceholderLyric,lastAuxEligible;

 MediaCard(Activity activity,ModernDesktop ui){
  super(activity);
  this.activity=activity;
  this.ui=ui;
  this.theme=ui.theme();
  this.qqPlayMode=normalizePlayMode(activity.getSharedPreferences(PREF_MODE2,0).getInt(KEY_QQ_PLAY_MODE,MODE_LIST));
  setOrientation(VERTICAL);
  setPadding(ui.dp(10),ui.dp(6),ui.dp(10),ui.dp(6));

  // 顶部曲目头：封面 + 歌名/歌手（H>=340dp 时封面放大为 64dp、头部 68dp）。
  metadata=new LinearLayout(activity);
  metadata.setGravity(Gravity.CENTER_VERTICAL);
  album=new FrameLayout(activity);
  album.setTag("glass-cover");
  album.setBackground(theme.coverPlaceholder());
  album.setForeground(theme.coverForeground());
  album.setClipToOutline(true);
  art=new ImageView(activity);
  // 封面由 RoundedCover 自行居中裁切并按 r14 圆角绘制，软/硬件渲染都贴合描边框（不依赖 clipToOutline）。
  art.setScaleType(ImageView.ScaleType.FIT_XY);
  album.addView(art,new FrameLayout.LayoutParams(-1,-1));
  placeholder=ui.text("♫",22,false);
  placeholder.setGravity(Gravity.CENTER);
  placeholder.setTag("muted");
  placeholder.setTextColor(theme.muted);
  album.addView(placeholder,new FrameLayout.LayoutParams(-1,-1));
  LinearLayout.LayoutParams cover=new LinearLayout.LayoutParams(ui.dp(56),ui.dp(56));
  cover.rightMargin=ui.dp(10);
  metadata.addView(album,cover);

  LinearLayout names=new LinearLayout(activity);
  names.setOrientation(VERTICAL);
  names.setGravity(Gravity.CENTER_VERTICAL);
  title=ui.text("暂无播放内容",15,true);
  title.setMaxLines(1);
  names.addView(title,new LinearLayout.LayoutParams(-1,ui.dp(24)));
  artist=ui.text("点击打开音乐 · 长按切换",11,false);
  artist.setMaxLines(1);
  artist.setTag("muted");
  artist.setTextColor(theme.muted);
  names.addView(artist,new LinearLayout.LayoutParams(-1,ui.dp(20)));
  metadata.addView(names,new LinearLayout.LayoutParams(0,-1,1));
  metadata.setOnClickListener(v->openMusic());
  metadata.setOnLongClickListener(v->{ui.pickMusicApplication();return true;});
  addView(metadata,new LinearLayout.LayoutParams(-1,ui.dp(58)));

  // 5 行渐隐沉浸歌词舞台（点击歌词区统一走安全主屏全屏交接打开音乐应用，避免 Android 10 BAL 静默拦截）。
  lyricArea=new LinearLayout(activity);
  lyricArea.setOrientation(VERTICAL);
  lyricArea.setGravity(Gravity.CENTER);
  lyricArea.setOnClickListener(v->openMusic());
  lyricFarPrevious=lyricView(14,false);
  lyricArea.addView(lyricFarPrevious,new LinearLayout.LayoutParams(-1,-2));
  lyricPrevious=lyricView(16,false);
  lyricArea.addView(lyricPrevious,new LinearLayout.LayoutParams(-1,-2));
  lyric=lyricView(23,true);
  lyric.setTag("lyric-current");
  lyric.setTextColor(theme.accent);
  lyric.setSingleLine(false);
  lyric.setMaxLines(2);
  lyric.setLineSpacing(0f,1.15f);
  theme.applyLyricShadow(lyric);
  lyricArea.addView(lyric,new LinearLayout.LayoutParams(-1,-2));
  lyricNext=lyricView(16,false);
  lyricArea.addView(lyricNext,new LinearLayout.LayoutParams(-1,-2));
  lyricFarNext=lyricView(14,false);
  lyricArea.addView(lyricFarNext,new LinearLayout.LayoutParams(-1,-2));
  applyContextLyricStyle();
  addView(lyricArea,new LinearLayout.LayoutParams(-1,0,1));

  // 24dp 进度区：上间距 → 4dp 圆角渐变进度条 → 右对齐时间文案。
  progressArea=new LinearLayout(activity);
  progressArea.setOrientation(VERTICAL);
  progressArea.setPadding(ui.dp(4),ui.dp(3),ui.dp(4),0);
  progress=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);
  progress.setContentDescription("音乐播放进度");
  progress.setProgressDrawable(theme.progressDrawable());
  progressArea.addView(progress,new LinearLayout.LayoutParams(-1,ui.dp(4)));
  progressTime=ui.text("--:-- / --:--",10,false);
  progressTime.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
  progressTime.setTag("muted");
  progressTime.setTextColor(theme.muted);
  progressArea.addView(progressTime,new LinearLayout.LayoutParams(-1,0,1f));
  progressArea.setOnTouchListener((v,ev)->{
   if(ev.getActionMasked()==MotionEvent.ACTION_UP&&v.getWidth()>0){seekToFraction(ev.getX()/v.getWidth());return true;}
   return ev.getActionMasked()==MotionEvent.ACTION_DOWN;
  });
  addView(progressArea,new LinearLayout.LayoutParams(-1,ui.dp(24)));

  // 5 键对称播控行：[模式] [上一首] [播放/暂停 72dp 主胶囊] [下一首] [收藏]。
  controls=new LinearLayout(activity);
  controls.setGravity(Gravity.CENTER);
  controls.setPadding(0,ui.dp(4),0,ui.dp(2));

  modeButton=createAuxButton("播放模式：列表循环","repeat",this::toggleQqPlayMode);
  modeButton.setVisibility(GONE);
  controls.addView(modeButton,ui.actionParams(48));

  prevButton=createGhostTransportButton("上一首","previous",()->key(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
  controls.addView(prevButton,ui.actionParams(48));

  play=ui.transportButton("播放","play",()->key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
  play.setMinHeight(0);
  play.setTag("primary-control");
  play.setTag(DesktopTheme.TAG_ROLE,"transport-primary");
  play.setBackground(theme.primaryControl());
  play.setCompoundDrawables(null,theme.transportIcon("play",true),null,null);
  LinearLayout.LayoutParams playParams=new LinearLayout.LayoutParams(ui.dp(72),ui.dp(48));
  playParams.setMargins(ui.dp(3),0,ui.dp(3),0);
  controls.addView(play,playParams);

  nextButton=createGhostTransportButton("下一首","next",()->key(KeyEvent.KEYCODE_MEDIA_NEXT));
  controls.addView(nextButton,ui.actionParams(48));

  favButton=createAuxButton("收藏","heart",this::toggleQqFav);
  favButton.setVisibility(GONE);
  controls.addView(favButton,ui.actionParams(48));

  applyPlayModeVisual();
  applyFavVisual();
  addView(controls);
 }

 private TextView createGhostTransportButton(String label,String icon,Runnable action){
  TextView btn=ui.transportButton(label,icon,action);
  btn.setMinHeight(0);
  return btn;
 }

 private TextView createAuxButton(String label,String icon,Runnable action){
  TextView btn=ui.transportButton(label,icon,action);
  btn.setMinHeight(0);
  btn.setTag(DesktopTheme.TAG_ROLE,"transport-aux");
  btn.setTag(DesktopTheme.TAG_ACTIVE,Boolean.FALSE);
  return btn;
 }

 /** 同步上下文歌词颜色与日/夜分级不透明度（近句 夜0.70/日0.66，远句 夜0.42/日0.40）。 */
 private void applyContextLyricStyle(){
  float nearAlpha=theme.dark?0.70f:0.66f;
  float farAlpha=theme.dark?0.42f:0.40f;
  lyricPrevious.setTextColor(theme.ink);
  lyricNext.setTextColor(theme.ink);
  lyricFarPrevious.setTextColor(theme.ink);
  lyricFarNext.setTextColor(theme.ink);
  lyricPrevious.setAlpha(nearAlpha);
  lyricNext.setAlpha(nearAlpha);
  lyricFarPrevious.setAlpha(farAlpha);
  lyricFarNext.setAlpha(farAlpha);
 }

 /** 是否满足辅助键（模式/收藏）业务前置条件：QQ 车机版会话活跃，且已收到广播或已有曲目元数据。 */
 private boolean isAuxEligible(){
  return controller!=null&&QQ.equals(controller.getPackageName())&&(qqBroadcastActive||hasLyricMetadata);
 }

 private void refreshAuxVisibilityIfNeeded(){
  if(isAuxEligible()!=lastAuxEligible){
   lastMeasuredHeight=-1;
   requestLayout();
  }
 }

 private static boolean isPlaceholderLyric(CharSequence text,boolean synced){
  return (!synced&&"暂无同步歌词".contentEquals(text))||"等待播放进度".contentEquals(text);
 }

 @Override protected void onMeasure(int w,int h){
  int width=View.MeasureSpec.getSize(w);
  int height=View.MeasureSpec.getSize(h);
  CharSequence currentLyric=lyric.getText();
  boolean hasLyric=currentLyric.length()>0;
  boolean synced=lyrics.available();
  boolean placeholderLyric=isPlaceholderLyric(currentLyric,synced);
  float fontScale=activity.getResources().getConfiguration().fontScale;
  boolean auxEligible=isAuxEligible();
  // 仅在卡片宽高、歌词同步/占位态、字体缩放或辅助键可用态变化时更新档位，消除高频测量抖动。
  if(width!=lastMeasuredWidth||height!=lastMeasuredHeight||hasLyric!=lastHasLyric||synced!=lastSyncedLyric||placeholderLyric!=lastPlaceholderLyric||fontScale!=lastFontScale||auxEligible!=lastAuxEligible){
   lastMeasuredWidth=width;lastMeasuredHeight=height;lastHasLyric=hasLyric;lastSyncedLyric=synced;lastPlaceholderLyric=placeholderLyric;lastFontScale=fontScale;lastAuxEligible=auxEligible;
   boolean compact=height<ui.dp(84),controlsOnly=height<ui.dp(70),fullHeader=height>=ui.dp(200),largeHeader=height>=ui.dp(340);
   metadata.setVisibility(controlsOnly?GONE:VISIBLE);
   lyricArea.setVisibility(controlsOnly?GONE:VISIBLE);
   setGravity(controlsOnly?Gravity.CENTER_VERTICAL:Gravity.TOP);
   setPadding(ui.dp(10),ui.dp(compact?2:6),ui.dp(10),ui.dp(compact?2:6));

   title.setTextSize(compact?13:15);
   title.getLayoutParams().height=ui.dp(compact?22:24);
   int coverSize=ui.dp(largeHeader?64:56);
   album.getLayoutParams().width=coverSize;
   album.getLayoutParams().height=coverSize;
   metadata.getLayoutParams().height=ui.dp(largeHeader?68:fullHeader?58:compact?22:24);
   album.setVisibility(fullHeader?VISIBLE:GONE);
   artist.setVisibility(fullHeader?VISIBLE:GONE);

   int innerWidth=width-getPaddingLeft()-getPaddingRight();
   boolean showAux=!controlsOnly&&auxEligible&&height>=ui.dp(150)&&innerWidth>=ui.dp(236);
   modeButton.setVisibility(showAux?VISIBLE:GONE);
   favButton.setVisibility(showAux?VISIBLE:GONE);
   play.getLayoutParams().width=ui.dp(showAux&&innerWidth<ui.dp(280)?60:72);

   int buttonHeight=ui.dp(compact?40:height<ui.dp(150)?44:48);
   for(int i=0;i<controls.getChildCount();i++)controls.getChildAt(i).getLayoutParams().height=buttonHeight;

   boolean showProgress=!controlsOnly&&height>=ui.dp(150);
   progressArea.setVisibility(showProgress?VISIBLE:GONE);
   int available=height-getPaddingTop()-getPaddingBottom()-(controlsOnly?0:metadata.getLayoutParams().height)-buttonHeight-controls.getPaddingTop()-controls.getPaddingBottom()-(showProgress?progressArea.getLayoutParams().height:0)-lyricArea.getPaddingTop()-lyricArea.getPaddingBottom();
   applyLyricTier(height,available,controlsOnly,hasLyric,placeholderLyric);
  }
  super.onMeasure(w,h);
 }

 /** 根据卡片高度与实际可用像素分级排布 5 行 / 3 行 / 1 行歌词，确保车机大卡饱满且紧凑/大字体下零裁剪。 */
 private void applyLyricTier(int height,int available,boolean controlsOnly,boolean hasLyric,boolean placeholderLyric){
  if(controlsOnly||!hasLyric||height<ui.dp(110)){
   setLyricVisibility(false,false,false);
   return;
  }
  if(placeholderLyric){
   // 无同步歌词或等待播放进度占位态：弱化字号居中，不展示空副行。
   configureLyricView(lyric,15f,ui.dp(2));
   lyric.setMaxLines(1);
   lyric.setAlpha(0.68f);
   setLyricVisibility(available>=linePixels(lyric,1),false,false);
   return;
  }
  lyric.setAlpha(1f);
  // 档位 1：大卡（>= 340dp 舒展 5 行，296~339dp 紧凑 5 行）启用 5 行渐隐沉浸歌词。
  if(height>=ui.dp(296)){
   boolean spacious=height>=ui.dp(340);
   lyric.setLineSpacing(0f,spacious?1.15f:1.08f);
   configureLyricView(lyric,spacious?23f:21f,ui.dp(spacious?9:5));
   configureLyricView(lyricPrevious,spacious?16f:15f,ui.dp(spacious?5:2));
   configureLyricView(lyricNext,spacious?16f:15f,ui.dp(spacious?5:2));
   configureLyricView(lyricFarPrevious,spacious?14f:13f,ui.dp(spacious?4:1));
   configureLyricView(lyricFarNext,spacious?14f:13f,ui.dp(spacious?4:1));
   int cur1=linePixels(lyric,1),cur2=linePixels(lyric,2),near=linePixels(lyricPrevious,1),far=linePixels(lyricFarPrevious,1);
   if(available>=cur1+near*2+far*2){
    lyric.setMaxLines(available>=cur2+near*2+far*2?2:1);
    setLyricVisibility(true,true,true);
    return;
   }
  }
  // 档位 2：中档高度（>= 220dp 或大字体下 5 行放不下）平滑退化为 3 行焦点歌词。
  if(height>=ui.dp(220)){
   lyric.setLineSpacing(0f,1.08f);
   configureLyricView(lyric,20f,ui.dp(4));
   configureLyricView(lyricPrevious,15f,ui.dp(2));
   configureLyricView(lyricNext,15f,ui.dp(2));
   int cur1=linePixels(lyric,1),cur2=linePixels(lyric,2),near=linePixels(lyricPrevious,1);
   // 中档卡片优先保障当前句双行换行，大字体偏紧时自动回落至 18sp 紧凑行距。
   if(available<cur2+near*2){
    lyric.setLineSpacing(0f,1f);
    configureLyricView(lyric,18f,ui.dp(1));
    configureLyricView(lyricPrevious,15f,ui.dp(1));
    configureLyricView(lyricNext,15f,ui.dp(1));
    cur1=linePixels(lyric,1);cur2=linePixels(lyric,2);near=linePixels(lyricPrevious,1);
   }
   if(available>=cur1+near*2){
    lyric.setMaxLines(available>=cur2+near*2?2:1);
    setLyricVisibility(true,true,false);
    return;
   }
  }
  // 档位 3：紧凑高度（110~219dp）仅保留当前行歌词。
  lyric.setLineSpacing(0f,1f);
  configureLyricView(lyric,18f,ui.dp(1));
  int cur1=linePixels(lyric,1),cur2=linePixels(lyric,2);
  boolean show=available>=cur1;
  lyric.setMaxLines(show&&available>=cur2?2:1);
  setLyricVisibility(show,false,false);
 }

 private void configureLyricView(TextView view,float sp,int padV){
  view.setTextSize(sp);
  view.setPadding(0,padV,0,padV);
 }
 private void setLyricVisibility(boolean showCurrent,boolean showNear,boolean showFar){
  lyric.setVisibility(showCurrent?VISIBLE:GONE);
  lyricPrevious.setVisibility(showNear?VISIBLE:GONE);
  lyricNext.setVisibility(showNear?VISIBLE:GONE);
  lyricFarPrevious.setVisibility(showFar?VISIBLE:GONE);
  lyricFarNext.setVisibility(showFar?VISIBLE:GONE);
 }
 private int linePixels(TextView text,int lines){
  float spacing=text.getPaint().getFontSpacing();
  float mult=text.getLineSpacingMultiplier();
  int content=lines<=1?(int)Math.ceil(spacing):(int)Math.ceil(spacing*(1f+(lines-1)*Math.max(1f,mult)));
  return content+text.getCompoundPaddingTop()+text.getCompoundPaddingBottom();
 }
 private TextView lyricView(int size,boolean bold){
  TextView view=ui.text("",size,bold);
  view.setSingleLine(false);
  view.setMaxLines(1);
  view.setGravity(Gravity.CENTER);
  view.setPadding(0,ui.dp(1),0,ui.dp(1));
  view.setEllipsize(android.text.TextUtils.TruncateAt.END);
  view.setTag("lyric-context");
  view.setTextColor(theme.ink);
  view.setVisibility(GONE);
  return view;
 }

 /** 仅检测一次 QQ 车机版是否安装，消灭未安装场景下每 2.5s 的跨进程查包异常。 */
 static void defaultMusic(Activity activity){
  SharedPreferences pref=activity.getSharedPreferences("launcher_prefs",0);
  String selected=pref.getString("music_app_package","");
  if(selected!=null&&!selected.isEmpty())return;
  if(defaultChecked)return;
  try{
   activity.getPackageManager().getPackageInfo(QQ,0);
   pref.edit().putString("music_app_package",QQ).apply();
   defaultChecked=true;
  }catch(android.content.pm.PackageManager.NameNotFoundException ignored){
   defaultChecked=true;
  }
 }
 static void resetDefaultMusicCheck(){defaultChecked=false;}

 // 定时会话巡检：不再每 30s 盲发 action=100，避免触发 QQ 音乐主线程 commit() 刷盘与 8× AIDL 查询。
 private final Runnable poll=new Runnable(){
  @Override public void run(){
   if(!running)return;
   discover();
   handler.postDelayed(this,sessionListenerRegistered?POLL_WITH_LISTENER_MS:POLL_FALLBACK_MS);
  }
 };
 private final Runnable lyricTick=new Runnable(){
  @Override public void run(){
   if(!running)return;
   updateLyricLine();
   scheduleNextTick();
  }
 };
 private final Runnable qqExpireCheck=new Runnable(){
  @Override public void run(){
   if(!running)return;
   updateLyricLine();
  }
 };
 // 播控后仅当 1500ms 未收到任何 QQ 广播回包时才兜底握手 1 次。
 private final Runnable qqControlFallback=new Runnable(){
  @Override public void run(){
   if(!running||lastQqBroadcastAt>=qqControlSentAt)return;
   requestQqProgress();
  }
 };
 // 收藏乐观更新 1500ms 无 update_fav 回包自动回滚，防止未登录/本地歌/断网假亮。
 private final Runnable favRollback=new Runnable(){
  @Override public void run(){
   if(!qqFavPending)return;
   qqFavPending=false;
   if(qqFav!=qqFavConfirmed){
    qqFav=qqFavConfirmed;
    applyFavVisual();
   }
  }
 };

 /** 精确事件对齐调度：播放时对齐 min(整秒剩余ms, 下一句歌词剩余ms)，暂停/无歌彻底停表。 */
 private void scheduleNextTick(){
  handler.removeCallbacks(lyricTick);
  handler.removeCallbacks(qqExpireCheck);
  if(!running||controller==null||!hasLyricMetadata)return;
  if(currentPlaying()){
   handler.postDelayed(lyricTick,computeNextTickDelayMs());
  }else if(hasQqProgress()){
   long remaining=(QQ_PROGRESS_TTL_MS+50L)-Math.max(0L,SystemClock.elapsedRealtime()-qqReceived);
   handler.postDelayed(qqExpireCheck,Math.max(100L,remaining));
  }
 }

 /** 计算距下一次秒表跳变或下一句歌词切行的精确毫秒数（边界钳制 50ms~1000ms）。 */
 private long computeNextTickDelayMs(){
  long pos=playbackPosition();
  if(pos<0)return 500L;
  float speed=1f;
  if(!hasQqProgress()&&lyricState!=null){
   float s=lyricState.getPlaybackSpeed();
   if(!Float.isNaN(s)&&!Float.isInfinite(s)&&s>0.05f)speed=s;
  }
  long remTrackMs=1000L-(pos%1000L);
  if(lyrics.available()){
   int curIdx=lyrics.indexAt(pos);
   if(lyrics.indexAt(pos+remTrackMs)>curIdx){
    // 本秒内存在新歌词切行，6 步整数二分定位到帧级（<=16ms）切行时刻。
    long lo=0L,hi=remTrackMs;
    while(lo+16L<hi){
     long mid=(lo+hi)>>>1;
     if(lyrics.indexAt(pos+mid)>curIdx)hi=mid;
     else lo=mid;
    }
    remTrackMs=hi;
   }
  }
  long wallDelay=speed==1f?remTrackMs:(long)Math.ceil(remTrackMs/speed);
  return Math.max(50L,Math.min(1000L,wallDelay+8L));
 }

 void start(){
  if(running)return;
  running=true;
  lastRenderSignature="";
  lastMeasuredWidth=-1;
  lastMeasuredHeight=-1;
  lastProgressSecond=-1;
  lastDurationSecond=-1;
  qqPlayMode=normalizePlayMode(activity.getSharedPreferences(PREF_MODE2,0).getInt(KEY_QQ_PLAY_MODE,qqPlayMode));
  applyPlayModeVisual();
  try{
   if(Build.VERSION.SDK_INT>=33)activity.registerReceiver(progressReceiver,new IntentFilter(QQ_INFO),Context.RECEIVER_EXPORTED);
   else activity.registerReceiver(progressReceiver,new IntentFilter(QQ_INFO));
   progressRegistered=true;
  }catch(Exception ignored){}
  try{
   MediaSessionManager manager=(MediaSessionManager)activity.getSystemService(Context.MEDIA_SESSION_SERVICE);
   if(manager!=null){
    manager.addOnActiveSessionsChangedListener(sessionListener,new ComponentName(activity.getPackageName(),"com.xy.launcher.MusicNotificationListener"),handler);
    sessionListenerRegistered=true;
   }
  }catch(Exception ignored){sessionListenerRegistered=false;}
  // discover -> bind 会统一完成单次去重后的按需 QQ 握手，此处不再重复调用 requestQqProgress。
  discover();
  handler.postDelayed(poll,sessionListenerRegistered?POLL_WITH_LISTENER_MS:POLL_FALLBACK_MS);
 }

 void stop(){
  running=false;
  handler.removeCallbacksAndMessages(null);
  if(qqFavPending){
   qqFavPending=false;
   qqFav=qqFavConfirmed;
   applyFavVisual();
  }
  if(progressRegistered){
   try{activity.unregisterReceiver(progressReceiver);}catch(Exception ignored){}
   progressRegistered=false;
  }
  if(sessionListenerRegistered){
   try{
    MediaSessionManager manager=(MediaSessionManager)activity.getSystemService(Context.MEDIA_SESSION_SERVICE);
    if(manager!=null)manager.removeOnActiveSessionsChangedListener(sessionListener);
   }catch(Exception ignored){}
   sessionListenerRegistered=false;
  }
  // 注销广播期间无法监听暂停/拖动，必须失效瞬态 qqPosition/qqState 以免返回桌面时旧状态倒挂覆盖 MediaController；
  // 同曲目静态歌词缓存（qqLyricRaw/qqLyricParsed/qqLyricTrack）与播放模式（qqPlayMode）保留供零闪屏恢复。
  invalidateQqRealtimeProgress();
  lastRenderSignature="";
  bind(null);
 }

 private void invalidateQqRealtimeProgress(){
  qqPosition=-1;
  qqTrack="";
 }

 private String preferred(){
  defaultMusic(activity);
  String pkg=activity.getSharedPreferences("launcher_prefs",0).getString("music_app_package","");
  return pkg==null?"":pkg;
 }

 private static int rank(MediaController item){
  PlaybackState state=item.getPlaybackState();
  if(state==null)return 0;
  int value=state.getState();
  return value==PlaybackState.STATE_PLAYING||value==PlaybackState.STATE_BUFFERING||value==PlaybackState.STATE_CONNECTING?3:value==PlaybackState.STATE_PAUSED?2:1;
 }

 private void discover(){
  try{
   MediaSessionManager manager=(MediaSessionManager)activity.getSystemService(Context.MEDIA_SESSION_SERVICE);
   List<MediaController> all=manager.getActiveSessions(new ComponentName(activity.getPackageName(),"com.xy.launcher.MusicNotificationListener"));
   MediaController selected=null;
   String preferred=preferred();
   permissionDenied=false;
   for(MediaController item:all){
    if(!preferred.isEmpty()&&!preferred.equals(item.getPackageName()))continue;
    if(selected==null||rank(item)>rank(selected)||rank(item)==rank(selected)&&controller!=null&&controller.getSessionToken().equals(item.getSessionToken()))selected=item;
   }
   bind(selected);
  }catch(SecurityException denied){
   permissionDenied=true;
   bind(null);
  }catch(Exception ignored){
   bind(null);
  }
 }

 private void bind(MediaController next){
  if(controller!=null&&next!=null&&controller.getSessionToken().equals(next.getSessionToken())){renderIfChanged();return;}
  if(controller!=null&&callback!=null)try{controller.unregisterCallback(callback);}catch(Exception ignored){}
  boolean switchingFromActiveSession=controller!=null&&next!=null;
  controller=next;
  callback=null;
  lastRenderSignature="";
  if(switchingFromActiveSession&&!QQ.equals(next.getPackageName())){
   clearQqSongCache();
   lastQqSessionToken=null;
  }
  if(next!=null){
   if(QQ.equals(next.getPackageName())){
    MediaSession.Token token=next.getSessionToken();
    if(lastQqSessionToken!=null&&!lastQqSessionToken.equals(token)){
     // QQ 会话 Token 变更（如进程重启重建 Session），立即失效旧进度并解除握手去重窗口。
     invalidateQqRealtimeProgress();
     lastQqHandshakeAt=-10000L;
    }
    lastQqSessionToken=token;
   }
   final MediaController source=next;
   callback=new MediaController.Callback(){
    @Override public void onMetadataChanged(MediaMetadata data){if(controller==source)render();}
    @Override public void onPlaybackStateChanged(PlaybackState state){
     if(controller!=source)return;
     // 若运行期 MediaController 推送了与缓存 qqState 矛盾的播放/暂停变更，立即失效旧 qqPosition 跟随真实状态。
     if(qqPosition>=0&&state!=null&&playing(state)!=(qqState==2||qqState==1)){
      invalidateQqRealtimeProgress();
      if(QQ.equals(source.getPackageName()))scheduleQqSyncFallback();
     }
     render();
    }
    @Override public void onSessionDestroyed(){if(controller==source)bind(null);}
   };
   try{next.registerCallback(callback,handler);}catch(Exception gone){controller=null;callback=null;}
  }
  render();
  if(running&&controller!=null&&QQ.equals(controller.getPackageName())&&(!qqBroadcastActive||!hasQqProgress())){
   requestQqProgress();
  }
 }

 private void clearQqSongCache(){
  invalidateQqRealtimeProgress();
  qqLyricRaw="";
  qqLyricCheckedRaw="";
  qqLyricTrack="";
  qqLyricParsed=EMPTY_LYRICS;
  qqFavPending=false;
  handler.removeCallbacks(favRollback);
  qqFav=false;
  qqFavConfirmed=false;
  applyFavVisual();
 }

 private static CharSequence text(MediaMetadata data,String... keys){
  if(data!=null)for(String key:keys){
   CharSequence value=data.getText(key);
   if(value!=null&&value.toString().trim().length()>0)return value;
  }
  return null;
 }
 private static boolean playing(PlaybackState state){
  return state!=null&&(state.getState()==PlaybackState.STATE_PLAYING||state.getState()==PlaybackState.STATE_BUFFERING||state.getState()==PlaybackState.STATE_CONNECTING);
 }

 /** 零分配计算 CharSequence 哈希，避免在脏检查热路径把数万字歌词拷贝成新 String。 */
 private static int charSeqHash(CharSequence cs){
  if(cs==null)return 0;
  if(cs instanceof String)return cs.hashCode();
  int h=0,len=cs.length();
  for(int i=0;i<len;i++)h=31*h+cs.charAt(i);
  return h;
 }

 /** 校验位图可用性（非空、未回收且宽高 > 0）。 */
 private static boolean isValidBitmap(Bitmap bmp){
  return bmp!=null&&!bmp.isRecycled()&&bmp.getWidth()>0&&bmp.getHeight()>0;
 }

 /**
  * 计算跨 Binder IPC 反序列化恒定的轻量封面特征指纹（宽高 + 5 点像素采样）：
  * Android 10 真机每次 getMetadata() 都会反序列化出新 Bitmap 引用，用内容特征替代 identityHashCode 可避免反复重建 BitmapShader。
  */
 private static long coverFingerprint(Bitmap bmp){
  if(!isValidBitmap(bmp))return 0L;
  int w=bmp.getWidth(),h=bmp.getHeight();
  long fp=((long)w<<32)|(h&0xffffffffL);
  if(Build.VERSION.SDK_INT<26||bmp.getConfig()!=Bitmap.Config.HARDWARE){
   fp=fp*31L+bmp.getPixel(w>>1,h>>1);
   fp=fp*31L+bmp.getPixel(w>>2,h>>2);
   fp=fp*31L+bmp.getPixel((w*3)>>2,h>>2);
   fp=fp*31L+bmp.getPixel(w>>2,(h*3)>>2);
   fp=fp*31L+bmp.getPixel((w*3)>>2,(h*3)>>2);
  }else{
   fp=fp*31L+bmp.getAllocationByteCount();
  }
  return fp==0L?1L:fp;
 }

 /** 仅当会话元数据、歌词摘要、播放态、封面内容或 QQ 扩展状态变化时才执行完整渲染。 */
 private void renderIfChanged(){
  MediaMetadata data=controller==null?null:controller.getMetadata();
  PlaybackState st=controller==null?null:controller.getPlaybackState();
  CharSequence name=text(data,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
  CharSequence by=text(data,MediaMetadata.METADATA_KEY_ARTIST,MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
  Bitmap cover=extractCover(data);
  long coverFp=coverFingerprint(cover);
  String sig=buildRenderSignature(data,st,name,by,coverFp);
  if(sig.equals(lastRenderSignature)){updateLyricLine();scheduleNextTick();return;}
  render();
 }

 private String buildRenderSignature(MediaMetadata data,PlaybackState st,CharSequence name,CharSequence by,long coverFp){
  CharSequence id=text(data,MediaMetadata.METADATA_KEY_MEDIA_ID);
  long dur=data==null?0:data.getLong(MediaMetadata.METADATA_KEY_DURATION);
  CharSequence metaLyric=text(data,"android.media.metadata.LYRIC");
  int metaLyricHash=charSeqHash(metaLyric);
  int metaLyricLen=metaLyric==null?0:metaLyric.length();
  return (permissionDenied?"1":"0")+"|"+id+"|"+name+"|"+by+"|"+dur+"|"+metaLyricLen+":"+metaLyricHash+"|"+qqLyricRaw.length()+":"+qqLyricRaw.hashCode()+"|"+(st==null?-1:st.getState())+"|"+(st==null?-1:st.getPosition())+"|"+qqState+"|"+qqPosition+"|"+(qqFav?1:0)+"|"+qqPlayMode+"|"+(qqBroadcastActive?1:0)+"|"+coverFp;
 }

 private static Bitmap extractCover(MediaMetadata data){
  if(data==null)return null;
  Bitmap cover=data.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
  if(!isValidBitmap(cover))cover=data.getBitmap(MediaMetadata.METADATA_KEY_ART);
  if(!isValidBitmap(cover))cover=data.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
  return isValidBitmap(cover)?cover:null;
 }

 private void render(){
  MediaMetadata data=controller==null?null:controller.getMetadata();
  PlaybackState st=controller==null?null:controller.getPlaybackState();
  // 若 MediaController 状态更新时间晚于 qqReceived 且播放/暂停态矛盾，失效旧 qqPosition 防状态倒挂。
  if(qqPosition>=0&&st!=null&&st.getLastPositionUpdateTime()>qqReceived&&playing(st)!=(qqState==2||qqState==1)){
   invalidateQqRealtimeProgress();
  }
  CharSequence name=text(data,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
  CharSequence by=text(data,MediaMetadata.METADATA_KEY_ARTIST,MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
  CharSequence titleText=name==null?"暂无播放内容":name;
  if(!titleText.toString().contentEquals(title.getText()))title.setText(titleText);
  setContentDescription(title.getText());
  String artistText=permissionDenied?"请开启通知读取权限":by!=null?by.toString():controller!=null?"正在连接音乐信息":preferred().isEmpty()?"点击选择音乐应用，开始播放":"点击打开音乐 · 长按切换";
  if(!artistText.contentEquals(artist.getText()))artist.setText(artistText);
  Bitmap cover=extractCover(data);
  long coverFp=coverFingerprint(cover);
  if(coverFp!=lastCoverFp){
   lastCoverFp=coverFp;
   boolean valid=coverFp!=0L&&cover!=null;
   art.setImageDrawable(valid?new RoundedCover(cover,ui.dp(14)):null);
   placeholder.setVisibility(valid?GONE:VISIBLE);
  }
  updateLyrics(data);
  boolean active=currentPlaying();
  if(lastPlayingState==null||lastPlayingState!=active){
   lastPlayingState=active;
   String kind=active?"pause":"play";
   play.setContentDescription(active?"暂停":"播放");
   play.setTag(DesktopTheme.TAG_ICON,kind);
   play.setCompoundDrawables(null,theme.transportIcon(kind,true),null,null);
  }
  applyPlayModeVisual();
  applyFavVisual();
  refreshAuxVisibilityIfNeeded();
  lastRenderSignature=buildRenderSignature(data,st,name,by,coverFp);
  scheduleNextTick();
 }

 private void updateLyrics(MediaMetadata data){
  lyricState=controller==null?null:controller.getPlaybackState();
  hasLyricMetadata=controller!=null&&data!=null;
  lyricDuration=data==null?0:data.getLong(MediaMetadata.METADATA_KEY_DURATION);
  if(controller==null||data==null){updateLyricLine();return;}
  String pkg=controller.getPackageName();
  if(!pkg.equals(lyricPackage)){
   lyricPackage=pkg;
   lyricTrack="";
   lyricRaw="";
   ownedLyric="";
   lyricOwner="";
   lastParsedSessionRaw="";
   lastParsedSessionTimeline=EMPTY_LYRICS;
   clearQqSongCache();
   lyrics=EMPTY_LYRICS;
  }
  CharSequence id=text(data,MediaMetadata.METADATA_KEY_MEDIA_ID);
  String track=id!=null?"id:"+id:"name:"+text(data,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_DISPLAY_TITLE)+"|"+text(data,MediaMetadata.METADATA_KEY_ARTIST);
  CharSequence raw=text(data,"android.media.metadata.LYRIC");
  String next=raw==null||raw.length()>131072?"":raw.toString();
  boolean trackChanged=!track.equals(lyricTrack);
  if(trackChanged){
   lyricTrack=track;
   lyricRaw="";
   lastParsedSessionRaw="";
   lastParsedSessionTimeline=EMPTY_LYRICS;
   lyrics=EMPTY_LYRICS;
   if(!track.equals(qqTrack)){
    invalidateQqRealtimeProgress();
    qqFavPending=false;
    handler.removeCallbacks(favRollback);
    qqFav=false;
    qqFavConfirmed=false;
    applyFavVisual();
   }
   if(!track.equals(qqLyricTrack)){
    qqLyricRaw="";
    qqLyricCheckedRaw="";
    qqLyricTrack="";
    qqLyricParsed=EMPTY_LYRICS;
   }
  }
  String sessionUsable=!next.isEmpty()&&next.equals(ownedLyric)&&!track.equals(lyricOwner)?"":next;
  boolean qqPkg=QQ.equals(pkg);
  // 短路复用：对有时间戳歌词与无时间戳纯文本均缓存解析结果，保证同一串歌词至多执行 1 次正则解析。
  if(!sessionUsable.isEmpty()){
   if(!sessionUsable.equals(lastParsedSessionRaw)){
    lastParsedSessionRaw=sessionUsable;
    lastParsedSessionTimeline=LyricTimeline.parse(sessionUsable,qqPkg);
   }
   if(lastParsedSessionTimeline.available()){
    lyricRaw=sessionUsable;
    lyrics=lastParsedSessionTimeline;
   }else if(qqPkg&&track.equals(qqLyricTrack)&&qqLyricParsed.available()){
    lyricRaw=qqLyricRaw;
    lyrics=qqLyricParsed;
   }else{
    lyricRaw=sessionUsable;
    lyrics=EMPTY_LYRICS;
   }
   ownedLyric=sessionUsable;
   lyricOwner=track;
  }else if(qqPkg&&track.equals(qqLyricTrack)&&qqLyricParsed.available()){
   lyricRaw=qqLyricRaw;
   lyrics=qqLyricParsed;
  }else if(!lyricRaw.isEmpty()||lyrics.available()){
   lyricRaw="";
   lyrics=EMPTY_LYRICS;
  }
  if(trackChanged&&qqPkg&&running){
   if(!qqBroadcastActive)requestQqProgress();
   else scheduleQqSyncFallback();
  }
  updateLyricLine();
 }

 private void updateLyricLine(){
  String line="",farPrevious="",previous="",next="",farNext="";
  if(controller!=null&&hasLyricMetadata&&!lyricTrack.isEmpty()){
   if(!lyrics.available())line="暂无同步歌词";
   else{
    long position=playbackPosition();
    if(position<0)line="等待播放进度";
    else{
     int index=lyrics.indexAt(position);
     line=lyrics.at(index);
     farPrevious=lyrics.at(index-2);
     previous=lyrics.at(index-1);
     next=lyrics.at(index+1);
     farNext=lyrics.at(index+2);
     if(line.isEmpty())line="♪";
    }
   }
  }
  updateProgress();
  if(!farPrevious.contentEquals(lyricFarPrevious.getText()))lyricFarPrevious.setText(farPrevious);
  if(!previous.contentEquals(lyricPrevious.getText()))lyricPrevious.setText(previous);
  if(!next.contentEquals(lyricNext.getText()))lyricNext.setText(next);
  if(!farNext.contentEquals(lyricFarNext.getText()))lyricFarNext.setText(farNext);
  boolean synced=lyrics.available();
  boolean placeholderNow=isPlaceholderLyric(line,synced);
  boolean tierModeChanged=synced!=lastSyncedLyric||placeholderNow!=lastPlaceholderLyric;
  if(!line.contentEquals(lyric.getText())){
   boolean visibilityToggle=line.isEmpty()!=(lyric.getText().length()==0);
   lyric.animate().cancel();
   lyric.setTranslationY(0);
   lyric.setAlpha(placeholderNow?0.68f:1f);
   lyric.setText(line);
   lyric.setContentDescription(line);
   if(running&&isAttachedToWindow()&&!line.isEmpty()&&synced&&!placeholderNow){
    lyric.setTranslationY(ui.dp(4));
    lyric.setAlpha(0.68f);
    lyric.animate().translationY(0).alpha(1f).setDuration(200).withLayer().start();
   }
   // 仅在歌词显隐、同步态或占位态切换时重新评估档位，正常翻行零整树 requestLayout。
   if(visibilityToggle||tierModeChanged){lastMeasuredHeight=-1;requestLayout();}
  }else if(tierModeChanged){
   lastMeasuredHeight=-1;
   requestLayout();
  }
 }

 /** 发送无 URI Extra 模式 action=100 + not_statistics=true 免统计握手请求（内置 1200ms 时间窗去重，杜绝单流程连发）。 */
 private void requestQqProgress(){
  if(!running||controller==null||!QQ.equals(controller.getPackageName()))return;
  long now=SystemClock.elapsedRealtime();
  if(now-lastQqHandshakeAt<QQ_HANDSHAKE_DEDUP_MS)return;
  lastQqHandshakeAt=now;
  try{
   Intent request=new Intent(QQ_ACTION).setComponent(new ComponentName(QQ,QQ_RECEIVER));
   request.putExtra("action",100).putExtra("not_statistics",true);
   activity.sendBroadcast(request);
  }catch(Exception ignored){}
 }

 /** 发送 URI 模式 qqmusiccar://?action=20&m0=... 后台静默播控指令（绝不拉起 QQ 界面）。 */
 private void sendQqControl(int m0){
  try{
   Intent intent=new Intent(Intent.ACTION_VIEW,Uri.parse("qqmusiccar://?action=20&m0="+m0));
   intent.setComponent(new ComponentName(QQ,QQ_RECEIVER));
   activity.sendBroadcast(intent);
  }catch(Exception ignored){}
 }

 private void scheduleQqSyncFallback(){
  qqControlSentAt=SystemClock.elapsedRealtime();
  handler.removeCallbacks(qqControlFallback);
  handler.postDelayed(qqControlFallback,QQ_SYNC_FALLBACK_MS);
 }

 private void markQqBroadcastReceived(){
  lastQqBroadcastAt=SystemClock.elapsedRealtime();
  qqBroadcastActive=true;
  handler.removeCallbacks(qqControlFallback);
 }

 private void receiveQqProgress(Intent intent){
  if(!running||!QQ_INFO.equals(intent.getAction())||!preferred().isEmpty()&&!QQ.equals(preferred()))return;
  try{
   String raw=intent.getStringExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA");
   if(raw==null||raw.length()>131072)return;
   JSONObject root=new JSONObject(raw);
   String module=root.optString("module");
   JSONObject command=root.optJSONObject("command");
   if(command==null)return;
   String method=command.optString("method");

   // 1) QQ 音乐进程退出（isForeground == 0）即时复位激活态与收藏态。
   if("app".equals(module)&&"update_app_foreground".equals(method)){
    JSONObject data=command.optJSONObject("data");
    if(data!=null&&data.optInt("isForeground",-1)==0){
     qqBroadcastActive=false;
     lastQqHandshakeAt=-10000L;
     handler.removeCallbacks(qqControlFallback);
     clearQqSongCache();
     refreshAuxVisibilityIfNeeded();
     renderIfChanged();
    }
    return;
   }

   if(controller==null||!QQ.equals(controller.getPackageName())||!"play".equals(module))return;
   JSONObject data=command.optJSONObject("data");
   if(data==null)return;

   // 2) 播放模式回推（update_play_mode 不含曲目字段，独立校准并持久化）。
   if("update_play_mode".equals(method)){
    markQqBroadcastReceived();
    int nextMode=normalizePlayMode(data.optInt("play_mode",MODE_LIST));
    if(nextMode!=qqPlayMode){
     qqPlayMode=nextMode;
     savePlayMode(nextMode);
     applyPlayModeVisual();
    }
    refreshAuxVisibilityIfNeeded();
    return;
   }

   if(!"update_state".equals(method)&&!"update_lyric".equals(method)&&!"update_fav".equals(method)&&!"update_song".equals(method))return;
   int code=data.optInt("code",0);
   if("update_lyric".equals(method)&&code!=0)return;

   MediaMetadata meta=controller.getMetadata();
   CharSequence name=text(meta,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
   if(name==null||!name.toString().equals(data.optString("key_title")))return;
   CharSequence albumName=text(meta,MediaMetadata.METADATA_KEY_ALBUM);
   String broadcastAlbum=data.optString("key_album","");
   if(albumName!=null&&!broadcastAlbum.isEmpty()&&!albumName.toString().equals(broadcastAlbum))return;
   long expectedDuration=meta==null?0:meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
   long position=data.optLong("curr_time",-1),duration=data.optLong("total_time",0);
   if(duration>0&&expectedDuration>0&&Math.abs(expectedDuration-duration)>2000)return;

   markQqBroadcastReceived();
   // 先同步当前曲目轨迹，确保广播状态与歌词严格绑定到当前曲目。
   updateLyrics(meta);

   boolean favUpdated=false;
   if(("update_state".equals(method)||"update_song".equals(method)||"update_fav".equals(method))&&data.has("key_is_fav")){
    boolean isFav=data.optInt("key_is_fav",0)==1;
    if("update_fav".equals(method)||"update_song".equals(method)||!qqFavPending||isFav==qqFav){
     qqFavPending=false;
     handler.removeCallbacks(favRollback);
     qqFavConfirmed=isFav;
     if(qqFav!=isFav){
      qqFav=isFav;
      applyFavVisual();
      favUpdated=true;
     }
    }
   }

   boolean lyricAccepted=false;
   if("update_lyric".equals(method)){
    String broadcastLyric=data.optString("lyric","");
    if(broadcastLyric.length()>0&&broadcastLyric.length()<=131072&&!lyricTrack.isEmpty()){
     // 单次解析并缓存已校验字符串（含无时间戳空结果），避免重复广播或后续 render 二次正则解析。
     LyricTimeline parsed;
     if(broadcastLyric.equals(qqLyricCheckedRaw)&&lyricTrack.equals(qqLyricTrack)){
      parsed=qqLyricParsed;
     }else{
      qqLyricCheckedRaw=broadcastLyric;
      qqLyricTrack=lyricTrack;
      parsed=LyricTimeline.parse(broadcastLyric,true);
      qqLyricParsed=parsed;
     }
     if(parsed.available()&&!broadcastLyric.equals(qqLyricRaw)){
      qqLyricRaw=broadcastLyric;
      lyricAccepted=true;
     }
    }
   }

   boolean progressAccepted=false;
   if(position>=0&&duration>0&&duration<=86400000L&&position<=duration){
    int state="update_state".equals(method)?data.optInt("state",-1):qqTrack.equals(lyricTrack)&&qqPosition>=0?qqState:playing(controller.getPlaybackState())?2:3;
    if(state>=0&&state<=4){
     qqPosition=position;
     qqDuration=duration;
     qqReceived=SystemClock.elapsedRealtime();
     qqState=state;
     qqTrack=lyricTrack;
     progressAccepted=true;
    }
   }
   refreshAuxVisibilityIfNeeded();
   if(lyricAccepted||progressAccepted||favUpdated)render();
  }catch(Exception ignored){}
 }

 private static int normalizePlayMode(int raw){
  if(raw==MODE_ONE||raw==100)return MODE_ONE;
  if(raw==MODE_SHUFFLE||raw==104||raw==-10105)return MODE_SHUFFLE;
  return MODE_LIST;
 }

 private static int nextPlayMode(int current){
  if(current==MODE_LIST)return MODE_ONE;
  if(current==MODE_ONE)return MODE_SHUFFLE;
  return MODE_LIST;
 }

 private void savePlayMode(int mode){
  activity.getSharedPreferences(PREF_MODE2,0).edit().putInt(KEY_QQ_PLAY_MODE,mode).apply();
 }

 private void applyPlayModeVisual(){
  if(lastPlayModeVisual==qqPlayMode)return;
  lastPlayModeVisual=qqPlayMode;
  String kind=qqPlayMode==MODE_ONE?"repeat-one":qqPlayMode==MODE_SHUFFLE?"shuffle":"repeat";
  String desc=qqPlayMode==MODE_ONE?"播放模式：单曲循环":qqPlayMode==MODE_SHUFFLE?"播放模式：随机播放":"播放模式：列表循环";
  boolean active=qqPlayMode!=MODE_LIST;
  modeButton.setContentDescription(desc);
  modeButton.setTag(DesktopTheme.TAG_ICON,kind);
  modeButton.setTag(DesktopTheme.TAG_ACTIVE,active?Boolean.TRUE:Boolean.FALSE);
  modeButton.setCompoundDrawables(null,theme.auxIcon(kind,active),null,null);
 }

 private void applyFavVisual(){
  if(lastFavVisual!=null&&lastFavVisual==qqFav)return;
  lastFavVisual=qqFav;
  String kind=qqFav?"heart-on":"heart";
  favButton.setContentDescription(qqFav?"取消收藏":"收藏");
  favButton.setTag(DesktopTheme.TAG_ICON,kind);
  favButton.setTag(DesktopTheme.TAG_ACTIVE,qqFav?Boolean.TRUE:Boolean.FALSE);
  favButton.setCompoundDrawables(null,theme.auxIcon(kind,qqFav),null,null);
 }

 private void animateAuxTap(View btn){
  btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
  if(running&&isAttachedToWindow()){
   btn.animate().cancel();
   btn.setScaleX(0.86f);
   btn.setScaleY(0.86f);
   btn.animate().scaleX(1f).scaleY(1f).setDuration(180).start();
  }
 }

 private void toggleQqPlayMode(){
  if(controller==null||!QQ.equals(controller.getPackageName()))return;
  animateAuxTap(modeButton);
  int target=nextPlayMode(qqPlayMode);
  qqPlayMode=target;
  savePlayMode(target);
  applyPlayModeVisual();
  sendQqControl(target);
  scheduleQqSyncFallback();
 }

 private void toggleQqFav(){
  // 串行 pending 保护 + 500ms 防抖：未确认且未超时回滚前忽略重复点击，防止非幂等 Toggle 在途乱序翻转。
  if(qqFavPending||controller==null||!QQ.equals(controller.getPackageName())||!hasLyricMetadata)return;
  long now=SystemClock.elapsedRealtime();
  if(now-lastFavClickAt<FAV_DEBOUNCE_MS)return;
  lastFavClickAt=now;
  animateAuxTap(favButton);
  qqFav=!qqFav;
  qqFavPending=true;
  applyFavVisual();
  handler.removeCallbacks(favRollback);
  handler.postDelayed(favRollback,FAV_ROLLBACK_MS);
  sendQqControl(5);
 }

 private boolean hasQqProgress(){
  return controller!=null&&QQ.equals(controller.getPackageName())&&qqPosition>=0&&qqTrack.equals(lyricTrack)&&SystemClock.elapsedRealtime()-qqReceived<QQ_PROGRESS_TTL_MS;
 }
 private boolean currentPlaying(){
  return hasQqProgress()?qqState==2||qqState==1:playing(controller==null?null:controller.getPlaybackState());
 }
 private long playbackPosition(){
  if(controller==null||!hasLyricMetadata)return -1;
  if(hasQqProgress())return Math.min(qqDuration,qqPosition+(qqState==2?Math.max(0,SystemClock.elapsedRealtime()-qqReceived):0));
  if(qqPosition>=0&&qqTrack.equals(lyricTrack))return -1;
  if(lyricState==null||lyricState.getPosition()<0)return -1;
  long position=lyricState.getPosition();
  if(lyricState.getState()==PlaybackState.STATE_PLAYING){
   long delta=Math.max(0,SystemClock.elapsedRealtime()-lyricState.getLastPositionUpdateTime());
   float speed=lyricState.getPlaybackSpeed();
   if(!Float.isNaN(speed)&&!Float.isInfinite(speed))position+=(long)(delta*speed);
  }
  return Math.max(0,position);
 }

 private void updateProgress(){
  long duration=hasQqProgress()?qqDuration:lyricDuration,position=playbackPosition();
  if(duration<=0||position<0){
   if(lastProgressSecond!=-1||lastDurationSecond!=-1){
    lastProgressSecond=-1;
    lastDurationSecond=-1;
    if(progress.getMax()!=1)progress.setMax(1);
    if(progress.getProgress()!=0)progress.setProgress(0);
   }
   if(!"--:-- / --:--".contentEquals(progressTime.getText())){
    progressTime.setText("--:-- / --:--");
    progress.setContentDescription("音乐播放进度暂不可用");
   }
   return;
  }
  position=Math.min(duration,position);
  // 按秒级节流 ProgressBar 与时间文案更新，零 Formatter 手拼时间字符串。
  int durSec=(int)Math.max(1L,Math.min(Integer.MAX_VALUE,duration/1000L));
  int posSec=(int)Math.max(0L,Math.min(durSec,position/1000L));
  if(durSec!=lastDurationSecond||posSec!=lastProgressSecond){
   lastDurationSecond=durSec;
   lastProgressSecond=posSec;
   if(progress.getMax()!=durSec)progress.setMax(durSec);
   if(progress.getProgress()!=posSec)progress.setProgress(posSec);
   timeBuffer.setLength(0);
   appendTime(timeBuffer,posSec);
   timeBuffer.append(" / ");
   appendTime(timeBuffer,durSec);
   if(!contentEquals(progressTime.getText(),timeBuffer)){
    String value=timeBuffer.toString();
    progressTime.setText(value);
    progress.setContentDescription("音乐播放进度 "+value);
   }
  }
 }

 private static boolean contentEquals(CharSequence cs,StringBuilder sb){
  if(cs==null||cs.length()!=sb.length())return false;
  for(int i=0,n=sb.length();i<n;i++)if(cs.charAt(i)!=sb.charAt(i))return false;
  return true;
 }

 private static void appendTime(StringBuilder out,long totalSeconds){
  long sec=Math.max(0L,totalSeconds);
  long mins=sec/60L;
  long rem=sec%60L;
  if(mins<10L)out.append('0');
  out.append(mins).append(':');
  if(rem<10L)out.append('0');
  out.append(rem);
 }

 static String time(long millis){
  StringBuilder sb=new StringBuilder(5);
  appendTime(sb,Math.max(0L,millis)/1000L);
  return sb.toString();
 }

 private void openMusic(){
  String pkg=preferred();
  if(pkg.isEmpty()&&controller!=null)pkg=controller.getPackageName();
  if(pkg.isEmpty()){ui.pickMusicApplication();return;}
  if(!MapBridge.open(activity,pkg))Toast.makeText(activity,"音乐应用无法打开，请在设置中重新选择",Toast.LENGTH_LONG).show();
 }

 private void key(int code){
  try{
   discover();
   if(permissionDenied){
    Toast.makeText(activity,"请为智UI开启通知读取权限，再播放音乐",Toast.LENGTH_LONG).show();
    activity.startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
    return;
   }
   if(controller==null){openMusic();return;}
   PlaybackState state=controller.getPlaybackState();
   long action=code==KeyEvent.KEYCODE_MEDIA_PREVIOUS?PlaybackState.ACTION_SKIP_TO_PREVIOUS:code==KeyEvent.KEYCODE_MEDIA_NEXT?PlaybackState.ACTION_SKIP_TO_NEXT:currentPlaying()?PlaybackState.ACTION_PAUSE:PlaybackState.ACTION_PLAY;
   if(state!=null&&(state.getActions()&action)!=0){
    MediaController.TransportControls control=controller.getTransportControls();
    if(action==PlaybackState.ACTION_SKIP_TO_PREVIOUS)control.skipToPrevious();
    else if(action==PlaybackState.ACTION_SKIP_TO_NEXT)control.skipToNext();
    else if(action==PlaybackState.ACTION_PAUSE)control.pause();
    else control.play();
   }else{
    long now=SystemClock.uptimeMillis();
    boolean accepted=controller.dispatchMediaButtonEvent(new KeyEvent(now,now,KeyEvent.ACTION_DOWN,code,0));
    controller.dispatchMediaButtonEvent(new KeyEvent(now,now,KeyEvent.ACTION_UP,code,0));
    if(!accepted)Toast.makeText(activity,"音乐应用暂未响应，请打开应用操作",Toast.LENGTH_SHORT).show();
   }
   if(QQ.equals(controller.getPackageName()))scheduleQqSyncFallback();
  }catch(Exception e){
   Toast.makeText(activity,"请先打开音乐应用并开始播放",Toast.LENGTH_SHORT).show();
  }
 }

 private void seekToFraction(float fraction){
  if(!running||controller==null)return;
  long duration=hasQqProgress()?qqDuration:lyricDuration;
  if(duration<=0)return;
  PlaybackState st=controller.getPlaybackState();
  if(st==null||(st.getActions()&PlaybackState.ACTION_SEEK_TO)==0)return;
  long target=Math.max(0L,Math.min(duration,Math.round(duration*Math.max(0f,Math.min(1f,fraction)))));
  try{
   controller.getTransportControls().seekTo(target);
   if(QQ.equals(controller.getPackageName()))scheduleQqSyncFallback();
  }catch(Exception ignored){}
 }

 private void onSessionsChanged(){if(running)discover();}

 /** 供主题切换时同步调色板、进度条轨道与全部动态图标缓存。 */
 void invalidateIconCache(){
  lastPlayingState=null;
  lastFavVisual=null;
  lastPlayModeVisual=-1;
  applyContextLyricStyle();
  theme.applyLyricShadow(lyric);
  progress.setProgressDrawable(theme.progressDrawable());
  lastProgressSecond=-1;
  lastDurationSecond=-1;
  updateProgress();
  applyPlayModeVisual();
  applyFavVisual();
 }

 /** 圆角封面：BitmapShader 居中裁切填满边界并按固定圆角绘制，带已回收位图与空边界防御。 */
 private static final class RoundedCover extends android.graphics.drawable.Drawable {
  private final Bitmap bitmap;
  private final BitmapShader shader;
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
  private final Matrix matrix=new Matrix();
  private final RectF rect=new RectF();
  private final float radius;

  RoundedCover(Bitmap bitmap,float radius){
   this.bitmap=bitmap;
   this.radius=radius;
   this.shader=isValidBitmap(bitmap)?new BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP):null;
   paint.setShader(shader);
  }

  @Override protected void onBoundsChange(Rect bounds){
   rect.set(bounds);
   if(shader==null||!isValidBitmap(bitmap)||bounds.isEmpty())return;
   float bw=bitmap.getWidth(),bh=bitmap.getHeight();
   float scale=Math.max(bounds.width()/bw,bounds.height()/bh);
   matrix.setScale(scale,scale);
   matrix.postTranslate(bounds.left+(bounds.width()-bw*scale)/2f,bounds.top+(bounds.height()-bh*scale)/2f);
   shader.setLocalMatrix(matrix);
  }

  @Override public void draw(Canvas canvas){
   if(shader==null||!isValidBitmap(bitmap)||rect.isEmpty())return;
   canvas.drawRoundRect(rect,radius,radius,paint);
  }
  @Override public void setAlpha(int alpha){paint.setAlpha(alpha);invalidateSelf();}
  @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
  @SuppressWarnings("deprecation")
  @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
 }
}
