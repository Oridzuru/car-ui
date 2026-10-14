package com.xy.launcher.mode2;
import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.media.*;
import android.media.session.*;
import android.media.session.MediaController;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
/** Displays actual active-session metadata. It never invents a track or playback state. */
final class MediaCard extends LinearLayout {
 private final Activity activity;private final Handler handler=new Handler(Looper.getMainLooper());
 private final TextView title,artist,lyric,lyricPrevious,lyricNext,play,placeholder,open;private final ImageView art;private final FrameLayout album;private final LinearLayout controls,metadata,lyricArea;
 private final ModernDesktop ui;
 private LyricTimeline lyrics=LyricTimeline.parse(null,true);private String lyricPackage="",lyricTrack="",lyricRaw="",ownedLyric="",lyricOwner="";private PlaybackState lyricState;private boolean hasLyricMetadata;
 private MediaController controller;private MediaController.Callback callback;private boolean running,permissionDenied;
 MediaCard(Activity activity,ModernDesktop ui){
  super(activity);this.activity=activity;this.ui=ui;setOrientation(VERTICAL);setPadding(ui.dp(10),ui.dp(6),ui.dp(10),ui.dp(6));
  metadata=new LinearLayout(activity);metadata.setGravity(Gravity.CENTER_VERTICAL);
  album=new FrameLayout(activity);album.setTag("glass-cover");album.setBackground(ui.panel(0x18365b82,10));album.setClipToOutline(true);
  art=new ImageView(activity);art.setScaleType(ImageView.ScaleType.CENTER_CROP);album.addView(art,new FrameLayout.LayoutParams(-1,-1));
  placeholder=ui.text("♫",22,false);placeholder.setGravity(Gravity.CENTER);placeholder.setTag("muted");album.addView(placeholder,new FrameLayout.LayoutParams(-1,-1));
  LinearLayout.LayoutParams cover=new LinearLayout.LayoutParams(ui.dp(54),ui.dp(54));cover.rightMargin=ui.dp(10);metadata.addView(album,cover);
  LinearLayout names=new LinearLayout(activity);names.setOrientation(VERTICAL);names.setGravity(Gravity.CENTER_VERTICAL);
  title=ui.text("暂无播放内容",15,true);title.setMaxLines(1);names.addView(title,new LinearLayout.LayoutParams(-1,ui.dp(24)));
  artist=ui.text("播放后显示歌曲信息",11,false);artist.setMaxLines(1);artist.setTag("muted");names.addView(artist,new LinearLayout.LayoutParams(-1,ui.dp(20)));
  metadata.addView(names,new LinearLayout.LayoutParams(0,-1,1));addView(metadata,new LinearLayout.LayoutParams(-1,ui.dp(56)));
  // Lyrics own the full card width; album art only occupies the information header.
  lyricArea=new LinearLayout(activity);lyricArea.setOrientation(VERTICAL);lyricArea.setGravity(Gravity.CENTER_VERTICAL);
  lyricPrevious=lyricView(15,false);lyricPrevious.setAlpha(0.58f);lyricArea.addView(lyricPrevious,new LinearLayout.LayoutParams(-1,-2));
  lyric=lyricView(18,true);lyric.setTag("lyric-current");lyric.setSingleLine(false);lyric.setMaxLines(2);lyricArea.addView(lyric,new LinearLayout.LayoutParams(-1,-2));
  lyricNext=lyricView(15,false);lyricNext.setAlpha(0.58f);lyricArea.addView(lyricNext,new LinearLayout.LayoutParams(-1,-2));addView(lyricArea,new LinearLayout.LayoutParams(-1,0,1));
  controls=new LinearLayout(activity);controls.setGravity(Gravity.CENTER);controls.setPadding(0,ui.dp(2),0,ui.dp(2));
  controls.addView(ui.transportButton("上一首","previous",()->key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)),ui.actionParams(44));
  play=ui.transportButton("播放","play",()->key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));controls.addView(play,ui.actionParams(44));
  controls.addView(ui.transportButton("下一首","next",()->key(KeyEvent.KEYCODE_MEDIA_NEXT)),ui.actionParams(44));addView(controls);
  open=ui.iconButton("选择音乐","music",this::openMusic);open.setOnLongClickListener(v->{ui.pickMusicApplication();return true;});metadata.setOnClickListener(v->openMusic());addView(open,new LinearLayout.LayoutParams(-1,ui.dp(40)));
 }
 @Override protected void onMeasure(int w,int h){
  int height=View.MeasureSpec.getSize(h);boolean compact=height<ui.dp(84),controlsOnly=height<ui.dp(70),fullHeader=height>=ui.dp(200);
  metadata.setVisibility(controlsOnly?GONE:VISIBLE);lyricArea.setVisibility(controlsOnly?GONE:VISIBLE);setGravity(controlsOnly?Gravity.CENTER_VERTICAL:Gravity.TOP);setPadding(ui.dp(10),ui.dp(compact?2:6),ui.dp(10),ui.dp(compact?2:6));
  title.setTextSize(compact?13:15);title.getLayoutParams().height=ui.dp(compact?22:24);metadata.getLayoutParams().height=ui.dp(fullHeader?56:compact?22:24);
  album.setVisibility(fullHeader?VISIBLE:GONE);artist.setVisibility(fullHeader?VISIBLE:GONE);
  int buttonHeight=ui.dp(compact?40:44);for(int i=0;i<controls.getChildCount();i++)controls.getChildAt(i).getLayoutParams().height=buttonHeight;
  boolean showOpen=!controlsOnly&&height>=ui.dp(lyric.getText().length()>0?184:130);open.setVisibility(showOpen?VISIBLE:GONE);
  int available=height-getPaddingTop()-getPaddingBottom()-(controlsOnly?0:metadata.getLayoutParams().height)-buttonHeight-controls.getPaddingTop()-controls.getPaddingBottom()-(showOpen?open.getLayoutParams().height:0);
  int currentLine=linePixels(lyric),contextLine=linePixels(lyricPrevious);boolean showLyric=!controlsOnly&&lyric.getText().length()>0&&height>=ui.dp(110)&&available>=currentLine;
  boolean context=showLyric&&height>=ui.dp(220)&&available>=currentLine+contextLine*2;
  lyric.setMaxLines(showLyric&&available>=currentLine*2+(context?contextLine*2:0)?2:1);lyric.setVisibility(showLyric?VISIBLE:GONE);lyricPrevious.setVisibility(context?VISIBLE:GONE);lyricNext.setVisibility(context?VISIBLE:GONE);super.onMeasure(w,h);
 }
 private int linePixels(TextView text){return (int)Math.ceil(text.getPaint().getFontSpacing())+text.getCompoundPaddingTop()+text.getCompoundPaddingBottom();}
 private TextView lyricView(int size,boolean bold){TextView view=ui.text("",size,bold);view.setSingleLine(false);view.setMaxLines(1);view.setGravity(Gravity.CENTER);view.setPadding(0,ui.dp(1),0,ui.dp(1));view.setEllipsize(android.text.TextUtils.TruncateAt.END);view.setTag("muted");view.setVisibility(GONE);return view;}
 static void defaultMusic(Activity activity){SharedPreferences pref=activity.getSharedPreferences("launcher_prefs",0);String selected=pref.getString("music_app_package","");if(selected!=null&&!selected.isEmpty())return;try{activity.getPackageManager().getPackageInfo("com.tencent.qqmusiccar",0);pref.edit().putString("music_app_package","com.tencent.qqmusiccar").apply();}catch(android.content.pm.PackageManager.NameNotFoundException ignored){}}
 private final Runnable poll=new Runnable(){public void run(){if(!running)return;discover();handler.postDelayed(this,2500);}};
 private final Runnable lyricTick=new Runnable(){public void run(){if(!running)return;updateLyricLine();handler.postDelayed(this,250);}};
 void start(){if(running)return;running=true;discover();handler.postDelayed(poll,2500);handler.postDelayed(lyricTick,250);}
 void stop(){running=false;handler.removeCallbacksAndMessages(null);bind(null);}
 private String preferred(){defaultMusic(activity);String pkg=activity.getSharedPreferences("launcher_prefs",0).getString("music_app_package","");return pkg==null?"":pkg;}
 private static int rank(MediaController item){PlaybackState state=item.getPlaybackState();if(state==null)return 0;int value=state.getState();return value==PlaybackState.STATE_PLAYING||value==PlaybackState.STATE_BUFFERING||value==PlaybackState.STATE_CONNECTING?3:value==PlaybackState.STATE_PAUSED?2:1;}
 private void discover(){
  try{
   MediaSessionManager manager=(MediaSessionManager)activity.getSystemService(Context.MEDIA_SESSION_SERVICE);
   List<MediaController> all=manager.getActiveSessions(new ComponentName(activity.getPackageName(),"com.xy.launcher.MusicNotificationListener"));
   MediaController selected=null;String preferred=preferred();permissionDenied=false;
   for(MediaController item:all){
    if(!preferred.isEmpty()&&!preferred.equals(item.getPackageName()))continue;
    if(selected==null||rank(item)>rank(selected)||rank(item)==rank(selected)&&controller!=null&&controller.getSessionToken().equals(item.getSessionToken()))selected=item;
   }
   bind(selected);
  }catch(SecurityException denied){permissionDenied=true;bind(null);}
  catch(Exception ignored){bind(null);}
 }
 private void bind(MediaController next){
  if(controller!=null&&next!=null&&controller.getSessionToken().equals(next.getSessionToken())){render();return;}
  if(controller!=null&&callback!=null)try{controller.unregisterCallback(callback);}catch(Exception ignored){}
  controller=next;callback=null;
  if(next!=null){final MediaController source=next;callback=new MediaController.Callback(){
   @Override public void onMetadataChanged(MediaMetadata data){if(controller==source)render();}
   @Override public void onPlaybackStateChanged(PlaybackState state){if(controller==source)render();}
   @Override public void onSessionDestroyed(){if(controller==source)bind(null);}
  };try{next.registerCallback(callback,handler);}catch(Exception gone){controller=null;callback=null;}}
  render();
 }
 private static CharSequence text(MediaMetadata data,String... keys){if(data!=null)for(String key:keys){CharSequence value=data.getText(key);if(value!=null&&value.toString().trim().length()>0)return value;}return null;}
 private static boolean playing(PlaybackState state){return state!=null&&(state.getState()==PlaybackState.STATE_PLAYING||state.getState()==PlaybackState.STATE_BUFFERING||state.getState()==PlaybackState.STATE_CONNECTING);}
 private void render(){
  MediaMetadata data=controller==null?null:controller.getMetadata();
  CharSequence name=text(data,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_DISPLAY_TITLE),by=text(data,MediaMetadata.METADATA_KEY_ARTIST,MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
  title.setText(name==null?"暂无播放内容":name);setContentDescription(title.getText());artist.setText(permissionDenied?"请开启通知读取权限":by!=null?by:controller!=null?"正在连接音乐信息":preferred().isEmpty()?"选择音乐应用，开始播放":"打开所选音乐应用并播放");
  Bitmap cover=data==null?null:data.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);if(cover==null&&data!=null)cover=data.getBitmap(MediaMetadata.METADATA_KEY_ART);if(cover==null&&data!=null)cover=data.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
  art.setImageBitmap(cover);placeholder.setVisibility(cover==null?VISIBLE:GONE);boolean active=playing(controller==null?null:controller.getPlaybackState());play.setContentDescription(active?"暂停":"播放");play.setTag(0x7f7e0001,active?"pause":"play");play.setCompoundDrawables(null,DesktopIcon.create(activity,active?"pause":"play",ui.dp(18),title.getCurrentTextColor()),null,null);
  updateLyrics(data);
  open.setText(preferred().isEmpty()&&controller==null?"选择音乐":"打开音乐");open.setContentDescription(open.getText()+"，长按更换音乐应用");
 }
 private void updateLyrics(MediaMetadata data){
  lyricState=controller==null?null:controller.getPlaybackState();hasLyricMetadata=controller!=null&&data!=null;
  // Retain payload ownership across hide/resume/session loss; updateLyricLine clears the view.
  if(controller==null||data==null){updateLyricLine();return;}
  String pkg=controller.getPackageName();
  if(!pkg.equals(lyricPackage)){lyricPackage=pkg;lyricTrack="";lyricRaw="";ownedLyric="";lyricOwner="";lyrics=LyricTimeline.parse(null,true);}
  CharSequence id=text(data,MediaMetadata.METADATA_KEY_MEDIA_ID);
  String track=id!=null?"id:"+id:"name:"+text(data,MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_DISPLAY_TITLE)+"|"+text(data,MediaMetadata.METADATA_KEY_ARTIST);
  CharSequence raw=text(data,"android.media.metadata.LYRIC");String next=raw==null||raw.length()>131072?"":raw.toString();
  if(!track.equals(lyricTrack)){lyricTrack=track;lyricRaw="";lyrics=LyricTimeline.parse(null,true);}
  // Keep the last payload's owner through hide/resume and rapid skips. Returning to
  // its own song can reuse it, but a new song must not inherit its predecessor's text.
  String usable=!next.isEmpty()&&next.equals(ownedLyric)&&!track.equals(lyricOwner)?"":next;
  if(!usable.equals(lyricRaw)){lyricRaw=usable;lyrics=LyricTimeline.parse(usable,"com.tencent.qqmusiccar".equals(pkg));}
  if(!usable.isEmpty()){ownedLyric=usable;lyricOwner=track;}
  updateLyricLine();
 }
 private void updateLyricLine(){
  String line="",previous="",next="";
  if(controller!=null&&hasLyricMetadata&&!lyricTrack.isEmpty()){
   if(!lyrics.available())line="暂无同步歌词";
   else if(lyricState==null||lyricState.getPosition()<0)line="等待播放进度";
   else{long position=lyricState.getPosition();if(lyricState.getState()==PlaybackState.STATE_PLAYING){long delta=Math.max(0,SystemClock.elapsedRealtime()-lyricState.getLastPositionUpdateTime());float speed=lyricState.getPlaybackSpeed();if(!Float.isNaN(speed)&&!Float.isInfinite(speed))position+=(long)(delta*speed);}
    int index=lyrics.indexAt(Math.max(0,position));line=lyrics.at(index);previous=lyrics.at(index-1);next=lyrics.at(index+1);if(line.isEmpty())line="♪";
   }
  }
  if(!previous.contentEquals(lyricPrevious.getText()))lyricPrevious.setText(previous);if(!next.contentEquals(lyricNext.getText()))lyricNext.setText(next);
  if(!line.contentEquals(lyric.getText())){lyric.animate().cancel();lyric.setTranslationY(0);lyric.setAlpha(1);lyric.setText(line);lyric.setContentDescription(line);if(running&&isAttachedToWindow()&&!line.isEmpty()){lyric.setTranslationY(ui.dp(4));lyric.setAlpha(0.68f);lyric.animate().translationY(0).alpha(1).setDuration(220).start();}requestLayout();}
 }
 private void openMusic(){
  String pkg=preferred();if(pkg.isEmpty()&&controller!=null)pkg=controller.getPackageName();
  if(pkg.isEmpty()){ui.pickMusicApplication();return;}
  if(!MapBridge.open(activity,pkg))Toast.makeText(activity,"音乐应用无法打开，请在第二桌面设置中重新选择",Toast.LENGTH_LONG).show();
 }
 private void key(int code){
  try{
   discover(); // Preference/session may have changed since the last poll; never target a stale player.
   if(permissionDenied){Toast.makeText(activity,"请为智UI开启通知读取权限，再播放音乐",Toast.LENGTH_LONG).show();activity.startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));return;}
   if(controller==null){openMusic();return;}
   PlaybackState state=controller.getPlaybackState();long action=code==KeyEvent.KEYCODE_MEDIA_PREVIOUS?PlaybackState.ACTION_SKIP_TO_PREVIOUS:code==KeyEvent.KEYCODE_MEDIA_NEXT?PlaybackState.ACTION_SKIP_TO_NEXT:playing(state)?PlaybackState.ACTION_PAUSE:PlaybackState.ACTION_PLAY;
   if(state!=null&&(state.getActions()&action)!=0){
    MediaController.TransportControls control=controller.getTransportControls();if(action==PlaybackState.ACTION_SKIP_TO_PREVIOUS)control.skipToPrevious();else if(action==PlaybackState.ACTION_SKIP_TO_NEXT)control.skipToNext();else if(action==PlaybackState.ACTION_PAUSE)control.pause();else control.play();
   }else{
    // Some car clients implement media buttons only. Dispatch to this session, never AudioManager globally.
    long now=SystemClock.uptimeMillis();boolean accepted=controller.dispatchMediaButtonEvent(new KeyEvent(now,now,KeyEvent.ACTION_DOWN,code,0));controller.dispatchMediaButtonEvent(new KeyEvent(now,now,KeyEvent.ACTION_UP,code,0));
    if(!accepted)Toast.makeText(activity,"音乐应用暂未响应，请打开应用操作",Toast.LENGTH_SHORT).show();
   }
  }catch(Exception e){Toast.makeText(activity,"请先打开音乐应用并开始播放",Toast.LENGTH_SHORT).show();}
 }
}
