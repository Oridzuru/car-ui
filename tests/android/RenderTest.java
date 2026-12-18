package com.xy.launcher.mode2;
import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.view.*;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
/** Draws actual Android controls; external app surfaces are intentionally empty. */
@SuppressWarnings({"deprecation","unchecked"})
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=29,qualifiers="w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class RenderTest {
 @Test public void lyricCardKeepsControlsAndTextInsideAtEveryCompactHeight() throws Exception {
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();
  try{
   activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").commit();activity.getSharedPreferences("launcher_prefs",0).edit().clear().commit();
   android.media.session.MediaSession session=new android.media.session.MediaSession(activity,"lyrics-layout");android.media.session.MediaController controller=new android.media.session.MediaController(activity,session.getSessionToken());Shadows.shadowOf(controller).setPackageName("com.tencent.qqmusiccar");Shadows.shadowOf(controller).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"歌曲标题 · 排版测试").putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"歌手名称").putString("android.media.metadata.LYRIC","[00:00.000]同步歌词，随播放进度逐行更新").build());Shadows.shadowOf(controller).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,1000,0).build());Shadows.shadowOf((android.media.session.MediaSessionManager)activity.getSystemService(android.content.Context.MEDIA_SESSION_SERVICE)).addController(controller);
   ModernDesktop.attach(activity);ModernDesktop.resumed(activity);java.lang.reflect.Field all=ModernDesktop.class.getDeclaredField("instances");all.setAccessible(true);ModernDesktop ui=(ModernDesktop)((java.util.Map<?,?>)all.get(null)).get(activity);java.lang.reflect.Field field=ModernDesktop.class.getDeclaredField("media");field.setAccessible(true);MediaCard card=(MediaCard)field.get(ui);java.lang.reflect.Field lf=MediaCard.class.getDeclaredField("lyric");lf.setAccessible(true);android.widget.TextView lyric=(android.widget.TextView)lf.get(card);assertTrue(lyric.getText().toString().contains("同步歌词"));
   for(int height:new int[]{64,84,109,110,128,149,150,170,183,184,199,200,220,272}){card.measure(View.MeasureSpec.makeMeasureSpec(600,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height*2,View.MeasureSpec.EXACTLY));card.layout(0,0,600,height*2);checkTextFits(card);checkBounds(card);assertEquals("compact height only hides lyric when it cannot fit: "+height,height>=110?View.VISIBLE:View.GONE,lyric.getVisibility());java.lang.reflect.Field pf=MediaCard.class.getDeclaredField("lyricPrevious");pf.setAccessible(true);assertEquals(height>=220?View.VISIBLE:View.GONE,((View)pf.get(card)).getVisibility());}
  }finally{ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();}
 }
 @Test public void musicLyricsSpanFullCardBelowSeparateCoverHeader() throws Exception {
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();
  try{activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);java.lang.reflect.Field all=ModernDesktop.class.getDeclaredField("instances");all.setAccessible(true);ModernDesktop ui=(ModernDesktop)((java.util.Map<?,?>)all.get(null)).get(activity);java.lang.reflect.Field mf=ModernDesktop.class.getDeclaredField("media");mf.setAccessible(true);MediaCard card=(MediaCard)mf.get(ui);
   java.lang.reflect.Field lf=MediaCard.class.getDeclaredField("lyric");lf.setAccessible(true);android.widget.TextView current=(android.widget.TextView)lf.get(card);current.setText("这是一句用于验证完整歌词显示宽度和长句换行的原创测试文字");
   card.measure(View.MeasureSpec.makeMeasureSpec(600,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(544,View.MeasureSpec.EXACTLY));card.layout(0,0,600,544);
   java.lang.reflect.Field hf=MediaCard.class.getDeclaredField("metadata");hf.setAccessible(true);View header=(View)hf.get(card);java.lang.reflect.Field af=MediaCard.class.getDeclaredField("album");af.setAccessible(true);View cover=(View)af.get(card);
   assertTrue("lyrics must use card width without cover indentation",current.getWidth()>=card.getWidth()-40);assertTrue("lyric row must be outside header",current.getParent()!=cover.getParent()&&current.getParent()!=header);assertEquals("full card lyric zone",card,current.getParent().getParent());assertTrue("current lyric should be enlarged",current.getTextSize()/activity.getResources().getDisplayMetrics().scaledDensity>=18f);assertEquals("long current line can wrap",2,current.getMaxLines());assertTrue("header occupies only the top row",header.getHeight()<=120);checkTextFits(card);checkBounds(card);
  }finally{ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();}
 }
 private void scaleTextForConfiguration(View view,float ratio){if(view instanceof android.widget.TextView){android.widget.TextView text=(android.widget.TextView)view;text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,text.getTextSize()*ratio);}if(view instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++)scaleTextForConfiguration(group.getChildAt(i),ratio);}}
 private Object musicField(MediaCard card,String name) throws Exception {java.lang.reflect.Field f=MediaCard.class.getDeclaredField(name);f.setAccessible(true);return f.get(card);}
 @Test public void enlargedActiveLyricsFitAtFontScaleAndHeaderThresholdsAndRenderPreview() throws Exception {
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();android.media.session.MediaSession session=null;
  try{
   activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").commit();activity.getSharedPreferences("launcher_prefs",0).edit().clear().commit();
   session=new android.media.session.MediaSession(activity,"test12-layout-preview");android.media.session.MediaController controller=new android.media.session.MediaController(activity,session.getSessionToken());Shadows.shadowOf(controller).setPackageName("com.tencent.qqmusiccar");
   Bitmap cover=BitmapFactory.decodeFile(System.getProperty("carui.assets")+"/wallpaper/mode2-05-anon-movie-penguin.jpg");Shadows.shadowOf(controller).setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE,"沿途的光（布局示例）").putString(android.media.MediaMetadata.METADATA_KEY_ARTIST,"示例歌手").putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART,cover).putString("android.media.metadata.LYRIC","[00:00.000]夜色正轻轻落下\n[00:05.000]风从窗外轻轻经过\n[00:10.000]沿着光的方向 看见远处的天空\n[00:20.000]把每段旅程写成一首歌\n[00:30.000]陪你一路向前不回头").build());Shadows.shadowOf(controller).setPlaybackState(new android.media.session.PlaybackState.Builder().setState(2,10000,0,android.os.SystemClock.elapsedRealtime()).build());Shadows.shadowOf((android.media.session.MediaSessionManager)activity.getSystemService(android.content.Context.MEDIA_SESSION_SERVICE)).addController(controller);
   ModernDesktop.attach(activity);ModernDesktop.resumed(activity);java.lang.reflect.Field all=ModernDesktop.class.getDeclaredField("instances");all.setAccessible(true);ModernDesktop ui=(ModernDesktop)((java.util.Map<?,?>)all.get(null)).get(activity);java.lang.reflect.Field mf=ModernDesktop.class.getDeclaredField("media");mf.setAccessible(true);MediaCard card=(MediaCard)mf.get(ui);android.widget.TextView current=(android.widget.TextView)musicField(card,"lyric");View previous=(View)musicField(card,"lyricPrevious");View next=(View)musicField(card,"lyricNext");View farPrevious=(View)musicField(card,"lyricFarPrevious");View farNext=(View)musicField(card,"lyricFarNext");
   float priorScale=1f;for(float scale:new float[]{1f,1.3f}){scaleTextForConfiguration(card,scale/priorScale);priorScale=scale;Configuration config=new Configuration(activity.getResources().getConfiguration());config.fontScale=scale;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());
    for(int width:new int[]{232,300,400})for(int height:new int[]{64,84,109,110,128,149,150,170,183,184,199,200,219,220,240,272,360,400}){card.measure(View.MeasureSpec.makeMeasureSpec(width*2,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height*2,View.MeasureSpec.EXACTLY));card.layout(0,0,width*2,height*2);checkTextFits(card);checkBounds(card);if(height==272){assertEquals(View.VISIBLE,previous.getVisibility());assertEquals(View.VISIBLE,next.getVisibility());assertEquals(2,current.getMaxLines());}if(height==400&&scale==1f){assertEquals(View.VISIBLE,farPrevious.getVisibility());assertEquals(View.VISIBLE,farNext.getVisibility());assertEquals(2,current.getMaxLines());}}
   }
   scaleTextForConfiguration(card,1f/priorScale);Configuration config=new Configuration(activity.getResources().getConfiguration());config.fontScale=1f;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());
   assertEquals("夜色正轻轻落下",((android.widget.TextView)farPrevious).getText().toString());
   assertEquals("风从窗外轻轻经过",((android.widget.TextView)previous).getText().toString());assertEquals("把每段旅程写成一首歌",((android.widget.TextView)next).getText().toString());
   assertEquals("陪你一路向前不回头",((android.widget.TextView)farNext).getText().toString());
   View playback=(View)card.getParent().getParent();Bitmap wallpaper=BitmapFactory.decodeFile(System.getProperty("carui.assets")+"/wallpaper/mode2-01-mygo-twilight.jpg");File out=new File(System.getProperty("carui.output"));out.mkdirs();
   for(boolean night:new boolean[]{false,true}){config.uiMode=night?Configuration.UI_MODE_NIGHT_YES:Configuration.UI_MODE_NIGHT_NO;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());ModernDesktop.configured(activity);playback.measure(View.MeasureSpec.makeMeasureSpec(600,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(616,View.MeasureSpec.EXACTLY));playback.layout(0,0,600,616);checkTextFits(playback);checkBounds(playback);assertEquals("preview includes three actual lyric views",View.VISIBLE,next.getVisibility());Bitmap bitmap=Bitmap.createBitmap(600,616,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(bitmap);canvas.drawBitmap(wallpaper,null,new Rect(0,0,600,616),new Paint(Paint.FILTER_BITMAP_FLAG));assertTrue("centered context text must stay in the visible lyric width",((android.widget.TextView)previous).getLayout().getWidth()<=previous.getWidth());playback.draw(canvas);try(OutputStream stream=new FileOutputStream(new File(out,night?"音乐卡片-夜间-布局预览.png":"音乐卡片-日间-布局预览.png"))){assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream));}bitmap.recycle();}
  }finally{ModernDesktop.destroyed(activity);if(session!=null)session.release();lifecycle.pause().stop().destroy();}
 }
 @Test public void renderDayAndNight() throws Exception {
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();
  activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").putString("map_package",Policy.CLONE).commit();
  android.content.pm.PackageInfo pkg=new android.content.pm.PackageInfo();pkg.packageName=Policy.CLONE;pkg.applicationInfo=new android.content.pm.ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;pkg.applicationInfo.nonLocalizedLabel="高德地图 · 社区版";Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);
  View content=activity.findViewById(android.R.id.content);
  Bitmap wallpaper=BitmapFactory.decodeFile(new File(System.getProperty("carui.assets")+"/wallpaper/mode2-01-mygo-twilight.jpg").getAbsolutePath());content.setBackground(new BitmapDrawable(activity.getResources(),wallpaper));
  ModernDesktop.attach(activity);ModernDesktop.resumed(activity);
  File out=new File(System.getProperty("carui.output"));out.mkdirs();
  for(boolean night:new boolean[]{false,true}){
   Configuration config=new Configuration(activity.getResources().getConfiguration());config.uiMode=night?Configuration.UI_MODE_NIGHT_YES:Configuration.UI_MODE_NIGHT_NO;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());ModernDesktop.configured(activity);
   content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));content.layout(0,0,1920,1080);
   checkTextFits(content);
   Bitmap image=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(image);content.draw(canvas);
   try(OutputStream stream=new FileOutputStream(new File(out,night?"第二模式-夜间-控件渲染.png":"第二模式-日间-控件渲染.png"))){assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,stream));}
   image.recycle();
  }
  ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();
 }
 private void checkTextFits(View view){
  if(view.getVisibility()!=View.VISIBLE)return;
  if(view instanceof android.widget.TextView){android.widget.TextView text=(android.widget.TextView)view;if(text.getLayout()!=null&&!(text.getMovementMethod() instanceof android.text.method.ScrollingMovementMethod))assertTrue("text clipped vertically: "+text.getText()+" desc="+text.getContentDescription()+" layout="+text.getLayout().getHeight()+" available="+(text.getHeight()-text.getCompoundPaddingTop()-text.getCompoundPaddingBottom()),text.getLayout().getHeight()<=text.getHeight()-text.getCompoundPaddingTop()-text.getCompoundPaddingBottom());}
  if(view instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++)checkTextFits(group.getChildAt(i));}
 }

 @Test @Config(qualifiers="w768dp-h432dp-xhdpi") public void compactMusicAndSwappedSplitRemainWithinCards() throws Exception {
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").putFloat("map_ratio",0.5f).putBoolean("swapped",true).putString("second_package","example.music").commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);View content=activity.findViewById(android.R.id.content);
  for(boolean split:new boolean[]{false,true}){
   if(split)findText(content,"应用分屏").performClick();
   content.measure(View.MeasureSpec.makeMeasureSpec(1536,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(864,View.MeasureSpec.EXACTLY));content.layout(0,0,1536,864);checkTextFits(content);checkBounds(content);assertNativeMapAboveShortcuts(content);
  }
  ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();
 }
 private android.widget.TextView findText(View view,String label){if(view instanceof android.widget.TextView&&label.contentEquals(((android.widget.TextView)view).getText()))return (android.widget.TextView)view;if(view instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++){android.widget.TextView result=findText(group.getChildAt(i),label);if(result!=null)return result;}}return null;}
 private void checkBounds(View view){if(view.getVisibility()!=View.VISIBLE)return;if(view instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View child=group.getChildAt(i);if(child.getVisibility()!=View.VISIBLE)continue;assertTrue("child exceeds card: "+child.getClass().getSimpleName()+" "+(child instanceof android.widget.TextView?((android.widget.TextView)child).getText():"")+" bottom="+child.getBottom()+" parent="+group.getClass().getSimpleName()+" height="+group.getHeight(),child.getTop()>=0&&child.getLeft()>=0&&child.getBottom()<=group.getHeight()&&child.getRight()<=group.getWidth());checkBounds(child);}}}

 @Test @Config(qualifiers="w768dp-h432dp-xhdpi") public void compactHeadUnitWithVehicleBarsAndLargerFonts() throws Exception {
  com.xy.launcher.NavBarService.u1=new com.xy.launcher.NavBarService();
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();
  try{Configuration config=new Configuration(activity.getResources().getConfiguration());config.fontScale=1.3f;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").putFloat("map_ratio",0.8f).commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);com.xy.launcher.ipc.CoreServiceClient.requests.get(com.xy.launcher.ipc.CoreServiceClient.requests.size()-1).onSuccess(new org.json.JSONObject().put("fl",245).put("fr",246).put("rl",247).put("rr",248));View content=activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(1536,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(864,View.MeasureSpec.EXACTLY));content.layout(0,0,1536,864);checkTextFits(content);checkBounds(content);for(String reading:new String[]{"245 kPa","246 kPa","247 kPa","248 kPa"}){android.widget.TextView value=findText(content,reading);assertNotNull(value);assertEquals("tyre reading must remain fully readable",0,value.getLayout().getEllipsisCount(0));}}
  finally{ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();com.xy.launcher.NavBarService.u1=null;}
 }

 @Test @Config(qualifiers="w853dp-h480dp-hdpi") public void headUnit1280By720FitsWithVehicleBarsAndLargeFonts() throws Exception {
  com.xy.launcher.NavBarService.u1=new com.xy.launcher.NavBarService();org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();
  try{Configuration config=new Configuration(activity.getResources().getConfiguration());config.fontScale=1.3f;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").putFloat("map_ratio",0.8f).commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);com.xy.launcher.ipc.CoreServiceClient.requests.get(com.xy.launcher.ipc.CoreServiceClient.requests.size()-1).onSuccess(new org.json.JSONObject().put("fl",245).put("fr",246).put("rl",247).put("rr",248));View content=activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(1280,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY));content.layout(0,0,1280,720);checkTextFits(content);checkBounds(content);assertNativeMapAboveShortcuts(content);assertIndicatorClearOfMapBar(content);assertUnifiedMapBar(content,new String[]{"回家","去公司","全屏打开","选地图","放大"});for(String reading:new String[]{"245 kPa","246 kPa","247 kPa","248 kPa"})assertEquals("tyre reading fully visible",0,findText(content,reading).getLayout().getEllipsisCount(0));}
  finally{ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();com.xy.launcher.NavBarService.u1=null;}
 }
 /** Phone resource boundary measured with cmd overlay lookup: navigation bar is 16dp, not Android10's default 48dp. */
 public static class PhoneLandscapeActivity extends Activity {
  private android.content.res.Resources phone;
  @Override public android.content.res.Resources getResources(){if(phone==null){android.content.res.Resources base=super.getResources();phone=new android.content.res.Resources(base.getAssets(),base.getDisplayMetrics(),base.getConfiguration()){
   @Override public int getDimensionPixelSize(int id){try{if(getResourceEntryName(id).equals("navigation_bar_height"))return 60;}catch(Exception ignored){}return base.getDimensionPixelSize(id);}
  };}return phone;}
 }
 @Test @Config(qualifiers="w808dp-h384dp-land-xxxhdpi") public void phoneLandscapeWithOriginalBarsMustNotClipMusicText() throws Exception {
  com.xy.launcher.NavBarService.u1=new com.xy.launcher.NavBarService();org.robolectric.android.controller.ActivityController<PhoneLandscapeActivity> lifecycle=Robolectric.buildActivity(PhoneLandscapeActivity.class).setup();Activity activity=lifecycle.get();
  try{android.util.DisplayMetrics metrics=activity.getResources().getDisplayMetrics();metrics.density=metrics.scaledDensity=3.75f;metrics.densityDpi=600;activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);View content=activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(3031,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1440,View.MeasureSpec.EXACTLY));content.layout(0,0,3031,1440);checkTextFits(content);checkBounds(content);assertNativeMapAboveShortcuts(content);}
  finally{ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();com.xy.launcher.NavBarService.u1=null;}
 }

 @Test public void iconOnlyButtonsDrawGlyphAtExactCenter() throws Exception {
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();
  try{ModernDesktop.attach(activity);java.lang.reflect.Field all=ModernDesktop.class.getDeclaredField("instances");all.setAccessible(true);ModernDesktop ui=(ModernDesktop)((java.util.Map<?,?>)all.get(null)).get(activity);android.widget.TextView button=ui.transportButton("设置","settings",()->{});final RectF drawn=new RectF();android.graphics.drawable.Drawable glyph=new android.graphics.drawable.Drawable(){public void draw(Canvas c){Matrix matrix=new Matrix();c.getMatrix(matrix);drawn.set(getBounds());matrix.mapRect(drawn);}public void setAlpha(int a){}public void setColorFilter(ColorFilter f){}public int getOpacity(){return PixelFormat.TRANSLUCENT;}};glyph.setBounds(0,0,44,44);button.setCompoundDrawables(null,glyph,null,null);button.measure(View.MeasureSpec.makeMeasureSpec(80,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(88,View.MeasureSpec.EXACTLY));button.layout(0,0,80,88);button.draw(new Canvas(Bitmap.createBitmap(80,88,Bitmap.Config.ARGB_8888)));assertEquals("icon horizontal center",40,drawn.centerX(),1);assertEquals("icon vertical center",44,drawn.centerY(),1);}
  finally{ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();}
 }
 @Test public void originalBitmapIconsHaveConsistentVisibleSizeAndCenter() throws Exception {
  Activity activity=Robolectric.buildActivity(Activity.class).setup().get();
  for(String name:new String[]{"nav_home","nav_apps"}){Bitmap original=BitmapFactory.decodeFile(System.getProperty("carui.apk")+"/res/drawable-nodpi/"+name+".png");assertNotNull(original);android.content.res.Resources base=activity.getResources();android.content.res.Resources resources=new android.content.res.Resources(base.getAssets(),base.getDisplayMetrics(),base.getConfiguration()){@Override public int getIdentifier(String n,String type,String pkg){return n.equals(name)?123:0;}@Override public android.graphics.drawable.Drawable getDrawable(int id,android.content.res.Resources.Theme theme){return new BitmapDrawable(this,original);}};android.content.Context context=new android.content.ContextWrapper(activity){@Override public android.content.res.Resources getResources(){return resources;}};
   android.graphics.drawable.Drawable icon=DesktopIcon.create(context,name.equals("nav_home")?"home":"apps",48,Color.WHITE);Bitmap result=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);icon.draw(new Canvas(result));int left=48,top=48,right=0,bottom=0;for(int y=0;y<48;y++)for(int x=0;x<48;x++)if(Color.alpha(result.getPixel(x,y))>16){left=Math.min(left,x);top=Math.min(top,y);right=Math.max(right,x+1);bottom=Math.max(bottom,y+1);}assertTrue("original transparent margins must not shrink glyph: "+name,Math.max(right-left,bottom-top)>=32);assertEquals("visible glyph horizontal center",24,(left+right)/2f,2);assertEquals("visible glyph vertical center",24,(top+bottom)/2f,2);
  }
 }
 @Test public void compactFailureExplainsAdbAndFitsPanel() throws Exception {
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();AppHost host=new AppHost(activity);
  try{java.lang.reflect.Method fail=AppHost.class.getDeclaredMethod("fail",String.class,Throwable.class);fail.setAccessible(true);fail.invoke(host,"应用启动失败：高德地图",new IllegalStateException("ADB 无响应"));host.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(160,View.MeasureSpec.EXACTLY));host.layout(0,0,360,160);java.lang.reflect.Field f=AppHost.class.getDeclaredField("message");f.setAccessible(true);android.widget.TextView message=(android.widget.TextView)f.get(host);assertTrue("failure must identify the desktop's missing ADB channel",message.getText().toString().contains("ADB"));assertTrue("failure text fits compact second-app panel",message.getLayout().getHeight()<=message.getHeight()-message.getCompoundPaddingTop()-message.getCompoundPaddingBottom());}
  finally{host.close();lifecycle.pause().stop().destroy();}
 }
 private void assertUnifiedMapBar(View content,String[] names){
  ViewGroup parent=(ViewGroup)findText(content,names[0]).getParent();
  int previous=-1,width=-1;
  float density=content.getResources().getDisplayMetrics().density;
  assertEquals("unified map bar height is 44dp",Math.round(44*density),parent.getHeight());
  for(String name:names){android.widget.TextView action=findText(content,name);assertNotNull(action);assertSame("all actions must share unified bottom mapBar",parent,action.getParent());assertTrue("touch height remains at least 44dp",action.getHeight()>=Math.round(44*density));
   if(width!=-1)assertTrue("equal action slots",Math.abs(width-action.getWidth())<=2);width=action.getWidth();assertTrue("no overlapping action slots",action.getLeft()>=previous);previous=action.getRight();
   assertNotNull(action.getLayout());assertEquals("all map action text is readable: "+name,0,action.getLayout().getEllipsisCount(0));
  }
 }
 private void assertNativeMapAboveShortcuts(View content){
  View shortcuts=(View)findText(content,"全屏打开").getParent();ViewGroup panel=(ViewGroup)shortcuts.getParent();
  AppHost host=null;for(int i=0;i<panel.getChildCount();i++)if(panel.getChildAt(i) instanceof AppHost)host=(AppHost)panel.getChildAt(i);
  assertNotNull("map shortcuts must belong to the real map host panel",host);
  assertEquals("map top-right must be completely clear of overlays (only AppHost + bottom mapBar)",2,panel.getChildCount());
  View surface=host.getChildAt(0);assertTrue(surface instanceof SurfaceView);
  Rect nativeBounds=new Rect(),shortcutBounds=new Rect();surface.getDrawingRect(nativeBounds);panel.offsetDescendantRectToMyCoords(surface,nativeBounds);shortcuts.getDrawingRect(shortcutBounds);panel.offsetDescendantRectToMyCoords(shortcuts,shortcutBounds);
  assertTrue("native map buttons must remain strictly above unified 44dp bottom bar: surface="+nativeBounds+" shortcuts="+shortcutBounds,nativeBounds.bottom<=shortcutBounds.top);
  assertTrue("native map keeps a usable display height",surface.getHeight()>=100);assertEquals("reserve only bottom space",panel.getWidth(),surface.getWidth());
 }
 /** 页码指示器透明热区不得与地图底栏矩形相交（否则会抢走底栏中间按钮的触摸），且热区不小于 96×36dp。 */
 private void assertIndicatorClearOfMapBar(View content){
  ViewGroup root=(ViewGroup)content;View bar=(View)findText(content,"全屏打开").getParent();View indicator=findDesc(content,"页面切换指示器");assertNotNull(indicator);
  float density=content.getResources().getDisplayMetrics().density;
  assertTrue("indicator touch width at least 96dp",indicator.getWidth()>=Math.round(96*density));assertTrue("indicator touch height at least 36dp",indicator.getHeight()>=Math.round(36*density));
  Rect barRect=new Rect(),indicatorRect=new Rect();bar.getDrawingRect(barRect);root.offsetDescendantRectToMyCoords(bar,barRect);indicator.getDrawingRect(indicatorRect);root.offsetDescendantRectToMyCoords(indicator,indicatorRect);
  assertFalse("page indicator touch zone must not overlap map bar: indicator="+indicatorRect+" bar="+barRect,Rect.intersects(barRect,indicatorRect));
 }
 private View findDesc(View view,String desc){if(view.getContentDescription()!=null&&desc.contentEquals(view.getContentDescription()))return view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View got=findDesc(group.getChildAt(i),desc);if(got!=null)return got;}}return null;}
 @Test public void mapControlsUseCompactEqualSlotsWithoutPackageTitle() throws Exception {
  org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();
  try{activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").putString("map_package",Policy.CLONE).commit();android.content.pm.PackageInfo pkg=new android.content.pm.PackageInfo();pkg.packageName=Policy.CLONE;pkg.applicationInfo=new android.content.pm.ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;pkg.applicationInfo.nonLocalizedLabel="高德地图 · 社区版";Shadows.shadowOf(activity.getPackageManager()).installPackage(pkg);ModernDesktop.attach(activity);ModernDesktop.resumed(activity);View content=activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));content.layout(0,0,1920,1080);
   assertNull("package label must not occupy map canvas",findText(content,"高德地图 · 社区版"));assertUnifiedMapBar(content,new String[]{"回家","去公司","全屏打开","选地图","放大"});assertNativeMapAboveShortcuts(content);assertIndicatorClearOfMapBar(content);checkTextFits(content);checkBounds(content);
  }finally{ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();}
 }
 @Test @Config(qualifiers="w768dp-h432dp-xhdpi") public void mapActionsRemainReadableOnNarrowMapAndLargeFonts() throws Exception {
  com.xy.launcher.NavBarService.u1=new com.xy.launcher.NavBarService();org.robolectric.android.controller.ActivityController<Activity> lifecycle=Robolectric.buildActivity(Activity.class).setup();Activity activity=lifecycle.get();
  try{Configuration config=new Configuration(activity.getResources().getConfiguration());config.fontScale=1.3f;activity.getResources().updateConfiguration(config,activity.getResources().getDisplayMetrics());activity.getSharedPreferences("mode2_prefs",0).edit().clear().putString("desktop_mode","modern").putFloat("map_ratio",0.5f).putBoolean("swapped",true).commit();ModernDesktop.attach(activity);ModernDesktop.resumed(activity);View content=activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(1536,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(864,View.MeasureSpec.EXACTLY));content.layout(0,0,1536,864);
   assertUnifiedMapBar(content,new String[]{"回家","去公司","全屏打开","选地图","放大"});assertNativeMapAboveShortcuts(content);checkTextFits(content);checkBounds(content);
  }finally{ModernDesktop.destroyed(activity);lifecycle.pause().stop().destroy();com.xy.launcher.NavBarService.u1=null;}
 }
}
