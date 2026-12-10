package com.xy.launcher.mode2;

import android.os.*;
import android.view.*;
import java.lang.ref.WeakReference;
import java.util.*;

/** Keeps one transport for each original PiP gesture; Core is the missing-binder path. */
public final class LegacyTouch implements View.OnTouchListener {
 private static final Map<Object,WeakReference<LegacyTouch>> listeners=new WeakHashMap<>();
 private static final int NONE=0,BINDER=1,CORE=2,DROPPED=3;
 private final Object owner;
 private final View.OnTouchListener original;
 private CoreTouch core;
 private MotionEvent last;
 private View surface;
 private int channel,display,width,height,viewWidth,viewHeight;
 private LegacyTouch(Object owner,View.OnTouchListener original){this.owner=owner;this.original=original;}
 public static View.OnTouchListener wrap(Object owner,View.OnTouchListener original){
  release(owner);LegacyTouch listener=new LegacyTouch(owner,original);
  synchronized(listeners){listeners.put(owner,new WeakReference<>(listener));}return listener;
 }
 private static LegacyTouch find(Object owner){synchronized(listeners){WeakReference<LegacyTouch> ref=listeners.get(owner);return ref==null?null:ref.get();}}
 public static void cancel(Object owner){LegacyTouch listener=find(owner);if(listener!=null)listener.cancelGesture();}
 public static void release(Object owner){LegacyTouch listener=find(owner);if(listener!=null){listener.cancelGesture();if(listener.core!=null){listener.core.close();listener.core=null;}}}
 static void cancelAll(){
  List<LegacyTouch> current=new ArrayList<>();synchronized(listeners){for(WeakReference<LegacyTouch> ref:listeners.values()){LegacyTouch listener=ref.get();if(listener!=null)current.add(listener);}}
  for(LegacyTouch listener:current)listener.cancelGesture();
 }
 private Object field(String name)throws Exception{return owner.getClass().getField(name).get(owner);}
 private int number(String name)throws Exception{return owner.getClass().getField(name).getInt(owner);}
 private boolean flag(String name)throws Exception{return owner.getClass().getField(name).getBoolean(owner);}
 private boolean eligible(View view)throws Exception{return LegacyPip.allowed(null)&&flag("Θ")&&!flag("Ϋ")&&number("Η")>0&&field("Ε")==view&&view.getWidth()>0&&view.getHeight()>0&&number("ι")>0&&number("κ")>0;}
 private boolean sameGeometry(View view)throws Exception{return display==number("Η")&&width==number("ι")&&height==number("κ")&&viewWidth==view.getWidth()&&viewHeight==view.getHeight();}
 private boolean binderReady(){
  try{IBinder binder=(IBinder)field("Μ");if(binder==null||!binder.isBinderAlive()){owner.getClass().getMethod("ͺ").invoke(owner);binder=(IBinder)field("Μ");}return binder!=null&&binder.isBinderAlive();}
  catch(Exception error){android.util.Log.w("ZhuiMode2","legacy touch binder connection",error);return false;}
 }
 private void intercept(boolean disallow){if(surface!=null){ViewParent parent=surface.getParent();if(parent!=null)parent.requestDisallowInterceptTouchEvent(disallow);}}
 private void forget(){if(last!=null){last.recycle();last=null;}intercept(false);surface=null;channel=NONE;}
 private void remember(MotionEvent event){if(last!=null)last.recycle();last=MotionEvent.obtain(event);}
 private void cancelGesture(){
  // A terminal UP may still be queued after the UI gesture has already ended.
  if(core!=null)core.cancel();
  if(channel==BINDER&&last!=null&&surface!=null){
   MotionEvent event=MotionEvent.obtain(last);event.setAction(MotionEvent.ACTION_CANCEL);
   try{if(display==number("Η"))original.onTouch(surface,event);}catch(Exception error){android.util.Log.w("ZhuiMode2","legacy original touch cancel",error);}finally{event.recycle();}
  }
  forget();
 }
 @Override public boolean onTouch(View view,MotionEvent event){
  int action=event.getActionMasked();
  try{
   if(action==MotionEvent.ACTION_DOWN){
    if(channel!=NONE)cancelGesture();else forget();
    if(!eligible(view)){channel=DROPPED;return true;}
    surface=view;display=number("Η");width=number("ι");height=number("κ");viewWidth=view.getWidth();viewHeight=view.getHeight();
    channel=(core==null||core.settled())&&binderReady()?BINDER:CORE;
    if(channel==CORE){
     Object cover=field("έ");if(cover instanceof View)((View)cover).setVisibility(View.GONE);intercept(true);
     // 启用 mode2Input 标记，使旧版 PiP 走 Core 回退时同样获得虚拟屏聚焦与非阻塞注入。
     if(core==null)core=new CoreTouch(new Handler(Looper.getMainLooper()),new CoreTouch.Listener(){public void accepted(){}public void failed(){if(channel==CORE){channel=DROPPED;intercept(false);}}},true);
     android.util.Log.i("ZhuiMode2","legacy touch Core display="+display);
    }
   }else if(channel==NONE||channel==DROPPED)return true;
   if(!eligible(view)||!sameGeometry(view)){cancelGesture();channel=DROPPED;return true;}
   remember(event);
   if(channel==BINDER)original.onTouch(view,event);
   else if(channel==CORE&&!core.send(event,display,viewWidth,viewHeight,width,height)){channel=DROPPED;intercept(false);}
   if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)forget();
  }catch(Exception error){cancelGesture();channel=DROPPED;android.util.Log.w("ZhuiMode2","legacy touch",error);}
  return true;
 }
}
