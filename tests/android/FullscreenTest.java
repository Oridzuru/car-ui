package com.xy.launcher.mode2;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import java.lang.reflect.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=29,shadows={DesktopTest.ReadySurface.class,FullscreenTest.TaskActivity.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class FullscreenTest {
 @Implements(Activity.class) public static class TaskActivity extends org.robolectric.shadows.ShadowActivity {
  boolean moved,allowMove=true,rejectStart;
  @Implementation protected boolean moveTaskToBack(boolean nonRoot){moved=allowMove;return allowMove;}
 }
 private DesktopTest harness;private AppHost host;private DesktopTest.ReadySurface owned;
 private Object field(Object o,String n)throws Exception{Field f=o.getClass().getDeclaredField(n);f.setAccessible(true);return f.get(o);}
 private Object call(Object o,String n,Class<?>[] types,Object...args)throws Exception{Method m=o.getClass().getDeclaredMethod(n,types);m.setAccessible(true);return m.invoke(o,args);}
 private ExecutorService worker()throws Exception{return (ExecutorService)field(host,"worker");}
 private void drain()throws Exception{worker().submit(()->{}).get(3,TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();}
 @Before public void setup()throws Exception{harness=new DesktopTest();harness.setup();LegacyPip.desktopReturned(harness.activity);host=new AppHost(harness.activity);SurfaceView s=(SurfaceView)host.getChildAt(0);owned=org.robolectric.shadow.api.Shadow.extract(s);s.layout(0,0,200,100);host.select(Policy.CLONE);drain();assertTrue(host.isStarted());o.na.commands.clear();}
 @After public void cleanup(){if(host!=null)host.close();if(owned!=null){owned.surface.release();owned.texture.release();}if(harness!=null){LegacyPip.mode(harness.activity,false);LegacyPip.desktopReturned(harness.activity);LegacyPip.restoreBarsIfHidden();harness.cleanup();}}
 @Test public void layoutActivationCannotCancelPendingFullscreen()throws Exception{
  CountDownLatch release=new CountDownLatch(1);worker().execute(()->{try{release.await();}catch(InterruptedException ignored){}});
  try{int[] launched={0};host.openFullscreen(()->launched[0]++);host.setActive(true);release.countDown();drain();assertEquals(1,launched[0]);assertTrue("no virtual-screen launch during full-screen handoff",o.na.commands.isEmpty());}finally{release.countDown();}
 }
 @Test public void layoutActivationAfterFullscreenCannotPullTaskBack()throws Exception{host.openFullscreen(()->{});drain();host.setActive(true);drain();assertTrue("full-screen task must stay outside card",o.na.commands.isEmpty());}
 @Test public void ordinaryDesktopReturnRechecksTheTaskInsteadOfTrustingOldStartedFlag()throws Exception{
  int display=host.displayId();host.desktopStopped();host.setActive(false);host.setActive(true);drain();
  assertEquals("task may have moved or disappeared while desktop was hidden",1,o.na.commands.size());
  assertTrue(o.na.commands.get(0).contains("--display "+display));assertTrue(host.isStarted());
  host.setActive(true);drain();assertEquals("layout refresh must not relaunch repeatedly",1,o.na.commands.size());
 }
 private View description(View root,String name){if(root.getContentDescription()!=null&&name.contentEquals(root.getContentDescription()))return root;if(root instanceof ViewGroup){ViewGroup g=(ViewGroup)root;for(int i=0;i<g.getChildCount();i++){if(g.getChildAt(i).getVisibility()!=View.VISIBLE)continue;View v=description(g.getChildAt(i),name);if(v!=null)return v;}}return null;}
 private View control(String label){View v=description(harness.activity.findViewById(android.R.id.content),label);assertNotNull(label,v);return v;}
 private void modern(){harness.activity.getSharedPreferences("mode2_prefs",0).edit().putString("desktop_mode","modern").commit();ModernDesktop.attach(harness.activity);ModernDesktop.resumed(harness.activity);}
 private void settleDesktop()throws Exception{
  Field entries=ModernDesktop.class.getDeclaredField("instances");entries.setAccessible(true);Object ui=((java.util.Map<?,?>)entries.get(null)).get(harness.activity);if(ui==null)return;
  for(int pass=0;pass<3;pass++){for(String name:new String[]{"mapHost","secondHost","externalLaunch"}){Object owner=field(ui,name);if(owner!=null)((ExecutorService)field(owner,"worker")).submit(()->{}).get(3,TimeUnit.SECONDS);}Shadows.shadowOf(Looper.getMainLooper()).idle();}
 }
 private boolean legacyAllowed()throws Exception{return (Boolean)Class.forName("com.xy.launcher.mode2.LegacyPip").getMethod("allowed",Context.class).invoke(null,harness.activity);}
 @Test public void legacyHostingIsPausedInModernModeAndRestoredInClassicWithoutEditingSettings()throws Exception{
  harness.activity.getSharedPreferences("launcher_prefs",0).edit().putBoolean("pip_enabled",true).putBoolean("floating_window_enabled",true).putBoolean("pip_last_visible",true).commit();modern();assertFalse(legacyAllowed());
  chooseClassic();settleDesktop();assertTrue(legacyAllowed());
  for(String key:new String[]{"pip_enabled","floating_window_enabled","pip_last_visible"})assertTrue("keep old setting "+key,harness.activity.getSharedPreferences("launcher_prefs",0).getBoolean(key,false));
 }
 @Test public void legacyWorkerCannotLaunchWhileModernAndNeverForceStopsMap()throws Exception{
  modern();Class<?> type=Class.forName("com.xy.launcher.mode2.LegacyPip");Method exec=type.getMethod("execAdbCmd",String.class,int.class);o.na.commands.clear();exec.invoke(null,"am start-activity -W --display 8 -n com.autonavi.amapautoclone/com.autonavi.amapauto.MainMapActivity",7000);assertTrue(o.na.commands.isEmpty());
  chooseClassic();settleDesktop();
  exec.invoke(null,"am force-stop com.autonavi.amapautoclone",3000);assertTrue(o.na.commands.isEmpty());exec.invoke(null,"am start-activity -S -W --display 8 -n com.autonavi.amapautoclone/com.autonavi.amapauto.MainMapActivity",7000);assertEquals(1,o.na.commands.size());assertFalse(o.na.commands.get(0).contains("-S "));exec.invoke(null,"am force-stop example.player",3000);assertEquals("am force-stop example.player",o.na.commands.get(1));
 }
 @Test public void headerTaskButtonsKeepCompactOrderAndSeparateTouchTargets(){modern();View wall=control("随机壁纸"),settings=control("设置"),min=control("最小化智UI");assertSame(wall.getParent(),min.getParent());ViewGroup row=(ViewGroup)wall.getParent();assertTrue(row.indexOfChild(wall)<row.indexOfChild(settings));assertTrue(row.indexOfChild(settings)<row.indexOfChild(min));assertTrue(min.getLayoutParams().height>=44*harness.activity.getResources().getDisplayMetrics().density);
  View content=harness.activity.findViewById(android.R.id.content);content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));content.layout(0,0,1920,1080);float density=harness.activity.getResources().getDisplayMetrics().density;
  for(View slot:new View[]{wall,settings,min}){assertTrue(slot instanceof FrameLayout);View glyph=((FrameLayout)slot).getChildAt(0);assertTrue("compact visual glyph",glyph.getWidth()<=36*density);assertEquals("glyph vertically centered",slot.getHeight()/2f,glyph.getTop()+glyph.getHeight()/2f,1f);assertEquals("touch target vertically centered",row.getHeight()/2f,slot.getTop()+slot.getHeight()/2f,1f);}
  assertTrue("no overlap between header slots",settings.getLeft()>=wall.getRight()&&min.getLeft()>=settings.getRight());
 }
 @Test public void minimizeOnlyBackgroundsLauncherTask(){modern();control("最小化智UI").performClick();assertFalse(harness.activity.isFinishing());assertTrue(((TaskActivity)org.robolectric.shadow.api.Shadow.extract(harness.activity)).moved);assertTrue(o.na.commands.isEmpty());}
 private void installHome(){PackageInfo pkg=new PackageInfo();pkg.packageName="com.android.launcher3";pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;Shadows.shadowOf(harness.activity.getPackageManager()).installPackage(pkg);ResolveInfo r=new ResolveInfo();r.activityInfo=new ActivityInfo();r.activityInfo.packageName=pkg.packageName;r.activityInfo.name=pkg.packageName+".Launcher";r.activityInfo.applicationInfo=pkg.applicationInfo;Shadows.shadowOf(harness.activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),r);}
 @Test public void exitOpensOtherHomeAndFinishesOnlyLauncherTask(){installHome();modern();control("最小化智UI").performLongClick();Intent intent=Shadows.shadowOf(harness.activity).getNextStartedActivity();assertNotNull(intent);assertEquals("com.android.launcher3",intent.getComponent().getPackageName());assertTrue(harness.activity.isFinishing());assertTrue(o.na.commands.isEmpty());}
 @Test public void exitWithoutOtherHomeKeepsLauncherUsable(){modern();control("最小化智UI").performLongClick();assertFalse(harness.activity.isFinishing());}
 @Test public void failedFullscreenReleasesLeaseAndRestoresEmbedding()throws Exception{
  int[] failures={0};host.openFullscreenChecked(()->false,()->{failures[0]++;host.setActive(true);});drain();drain();assertEquals(1,failures[0]);assertTrue(host.isStarted());assertTrue(legacyAllowed());assertEquals(1,o.na.commands.size());
 }
 @Test public void onlyRealStopThenReturnCanReclaimFullscreenTask()throws Exception{
  host.openFullscreen(()->{});drain();assertFalse(legacyAllowed());host.desktopReturned();host.setActive(true);drain();assertTrue(o.na.commands.isEmpty());assertFalse(legacyAllowed());host.desktopStopped();assertFalse(legacyAllowed());host.desktopReturned();host.setActive(true);drain();assertTrue(host.isStarted());assertTrue(legacyAllowed());assertEquals(1,o.na.commands.size());
 }
 @Test public void leavingBeforeHandoffCancelsLaunchAndReleasesLease()throws Exception{
  CountDownLatch release=new CountDownLatch(1);worker().execute(()->{try{release.await();}catch(InterruptedException ignored){}});
  try{int[] launched={0};host.openFullscreen(()->launched[0]++);host.desktopStopped();host.setActive(false);release.countDown();drain();assertEquals(0,launched[0]);assertTrue(legacyAllowed());}finally{release.countDown();}
 }
 @Test public void retryWhileFullscreenCannotStealTask()throws Exception{host.openFullscreen(()->{});drain();host.retry();host.setActive(true);drain();assertTrue(o.na.commands.isEmpty());assertFalse(legacyAllowed());}
 @Test public void duplicateFullscreenRequestAndCloseDoNotLeakLegacyLease()throws Exception{host.openFullscreen(()->{});host.openFullscreen(()->{});drain();host.close();assertTrue(legacyAllowed());}
 @Test public void minimizeFallsBackToOtherHomeWhenSystemRefusesTaskBackground(){installHome();modern();((TaskActivity)org.robolectric.shadow.api.Shadow.extract(harness.activity)).allowMove=false;control("最小化智UI").performClick();assertFalse(harness.activity.isFinishing());Intent home=Shadows.shadowOf(harness.activity).getNextStartedActivity();assertNotNull(home);assertEquals("com.android.launcher3",home.getComponent().getPackageName());}

 public static class FocusTarget {int focused;public void Ή(int display){focused=display;}}
 private Object legacyCall(String name,Class<?>[] signature,Object...args)throws Exception{return Class.forName("com.xy.launcher.mode2.LegacyPip").getMethod(name,signature).invoke(null,args);}
 @Test public void delayedLegacyShowChecksOwnershipWhenItRuns()throws Exception{
  Class<?> type=Class.forName("com.xy.launcher.mode2.LegacyPip");int[] calls={0};com.xy.launcher.NavBarService owner=new com.xy.launcher.NavBarService();owner.ϛ=true;Runnable callback=(Runnable)type.getMethod("guard",Object.class,Runnable.class).invoke(null,owner,(Runnable)()->calls[0]++);modern();callback.run();assertEquals(0,calls[0]);assertFalse("dropped continuation must clear original pending-show latch",owner.ϛ);chooseClassic();settleDesktop();callback.run();assertEquals(1,calls[0]);
 }
 @Test public void queuedRecoveryAndHomeAreBlockedButCleanupRemainsAllowed()throws Exception{
  modern();for(int kind:new int[]{3,5,10,15,-1})assertEquals(false,legacyCall("callbackAllowed",new Class<?>[]{Context.class,int.class},harness.activity,kind));for(int kind:new int[]{0,1,2,4,6,7,8,9})assertEquals(true,legacyCall("callbackAllowed",new Class<?>[]{Context.class,int.class},harness.activity,kind));
 }
 @Test public void oldWorkerCannotRefocusMapAfterOwnershipChanged()throws Exception{
  FocusTarget target=new FocusTarget();modern();legacyCall("focus",new Class<?>[]{Object.class,int.class},target,8);assertEquals(0,target.focused);chooseClassic();settleDesktop();legacyCall("focus",new Class<?>[]{Object.class,int.class},target,8);assertEquals(8,target.focused);
 }
 @Test public void coldClassicFullscreenAlsoHoldsLegacyOwnershipUntilReturn()throws Exception{
  Method install=DesktopTest.class.getDeclaredMethod("installCloneLauncher");install.setAccessible(true);install.invoke(harness);assertTrue(MapBridge.open(harness.activity,Policy.CLONE));assertFalse(legacyAllowed());
  Field entries=ModernDesktop.class.getDeclaredField("instances");entries.setAccessible(true);Object ui=((java.util.Map<?,?>)entries.get(null)).get(harness.activity);Object external=field(ui,"externalLaunch");((ExecutorService)field(external,"worker")).submit(()->{}).get(3,TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();assertNotNull(Shadows.shadowOf(harness.activity).getNextStartedActivity());assertFalse(legacyAllowed());ModernDesktop.resumed(harness.activity);assertTrue(legacyAllowed());
 }

 @Test public void stoppedOwnerFullscreenCanEmbedAgainOnReturn()throws Exception{
  host.openFullscreenChecked(()->true,()->fail("unexpected failure"),false);drain();host.desktopReturned();host.setActive(true);drain();assertTrue(host.isStarted());assertTrue(legacyAllowed());assertEquals(1,o.na.commands.size());
 }

 public static class LegacyManager {public boolean Θ=true;public long Π=android.os.SystemClock.uptimeMillis();int recoveries;public void Ο(){if(android.os.SystemClock.uptimeMillis()-Π>=2500){Π=android.os.SystemClock.uptimeMillis();recoveries++;}}}
 @Test public void switchingClassicRecoversOnlyExistingVisibleLegacyManagerAfterModernCommands()throws Exception{
  LegacyManager manager=new LegacyManager();com.xy.launcher.NavBarService service=new com.xy.launcher.NavBarService();service.β=manager;com.xy.launcher.NavBarService.u1=service;
  try{modern();chooseClassic();assertEquals(0,manager.recoveries);settleDesktop();assertEquals(1,manager.recoveries);
   manager.Θ=false;Class.forName("com.xy.launcher.mode2.LegacyPip").getDeclaredMethod("restoreVisible",Context.class).invoke(null,harness.activity);assertEquals(1,manager.recoveries);
  }finally{com.xy.launcher.NavBarService.u1=null;}
 }
 @Test public void classicTransitionKeepsDisplayAliveUntilHibernateAndReclaimsOnLegacyReturn()throws Exception{
  modern();Field entries=ModernDesktop.class.getDeclaredField("instances");entries.setAccessible(true);ModernDesktop ui=(ModernDesktop)((java.util.Map<?,?>)entries.get(null)).get(harness.activity);AppHost map=(AppHost)field(ui,"mapHost");SessionState state=(SessionState)field(map,"state");assertTrue(state.finish(state.begin(),true));
  chooseClassic();settleDesktop();assertTrue("Page 0 切回不立即销毁第 2 页显示区会话，保持毫秒级切回",state.started());
  // 若用户在第 1 页激活了旧版画中画抢走地图，滑回第 2 页后自动 reclaimTask 重新夺回。
  LegacyPip.markLegacyActivated();ui.switchToPage(1,false);assertFalse("旧画中画抢占后滑回第 2 页应触发 reclaimTask 重置会话",state.started());
 }

 private Object desktop()throws Exception{Field entries=ModernDesktop.class.getDeclaredField("instances");entries.setAccessible(true);return ((java.util.Map<?,?>)entries.get(null)).get(harness.activity);}
 private void chooseClassic(){try{((ModernDesktop)desktop()).switchToPage(0,false);}catch(Exception e){throw new RuntimeException(e);}}
 private void chooseModern(){try{((ModernDesktop)desktop()).switchToPage(1,false);}catch(Exception e){throw new RuntimeException(e);}}
 private void cloneDesktop()throws Exception{Method install=DesktopTest.class.getDeclaredMethod("installCloneLauncher");install.setAccessible(true);install.invoke(harness);harness.activity.getSharedPreferences("mode2_prefs",0).edit().putString("map_package",Policy.CLONE).commit();modern();}
 private CountDownLatch block(ExecutorService queue){CountDownLatch release=new CountDownLatch(1);queue.execute(()->{try{release.await();}catch(InterruptedException ignored){}});return release;}
 @Test public void switchingClassicCancelsQueuedFullscreenRatherThanOpeningMapLater()throws Exception{
  cloneDesktop();ExecutorService queue=(ExecutorService)field(field(desktop(),"mapHost"),"worker");CountDownLatch release=block(queue);
  try{control("全屏打开").performClick();chooseClassic();release.countDown();settleDesktop();assertNull("mode choice supersedes queued fullscreen",Shadows.shadowOf(harness.activity).getNextStartedActivity());assertTrue("classic must regain legacy ownership",legacyAllowed());}finally{release.countDown();}
 }
 @Test public void classicRecoveryWaitsUntilDesktopReturnsFromSystemHome()throws Exception{
  cloneDesktop();LegacyManager manager=new LegacyManager();com.xy.launcher.NavBarService service=new com.xy.launcher.NavBarService();service.β=manager;com.xy.launcher.NavBarService.u1=service;ExecutorService queue=(ExecutorService)field(field(desktop(),"mapHost"),"worker");CountDownLatch release=block(queue);
  try{chooseClassic();ModernDesktop.stopped(harness.activity);release.countDown();settleDesktop();assertEquals("background desktop must not reclaim map/focus",0,manager.recoveries);ModernDesktop.resumed(harness.activity);settleDesktop();assertEquals("deferred recovery must run once on visible return",1,manager.recoveries);}finally{release.countDown();com.xy.launcher.NavBarService.u1=null;}
 }
 @Test public void changingMapWhileFullscreenQueuedReactivatesNewCard()throws Exception{
  cloneDesktop();Object ui=desktop();AppHost map=(AppHost)field(ui,"mapHost");ExecutorService queue=(ExecutorService)field(map,"worker");CountDownLatch release=block(queue);
  PackageInfo pkg=new PackageInfo();pkg.packageName="example.othermap";pkg.applicationInfo=new ApplicationInfo();pkg.applicationInfo.packageName=pkg.packageName;pkg.applicationInfo.nonLocalizedLabel="Other map";Shadows.shadowOf(harness.activity.getPackageManager()).installPackage(pkg);ResolveInfo option=new ResolveInfo();option.activityInfo=new ActivityInfo();option.activityInfo.packageName=pkg.packageName;option.activityInfo.name="example.othermap.Main";option.activityInfo.applicationInfo=pkg.applicationInfo;Shadows.shadowOf(harness.activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),option);
  try{control("全屏打开").performClick();((ModernDesktop)ui).pickApplication(true);android.app.AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();android.widget.ListView list=dialog.getListView();int selected=-1;for(int i=0;i<list.getAdapter().getCount();i++)if(list.getAdapter().getItem(i).toString().contains("example.othermap"))selected=i;assertTrue(selected>=0);list.performItemClick(null,selected,selected);release.countDown();settleDesktop();assertNull("old fullscreen request cancelled",Shadows.shadowOf(harness.activity).getNextStartedActivity());assertEquals("example.othermap",map.target());assertTrue("new map card must be active immediately",(Boolean)field(map,"active"));}finally{release.countDown();}
 }
 private boolean homeAllowed(int kind)throws Exception{
  try{return (Boolean)legacyCall("homeCallbackAllowed",new Class<?>[]{Context.class,int.class},harness.activity,kind);}catch(NoSuchMethodException missing){fail("delayed original HOME has no presentation ownership policy");return false;}
 }
 @Test public void minimizeBlocksDelayedAutostartHomeUntilUserReturns()throws Exception{
  modern();assertTrue("normal startup return HOME remains available",homeAllowed(3));control("最小化智UI").performClick();assertFalse("old delayed HOME cannot undo minimize",homeAllowed(3));for(int kind:new int[]{0,1,2})assertTrue("unrelated original worker preserved",homeAllowed(kind));ModernDesktop.resumed(harness.activity);assertTrue(homeAllowed(3));
 }
 @Test public void exitBlocksDelayedAutostartHomeAfterTaskDestroyed()throws Exception{
  installHome();modern();control("最小化智UI").performLongClick();assertTrue(harness.activity.isFinishing());ModernDesktop.destroyed(harness.activity);assertFalse("service callback must not recreate an exited task",homeAllowed(3));
 }
 @Test public void classicFullscreenProtectionSurvivesOwnerDestructionUntilExplicitReturn()throws Exception{
  Method install=DesktopTest.class.getDeclaredMethod("installCloneLauncher");install.setAccessible(true);install.invoke(harness);MapBridge.open(harness.activity,Policy.CLONE);settleDesktop();ModernDesktop.stopped(harness.activity);ModernDesktop.destroyed(harness.activity);assertFalse("surviving original service must not pull fullscreen map back",legacyAllowed());
  org.robolectric.android.controller.ActivityController<Activity> next=Robolectric.buildActivity(Activity.class).setup();try{ModernDesktop.resumed(next.get());assertTrue("user return releases retained ownership",legacyAllowed());}finally{ModernDesktop.destroyed(next.get());next.pause().stop().destroy();}
 }
 @Test public void pendingMapFullscreenCannotUndoMinimizeOrExit()throws Exception{
  cloneDesktop();installHome();ExecutorService queue=(ExecutorService)field(field(desktop(),"mapHost"),"worker");
  for(boolean doExit:new boolean[]{false,true}){CountDownLatch release=block(queue);try{control("全屏打开").performClick();if(doExit)control("最小化智UI").performLongClick();else control("最小化智UI").performClick();Intent home=Shadows.shadowOf(harness.activity).getNextStartedActivity();if(home!=null)assertEquals("com.android.launcher3",home.getComponent().getPackageName());release.countDown();settleDesktop();assertNull("queued fullscreen must not override "+(doExit?"退出智UI":"最小化智UI"),Shadows.shadowOf(harness.activity).getNextStartedActivity());if(!doExit)ModernDesktop.resumed(harness.activity);}finally{release.countDown();}}
 }
 @Test public void classicChoiceAlsoCancelsUnmatchedExternalFullscreen()throws Exception{
  cloneDesktop();ExecutorService queue=(ExecutorService)field(field(desktop(),"externalLaunch"),"worker");CountDownLatch release=block(queue);int[] opened={0};
  try{ModernDesktop.openOnMainScreen(harness.activity,"example.player",()->{opened[0]++;return true;});chooseClassic();release.countDown();settleDesktop();assertEquals("mode choice must also cancel external dispatcher",0,opened[0]);assertTrue(legacyAllowed());}finally{release.countDown();}
 }
 @Test public void modernChoiceSupersedesQueuedClassicFullscreen()throws Exception{
  Method install=DesktopTest.class.getDeclaredMethod("installCloneLauncher");install.setAccessible(true);install.invoke(harness);ModernDesktop.resumed(harness.activity);ExecutorService queue=(ExecutorService)field(field(desktop(),"externalLaunch"),"worker");CountDownLatch release=block(queue);
  try{MapBridge.open(harness.activity,Policy.CLONE);chooseModern();release.countDown();settleDesktop();assertNull("old fullscreen must not override modern desktop choice",Shadows.shadowOf(harness.activity).getNextStartedActivity());}finally{release.countDown();}
 }
 @Test public void originalPipCloseCannotSendHomeDuringFullscreen()throws Exception{
  try{legacyCall("closeHome",new Class<?>[]{Context.class,Intent.class},harness.activity,new Intent("test.original.home"));}catch(NoSuchMethodException missing){fail("old PiP close HOME lacks ownership protection");}
  assertNotNull("normal classic PiP close preserves HOME",Shadows.shadowOf(harness.activity).getNextStartedActivity());host.openFullscreen(()->{});drain();legacyCall("closeHome",new Class<?>[]{Context.class,Intent.class},harness.activity,new Intent("test.original.home"));assertNull("PiP close must not cover fullscreen map",Shadows.shadowOf(harness.activity).getNextStartedActivity());
 }
 @Test public void delayedPipCloseHomeHonorsDismissalAndPreservesCleanup()throws Exception{
  modern();control("最小化智UI").performClick();
  try{assertEquals(false,legacyCall("cleanupCallbackAllowed",new Class<?>[]{Context.class,int.class},harness.activity,6));}catch(NoSuchMethodException missing){fail("delayed PiP close HOME lacks ownership protection");}
  for(int kind:new int[]{0,1,2,3,4,5,7,10})assertEquals(true,legacyCall("cleanupCallbackAllowed",new Class<?>[]{Context.class,int.class},harness.activity,kind));ModernDesktop.resumed(harness.activity);chooseClassic();settleDesktop();assertEquals(true,legacyCall("cleanupCallbackAllowed",new Class<?>[]{Context.class,int.class},harness.activity,6));
 }
 @Test public void classicFullscreenUsingExistingHostRetainsProtectionAfterDestroy()throws Exception{
  cloneDesktop();chooseClassic();settleDesktop();MapBridge.open(harness.activity,Policy.CLONE);settleDesktop();assertFalse("fullscreen blocks autostart HOME",homeAllowed(3));ModernDesktop.stopped(harness.activity);ModernDesktop.destroyed(harness.activity);assertFalse("embedded host transfers ownership before releasing its lease",legacyAllowed());assertFalse(homeAllowed(3));
  org.robolectric.android.controller.ActivityController<Activity> next=Robolectric.buildActivity(Activity.class).setup();try{ModernDesktop.resumed(next.get());assertTrue(legacyAllowed());assertTrue(homeAllowed(3));}finally{ModernDesktop.destroyed(next.get());next.pause().stop().destroy();}
 }
 public static class FakeVehiclePanel {
  public ViewGroup ͱ;public boolean ͷ=true;public View Ͳ;public int closed;
  public void Σ(){closed++;ͷ=false;if(ͱ!=null){ͱ.removeAllViews();ͱ.setVisibility(View.GONE);}Ͳ=null;}
 }
 public static class FakeQuickPanel {
  public ViewGroup ͷ;public boolean Έ=true;public View ͻ;public int closed;
  public void Β(){Φ();}
  public void Φ(){closed++;Έ=false;if(ͷ!=null){ͷ.removeAllViews();ͷ.setVisibility(View.GONE);}ͻ=null;}
 }
 public static class SuspendableLegacyManager extends LegacyManager {
  public boolean Ϋ;public SurfaceView Ε;public int hides,shows;
  public void ΰ(boolean hide){Ϋ=hide;if(hide)hides++;else shows++;}
 }
 @Test public void exitHidesBarsDetachesPanelsBlocksBootHomeAndRestoresOnReturn()throws Exception{
  installHome();
  com.xy.launcher.NavBarService service=new com.xy.launcher.NavBarService();
  FakeVehiclePanel vehicle=new FakeVehiclePanel();vehicle.ͱ=new FrameLayout(harness.activity);vehicle.Ͳ=new View(harness.activity);
  FakeQuickPanel quick=new FakeQuickPanel();quick.ͷ=new FrameLayout(harness.activity);quick.ͻ=new View(harness.activity);
  service.ή=vehicle;service.α=quick;service.ό=true;service.l1=new View(harness.activity);com.xy.launcher.NavBarService.u1=service;
  try{
   modern();
   control("最小化智UI").performLongClick();
   assertTrue("退出智UI后必须隐藏原版底栏与顶栏",LegacyPip.barsHidden());
   assertTrue("退出必须触发 NavBarService.Κ() 同步栏显隐",service.barSyncs>=1);
   assertNull("退出必须清空车控容器引用避免悬浮窗失灵",vehicle.ͱ);
   assertEquals(1,vehicle.closed);
   assertFalse("退出解绑车控后必须同步清零 NavBarService.ό 标记",service.ό);
   assertNull("退出必须清空快捷面板容器引用避免悬浮窗失灵",quick.ͷ);
   assertEquals(1,quick.closed);
   assertEquals("归属当前 Activity 的底栏编辑器也须同步收起",1,service.editorClosed);
   assertFalse("退出后必须拦截 BootReceiver/o/d80 拉回前台",LegacyPip.bootHomeAllowed(harness.activity));
   ModernDesktop.destroyed(harness.activity);
   assertFalse("销毁后不得误设 retainedFullscreen 影响后续逻辑",LegacyPip.bootHomeAllowed(harness.activity));
   int syncBeforeReturn=service.barSyncs;
   org.robolectric.android.controller.ActivityController<Activity> next=Robolectric.buildActivity(Activity.class).setup();
   try{
    ModernDesktop.resumed(next.get());
    assertFalse("重新打开智UI必须恢复底栏与顶栏可见",LegacyPip.barsHidden());
    assertTrue("重进智UI必须重新调用 Κ() 恢复原版栏",service.barSyncs>syncBeforeReturn);
    assertTrue(LegacyPip.bootHomeAllowed(next.get()));
   }finally{ModernDesktop.destroyed(next.get());next.pause().stop().destroy();}
  }finally{LegacyPip.restoreBarsIfHidden();com.xy.launcher.NavBarService.u1=null;}
 }
 @Test public void minimizeReleasesVirtualDisplayWithoutFreezingVisibleFlag()throws Exception{
  modern();
  AppHost map=(AppHost)field(desktop(),"mapHost");
  SurfaceView s=(SurfaceView)map.getChildAt(0);s.layout(0,0,400,200);map.surfaceChanged(s.getHolder(),0,400,200);
  assertTrue("最小化前应已建立虚拟显示区",map.displayId()>=0);
  control("最小化智UI").performClick();
  assertEquals("最小化必须释放虚拟屏，防止地图滞留虚拟屏", -1, map.displayId());
  map.surfaceChanged(s.getHolder(),0,400,200);
  assertEquals("最小化过渡期内 surfaceChanged 不得重建虚拟屏拉回地图",-1,map.displayId());
  assertTrue("最小化不手动硬调 stop()，防止未切离前台时界面假死",(Boolean)field(desktop(),"visible"));
  assertFalse("最小化后拦截 BootReceiver/o/d80 拉回",LegacyPip.bootHomeAllowed(harness.activity));
 }
 @Test public void enteringModernSuspendsVisibleLegacyPipAndClassicRestoresIt()throws Exception{
  SuspendableLegacyManager manager=new SuspendableLegacyManager();
  manager.Ε=new SurfaceView(harness.activity);manager.Ε.setVisibility(View.VISIBLE);
  com.xy.launcher.NavBarService service=new com.xy.launcher.NavBarService();service.β=manager;com.xy.launcher.NavBarService.u1=service;
  try{
   modern();
   assertTrue("切入第二桌面必须隐藏原版 PiP 避免悬浮遮挡",manager.Ϋ);
   assertEquals(1,manager.hides);
   assertEquals("切入第二桌面必须隐藏旧 SurfaceView 防止图层穿透",View.INVISIBLE,manager.Ε.getVisibility());
   chooseClassic();settleDesktop();
   assertFalse("切回旧版桌面必须恢复原版 PiP 显示状态",manager.Ϋ);
   assertEquals(1,manager.shows);
   assertEquals(View.VISIBLE,manager.Ε.getVisibility());
   assertEquals(1,manager.recoveries);
  }finally{com.xy.launcher.NavBarService.u1=null;}
 }
 @Test public void stalledFullscreenWithoutOnStopRecoversAfterTimeout()throws Exception{
  int[] recovered={0};
  host.openFullscreenChecked(()->true,()->{recovered[0]++;host.setActive(true);},true);
  drain();
  assertFalse("全屏启动刚完成时仍持有保护租约",legacyAllowed());
  // 包含窗口失焦时的宽限复核周期，确保无论当前单测焦点状态如何均触发最终自愈。
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ExternalLaunch.FULLSCREEN_STOP_TIMEOUT_MS+ExternalLaunch.FULLSCREEN_RECHECK_MS+200));
  drain();
  assertEquals("超时未收到 onStop 时必须自动解除全屏死锁",1,recovered[0]);
  assertTrue("超时自愈后必须释放租约",legacyAllowed());
  assertTrue("超时自愈后地图卡片恢复嵌入启动",host.isStarted());
 }
 @Test public void otherHomeSkipsFallbackHome()throws Exception{
  PackageInfo fallback=new PackageInfo();fallback.packageName="com.android.settings";fallback.applicationInfo=new ApplicationInfo();fallback.applicationInfo.packageName=fallback.packageName;
  Shadows.shadowOf(harness.activity.getPackageManager()).installPackage(fallback);
  ResolveInfo r=new ResolveInfo();r.activityInfo=new ActivityInfo();r.activityInfo.packageName=fallback.packageName;r.activityInfo.name="com.android.settings.FallbackHome";r.activityInfo.exported=true;r.activityInfo.applicationInfo=fallback.applicationInfo;
  Shadows.shadowOf(harness.activity.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),r);
  assertFalse("不应将系统 FallbackHome 当作可返回的原车机桌面",DesktopTasks.otherHome(harness.activity));
 }
 @Test public void oneshotBackgroundLaunchRetainsProtectionAndShutsDownWorker()throws Exception{
  ExternalLaunch bg=ExternalLaunch.oneshot(harness.activity);
  try{
   bg.open(Policy.CLONE,()->true,false);
   ExecutorService queue=(ExecutorService)field(bg,"worker");
   assertTrue("后台一次性启动完成后应自动关闭线程池",queue.awaitTermination(3,TimeUnit.SECONDS));
   Shadows.shadowOf(Looper.getMainLooper()).idle();
   assertFalse("后台全屏启动成功后应交接 retainedFullscreen 保护",legacyAllowed());
   assertTrue("后台全屏完成后不应残留 Lease",LegacyPip.desktopReturned(harness.activity));
   assertTrue("返回桌面后保护可正常解除",legacyAllowed());
  }finally{bg.close();}
 }

 /** 后台切回静默复核期间必须保持 started=true 绝不吞触摸，仅复核失败时才回退重置。 */
 @Test public void silentRecheckKeepsTouchInteractiveAndRetriesOnlyOnFailure()throws Exception{
  int[] touchTransacts={0};
  Field inj=AppHost.class.getDeclaredField("injector");inj.setAccessible(true);
  inj.set(host,new Binder(){@Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags){if(code==2)touchTransacts[0]++;if(reply!=null)reply.writeNoException();return true;}});
  CountDownLatch release=block(worker());
  try{
   host.desktopStopped();host.setActive(false);host.setActive(true);
   assertTrue("静默复核排队期间必须保持 started=true",host.isStarted());
   MotionEvent down=MotionEvent.obtain(10,10,MotionEvent.ACTION_DOWN,40,40,0);
   MotionEvent up=MotionEvent.obtain(10,30,MotionEvent.ACTION_UP,40,40,0);
   try{
    host.onTouch(host.getChildAt(0),down);host.onTouch(host.getChildAt(0),up);
    assertTrue("静默复核期间触摸必须立即直通注入",touchTransacts[0]>=2);
   }finally{down.recycle();up.recycle();}
   release.countDown();drain();
   assertEquals("后台切回仍须完成一次静默复核",1,o.na.commands.size());
   assertTrue(host.isStarted());
  }finally{release.countDown();}

  // 复核失败时才回退清除 started 并进入重试/错误流。
  String savedResult=o.na.result;
  try{
   o.na.result="Error: display missing";
   host.desktopStopped();host.setActive(false);host.setActive(true);drain();
   assertFalse("后台静默复核失败后必须清除 started 触发重试或报错",host.isStarted());
  }finally{o.na.result=savedResult;}
 }

 /** 未开启旧版画中画时普通双页往返不得误触 reclaimTask 重拉地图；真实恢复旧 PiP 后才触发夺回。 */
 @Test public void ordinaryPageSwitchWithoutLegacyPipDoesNotTriggerReclaimTask()throws Exception{
  com.xy.launcher.NavBarService.u1=null;
  cloneDesktop();
  AppHost map=(AppHost)field(desktop(),"mapHost");
  SurfaceView s=(SurfaceView)map.getChildAt(0);s.layout(0,0,400,200);map.surfaceChanged(s.getHolder(),0,400,200);
  settleDesktop();
  assertTrue("切换前虚拟屏与地图应已启动",map.displayId()>=0&&map.isStarted());
  o.na.commands.clear();

  chooseClassic();settleDesktop();
  assertTrue("切回第 1 页应放行旧版权限查询且不误置激活标记",legacyAllowed());
  chooseModern();settleDesktop();
  assertTrue("无旧 PiP 普通滑回第 2 页必须保留 started=true",map.isStarted());
  assertTrue("无旧 PiP 普通滑回第 2 页不得触发 reclaimTask 重拉 ADB",o.na.commands.isEmpty());

  // 开启真实旧 PiP 并在第 1 页恢复后，再滑回第 2 页应准确触发 reclaimTask 夺回地图。
  LegacyManager manager=new LegacyManager();
  com.xy.launcher.NavBarService service=new com.xy.launcher.NavBarService();service.β=manager;com.xy.launcher.NavBarService.u1=service;
  try{
   chooseClassic();settleDesktop();
   assertEquals(1,manager.recoveries);
   o.na.commands.clear();
   chooseModern();settleDesktop();
   assertEquals("第 1 页真实恢复旧 PiP 后滑回第 2 页须触发 reclaimTask 重拉",1,o.na.commands.size());
   assertTrue(map.isStarted());
  }finally{com.xy.launcher.NavBarService.u1=null;}
 }

 /** 车道导航虚拟屏启动与快捷导航复用 MapBridge，绕过 EmptyJumpActivity 直达 MainActivity。 */
 @Test public void laneGuideComponentBypassesEmptyJumpActivity()throws Exception{
  PackageInfo pi=new PackageInfo();pi.packageName=Policy.LANE_GUIDE;pi.applicationInfo=new ApplicationInfo();pi.applicationInfo.packageName=Policy.LANE_GUIDE;
  org.robolectric.shadows.ShadowPackageManager spm=Shadows.shadowOf(harness.activity.getPackageManager());
  spm.installPackage(pi);
  ResolveInfo jump=new ResolveInfo();jump.activityInfo=new ActivityInfo();jump.activityInfo.packageName=Policy.LANE_GUIDE;jump.activityInfo.name="com.byd.automap.activity.EmptyJumpActivity";jump.activityInfo.applicationInfo=pi.applicationInfo;
  spm.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(Policy.LANE_GUIDE),jump);
  ResolveInfo main=new ResolveInfo();main.activityInfo=new ActivityInfo();main.activityInfo.packageName=Policy.LANE_GUIDE;main.activityInfo.name="com.byd.automap.activity.MainActivity";main.activityInfo.applicationInfo=pi.applicationInfo;
  spm.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).setClassName(Policy.LANE_GUIDE,"com.byd.automap.activity.MainActivity").setPackage(Policy.LANE_GUIDE),main);
  assertEquals(Policy.LANE_GUIDE+"/com.byd.automap.activity.MainActivity",call(host,"component",new Class<?>[]{String.class},Policy.LANE_GUIDE));
 }

 /** 验证全屏热迁回已有虚拟屏时免盖黑底遮罩，且 surfaceChanged 优先采用回调真实尺寸、配置变化同步刷新宿主。 */
 @Test public void fullscreenWarmReturnSkipsOverlayAndUsesSurfaceChangedDimensions() throws Exception {
  host.openFullscreen(()->{});drain();
  host.desktopStopped();
  host.desktopReturned();
  View placeholder=(View)field(host,"placeholder");
  View message=(View)field(host,"message");
  placeholder.setVisibility(View.GONE);
  message.setVisibility(View.GONE);
  CountDownLatch release=block(worker());
  try{
   host.setActive(true);
   assertEquals("全屏热迁回存活虚拟屏期间不应盖黑底遮罩",View.GONE,placeholder.getVisibility());
   assertEquals("全屏热迁回存活虚拟屏期间不应盖提示浮层",View.GONE,message.getVisibility());
  }finally{release.countDown();}
  drain();
  assertTrue("全屏热迁回后宿主应恢复启动态",host.isStarted());

  // surfaceCreated 排队延迟校验后若立即收到非待定布局的 surfaceChanged，后者必须取消旧任务并不被 View 旧宽高覆写。
  SurfaceView s=(SurfaceView)host.getChildAt(0);
  s.requestLayout();
  host.surfaceCreated(s.getHolder());
  // 布局仍处于待定态时，过渡尺寸的 surfaceChanged 必须同样延迟合并，不能立刻以过渡尺寸 resize。
  host.surfaceChanged(s.getHolder(),0,640,480);
  assertNotEquals("待定布局期间不得以过渡尺寸过早 resize",640,field(host,"width"));
  // 模拟布局完成清除 isLayoutRequested，再用真实回调尺寸触发 surfaceChanged 并排空主线程队列。
  s.layout(0,0,1000,700);
  host.layout(0,0,1000,700);
  host.surfaceChanged(s.getHolder(),0,1462,813);
  Shadows.shadowOf(Looper.getMainLooper()).idle();
  assertEquals(1462,field(host,"width"));
  assertEquals(813,field(host,"height"));

  // 释放显示区句柄时必须同步复位 returningFromFullscreen，避免冷重建误跳遮罩。
  host.desktopReturned();
  host.releaseDisplay();
  assertEquals(Boolean.FALSE,field(host,"returningFromFullscreen"));
 }

}
