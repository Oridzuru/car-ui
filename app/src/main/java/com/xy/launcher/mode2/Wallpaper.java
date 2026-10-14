package com.xy.launcher.mode2;
import android.app.Activity;
import android.os.*;
import android.view.View;
import android.util.Log;
import java.lang.reflect.*;
import java.util.*;
/** Uses the existing pager/decoder, keeping original file priority, video and storage behavior. */
final class Wallpaper {
 private final Activity activity;private final Handler handler=new Handler(Looper.getMainLooper());
 private final Policy.Shuffle shuffle=new Policy.Shuffle(new Random());private boolean closed;
 Wallpaper(Activity activity){this.activity=activity;}
 void randomize(){randomize(null);}
 void randomize(Runnable complete){handler.removeCallbacksAndMessages(null);attempt(0,complete);}
 @SuppressWarnings("unchecked") private void attempt(int retry,Runnable complete){
  if(closed||activity.isDestroyed())return;
  try{
   int id=activity.getResources().getIdentifier("wallpaper_pager","id",activity.getPackageName());View pager=activity.findViewById(id);
   if(pager==null)throw new IllegalStateException("pager not ready");
   Object adapter=pager.getClass().getMethod("getAdapter").invoke(pager);
   if(adapter==null)throw new IllegalStateException("adapter not ready");
   // Exact obfuscated list field and non-animated pager method verified in original smali.
   Field items=adapter.getClass().getDeclaredField("\u0371");items.setAccessible(true);
   List<String> list=(List<String>)items.get(adapter);if(list==null)throw new IllegalStateException("file list not ready");if(list.size()<2){if(complete!=null)complete.run();return;}
   int current=(Integer)pager.getClass().getMethod("getCurrentItem").invoke(pager);
   String next=shuffle.next(new ArrayList<>(list),list.get(current%list.size()));
   int index=current-current%list.size()+list.indexOf(next);
   pager.getClass().getMethod("\u0370",int.class,boolean.class).invoke(pager,index,false);if(complete!=null)complete.run();
  }catch(Exception e){if(retry<15)handler.postDelayed(()->attempt(retry+1,complete),400);else Log.w("ZhuiMode2","wallpaper adapter unavailable",e);}
 }
 void cancelPending(){handler.removeCallbacksAndMessages(null);}
 void close(){closed=true;cancelPending();}
}
