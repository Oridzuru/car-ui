package com.xy.launcher.mode2;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import java.lang.reflect.*;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;

@SuppressWarnings({"deprecation","unchecked"})
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=29)
@LooperMode(LooperMode.Mode.PAUSED)
public class DesktopTest {
 ActivityController<Activity> lifecycle;Activity activity;
 @Before public void setup(){o.na.result="Status: ok";o.na.failure=null;o.na.commands.clear();lifecycle=Robolectric.buildActivity(Activity.class).setup();activity=lifecycle.get();activity.getSharedPreferences("launcher_prefs",0).edit().clear().commit();activity.getSharedPreferences("mode2_prefs",0).edit().clear().commit();activity.getSharedPreferences("pip_manager_prefs",0).edit().clear().commit();com.xy.launcher.ipc.CoreServiceClient.requests.clear();com.xy.launcher.ipc.CoreServiceClient.parameters.clear();com.xy.launcher.ipc.CoreServiceClient.commands.clear();com.xy.launcher.ipc.CoreServiceClient.direct.clear();com.xy.launcher.ipc.CoreServiceClient.connected=true;com.xy.launcher.ipc.CoreServiceClient.rejectDirectOnce=false;com.xy.launcher.ipc.CoreServiceClient.asyncRejectDirectOnce=false;com.xy.launcher.ipc.CoreServiceClient.listeners.clear();}
 @After public void cleanup(){ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();}
 private TextView find(View view,String label){if(view instanceof TextView&&label.contentEquals(((TextView)view).getText()))return (TextView)view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=group.getChildCount()-1;i>=0;i--){View child=group.getChildAt(i);if(child.getVisibility()!=View.VISIBLE)continue;TextView got=find(child,label);if(got!=null)return got;}}return null;}
 private TextView button(String label){TextView view=find(activity.findViewById(android.R.id.content),label);assertNotNull("button: "+label,view);return view;}
 private void chooseModern(){button("桌面模式").performClick();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();dialog.getListView().performItemClick(null,1,1);}
 private android.media.session.MediaController musicSession(String pkg,int state) {
  android.media.session.MediaSession session=new android.media.session.MediaSession(activity,"test-"+pkg);
  android.media.session.MediaController c=new android.media.session.MediaController(activity,session.getSessionToken());
  Shadows.shadowOf(c).setPackageName(pkg);Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(state,0,1).setActions(android.media.session.PlaybackState.ACTION_PLAY|android.media.session.PlaybackState.ACTION_PAUSE|android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT|android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS).build());
  Shadows.shadowOf((android.media.session.MediaSessionManager)activity.getSystemService(Context.MEDIA_SESSION_SERVICE)).addController(c);return c;
 }
 private MediaCard musicCard() throws Exception {ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();return (MediaCard)field(desktop(),"media");}
 private void mediaCall(MediaCard card,String method) throws Exception {Method m=MediaCard.class.getDeclaredMethod(method);m.setAccessible(true);m.invoke(card);}
 private void mediaKey(MediaCard card,int code) throws Exception {Method m=MediaCard.class.getDeclaredMethod("key",int.class);m.setAccessible(true);m.invoke(card,code);}
 @Test public void lyricContextTracksSeekAndClearsWhenSessionStops() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",2);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString("android.media.metadata.LYRIC","[00:00.000]上一行\n[00:01.000]当前行\n[00:02.000]下一行").build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,1000,0).build());MediaCard card=musicCard();
  assertEquals("上一行",((TextView)field(card,"lyricPrevious")).getText().toString());assertEquals("当前行",((TextView)field(card,"lyric")).getText().toString());assertEquals("下一行",((TextView)field(card,"lyricNext")).getText().toString());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,0,0).build());mediaCall(card,"render");assertEquals("",((TextView)field(card,"lyricPrevious")).getText().toString());assertEquals("当前行",((TextView)field(card,"lyricNext")).getText().toString());
  card.stop();assertEquals("",((TextView)field(card,"lyricPrevious")).getText().toString());assertEquals("",((TextView)field(card,"lyricNext")).getText().toString());
 }
 @Test public void installedQqIsDefaultAndExplicitChoiceSurvivesRestart() throws Exception {
  PackageInfo pkg=new PackageInfo();pkg.packageName="com.tencent.qqmusiccar";pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);
  musicSession("other.player",3);android.media.session.MediaController qq=musicSession(pkg.packageName,2);MediaCard card=musicCard();assertSame(qq,field(card,"controller"));assertEquals(pkg.packageName,activity.getSharedPreferences("launcher_prefs",0).getString("music_app_package",""));
  activity.getSharedPreferences("launcher_prefs",0).edit().putString("music_app_package","other.player").commit();card.stop();card.start();assertEquals("other.player",((android.media.session.MediaController)field(card,"controller")).getPackageName());
 }
 @Test public void selectedQqCarNeverBindsOrControlsAnotherPlayer() throws Exception {
  activity.getSharedPreferences("launcher_prefs",0).edit().putString("music_app_package","com.tencent.qqmusiccar").commit();
  android.media.session.MediaController other=musicSession("other.player",3);MediaCard card=musicCard();assertNull("selected QQ car is absent; do not bind other player",field(card,"controller"));
  mediaKey(card,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);assertEquals(0,Shadows.shadowOf(other.getTransportControls()).getLastPerformedAction());
  assertTrue("no global media keys",Shadows.shadowOf((android.media.AudioManager)activity.getSystemService(Context.AUDIO_SERVICE)).getDispatchedMediaKeyEvents().isEmpty());
 }
 @Test public void preferredQqSessionSelectsPlayingOverStalePausedSession() throws Exception {
  activity.getSharedPreferences("launcher_prefs",0).edit().putString("music_app_package","com.tencent.qqmusiccar").commit();musicSession("com.tencent.qqmusiccar",2);
  android.media.session.MediaController playing=musicSession("com.tencent.qqmusiccar",3);musicSession("other.player",3);assertSame(playing,field(musicCard(),"controller"));
 }
 @Test public void musicMetadataSupportsDisplayFieldsAndRefreshWithoutCallback() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);android.graphics.Bitmap cover=android.graphics.Bitmap.createBitmap(2,2,android.graphics.Bitmap.Config.ARGB_8888);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE,"车机歌曲").putString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,"歌手").putBitmap(android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON,cover).build());
  MediaCard card=musicCard();assertEquals("车机歌曲",((TextView)field(card,"title")).getText().toString());assertEquals("歌手",((TextView)field(card,"artist")).getText().toString());assertEquals(View.GONE,((View)field(card,"placeholder")).getVisibility());
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"下一首歌曲").putString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST,"专辑歌手").build());mediaCall(card,"discover");assertEquals("下一首歌曲",((TextView)field(card,"title")).getText().toString());assertEquals("专辑歌手",((TextView)field(card,"artist")).getText().toString());assertEquals(View.VISIBLE,((View)field(card,"placeholder")).getVisibility());
 }
 @Test public void staleMusicSessionCallbackCannotClearNewSession() throws Exception {
  android.media.session.MediaController old=musicSession("old.player",3);MediaCard card=musicCard();android.media.session.MediaController.Callback callback=Shadows.shadowOf(old).getCallbacks().get(0);
  activity.getSharedPreferences("launcher_prefs",0).edit().putString("music_app_package","com.tencent.qqmusiccar").commit();android.media.session.MediaController next=musicSession("com.tencent.qqmusiccar",3);mediaCall(card,"discover");callback.onSessionDestroyed();assertSame(next,field(card,"controller"));assertTrue(Shadows.shadowOf(old).getCallbacks().isEmpty());
  card.stop();assertTrue(Shadows.shadowOf(next).getCallbacks().isEmpty());callback.onMetadataChanged(null);assertNull(field(card,"controller"));
 }
 @Test public void mediaControlRechecksPreferenceBeforeSending() throws Exception {
  android.media.session.MediaController old=musicSession("old.player",3);MediaCard card=musicCard();activity.getSharedPreferences("launcher_prefs",0).edit().putString("music_app_package","com.tencent.qqmusiccar").commit();android.media.session.MediaController qq=musicSession("com.tencent.qqmusiccar",3);
  mediaKey(card,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);assertEquals(android.media.session.PlaybackState.ACTION_PAUSE,Shadows.shadowOf(qq.getTransportControls()).getLastPerformedAction());assertEquals(0,Shadows.shadowOf(old.getTransportControls()).getLastPerformedAction());
  mediaKey(card,KeyEvent.KEYCODE_MEDIA_NEXT);assertEquals(android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT,Shadows.shadowOf(qq.getTransportControls()).getLastPerformedAction());
  mediaKey(card,KeyEvent.KEYCODE_MEDIA_PREVIOUS);assertEquals(android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS,Shadows.shadowOf(qq.getTransportControls()).getLastPerformedAction());
  Shadows.shadowOf(qq).executeOnPlaybackStateChanged(new android.media.session.PlaybackState.Builder().setState(2,0,0).setActions(android.media.session.PlaybackState.ACTION_PLAY).build());mediaKey(card,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);assertEquals(android.media.session.PlaybackState.ACTION_PLAY,Shadows.shadowOf(qq.getTransportControls()).getLastPerformedAction());
 }
 @Test public void noMusicSessionDoesNotDispatchGlobalKeys() throws Exception {
  MediaCard card=musicCard();mediaKey(card,KeyEvent.KEYCODE_MEDIA_NEXT);assertTrue(Shadows.shadowOf((android.media.AudioManager)activity.getSystemService(Context.AUDIO_SERVICE)).getDispatchedMediaKeyEvents().isEmpty());
 }
 @Test public void qqLyricTimestampUsesJavaMillisecondsAndTracksPauseSeekSpeed() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"测试曲").putString("android.media.metadata.LYRIC","[00:00.05]第一行\r\n[00:01.50]第二行\r\n[00:03.500]第三行").build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,1050,0,SystemClock.elapsedRealtime()).build());MediaCard card=musicCard();assertEquals("第二行",((TextView)field(card,"lyric")).getText().toString());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(3,1000,2,SystemClock.elapsedRealtime()-1300).build());mediaCall(card,"render");assertEquals("第三行",((TextView)field(card,"lyric")).getText().toString());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,5,0,SystemClock.elapsedRealtime()-10000).build());mediaCall(card,"render");assertEquals("第一行",((TextView)field(card,"lyric")).getText().toString());
 }
 @Test public void switchingSongsRejectsReusedOldLyricsAndClearsOnSessionLoss() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",2);String lrc="[00:00.000]旧歌歌词";
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"one").putString("android.media.metadata.LYRIC",lrc).build());MediaCard card=musicCard();assertEquals("旧歌歌词",((TextView)field(card,"lyric")).getText().toString());
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"two").putString("android.media.metadata.LYRIC",lrc).build());mediaCall(card,"render");assertFalse(((TextView)field(card,"lyric")).getText().toString().contains("旧歌"));
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"three").putString("android.media.metadata.LYRIC",lrc).build());mediaCall(card,"render");assertFalse("rapid skip must retain rejection of previous payload",((TextView)field(card,"lyric")).getText().toString().contains("旧歌"));
  card.stop();card.start();assertFalse("hide/resume must not revive rejected lyrics",((TextView)field(card,"lyric")).getText().toString().contains("旧歌"));
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"three").putString("android.media.metadata.LYRIC","[00:00.000]新歌歌词").build());mediaCall(card,"render");assertEquals("新歌歌词",((TextView)field(card,"lyric")).getText().toString());card.stop();assertEquals("",((TextView)field(card,"lyric")).getText().toString());
 }
 @Test public void returnToOriginalSongRestoresItsOwnPreviouslyBlockedLyrics() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",2);MediaCard card=musicCard();
  for(String id:new String[]{"A","B","C","A"}){Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,id).putString("android.media.metadata.LYRIC","[00:00.000]A的歌词").build());mediaCall(card,"render");assertEquals(id.equals("A"),((TextView)field(card,"lyric")).getText().toString().equals("A的歌词"));}
 }
 @Test public void stableSongIdKeepsLyricsWhenArtistAndTitleAreEnriched() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",2);android.media.MediaMetadata.Builder data=new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"one").putString("android.media.metadata.LYRIC","[00:00.000]本首歌词");Shadows.shadowOf(c).setMetadata(data.build());MediaCard card=musicCard();
  Shadows.shadowOf(c).setMetadata(data.putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"补全歌名").putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"补全歌手").build());mediaCall(card,"render");assertEquals("本首歌词",((TextView)field(card,"lyric")).getText().toString());
 }
 @org.robolectric.annotation.Implements(android.media.session.MediaController.class)
 public static class SessionButtons extends org.robolectric.shadows.ShadowMediaController {
  final java.util.List<KeyEvent> events=new java.util.ArrayList<>();
  @org.robolectric.annotation.Implementation protected boolean dispatchMediaButtonEvent(KeyEvent event){events.add(event);return true;}
 }
 @Test @Config(shadows=SessionButtons.class) public void unsupportedTransportFallsBackToSelectedSessionWithCompleteKeyPair() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(3,0,1).setActions(0).build());MediaCard card=musicCard();mediaKey(card,KeyEvent.KEYCODE_MEDIA_NEXT);
  SessionButtons shadow=org.robolectric.shadow.api.Shadow.extract(c);assertEquals(2,shadow.events.size());assertEquals(KeyEvent.ACTION_DOWN,shadow.events.get(0).getAction());assertEquals(KeyEvent.ACTION_UP,shadow.events.get(1).getAction());assertEquals(KeyEvent.KEYCODE_MEDIA_NEXT,shadow.events.get(1).getKeyCode());assertEquals(shadow.events.get(0).getDownTime(),shadow.events.get(1).getDownTime());assertTrue(Shadows.shadowOf((android.media.AudioManager)activity.getSystemService(Context.AUDIO_SERVICE)).getDispatchedMediaKeyEvents().isEmpty());
 }
 @Test public void vehicleWakeReceiverUsesExplicitExportOnNewAndroidAndKeepsLegacyPath() {
  final int[] calls={0,0};final int[] flags={-1};
  android.content.Context recording=new android.content.ContextWrapper(activity){
   @Override public Intent registerReceiver(BroadcastReceiver receiver,IntentFilter filter){calls[0]++;if(Build.VERSION.SDK_INT>=34)throw new SecurityException("Export flag required");return null;}
   @Override public Intent registerReceiver(BroadcastReceiver receiver,IntentFilter filter,int mode){calls[1]++;flags[0]=mode;assertTrue(filter.hasAction("com.byd.action.IGNITION_ON"));return null;}
  };
  IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_ON);filter.addAction("com.byd.action.IGNITION_ON");BroadcastReceiver receiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){}};int saved=Build.VERSION.SDK_INT;
  try{for(int sdk:new int[]{24,29,33,34,36}){org.robolectric.util.ReflectionHelpers.setStaticField(Build.VERSION.class,"SDK_INT",sdk);ReceiverCompat.registerVehicleWake(recording,receiver,filter);}assertEquals(2,calls[0]);assertEquals(3,calls[1]);assertEquals(Context.RECEIVER_EXPORTED,flags[0]);}
  finally{org.robolectric.util.ReflectionHelpers.setStaticField(Build.VERSION.class,"SDK_INT",saved);}
 }

 @Test public void transparentModernDesktopHidesClassicCardsAndRestoresTheirOwnState() throws Exception {
  FrameLayout original=new FrameLayout(activity);activity.setContentView(original);View wallpaper=new View(activity),widgets=new View(activity),pip=new View(activity),vehicle=new View(activity);wallpaper.setId(101);widgets.setId(102);pip.setId(103);vehicle.setId(104);widgets.setAlpha(0.8f);widgets.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);for(View item:new View[]{wallpaper,widgets,pip,vehicle})original.addView(item);
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);ModernDesktop ui=desktop();java.util.Map<String,View> originals=(java.util.Map<String,View>)field(ui,"classicLayers");originals.put("widget_bar_container",widgets);originals.put("pip_container",pip);
  chooseModern();original.getViewTreeObserver().dispatchOnPreDraw();assertTrue("invisible classic cards must not sit above the modern touch plane",widgets.getZ()<0);assertEquals(0,widgets.getAlpha(),0.001);assertEquals(0,pip.getAlpha(),0.001);assertEquals(1,wallpaper.getAlpha(),0.001);assertEquals(1,vehicle.getAlpha(),0.001);assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,widgets.getImportantForAccessibility());
  // Original service can re-show the container; mode mask still hides it on the next frame.
  widgets.setVisibility(View.VISIBLE);widgets.setAlpha(1);original.getViewTreeObserver().dispatchOnPreDraw();assertEquals(0,widgets.getAlpha(),0.001);
  button("原版设置").performClick();assertEquals(0.8f,widgets.getAlpha(),0.001);assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES,widgets.getImportantForAccessibility());assertEquals(View.VISIBLE,widgets.getVisibility());
 }

 public static class OriginalHostActivity extends Activity {
  private android.content.res.Resources named;
  @Override public android.content.res.Resources getResources(){if(named==null){android.content.res.Resources base=super.getResources();final String[] names={"wallpaper_pager","clock_widget","pip_container","widget_bar_container","vehicle_control_container"};named=new android.content.res.Resources(base.getAssets(),base.getDisplayMetrics(),base.getConfiguration()){
   @Override public int getIdentifier(String name,String type,String pkg){for(int i=0;i<names.length;i++)if(type.equals("id")&&name.equals(names[i]))return 101+i;return base.getIdentifier(name,type,pkg);}
   @Override public String getResourceEntryName(int id){if(id>=101&&id<=105)return names[id-101];return base.getResourceEntryName(id);}
  };}return named;}
 }
 @Test public void namedOriginalLayersCannotStealModernTouchesAndVehicleOverlayStillWorks() throws Exception {
  lifecycle.pause().stop().destroy();lifecycle=(ActivityController)Robolectric.buildActivity(OriginalHostActivity.class).setup();activity=lifecycle.get();activity.getSharedPreferences("mode2_prefs",0).edit().clear().commit();
  FrameLayout original=new FrameLayout(activity);activity.setContentView(original);final int[] oldClicks={0},vehicleClicks={0};View[] layers=new View[5];for(int i=0;i<5;i++){layers[i]=new View(activity);layers[i].setId(101+i);original.addView(layers[i],new FrameLayout.LayoutParams(-1,-1));}layers[3].setOnClickListener(v->oldClicks[0]++);layers[4].setOnClickListener(v->vehicleClicks[0]++);layers[4].setVisibility(View.GONE);
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();View root=(View)field(desktop(),"root");assertSame("use the real original wallpaper parent",original,root.getParent());assertTrue("vehicle overlay stays above modern root",original.indexOfChild(root)<original.indexOfChild(layers[4]));
  original.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));original.layout(0,0,1920,1080);original.getViewTreeObserver().dispatchOnPreDraw();
  tap(original,40,400);assertEquals("transparent old widgets cannot receive input",0,oldClicks[0]);layers[4].setVisibility(View.VISIBLE);original.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));original.layout(0,0,1920,1080);tap(original,40,400);assertEquals("original vehicle overlay remains interactive",1,vehicleClicks[0]);layers[4].setVisibility(View.GONE);
  button("原版设置").performClick();tap(original,40,400);assertEquals("classic widgets regain their inputs",1,oldClicks[0]);assertEquals(0,layers[3].getTranslationZ(),0.001);
 }
 private void tap(View target,float x,float y){MotionEvent down=MotionEvent.obtain(1,1,MotionEvent.ACTION_DOWN,x,y,0),up=MotionEvent.obtain(1,2,MotionEvent.ACTION_UP,x,y,0);target.dispatchTouchEvent(down);target.dispatchTouchEvent(up);Shadows.shadowOf(Looper.getMainLooper()).idle();down.recycle();up.recycle();}

 @Test public void defaultRatioChoiceRestoresOriginalWeightsAndSurvivesRestart() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putFloat("map_ratio",0.5f).putBoolean("swapped",true).commit();
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();button("比例").performClick();
  AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();ListView list=dialog.getListView();int index=-1;
  for(int n=0;n<list.getAdapter().getCount();n++)if("默认比例".equals(list.getAdapter().getItem(n)))index=n;
  assertTrue("ratio picker must include default",index>=0);list.performItemClick(null,index,index);
  assertEquals(0.76f,activity.getSharedPreferences("mode2_prefs",0).getFloat("map_ratio",0),0.00001f);
  assertEquals(0.76f,((LinearLayout.LayoutParams)((View)field(desktop(),"mapPanel")).getLayoutParams()).weight,0.00001f);
  assertTrue(activity.getSharedPreferences("mode2_prefs",0).getBoolean("swapped",false));
  ModernDesktop.destroyed(activity);ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  assertEquals(0.76f,(Float)field(desktop(),"ratio"),0.00001f);
 }
 private void qqProgress(String title,long position,int state){
  Intent intent=new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD");
  intent.putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_state\",\"data\":{\"key_title\":\""+title+"\",\"key_artist\":[{\"singer\":\"歌手A&歌手B\"}],\"key_album\":\"测试专辑\",\"curr_time\":"+position+",\"total_time\":10000,\"state\":"+state+"}}}");activity.sendBroadcast(intent);Shadows.shadowOf(Looper.getMainLooper()).idle();
 }
 @Test public void qqActualProgressOverridesStaleSessionAndTracksPauseAndSeek() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"测试曲").putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"歌手A / 歌手B").putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"测试专辑").putString("android.media.metadata.LYRIC","[00:00.000]开始\n[00:01.000]中间\n[00:03.000]末尾").putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,10000).build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(3,10000,1,SystemClock.elapsedRealtime()).build());MediaCard card=musicCard();
  qqProgress("测试曲",1000,3);assertEquals("中间",((TextView)field(card,"lyric")).getText().toString());
  card.measure(View.MeasureSpec.makeMeasureSpec(640,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(600,View.MeasureSpec.EXACTLY));card.layout(0,0,640,600);
  assertNotNull("music card exposes elapsed and total",find(card,"00:01 / 00:10"));
  assertEquals("播放",((TextView)field(card,"play")).getContentDescription().toString());
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3));assertEquals("pause must remain still","中间",((TextView)field(card,"lyric")).getText().toString());
  qqProgress("测试曲",0,2);assertEquals("开始",((TextView)field(card,"lyric")).getText().toString());
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1200));assertEquals("中间",((TextView)field(card,"lyric")).getText().toString());
  qqProgress("测试曲",0,3);assertEquals("开始",((TextView)field(card,"lyric")).getText().toString());
  qqProgress("上一首",9000,2);assertEquals("late broadcast for another song must be ignored","开始",((TextView)field(card,"lyric")).getText().toString());
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(11));assertEquals("等待播放进度",((TextView)field(card,"lyric")).getText().toString());assertEquals("--:-- / --:--",((TextView)field(card,"progressTime")).getText().toString());
  card.stop();qqProgress("测试曲",9000,2);assertEquals("",((TextView)field(card,"lyric")).getText().toString());
 }
 @Test public void firstLaunchKeepsClassicAndModeChoiceSurvivesResume(){
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  assertNull(find(activity.findViewById(android.R.id.content),"应用分屏"));
  assertEquals("classic",activity.getSharedPreferences("mode2_prefs",0).getString("desktop_mode","classic"));
  chooseModern();assertEquals("modern",activity.getSharedPreferences("mode2_prefs",0).getString("desktop_mode",""));
  assertNotNull(button("应用分屏"));ModernDesktop.stopped(activity);ModernDesktop.resumed(activity);assertNotNull(button("应用分屏"));
 }
 @Test public void openingOriginalSettingsMustNotReplaceSavedDefault(){
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();button("原版设置").performClick();
  assertEquals("modern",activity.getSharedPreferences("mode2_prefs",0).getString("desktop_mode",""));
 }
 @Test public void returningToClassicRespectsLatestOriginalClockPreference() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  Field instances=ModernDesktop.class.getDeclaredField("instances");instances.setAccessible(true);Object ui=((java.util.Map<?,?>)instances.get(null)).get(activity);
  // The original resource-backed clock is an external View boundary in this resource-free test.
  TextView originalClock=new TextView(activity);Field clock=ModernDesktop.class.getDeclaredField("originalClock");clock.setAccessible(true);clock.set(ui,originalClock);
  for(boolean showClock:new boolean[]{false,true}){
   chooseModern();button("原版设置").performClick();
   activity.getSharedPreferences("launcher_prefs",0).edit().putBoolean("clock_visible",showClock).commit();
   originalClock.setVisibility(showClock?View.VISIBLE:View.GONE); // actual original settings callback
   ModernDesktop.stopped(activity);activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","classic").commit();ModernDesktop.resumed(activity);
   assertEquals("original clock choice survives returning to classic",showClock?View.VISIBLE:View.GONE,originalClock.getVisibility());
  }
 }
 @Test public void modernHasMapExpandAndLayoutFitsHeadUnit(){
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  View content=activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));content.layout(0,0,1920,1080);
  TextView expand=button("放大");assertTrue(expand.getHeight()>0);expand.performClick();assertNotNull(button("还原"));button("还原").performClick();assertNotNull(button("放大"));
  button("比例").performClick();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();dialog.getListView().performItemClick(null,2,2);assertEquals(0.5f,activity.getSharedPreferences("mode2_prefs",0).getFloat("map_ratio",0),0.001f);
 }
 @Test public void persistedSplitHasRecoveryForSecondApplication(){
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putBoolean("split",true).putString("second_package","example.music").commit();
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  button("应用选项").performClick();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();ListView choices=dialog.getListView();assertEquals("重试第二应用",choices.getAdapter().getItem(0));assertEquals("全屏打开第二应用",choices.getAdapter().getItem(1));
 }
 @Test public void mapChoiceInModernDoesNotRewriteClassicMap(){
  activity.getSharedPreferences("launcher_prefs",0).edit().putString("map_app_package","com.byd.automap").commit();
  PackageInfo pkg=new PackageInfo();pkg.packageName="example.map";pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;pkg.applicationInfo.nonLocalizedLabel="Example Map";
  Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);
  ResolveInfo resolved=new ResolveInfo();resolved.activityInfo=new ActivityInfo();resolved.activityInfo.packageName=pkg.packageName;resolved.activityInfo.name="example.map.Main";resolved.activityInfo.applicationInfo=pkg.applicationInfo;
  Shadows.shadowOf(activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),resolved);
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();button("选地图").performClick();
  AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();dialog.getListView().performItemClick(null,0,0);
  assertEquals("example.map",activity.getSharedPreferences("mode2_prefs",0).getString("map_package",""));
  assertEquals("com.byd.automap",activity.getSharedPreferences("launcher_prefs",0).getString("map_app_package",""));
 }
 @Test public void successfulTouchRecoveryRemovesObsoleteFailureOverlay() throws Exception {
  AppHost host=new AppHost(activity);SessionState started=(SessionState)field(host,"state");started.select("example.map");assertTrue(started.finish(started.begin(),true));
  Field display=AppHost.class.getDeclaredField("displayId");display.setAccessible(true);display.setInt(host,7);
  Field injector=AppHost.class.getDeclaredField("injector");injector.setAccessible(true);
  Binder reject=new Binder(){protected boolean onTransact(int code,Parcel data,Parcel reply,int flags){return code==5;}};
  Binder accept=new Binder(){protected boolean onTransact(int code,Parcel data,Parcel reply,int flags){if(reply!=null)reply.writeNoException();return true;}};
  View surface=host.getChildAt(0);MotionEvent down=MotionEvent.obtain(1,1,MotionEvent.ACTION_DOWN,20,20,0);
  Field messageField=AppHost.class.getDeclaredField("message");messageField.setAccessible(true);View message=(View)messageField.get(host);
  injector.set(host,reject);host.onTouch(surface,down);assertEquals(View.VISIBLE,message.getVisibility());
  injector.set(host,accept);host.onTouch(surface,down);assertEquals(View.GONE,message.getVisibility());
  down.recycle();host.close();
 }

 @Test public void unstartedSurfaceTouchPreservesAdbFailureAndDoesNotInject() throws Exception {
  AppHost host=new AppHost(activity);Field display=AppHost.class.getDeclaredField("displayId");display.setAccessible(true);display.setInt(host,7);
  Method fail=AppHost.class.getDeclaredMethod("fail",String.class,Throwable.class);fail.setAccessible(true);fail.invoke(host,"应用启动失败：高德地图",new IllegalStateException("ADB 无响应"));
  TextView message=(TextView)field(host,"message");String error=message.getText().toString();final int[] sent={0};Field injector=AppHost.class.getDeclaredField("injector");injector.setAccessible(true);injector.set(host,new Binder(){protected boolean onTransact(int code,Parcel data,Parcel reply,int flags){sent[0]++;if(reply!=null)reply.writeNoException();return true;}});
  MotionEvent down=MotionEvent.obtain(1,1,MotionEvent.ACTION_DOWN,20,20,0);host.onTouch(host.getChildAt(0),down);
  assertEquals("failed launch must not inject touches",0,sent[0]);assertEquals(error,message.getText().toString());assertEquals(View.VISIBLE,message.getVisibility());assertEquals(View.VISIBLE,((View)field(host,"placeholder")).getVisibility());down.recycle();host.close();
 }

 @Test public void multiTouchPreservesPointerIdsAndRoutesScaledCoordinatesToItsDisplay() throws Exception {
  AppHost host=new AppHost(activity);SessionState started=(SessionState)field(host,"state");started.select("example.map");assertTrue(started.finish(started.begin(),true));View surface=host.getChildAt(0);surface.layout(0,0,200,100);
  for(String field:new String[]{"width","height","displayId"}){Field f=AppHost.class.getDeclaredField(field);f.setAccessible(true);f.setInt(host,field.equals("width")?1000:field.equals("height")?500:9);}
  uiScale(host,.85f);final MotionEvent[] captured={null};final int[] routed={-1};
  Binder receiver=new Binder(){protected boolean onTransact(int code,Parcel data,Parcel reply,int flags){
   data.enforceInterface("com.xy.launcher.ITouchInjector");int id=data.readInt();
   if(code==2){routed[0]=id;assertEquals(1,data.readInt());if(captured[0]!=null)captured[0].recycle();captured[0]=MotionEvent.CREATOR.createFromParcel(data);if(reply!=null)reply.writeNoException();}return true;
  }};
  Field injector=AppHost.class.getDeclaredField("injector");injector.setAccessible(true);injector.set(host,receiver);
  MotionEvent down=MotionEvent.obtain(10,10,MotionEvent.ACTION_DOWN,40,20,0);host.onTouch(surface,down);
  MotionEvent.PointerProperties[] props={new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties()};props[0].id=3;props[1].id=7;props[0].toolType=props[1].toolType=MotionEvent.TOOL_TYPE_FINGER;
  MotionEvent.PointerCoords[] coords={new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()};coords[0].x=40;coords[0].y=20;coords[1].x=160;coords[1].y=80;
  MotionEvent pointers=MotionEvent.obtain(10,20,MotionEvent.ACTION_POINTER_DOWN|(1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,props,coords,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
  host.onTouch(surface,pointers);assertEquals(9,routed[0]);assertEquals(3,captured[0].getPointerId(0));assertEquals(7,captured[0].getPointerId(1));assertEquals(1,captured[0].getActionIndex());
  assertEquals(200,captured[0].getX(0),0.001);assertEquals(100,captured[0].getY(0),0.001);assertEquals(800,captured[0].getX(1),0.001);assertEquals(400,captured[0].getY(1),0.001);
  host.cancelGesture();assertEquals(MotionEvent.ACTION_CANCEL,captured[0].getActionMasked());
  captured[0].recycle();down.recycle();pointers.recycle();host.close();
 }


 private AppHost jsonHost() throws Exception {
  AppHost host=new AppHost(activity);SessionState state=(SessionState)field(host,"state");state.select("example.map");assertTrue(state.finish(state.begin(),true));host.getChildAt(0).layout(0,0,200,100);
  for(String name:new String[]{"width","height","displayId"}){Field f=AppHost.class.getDeclaredField(name);f.setAccessible(true);f.setInt(host,name.equals("width")?1000:name.equals("height")?500:9);}return host;
 }
 private void input(AppHost host,int action,float x,float y){MotionEvent e=MotionEvent.obtain(10,20,action,x,y,0);host.onTouch(host.getChildAt(0),e);e.recycle();}
 private java.util.concurrent.ExecutorService touchIo(AppHost host) throws Exception {return (java.util.concurrent.ExecutorService)field(field(host,"coreTouch"),"io");}
 private java.util.concurrent.CountDownLatch blockTouchIo(AppHost host) throws Exception {java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(1),release=new java.util.concurrent.CountDownLatch(1);touchIo(host).execute(()->{entered.countDown();try{release.await(5,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException ignored){}});assertTrue(entered.await(2,java.util.concurrent.TimeUnit.SECONDS));return release;}
 private void drainTouch(AppHost host) throws Exception {touchIo(host).submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();}
 private org.json.JSONObject directParams(int index) throws Exception {String raw=com.xy.launcher.ipc.CoreServiceClient.direct.get(index);assertTrue("original fast-path prefix",raw.startsWith("{\"command\":\"injectTouch\""));return new org.json.JSONObject(raw).getJSONObject("params");}
 @Test public void noReplyFastPathPreservesRapidTapsAndNeverRegistersCallbacks() throws Exception {
  AppHost host=jsonHost();java.util.concurrent.CountDownLatch release=blockTouchIo(host);try{input(host,0,10,10);input(host,1,10,10);input(host,0,20,20);input(host,1,20,20);release.countDown();drainTouch(host);assertEquals(4,com.xy.launcher.ipc.CoreServiceClient.direct.size());for(int i=0;i<4;i++)assertEquals(i%2,directParams(i).getInt("action"));assertEquals("touch has no response or callback",0,com.xy.launcher.ipc.CoreServiceClient.requests.size());assertEquals(View.GONE,((View)field(host,"message")).getVisibility());}finally{release.countDown();host.close();}
 }
 @Test public void directTouchCoalescesMovesAndKeepsScaledCoordinates() throws Exception {
  AppHost host=jsonHost();java.util.concurrent.CountDownLatch release=blockTouchIo(host);try{input(host,0,40,20);for(int i=0;i<100;i++)input(host,2,i,30);input(host,1,120,40);release.countDown();drainTouch(host);assertEquals(3,com.xy.launcher.ipc.CoreServiceClient.direct.size());assertEquals(9,directParams(0).getInt("displayId"));assertEquals(10,directParams(0).getLong("downTime"));assertEquals(200,directParams(0).getJSONArray("pointers").getJSONObject(0).getDouble("x"),0.001);assertEquals(495,directParams(1).getJSONArray("pointers").getJSONObject(0).getDouble("x"),0.001);assertEquals(1,directParams(2).getInt("action"));}finally{release.countDown();host.close();}
 }
 @Test public void directPointerTransitionsPreserveIdsAndActionIndex() throws Exception {
  AppHost host=jsonHost();try{input(host,0,40,20);MotionEvent.PointerProperties[] pp={new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties()};pp[0].id=3;pp[1].id=7;MotionEvent.PointerCoords[] cc={new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()};cc[0].x=40;cc[0].y=20;cc[1].x=160;cc[1].y=80;MotionEvent event=MotionEvent.obtain(10,30,261,2,pp,cc,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);host.onTouch(host.getChildAt(0),event);event.recycle();drainTouch(host);assertEquals(261,directParams(1).getInt("action"));assertEquals(7,directParams(1).getJSONArray("pointers").getJSONObject(1).getInt("id"));assertEquals(800,directParams(1).getJSONArray("pointers").getJSONObject(1).getDouble("x"),0.001);host.cancelGesture();drainTouch(host);assertEquals(3,directParams(2).getInt("action"));assertFalse((Boolean)field(host,"gesture"));}finally{host.close();}
 }
 @Test public void directCancellationOrdersBeforeReplacementAndCloseDrainsIt() throws Exception {
  AppHost host=jsonHost();try{input(host,0,10,10);drainTouch(host);java.util.concurrent.CountDownLatch release=blockTouchIo(host);input(host,2,30,30);host.cancelGesture();host.cancelGesture();input(host,0,20,20);input(host,1,20,20);release.countDown();drainTouch(host);assertEquals(4,com.xy.launcher.ipc.CoreServiceClient.direct.size());assertEquals(3,directParams(1).getInt("action"));assertEquals(0,directParams(2).getInt("action"));assertEquals(1,directParams(3).getInt("action"));input(host,0,40,40);drainTouch(host);java.util.concurrent.ExecutorService io=touchIo(host);host.close();assertTrue(io.awaitTermination(3,java.util.concurrent.TimeUnit.SECONDS));assertEquals(3,directParams(5).getInt("action"));}finally{host.close();}
 }
 @Test public void disconnectedTouchReleasesHostAndDoesNotSendUntilNextDown() throws Exception {
  AppHost host=jsonHost();try{com.xy.launcher.ipc.CoreServiceClient.connected=false;input(host,0,10,10);Shadows.shadowOf(Looper.getMainLooper()).idle();assertFalse((Boolean)field(host,"gesture"));assertEquals(0,com.xy.launcher.ipc.CoreServiceClient.direct.size());com.xy.launcher.ipc.CoreServiceClient.connected=true;input(host,2,20,20);assertEquals(0,com.xy.launcher.ipc.CoreServiceClient.direct.size());input(host,0,30,30);input(host,1,30,30);drainTouch(host);assertEquals(2,com.xy.launcher.ipc.CoreServiceClient.direct.size());}finally{host.close();}
 }
 @Test public void disconnectAfterDownCancelsRemoteStreamBeforeNewGesture() throws Exception {
  AppHost host=jsonHost();try{input(host,0,10,10);drainTouch(host);com.xy.launcher.ipc.CoreServiceClient.connected=false;input(host,2,20,20);Shadows.shadowOf(Looper.getMainLooper()).idle();com.xy.launcher.ipc.CoreServiceClient.connected=true;input(host,0,30,30);input(host,1,30,30);drainTouch(host);assertEquals(4,com.xy.launcher.ipc.CoreServiceClient.direct.size());assertEquals(3,directParams(1).getInt("action"));assertEquals(0,directParams(2).getInt("action"));assertEquals(1,directParams(3).getInt("action"));}finally{host.close();}
 }
 @Test public void twoDirectHostsPreserveTheirOwnDisplayAndEventOrder() throws Exception {
  AppHost map=jsonHost(),app=jsonHost();Field id=AppHost.class.getDeclaredField("displayId");id.setAccessible(true);id.setInt(app,17);try{input(map,0,10,10);input(app,0,20,20);input(map,2,30,30);input(app,1,20,20);input(map,1,30,30);drainTouch(map);drainTouch(app);java.util.List<Integer> a=new java.util.ArrayList<>(),b=new java.util.ArrayList<>();for(int i=0;i<com.xy.launcher.ipc.CoreServiceClient.direct.size();i++){org.json.JSONObject p=directParams(i);(p.getInt("displayId")==9?a:b).add(p.getInt("action"));}assertEquals(java.util.Arrays.asList(0,2,1),a);assertEquals(java.util.Arrays.asList(0,1),b);}finally{map.close();app.close();}
 }
 @Test public void directWorkerFailureStopsWithoutSpinningAndRecoversThroughCancel() throws Exception {
  AppHost host=jsonHost();try{input(host,0,10,10);drainTouch(host);com.xy.launcher.ipc.CoreServiceClient.rejectDirectOnce=true;input(host,2,20,20);drainTouch(host);assertFalse((Boolean)field(host,"gesture"));input(host,0,30,30);input(host,1,30,30);drainTouch(host);assertEquals(4,com.xy.launcher.ipc.CoreServiceClient.direct.size());assertEquals(3,directParams(1).getInt("action"));assertEquals(0,directParams(2).getInt("action"));assertEquals(1,directParams(3).getInt("action"));}finally{host.close();}
 }
 @Test public void surfaceDestroyedAfterFailedClosingCancelCannotRestartClosedWorker() throws Exception {
  AppHost host=jsonHost();try{input(host,0,10,10);drainTouch(host);com.xy.launcher.ipc.CoreServiceClient.rejectDirectOnce=true;java.util.concurrent.ExecutorService io=touchIo(host);host.close();assertTrue(io.awaitTermination(3,java.util.concurrent.TimeUnit.SECONDS));host.surfaceDestroyed(((SurfaceView)host.getChildAt(0)).getHolder());Shadows.shadowOf(Looper.getMainLooper()).idle();}finally{host.close();}
 }
 @Test public void mapShortcutsSitAtBottomWithFullTouchHeight() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();View shortcuts=button("回家");FrameLayout.LayoutParams position=(FrameLayout.LayoutParams)((View)shortcuts.getParent()).getLayoutParams();assertEquals(Gravity.BOTTOM,position.gravity&Gravity.VERTICAL_GRAVITY_MASK);assertTrue("bottom gap at most 10dp",position.bottomMargin<=Math.round(10*activity.getResources().getDisplayMetrics().density));assertEquals(Math.round(44*activity.getResources().getDisplayMetrics().density),shortcuts.getLayoutParams().height);
 }

 private Object field(Object owner,String name) throws Exception {Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
 private ModernDesktop desktop() throws Exception {Field f=ModernDesktop.class.getDeclaredField("instances");f.setAccessible(true);return ((java.util.Map<Activity,ModernDesktop>)f.get(null)).get(activity);}
 @Test public void queuedDestinationMustNotOpenPreviouslySelectedApp() throws Exception {
  AppHost host=new AppHost(activity);host.select(Policy.CLONE);
  Field display=AppHost.class.getDeclaredField("displayId");display.setAccessible(true);display.setInt(host,12);
  SessionState state=(SessionState)field(host,"state");state.finish(state.begin(),true);
  java.util.concurrent.ExecutorService queue=(java.util.concurrent.ExecutorService)field(host,"worker");
  java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);
  queue.execute(()->{try{release.await();}catch(InterruptedException ignored){}});
  o.na.commands.clear();host.navigate("androidauto://navi2SpecialDest?dest=home");host.select("example.replacement");release.countDown();
  queue.submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);
  assertTrue("stale destination must not issue ADB request",o.na.commands.isEmpty());host.close();
 }
 @Test public void stoppingDesktopInvalidatesPendingLaunchTicket() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  AppHost host=(AppHost)field(desktop(),"mapHost");SessionState state=(SessionState)field(host,"state");int ticket=state.begin();assertTrue(ticket>=0);
  ModernDesktop.stopped(activity);assertFalse("background host must discard queued launch",state.current(ticket));
 }
 @Test public void hiddenMusicCardMustStopSessionPolling() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putBoolean("split",true).putString("second_package","example.music").commit();
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);MediaCard media=(MediaCard)field(desktop(),"media");assertFalse("split app hides music metadata",(Boolean)field(media,"running"));
 }
 @Test public void fullscreenLaunchMustAllowEmbeddedTaskReclaim() throws Exception {
  installCloneLauncher();activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package",Policy.CLONE).commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  AppHost host=(AppHost)field(desktop(),"mapHost");SessionState state=(SessionState)field(host,"state");int ticket=state.begin();assertTrue(state.finish(ticket,true));
  button("全屏打开").performClick();java.util.concurrent.ExecutorService queue=(java.util.concurrent.ExecutorService)field(host,"worker");queue.submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("layout cannot reclaim external task",-1,state.begin());ModernDesktop.stopped(activity);ModernDesktop.resumed(activity);assertTrue("actual return permits reparenting app into its display",state.begin()>=0);
 }
 @Test public void cancellingTouchMustReleaseParentInterception() throws Exception {
  AppHost host=new AppHost(activity);SessionState started=(SessionState)field(host,"state");started.select("example.map");assertTrue(started.finish(started.begin(),true));final boolean[] blocked={false};FrameLayout parent=new FrameLayout(activity){@Override public void requestDisallowInterceptTouchEvent(boolean value){blocked[0]=value;super.requestDisallowInterceptTouchEvent(value);}};parent.addView(host);
  Field display=AppHost.class.getDeclaredField("displayId");display.setAccessible(true);display.setInt(host,2);
  Field injector=AppHost.class.getDeclaredField("injector");injector.setAccessible(true);injector.set(host,new Binder(){protected boolean onTransact(int code,Parcel data,Parcel reply,int flags){if(reply!=null)reply.writeNoException();return true;}});
  MotionEvent down=MotionEvent.obtain(1,1,MotionEvent.ACTION_DOWN,20,20,0);host.onTouch(host.getChildAt(0),down);assertTrue(blocked[0]);host.cancelGesture();assertFalse("resize/mode change cannot retain gesture interception",blocked[0]);down.recycle();host.close();
 }
 @Test public void wallpaperReadyWhileStoppedMustRemainPending() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);ModernDesktop.stopped(activity);ModernDesktop.wallpaperReady(activity);
  assertFalse("startup random wallpaper must not be consumed while hidden",(Boolean)field(desktop(),"wallpaperInitialized"));
 }
 @Test @Config(qualifiers="w960dp-h540dp-xhdpi") public void musicControlsFitCompactHeadUnit() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();View content=activity.findViewById(android.R.id.content);
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));content.layout(0,0,1920,1080);
  MediaCard media=(MediaCard)field(desktop(),"media");for(int i=0;i<media.getChildCount();i++){View child=media.getChildAt(i);if(child.getVisibility()==View.VISIBLE)assertTrue("music content must remain inside its card",child.getBottom()<=media.getHeight()-media.getPaddingBottom());}
 }

 @Test public void resumedDesktopAdoptsNightThemeWithoutRecreatingMap() throws Exception {
  android.content.res.Configuration config=new android.content.res.Configuration(activity.getResources().getConfiguration());config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_NO;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();int day=button("桌面模式").getCurrentTextColor();AppHost original=(AppHost)field(desktop(),"mapHost");
  config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_YES;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());ModernDesktop.resumed(activity);
  assertNotEquals("system night mode must recolor controls",day,button("桌面模式").getCurrentTextColor());assertSame("theme changes must preserve navigation display",original,field(desktop(),"mapHost"));
 }

 private void installLaneLauncher(){
  String name="com.autonavi.laneguide";PackageInfo pkg=new PackageInfo();pkg.packageName=name;pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=name;pkg.applicationInfo.nonLocalizedLabel="高德车道导航";Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);
  ResolveInfo resolved=new ResolveInfo();resolved.activityInfo=new ActivityInfo();resolved.activityInfo.packageName=name;resolved.activityInfo.name="com.byd.automap.activity.MainActivity";resolved.activityInfo.applicationInfo=pkg.applicationInfo;
  Shadows.shadowOf(activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(name),resolved);
 }
 @Test public void installedLaneNavigationBecomesPersistedDefaultForBothDesktops() throws Exception {
  installLaneLauncher();installCloneLauncher();
  assertEquals("com.autonavi.laneguide",MapBridge.selected(activity));
  assertEquals("com.autonavi.laneguide",activity.getSharedPreferences("launcher_prefs",0).getString("map_app_package",null));
  assertEquals("com.autonavi.laneguide/com.byd.automap.activity.MainActivity",activity.getSharedPreferences("pip_manager_prefs",0).getString("pip_right_app",null));
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  assertEquals("com.autonavi.laneguide",field(desktop(),"mapPackage"));
  assertEquals("com.autonavi.laneguide",activity.getSharedPreferences("mode2_prefs",0).getString("map_package",null));
  ModernDesktop.destroyed(activity);ModernDesktop.attach(activity);ModernDesktop.resumed(activity);assertEquals("com.autonavi.laneguide",field(desktop(),"mapPackage"));
 }
 @Test public void laneDefaultPreservesExplicitClassicCardComponent(){
  installLaneLauncher();activity.getSharedPreferences("pip_manager_prefs",0).edit().putString("pip_right_app","com.byd.automap/.activity.MainActivity").commit();
  assertEquals("com.autonavi.laneguide",MapBridge.selected(activity));assertEquals("com.byd.automap/.activity.MainActivity",activity.getSharedPreferences("pip_manager_prefs",0).getString("pip_right_app",null));
 }
 @Test public void installingLaneNavigationPreservesExplicitChoicesInBothDesktops() throws Exception {
  installLaneLauncher();activity.getSharedPreferences("launcher_prefs",0).edit().putString("map_app_package","com.byd.automap").commit();
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("map_package","example.map").commit();
  assertEquals("com.byd.automap",MapBridge.selected(activity));ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();assertEquals("example.map",field(desktop(),"mapPackage"));
  assertEquals("com.byd.automap",activity.getSharedPreferences("launcher_prefs",0).getString("map_app_package",null));
 }
 @Test public void missingLaneNavigationKeepsInstalledCloneAsDefault(){installCloneLauncher();assertEquals("com.autonavi.amapautoclone",MapBridge.selected(activity));}
 @Test public void laneRouteKeepsEmbeddedDisplayAndBypassesJumpActivity() throws Exception {
  installLaneLauncher();AppHost host=new AppHost(activity);try{host.select("com.autonavi.laneguide");Field display=AppHost.class.getDeclaredField("displayId");display.setAccessible(true);display.setInt(host,12);SessionState state=(SessionState)field(host,"state");assertTrue(state.finish(state.begin(),true));
   o.na.commands.clear();host.navigate("bydautomap://navi?sourceApplication=com.xy.launcher&lon=113.0&lat=23.0&poiname=Test");((java.util.concurrent.ExecutorService)field(host,"worker")).submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);
   assertEquals(1,o.na.commands.size());String command=o.na.commands.get(0);assertTrue(command,command.contains("--display 12"));assertTrue(command,command.contains("-n 'com.autonavi.laneguide/com.byd.automap.activity.MainActivity'"));assertTrue(command,command.contains("-a android.intent.action.VIEW"));assertTrue(command,command.contains("-d 'bydautomap://navi?"));
  }finally{host.close();}
 }
 @Test public void laneSavedDestinationsUseRealMainActivityProtocolOnEmbeddedDisplay() throws Exception {
  installLaneLauncher();activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package","com.autonavi.laneguide").commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  AppHost host=(AppHost)field(desktop(),"mapHost");Field display=AppHost.class.getDeclaredField("displayId");display.setAccessible(true);display.setInt(host,12);SessionState state=(SessionState)field(host,"state");assertTrue(state.finish(state.begin(),true));
  o.na.commands.clear();button("回家").performClick();button("去公司").performClick();((java.util.concurrent.ExecutorService)field(host,"worker")).submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);
  assertEquals(2,o.na.commands.size());assertTrue(o.na.commands.get(0),o.na.commands.get(0).contains("--es protocol_type 'protocol_type_go_home'"));assertTrue(o.na.commands.get(1),o.na.commands.get(1).contains("--es protocol_type 'protocol_type_go_company'"));
  for(String command:o.na.commands){assertTrue(command,command.contains("--display 12"));assertTrue(command,command.contains("-n 'com.autonavi.laneguide/com.byd.automap.activity.MainActivity'"));assertFalse(command,command.contains("navi2SpecialDest"));}
 }
 @Test public void classicLaneHomeShortcutUsesVerifiedProtocolAndMainDisplay() throws Exception {
  installLaneLauncher();assertTrue(MapBridge.navigateClone(activity,"home"));drainExternalOpen();org.robolectric.shadows.ShadowActivity.IntentForResult launch=Shadows.shadowOf(activity).getNextStartedActivityForResult();assertNotNull(launch);assertEquals("com.autonavi.laneguide",launch.intent.getComponent().getPackageName());assertEquals("com.byd.automap.activity.MainActivity",launch.intent.getComponent().getClassName());assertEquals("protocol_type_go_home",launch.intent.getStringExtra("protocol_type"));assertEquals(0,launch.options.getInt("android.activity.launchDisplayId",-1));
 }
 @Test public void laneFullscreenUsesOriginalClassInNewPackageAndReclaimsOnReturn() throws Exception {
  installLaneLauncher();activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package","com.autonavi.laneguide").commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  AppHost host=(AppHost)field(desktop(),"mapHost");SessionState state=(SessionState)field(host,"state");assertTrue(state.finish(state.begin(),true));
  assertTrue(MapBridge.openClone(activity));drainExternalOpen();org.robolectric.shadows.ShadowActivity.IntentForResult launch=Shadows.shadowOf(activity).getNextStartedActivityForResult();assertNotNull(launch);
  assertEquals("com.autonavi.laneguide",launch.intent.getComponent().getPackageName());assertEquals("com.byd.automap.activity.MainActivity",launch.intent.getComponent().getClassName());assertEquals(0,launch.options.getInt("android.activity.launchDisplayId",-1));
  ModernDesktop.stopped(activity);ModernDesktop.resumed(activity);assertFalse(state.started());assertTrue(state.begin()>=0);
 }
 private void installCloneLauncher(){
  PackageInfo pkg=new PackageInfo();pkg.packageName=Policy.CLONE;pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;pkg.applicationInfo.nonLocalizedLabel="高德地图";Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);
  ResolveInfo resolved=new ResolveInfo();resolved.activityInfo=new ActivityInfo();resolved.activityInfo.packageName=pkg.packageName;resolved.activityInfo.name="com.autonavi.amapauto.MainMapActivity";resolved.activityInfo.applicationInfo=pkg.applicationInfo;
  Shadows.shadowOf(activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg.packageName),resolved);
 }
 private void drainExternalOpen() throws Exception {Object external=field(desktop(),"externalLaunch");((java.util.concurrent.ExecutorService)field(external,"worker")).submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();}
 @Test public void legacyCloneNavigationExplicitlyTargetsMainDisplay() throws Exception {
  installCloneLauncher();activity.getSharedPreferences("launcher_prefs",0).edit().putString("map_app_package",Policy.CLONE).commit();assertTrue(MapBridge.navigateClone(activity,"home"));drainExternalOpen();org.robolectric.shadows.ShadowActivity.IntentForResult launch=Shadows.shadowOf(activity).getNextStartedActivityForResult();assertNotNull(launch);assertEquals(Intent.ACTION_VIEW,launch.intent.getAction());assertNotNull("legacy shortcut must leave hidden virtual display",launch.options);assertEquals(0,launch.options.getInt("android.activity.launchDisplayId",-1));
 }
 @Test public void choosingEmbeddedSecondAppAsMusicInvalidatesAndReclaimsItsTask() throws Exception {
  String pkg="com.tencent.qqmusiccar";PackageInfo pi=new PackageInfo();pi.packageName=pkg;pi.applicationInfo=new ApplicationInfo();pi.applicationInfo.packageName=pkg;pi.applicationInfo.nonLocalizedLabel="QQ音乐";Shadows.shadowOf(activity.getPackageManager()).installPackage(pi);ResolveInfo resolved=new ResolveInfo();resolved.activityInfo=new ActivityInfo();resolved.activityInfo.packageName=pkg;resolved.activityInfo.name=pkg+".app.activity.AppStarterActivity";resolved.activityInfo.applicationInfo=pi.applicationInfo;Shadows.shadowOf(activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),resolved);
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putBoolean("split",true).putString("second_package",pkg).commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);AppHost host=(AppHost)field(desktop(),"secondHost");SessionState state=(SessionState)field(host,"state");assertTrue(state.finish(state.begin(),true));desktop().pickMusicApplication();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();dialog.getListView().performItemClick(null,0,0);java.util.concurrent.ExecutorService queue=(java.util.concurrent.ExecutorService)field(host,"worker");queue.submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());ModernDesktop.stopped(activity);ModernDesktop.resumed(activity);assertFalse("external music open must invalidate embedded started marker",state.started());assertTrue("return to split can reclaim moved task",state.begin()>=0);
 }
 @Test public void asyncFailedUpKeepsCancelForReconnection() throws Exception {
  AppHost host=jsonHost();try{input(host,0,40,20);drainTouch(host);com.xy.launcher.ipc.CoreServiceClient.asyncRejectDirectOnce=true;input(host,1,40,20);drainTouch(host);assertFalse(com.xy.launcher.ipc.CoreServiceClient.connected);com.xy.launcher.ipc.CoreServiceClient.connected=true;input(host,0,60,30);input(host,1,60,30);drainTouch(host);assertEquals("cancel failed terminal before new down",4,com.xy.launcher.ipc.CoreServiceClient.direct.size());assertEquals(3,directParams(1).getInt("action"));assertEquals(0,directParams(2).getInt("action"));assertEquals(1,directParams(3).getInt("action"));}finally{host.close();}
 }
 @Test public void asyncFailedPointerTransitionCancelsAllPointersBeforeNextTap() throws Exception {
  AppHost host=jsonHost();try{
   input(host,0,40,20);drainTouch(host);
   MotionEvent.PointerProperties[] properties={new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties()};properties[0].id=0;properties[1].id=7;
   MotionEvent.PointerCoords[] coordinates={new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()};coordinates[0].x=40;coordinates[0].y=20;coordinates[1].x=160;coordinates[1].y=80;
   com.xy.launcher.ipc.CoreServiceClient.asyncRejectDirectOnce=true;
   MotionEvent transition=MotionEvent.obtain(10,30,261,2,properties,coordinates,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
   try{host.onTouch(host.getChildAt(0),transition);}finally{transition.recycle();}
   drainTouch(host);assertFalse((Boolean)field(host,"gesture"));
   com.xy.launcher.ipc.CoreServiceClient.connected=true;input(host,0,60,30);input(host,1,60,30);drainTouch(host);
   assertEquals(4,com.xy.launcher.ipc.CoreServiceClient.direct.size());assertEquals(MotionEvent.ACTION_CANCEL,directParams(1).getInt("action"));assertEquals(2,directParams(1).getJSONArray("pointers").length());assertEquals(7,directParams(1).getJSONArray("pointers").getJSONObject(1).getInt("id"));assertEquals(MotionEvent.ACTION_DOWN,directParams(2).getInt("action"));assertEquals(MotionEvent.ACTION_UP,directParams(3).getInt("action"));
  }finally{host.close();}
 }
 @Test public void fullscreenExplicitlyTargetsMainDisplayInsteadOfReusingVirtualTask() throws Exception {
  installCloneLauncher();assertTrue(MapBridge.open(activity,Policy.CLONE));drainExternalOpen();org.robolectric.shadows.ShadowActivity.IntentForResult launch=Shadows.shadowOf(activity).getNextStartedActivityForResult();assertNotNull(launch);assertNotNull("existing virtual-display task needs explicit launch options",launch.options);assertEquals(0,launch.options.getInt("android.activity.launchDisplayId",-1));
 }
 @Test public void fullscreenWaitsForOutstandingEmbeddedCommand() throws Exception {
  installCloneLauncher();activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package",Policy.CLONE).commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  AppHost host=(AppHost)field(desktop(),"mapHost");java.util.concurrent.ExecutorService queue=(java.util.concurrent.ExecutorService)field(host,"worker");java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);queue.execute(()->{try{release.await();}catch(InterruptedException ignored){}});
  button("全屏打开").performClick();assertNull("fullscreen must wait for embedded command to drain",Shadows.shadowOf(activity).getNextStartedActivity());release.countDown();queue.submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();assertNotNull("fullscreen proceeds after worker drains",Shadows.shadowOf(activity).getNextStartedActivity());
 }
 @Test public void leavingDesktopCancelsPendingFullscreen() throws Exception {
  installCloneLauncher();activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package",Policy.CLONE).commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  AppHost host=(AppHost)field(desktop(),"mapHost");java.util.concurrent.ExecutorService queue=(java.util.concurrent.ExecutorService)field(host,"worker");java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);queue.execute(()->{try{release.await();}catch(InterruptedException ignored){}});
  button("全屏打开").performClick();ModernDesktop.stopped(activity);release.countDown();queue.submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();assertNull("background desktop must not unexpectedly open fullscreen",Shadows.shadowOf(activity).getNextStartedActivity());
 }

 @Implements(SurfaceView.class) public static class ReadySurface extends org.robolectric.shadows.ShadowSurfaceView {
  final android.graphics.SurfaceTexture texture=new android.graphics.SurfaceTexture(0);final Surface surface=new Surface(texture);
  final org.robolectric.shadows.ShadowSurfaceView.FakeSurfaceHolder holder=new org.robolectric.shadows.ShadowSurfaceView.FakeSurfaceHolder(){@Override public Surface getSurface(){return surface;}};
  @Implementation protected SurfaceHolder getHolder(){return holder;}
 }
 @Implements(android.hardware.display.VirtualDisplay.class) public static class ResizeDisplay {
  boolean reject=true;int appliedWidth=1000,appliedHeight=500,appliedDpi=160,attempts;
  @Implementation protected void resize(int width,int height,int dpi){attempts++;if(reject)throw new IllegalStateException("simulated transient vendor resize failure");appliedWidth=width;appliedHeight=height;appliedDpi=dpi;}
  @Implementation protected void setSurface(Surface surface){}
  @Implementation protected void release(){}
 }
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void failedResizeKeepsCorrectTouchSizeAndRetryAppliesPendingResize() throws Exception {
  AppHost host=new AppHost(activity);SurfaceView surface=(SurfaceView)host.getChildAt(0);surface.layout(0,0,200,100);
  android.hardware.display.VirtualDisplay display=org.robolectric.shadow.api.Shadow.newInstanceOf(android.hardware.display.VirtualDisplay.class);ResizeDisplay boundary=org.robolectric.shadow.api.Shadow.extract(display);
  Field f=AppHost.class.getDeclaredField("display");f.setAccessible(true);f.set(host,display);
  for(String name:new String[]{"width","height","dpi","displayId"}){f=AppHost.class.getDeclaredField(name);f.setAccessible(true);f.setInt(host,name.equals("width")?1000:name.equals("height")?500:name.equals("dpi")?160:9);}
  host.surfaceChanged(surface.getHolder(),0,200,100);assertTrue("resize failure injected at display boundary",boundary.attempts>0);assertEquals("failed resize must retain actual display coordinates",1000,((Integer)field(host,"width")).intValue());
  boundary.reject=false;host.retry();assertEquals(200,boundary.appliedWidth);assertEquals(100,boundary.appliedHeight);assertEquals(200,((Integer)field(host,"width")).intValue());host.close();ReadySurface owned=org.robolectric.shadow.api.Shadow.extract(surface);owned.surface.release();owned.texture.release();
 }

 private void uiScale(AppHost host,float value) throws Exception {Method method=AppHost.class.getDeclaredMethod("setUiScale",float.class);method.setAccessible(true);method.invoke(host,value);}
 @Test public void mapScaleDefaultsTo100AndSecondAppKeepsItsOwnDensity() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();assertEquals(1f,(Float)field(field(desktop(),"mapHost"),"uiScale"),0f);assertEquals(1f,(Float)field(field(desktop(),"secondHost"),"uiScale"),0f);
 }
 @Test public void mapScalePickerRestores100AndPersistsAcrossRecreation() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();Method menu=ModernDesktop.class.getDeclaredMethod("mapScaleDialog");menu.setAccessible(true);menu.invoke(desktop());AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();assertEquals(1,dialog.getListView().getCheckedItemPosition());dialog.getListView().performItemClick(null,1,1);assertEquals(1f,activity.getSharedPreferences("mode2_prefs",0).getFloat("map_ui_scale",0),0f);assertEquals(1f,(Float)field(field(desktop(),"mapHost"),"uiScale"),0f);ModernDesktop.destroyed(activity);ModernDesktop.attach(activity);ModernDesktop.resumed(activity);assertEquals(1f,(Float)field(field(desktop(),"mapHost"),"uiScale"),0f);assertEquals(1f,(Float)field(field(desktop(),"secondHost"),"uiScale"),0f);
 }
 @Test @Config(shadows=ReadySurface.class) public void initialMapDensityCreatesFullPixelViewportAt85Percent() throws Exception {
  AppHost host=new AppHost(activity);SurfaceView surface=(SurfaceView)host.getChildAt(0);ReadySurface owned=org.robolectric.shadow.api.Shadow.extract(surface);
  try{uiScale(host,.85f);surface.layout(0,0,200,100);host.surfaceChanged(surface.getHolder(),0,200,100);android.hardware.display.VirtualDisplay display=(android.hardware.display.VirtualDisplay)field(host,"display");assertNotNull(display);android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();display.getDisplay().getRealMetrics(metrics);assertEquals(136,metrics.densityDpi);assertEquals(200,(int)(Integer)field(host,"width"));assertEquals(100,(int)(Integer)field(host,"height"));assertEquals(1f,surface.getScaleX(),0f);assertEquals(1f,surface.getScaleY(),0f);}finally{host.close();owned.surface.release();owned.texture.release();}
 }
 private AppHost densityHost(boolean reject) throws Exception {
  AppHost host=new AppHost(activity);host.getChildAt(0).layout(0,0,200,100);android.hardware.display.VirtualDisplay display=org.robolectric.shadow.api.Shadow.newInstanceOf(android.hardware.display.VirtualDisplay.class);ResizeDisplay boundary=org.robolectric.shadow.api.Shadow.extract(display);boundary.reject=reject;boundary.appliedWidth=200;boundary.appliedHeight=100;Field f=AppHost.class.getDeclaredField("display");f.setAccessible(true);f.set(host,display);for(String name:new String[]{"width","height","dpi","displayId"}){f=AppHost.class.getDeclaredField(name);f.setAccessible(true);f.setInt(host,name.equals("width")?200:name.equals("height")?100:name.equals("dpi")?160:9);}return host;
 }
 private void releaseDensityHost(AppHost host) throws Exception {ReadySurface owned=org.robolectric.shadow.api.Shadow.extract(host.getChildAt(0));host.close();owned.surface.release();owned.texture.release();}
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void failedDensityResizeKeepsAppliedStateAndRetryRestoresPending85() throws Exception {
  AppHost host=densityHost(true);try{Object original=field(host,"display");uiScale(host,.85f);assertEquals(160,(int)(Integer)field(host,"dpi"));assertEquals(200,(int)(Integer)field(host,"width"));ResizeDisplay boundary=org.robolectric.shadow.api.Shadow.extract(original);assertTrue(boundary.attempts>0);boundary.reject=false;host.retry();assertEquals(136,boundary.appliedDpi);assertEquals(136,(int)(Integer)field(host,"dpi"));assertSame(original,field(host,"display"));assertEquals(9,host.displayId());uiScale(host,1f);assertEquals(160,boundary.appliedDpi);}finally{releaseDensityHost(host);}
 }
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void densityChangeCancelsGestureAndKeepsPixelCoordinatesAccurate() throws Exception {
  AppHost host=densityHost(false);try{SessionState state=(SessionState)field(host,"state");state.select("example.map");assertTrue(state.finish(state.begin(),true));input(host,0,40,20);drainTouch(host);uiScale(host,.85f);input(host,0,100,50);input(host,1,199,99);drainTouch(host);assertEquals(4,com.xy.launcher.ipc.CoreServiceClient.direct.size());assertEquals(0,directParams(0).getInt("action"));assertEquals(3,directParams(1).getInt("action"));assertEquals(0,directParams(2).getInt("action"));assertEquals(1,directParams(3).getInt("action"));assertEquals(100,directParams(2).getJSONArray("pointers").getJSONObject(0).getDouble("x"),0.001);assertEquals(50,directParams(2).getJSONArray("pointers").getJSONObject(0).getDouble("y"),0.001);assertEquals(199,directParams(3).getJSONArray("pointers").getJSONObject(0).getDouble("x"),0.001);assertEquals(9,directParams(3).getInt("displayId"));}finally{releaseDensityHost(host);}
 }
 @Test public void retryResendsKeyboardDisplayPolicyAfterServiceReconnect() throws Exception {
  AppHost host=new AppHost(activity);Field display=AppHost.class.getDeclaredField("displayId");display.setAccessible(true);display.setInt(host,9);com.xy.launcher.ipc.CoreServiceClient.commands.clear();host.retry();
  assertEquals("retry must restore keyboard routing after initially disconnected service",java.util.Arrays.asList("{\"command\":\"setDisplayImePolicy\",\"params\":{\"displayId\":9,\"policy\":0}}"),com.xy.launcher.ipc.CoreServiceClient.commands);host.close();
 }

 @Test public void destroyingDesktopDismissesItsOpenDialogs(){
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);button("桌面模式").performClick();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();assertTrue(dialog.isShowing());ModernDesktop.destroyed(activity);assertFalse("Activity destruction must release desktop-owned dialog windows",dialog.isShowing());
 }

 @Test public void failedFullscreenMustNotReactivateHiddenSecondApplication() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putBoolean("split",false).putString("second_package","example.removed").commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  AppHost hidden=(AppHost)field(desktop(),"secondHost");button("应用选项").performClick();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();dialog.getListView().performItemClick(null,1,1);
  java.util.concurrent.ExecutorService queue=(java.util.concurrent.ExecutorService)field(hidden,"worker");queue.submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();assertFalse("failed fullscreen must respect music-card mode",(Boolean)field(hidden,"active"));
 }

 @Test @Config(qualifiers="w960dp-h540dp-xhdpi") public void mapUsesFullHeightAndControlsKeepNormalType() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  View content=activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));content.layout(0,0,1920,1080);
  AppHost host=(AppHost)field(desktop(),"mapHost");assertTrue("map needs at least 740px height at head-unit resolution",host.getHeight()>=740);
  float scale=activity.getResources().getDisplayMetrics().scaledDensity;assertTrue("dock text should be normal size",button("左右交换").getTextSize()/scale<=13);
 }
 @Test public void manualLightThemeMustMatchOriginalDesktopEvenWhenSystemIsDark() throws Exception {
  activity.getSharedPreferences("launcher_prefs",0).edit().clear().putInt("theme_mode",1).putBoolean("light_mode",true).commit();
  android.content.res.Configuration config=new android.content.res.Configuration(activity.getResources().getConfiguration());config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_NO;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();int day=button("桌面模式").getCurrentTextColor();
  config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_YES;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());ModernDesktop.configured(activity);
  assertEquals("manual original light mode must win over system night",day,button("桌面模式").getCurrentTextColor());
 }
 private TextView[] tyreValues() throws Exception {return (TextView[])field(field(desktop(),"tyres"),"values");}
 private org.json.JSONObject pressures(int fl,int fr,int rl,int rr) throws Exception {return new org.json.JSONObject().put("fl",fl).put("fr",fr).put("rl",rl).put("rr",rr);}
 @Test public void tyreCardRebindsAfterOriginalNavbarDestroysSharedClient() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();TyreCard card=(TyreCard)field(desktop(),"tyres");com.xy.launcher.ipc.ICoreServiceListener old=com.xy.launcher.ipc.CoreServiceClient.listeners.get(0);com.xy.launcher.ipc.ICoreServiceCallback stale=com.xy.launcher.ipc.CoreServiceClient.requests.get(0);
  com.xy.launcher.ipc.CoreServiceClient.replaceInstance();card.performClick();assertSame(com.xy.launcher.ipc.CoreServiceClient.getInstance(),field(card,"client"));assertFalse(com.xy.launcher.ipc.CoreServiceClient.listeners.contains(old));assertEquals(2,com.xy.launcher.ipc.CoreServiceClient.requests.size());
  com.xy.launcher.ipc.CoreServiceClient.requests.get(1).onSuccess(pressures(250,251,252,253));stale.onSuccess(pressures(100,100,100,100));old.onConnectionChanged(false);Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("250 kPa",tyreValues()[0].getText().toString());
 }
 @Test public void tyreCardUsesRealReadingsClearsUnknownAndRejectsLateDisconnectedResponse() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();assertNotNull("second mode must include original tyre data",field(desktop(),"tyres"));
  com.xy.launcher.ipc.ICoreServiceCallback request=com.xy.launcher.ipc.CoreServiceClient.requests.get(0);request.onSuccess(pressures(245,0,-1,249));Shadows.shadowOf(Looper.getMainLooper()).idle();
  TextView[] value=tyreValues();assertEquals("245 kPa",value[0].getText().toString());assertEquals("-- kPa",value[1].getText().toString());assertEquals("-- kPa",value[2].getText().toString());assertEquals("249 kPa",value[3].getText().toString());
  com.xy.launcher.ipc.ICoreServiceListener listener=com.xy.launcher.ipc.CoreServiceClient.listeners.get(0);listener.onConnectionChanged(false);request.onSuccess(pressures(280,280,280,280));Shadows.shadowOf(Looper.getMainLooper()).idle();for(TextView text:value)assertEquals("-- kPa",text.getText().toString());
 }
 @Test public void tyreNotificationMustWinOverEarlierSnapshotAndStopMustReleaseListener() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();assertNotNull(field(desktop(),"tyres"));
  com.xy.launcher.ipc.CoreServiceClient.requests.get(0).onSuccess(pressures(230,231,232,233));((View)field(desktop(),"tyres")).performClick();com.xy.launcher.ipc.ICoreServiceCallback request=com.xy.launcher.ipc.CoreServiceClient.requests.get(1);com.xy.launcher.ipc.ICoreServiceListener listener=com.xy.launcher.ipc.CoreServiceClient.listeners.get(0);
  listener.onNotification("tyrePressureChanged",new org.json.JSONObject().put("area",1).put("value",251));request.onSuccess(pressures(240,241,242,243));Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("251 kPa",tyreValues()[0].getText().toString());assertEquals("241 kPa",tyreValues()[1].getText().toString());
  ModernDesktop.stopped(activity);assertTrue(com.xy.launcher.ipc.CoreServiceClient.listeners.isEmpty());request.onSuccess(pressures(290,290,290,290));Shadows.shadowOf(Looper.getMainLooper()).idle();for(TextView v:tyreValues())assertEquals("-- kPa",v.getText().toString());
 }
 @Test public void themeBroadcastTargetsOnlySelectedMapAndStopsWithDesktop() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package",Policy.CLONE).commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  AppHost host=(AppHost)field(desktop(),"mapHost");SessionState state=(SessionState)field(host,"state");assertTrue(state.finish(state.begin(),true));
  android.content.res.Configuration config=new android.content.res.Configuration(activity.getResources().getConfiguration());config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_YES;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());ModernDesktop.configured(activity);Shadows.shadowOf(Looper.getMainLooper()).idle();
  java.util.List<Intent> intents=Shadows.shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents();assertFalse("loaded AMap must receive theme request",intents.isEmpty());Intent intent=intents.get(intents.size()-1);
  assertEquals(Policy.CLONE,intent.getComponent().getPackageName());assertEquals("com.autonavi.amapauto.adapter.internal.AmapAutoBroadcastReceiver",intent.getComponent().getClassName());assertEquals(10048,intent.getIntExtra("KEY_TYPE",-1));assertEquals(2,intent.getIntExtra("EXTRA_DAY_NIGHT_MODE",-1));
  int count=intents.size();ModernDesktop.configured(activity);Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("same theme must not resend",count,intents.size());ModernDesktop.stopped(activity);Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6));assertEquals("hidden desktop must cancel theme retries",count,intents.size());
 }
 @Test public void otherMapsMustNotReceiveAmapThemeProtocol() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package","example.map").commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);AppHost host=(AppHost)field(desktop(),"mapHost");SessionState state=(SessionState)field(host,"state");state.finish(state.begin(),true);ModernDesktop.configured(activity);Shadows.shadowOf(Looper.getMainLooper()).idle();
  for(Intent intent:Shadows.shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents())assertNotEquals("AUTONAVI_STANDARD_BROADCAST_RECV",intent.getAction());
 }

 @Test public void disconnectedTyresRejectLateNotificationsAndOldSubscription() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  com.xy.launcher.ipc.ICoreServiceListener old=com.xy.launcher.ipc.CoreServiceClient.listeners.get(0);
  old.onConnectionChanged(false);old.onNotification("tyrePressureChanged",new org.json.JSONObject().put("area",1).put("value",251));Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("-- kPa",tyreValues()[0].getText().toString());
  ModernDesktop.stopped(activity);ModernDesktop.resumed(activity);
  com.xy.launcher.ipc.CoreServiceClient.requests.get(com.xy.launcher.ipc.CoreServiceClient.requests.size()-1).onSuccess(pressures(245,246,247,248));
  old.onConnectionChanged(false);old.onNotification("tyrePressureChanged",new org.json.JSONObject().put("area",1).put("value",299));Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("245 kPa",tyreValues()[0].getText().toString());
 }
 @Test public void changingMapCancelsThemeRetriesEvenWhenNewMapNeverStarts() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package",Policy.CLONE).commit();
  PackageInfo pkg=new PackageInfo();pkg.packageName="example.map";pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;pkg.applicationInfo.nonLocalizedLabel="Example Map";Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);
  ResolveInfo resolved=new ResolveInfo();resolved.activityInfo=new ActivityInfo();resolved.activityInfo.packageName=pkg.packageName;resolved.activityInfo.name="example.map.Main";resolved.activityInfo.applicationInfo=pkg.applicationInfo;Shadows.shadowOf(activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),resolved);
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);AppHost host=(AppHost)field(desktop(),"mapHost");SessionState state=(SessionState)field(host,"state");state.finish(state.begin(),true);ModernDesktop.configured(activity);Shadows.shadowOf(Looper.getMainLooper()).idle();
  java.util.List<Intent> intents=Shadows.shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents();int count=intents.size();assertTrue(count>0);
  button("选地图").performClick();ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null,0,0);assertEquals("example.map",activity.getSharedPreferences("mode2_prefs",0).getString("map_package",""));Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6));assertEquals("old map retries cancelled",count,intents.size());
 }
 @Test public void appearanceChangeRefreshesOriginalBarsAndAutoUsesSystem() throws Exception {
  com.xy.launcher.NavBarService service=new com.xy.launcher.NavBarService();com.xy.launcher.NavBarService.u1=service;
  try{activity.getSharedPreferences("launcher_prefs",0).edit().putInt("theme_mode",0).putBoolean("light_mode",false).commit();android.content.res.Configuration config=new android.content.res.Configuration(activity.getResources().getConfiguration());config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_NO;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
   Method appearance=ModernDesktop.class.getDeclaredMethod("appearanceDialog");appearance.setAccessible(true);appearance.invoke(desktop());ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null,2,2);
   assertTrue("automatic mode writes system day",activity.getSharedPreferences("launcher_prefs",0).getBoolean("light_mode",false));assertTrue("original bars refreshed",service.refreshes>0);assertTrue(service.light);
   appearance.invoke(desktop());ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null,0,0);assertFalse(service.light);
  }finally{com.xy.launcher.NavBarService.u1=null;}
 }
 @Test public void mapAvoidsOriginalTopTouchStrip() throws Exception {
  com.xy.launcher.NavBarService.u1=new com.xy.launcher.NavBarService();try{int[] insets=LegacyStyle.safeInsets(activity,activity.findViewById(android.R.id.content));assertTrue("original 50dp touch zone must remain outside map",insets[1]>=Math.round(50*activity.getResources().getDisplayMetrics().density));}finally{com.xy.launcher.NavBarService.u1=null;}
 }

 @Test public void notificationQueuedBeforeRestartCannotContaminateFreshSnapshot() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  android.os.Handler main=new android.os.Handler(Looper.getMainLooper());main.post(()->{try{for(com.xy.launcher.ipc.ICoreServiceListener current:new java.util.ArrayList<>(com.xy.launcher.ipc.CoreServiceClient.listeners))current.onNotification("tyrePressureChanged",new org.json.JSONObject().put("area",1).put("value",299));}catch(Exception e){throw new RuntimeException(e);}});
  ModernDesktop.stopped(activity);ModernDesktop.resumed(activity);Shadows.shadowOf(Looper.getMainLooper()).idle();
  com.xy.launcher.ipc.CoreServiceClient.requests.get(com.xy.launcher.ipc.CoreServiceClient.requests.size()-1).onSuccess(pressures(245,246,247,248));Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("fresh snapshot wins against previous subscription dispatcher", "245 kPa",tyreValues()[0].getText().toString());
 }
 @Test public void embeddedEditorKeyboardDoesNotResizeItsHostAndClassicRestoresWindowMode() throws Exception {
  int original=android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN|android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
  activity.getWindow().setSoftInputMode(original);
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  assertEquals(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,activity.getWindow().getAttributes().softInputMode&android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST);
  button("原版设置").performClick();
  assertEquals(original,activity.getWindow().getAttributes().softInputMode);
 }

 private void finishLaunchWorker(AppHost host)throws Exception{((java.util.concurrent.ExecutorService)field(host,"worker")).submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();}
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void startupAdbDelayRecoversWithoutManualRetry()throws Exception{
  AppHost host=densityHost(false);try{o.na.result=null;host.select(Policy.CLONE);finishLaunchWorker(host);assertFalse(host.isStarted());o.na.result="Status: ok";Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));finishLaunchWorker(host);assertTrue("map recovers once ADB becomes ready",host.isStarted());}finally{releaseDensityHost(host);}
 }
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void pendingStartupRetryCannotReclaimTaskAfterLeaving()throws Exception{
  AppHost host=densityHost(false);try{o.na.result=null;host.select(Policy.CLONE);finishLaunchWorker(host);host.setActive(false);int count=o.na.commands.size();o.na.result="Status: ok";Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10));finishLaunchWorker(host);assertEquals(count,o.na.commands.size());assertFalse(host.isStarted());}finally{releaseDensityHost(host);}
 }
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void permanentLaunchErrorIsNotRetried()throws Exception{
  AppHost host=densityHost(false);try{o.na.result="Error: Permission Denial";host.select(Policy.CLONE);finishLaunchWorker(host);int count=o.na.commands.size();Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30));finishLaunchWorker(host);assertEquals(count,o.na.commands.size());assertFalse(host.isStarted());}finally{releaseDensityHost(host);}
 }

 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void packageReplacementRefreshesEmbeddedTaskWithoutManualRetry()throws Exception{
  AppHost host=densityHost(false);try{host.select(Policy.CLONE);finishLaunchWorker(host);assertTrue(host.isStarted());int count=o.na.commands.size();activity.sendBroadcast(new Intent(Intent.ACTION_PACKAGE_REPLACED,android.net.Uri.parse("package:"+Policy.CLONE)));Shadows.shadowOf(Looper.getMainLooper()).idle();finishLaunchWorker(host);assertTrue("replace must relaunch the removed Activity",o.na.commands.size()>count);assertTrue(host.isStarted());}finally{releaseDensityHost(host);}
 }

 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void unavailableAdbStopsAfterThreeAutomaticRetries()throws Exception{
  AppHost host=densityHost(false);try{o.na.result=null;host.select(Policy.CLONE);finishLaunchWorker(host);for(int i=0;i<3;i++){Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5));finishLaunchWorker(host);}int count=o.na.commands.size();assertEquals(4,count);Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30));finishLaunchWorker(host);assertEquals(count,o.na.commands.size());assertFalse(host.isStarted());assertTrue(((TextView)field(host,"message")).getText().toString().contains("ADB"));}finally{releaseDensityHost(host);}
 }

 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void firstDesktopWaitsForCmdToolsInitialization()throws Exception{
  AppHost host=densityHost(false);try{o.na.failure=new IllegalStateException("CmdTools未初始化，请先调用initialize()");host.select(Policy.CLONE);finishLaunchWorker(host);assertFalse(host.isStarted());o.na.failure=null;Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));finishLaunchWorker(host);assertTrue("initialization race must recover automatically",host.isStarted());}finally{o.na.failure=null;releaseDensityHost(host);}
 }
 @Test public void cloneDefaultSeedsLegacyCardWhenEmpty(){
  installCloneLauncher();
  assertEquals(Policy.CLONE,MapBridge.selected(activity));
  assertEquals(Policy.CLONE+"/com.autonavi.amapauto.MainMapActivity",activity.getSharedPreferences("pip_manager_prefs",0).getString("pip_right_app",null));
 }
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void dividerDragDefersVirtualDisplayResizeUntilRelease()throws Exception{
  AppHost host=densityHost(false);try{
   Object display=field(host,"display");ResizeDisplay boundary=org.robolectric.shadow.api.Shadow.extract(display);
   host.setResizing(true);
   host.getChildAt(0).layout(0,0,300,100);host.surfaceChanged(((SurfaceView)host.getChildAt(0)).getHolder(),0,300,100);
   host.getChildAt(0).layout(0,0,360,100);host.surfaceChanged(((SurfaceView)host.getChildAt(0)).getHolder(),0,360,100);
   assertEquals("拖动分割线期间不应高频触发 resize",0,boundary.attempts);
   host.setResizing(false);
   assertEquals("松手后应一次性按最终尺寸 resize",1,boundary.attempts);
   assertEquals(360,boundary.appliedWidth);
  }finally{releaseDensityHost(host);}
 }
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void repeatedResizeFailureRecreatesDamagedDisplayAndRelaunches()throws Exception{
  AppHost host=densityHost(true);try{
   host.select(Policy.CLONE);finishLaunchWorker(host);assertTrue(host.isStarted());
   Object damaged=field(host,"display");o.na.commands.clear();
   host.getChildAt(0).layout(0,0,320,100);host.surfaceChanged(((SurfaceView)host.getChildAt(0)).getHolder(),0,320,100);
   assertSame("首次瞬时失败保留原显示区供重试",damaged,field(host,"display"));
   host.getChildAt(0).layout(0,0,340,100);host.surfaceChanged(((SurfaceView)host.getChildAt(0)).getHolder(),0,340,100);
   finishLaunchWorker(host);
   assertNotSame("连续失败说明句柄已损坏，自动重建必须释放并创建新显示区",damaged,field(host,"display"));
   assertEquals(340,(int)(Integer)field(host,"width"));
   assertTrue("重建新显示区后必须重置启动态并将应用拉到新 displayId",!o.na.commands.isEmpty()&&o.na.commands.get(o.na.commands.size()-1).contains("--display "+host.displayId()));
   assertTrue(host.isStarted());
  }finally{releaseDensityHost(host);}
 }
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void navigateAdbUnreadyShowsFailureToast()throws Exception{
  AppHost host=densityHost(false);try{
   host.select(Policy.CLONE);finishLaunchWorker(host);assertTrue(host.isStarted());
   o.na.result="CmdTools未初始化，请先调用initialize()";
   host.navigate("androidauto://navi2SpecialDest?sourceApplication=com.xy.launcher&dest=home");
   finishLaunchWorker(host);
   assertEquals("地图未能打开收藏地点，请在高德内设置回家/公司",org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
  }finally{o.na.result="Status: ok";releaseDensityHost(host);}
 }
 @Test public void uninstallingCurrentMapFallsBackToInstalledMap()throws Exception{
  installCloneLauncher();installLaneLauncher();
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package",Policy.LANE_GUIDE).commit();
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  assertEquals(Policy.LANE_GUIDE,field(desktop(),"mapPackage"));
  Shadows.shadowOf(activity.getPackageManager()).removePackage(Policy.LANE_GUIDE);
  Intent removed=new Intent(Intent.ACTION_PACKAGE_REMOVED,android.net.Uri.parse("package:"+Policy.LANE_GUIDE));
  removed.putExtra(Intent.EXTRA_REPLACING,false);
  activity.sendBroadcast(removed);Shadows.shadowOf(Looper.getMainLooper()).idle();
  assertEquals("当前地图被卸载后应自动回退到已安装的备选地图",Policy.CLONE,field(desktop(),"mapPackage"));
  assertEquals(Policy.CLONE,activity.getSharedPreferences("mode2_prefs",0).getString("map_package",""));
 }

}
