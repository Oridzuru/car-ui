package com.xy.launcher.mode2;

import android.os.*;
import android.view.*;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.util.*;

/** 为原版画中画维护单手势传输通道；按类静态缓存反射句柄，消除 60Hz 触摸路径的重复反射开销。 */
public final class LegacyTouch implements View.OnTouchListener {
 private static final Map<Object,WeakReference<LegacyTouch>> listeners=new WeakHashMap<>();
 private static final Map<Class<?>,OwnerHandle> handleCache=new WeakHashMap<>();
 private static final int NONE=0,BINDER=1,CORE=2,DROPPED=3;
 /** 缓存旧画中画管理器类上的字段与方法引用。 */
 private static final class OwnerHandle {
  final Field active,hidden,display,surface,width,height,binder,cover;
  final Method reconnect;
  OwnerHandle(Class<?> type)throws Exception{
   active=type.getField("Θ");hidden=type.getField("Ϋ");display=type.getField("Η");
   surface=type.getField("Ε");width=type.getField("ι");height=type.getField("κ");
   binder=type.getField("Μ");cover=type.getField("έ");reconnect=type.getMethod("ͺ");
  }
 }
 private static OwnerHandle handleOf(Class<?> type)throws Exception{
  synchronized(handleCache){
   OwnerHandle h=handleCache.get(type);
   if(h==null){h=new OwnerHandle(type);handleCache.put(type,h);}
   return h;
  }
 }
 private final Object owner;
 private final View.OnTouchListener original;
 private OwnerHandle handle;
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
 private OwnerHandle h()throws Exception{if(handle==null)handle=handleOf(owner.getClass());return handle;}
 private boolean eligible(View view)throws Exception{
  OwnerHandle m=h();
  return LegacyPip.allowed(null)&&m.active.getBoolean(owner)&&!m.hidden.getBoolean(owner)&&m.display.getInt(owner)>0&&m.surface.get(owner)==view&&view.getWidth()>0&&view.getHeight()>0&&m.width.getInt(owner)>0&&m.height.getInt(owner)>0;
 }
 private boolean sameGeometry(View view)throws Exception{
  OwnerHandle m=h();
  return display==m.display.getInt(owner)&&width==m.width.getInt(owner)&&height==m.height.getInt(owner)&&viewWidth==view.getWidth()&&viewHeight==view.getHeight();
 }
 private boolean binderReady(){
  try{
   OwnerHandle m=h();
   IBinder binder=(IBinder)m.binder.get(owner);
   if(binder==null||!binder.isBinderAlive()){m.reconnect.invoke(owner);binder=(IBinder)m.binder.get(owner);}
   return binder!=null&&binder.isBinderAlive();
  }catch(Exception error){android.util.Log.w("ZhuiMode2","legacy touch binder connection",error);return false;}
 }
 private void intercept(boolean disallow){if(surface!=null){ViewParent parent=surface.getParent();if(parent!=null)parent.requestDisallowInterceptTouchEvent(disallow);}}
 private void forget(){if(last!=null){last.recycle();last=null;}intercept(false);surface=null;channel=NONE;}
 private void remember(MotionEvent event){if(last!=null)last.recycle();last=MotionEvent.obtain(event);}
 private void cancelGesture(){
  if(core!=null)core.cancel();
  if(channel==BINDER&&last!=null&&surface!=null){
   MotionEvent event=MotionEvent.obtain(last);event.setAction(MotionEvent.ACTION_CANCEL);
   try{if(display==h().display.getInt(owner))original.onTouch(surface,event);}catch(Exception error){android.util.Log.w("ZhuiMode2","legacy original touch cancel",error);}finally{event.recycle();}
  }
  forget();
 }
 @Override public boolean onTouch(View view,MotionEvent event){
  int action=event.getActionMasked();
  try{
   if(action==MotionEvent.ACTION_DOWN){
    if(channel!=NONE)cancelGesture();else forget();
    if(!eligible(view)){channel=DROPPED;return true;}
    OwnerHandle m=h();
    surface=view;display=m.display.getInt(owner);width=m.width.getInt(owner);height=m.height.getInt(owner);viewWidth=view.getWidth();viewHeight=view.getHeight();
    channel=(core==null||core.settled())&&binderReady()?BINDER:CORE;
    if(channel==CORE){
     Object cover=m.cover.get(owner);if(cover instanceof View)((View)cover).setVisibility(View.GONE);intercept(true);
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
