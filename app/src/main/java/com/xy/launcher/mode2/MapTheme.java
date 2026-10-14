package com.xy.launcher.mode2;
import android.content.*;
import android.os.*;
import android.util.Log;
/** The inspected clone dispatches KEY_TYPE 10048 to y40/ReqSettingDayNightModeModel. */
final class MapTheme {
 private final Context context;private final Handler handler=new Handler(Looper.getMainLooper());
 private String selected;private int mode=-1,generation;private boolean closed;
 MapTheme(Context context){this.context=context;}
 void apply(String pkg,boolean dark,boolean active,boolean enabled,boolean force){
  if(closed)return;
  if(!active||!enabled||(!Policy.CLONE.equals(pkg)&&!"com.autonavi.amapauto".equals(pkg))){cancel();return;}
  int desired=dark?2:1;
  if(!force&&desired==mode&&pkg.equals(selected))return;
  cancel();selected=pkg;mode=desired;final int epoch=generation;
  // Launch completion precedes native map readiness on some versions; retry only in this bounded window.
  for(int delay:new int[]{0,1200,4000})handler.postDelayed(()->{
   if(closed||epoch!=generation)return;
   try{context.sendBroadcast(new Intent("AUTONAVI_STANDARD_BROADCAST_RECV").setComponent(new ComponentName(pkg,"com.autonavi.amapauto.adapter.internal.AmapAutoBroadcastReceiver")).putExtra("KEY_TYPE",10048).putExtra("EXTRA_DAY_NIGHT_MODE",desired));}
   catch(Exception e){Log.w("ZhuiMode2","map theme request",e);}
  },delay);
 }
 private void cancel(){generation++;handler.removeCallbacksAndMessages(null);selected=null;mode=-1;}
 void close(){cancel();closed=true;}
}
