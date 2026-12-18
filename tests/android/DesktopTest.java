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
 @Before public void setup(){o.na.result="Status: ok";o.na.failure=null;o.na.commands.clear();MediaCard.resetDefaultMusicCheck();lifecycle=Robolectric.buildActivity(Activity.class).setup();activity=lifecycle.get();activity.getSharedPreferences("launcher_prefs",0).edit().clear().commit();activity.getSharedPreferences("mode2_prefs",0).edit().clear().commit();activity.getSharedPreferences("pip_manager_prefs",0).edit().clear().commit();com.xy.launcher.ipc.CoreServiceClient.requests.clear();com.xy.launcher.ipc.CoreServiceClient.parameters.clear();com.xy.launcher.ipc.CoreServiceClient.commands.clear();com.xy.launcher.ipc.CoreServiceClient.direct.clear();com.xy.launcher.ipc.CoreServiceClient.connected=true;com.xy.launcher.ipc.CoreServiceClient.rejectDirectOnce=false;com.xy.launcher.ipc.CoreServiceClient.asyncRejectDirectOnce=false;com.xy.launcher.ipc.CoreServiceClient.listeners.clear();}
 @After public void cleanup(){ModernDesktop.destroyed(activity);LegacyPip.mode(activity,false);LegacyPip.desktopReturned(activity);LegacyPip.restoreBarsIfHidden();lifecycle.pause().stop().destroy();}
 private TextView find(View view,String label){if(view instanceof TextView&&label.contentEquals(((TextView)view).getText()))return (TextView)view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=group.getChildCount()-1;i>=0;i--){View child=group.getChildAt(i);if(child.getVisibility()!=View.VISIBLE)continue;TextView got=find(child,label);if(got!=null)return got;}}return null;}
 private View findDesc(View view,String desc){if(view.getContentDescription()!=null&&desc.contentEquals(view.getContentDescription()))return view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=group.getChildCount()-1;i>=0;i--){View child=group.getChildAt(i);if(child.getVisibility()!=View.VISIBLE)continue;View got=findDesc(child,desc);if(got!=null)return got;}}return null;}
 private TextView button(String label){TextView view=find(activity.findViewById(android.R.id.content),label);assertNotNull("button: "+label,view);return view;}
 private void chooseModern(){try{desktop().switchToPage(1,false);}catch(Exception e){throw new RuntimeException(e);}}
 private void chooseClassic(){try{desktop().switchToPage(0,false);}catch(Exception e){throw new RuntimeException(e);}}
 private void openSettingsItem(String prefix){View btn=findDesc(activity.findViewById(android.R.id.content),"设置");assertNotNull("settings button",btn);btn.performClick();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();assertNotNull("settings dialog",dialog);ListView list=dialog.getListView();int idx=-1;for(int i=0;i<list.getAdapter().getCount();i++)if(list.getAdapter().getItem(i).toString().startsWith(prefix)){idx=i;break;}assertTrue("settings item: "+prefix,idx>=0);list.performItemClick(null,idx,idx);}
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
  lifecycle.pause().stop().destroy();lifecycle=(ActivityController)Robolectric.buildActivity(OriginalHostActivity.class).setup();activity=lifecycle.get();activity.getSharedPreferences("mode2_prefs",0).edit().clear().commit();
  FrameLayout original=new FrameLayout(activity);activity.setContentView(original);View wallpaper=new View(activity),clock=new View(activity),pip=new View(activity),widgets=new View(activity),vehicle=new View(activity);
  View[] all={wallpaper,clock,pip,widgets,vehicle};for(int i=0;i<all.length;i++){all[i].setId(101+i);original.addView(all[i],new FrameLayout.LayoutParams(-1,-1));}
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);ModernDesktop ui=desktop();DesktopPager pager=(DesktopPager)field(ui,"pager");
  assertSame("原版时钟应无损收拢进 page0",pager.page0,clock.getParent());
  assertSame("原版小组件应无损收拢进 page0",pager.page0,widgets.getParent());
  assertSame("原版画中画应无损收拢进 page0",pager.page0,pip.getParent());
  assertSame("收拢后 findViewById 必须仍可命中防悬浮窗回退",widgets,activity.findViewById(104));
  assertTrue("车控浮层保持在翻页容器之上",original.indexOfChild(pager)<original.indexOfChild(vehicle));
  original.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));original.layout(0,0,1920,1080);
  chooseModern();
  assertEquals("切至第 2 页后 page0 应置 INVISIBLE 跳过绘制",View.INVISIBLE,pager.page0.getVisibility());
  assertEquals("切至第 2 页后 page0 应停放在屏幕外防止双指误判",1920f,pager.page0.getTranslationX(),0.01f);
  assertEquals(View.VISIBLE,wallpaper.getVisibility());assertEquals(View.VISIBLE,vehicle.getVisibility());
  openSettingsItem("返回第 1 页");
  assertEquals(View.VISIBLE,pager.page0.getVisibility());
  assertEquals(0f,pager.page0.getTranslationX(),0.01f);
  assertEquals("第 1 页落定时第 2 页 SurfaceView 祖先链保持 VISIBLE",View.VISIBLE,((View)field(ui,"mapHost")).getVisibility());
  assertNull("第 1 页落定时离屏第 2 页 UI 按钮不可被可见树查到",find(activity.findViewById(android.R.id.content),"应用分屏"));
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
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();DesktopPager pager=(DesktopPager)field(desktop(),"pager");assertSame("use the real original wallpaper parent",original,pager.getParent());assertTrue("vehicle overlay stays above pager",original.indexOfChild(pager)<original.indexOfChild(layers[4]));
  original.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));original.layout(0,0,1920,1080);
  tap(original,40,400);assertEquals("offscreen invisible page0 widgets cannot receive input",0,oldClicks[0]);layers[4].setVisibility(View.VISIBLE);original.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));original.layout(0,0,1920,1080);tap(original,40,400);assertEquals("original vehicle overlay remains interactive",1,vehicleClicks[0]);layers[4].setVisibility(View.GONE);
  openSettingsItem("返回第 1 页");tap(original,40,400);assertEquals("classic widgets regain their inputs",1,oldClicks[0]);
 }
 private void tap(View target,float x,float y){MotionEvent down=MotionEvent.obtain(1,1,MotionEvent.ACTION_DOWN,x,y,0),up=MotionEvent.obtain(1,2,MotionEvent.ACTION_UP,x,y,0);target.dispatchTouchEvent(down);target.dispatchTouchEvent(up);Shadows.shadowOf(Looper.getMainLooper()).idle();down.recycle();up.recycle();}

 @Test public void defaultRatioChoiceRestoresOriginalWeightsAndSurvivesRestart() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putFloat("map_ratio",0.5f).putBoolean("swapped",true).commit();
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();openSettingsItem("地图与应用比例");
  AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();ListView list=dialog.getListView();int index=-1;
  for(int n=0;n<list.getAdapter().getCount();n++)if(list.getAdapter().getItem(n).toString().contains("默认比例"))index=n;
  assertTrue("ratio picker must include default",index>=0);list.performItemClick(null,index,index);
  assertEquals(Policy.DEFAULT_RATIO,activity.getSharedPreferences("mode2_prefs",0).getFloat("map_ratio",0),0.00001f);
  assertEquals(Policy.DEFAULT_RATIO,((LinearLayout.LayoutParams)((View)field(desktop(),"mapPanel")).getLayoutParams()).weight,0.00001f);
  assertTrue(activity.getSharedPreferences("mode2_prefs",0).getBoolean("swapped",false));
  ModernDesktop.destroyed(activity);ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  assertEquals(Policy.DEFAULT_RATIO,(Float)field(desktop(),"ratio"),0.00001f);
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
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(61));assertEquals("等待播放进度",((TextView)field(card,"lyric")).getText().toString());assertEquals("--:-- / --:--",((TextView)field(card,"progressTime")).getText().toString());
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
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();openSettingsItem("返回第 1 页");
  assertEquals("modern",activity.getSharedPreferences("mode2_prefs",0).getString("desktop_mode",""));
 }
 @Test public void returningToClassicRespectsLatestOriginalClockPreference() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  Field instances=ModernDesktop.class.getDeclaredField("instances");instances.setAccessible(true);Object ui=((java.util.Map<?,?>)instances.get(null)).get(activity);
  TextView originalClock=new TextView(activity);Field clock=ModernDesktop.class.getDeclaredField("originalClock");clock.setAccessible(true);clock.set(ui,originalClock);
  for(boolean showClock:new boolean[]{false,true}){
   chooseModern();openSettingsItem("返回第 1 页");
   activity.getSharedPreferences("launcher_prefs",0).edit().putBoolean("clock_visible",showClock).commit();
   originalClock.setVisibility(showClock?View.VISIBLE:View.GONE);
   ModernDesktop.stopped(activity);activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","classic").commit();ModernDesktop.resumed(activity);
   assertEquals("original clock choice survives returning to classic",showClock?View.VISIBLE:View.GONE,originalClock.getVisibility());
  }
 }
 @Test public void modernHasMapExpandAndLayoutFitsHeadUnit(){
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  View content=activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));content.layout(0,0,1920,1080);
  TextView expand=button("放大");assertTrue(expand.getHeight()>0);expand.performClick();assertNotNull(button("还原"));button("还原").performClick();assertNotNull(button("放大"));
  openSettingsItem("地图与应用比例");AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();dialog.getListView().performItemClick(null,3,3);assertEquals(0.5f,activity.getSharedPreferences("mode2_prefs",0).getFloat("map_ratio",0),0.001f);
 }
 @Test public void persistedSplitHasRecoveryForSecondApplication(){
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putBoolean("split",true).putString("second_package","example.music").commit();
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  button("应用选项").performClick();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();ListView choices=dialog.getListView();assertEquals("重试第二应用",choices.getAdapter().getItem(0));assertEquals("全屏打开第二应用",choices.getAdapter().getItem(1));
 }
 @Test public void mapChoiceInModernSyncsClassicCardAndShortcuts() throws Exception {
  activity.getSharedPreferences("launcher_prefs",0).edit().putString("map_app_package","com.byd.automap").commit();
  PackageInfo pkg=new PackageInfo();pkg.packageName="example.map";pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;pkg.applicationInfo.nonLocalizedLabel="Example Map";
  Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);
  ResolveInfo resolved=new ResolveInfo();resolved.activityInfo=new ActivityInfo();resolved.activityInfo.packageName=pkg.packageName;resolved.activityInfo.name="example.map.Main";resolved.activityInfo.applicationInfo=pkg.applicationInfo;
  Shadows.shadowOf(activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),resolved);
  Shadows.shadowOf(activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg.packageName),resolved);
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();button("选地图").performClick();
  AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();dialog.getListView().performItemClick(null,0,0);
  assertEquals("example.map",activity.getSharedPreferences("mode2_prefs",0).getString("map_package",""));
  assertEquals("example.map",activity.getSharedPreferences("launcher_prefs",0).getString("map_app_package",""));
  assertTrue(MapBridge.openClone(activity));drainExternalOpen();
  org.robolectric.shadows.ShadowActivity.IntentForResult opened=Shadows.shadowOf(activity).getNextStartedActivityForResult();
  assertNotNull(opened);assertEquals("example.map",opened.intent.getPackage());
  assertTrue(MapBridge.navigateClone(activity,"home"));drainExternalOpen();
  org.robolectric.shadows.ShadowActivity.IntentForResult home=Shadows.shadowOf(activity).getNextStartedActivityForResult();
  assertNotNull(home);assertEquals("example.map",home.intent.getPackage());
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
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();int day=button("回家").getCurrentTextColor();AppHost original=(AppHost)field(desktop(),"mapHost");
  config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_YES;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());ModernDesktop.resumed(activity);
  assertNotEquals("system night mode must recolor controls",day,button("回家").getCurrentTextColor());assertSame("theme changes must preserve navigation display",original,field(desktop(),"mapHost"));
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
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();findDesc(activity.findViewById(android.R.id.content),"设置").performClick();AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();assertTrue(dialog.isShowing());ModernDesktop.destroyed(activity);assertFalse("Activity destruction must release desktop-owned dialog windows",dialog.isShowing());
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
  float scale=activity.getResources().getDisplayMetrics().scaledDensity;assertTrue("map bar text should stay compact",button("回家").getTextSize()/scale<=13);
 }
 @Test public void manualLightThemeMustMatchOriginalDesktopEvenWhenSystemIsDark() throws Exception {
  activity.getSharedPreferences("launcher_prefs",0).edit().clear().putInt("theme_mode",1).putBoolean("light_mode",true).commit();
  android.content.res.Configuration config=new android.content.res.Configuration(activity.getResources().getConfiguration());config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_NO;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();int day=button("回家").getCurrentTextColor();
  config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_YES;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());ModernDesktop.configured(activity);
  assertEquals("manual original light mode must win over system night",day,button("回家").getCurrentTextColor());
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
  openSettingsItem("返回第 1 页");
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

 private void swipe(View target,float fromX,float toX,float y){
  long t=SystemClock.uptimeMillis();
  MotionEvent down=MotionEvent.obtain(t,t,MotionEvent.ACTION_DOWN,fromX,y,0);
  target.dispatchTouchEvent(down);down.recycle();
  int steps=6;
  for(int i=1;i<=steps;i++){
   float x=fromX+(toX-fromX)*i/steps;
   MotionEvent move=MotionEvent.obtain(t,t+i*16L,MotionEvent.ACTION_MOVE,x,y,0);
   target.dispatchTouchEvent(move);move.recycle();
  }
  MotionEvent up=MotionEvent.obtain(t,t+(steps+1)*16L,MotionEvent.ACTION_UP,toX,y,0);
  target.dispatchTouchEvent(up);up.recycle();
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
 }

 @Test @Config(qualifiers="w960dp-h540dp-xhdpi") public void bidirectionalCircularSwipeSwitchesPagesAndPersistsMode() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  View content=activity.findViewById(android.R.id.content);
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  content.layout(0,0,1920,1080);
  DesktopPager pager=(DesktopPager)field(desktop(),"pager");
  assertEquals("首次冷启动默认停留在第 1 页",0,pager.currentPage());
  // 第 1 页向左滑超过 22% 宽度 -> 翻到第 2 页
  swipe(pager,1400,600,400);
  assertEquals("左滑应进入第 2 页",1,pager.currentPage());
  assertEquals("modern",activity.getSharedPreferences("mode2_prefs",0).getString("desktop_mode",""));
  assertEquals(0f,pager.page1.getTranslationX(),0.001f);
  assertEquals(1920f,pager.page0.getTranslationX(),0.001f);
  // 第 2 页在 44dp 融色地图底条上继续向左滑 -> 循环回第 1 页
  View mapBar=(View)field(desktop(),"mapBar");
  android.graphics.Rect barRect=new android.graphics.Rect();mapBar.getDrawingRect(barRect);pager.offsetDescendantRectToMyCoords(mapBar,barRect);
  swipe(pager,1200,400,barRect.centerY());
  assertEquals("第 2 页继续左滑应循环回第 1 页",0,pager.currentPage());
  assertEquals("classic",activity.getSharedPreferences("mode2_prefs",0).getString("desktop_mode",""));
  // 再次翻回第 2 页后向右滑也应回到第 1 页
  swipe(pager,1400,600,400);
  assertEquals(1,pager.currentPage());
  swipe(pager,400,1200,barRect.centerY());
  assertEquals("第 2 页右滑也应回到第 1 页",0,pager.currentPage());
 }

 @Test public void abnormalTyrePressureHighlightsCellAndToggleHidesBar() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  com.xy.launcher.ipc.CoreServiceClient.requests.get(0).onSuccess(pressures(245,198,292,248));
  Shadows.shadowOf(Looper.getMainLooper()).idle();
  View[] cells=(View[])field(field(desktop(),"tyres"),"cells");
  assertEquals("tyre-cell",cells[0].getTag());
  assertEquals("低于 210 kPa 触发异常红框预警","tyre-cell-warn",cells[1].getTag());
  assertEquals("高于 280 kPa 触发异常红框预警","tyre-cell-warn",cells[2].getTag());
  assertEquals("tyre-cell",cells[3].getTag());
  openSettingsItem("隐藏右侧胎压条");
  assertEquals(View.GONE,((View)field(desktop(),"tyres")).getVisibility());
  assertFalse(activity.getSharedPreferences("mode2_prefs",0).getBoolean("show_tyres",true));
  openSettingsItem("显示右侧胎压条");
  assertEquals(View.VISIBLE,((View)field(desktop(),"tyres")).getVisibility());
 }

 @Test public void dispatchTouchBypassesTwoFingerInMapHostAndDelegatesThreeFingers() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  View content=activity.findViewById(android.R.id.content);
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  content.layout(0,0,1920,1080);
  AppHost map=(AppHost)field(desktop(),"mapHost");
  int[] loc=new int[2];map.getLocationInWindow(loc);
  MotionEvent.PointerProperties[] p2={new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties()};p2[0].id=0;p2[1].id=1;
  MotionEvent.PointerCoords[] c2={new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()};
  c2[0].x=loc[0]+80;c2[0].y=loc[1]+80;c2[1].x=loc[0]+200;c2[1].y=loc[1]+160;
  MotionEvent twoDown=MotionEvent.obtain(10,10,MotionEvent.ACTION_POINTER_DOWN|(1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,p2,c2,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
  try{
   ModernDesktop.dispatchTouch(activity,twoDown);
   assertTrue("第 2 页地图区双指应开启直透标志绕过原版 60dp 劫持",(Boolean)field(desktop(),"twoFingerBypass"));
  }finally{twoDown.recycle();}
  MotionEvent.PointerProperties[] p3={new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties(),new MotionEvent.PointerProperties()};
  MotionEvent.PointerCoords[] c3={new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()};
  for(int i=0;i<3;i++){p3[i].id=i;c3[i].x=loc[0]+100+i*40;c3[i].y=loc[1]+100;}
  MotionEvent threeDown=MotionEvent.obtain(10,20,MotionEvent.ACTION_POINTER_DOWN|(2<<MotionEvent.ACTION_POINTER_INDEX_SHIFT),3,p3,c3,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
  try{
   assertFalse("三指手势必须交还原版 MainActivity 处理空调风量/温度",ModernDesktop.dispatchTouch(activity,threeDown));
   assertFalse((Boolean)field(desktop(),"twoFingerBypass"));
  }finally{threeDown.recycle();}
  // 侧翼栏（非地图区）双指也必须走直透，防止越界误触原版 60dp PiP 开关
  MotionEvent.PointerCoords[] sideCoords={new MotionEvent.PointerCoords(),new MotionEvent.PointerCoords()};
  sideCoords[0].x=1700;sideCoords[0].y=300;sideCoords[1].x=1760;sideCoords[1].y=380;
  MotionEvent sideTwo=MotionEvent.obtain(20,20,MotionEvent.ACTION_POINTER_DOWN|(1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,p2,sideCoords,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
  try{
   ModernDesktop.dispatchTouch(activity,sideTwo);
   assertTrue("第 2 页侧翼区双指也应直透 Window 防止误弹旧版 PiP",(Boolean)field(desktop(),"twoFingerBypass"));
  }finally{sideTwo.recycle();}
 }

 @Test @Config(qualifiers="w960dp-h540dp-xhdpi") public void collapsedOrEmptyPipContainerNeverBlocksPage0SwipeOrDoubleTap() throws Exception {
  lifecycle.pause().stop().destroy();lifecycle=(ActivityController)Robolectric.buildActivity(OriginalHostActivity.class).setup();activity=lifecycle.get();activity.getSharedPreferences("mode2_prefs",0).edit().clear().commit();
  FrameLayout original=new FrameLayout(activity);activity.setContentView(original);
  View wp=new View(activity),clock=new View(activity),widgets=new View(activity),vehicle=new View(activity);
  FrameLayout pipContainer=new FrameLayout(activity);
  wp.setId(101);clock.setId(102);pipContainer.setId(103);widgets.setId(104);vehicle.setId(105);
  original.addView(wp,new FrameLayout.LayoutParams(-1,-1));
  original.addView(clock,new FrameLayout.LayoutParams(200,100));
  original.addView(pipContainer,new FrameLayout.LayoutParams(-1,-1));
  original.addView(widgets,new FrameLayout.LayoutParams(400,100,Gravity.BOTTOM));
  original.addView(vehicle,new FrameLayout.LayoutParams(-1,-1));vehicle.setVisibility(View.GONE);
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  original.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  original.layout(0,0,1920,1080);
  DesktopPager pager=(DesktopPager)field(desktop(),"pager");
  // 1) 原版关闭 PiP 后外层 pip_container 仍为 VISIBLE 空壳 -> 不得阻塞全屏左滑翻页
  swipe(pager,1200,500,400);
  assertEquals("空壳 VISIBLE pip_container 不得锁死第 1 页翻页",1,pager.currentPage());
  chooseClassic();
  // 2) 原版双指上滑收起 PiP（内部 pip_dual_root alpha=0f + translationX=width+64dp）-> 同样不得阻塞翻页
  View pipRoot=new View(activity);pipRoot.setAlpha(0f);pipRoot.setTranslationX(2048f);
  pipContainer.addView(pipRoot,new FrameLayout.LayoutParams(-1,-1));
  original.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  original.layout(0,0,1920,1080);
  swipe(pager,1200,500,400);
  assertEquals("已收起的 pip_dual_root 不得锁死第 1 页翻页",1,pager.currentPage());
 }

 public static class FakeObfuscatedRv extends FrameLayout {
  int cacheSize=-1;
  FakeObfuscatedRv(Context c){super(c);}
  public void setItemViewCacheSize(int size){cacheSize=size;}
 }
 public static class FakeObfuscatedPager extends FrameLayout {
  public boolean \u038e=true;
  int offscreenLimit=1;
  FakeObfuscatedPager(Context c){super(c);addView(new FakeObfuscatedRv(c));}
  public void setUserInputEnabled(boolean v){\u038e=v;}
  public void setOffscreenPageLimit(int limit){offscreenLimit=limit;}
 }
 @Test public void wallpaperLockAndOptimizeSupportR8ObfuscatedViewPager2() throws Exception {
  lifecycle.pause().stop().destroy();lifecycle=(ActivityController)Robolectric.buildActivity(OriginalHostActivity.class).setup();activity=lifecycle.get();activity.getSharedPreferences("mode2_prefs",0).edit().clear().commit();
  FrameLayout original=new FrameLayout(activity);activity.setContentView(original);
  FakeObfuscatedPager wp=new FakeObfuscatedPager(activity);wp.setId(101);
  original.addView(wp,new FrameLayout.LayoutParams(-1,-1));
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  assertFalse("通过真实混淆字段 Ύ 探测并成功关闭 ViewPager2 滑动",wp.\u038e);
  // 模拟原版 o/ag：在 wallpaperReady 返回后原地把 offscreenLimit 覆写为 1
  ModernDesktop.wallpaperReady(activity);
  wp.setOffscreenPageLimit(1);
  Shadows.shadowOf(Looper.getMainLooper()).idle();
  assertEquals("延迟执行的 optimizePager 必须在原版覆写后压回 -1",-1,wp.offscreenLimit);
  assertEquals("内部 RecyclerView 缓存必须压为 0",0,((FakeObfuscatedRv)wp.getChildAt(0)).cacheSize);
 }

 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void foregroundPageSwitchKeepsStartedDisplayWithoutRelaunchOrOverlay() throws Exception {
  AppHost host=densityHost(false);
  try{
   host.select(Policy.CLONE);finishLaunchWorker(host);
   assertTrue(host.isStarted());
   assertEquals(View.GONE,((View)field(host,"message")).getVisibility());
   o.na.commands.clear();
   // 前台从第 2 页切回第 1 页再切回第 2 页（未经历 desktopStopped）
   host.setActive(false);
   host.setActive(true);
   finishLaunchWorker(host);
   assertTrue("前台双页切换应保持已启动态不触发遮罩",host.isStarted());
   assertEquals(View.GONE,((View)field(host,"message")).getVisibility());
   assertTrue("前台双页切换不得白跑阻塞式 am start-activity",o.na.commands.isEmpty());
  }finally{releaseDensityHost(host);}
 }

 @Test @Config(qualifiers="w960dp-h540dp-xhdpi") public void draggingFromPage0ToPage1ShowsSideChromeWithoutJumping() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  View content=activity.findViewById(android.R.id.content);
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  content.layout(0,0,1920,1080);
  DesktopPager pager=(DesktopPager)field(desktop(),"pager");
  // 从第 1 页向左拖 200px 但暂不松手（此时 modern 仍为 false）
  long t=SystemClock.uptimeMillis();
  MotionEvent d=MotionEvent.obtain(t,t,MotionEvent.ACTION_DOWN,1400,400,0);
  MotionEvent m=MotionEvent.obtain(t,t+16,MotionEvent.ACTION_MOVE,1100,400,0);
  pager.dispatchTouchEvent(d);pager.dispatchTouchEvent(m);
  d.recycle();m.recycle();
  assertEquals("进场拖动过程中音乐主卡必须可见不空白",View.VISIBLE,((View)field(desktop(),"media")).getVisibility());
  assertEquals("进场拖动过程中胎压条必须可见不顶跳",View.VISIBLE,((View)field(desktop(),"tyres")).getVisibility());
  assertEquals("进场拖动过程中分割柄必须可见",View.VISIBLE,((View)field(desktop(),"divider")).getVisibility());
  // 取消拖动回弹回第 1 页：胎压条应置 INVISIBLE 占位而非 GONE
  MotionEvent c=MotionEvent.obtain(t,t+32,MotionEvent.ACTION_CANCEL,1100,400,0);
  pager.dispatchTouchEvent(c);c.recycle();
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
  assertEquals(0,pager.currentPage());
  assertEquals("回第 1 页后启用中的胎压条保持 INVISIBLE 占位防下次翻页 72dp 顶跳",View.INVISIBLE,((View)field(desktop(),"tyres")).getVisibility());
 }

 @Test @Config(qualifiers="w960dp-h540dp-xhdpi") public void midAnimationTouchAndSamePageSmoothScrollDoNotJump() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  View content=activity.findViewById(android.R.id.content);
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  content.layout(0,0,1920,1080);
  DesktopPager pager=(DesktopPager)field(desktop(),"pager");
  pager.smoothScrollToPage(1,-1);
  assertTrue(pager.isTransitioning());
  // 动画进行中再次按下应立即落定目标页（page 1），不丢失新触摸也不闪跳
  MotionEvent down=MotionEvent.obtain(10,10,MotionEvent.ACTION_DOWN,500,500,0);
  MotionEvent up=MotionEvent.obtain(10,20,MotionEvent.ACTION_UP,500,500,0);
  pager.dispatchTouchEvent(down);pager.dispatchTouchEvent(up);
  down.recycle();up.recycle();
  assertEquals("动画途中按下应立即落定至目标页",1,pager.currentPage());
  assertFalse(pager.isTransitioning());
  // 正在拖页时对 currentPage 调 smoothScrollToPage 应平滑回弹归零而非跨屏跳变
  long t=SystemClock.uptimeMillis();
  View mapBar=(View)field(desktop(),"mapBar");
  android.graphics.Rect barRect=new android.graphics.Rect();mapBar.getDrawingRect(barRect);pager.offsetDescendantRectToMyCoords(mapBar,barRect);
  MotionEvent d=MotionEvent.obtain(t,t,MotionEvent.ACTION_DOWN,1200,barRect.centerY(),0);
  MotionEvent m=MotionEvent.obtain(t,t+16,MotionEvent.ACTION_MOVE,900,barRect.centerY(),0);
  pager.dispatchTouchEvent(d);pager.dispatchTouchEvent(m);
  d.recycle();m.recycle();
  pager.smoothScrollToPage(1,-1);
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
  assertEquals("同页 smoothScrollToPage 应回弹至当前页",1,pager.currentPage());
  assertEquals(0f,pager.page1.getTranslationX(),0.001f);
 }

 @Test public void settingsDialogShowsLiveStatusSummariesAndWideIndicatorTarget() throws Exception {
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  View indicatorTouch=findDesc(activity.findViewById(android.R.id.content),"页面切换指示器");
  assertNotNull(indicatorTouch);
  float d=activity.getResources().getDisplayMetrics().density;
  assertTrue("页码指示器热区宽至少 96dp",indicatorTouch.getLayoutParams().width>=Math.round(96*d));
  assertTrue("页码指示器热区高至少 36dp",indicatorTouch.getLayoutParams().height>=Math.round(36*d));
  findDesc(activity.findViewById(android.R.id.content),"设置").performClick();
  AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();
  assertNotNull(dialog);
  ListView list=dialog.getListView();
  assertEquals("地图与应用比例 · 78:22",list.getAdapter().getItem(0).toString());
  assertEquals("左右交换布局 · 左图右卡",list.getAdapter().getItem(1).toString());
  assertEquals("重试地图画面",list.getAdapter().getItem(3).toString());
 }

 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void statusBubbleTapDirectlyRetriesAppHost() throws Exception {
  AppHost host=densityHost(false);
  try{
   o.na.result=null;host.select(Policy.CLONE);finishLaunchWorker(host);
   assertFalse(host.isStarted());
   o.na.result="Status: ok";
   View msg=(View)field(host,"message");
   msg.performClick();finishLaunchWorker(host);
   assertTrue("点击中央异常气泡应直接重试并恢复画面",host.isStarted());
  }finally{releaseDensityHost(host);}
 }

 @Test public void themeDirtyCheckSkipsRedundantRecolorOnSameThemeResume() throws Exception {
  android.content.res.Configuration config=new android.content.res.Configuration(activity.getResources().getConfiguration());
  config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_NO;
  activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  View bar=(View)field(desktop(),"mapBar");
  android.graphics.drawable.Drawable firstBg=bar.getBackground();
  ModernDesktop.resumed(activity);
  assertSame("明暗未变时 onResume 不应整树重建 Drawable",firstBg,bar.getBackground());
  config.uiMode=android.content.res.Configuration.UI_MODE_NIGHT_YES;
  activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());
  ModernDesktop.resumed(activity);
  assertNotSame("切换到夜间模式后应重新着色",firstBg,bar.getBackground());
 }

 @Test public void mediaProgressTapSeeksPlaybackPosition() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"进度测试").putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,100000).build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(3,10000,1).setActions(android.media.session.PlaybackState.ACTION_SEEK_TO|android.media.session.PlaybackState.ACTION_PAUSE).build());
  MediaCard card=musicCard();
  View progressArea=(View)field(card,"progressArea");
  progressArea.layout(0,0,200,40);
  MotionEvent down=MotionEvent.obtain(1,1,MotionEvent.ACTION_DOWN,100,20,0);
  MotionEvent up=MotionEvent.obtain(1,2,MotionEvent.ACTION_UP,100,20,0);
  progressArea.dispatchTouchEvent(down);progressArea.dispatchTouchEvent(up);
  down.recycle();up.recycle();
  assertEquals(50000L,Shadows.shadowOf(c.getTransportControls()).getSeekToPositionMs());
 }

 @Test public void qqUpdateLyricBroadcastProvidesLyricsWhenSessionLacksLyricAndClearsOnTrackChange() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"329")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"サザンカ (山茶花)")
   .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"サザンカ")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,270000).build());
  MediaCard card=musicCard();
  assertEquals("暂无同步歌词",((TextView)field(card,"lyric")).getText().toString());
  String payload="{\"module\":\"play\",\"command\":{\"method\":\"update_lyric\",\"data\":{\"code\":0,\"key_title\":\"サザンカ (山茶花)\",\"key_album\":\"サザンカ\",\"curr_time\":1500,\"total_time\":270653,\"lyric\":\"[00:00.00]第一句\\n[00:01.00]第二句\\n[00:05.00]第三句\"}}}";
  Intent bc=new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD").putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA",payload);
  BroadcastReceiver receiver=(BroadcastReceiver)field(card,"progressReceiver");
  receiver.onReceive(activity,bc);
  assertEquals("第二句",((TextView)field(card,"lyric")).getText().toString());
  // 后续若收到不含 LYRIC 的元数据刷新（如封面更新），不得覆盖有效广播歌词。
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"329")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"サザンカ (山茶花)")
   .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"サザンカ")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,270000).build());
  mediaCall(card,"render");
  assertEquals("第二句",((TextView)field(card,"lyric")).getText().toString());
  // 切歌后广播歌词立即清空，防止串词。
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"337")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"宇宙の季節")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,262000).build());
  mediaCall(card,"render");
  assertEquals("暂无同步歌词",((TextView)field(card,"lyric")).getText().toString());
 }

 static class FakeWallpaperAdapter {
  final java.util.List<String> \u0371;
  FakeWallpaperAdapter(java.util.List<String> items){this.\u0371=items;}
 }
 static class FakeSelectPager extends FrameLayout {
  final FakeWallpaperAdapter adapter;
  int currentItem=0;
  boolean \u038e=true;
  FakeSelectPager(Context c,java.util.List<String> items){super(c);this.adapter=new FakeWallpaperAdapter(items);}
  public Object getAdapter(){return adapter;}
  public int getCurrentItem(){return currentItem;}
  public void setUserInputEnabled(boolean v){\u038e=v;}
  public void \u0370(int index,boolean smooth){currentItem=index;}
 }

 @Test public void modernDesktopResumeSelectsOfficialWallpaperFromMergedList() throws Exception {
  lifecycle.pause().stop().destroy();
  lifecycle=(ActivityController)Robolectric.buildActivity(OriginalHostActivity.class).setup();
  activity=lifecycle.get();
  activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").commit();
  java.util.List<String> list=new java.util.ArrayList<>(java.util.Arrays.asList("file:/sdcard/launcher/wallpapers/01-MyGO-City-Night.png","wallpaper/mode2-01-mygo-twilight.jpg","wallpaper/mode2-05-anon-movie-penguin.jpg","wallpaper/mode2-07-avemujica-arknights-gothic.jpg"));
  assertFalse("外置壁纸不应误判为内置官方精选",Wallpaper.isPreferredOfficial(list.get(0)));
  assertTrue("Ave Mujica 内置壁纸应命中官方精选",Wallpaper.isPreferredOfficial(list.get(3)));
  FrameLayout original=new FrameLayout(activity);activity.setContentView(original);
  FakeSelectPager wp=new FakeSelectPager(activity,list);wp.setId(101);
  original.addView(wp,new FrameLayout.LayoutParams(-1,-1));
  ModernDesktop.attach(activity);
  ModernDesktop.wallpaperReady(activity);
  ModernDesktop.resumed(activity);
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(300,java.util.concurrent.TimeUnit.MILLISECONDS);
  String chosen=list.get(Math.floorMod(wp.currentItem,list.size()));
  assertTrue("第二桌面冷启动恢复后必须优先切到内置精选新壁纸，实际="+chosen,Wallpaper.isPreferredOfficial(chosen));
  assertTrue("成功命中内置精选壁纸后应持久化 seeded_v3 标记",activity.getSharedPreferences("mode2_prefs",0).getBoolean("official_wp_seeded_v3",false));
 }

 @Test public void fiveLineLyricsTrackFullContextAndLowFrequencyPoll() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"五行歌词测试")
   .putString("android.media.metadata.LYRIC","[00:00.000]第一句\n[00:01.000]第二句\n[00:02.000]第三句\n[00:03.000]第四句\n[00:04.000]第五句")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,10000).build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,2500,0).build());
  MediaCard card=musicCard();
  assertEquals("第一句",((TextView)field(card,"lyricFarPrevious")).getText().toString());
  assertEquals("第二句",((TextView)field(card,"lyricPrevious")).getText().toString());
  assertEquals("第三句",((TextView)field(card,"lyric")).getText().toString());
  assertEquals("第四句",((TextView)field(card,"lyricNext")).getText().toString());
  assertEquals("第五句",((TextView)field(card,"lyricFarNext")).getText().toString());
 }

 /** 验证 QQ 音乐 5 键辅助按钮按卡片宽高/音源动态显隐，且播放模式支持冷启持久化恢复、幂等循环切换与回推纠偏。 */
 @Test public void qqAuxButtonsAdaptToCardSizeAndPersistPlayModeCycle() throws Exception {
  activity.getSharedPreferences("mode2_prefs",0).edit().putInt("qq_play_mode",105).commit();
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"mode-1")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"晴天")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,269000L).build());
  MediaCard card=musicCard();
  ModernDesktop ui=desktop();
  // 窄卡（232dp < 300dp 内宽）与矮卡（140dp < 150dp）自动隐藏辅助键，退回 3 键对称。
  card.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(232),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(ui.dp(200),View.MeasureSpec.EXACTLY));
  assertNull(findDesc(card,"播放模式：随机播放"));
  assertNull(findDesc(card,"收藏"));
  card.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(340),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(ui.dp(140),View.MeasureSpec.EXACTLY));
  assertNull(findDesc(card,"播放模式：随机播放"));

  // 宽大卡（340dp 宽 -> 内宽 320dp >= 300dp，且高 200dp >= 150dp）显示 5 键，并从 SP 恢复随机模式。
  card.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(340),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(ui.dp(200),View.MeasureSpec.EXACTLY));
  View modeBtn=findDesc(card,"播放模式：随机播放");
  assertNotNull(modeBtn);
  assertNotNull(findDesc(card,"收藏"));

  // 点击按 105(随机) -> 103(列表) -> 101(单曲) -> 105(随机) 幂等发送 qqmusiccar:// URI 广播。
  Shadows.shadowOf(activity).clearBroadcastIntents();
  modeBtn.performClick();
  assertNotNull(findDesc(card,"播放模式：列表循环"));
  modeBtn.performClick();
  assertNotNull(findDesc(card,"播放模式：单曲循环"));
  java.util.List<Intent> sent=Shadows.shadowOf(activity).getBroadcastIntents();
  assertEquals("qqmusiccar://?action=20&m0=103",sent.get(0).getDataString());
  assertEquals("qqmusiccar://?action=20&m0=101",sent.get(1).getDataString());
  assertEquals("com.tencent.qqmusiccar.app.reciver.BroadcastReceiverCenterForThird",sent.get(0).getComponent().getClassName());

  // 收到电台/播客回推 update_play_mode（如 103）立即纠偏图标并同步持久化。
  BroadcastReceiver rx=(BroadcastReceiver)field(card,"progressReceiver");
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_play_mode\",\"data\":{\"play_mode\":103}}}"));
  assertNotNull(findDesc(card,"播放模式：列表循环"));
  assertEquals(103,activity.getSharedPreferences("mode2_prefs",0).getInt("qq_play_mode",0));
 }

 /** 验证 QQ 音乐收藏红心在实车 1920x1080(240dpi) 侧栏下默认可见、广播回显、URI 切换、pending 串行防乱序与 1.5s 无回包自动回滚。 */
 @Test @Config(qualifiers="w1280dp-h720dp-hdpi") public void qqFavoriteToggleDebouncesOptimisticallyUpdatesAndRollsBackWithoutAck() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"fav-1")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"夜曲")
   .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"十一月的萧邦")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,226000L).build());
  MediaCard card=musicCard();
  View content=activity.findViewById(android.R.id.content);
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  content.layout(0,0,1920,1080);

  // update_state 携带 key_is_fav=1 即刻点亮红心。
  BroadcastReceiver rx=(BroadcastReceiver)field(card,"progressReceiver");
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_state\",\"data\":{\"key_title\":\"夜曲\",\"key_album\":\"十一月的萧邦\",\"curr_time\":5000,\"total_time\":226000,\"state\":2,\"key_is_fav\":1}}}"));
  View favBtn=findDesc(card,"取消收藏");
  assertNotNull(favBtn);

  // 点击红心乐观更新 + pending 期间（含 500ms 内及 700ms 后未回包前）串行拦截重复点击 + 1500ms 无回包自动回滚回已收藏态。
  Shadows.shadowOf(activity).clearBroadcastIntents();
  favBtn.performClick();
  assertNotNull(findDesc(card,"收藏"));
  favBtn.performClick();
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(700));
  favBtn.performClick();
  java.util.List<Intent> sent=Shadows.shadowOf(activity).getBroadcastIntents();
  assertEquals("pending 未确认前必须串行拦截重复 Toggle 防乱序翻转",1,sent.size());
  assertEquals("qqmusiccar://?action=20&m0=5",sent.get(0).getDataString());
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900));
  assertNotNull("无 update_fav 回包时必须自动回滚防假态",findDesc(card,"取消收藏"));

  // 再次点击并在超时前收到 update_fav(key_is_fav=0)，确认落定且超时后不再回滚。
  favBtn.performClick();
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_fav\",\"data\":{\"key_title\":\"夜曲\",\"key_album\":\"十一月的萧邦\",\"key_is_fav\":0}}}"));
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1600));
  assertNotNull(findDesc(card,"收藏"));
 }

 /** 验证冷启至多 1 次 action=100、30s 定时巡检零盲发、歌词区点击走安全主屏拉起防 BAL 拦截，以及进程退出 isForeground=0 即时复位。 */
 @Test @Config(qualifiers="w1280dp-h720dp-hdpi") public void qqAntiOverloadDedupsStartupSkipsPeriodicPollOpensAppSafelyAndClearsOnExit() throws Exception {
  PackageInfo pkg=new PackageInfo();pkg.packageName="com.tencent.qqmusiccar";pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;
  Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);
  Intent launch=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg.packageName);
  ResolveInfo ri=new ResolveInfo();ri.activityInfo=new ActivityInfo();ri.activityInfo.packageName=pkg.packageName;ri.activityInfo.name=pkg.packageName+".app.activity.AppStarterActivity";ri.activityInfo.applicationInfo=pkg.applicationInfo;
  Shadows.shadowOf(activity.getPackageManager()).addResolveInfoForIntent(launch,ri);

  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"anti-1")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"七里香")
   .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"七里香")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,299000L).build());
  Shadows.shadowOf(activity).clearBroadcastIntents();
  MediaCard card=musicCard();
  int startupHandshakes=0;
  for(Intent bi:Shadows.shadowOf(activity).getBroadcastIntents()){
   if(bi.getIntExtra("action",-1)==100)startupHandshakes++;
  }
  assertEquals("冷启绑定全链路至多发送 1 次 action=100 握手",1,startupHandshakes);

  View content=activity.findViewById(android.R.id.content);
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  content.layout(0,0,1920,1080);
  BroadcastReceiver rx=(BroadcastReceiver)field(card,"progressReceiver");
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_state\",\"data\":{\"key_title\":\"七里香\",\"key_album\":\"七里香\",\"curr_time\":8000,\"total_time\":299000,\"state\":2,\"key_is_fav\":1}}}"));
  assertNotNull(findDesc(card,"取消收藏"));

  // 已激活广播期间推进 35s 定时 poll 不得盲发 action=100 刺激 QQ 刷盘。
  Shadows.shadowOf(activity).clearBroadcastIntents();
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(35));
  for(Intent bi:Shadows.shadowOf(activity).getBroadcastIntents()){
   assertNotEquals("激活态 30s 巡检禁止盲发 action=100",100,bi.getIntExtra("action",-1));
  }

  // 点击歌词区统一走安全主屏拉起（MapBridge.open -> openOnMainScreen），不裸发受 Android 10 BAL 拦截的 action=102 广播。
  Shadows.shadowOf(activity).clearBroadcastIntents();
  ((View)field(card,"lyricArea")).performClick();
  ((java.util.concurrent.ExecutorService)field(field(desktop(),"externalLaunch"),"worker")).submit(()->{}).get(3,java.util.concurrent.TimeUnit.SECONDS);
  Shadows.shadowOf(Looper.getMainLooper()).idle();
  for(Intent bi:Shadows.shadowOf(activity).getBroadcastIntents()){
   assertNotEquals("禁止裸发受 BAL 拦截的 action=102 广播",102,bi.getIntExtra("action",-1));
  }
  Intent started=Shadows.shadowOf(activity).getNextStartedActivity();
  assertNotNull("点击歌词区应通过主屏安全拉起 QQ 音乐",started);
  assertEquals("com.tencent.qqmusiccar",started.getComponent()!=null?started.getComponent().getPackageName():started.getPackage());

  // 收到 app/update_app_foreground(isForeground=0) 进程退出广播时，立即复位收藏态与广播激活标记。
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"app\",\"command\":{\"method\":\"update_app_foreground\",\"data\":{\"isForeground\":0}}}"));
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  assertNotNull(findDesc(card,"收藏"));
 }

 /** 验证后台暂停/拖动恢复时不让旧 qqState 倒挂覆盖 MediaController，同时保留同曲歌词缓存与跨 IPC 封面指纹复用。 */
 @Test public void qqResumeInvalidatesStaleRealtimeStateWhileKeepingLyricsAndCoverFingerprint() throws Exception {
  android.graphics.Bitmap bmp1=android.graphics.Bitmap.createBitmap(4,4,android.graphics.Bitmap.Config.ARGB_8888);
  bmp1.eraseColor(0xff2266aa);
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"resume-1")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"轨迹")
   .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"寻找周杰伦")
   .putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART,bmp1)
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,30000L).build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(3,8000,1f,SystemClock.elapsedRealtime()).build());
  MediaCard card=musicCard();
  ImageView art=(ImageView)field(card,"art");
  android.graphics.drawable.Drawable firstDrawable=art.getDrawable();
  assertNotNull(firstDrawable);

  // 收到广播歌词与播放中进度（8000ms -> 第三句，state=2 播放中）。
  BroadcastReceiver rx=(BroadcastReceiver)field(card,"progressReceiver");
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_lyric\",\"data\":{\"code\":0,\"key_title\":\"轨迹\",\"key_album\":\"寻找周杰伦\",\"curr_time\":8000,\"total_time\":30000,\"lyric\":\"[00:00.00]第一句\\n[00:02.00]第二句\\n[00:07.00]第三句\"}}}"));
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_state\",\"data\":{\"key_title\":\"轨迹\",\"key_album\":\"寻找周杰伦\",\"curr_time\":8000,\"total_time\":30000,\"state\":2}}}"));
  assertEquals("第三句",((TextView)field(card,"lyric")).getText().toString());
  assertEquals("暂停",((TextView)field(card,"play")).getContentDescription().toString());

  // 模拟跨 IPC 反序列化出全新 Bitmap 实例但像素内容一致 -> 不重建 RoundedCover Drawable。
  android.graphics.Bitmap bmp2=bmp1.copy(android.graphics.Bitmap.Config.ARGB_8888,false);
  assertNotSame(bmp1,bmp2);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"resume-1")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"轨迹")
   .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"寻找周杰伦")
   .putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART,bmp2)
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,30000L).build());
  mediaCall(card,"renderIfChanged");
  assertSame("相同封面像素特征跨 IPC 新实例不应重建 RoundedCover",firstDrawable,art.getDrawable());

  // 退后台 stop() 期间用户在 QQ 暂停并拖回 2500ms：60s 内 start() 恢复必须显示已暂停("播放")与第二句歌词（零闪屏且不倒挂）。
  card.stop();
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,2500,0f,SystemClock.elapsedRealtime()).build());
  Shadows.shadowOf(activity).clearBroadcastIntents();
  card.start();
  assertEquals("后台暂停恢复不得被旧 qqState=2 倒挂覆盖","播放",((TextView)field(card,"play")).getContentDescription().toString());
  assertEquals("短切恢复应复用同曲广播歌词定位到新进度","第二句",((TextView)field(card,"lyric")).getText().toString());
  int resumeHandshakes=0;
  for(Intent bi:Shadows.shadowOf(activity).getBroadcastIntents()){
   if(bi.getIntExtra("action",-1)==100)resumeHandshakes++;
  }
  assertEquals("恢复重绑至多单次同步握手",1,resumeHandshakes);
 }

 /** 安装带桌面图标的模拟第三方应用供三轨选择器、桥接与虚拟屏宿主回归使用。 */
 private void installAppLauncher(String pkg,String label,String activityName){
  PackageInfo pi=new PackageInfo();pi.packageName=pkg;pi.applicationInfo=new ApplicationInfo();pi.applicationInfo.packageName=pkg;pi.applicationInfo.nonLocalizedLabel=label;
  org.robolectric.shadows.ShadowPackageManager spm=Shadows.shadowOf(activity.getPackageManager());
  spm.installPackage(pi);
  ResolveInfo ri=new ResolveInfo();ri.activityInfo=new ActivityInfo();ri.activityInfo.packageName=pkg;ri.activityInfo.name=activityName;ri.activityInfo.applicationInfo=pi.applicationInfo;
  spm.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),ri);
  spm.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),ri);
 }

 /** 验证三轨白名单防强杀、实车 com.baidu.mapauto 识别、地图选择器三轨置顶排序、音乐列表过滤与原有高德优先级零回归。 */
 @Test public void threeTrackPolicyAndPickerPinBaiduAndProjectionWithoutBreakingLegacy() throws Exception {
  assertTrue(Policy.isBaiduMap(Policy.BAIDU_AUTO)&&Policy.isBaiduMap(Policy.BAIDU_MAP_AUTO)&&Policy.isBaiduMap("com.baidu.BaiduMap"));
  assertTrue(Policy.isMap(Policy.BAIDU_MAP_AUTO)&&Policy.isMap("com.baidu.carlifevehicle")&&Policy.isMap("net.easyconn")&&Policy.isMap("cn.manstep.phonemirrorBox")&&Policy.isMap("com.byd.carlink"));
  assertTrue(Policy.isProjection("com.baidu.carlifevehicle")&&Policy.isProjection("net.easyconn")&&!Policy.isProjection(Policy.BAIDU_MAP_AUTO)&&!Policy.isProjection(null));
  assertEquals("baidumap://map/navi/common?addr=home&coord_type=bd09ll&src=andr.companyName.appName",Policy.destination(Policy.BAIDU_MAP_AUTO,"home"));
  assertEquals("baidumap://map/navi/common?addr=company&coord_type=bd09ll&src=andr.companyName.appName",Policy.destination(Policy.BAIDU_MAP_AUTO,"company"));
  assertEquals("老桌面选项扩展必须维持 3 项零回归",3,Policy.extendOptions(new String[][]{{"com.byd.automap","BYD"}}).length);

  // 仅安装实车百度包时 firstInstalledMap 自动回退至 com.baidu.mapauto；安装高德共存后高德仍保持高优先。
  installAppLauncher(Policy.BAIDU_MAP_AUTO,"百度地图车机版","com.baidu.mapauto.MainActivity");
  assertEquals(Policy.BAIDU_MAP_AUTO,MapBridge.firstInstalledMap(activity));
  installCloneLauncher();
  assertEquals("高德共存优先级不可被百度覆盖",Policy.CLONE,MapBridge.firstInstalledMap(activity));

  installLaneLauncher();
  installAppLauncher(Policy.BAIDU_AUTO,"百度公版","com.baidu.naviauto.NaviAutoActivity");
  installAppLauncher("com.baidu.carlifevehicle","百度CarLife+","com.baidu.carlifevehicle.CarlifeActivity");
  // 安装无启动入口的后台投屏服务包，确认选择器不会错误置顶不可启动包。
  PackageInfo headless=new PackageInfo();headless.packageName="com.byd.carlink";headless.applicationInfo=new ApplicationInfo();headless.applicationInfo.packageName=headless.packageName;headless.applicationInfo.nonLocalizedLabel="无入口互联服务";
  Shadows.shadowOf(activity.getPackageManager()).installPackage(headless);
  installAppLauncher("example.zmusic","普通音乐","example.zmusic.Main");

  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);chooseModern();
  desktop().pickApplication(true);
  ListView list=ShadowAlertDialog.getLatestAlertDialog().getListView();
  java.util.List<String> items=new java.util.ArrayList<>();
  for(int i=0;i<list.getAdapter().getCount();i++)items.add(list.getAdapter().getItem(i).toString());
  assertTrue("车道导航置顶第 1",items.get(0).contains(Policy.LANE_GUIDE));
  assertTrue("高德社区版置顶第 2",items.get(1).contains(Policy.CLONE));
  assertTrue("百度公版标注百度车道级",items.get(2).contains("百度车道级")&&items.get(2).contains(Policy.BAIDU_AUTO));
  assertTrue("实车百度包标注百度车道级",items.get(3).contains("百度车道级")&&items.get(3).contains(Policy.BAIDU_MAP_AUTO));
  assertTrue("手机互联宿主标注手机互联投屏",items.get(4).contains("手机互联投屏")&&items.get(4).contains("com.baidu.carlifevehicle"));
  for(String row:items)assertFalse("无启动入口的后台包不得被置顶",row.contains("com.byd.carlink"));

  // 音乐应用选择器应自动排除百度实车包与投屏宿主。
  desktop().pickMusicApplication();
  ListView musicList=ShadowAlertDialog.getLatestAlertDialog().getListView();
  for(int i=0;i<musicList.getAdapter().getCount();i++){
   String row=musicList.getAdapter().getItem(i).toString();
   assertFalse("百度实车地图不应混入音乐列表",row.contains("百度地图车机版"));
   assertFalse("投屏宿主不应混入音乐列表",row.contains("百度CarLife+"));
  }
 }

 /** 验证实车百度包 com.baidu.mapauto 的主屏桥接、防去重时间戳导航 URI，以及虚拟屏内百度专属失败 Toast。 */
 @Test @Config(shadows={ReadySurface.class,ResizeDisplay.class}) public void baiduMapAutoBridgesMainScreenAndShowsBaiduFailureToast() throws Exception {
  installAppLauncher(Policy.BAIDU_MAP_AUTO,"百度地图车机版","com.baidu.mapauto.MainActivity");
  activity.getSharedPreferences("launcher_prefs",0).edit().putString("map_app_package",Policy.BAIDU_MAP_AUTO).commit();

  assertTrue(MapBridge.openClone(activity));
  drainExternalOpen();
  org.robolectric.shadows.ShadowActivity.IntentForResult openLaunch=Shadows.shadowOf(activity).getNextStartedActivityForResult();
  assertNotNull("实车百度地图原桌面入口应经主屏交接打开",openLaunch);
  assertEquals(Policy.BAIDU_MAP_AUTO,openLaunch.intent.getPackage());
  assertEquals(0,openLaunch.options.getInt("android.activity.launchDisplayId",-1));

  assertTrue(MapBridge.navigateClone(activity,"home"));
  drainExternalOpen();
  org.robolectric.shadows.ShadowActivity.IntentForResult navLaunch=Shadows.shadowOf(activity).getNextStartedActivityForResult();
  assertNotNull("实车百度地图方向盘回家应发送 baidumap URI 到主屏",navLaunch);
  assertEquals(Policy.BAIDU_MAP_AUTO,navLaunch.intent.getPackage());
  assertTrue("百度主屏 URI 应自动带时间戳防去重",navLaunch.intent.getDataString().startsWith("baidumap://map/navi/common?addr=home")&&navLaunch.intent.getDataString().contains("&t="));
  assertEquals(0,navLaunch.options.getInt("android.activity.launchDisplayId",-1));

  AppHost host=densityHost(false);
  try{
   host.select(Policy.BAIDU_MAP_AUTO);finishLaunchWorker(host);assertTrue(host.isStarted());
   o.na.result="Error: failed";
   host.navigate(Policy.destination(Policy.BAIDU_MAP_AUTO,"home"));
   finishLaunchWorker(host);
   assertEquals("未能打开收藏地点，请在百度地图内设置回家/公司",org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
  }finally{o.na.result="Status: ok";releaseDensityHost(host);}
 }

 /** 验证 320dpi 下手机互联投屏宿主强制使用原始 DPI、离屏跳过 hibernateSurface 防断流，切回高德恢复原有密度逻辑。 */
 @Test @Config(qualifiers="xhdpi",shadows={ReadySurface.class,ResizeDisplay.class}) public void projectionHostForces320DpiAndSkipsHibernate() throws Exception {
  String proj="net.easyconn";
  installAppLauncher(proj,"亿连驾驶助手","net.easyconn.WelcomeActivity");
  installCloneLauncher();

  AppHost host=densityHost(false);
  try{
   int deviceDpi=activity.getResources().getDisplayMetrics().densityDpi;
   assertEquals(320,deviceDpi);
   host.setUiScale(0.85f);
   host.select(proj);finishLaunchWorker(host);assertTrue(host.isStarted());
   assertEquals("投屏宿主必须直接使用设备原始 320dpi",320,(int)(Integer)field(host,"dpi"));
   host.setActive(false);
   host.hibernateSurface();
   Shadows.shadowOf(Looper.getMainLooper()).idle();
   assertFalse("投屏宿主离屏不得进入断 Surface 休眠防断流",(Boolean)field(host,"hibernated"));
   assertNotNull("投屏宿主离屏必须保持 Surface 绑定",field(host,"boundSurface"));
   host.setActive(true);
   host.select(Policy.CLONE);finishLaunchWorker(host);
   assertEquals("切回高德共存应恢复原有 240 上限与 85% 缩放密度",Policy.displayDensity(deviceDpi,0.85f),(int)(Integer)field(host,"dpi"));
  }finally{releaseDensityHost(host);}
 }

 /** 验证第二桌面投屏宿主快捷条友好保护、原桌面快捷键经 mapHost 交接主屏，以及返回桌面后虚拟屏任务回收。 */
 @Test @Config(qualifiers="w960dp-h540dp-xhdpi",shadows=ReadySurface.class) public void projectionHostProtectsShortcutBarAndReclaimsAfterFullscreen() throws Exception {
  String proj="net.easyconn";
  installAppLauncher(proj,"亿连驾驶助手","net.easyconn.WelcomeActivity");
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package",proj).commit();
  activity.getSharedPreferences("launcher_prefs",0).edit().putString("map_app_package",proj).commit();
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  View content=activity.findViewById(android.R.id.content);
  content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
  content.layout(0,0,1920,1080);
  AppHost mapHost=(AppHost)field(desktop(),"mapHost");
  SurfaceView mapSurface=(SurfaceView)mapHost.getChildAt(0);
  ReadySurface mapShadow=org.robolectric.shadow.api.Shadow.extract(mapSurface);
  try{
   mapHost.surfaceCreated(mapSurface.getHolder());
   finishLaunchWorker(mapHost);
   assertTrue("投屏宿主应在第二桌面虚拟屏启动",mapHost.isStarted());
   int displayId=mapHost.displayId();
   o.na.commands.clear();

   button("回家").performClick();
   assertEquals("互联投屏请在手机或投屏内发起导航",org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
   assertTrue("投屏宿主点击回家不应向 ADB 发送无效导航指令",o.na.commands.isEmpty());

   assertTrue("原桌面快捷键对投屏宿主应经 mapHost 交接拉起主屏投屏入口",MapBridge.navigateClone(activity,"home"));
   finishLaunchWorker(mapHost);
   org.robolectric.shadows.ShadowActivity.IntentForResult projLaunch=Shadows.shadowOf(activity).getNextStartedActivityForResult();
   assertNotNull(projLaunch);
   assertEquals(proj,projLaunch.intent.getPackage());
   assertEquals(0,projLaunch.options.getInt("android.activity.launchDisplayId",-1));

   // 模拟主屏使用后返回第二桌面，确认虚拟屏重新回收投屏任务。
   o.na.commands.clear();
   ModernDesktop.stopped(activity);
   ModernDesktop.resumed(activity);
   finishLaunchWorker(mapHost);
   assertTrue("返回桌面后投屏宿主应重新回收至原虚拟屏",mapHost.isStarted());
   assertFalse("返回桌面后应发出重新拉起命令",o.na.commands.isEmpty());
   assertTrue("回收命令必须指向原虚拟显示区与投屏包",o.na.commands.get(o.na.commands.size()-1).contains("--display "+displayId)&&o.na.commands.get(o.na.commands.size()-1).contains(proj));
  }finally{
   if(mapShadow!=null){mapShadow.surface.release();mapShadow.texture.release();}
  }
 }

 @Test @Config(qualifiers="w1280dp-h720dp-hdpi",shadows={ReadySurface.class,ResizeDisplay.class})
 public void laneGuideAutoDpiFitsAllSettingPagesAndIsolatesOtherApps() throws Exception {
  activity.getResources().getDisplayMetrics().densityDpi=240;
  AppHost host=new AppHost(activity);
  SurfaceView surface=(SurfaceView)host.getChildAt(0);
  ReadySurface owned=org.robolectric.shadow.api.Shadow.extract(surface);
  android.hardware.display.VirtualDisplay display=org.robolectric.shadow.api.Shadow.newInstanceOf(android.hardware.display.VirtualDisplay.class);
  ResizeDisplay boundary=org.robolectric.shadow.api.Shadow.extract(display);
  boundary.reject=false;
  Field f=AppHost.class.getDeclaredField("display");f.setAccessible(true);f.set(host,display);
  for(String name:new String[]{"width","height","dpi","displayId"}){f=AppHost.class.getDeclaredField(name);f.setAccessible(true);f.setInt(host,name.equals("width")?1462:name.equals("height")?813:name.equals("dpi")?240:7);}
  try{
   Method setLaneMode=AppHost.class.getDeclaredMethod("setLaneScaleMode",String.class);setLaneMode.setAccessible(true);
   setLaneMode.invoke(host,Policy.LANE_SCALE_AUTO);
   // 1) 高德车道导航在 78:22 (1462x813) 自动落 180dpi，72:28 (1350x813) 落 167dpi，50:50 (937x813) 地板托在 160dpi。
   Field targetField=AppHost.class.getDeclaredField("target");targetField.setAccessible(true);targetField.set(host,Policy.LANE_GUIDE);
   surface.layout(0,0,1462,813);host.surfaceChanged(surface.getHolder(),0,1462,813);
   assertEquals(180,boundary.appliedDpi);
   surface.layout(0,0,1350,813);host.surfaceChanged(surface.getHolder(),0,1350,813);
   assertEquals(167,boundary.appliedDpi);
   surface.layout(0,0,937,813);host.surfaceChanged(surface.getHolder(),0,937,813);
   assertEquals(160,boundary.appliedDpi);
   // 2) 手动切 85% / 100% 立即生效。
   setLaneMode.invoke(host,Policy.LANE_SCALE_85);assertEquals(204,boundary.appliedDpi);
   setLaneMode.invoke(host,Policy.LANE_SCALE_100);assertEquals(240,boundary.appliedDpi);
   // 3) 切换至社区共存版与互联投屏均不受车道导航自动档影响。
   setLaneMode.invoke(host,Policy.LANE_SCALE_AUTO);assertEquals(160,boundary.appliedDpi);
   targetField.set(host,Policy.CLONE);host.surfaceChanged(surface.getHolder(),0,937,813);
   assertEquals(240,boundary.appliedDpi);
   targetField.set(host,"net.easyconn");host.surfaceChanged(surface.getHolder(),0,937,813);
   assertEquals(240,boundary.appliedDpi);
  }finally{
   host.close();owned.surface.release();owned.texture.release();
  }
 }

 @Test public void laneGuideScaleDialogOffersAuto85And100AndPersists() throws Exception {
  installAppLauncher(Policy.LANE_GUIDE,"高德车道导航测试","com.byd.automap.activity.MainActivity");
  activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").putString("map_package",Policy.LANE_GUIDE).commit();
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  Method menu=ModernDesktop.class.getDeclaredMethod("mapScaleDialog");menu.setAccessible(true);menu.invoke(desktop());
  AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();
  assertEquals(3,dialog.getListView().getCount());
  assertEquals(0,dialog.getListView().getCheckedItemPosition());
  dialog.getListView().performItemClick(null,1,1);
  assertEquals(Policy.LANE_SCALE_85,activity.getSharedPreferences("mode2_prefs",0).getString("lane_ui_scale_mode",""));
  assertEquals(Policy.LANE_SCALE_85,field(field(desktop(),"mapHost"),"laneScaleMode"));
  assertNull("第二应用宿主不启用车道导航专用自动缩放",field(field(desktop(),"secondHost"),"laneScaleMode"));
 }

 /** 验证 QQ 音乐 MEDIA_ID(AudioSessionId) 跳变不误清同曲歌词，异曲复用同 AudioSessionId 也不串词。 */
 @Test public void qqAudioSessionIdChangesKeepLyricsAndSharedIdDoesNotLeakAcrossSongs() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  String lrcA="[00:00.00]第一句\n[00:02.00]第二句";
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"329")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"晴天")
   .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"周杰伦")
   .putString("android.media.metadata.LYRIC",lrcA)
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,269000L).build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,2500,0f,SystemClock.elapsedRealtime()).build());
  MediaCard card=musicCard();
  assertEquals("第二句",((TextView)field(card,"lyric")).getText().toString());

  // 同曲播放中 AudioSessionId 从 329 -> 0 -> 337（伴随重发相同歌词或无歌词封面刷新）不得清词或触发 ownedLyric 误杀。
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"0")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"晴天")
   .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"周杰伦")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,269000L).build());
  mediaCall(card,"render");
  assertEquals("AudioSessionId=0 且缺失 LYRIC 时必须保留同曲歌词","第二句",((TextView)field(card,"lyric")).getText().toString());

  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"337")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"晴天")
   .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"周杰伦")
   .putString("android.media.metadata.LYRIC",lrcA)
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,269000L).build());
  mediaCall(card,"render");
  assertEquals("AudioSessionId 变更为 337 时必须继续显示本首歌词","第二句",((TextView)field(card,"lyric")).getText().toString());

  // 切到另一首歌但仍共用同一个 AudioSessionId=337：必须立即清旧词且拒绝旧歌词残留，绝不串词。
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"337")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"夜曲")
   .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"周杰伦")
   .putString("android.media.metadata.LYRIC",lrcA)
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,226000L).build());
  mediaCall(card,"render");
  assertEquals("异曲复用同一 AudioSessionId 必须清空并拒收上一首歌词","暂无同步歌词",((TextView)field(card,"lyric")).getText().toString());
 }

 /** 验证同曲后续无效广播与缺词 Metadata 不覆写有效歌词、早到广播可被认领、播放态跨 60s 不断流且 Seek 乐观更新。 */
 @Test public void qqLyricsSurviveInvalidBroadcastEarlyArrivalLongPlaybackAndSeek() throws Exception {
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"101")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"旧歌")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,200000L).build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder()
   .setState(3,0,1f,SystemClock.elapsedRealtime())
   .setActions(android.media.session.PlaybackState.ACTION_SEEK_TO|android.media.session.PlaybackState.ACTION_PAUSE).build());
  MediaCard card=musicCard();
  BroadcastReceiver rx=(BroadcastReceiver)field(card,"progressReceiver");

  // 1) 新歌 update_lyric 早于 MediaMetadata 到达 -> 暂存，待 Metadata 切到新歌立即认领显示。
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_lyric\",\"data\":{\"code\":0,\"key_title\":\"花海\",\"key_album\":\"魔杰座\",\"curr_time\":1000,\"total_time\":264000,\"lyric\":\"[00:00.00]静止了\\n[01:30.00]不要你离开\\n[02:00.00]回忆过去\"}}}"));
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"101")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"花海")
   .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"魔杰座")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,264000L).build());
  mediaCall(card,"render");
  assertEquals("早到歌词广播在 Metadata 到达后必须立刻认领","静止了",((TextView)field(card,"lyric")).getText().toString());

  // 2) 收到同曲无时间戳纯文本 update_lyric 不得覆写已有有效时间轴。
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_lyric\",\"data\":{\"code\":0,\"key_title\":\"花海\",\"key_album\":\"魔杰座\",\"curr_time\":2000,\"total_time\":264000,\"lyric\":\"纯文本无时间戳提示\"}}}"));
  mediaCall(card,"render");
  assertEquals("无时间戳广播不得破坏已有有效广播歌词","静止了",((TextView)field(card,"lyric")).getText().toString());

  // 3) 播放态（state=2）收到初始进度后连续播放 95 秒（远超 60 秒）不掉回等待播放进度，歌词准确滚动到 01:30 行。
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_state\",\"data\":{\"key_title\":\"花海\",\"key_album\":\"魔杰座\",\"curr_time\":0,\"total_time\":264000,\"state\":2}}}"));
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(95500));
  assertEquals("播放态满 60 秒后仍应持续滚动歌词","不要你离开",((TextView)field(card,"lyric")).getText().toString());
  assertEquals("01:35 / 04:24",((TextView)field(card,"progressTime")).getText().toString());

  // 4) 点击进度条 50% Seek -> 乐观定位到 132000ms（02:12 -> 回忆过去），不闪回旧位置。
  View progressArea=(View)field(card,"progressArea");
  progressArea.layout(0,0,200,40);
  MotionEvent down=MotionEvent.obtain(1,1,MotionEvent.ACTION_DOWN,100,20,0);
  MotionEvent up=MotionEvent.obtain(1,2,MotionEvent.ACTION_UP,100,20,0);
  progressArea.dispatchTouchEvent(down);progressArea.dispatchTouchEvent(up);
  down.recycle();up.recycle();
  assertEquals("QQ Seek 后应乐观切换至目标歌词行","回忆过去",((TextView)field(card,"lyric")).getText().toString());

  // 5) 已激活广播态下切新歌触发 1500ms 兜底握手，期间收到 update_play_mode 及无效 total_time=0 的 update_state 均不得误取消进度兜底。
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"101")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"稻香")
   .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"周杰伦")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,223000L).build());
  mediaCall(card,"render");
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_play_mode\",\"data\":{\"play_mode\":103}}}"));
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_state\",\"data\":{\"key_title\":\"稻香\",\"key_artist\":[{\"singer\":\"周杰伦\"}],\"curr_time\":0,\"total_time\":0,\"state\":2}}}"));
  Shadows.shadowOf(activity).clearBroadcastIntents();
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1600));
  int fallbackCount=0;
  for(Intent bi:Shadows.shadowOf(activity).getBroadcastIntents())if(bi.getIntExtra("action",-1)==100)fallbackCount++;
  assertEquals("update_play_mode 与无效 total_time=0 的 update_state 均不得误取消切歌进度兜底握手",1,fallbackCount);

  // 6) 同名不同歌手广播必须拒收（防串词）；同名同歌手不同版本（专辑/时长冲突）必须触发换曲清旧词。
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_lyric\",\"data\":{\"code\":0,\"key_title\":\"稻香\",\"key_artist\":[{\"singer\":\"周杰伦\"}],\"curr_time\":1000,\"total_time\":223000,\"lyric\":\"[00:00.00]原唱稻香\\n[01:00.00]副歌稻香\"}}}"));
  assertEquals("原唱稻香",((TextView)field(card,"lyric")).getText().toString());
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_lyric\",\"data\":{\"code\":0,\"key_title\":\"稻香\",\"key_artist\":[{\"singer\":\"翻唱歌手B\"}],\"curr_time\":1000,\"total_time\":223000,\"lyric\":\"[00:00.00]错歌手串词\"}}}"));
  assertEquals("同名不同歌手广播绝不能串词","原唱稻香",((TextView)field(card,"lyric")).getText().toString());

  // 7) QQ 应用内拖动进度条（同为 STATE_PLAYING 且时间戳晚于广播）必须同步进度与歌词。
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder()
   .setState(3,65000L,1f,SystemClock.elapsedRealtime())
   .setActions(android.media.session.PlaybackState.ACTION_SEEK_TO|android.media.session.PlaybackState.ACTION_PAUSE).build());
  mediaCall(card,"render");
  assertEquals("QQ 应用内 Seek 后应同步切至 01:00 歌词行","副歌稻香",((TextView)field(card,"lyric")).getText().toString());

  // 8) 同名同歌手不同版本（曲长从 223s 变为 310s）必须视为换曲清空旧词。
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID,"101")
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"稻香")
   .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"周杰伦")
   .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM,"演唱会Live")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,310000L).build());
  mediaCall(card,"render");
  assertEquals("同名同歌手不同版本必须触发换曲清空旧歌词","暂无同步歌词",((TextView)field(card,"lyric")).getText().toString());

  // 9) <1.2s 短切后台 stop() -> start() 必须重置握手去重并重新发起 action=100 握手。
  Shadows.shadowOf(activity).clearBroadcastIntents();
  card.stop();
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200));
  card.start();
  int resumeHandshakes=0;
  for(Intent bi:Shadows.shadowOf(activity).getBroadcastIntents())if(bi.getIntExtra("action",-1)==100)resumeHandshakes++;
  assertEquals("短切后台恢复必须重置去重窗口并重发握手",1,resumeHandshakes);
 }

 /** 验证冷启首播早于 MediaSession/Metadata 到达的 update_lyric 不被首次绑定误清并能立刻认领。 */
 @Test public void qqColdStartEarlyLyricSurvivesInitialBind() throws Exception {
  MediaCard card=musicCard();
  BroadcastReceiver rx=(BroadcastReceiver)field(card,"progressReceiver");
  rx.onReceive(activity,new Intent("com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD")
   .putExtra("com.tencent.qqmusiccar.EXTRA_COMMAND_DATA","{\"module\":\"play\",\"command\":{\"method\":\"update_lyric\",\"data\":{\"code\":0,\"key_title\":\"青花瓷\",\"key_artist\":[{\"singer\":\"周杰伦\"}],\"curr_time\":500,\"total_time\":239000,\"lyric\":\"[00:00.00]素胚勾勒出青花\"}}}"));
  android.media.session.MediaController c=musicSession("com.tencent.qqmusiccar",3);
  Shadows.shadowOf(c).setMetadata(new android.media.MediaMetadata.Builder()
   .putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"青花瓷")
   .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"周杰伦")
   .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION,239000L).build());
  Shadows.shadowOf(c).setPlaybackState(new android.media.session.PlaybackState.Builder()
   .setState(3,500L,1f,SystemClock.elapsedRealtime()).build());
  mediaCall(card,"discover");
  assertEquals("冷启早到歌词在首次绑定 QQ 会话后必须立刻认领","素胚勾勒出青花",((TextView)field(card,"lyric")).getText().toString());
 }

}
