package com.xy.launcher.mode2;

import android.content.Context;
import android.graphics.Rect;
import android.view.*;
import android.widget.FrameLayout;
import android.widget.OverScroller;

/**
 * 双页双向循环桌面翻页容器：
 * 第 0 页收拢原版默认桌面元素，第 1 页承载第二桌面工作台；
 * 仅 2 页动态按拖动方向摆页实现零克隆无限循环，并保持底层 SurfaceView 常驻 VISIBLE 不销毁。
 */
final class DesktopPager extends FrameLayout {
 interface Listener {
  void onDragStart();
  void onScrollProgress(int fromPage,int toPage,float progress,int direction);
  void onPageSettled(int page);
  void onBlankDoubleTap();
  boolean isEdgeSwipeZone(float x,float y);
  boolean isPage0GestureBlocked(float x,float y);
  boolean isPage1DirectSwipeAllowed(float x,float y);
  boolean isPage0BlankTap(float x,float y);
 }

 final FrameLayout page0,page1;
 private final Listener listener;
 private final OverScroller scroller;
 private final int touchSlop,minFlingVelocity,edgeSlop;
 private final GestureDetector doubleTapDetector;
 private final Rect hitRect=new Rect();
 private VelocityTracker velocity;
 private int currentPage,targetPage,scrollDirection;
 private float downX,downY,dragX;
 private boolean dragging,animating,activePointerValid,downInEdge,downAllowedDirect;
 private int activePointerId=MotionEvent.INVALID_POINTER_ID;
 private final Runnable animationTick=new Runnable(){
  @Override public void run(){
   if(!animating)return;
   if(scroller.computeScrollOffset()){
    dragX=scroller.getCurrX();
    applyPositions();
    postOnAnimation(this);
   }else{
    finishAnimation();
   }
  }
 };

 DesktopPager(Context context,Listener listener){
  super(context);
  this.listener=listener;
  this.scroller=new OverScroller(context,t->{float inv=1f-t;return 1f-inv*inv*inv;});
  ViewConfiguration vc=ViewConfiguration.get(context);
  float density=context.getResources().getDisplayMetrics().density;
  this.touchSlop=Math.max(vc.getScaledTouchSlop(),Math.round(10f*density));
  this.minFlingVelocity=Math.max(vc.getScaledMinimumFlingVelocity(),Math.round(650f*density));
  this.edgeSlop=Math.round(28f*density);
  this.page0=new FrameLayout(context);
  this.page1=new FrameLayout(context);
  addView(page0,new LayoutParams(-1,-1));
  addView(page1,new LayoutParams(-1,-1));
  this.doubleTapDetector=new GestureDetector(context,new GestureDetector.SimpleOnGestureListener(){
   @Override public boolean onDoubleTap(MotionEvent e){
    if(currentPage==0&&!dragging&&!animating&&listener.isPage0BlankTap(e.getX(),e.getY())){
     listener.onBlankDoubleTap();
     return true;
    }
    return false;
   }
  });
  int fallbackW=context.getResources().getDisplayMetrics().widthPixels;
  page0.setTranslationX(0f);
  page1.setTranslationX(fallbackW>0?fallbackW:1920f);
 }

 int currentPage(){return currentPage;}
 boolean isTransitioning(){return dragging||animating;}

 /** 立即切换至指定页（无动画，用于冷启动初始化或强制回退）。 */
 void setCurrentPageImmediate(int page){
  page=page==1?1:0;
  stopAnimation();
  dragging=false;
  dragX=0f;
  scrollDirection=0;
  currentPage=page;
  targetPage=page;
  applyRestingPositions();
  listener.onPageSettled(currentPage);
 }

 /** 带平滑物理曲线翻页到目标页；目标为当前页时平滑回弹归零，防止跨屏跳变。 */
 void smoothScrollToPage(int page,int direction){
  page=page==1?1:0;
  if(page==currentPage){
   if(dragging||animating){dragging=false;snapBack();}
   return;
  }
  int w=pageWidth();
  if(w<=0){setCurrentPageImmediate(page);return;}
  if(!dragging&&!animating)listener.onDragStart();
  int dir=direction!=0?(direction<0?-1:1):(page==1?-1:1);
  scrollDirection=dir;
  targetPage=page;
  int startX=Math.round(dragX);
  int endX=dir<0?-w:w;
  int delta=endX-startX;
  int duration=Math.max(200,Math.min(380,220+Math.round(160f*Math.abs(delta)/w)));
  dragging=false;
  animating=true;
  scroller.abortAnimation();
  scroller.startScroll(startX,0,delta,0,duration);
  removeCallbacks(animationTick);
  postOnAnimation(animationTick);
 }

 void cancelActiveDrag(){
  if(!dragging)return;
  dragging=false;
  recycleVelocity();
  snapBack();
 }

 private int pageWidth(){
  int w=getWidth();
  return w>0?w:getResources().getDisplayMetrics().widthPixels;
 }

 /** 强制以精确整数像素停放当前页与离屏页，防止首帧 width==0 居中打洞或 1px 浮点露边。 */
 private void applyRestingPositions(){
  int w=pageWidth();
  View cur=currentPage==0?page0:page1;
  View other=currentPage==0?page1:page0;
  cur.setTranslationX(0f);
  other.setTranslationX((float)w);
  listener.onScrollProgress(currentPage,currentPage,0f,0);
 }

 private void applyPositions(){
  int w=pageWidth();
  if(w<=0)return;
  View cur=currentPage==0?page0:page1;
  View other=currentPage==0?page1:page0;
  cur.setTranslationX(dragX);
  if(dragX==0f){
   other.setTranslationX((float)w);
   listener.onScrollProgress(currentPage,currentPage,0f,0);
   return;
  }
  int dir=dragX<0f?-1:1;
  scrollDirection=dir;
  float offset=dir<0?(w+dragX):(-w+dragX);
  other.setTranslationX(offset);
  float progress=Math.min(1f,Math.abs(dragX)/w);
  listener.onScrollProgress(currentPage,1-currentPage,progress,dir);
 }

 private void stopAnimation(){
  animating=false;
  removeCallbacks(animationTick);
  scroller.abortAnimation();
 }

 private void finishAnimation(){
  animating=false;
  removeCallbacks(animationTick);
  scroller.abortAnimation();
  currentPage=targetPage;
  dragX=0f;
  scrollDirection=0;
  applyRestingPositions();
  listener.onPageSettled(currentPage);
 }

 private void snapBack(){
  int w=pageWidth();
  if(w<=0||dragX==0f){dragX=0f;applyRestingPositions();listener.onPageSettled(currentPage);return;}
  targetPage=currentPage;
  int startX=Math.round(dragX);
  int duration=Math.max(160,Math.min(300,160+Math.round(140f*Math.abs(startX)/w)));
  animating=true;
  scroller.abortAnimation();
  scroller.startScroll(startX,0,-startX,0,duration);
  removeCallbacks(animationTick);
  postOnAnimation(animationTick);
 }

 private void recycleVelocity(){
  if(velocity!=null){velocity.recycle();velocity=null;}
 }

 @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
  super.onLayout(changed,left,top,right,bottom);
  if(!dragging&&!animating)applyRestingPositions();
 }

 @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
  super.onSizeChanged(w,h,oldw,oldh);
  if(!dragging&&!animating)applyRestingPositions();
 }

 @Override public boolean dispatchTouchEvent(MotionEvent ev){
  int action=ev.getActionMasked();
  // 翻页收尾动画期间再次按下时先瞬间落定到目标页，确保后续点击/连滑无缝接管且不穿透飞过的子视图。
  if(action==MotionEvent.ACTION_DOWN&&animating)finishAnimation();
  // 多指手势（双指缩放/画中画、三指调空调）期间立即复位双击器，若正在拖页则平滑回弹，绝不停在半屏。
  if(ev.getPointerCount()>1||action==MotionEvent.ACTION_POINTER_DOWN){
   resetDoubleTap(ev);
   if(dragging)cancelActiveDrag();
  }else if(currentPage==0&&!dragging&&!animating){
   doubleTapDetector.onTouchEvent(ev);
  }
  return super.dispatchTouchEvent(ev);
 }

 private void resetDoubleTap(MotionEvent ev){
  MotionEvent cancel=MotionEvent.obtain(ev);
  cancel.setAction(MotionEvent.ACTION_CANCEL);
  doubleTapDetector.onTouchEvent(cancel);
  cancel.recycle();
 }

 @Override public void requestDisallowInterceptTouchEvent(boolean disallowIntercept){
  // 屏幕左右 28dp 边缘热区起手时不被虚拟屏 AppHost 锁死拦截，同时尊重地图中部拖拽与分割柄长按。
  if(disallowIntercept&&downInEdge)return;
  super.requestDisallowInterceptTouchEvent(disallowIntercept);
 }

 @Override public boolean onInterceptTouchEvent(MotionEvent ev){
  int action=ev.getActionMasked();
  if(ev.getPointerCount()>1||action==MotionEvent.ACTION_POINTER_DOWN){
   if(dragging)cancelActiveDrag();
   activePointerValid=false;
   return false;
  }
  switch(action){
   case MotionEvent.ACTION_DOWN:{
    if(animating)return false;
    activePointerId=ev.getPointerId(0);
    downX=ev.getX();
    downY=ev.getY();
    dragX=0f;
    activePointerValid=true;
    int w=pageWidth();
    downInEdge=downX<=edgeSlop||downX>=w-edgeSlop||listener.isEdgeSwipeZone(downX,downY);
    if(currentPage==0){
     downAllowedDirect=!listener.isPage0GestureBlocked(downX,downY);
    }else{
     downAllowedDirect=listener.isPage1DirectSwipeAllowed(downX,downY);
    }
    recycleVelocity();
    velocity=VelocityTracker.obtain();
    velocity.addMovement(ev);
    return false;
   }
   case MotionEvent.ACTION_MOVE:{
    if(!activePointerValid)return false;
    int index=ev.findPointerIndex(activePointerId);
    if(index<0)return false;
    if(velocity!=null)velocity.addMovement(ev);
    float dx=ev.getX(index)-downX;
    float dy=ev.getY(index)-downY;
    float absX=Math.abs(dx),absY=Math.abs(dy);
    if(absY>touchSlop&&absY>absX){activePointerValid=false;return false;}
    if(absX>touchSlop&&absX>absY*1.3f){
     if(downAllowedDirect||downInEdge){
      dragging=true;
      dragX=dx;
      resetDoubleTap(ev);
      listener.onDragStart();
      applyPositions();
      return true;
     }
     activePointerValid=false;
    }
    return false;
   }
   case MotionEvent.ACTION_UP:
   case MotionEvent.ACTION_CANCEL:
    activePointerValid=false;
    activePointerId=MotionEvent.INVALID_POINTER_ID;
    recycleVelocity();
    return false;
   default:
    return false;
  }
 }

 @Override public boolean onTouchEvent(MotionEvent ev){
  int action=ev.getActionMasked();
  if(ev.getPointerCount()>1||action==MotionEvent.ACTION_POINTER_DOWN){
   if(dragging)cancelActiveDrag();
   return true;
  }
  if(velocity==null)velocity=VelocityTracker.obtain();
  velocity.addMovement(ev);
  switch(action){
   case MotionEvent.ACTION_DOWN:
    if(animating)return true;
    activePointerId=ev.getPointerId(0);
    downX=ev.getX();
    downY=ev.getY();
    activePointerValid=true;
    int w=pageWidth();
    downInEdge=downX<=edgeSlop||downX>=w-edgeSlop||listener.isEdgeSwipeZone(downX,downY);
    downAllowedDirect=currentPage==0?!listener.isPage0GestureBlocked(downX,downY):listener.isPage1DirectSwipeAllowed(downX,downY);
    return true;
   case MotionEvent.ACTION_MOVE:{
    int index=ev.findPointerIndex(activePointerId);
    if(index<0)return true;
    float dx=ev.getX(index)-downX;
    float dy=ev.getY(index)-downY;
    if(!dragging){
     if(Math.abs(dx)>touchSlop&&Math.abs(dx)>Math.abs(dy)*1.3f&&(downAllowedDirect||downInEdge)){
      dragging=true;
      resetDoubleTap(ev);
      listener.onDragStart();
     }else return true;
    }
    dragX=dx;
    applyPositions();
    return true;
   }
   case MotionEvent.ACTION_UP:
   case MotionEvent.ACTION_CANCEL:{
    if(!dragging){recycleVelocity();activePointerValid=false;return true;}
    dragging=false;
    int width=pageWidth();
    float vx=0f;
    if(velocity!=null){velocity.computeCurrentVelocity(1000);vx=velocity.getXVelocity(activePointerId);}
    recycleVelocity();
    activePointerValid=false;
    activePointerId=MotionEvent.INVALID_POINTER_ID;
    if(action==MotionEvent.ACTION_CANCEL){snapBack();return true;}
    boolean fling=Math.abs(vx)>=minFlingVelocity&&(dragX==0f||Math.signum(vx)==Math.signum(dragX));
    boolean past=Math.abs(dragX)>width*0.22f;
    if(fling||past){
     int dir=(fling?vx:dragX)<0f?-1:1;
     smoothScrollToPage(1-currentPage,dir);
    }else{
     snapBack();
    }
    return true;
   }
   default:
    return true;
  }
 }

 /** 检查屏幕坐标是否命中指定子视图（按当前容器相对矩形判定）。 */
 boolean hitView(View child,float x,float y){
  if(child==null||child.getVisibility()!=VISIBLE||child.getWidth()<=0||child.getHeight()<=0)return false;
  hitRect.set(0,0,child.getWidth(),child.getHeight());
  try{offsetDescendantRectToMyCoords(child,hitRect);}catch(IllegalArgumentException ignored){return false;}
  return x>=hitRect.left&&x<=hitRect.right&&y>=hitRect.top&&y<=hitRect.bottom;
 }

 void close(){
  stopAnimation();
  recycleVelocity();
  dragging=false;
 }
}
