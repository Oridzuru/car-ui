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
 private static final long PENDING_QQ_LYRIC_TTL_MS=5000L;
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
 private boolean qqBroadcastActive,qqExpiryHandshakeSent;
 private long lastQqBroadcastAt=-10000L,lastQqProgressAt=-10000L,qqControlSentAt=-10000L,lastQqHandshakeAt=-10000L,lastSeekSentAt=-10000L;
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

 private LyricTimeline lyrics=EMPTY_LYRICS,qqLyricParsed=EMPTY_LYRICS,lastParsedSessionTimeline=EMPTY_LYRICS,pendingQqLyricParsed=EMPTY_LYRICS;
 private String lyricPackage="",lyricTrack="",lyricTitleKey="",lyricAlbumKey="",lyricRaw="",ownedLyric="",lyricOwner="";
 private String lastParsedSessionRaw="",qqLyricRaw="",qqLyricFailedRaw="",qqLyricTrack="";
 private String pendingQqLyricTitle="",pendingQqLyricArtist="",pendingQqLyricAlbum="",pendingQqLyricRaw="";
 private long pendingQqLyricDuration,pendingQqLyricAt,lyricTrackDuration;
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
   if(ev.getActionMasked()==MotionEvent.ACTION_UP){
    int innerWidth=v.getWidth()-v.getPaddingLeft()-v.getPaddingRight();
    if(innerWidth>0){seekToFraction((ev.getX()-v.getPaddingLeft())/innerWidth);return true;}
   }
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
   requestQqProgressOnceOnExpiry();
   updateLyricLine();
   scheduleNextTick();
  }
 };
 private final Runnable qqExpireCheck=new Runnable(){
  @Override public void run(){
   if(!running)return;
   requestQqProgressOnceOnExpiry();
   updateLyricLine();
   scheduleNextTick();
  }
 };
 /** QQ 实时进度 TTL 过期后仅触发一次重握手向 QQ 校准最新进度，杜绝单曲循环/长暂停死锁且不循环轰炸。 */
 private void requestQqProgressOnceOnExpiry(){
  if(qqExpiryHandshakeSent||qqPosition<0||!qqTrack.equals(lyricTrack)||hasQqProgress())return;
  if(controller!=null&&QQ.equals(controller.getPackageName())){
   qqExpiryHandshakeSent=true;
   requestQqProgress();
  }
 }
 // 播控或切歌后仅当 1500ms 未收到当前曲目的 QQ 有效进度/状态广播时才兜底握手 1 次，避免被播放模式等无关广播误取消。
 private final Runnable qqControlFallback=new Runnable(){
  @Override public void run(){
   if(!running||lastQqProgressAt>=qqControlSentAt)return;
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
   long remaining=(qqProgressTtlMs()+50L)-Math.max(0L,SystemClock.elapsedRealtime()-qqReceived);
   handler.postDelayed(qqExpireCheck,Math.max(100L,remaining));
  }
 }

 /** 计算距下一次秒表跳变或下一句歌词切行的精确毫秒数（边界钳制 50ms~1000ms）。 */
 private long computeNextTickDelayMs(){
  long pos=playbackPosition();
  if(pos<0)return 500L;
  float speed=1f;
  if(hasQqProgress()){
   speed=qqPlaybackSpeed();
  }else if(lyricState!=null){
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
  // 注销广播期间无法监听暂停/拖动，必须失效瞬态 qqPosition/qqState 与握手去重窗口，避免 <1.2s 短切后台吞掉恢复握手；
  // 同曲目静态歌词缓存（qqLyricRaw/qqLyricParsed/qqLyricTrack）与播放模式（qqPlayMode）保留供零闪屏恢复。
  invalidateQqRealtimeProgress();
  lastQqHandshakeAt=-10000L;
  lastRenderSignature="";
  bind(null);
 }

 private void invalidateQqRealtimeProgress(){
  qqPosition=-1;
  qqTrack="";
  qqExpiryHandshakeSent=false;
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
  controller=next;
  callback=null;
  lastRenderSignature="";
  if(next!=null&&!QQ.equals(next.getPackageName())){
   clearQqSongCache(true);
   qqBroadcastActive=false;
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
     syncQqProgressWithSystemState(source,state,true);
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

 private void clearQqSongCache(boolean clearPending){
  invalidateQqRealtimeProgress();
  qqLyricRaw="";
  qqLyricFailedRaw="";
  qqLyricTrack="";
  qqLyricParsed=EMPTY_LYRICS;
  if(clearPending)clearPendingQqLyric();
  qqFavPending=false;
  handler.removeCallbacks(favRollback);
  qqFav=false;
  qqFavConfirmed=false;
  applyFavVisual();
 }

 private void clearPendingQqLyric(){
  pendingQqLyricTitle="";
  pendingQqLyricArtist="";
  pendingQqLyricAlbum="";
  pendingQqLyricRaw="";
  pendingQqLyricParsed=EMPTY_LYRICS;
  pendingQqLyricDuration=0L;
  pendingQqLyricAt=0L;
 }

 /** 同步 QQ 本地广播进度与更新的系统 PlaybackState：处理播放/暂停矛盾及 QQ 应用内拖动进度条（不发广播仅推 PlaybackState）的场景。 */
 private void syncQqProgressWithSystemState(MediaController source,PlaybackState state,boolean fromCallback){
  if(qqPosition<0||state==null||source==null)return;
  long updateTime=state.getLastPositionUpdateTime();
  boolean newer=updateTime==0L||updateTime>qqReceived;
  if(!newer)return;
  boolean qqPlaying=qqState==2||qqState==1;
  if(playing(state)!=qqPlaying){
   invalidateQqRealtimeProgress();
   if(fromCallback&&QQ.equals(source.getPackageName()))scheduleQqSyncFallback();
   return;
  }
  // QQ 音乐应用内 Seek 或单曲循环归零仅推送同播放态新 PlaybackState，偏差 >2.5s 时立即同步并触发权威广播校准。
  if(QQ.equals(source.getPackageName())&&updateTime>qqReceived&&qqTrack.equals(lyricTrack)&&qqDuration>0L&&state.getPosition()>=0L){
   long est=qqPosition+(qqState==2?(long)(Math.max(0L,updateTime-qqReceived)*playbackSpeedOf(state)):0L);
   long sysPos=Math.min(qqDuration,state.getPosition());
   boolean ignoreInitZero=sysPos==0L&&est<3000L;
   if(!ignoreInitZero&&Math.abs(sysPos-est)>2500L){
    qqPosition=sysPos;
    qqReceived=updateTime;
    qqExpiryHandshakeSent=false;
    if(fromCallback)scheduleQqSyncFallback();
   }
  }
 }

 private static String normText(CharSequence value){
  return value==null?"":value.toString().trim();
 }

 /** 从 QQ 广播的 key_artist 数组提取标准化歌手名（保留原厂顺序用于归属校验）。 */
 private static String extractQqBroadcastArtist(JSONObject data){
  if(data==null)return "";
  JSONArray arr=data.optJSONArray("key_artist");
  if(arr==null||arr.length()==0)return "";
  StringBuilder sb=new StringBuilder();
  for(int i=0;i<arr.length();i++){
   JSONObject item=arr.optJSONObject(i);
   String singer=item==null?"":item.optString("singer","").trim();
   if(singer.isEmpty())continue;
   if(sb.length()>0)sb.append('/');
   sb.append(singer);
  }
  return sb.toString();
 }

 /** 判定两段歌手文本是否冲突（兼容 QQ 广播 "&" 与系统 Metadata "/" 多歌手分隔，只要存在共同歌手即视为兼容）。 */
 private static boolean artistsConflict(String first,String second){
  if(first.isEmpty()||second.isEmpty())return false;
  if(first.equalsIgnoreCase(second))return false;
  String[] a=first.split("[/&、,]+");
  String[] b=second.split("[/&、,]+");
  for(String x:a){
   String sx=x.trim();
   if(sx.isEmpty())continue;
   for(String y:b){
    String sy=y.trim();
    if(!sy.isEmpty()&&sx.equalsIgnoreCase(sy))return false;
   }
  }
  return true;
 }

 /** 生成曲目稳定标识：QQ 音乐 3.16 的 MEDIA_ID 实为 AudioSessionId（同曲会跳变、异曲可复用），有歌名时改以标准化歌名+歌手识别曲目。 */
 private static String resolveTrackKey(boolean qqPkg,String id,String titleStr,String artistStr){
  if(qqPkg){
   if(!titleStr.isEmpty())return "qq:"+titleStr+"|"+artistStr;
   return id.isEmpty()?"name:|":"id:"+id;
  }
  if(!id.isEmpty())return "id:"+id;
  return "name:"+titleStr+"|"+artistStr;
 }

 /** 校验 QQ 广播曲目字段与当前 MediaMetadata 是否归属同一首歌（允许空歌手/空专辑及 ±2s 时长舍入，明确冲突则拒收）。 */
 private static boolean matchesQqBroadcast(MediaMetadata meta,String broadcastTitle,String broadcastArtist,String broadcastAlbum,long broadcastDuration){
  if(meta==null||broadcastTitle.isEmpty())return false;
  String metaTitle=normText(text(meta,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_DISPLAY_TITLE));
  if(metaTitle.isEmpty()||!metaTitle.equals(broadcastTitle))return false;
  String metaArtist=normText(text(meta,MediaMetadata.METADATA_KEY_ARTIST,MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
  if(artistsConflict(metaArtist,broadcastArtist))return false;
  String metaAlbum=normText(text(meta,MediaMetadata.METADATA_KEY_ALBUM));
  if(!metaAlbum.isEmpty()&&!broadcastAlbum.isEmpty()&&!metaAlbum.equals(broadcastAlbum))return false;
  long expectedDuration=meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
  if(broadcastDuration>0&&expectedDuration>0&&Math.abs(expectedDuration-broadcastDuration)>2000L)return false;
  return true;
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
  syncQqProgressWithSystemState(controller,st,false);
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
  updateLyrics(data,st);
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

 private void updateLyrics(MediaMetadata data,PlaybackState stateSnapshot){
  lyricState=stateSnapshot;
  hasLyricMetadata=controller!=null&&data!=null;
  lyricDuration=data==null?0:data.getLong(MediaMetadata.METADATA_KEY_DURATION);
  if(controller==null||data==null){updateLyricLine();return;}
  String pkg=controller.getPackageName();
  boolean qqPkg=QQ.equals(pkg);
  if(!pkg.equals(lyricPackage)){
   lyricPackage=pkg;
   lyricTrack="";
   lyricTitleKey="";
   lyricAlbumKey="";
   lyricTrackDuration=0L;
   lyricRaw="";
   ownedLyric="";
   lyricOwner="";
   lastParsedSessionRaw="";
   lastParsedSessionTimeline=EMPTY_LYRICS;
   // 首次绑定/切入 QQ 时保留 5s 窗口内早到的 pendingQqLyric，切离 QQ 则彻底清空。
   clearQqSongCache(!qqPkg);
   lyrics=EMPTY_LYRICS;
  }
  String idStr=normText(text(data,MediaMetadata.METADATA_KEY_MEDIA_ID));
  String titleStr=normText(text(data,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_DISPLAY_TITLE));
  String artistStr=normText(text(data,MediaMetadata.METADATA_KEY_ARTIST,MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
  String albumStr=normText(text(data,MediaMetadata.METADATA_KEY_ALBUM));
  String track=resolveTrackKey(qqPkg,idStr,titleStr,artistStr);
  CharSequence raw=text(data,"android.media.metadata.LYRIC");
  String next=raw==null||raw.length()>131072?"":raw.toString();
  boolean albumConflict=qqPkg&&!albumStr.isEmpty()&&!lyricAlbumKey.isEmpty()&&!albumStr.equals(lyricAlbumKey);
  boolean durationConflict=qqPkg&&lyricDuration>0L&&lyricTrackDuration>0L&&Math.abs(lyricDuration-lyricTrackDuration)>2000L;
  boolean versionConflict=albumConflict||durationConflict;
  boolean trackChanged=!track.equals(lyricTrack)||(qqPkg&&!lyricTrack.isEmpty()&&versionConflict);
  // 同曲元数据分阶段补全（无标题 ID 补全歌名，或同歌名补全/暂缺歌手）且专辑/曲长无冲突时平滑迁移标识，避免误清空已收歌词与进度。
  if(trackChanged&&!versionConflict&&qqPkg&&!lyricTrack.isEmpty()&&!track.isEmpty()){
   boolean idToTitleEnriched=lyricTrack.startsWith("id:")&&!idStr.isEmpty()&&lyricTrack.equals("id:"+idStr)&&!titleStr.isEmpty();
   boolean sameTitleArtistEnriched=!titleStr.isEmpty()&&titleStr.equals(lyricTitleKey)&&(lyricTrack.equals("qq:"+titleStr+"|")||artistStr.isEmpty());
   if(idToTitleEnriched||sameTitleArtistEnriched){
    // 若仅新元数据暂时缺歌手，保持既有完整曲目标识不降级；否则平滑迁移至更完整标识。
    String targetTrack=sameTitleArtistEnriched&&artistStr.isEmpty()?lyricTrack:track;
    String prevTrack=lyricTrack;
    lyricTrack=targetTrack;
    track=targetTrack;
    if(!titleStr.isEmpty())lyricTitleKey=titleStr;
    if(!albumStr.isEmpty())lyricAlbumKey=albumStr;
    if(lyricDuration>0L)lyricTrackDuration=lyricDuration;
    if(prevTrack.equals(lyricOwner))lyricOwner=targetTrack;
    if(prevTrack.equals(qqTrack))qqTrack=targetTrack;
    if(prevTrack.equals(qqLyricTrack))qqLyricTrack=targetTrack;
    trackChanged=false;
   }
  }
  if(trackChanged){
   lyricTrack=track;
   lyricTitleKey=titleStr;
   lyricAlbumKey=albumStr;
   lyricTrackDuration=lyricDuration;
   lyricRaw="";
   lastParsedSessionRaw="";
   lastParsedSessionTimeline=EMPTY_LYRICS;
   lyrics=EMPTY_LYRICS;
   if(!track.equals(qqTrack)||versionConflict){
    invalidateQqRealtimeProgress();
    qqFavPending=false;
    handler.removeCallbacks(favRollback);
    qqFav=false;
    qqFavConfirmed=false;
    applyFavVisual();
   }
   if(!track.equals(qqLyricTrack)||versionConflict){
    qqLyricRaw="";
    qqLyricFailedRaw="";
    qqLyricTrack="";
    qqLyricParsed=EMPTY_LYRICS;
   }
  }else{
   if(!titleStr.isEmpty())lyricTitleKey=titleStr;
   if(!albumStr.isEmpty())lyricAlbumKey=albumStr;
   if(lyricDuration>0L)lyricTrackDuration=lyricDuration;
  }
  // 认领比 MediaMetadata 早到的同曲有效 update_lyric 广播，避免切歌乱序丢词。
  if(qqPkg&&!track.isEmpty()&&!track.equals(qqLyricTrack)&&pendingQqLyricParsed.available()){
   long age=SystemClock.elapsedRealtime()-pendingQqLyricAt;
   if(age>=0L&&age<=PENDING_QQ_LYRIC_TTL_MS){
    if(matchesQqBroadcast(data,pendingQqLyricTitle,pendingQqLyricArtist,pendingQqLyricAlbum,pendingQqLyricDuration)){
     qqLyricRaw=pendingQqLyricRaw;
     qqLyricFailedRaw="";
     qqLyricTrack=track;
     qqLyricParsed=pendingQqLyricParsed;
     clearPendingQqLyric();
    }
   }else{
    clearPendingQqLyric();
   }
  }
  String sessionUsable=!next.isEmpty()&&next.equals(ownedLyric)&&!track.equals(lyricOwner)?"":next;
  // 短路复用：对有时间戳歌词与无时间戳纯文本均缓存解析结果；同一首歌已拥有有效时间轴时，后续空/无词 Metadata 刷新不得将其清空。
  if(!sessionUsable.isEmpty()){
   if(!sessionUsable.equals(lastParsedSessionRaw)){
    lastParsedSessionRaw=sessionUsable;
    lastParsedSessionTimeline=LyricTimeline.parse(sessionUsable,qqPkg);
   }
   if(lastParsedSessionTimeline.available()){
    lyricRaw=sessionUsable;
    lyrics=lastParsedSessionTimeline;
    ownedLyric=sessionUsable;
    lyricOwner=track;
   }else if(qqPkg&&track.equals(qqLyricTrack)&&qqLyricParsed.available()){
    lyricRaw=qqLyricRaw;
    lyrics=qqLyricParsed;
   }else if(!lyrics.available()){
    lyricRaw=sessionUsable;
    lyrics=EMPTY_LYRICS;
   }
  }else if(qqPkg&&track.equals(qqLyricTrack)&&qqLyricParsed.available()){
   lyricRaw=qqLyricRaw;
   lyrics=qqLyricParsed;
  }else if(!lyrics.available()&&!lyricRaw.isEmpty()){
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
  if(now-lastQqHandshakeAt<QQ_HANDSHAKE_DEDUP_MS){
   if(!hasQqProgress())scheduleQqSyncFallback();
   return;
  }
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

 private void markQqBroadcastReceived(boolean progressSynced){
  long now=SystemClock.elapsedRealtime();
  lastQqBroadcastAt=now;
  qqBroadcastActive=true;
  if(progressSynced){
   lastQqProgressAt=now;
   handler.removeCallbacks(qqControlFallback);
  }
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
     clearQqSongCache(true);
     refreshAuxVisibilityIfNeeded();
     renderIfChanged();
    }
    return;
   }

   if(!"play".equals(module))return;
   JSONObject data=command.optJSONObject("data");
   if(data==null)return;
   // 冷启首播时 update_lyric 可能早于 MediaSession 回调到达，controller 尚未绑定也先暂存 5s 供随后认领。
   if(controller==null){
    if("update_lyric".equals(method)&&data.optInt("code",0)==0){
     String earlyTitle=data.optString("key_title","").trim();
     String earlyLyric=data.optString("lyric","");
     if(!earlyTitle.isEmpty()&&earlyLyric.length()>0&&earlyLyric.length()<=131072){
      LyricTimeline parsed=LyricTimeline.parse(earlyLyric,true);
      if(parsed.available()){
       pendingQqLyricTitle=earlyTitle;
       pendingQqLyricArtist=extractQqBroadcastArtist(data);
       pendingQqLyricAlbum=data.optString("key_album","").trim();
       pendingQqLyricDuration=data.optLong("total_time",0);
       pendingQqLyricRaw=earlyLyric;
       pendingQqLyricParsed=parsed;
       pendingQqLyricAt=SystemClock.elapsedRealtime();
      }
     }
    }
    return;
   }
   if(!QQ.equals(controller.getPackageName()))return;

   // 2) 播放模式回推（update_play_mode 不含曲目与进度字段，独立校准并持久化，不取消进度兜底）。
   if("update_play_mode".equals(method)){
    markQqBroadcastReceived(false);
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

   String broadcastTitle=data.optString("key_title","").trim();
   String broadcastArtist=extractQqBroadcastArtist(data);
   String broadcastAlbum=data.optString("key_album","").trim();
   long position=data.optLong("curr_time",-1),duration=data.optLong("total_time",0);
   MediaMetadata meta=controller.getMetadata();
   if(!matchesQqBroadcast(meta,broadcastTitle,broadcastArtist,broadcastAlbum,duration)){
    // 切歌时 update_lyric 广播可能早于系统 MediaMetadata 到达，暂存有效歌词供紧随其后的元数据认领。
    if("update_lyric".equals(method)&&!broadcastTitle.isEmpty()){
     String earlyLyric=data.optString("lyric","");
     if(earlyLyric.length()>0&&earlyLyric.length()<=131072){
      LyricTimeline parsed=LyricTimeline.parse(earlyLyric,true);
      if(parsed.available()){
       pendingQqLyricTitle=broadcastTitle;
       pendingQqLyricArtist=broadcastArtist;
       pendingQqLyricAlbum=broadcastAlbum;
       pendingQqLyricDuration=duration;
       pendingQqLyricRaw=earlyLyric;
       pendingQqLyricParsed=parsed;
       pendingQqLyricAt=SystemClock.elapsedRealtime();
      }
     }
    }
    return;
   }

   PlaybackState st=controller.getPlaybackState();
   // 先同步当前曲目轨迹，确保广播状态与歌词严格绑定到当前曲目。
   updateLyrics(meta,st);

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
     // 有效歌词缓存与无时间戳失败去重彻底分离，无效广播绝不覆写已有的有效时间轴。
     if(lyricTrack.equals(qqLyricTrack)&&broadcastLyric.equals(qqLyricRaw)&&qqLyricParsed.available()){
      // 同曲同有效歌词已缓存，直接跳过。
     }else if(broadcastLyric.equals(qqLyricFailedRaw)){
      // 同曲已知无时间戳文本，直接跳过。
     }else{
      LyricTimeline parsed=LyricTimeline.parse(broadcastLyric,true);
      if(parsed.available()){
       qqLyricRaw=broadcastLyric;
       qqLyricFailedRaw="";
       qqLyricTrack=lyricTrack;
       qqLyricParsed=parsed;
       lyricAccepted=true;
      }else{
       qqLyricFailedRaw=broadcastLyric;
      }
     }
    }
   }

   boolean progressAccepted=false;
   boolean inSeekGuard=!"update_state".equals(method)&&SystemClock.elapsedRealtime()-lastSeekSentAt<QQ_SYNC_FALLBACK_MS;
   if(!inSeekGuard&&position>=0&&duration>0&&duration<=86400000L&&position<=duration){
    int state="update_state".equals(method)?data.optInt("state",-1):qqTrack.equals(lyricTrack)&&qqPosition>=0?qqState:playing(st)?2:3;
    if(state>=0&&state<=4){
     qqPosition=position;
     qqDuration=duration;
     qqReceived=SystemClock.elapsedRealtime();
     qqState=state;
     qqTrack=lyricTrack;
     qqExpiryHandshakeSent=false;
     progressAccepted=true;
    }
   }
   markQqBroadcastReceived(progressAccepted);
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
  if(!qqBroadcastActive)scheduleQqSyncFallback();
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

 /** 播放态同曲按剩余曲长维持本地线性推算，防止无周期广播满 60 秒后断流；非播放态保持 60 秒安全过期并触发重握手校准。 */
 private long qqProgressTtlMs(){
  if(qqState==2&&qqDuration>0L){
   long remain=Math.max(0L,qqDuration-Math.max(0L,qqPosition));
   return Math.max(QQ_PROGRESS_TTL_MS,remain+15000L);
  }
  return QQ_PROGRESS_TTL_MS;
 }
 private static float playbackSpeedOf(PlaybackState state){
  if(state!=null){
   float s=state.getPlaybackSpeed();
   if(!Float.isNaN(s)&&!Float.isInfinite(s)&&s>=0.25f&&s<=4f)return s;
  }
  return 1f;
 }
 private float qqPlaybackSpeed(){return playbackSpeedOf(lyricState);}
 private boolean hasQqProgress(){
  return controller!=null&&QQ.equals(controller.getPackageName())&&qqPosition>=0&&qqTrack.equals(lyricTrack)&&SystemClock.elapsedRealtime()-qqReceived<qqProgressTtlMs();
 }
 private boolean currentPlaying(){
  return hasQqProgress()?qqState==2||qqState==1:playing(controller==null?null:controller.getPlaybackState());
 }
 private long playbackPosition(){
  if(controller==null||!hasLyricMetadata)return -1;
  if(hasQqProgress()){
   long elapsed=qqState==2?(long)(Math.max(0L,SystemClock.elapsedRealtime()-qqReceived)*qqPlaybackSpeed()):0L;
   return Math.min(qqDuration,qqPosition+elapsed);
  }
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
   if(QQ.equals(controller.getPackageName())){
    lastSeekSentAt=SystemClock.elapsedRealtime();
    if(hasQqProgress()){
     // 乐观更新本地进度基准，消除新广播到达前的进度条与歌词闪回旧位置。
     qqPosition=target;
     qqReceived=lastSeekSentAt;
     updateLyricLine();
     scheduleNextTick();
    }
    scheduleQqSyncFallback();
   }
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
