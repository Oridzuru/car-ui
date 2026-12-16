package com.xy.launcher.mode2;
import android.app.Activity;
import android.content.Context;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.ImageView;
import java.lang.reflect.*;
import java.util.*;

/** 复用原版壁纸解码与切换链路；静态缓存全部反射句柄与视频标志，消除热路径反射、首帧全屏 Overdraw 及后台视频耗电。 */
final class Wallpaper {
 private static volatile boolean videoFlagResolved;
 private static volatile Field videoFlagField;
 private final Activity activity;
 private final Handler handler=new Handler(Looper.getMainLooper());
 private final Handler bgStripHandler=new Handler(Looper.getMainLooper());
 private final Policy.Shuffle shuffle=new Policy.Shuffle(new Random());
 private boolean closed;
 private View cachedPager;
 private int pagerResId=-1,previewResId=-1;
 // 缓存 ViewPager2、内部 RecyclerView 与 Adapter 的反射句柄，只解析一次，消除热路径反复查表与抛异常。
 private boolean pagerReflectResolved;
 private Field userInputField;
 private Method isUserInputMethod,setUserInputMethod,setOffscreenMethod,getAdapterMethod,getCurrentItemMethod,setCurrentItemMethod;
 private boolean rvReflectResolved;
 private Method getChildVhMethod,setCacheSizeMethod;
 private Class<?> cachedAdapterClass;
 private Field adapterItemsField;
 private Method adapterToggleMethod;
 private boolean timerReflectResolved;
 private Field resumeHandlerField,resumeRunnableField;

 Wallpaper(Activity activity){this.activity=activity;}

 View pager(){
  if(cachedPager!=null)return cachedPager;
  if(pagerResId<0)pagerResId=activity.getResources().getIdentifier("wallpaper_pager","id",activity.getPackageName());
  if(pagerResId!=0)cachedPager=activity.findViewById(pagerResId);
  return cachedPager;
 }

 private void ensurePagerReflect(View p){
  if(pagerReflectResolved)return;
  pagerReflectResolved=true;
  Class<?> cls=p.getClass();
  try{setUserInputMethod=cls.getMethod("setUserInputEnabled",boolean.class);}catch(Exception ignored){}
  try{setOffscreenMethod=cls.getMethod("setOffscreenPageLimit",int.class);}catch(Exception ignored){}
  try{getAdapterMethod=cls.getMethod("getAdapter");}catch(Exception ignored){}
  try{getCurrentItemMethod=cls.getMethod("getCurrentItem");}catch(Exception ignored){}
  try{setCurrentItemMethod=cls.getMethod("\u0370",int.class,boolean.class);}catch(Exception ignored){}
  // 原版 R8 摇树删除了 isUserInputEnabled()，仅保留公共字段 Ύ:Z；先查真实混淆字段，再兼容未混淆测试桩。
  try{userInputField=cls.getField("\u038e");userInputField.setAccessible(true);}
  catch(Exception ignored){
   try{isUserInputMethod=cls.getMethod("isUserInputEnabled");}catch(Exception ignored2){}
  }
 }

 private void ensureAdapterReflect(Object adapter){
  Class<?> cls=adapter.getClass();
  if(cls==cachedAdapterClass)return;
  cachedAdapterClass=cls;
  adapterItemsField=null;
  adapterToggleMethod=null;
  try{adapterItemsField=cls.getDeclaredField("\u0371");adapterItemsField.setAccessible(true);}catch(Exception ignored){}
  for(Method m:cls.getDeclaredMethods()){
   if("\u038c".equals(m.getName())&&m.getParameterCount()==2&&m.getParameterTypes()[1]==boolean.class){
    m.setAccessible(true);adapterToggleMethod=m;break;
   }
  }
 }

 /** 单点封死原版 wallpaper_pager 的左右滑动手势，确保横滑专用于双页桌面翻页。 */
 void lockPagerSwipe(){
  View p=pager();
  if(p==null)return;
  ensurePagerReflect(p);
  if(setUserInputMethod==null)return;
  try{
   boolean enabled=true;
   if(userInputField!=null)enabled=userInputField.getBoolean(p);
   else if(isUserInputMethod!=null)enabled=Boolean.TRUE.equals(isUserInputMethod.invoke(p));
   if(enabled)setUserInputMethod.invoke(p,false);
  }catch(Exception ignored){}
 }

 /** 提取 ViewPager2 内部 RecyclerView：优先零反射取第 0 个子 View，再回退混淆字段 ͻ 与标准名 mRecyclerView。 */
 private ViewGroup innerRecyclerView(View p){
  if(p instanceof ViewGroup&&((ViewGroup)p).getChildCount()>0){
   View first=((ViewGroup)p).getChildAt(0);
   if(first instanceof ViewGroup)return (ViewGroup)first;
  }
  for(String name:new String[]{"\u037b","mRecyclerView"}){
   try{
    Field f=p.getClass().getDeclaredField(name);
    f.setAccessible(true);
    Object rv=f.get(p);
    if(rv instanceof ViewGroup)return (ViewGroup)rv;
   }catch(Exception ignored){}
  }
  return null;
 }

 private void ensureRvReflect(ViewGroup rv){
  if(rvReflectResolved)return;
  rvReflectResolved=true;
  Class<?> cls=rv.getClass();
  // 原版 RecyclerView.getChildViewHolder(View) 混淆名为 Ρ(View)。
  for(String name:new String[]{"\u03a1","getChildViewHolder"}){
   try{getChildVhMethod=cls.getMethod(name,View.class);break;}catch(Exception ignored){}
  }
  try{setCacheSizeMethod=cls.getMethod("setItemViewCacheSize",int.class);}catch(Exception ignored){}
 }

 /** 探测原版 o.rs0.Ί 动态视频壁纸静态标志；双检锁安全发布，静态图模式下直接 0 反射秒退。 */
 private static boolean isKnownStaticWallpaper(){
  if(!videoFlagResolved){
   synchronized(Wallpaper.class){
    if(!videoFlagResolved){
     try{videoFlagField=Class.forName("o.rs0").getField("\u038a");}catch(Exception ignored){videoFlagField=null;}
     videoFlagResolved=true;
    }
   }
  }
  if(videoFlagField==null)return false;
  try{return !videoFlagField.getBoolean(null);}catch(Exception ignored){return false;}
 }

 /** 关闭 ViewPager2 离屏预加载与内部 RecyclerView 缓存，并确认首帧壁纸上屏后再剥离冗余背景，避免慢机闪黑。 */
 void optimizePager(){
  if(closed||activity.isDestroyed())return;
  lockPagerSwipe();
  View p=pager();
  if(p!=null){
   ensurePagerReflect(p);
   if(setOffscreenMethod!=null)try{setOffscreenMethod.invoke(p,-1);}catch(Exception ignored){}
   ViewGroup rv=innerRecyclerView(p);
   if(rv!=null){
    ensureRvReflect(rv);
    if(setCacheSizeMethod!=null)try{setCacheSizeMethod.invoke(rv,0);}catch(Exception ignored){}
   }
  }
  bgStripHandler.removeCallbacksAndMessages(null);
  stripRedundantBackgrounds(0);
 }

 /** 等待壁纸首帧实际渲染后再清除 wallpaper_pager、startup_wallpaper_preview 与 Window 背景，兼顾零闪黑与削减 2 层 Overdraw。 */
 private void stripRedundantBackgrounds(int attempt){
  if(closed||activity.isDestroyed())return;
  View p=pager();
  ViewGroup rv=p!=null?innerRecyclerView(p):null;
  if(!hasRenderedWallpaper(rv)){
   if(attempt<10)bgStripHandler.postDelayed(()->stripRedundantBackgrounds(attempt+1),150L);
   return;
  }
  if(p!=null&&p.getBackground()!=null)p.setBackground(null);
  if(previewResId<0)previewResId=activity.getResources().getIdentifier("startup_wallpaper_preview","id",activity.getPackageName());
  if(previewResId!=0){
   View preview=activity.findViewById(previewResId);
   if(preview!=null&&preview.getVisibility()!=View.GONE){
    if(preview instanceof ImageView)((ImageView)preview).setImageDrawable(null);
    preview.setVisibility(View.GONE);
   }
  }
  try{
   Window w=activity.getWindow();
   if(w!=null)w.setBackgroundDrawable(null);
  }catch(Exception ignored){}
 }

 private static boolean hasRenderedWallpaper(View view){
  if(view==null||view.getVisibility()!=View.VISIBLE)return false;
  if(view instanceof ImageView)return ((ImageView)view).getDrawable()!=null;
  if(view instanceof SurfaceView||view instanceof TextureView)return view.getWidth()>0&&view.getHeight()>0;
  if(view instanceof ViewGroup){
   ViewGroup group=(ViewGroup)view;
   for(int i=0;i<group.getChildCount();i++){
    if(hasRenderedWallpaper(group.getChildAt(i)))return true;
   }
  }
  return false;
 }

 /** 拦截 MainActivity.onResume 延迟 700ms 恢复视频壁纸的混淆定时器（Handler Β / Runnable Ω），并暂停底层视频播放。 */
 void suppressBackgroundVideo(){
  if(!timerReflectResolved){
   timerReflectResolved=true;
   try{
    resumeHandlerField=activity.getClass().getDeclaredField("\u0392");
    resumeRunnableField=activity.getClass().getDeclaredField("\u03a9");
    resumeHandlerField.setAccessible(true);
    resumeRunnableField.setAccessible(true);
   }catch(Exception ignored){resumeHandlerField=null;resumeRunnableField=null;}
  }
  if(resumeHandlerField!=null&&resumeRunnableField!=null){
   try{
    Object h=resumeHandlerField.get(activity),r=resumeRunnableField.get(activity);
    if(h instanceof Handler&&r instanceof Runnable)((Handler)h).removeCallbacks((Runnable)r);
   }catch(Exception ignored){}
  }
  toggleBackgroundVideo(false);
 }

 /** 切回第 1 页时若当前为视频壁纸则恢复播放（直接走已核实的 ViewHolder 链路，避免原版 MainActivity.Σ 反射 mRecyclerView 踩空）。 */
 void resumeVideoIfNeeded(){
  toggleBackgroundVideo(true);
 }

 private void toggleBackgroundVideo(boolean play){
  if(isKnownStaticWallpaper())return;
  View p=pager();
  if(p==null)return;
  ensurePagerReflect(p);
  ViewGroup rv=innerRecyclerView(p);
  if(rv==null)return;
  ensureRvReflect(rv);
  if(getChildVhMethod==null)return;
  Object adapter=null;
  if(getAdapterMethod!=null)try{adapter=getAdapterMethod.invoke(p);}catch(Exception ignored){}
  if(adapter!=null)ensureAdapterReflect(adapter);
  try{
   for(int i=0;i<rv.getChildCount();i++){
    Object vh=getChildVhMethod.invoke(rv,rv.getChildAt(i));
    if(vh==null)continue;
    boolean handled=false;
    if(adapter!=null&&adapterToggleMethod!=null&&adapterToggleMethod.getParameterTypes()[0].isInstance(vh)){
     try{adapterToggleMethod.invoke(adapter,vh,play);handled=true;}catch(Exception ignored){}
    }
    if(!handled||!play){
     for(Field f:vh.getClass().getDeclaredFields()){
      if(android.media.MediaPlayer.class.isAssignableFrom(f.getType())){
       f.setAccessible(true);
       android.media.MediaPlayer mp=(android.media.MediaPlayer)f.get(vh);
       if(mp!=null){
        if(!play&&mp.isPlaying())mp.pause();
        else if(play&&!mp.isPlaying())mp.start();
       }
      }
     }
    }
   }
  }catch(Exception ignored){}
 }

 /** 判断壁纸条目是否为内置 MyGO / Ave Mujica 精选壁纸。 */
 static boolean isPreferredOfficial(String entry){
  return entry!=null&&(entry.contains("anon-")||entry.contains("tomori-")||entry.contains("soyo-")||entry.contains("taki-")||entry.contains("raana-"));
 }

 /** 将 APK 内置精选静态壁纸去重合并入原版列表，避免外置目录非空时彻底屏蔽内置新壁纸；动态视频模式保持原样。 */
 static void mergeBuiltIn(Context context,List<String> list){
  if(context==null||list==null)return;
  try{
   boolean dynamic=context.getSharedPreferences("launcher_prefs",0).getBoolean("dynamic_wallpaper_enabled",false);
   if(dynamic){
    for(String entry:list){
     if(entry!=null){
      String lower=entry.toLowerCase(Locale.ROOT);
      if(lower.endsWith(".mp4")||lower.endsWith(".webm"))return;
     }
    }
   }
   String[] assets=context.getAssets().list("wallpaper");
   if(assets==null||assets.length==0)return;
   List<String> extra=new ArrayList<>();
   for(String name:assets){
    if(name==null||!isPreferredOfficial(name))continue;
    String lower=name.toLowerCase(Locale.ROOT);
    if(!lower.endsWith(".jpg")&&!lower.endsWith(".jpeg")&&!lower.endsWith(".png")&&!lower.endsWith(".webp"))continue;
    String entry="wallpaper/"+name;
    if(!list.contains(entry))extra.add(entry);
   }
   if(extra.isEmpty())return;
   Collections.sort(extra);
   list.addAll(extra);
  }catch(Exception e){
   Log.w("ZhuiMode2","merge built-in wallpapers failed",e);
  }
 }

 interface SelectCallback{void onDone(boolean matchedOfficial);}

 /** 首次冷启动优先切入内置的 MyGO / Ave Mujica 官方精选壁纸（mode2-05+）。 */
 void selectPreferredOfficial(SelectCallback complete){
  handler.removeCallbacksAndMessages(null);
  attempt(0,true,complete);
 }
 void randomize(){randomize(null);}
 void randomize(Runnable complete){handler.removeCallbacksAndMessages(null);attempt(0,false,complete==null?null:matched->complete.run());}

 @SuppressWarnings("unchecked") private void attempt(int retry,boolean preferOfficial,SelectCallback complete){
  if(closed||activity.isDestroyed())return;
  try{
   View p=pager();
   if(p==null)throw new IllegalStateException("pager not ready");
   ensurePagerReflect(p);
   if(getAdapterMethod==null||getCurrentItemMethod==null||setCurrentItemMethod==null)throw new IllegalStateException("pager reflect unavailable");
   Object adapter=getAdapterMethod.invoke(p);
   if(adapter==null)throw new IllegalStateException("adapter not ready");
   ensureAdapterReflect(adapter);
   if(adapterItemsField==null)throw new IllegalStateException("file list field unavailable");
   List<String> list=(List<String>)adapterItemsField.get(adapter);
   if(list==null)throw new IllegalStateException("file list not ready");
   if(list.size()<2){if(complete!=null)complete.onDone(false);return;}
   int current=(Integer)getCurrentItemMethod.invoke(p);
   String currentEntry=list.get(Math.floorMod(current,list.size()));
   List<String> pool=new ArrayList<>();
   if(preferOfficial){
    for(String entry:list)if(isPreferredOfficial(entry))pool.add(entry);
   }
   boolean matchedOfficial=!pool.isEmpty();
   List<String> targetList=matchedOfficial?pool:new ArrayList<>(list);
   String next=shuffle.next(targetList,currentEntry);
   int pos=list.indexOf(next);
   if(pos<0)pos=0;
   int index=current-Math.floorMod(current,list.size())+pos;
   setCurrentItemMethod.invoke(p,index,false);
   if(complete!=null)complete.onDone(matchedOfficial);
  }catch(Exception e){
   if(retry<15)handler.postDelayed(()->attempt(retry+1,preferOfficial,complete),400);
   else Log.w("ZhuiMode2","wallpaper adapter unavailable",e);
  }
 }
 void cancelPending(){handler.removeCallbacksAndMessages(null);bgStripHandler.removeCallbacksAndMessages(null);}
 void close(){closed=true;cancelPending();cachedPager=null;}
}
