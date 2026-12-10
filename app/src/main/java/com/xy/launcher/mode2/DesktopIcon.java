package com.xy.launcher.mode2;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.BitmapDrawable;
import java.util.*;
/** 优先复用原版图标资源，其余工具图标用轻量单色矢量路径绘制。 */
final class DesktopIcon extends Drawable {
 private static final Map<Bitmap,Rect> cropCache=new WeakHashMap<>();
 private final Paint paint=new Paint(3);private final String kind;private final int pixels;private int color;
 DesktopIcon(String kind,int pixels,int color){this.kind=kind;this.pixels=pixels;this.color=color;}
 static Drawable create(Context context,String kind,int pixels,int color){
  String res=kind.equals("apps")?"nav_apps":kind.equals("home")?"nav_home":kind.equals("settings")?"ic_settings":kind.equals("music")?"ic_statusbar_music":null;
  if(res!=null){int id=context.getResources().getIdentifier(res,"drawable",context.getPackageName());if(id!=0){Drawable d=context.getDrawable(id).mutate();if(d instanceof BitmapDrawable)d=new OriginalBitmapIcon(((BitmapDrawable)d).getBitmap(),color);else d.setTint(color);d.setBounds(0,0,pixels,pixels);return d;}}
  Drawable d=new DesktopIcon(kind,pixels,color);d.setBounds(0,0,pixels,pixels);return d;
 }
 /** 按原图非透明边界缓存裁剪矩形，避免重绘时重复逐像素扫描。 */
 private static Rect cropBounds(Bitmap bitmap){
  synchronized(cropCache){
   Rect cached=cropCache.get(bitmap);
   if(cached!=null)return cached;
  }
  int w=bitmap.getWidth(),h=bitmap.getHeight();
  int left=w,top=h,right=0,bottom=0;
  if(w>0&&h>0){
   int[] pixels=new int[w*h];
   bitmap.getPixels(pixels,0,w,0,0,w,h);
   for(int y=0;y<h;y++){
    int row=y*w;
    for(int x=0;x<w;x++){
     if(Color.alpha(pixels[row+x])>16){
      if(x<left)left=x;if(y<top)top=y;if(x+1>right)right=x+1;if(y+1>bottom)bottom=y+1;
     }
    }
   }
  }
  Rect computed;
  if(right>left&&bottom>top){
   int side=(int)Math.ceil(Math.max(right-left,bottom-top)*4f/3f);
   int x=(left+right-side)/2,y=(top+bottom-side)/2;
   computed=new Rect(Math.max(0,x),Math.max(0,y),Math.min(w,x+side),Math.min(h,y+side));
  }else computed=new Rect(0,0,w,h);
  synchronized(cropCache){cropCache.put(bitmap,computed);}
  return computed;
 }
 /** 保留原版位图图标并裁掉四周过大透明留白。 */
 private static final class OriginalBitmapIcon extends Drawable {
  private final Bitmap bitmap;private final Rect source;private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
  OriginalBitmapIcon(Bitmap bitmap,int color){this.bitmap=bitmap;this.source=cropBounds(bitmap);paint.setColorFilter(new PorterDuffColorFilter(color,PorterDuff.Mode.SRC_IN));}
  @Override public void draw(Canvas canvas){canvas.drawBitmap(bitmap,source,getBounds(),paint);}
  @Override public void setAlpha(int value){paint.setAlpha(value);invalidateSelf();}
  @Override public void setColorFilter(ColorFilter value){paint.setColorFilter(value);invalidateSelf();}
  @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
 }
 @Override public void draw(Canvas canvas){
  canvas.save();canvas.translate(getBounds().left,getBounds().top);canvas.scale(getBounds().width()/24f,getBounds().height()/24f);paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.65f);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
  if(kind.equals("apps")){for(int x:new int[]{4,14})for(int y:new int[]{4,14})canvas.drawRoundRect(x,y,x+6,y+6,1,1,paint);}
  else if(kind.equals("split")){canvas.drawRoundRect(3,5,21,19,2,2,paint);canvas.drawLine(12,5,12,19,paint);}
  else if(kind.equals("ratio")){canvas.drawRoundRect(3,5,21,19,2,2,paint);canvas.drawLine(16,5,16,19,paint);}
  else if(kind.equals("swap")){line(canvas,4,8,20,8);line(canvas,16,4,20,8);line(canvas,16,12,20,8);line(canvas,20,16,4,16);line(canvas,8,12,4,16);line(canvas,8,20,4,16);}
  else if(kind.equals("map")){Path p=new Path();p.moveTo(3,5);p.lineTo(9,3);p.lineTo(15,5);p.lineTo(21,3);p.lineTo(21,19);p.lineTo(15,21);p.lineTo(9,19);p.lineTo(3,21);p.close();canvas.drawPath(p,paint);line(canvas,9,3,9,19);line(canvas,15,5,15,21);}
  else if(kind.equals("wallpaper")){canvas.drawRoundRect(3,4,21,20,2,2,paint);canvas.drawCircle(8,9,1.4f,paint);line(canvas,4,18,11,11);line(canvas,11,11,15,15);line(canvas,15,15,18,12);line(canvas,18,12,21,16);}
  else if(kind.equals("minimize")){canvas.drawRoundRect(3,4,21,20,2,2,paint);line(canvas,7,16,17,16);}
  else if(kind.equals("exit")){line(canvas,10,4,4,4);line(canvas,4,4,4,20);line(canvas,4,20,10,20);line(canvas,10,12,21,12);line(canvas,17,8,21,12);line(canvas,17,16,21,12);}
  else if(kind.equals("settings")){canvas.drawCircle(12,12,7,paint);canvas.drawCircle(12,12,2.5f,paint);for(int i=0;i<8;i++){double a=i*Math.PI/4;line(canvas,12+(float)Math.cos(a)*7,12+(float)Math.sin(a)*7,12+(float)Math.cos(a)*9,12+(float)Math.sin(a)*9);}}
  else if(kind.equals("home")){Path p=new Path();p.moveTo(3,11);p.lineTo(12,4);p.lineTo(21,11);p.moveTo(6,10);p.lineTo(6,20);p.lineTo(18,20);p.lineTo(18,10);canvas.drawPath(p,paint);}
  else if(kind.equals("work")){canvas.drawRoundRect(3,8,21,20,2,2,paint);canvas.drawRoundRect(8,4,16,8,1,1,paint);line(canvas,3,13,21,13);}
  else if(kind.equals("play")){paint.setStyle(Paint.Style.FILL);Path p=new Path();p.moveTo(8,5);p.lineTo(20,12);p.lineTo(8,19);p.close();canvas.drawPath(p,paint);}
  else if(kind.equals("pause")){line(canvas,8,5,8,19);line(canvas,16,5,16,19);}
  else if(kind.equals("previous")||kind.equals("next")){boolean prev=kind.equals("previous");float a=prev?16:8,b=prev?7:17;Path p=new Path();p.moveTo(a,6);p.lineTo(b,12);p.lineTo(a,18);p.close();canvas.drawPath(p,paint);line(canvas,prev?5:19,6,prev?5:19,18);}
  else if(kind.equals("refresh")){canvas.drawArc(4,4,20,20,40,290,false,paint);line(canvas,20,4,20,9);line(canvas,20,9,15,9);}
  else if(kind.equals("expand")){for(int x:new int[]{4,20})for(int y:new int[]{4,20}){line(canvas,x,y,x+(x==4?5:-5),y);line(canvas,x,y,x,y+(y==4?5:-5));}}
  else if(kind.equals("music")){line(canvas,9,5,9,17);line(canvas,9,5,19,7);line(canvas,19,7,19,19);canvas.drawOval(4,15,9,19,paint);canvas.drawOval(14,17,19,21,paint);}
  else if(kind.equals("car")){canvas.drawRoundRect(7,3,17,21,4,4,paint);canvas.drawRoundRect(8,7,16,16,2,2,paint);for(int x:new int[]{5,19})for(int y:new int[]{7,17})line(canvas,x,y-2,x,y+2);}
  else{canvas.drawRoundRect(3,4,21,18,2,2,paint);line(canvas,8,21,16,21);line(canvas,12,18,12,21);}
  canvas.restore();
 }
 private void line(Canvas c,float x,float y,float a,float b){c.drawLine(x,y,a,b,paint);}
 @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
 @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);}
 @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
 @Override public int getIntrinsicWidth(){return pixels;}@Override public int getIntrinsicHeight(){return pixels;}
}
