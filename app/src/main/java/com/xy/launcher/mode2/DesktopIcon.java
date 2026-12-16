package com.xy.launcher.mode2;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.BitmapDrawable;
import java.util.*;
/**
 * 第二桌面统一矢量图标：24 网格、1.8 笔触、圆头圆角；
 * 每种图标的 Path 在首次构造时生成并全局缓存，draw() 只做矩阵变换与绘制，零对象分配；
 * 优先复用原版位图图标并缓存资源 ID 与裁剪边界，每次 create 返回独立 Drawable 避免状态串扰。
 */
final class DesktopIcon extends Drawable {
 private static final float STROKE=1.8f,BOLD=2.2f,FILL_EDGE=1.6f;
 private static final Map<Bitmap,Rect> cropCache=new WeakHashMap<>();
 private static final Map<String,Integer> resIdCache=new HashMap<>();
 private static final Map<String,Glyph> glyphs=new HashMap<>();
 private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private final Glyph glyph;private final int pixels;
 DesktopIcon(String kind,int pixels,int color){
  this.glyph=glyph(kind);this.pixels=pixels;
  paint.setColor(color);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
 }
 static Drawable create(Context context,String kind,int pixels,int color){
  String res=kind.equals("apps")?"nav_apps":kind.equals("home")?"nav_home":kind.equals("settings")?"ic_settings":kind.equals("music")?"ic_statusbar_music":null;
  if(res!=null){
   int id=resolveDrawableId(context,res);
   if(id!=0){Drawable d=context.getDrawable(id).mutate();if(d instanceof BitmapDrawable)d=new OriginalBitmapIcon(((BitmapDrawable)d).getBitmap(),color);else d.setTint(color);d.setBounds(0,0,pixels,pixels);return d;}
  }
  DesktopIcon d=new DesktopIcon(kind,pixels,color);d.setBounds(0,0,pixels,pixels);return d;
 }

 /** 单个图标的不可变路径集合：stroke 为常规描边，bold 为加粗描边，fill 为实心（带圆角描边柔化边缘）。 */
 private static final class Glyph {
  final Path stroke=new Path(),bold=new Path(),fill=new Path();
  boolean hasStroke,hasBold,hasFill;
 }

 private static Glyph glyph(String kind){
  synchronized(glyphs){
   Glyph cached=glyphs.get(kind);
   if(cached!=null)return cached;
   Glyph g=build(kind);
   glyphs.put(kind,g);
   return g;
  }
 }

 /** 在 24×24 坐标系中一次性生成图标路径。 */
 private static Glyph build(String kind){
  Glyph g=new Glyph();Path s=g.stroke,b=g.bold,f=g.fill;
  switch(kind){
   case "apps":for(int x:new int[]{4,14})for(int y:new int[]{4,14})rr(s,x,y,x+6,y+6,1.5f);break;
   case "split":rr(s,3,5,21,19,2.5f);ln(s,12,5,12,19);break;
   case "ratio":case "layout":rr(s,3,5,21,19,2.5f);ln(s,15,5,15,19);ln(s,6,9,11,9);ln(s,6,13,11,13);break;
   case "swap":ln(s,4,8,20,8);pl(s,16,4,20,8,16,12);ln(s,20,16,4,16);pl(s,8,12,4,16,8,20);break;
   case "map":s.moveTo(3,5);s.lineTo(9,3);s.lineTo(15,5);s.lineTo(21,3);s.lineTo(21,19);s.lineTo(15,21);s.lineTo(9,19);s.lineTo(3,21);s.close();ln(s,9,3,9,19);ln(s,15,5,15,21);break;
   case "wallpaper":rr(s,3,4,21,20,2.5f);s.addCircle(8.5f,9,1.5f,Path.Direction.CW);s.moveTo(3.5f,17.5f);s.lineTo(9,12);s.lineTo(13,16);s.lineTo(16,13);s.lineTo(20.5f,17.5f);break;
   case "minimize":rr(s,3,4,21,20,2.5f);ln(s,7,16,17,16);break;
   case "exit":pl(s,10,4,4,4,4,20);ln(s,4,20,10,20);ln(s,10,12,21,12);pl(s,17,8,21,12,17,16);break;
   case "settings":s.addCircle(12,12,7,Path.Direction.CW);s.addCircle(12,12,2.5f,Path.Direction.CW);for(int i=0;i<8;i++){double a=i*Math.PI/4;ln(s,12+(float)Math.cos(a)*7,12+(float)Math.sin(a)*7,12+(float)Math.cos(a)*9,12+(float)Math.sin(a)*9);}break;
   case "home":s.moveTo(3,11);s.lineTo(12,4);s.lineTo(21,11);s.moveTo(6,10);s.lineTo(6,20);s.lineTo(18,20);s.lineTo(18,10);break;
   case "work":rr(s,3,8,21,20,2.5f);rr(s,8,4,16,8,1.5f);ln(s,3,13,21,13);break;
   // 播控：实心几何 + 圆角柔化，play 向右 0.5 做光学居中。
   case "play":f.moveTo(8.5f,5.4f);f.lineTo(19.2f,12);f.lineTo(8.5f,18.6f);f.close();break;
   case "pause":rr(f,7.4f,5.6f,10.2f,18.4f,1.2f);rr(f,13.8f,5.6f,16.6f,18.4f,1.2f);break;
   case "previous":f.moveTo(17.5f,6.8f);f.lineTo(9,12);f.lineTo(17.5f,17.2f);f.close();ln(b,6,6.5f,6,17.5f);break;
   case "next":f.moveTo(6.5f,6.8f);f.lineTo(15,12);f.lineTo(6.5f,17.2f);f.close();ln(b,18,6.5f,18,17.5f);break;
   // QQ 音乐辅助键：收藏红心 / 列表循环 / 单曲循环 / 随机播放。
   case "heart":heart(s);break;
   case "heart-on":heart(f);break;
   case "repeat":repeat(s);break;
   case "repeat-one":repeat(s);pl(s,10.8f,10.9f,12.3f,10,12.3f,14.2f);break;
   case "shuffle":s.moveTo(4,7);s.lineTo(7,7);s.cubicTo(11.5f,7,12.5f,17,17,17);s.lineTo(20,17);s.moveTo(4,17);s.lineTo(7,17);s.cubicTo(11.5f,17,12.5f,7,17,7);s.lineTo(20,7);pl(s,17,4,20,7,17,10);pl(s,17,14,20,17,17,20);break;
   case "refresh":s.addArc(new RectF(4,4,20,20),40,290);pl(s,20,4,20,9,15,9);break;
   case "expand":for(int x:new int[]{4,20})for(int y:new int[]{4,20})pl(s,x+(x==4?5:-5),y,x,y,x,y+(y==4?5:-5));break;
   case "open":pl(s,14,4,20,4,20,10);ln(s,11,13,20,4);s.moveTo(10,5);s.lineTo(5,5);s.lineTo(5,19);s.lineTo(19,19);s.lineTo(19,14);break;
   case "music":ln(s,9,5,9,17);ln(s,9,5,19,7);ln(s,19,7,19,19);s.addOval(new RectF(4,15,9,19),Path.Direction.CW);s.addOval(new RectF(14,17,19,21),Path.Direction.CW);break;
   case "more":f.addCircle(12,6,1.2f,Path.Direction.CW);f.addCircle(12,12,1.2f,Path.Direction.CW);f.addCircle(12,18,1.2f,Path.Direction.CW);break;
   case "car":rr(s,7,3,17,21,4);rr(s,8,7,16,16,2);for(int x:new int[]{5,19})for(int y:new int[]{7,17})ln(s,x,y-2,x,y+2);break;
   default:rr(s,3,4,21,18,2.5f);ln(s,8,21,16,21);ln(s,12,18,12,21);
  }
  g.hasStroke=!s.isEmpty();g.hasBold=!b.isEmpty();g.hasFill=!f.isEmpty();
  return g;
 }
 private static void ln(Path p,float x,float y,float a,float b){p.moveTo(x,y);p.lineTo(a,b);}
 private static void pl(Path p,float x0,float y0,float x1,float y1,float x2,float y2){p.moveTo(x0,y0);p.lineTo(x1,y1);p.lineTo(x2,y2);}
 private static void rr(Path p,float l,float t,float r,float b,float radius){p.addRoundRect(new RectF(l,t,r,b),radius,radius,Path.Direction.CW);}
 private static void heart(Path p){
  p.moveTo(12,20);
  p.cubicTo(5.5f,15.6f,3,12.3f,3,8.9f);p.cubicTo(3,6.2f,5.1f,4.2f,7.6f,4.2f);p.cubicTo(9.4f,4.2f,11,5.2f,12,6.8f);
  p.cubicTo(13,5.2f,14.6f,4.2f,16.4f,4.2f);p.cubicTo(18.9f,4.2f,21,6.2f,21,8.9f);p.cubicTo(21,12.3f,18.5f,15.6f,12,20);
  p.close();
 }
 private static void repeat(Path p){
  p.moveTo(4,12);p.lineTo(4,10);p.quadTo(4,7,7,7);p.lineTo(19,7);pl(p,16,4,19,7,16,10);
  p.moveTo(20,12);p.lineTo(20,14);p.quadTo(20,17,17,17);p.lineTo(5,17);pl(p,8,14,5,17,8,20);
 }

 private static int resolveDrawableId(Context context,String resName){
  String pkg=context.getPackageName();
  String key=pkg+":"+resName+":"+System.identityHashCode(context.getResources());
  synchronized(resIdCache){
   Integer cached=resIdCache.get(key);
   if(cached!=null)return cached;
   int id=context.getResources().getIdentifier(resName,"drawable",pkg);
   if(resIdCache.size()>64)resIdCache.clear();
   resIdCache.put(key,id);
   return id;
  }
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
  Rect r=getBounds();
  canvas.save();canvas.translate(r.left,r.top);canvas.scale(r.width()/24f,r.height()/24f);
  if(glyph.hasStroke){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(STROKE);canvas.drawPath(glyph.stroke,paint);}
  if(glyph.hasBold){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(BOLD);canvas.drawPath(glyph.bold,paint);}
  if(glyph.hasFill){paint.setStyle(Paint.Style.FILL_AND_STROKE);paint.setStrokeWidth(FILL_EDGE);canvas.drawPath(glyph.fill,paint);}
  canvas.restore();
 }
 @Override public void setAlpha(int alpha){paint.setAlpha(alpha);invalidateSelf();}
 @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
 @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
 @Override public int getIntrinsicWidth(){return pixels;}@Override public int getIntrinsicHeight(){return pixels;}
}
