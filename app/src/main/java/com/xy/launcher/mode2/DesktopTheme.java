package com.xy.launcher.mode2;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.TextView;

/**
 * 第二桌面统一主题引擎与玻璃材质工厂：
 * 1) 集中维护日/夜设计令牌（文字、强调、描边、高光、按压、收藏、告警）；
 * 2) L1 卡片 = 渐变本体 + 顶部光泽 + 1px 镜面高光三层静态 LayerDrawable，无模糊、无阴影；
 * 3) 通过 lastAppliedDark 脏检查避免 onResume 无变化时整树重建 Drawable。
 */
final class DesktopTheme {
 /** 自定义 View Tag：图标 kind / 图标角色 / 顶栏重绘标记 / 辅助键激活态（Boolean）。 */
 static final int TAG_ICON=0x7f7e0001,TAG_ROLE=0x7f7e0002,TAG_HEADER=0x7f7e0003,TAG_ACTIVE=0x7f7e0004;
 static final int TRANSPORT_ICON_DP=22,AUX_ICON_DP=18;
 /** GradientDrawable 会把超大圆角钳制到短边一半，用于胶囊/圆形。 */
 private static final int PILL=999;
 private static final int CARD_RADIUS=20,CONTROL_RADIUS=12,THUMB_RADIUS=10,CELL_RADIUS=10,COVER_RADIUS=14,DIALOG_RADIUS=24;

 private final Activity activity;
 boolean dark;
 int ink,paper,muted,accent;
 /** 扩展令牌：主胶囊图标色、收藏红、1px 描边、告警文字/数值、进度轨道。 */
 int onAccent,fav,hairline,warnText,warnValue,track;
 private int specular,fillL2,ripple;
 private Boolean lastAppliedDark;

 DesktopTheme(Activity activity){
  this.activity=activity;
  refreshPalette();
 }

 int dp(float value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
 /** 统一 0.75dp 细描边，车机 240dpi 下恰为 1 物理像素。 */
 int stroke(){return Math.max(1,dp(0.75f));}

 /** 重新计算日/夜调色板；返回主题明暗是否相对上次应用发生真实变化。 */
 boolean refreshPalette(){
  dark=LegacyStyle.dark(activity);
  ink=dark?0xfff4f7fc:0xff0f1b2d;
  paper=dark?0xd90b111c:0xe8f2f6fb;
  muted=dark?0xffa9b6ca:0xff4e5d72;
  accent=dark?0xff7cc8ff:0xff0a6fc2;
  onAccent=dark?0xff06111e:0xffffffff;
  fav=dark?0xffff5a6e:0xffe5364f;
  hairline=dark?0x24ffffff:0x1a0f1b2d;
  warnText=dark?0xffff9c9c:0xffc43030;
  warnValue=dark?0xffff7a7a:0xffc81e1e;
  track=dark?0x2effffff:0x1f0f1b2d;
  specular=dark?0x4dffffff:0xffffffff;
  fillL2=dark?0x14ffffff:0x0f0f1b2d;
  ripple=dark?0x29ffffff:0x1f0f1b2d;
  return lastAppliedDark==null||lastAppliedDark!=dark;
 }

 void markApplied(){lastAppliedDark=dark;}
 void invalidate(){lastAppliedDark=null;}

 // ---------- 基础形状 ----------

 GradientDrawable panel(int color,int radius){
  GradientDrawable d=new GradientDrawable();
  d.setColor(color);
  d.setCornerRadius(dp(radius));
  return d;
 }
 GradientDrawable pill(int color){return panel(color,PILL);}
 private GradientDrawable gradient(GradientDrawable.Orientation orientation,int[] colors,int radius){
  GradientDrawable d=new GradientDrawable(orientation,colors);
  d.setCornerRadius(dp(radius));
  return d;
 }
 /** 不向 View 汇报内边距的 InsetDrawable，避免 setBackground 覆盖控件自身 padding。 */
 private static Drawable inset(Drawable d,int l,int t,int r,int b){
  return new InsetDrawable(d,l,t,r,b){@Override public boolean getPadding(Rect p){p.setEmpty();return false;}};
 }
 /** 水平渐隐的 1px 镜面高光线，叠在圆角容器顶边（左右内缩圆角半径避免冒出圆角）。 */
 private void addSpecular(LayerDrawable layers,int index,int radius){
  layers.setLayerGravity(index,Gravity.TOP|Gravity.FILL_HORIZONTAL);
  layers.setLayerHeight(index,stroke());
  layers.setLayerInset(index,dp(radius),0,dp(radius),0);
 }
 private GradientDrawable specularLine(){
  return new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{specular&0x00ffffff,specular,specular&0x00ffffff});
 }

 // ---------- L1 卡片 ----------

 /** L1 玻璃卡：渐变本体（含 1px 描边）+ 顶部 28dp 光泽 + 1px 镜面高光；全部静态，仅主题切换时重建。 */
 Drawable glassCard(){
  GradientDrawable body=gradient(GradientDrawable.Orientation.TOP_BOTTOM,dark?new int[]{0xbf121a28,0xd90b111c}:new int[]{0xd6fbfcfe,0xe8f2f6fb},CARD_RADIUS);
  body.setStroke(stroke(),hairline);
  GradientDrawable sheen=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,dark?new int[]{0x14ffffff,0x00ffffff}:new int[]{0x66ffffff,0x00ffffff});
  float r=dp(CARD_RADIUS);
  sheen.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
  LayerDrawable layers=new LayerDrawable(new Drawable[]{body,sheen,specularLine()});
  layers.setLayerGravity(1,Gravity.TOP|Gravity.FILL_HORIZONTAL);
  layers.setLayerHeight(1,dp(28));
  addSpecular(layers,2,CARD_RADIUS);
  return layers;
 }

 /** 兼容旧接口：control=true 为卡内 L2 控件底，false 为卡片本体底色（无光泽层）。 */
 GradientDrawable glass(boolean control){
  if(control){
   GradientDrawable d=panel(fillL2,CONTROL_RADIUS);
   d.setStroke(stroke(),hairline);
   return d;
  }
  GradientDrawable d=gradient(GradientDrawable.Orientation.TOP_BOTTOM,dark?new int[]{0xbf121a28,0xd90b111c}:new int[]{0xd6fbfcfe,0xe8f2f6fb},CARD_RADIUS);
  d.setStroke(stroke(),hairline);
  return d;
 }

 // ---------- L2 控件 ----------

 /** L2 卡内控件（顶栏图标键、应用选项）：浅底 + 细描边 + 按压水波。 */
 Drawable control(){
  return new RippleDrawable(ColorStateList.valueOf(ripple),glass(true),null);
 }
 /** 无底 ghost 控件（上一首/下一首/模式/收藏）：仅按压时出现胶囊水波。 */
 Drawable ghostControl(){
  return new RippleDrawable(ColorStateList.valueOf(ripple),null,inset(pill(0xffffffff),dp(2),dp(2),dp(2),dp(2)));
 }
 /** 播放/暂停主胶囊：强调色渐变全圆角，上下各内缩 2dp，保持满高触控热区。 */
 Drawable primaryControl(){
  GradientDrawable fill=gradient(GradientDrawable.Orientation.TL_BR,dark?new int[]{0xff6cc4ff,0xff3d8ee6}:new int[]{0xff1c84dc,0xff0a5fb4},PILL);
  return new RippleDrawable(ColorStateList.valueOf(0x40ffffff),inset(fill,0,dp(2),0,dp(2)),inset(pill(0xffffffff),0,dp(2),0,dp(2)));
 }
 Drawable segmentTrack(){
  GradientDrawable d=panel(dark?0x33000000:0x140f1b2d,CONTROL_RADIUS);
  d.setStroke(stroke(),hairline);
  return d;
 }
 /** 分段切换器选中滑块：中性色（夜间半透白渐变，日间纯白），不再使用蓝色块。 */
 Drawable segmentThumb(){
  if(dark){
   GradientDrawable body=gradient(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x38ffffff,0x24ffffff},THUMB_RADIUS);
   body.setStroke(stroke(),0x1fffffff);
   LayerDrawable layers=new LayerDrawable(new Drawable[]{body,specularLine()});
   addSpecular(layers,1,THUMB_RADIUS);
   return layers;
  }
  GradientDrawable d=panel(0xffffffff,THUMB_RADIUS);
  d.setStroke(stroke(),hairline);
  return d;
 }
 /** 胎压常规格：浅底无描边。 */
 Drawable insetSurface(){return panel(fillL2,CELL_RADIUS);}
 /** 胎压异常格：告警浅红底 + 1dp 告警描边。 */
 Drawable tyreWarnSurface(){
  GradientDrawable d=panel(dark?0x2eff5c5c:0x1ae5484d,CELL_RADIUS);
  d.setStroke(Math.max(1,dp(1)),dark?0x99ff6b6b:0x99d93a3a);
  return d;
 }

 // ---------- 音乐卡 ----------

 /** 封面外圈 1px 描边前景（图片之上），与卡片描边语言一致。 */
 Drawable coverForeground(){
  GradientDrawable d=panel(0x00000000,COVER_RADIUS);
  d.setStroke(stroke(),dark?0x29ffffff:0x1f0f1b2d);
  return d;
 }
 /** 无封面占位底：强调色 15%→8% 渐变。 */
 Drawable coverPlaceholder(){
  int base=accent&0x00ffffff;
  return gradient(GradientDrawable.Orientation.TL_BR,new int[]{base|0x26000000,base|0x14000000},COVER_RADIUS);
 }
 /** 精致细进度条：圆角轨道 + 强调色渐变裁剪进度，ID 与 ProgressBar 标准层兼容。 */
 Drawable progressDrawable(){
  GradientDrawable back=panel(track,2);
  GradientDrawable front=gradient(GradientDrawable.Orientation.LEFT_RIGHT,dark?new int[]{0xff7cc8ff,0xff3d8ee6}:new int[]{0xff1c84dc,0xff0a5fb4},2);
  LayerDrawable layers=new LayerDrawable(new Drawable[]{back,new ClipDrawable(front,Gravity.LEFT,ClipDrawable.HORIZONTAL)});
  layers.setId(0,android.R.id.background);
  layers.setId(1,android.R.id.progress);
  return layers;
 }
 /** 当前句歌词投影：仅夜间单行轻投影，日间清除。 */
 void applyLyricShadow(TextView view){
  if(dark)view.setShadowLayer(dp(2),0f,dp(0.5f),0x59000000);
  else view.setShadowLayer(0f,0f,0f,0);
 }

 // ---------- 地图面板与底栏 ----------

 Drawable mapPanelBackground(){return panel(dark?0xff0e1726:0xffdce6f1,CARD_RADIUS);}

 /** 地图底栏：纵向渐变 + 顶部 1px 分隔线（画在 Drawable 内，不新增子 View）。 */
 Drawable mapBarBackground(){
  GradientDrawable body=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,dark?new int[]{0xe6101a2a,0xf20a111d}:new int[]{0xebf7fafe,0xf5eef3f9});
  GradientDrawable line=new GradientDrawable();
  line.setColor(hairline);
  LayerDrawable layers=new LayerDrawable(new Drawable[]{body,line});
  layers.setLayerGravity(1,Gravity.TOP|Gravity.FILL_HORIZONTAL);
  layers.setLayerHeight(1,stroke());
  return layers;
 }

 /** 地图底条高频主操作（回家 / 去公司）：视觉 36dp 强调色胶囊，实际保持满 44dp 触控热区。 */
 Drawable mapPrimaryBackground(){
  GradientDrawable fill=gradient(GradientDrawable.Orientation.TL_BR,dark?new int[]{0x335ab4f5,0x1f5ab4f5}:new int[]{0x1a0a6fc2,0x0f0a6fc2},PILL);
  fill.setStroke(stroke(),dark?0x4d7cc8ff:0x330a6fc2);
  return new RippleDrawable(ColorStateList.valueOf(dark?0x407cc8ff:0x290a6fc2),inset(fill,dp(2),dp(4),dp(2),dp(4)),inset(pill(0xffffffff),dp(2),dp(4),dp(2),dp(4)));
 }

 Drawable mapSecondaryRipple(){
  return new RippleDrawable(ColorStateList.valueOf(ripple),null,inset(pill(0xffffffff),dp(2),dp(4),dp(2),dp(4)));
 }

 // ---------- 全局装饰 ----------

 /** 第二页压暗层：上浅下深，保留壁纸通透感，同时托住底部地图栏与胎压条。 */
 Drawable backdrop(){
  return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,dark?new int[]{0x1f050a14,0x59050a14}:new int[]{0x0fffffff,0x26e9f0f8});
 }
 /** 分割柄：常态细胶囊，按住时强调色。 */
 Drawable dividerHandle(boolean armed){return pill(armed?accent:(dark?0x47ffffff:0x380f1b2d));}
 Drawable ratioBadgeBackground(){
  GradientDrawable d=pill(dark?0xf0121b2a:0xf5ffffff);
  d.setStroke(stroke(),dark?0x4d7cc8ff:0x330a6fc2);
  return d;
 }
 /** 页码胶囊底。 */
 Drawable pageIndicatorBackground(){
  GradientDrawable d=pill(dark?0x59000000:0x33000000);
  d.setStroke(stroke(),0x1fffffff);
  return d;
 }

 // ---------- 弹窗 ----------

 /** 统一日/夜圆角玻璃弹窗底板：r24 渐变 + 细描边 + 顶部镜面高光，避免夜间原生白底刺眼。 */
 Drawable dialogBackground(){
  GradientDrawable body=gradient(GradientDrawable.Orientation.TOP_BOTTOM,dark?new int[]{0xf7141c2a,0xf70e151f}:new int[]{0xfaffffff,0xf7f3f7fc},DIALOG_RADIUS);
  body.setStroke(stroke(),dark?0x24ffffff:0x1f0f1b2d);
  LayerDrawable layers=new LayerDrawable(new Drawable[]{body,specularLine()});
  addSpecular(layers,1,DIALOG_RADIUS);
  return layers;
 }
 /** 弹窗列表行按压态：r12 圆角水波，左右内缩 6dp。 */
 Drawable listRowSelector(){
  return new RippleDrawable(ColorStateList.valueOf(ripple),null,inset(panel(0xffffffff,CONTROL_RADIUS),dp(6),dp(2),dp(6),dp(2)));
 }
 /** 弹窗右侧状态摘要胶囊。 */
 Drawable summaryChip(){return pill(dark?0x247cc8ff:0x140a6fc2);}
 int dangerColor(){return dark?0xffff6b6b:0xffd93a3a;}

 // ---------- 图标 ----------

 void applyIcon(TextView view,String kind){
  view.setCompoundDrawables(DesktopIcon.create(activity,kind,dp(16),ink),null,null,null);
  view.setCompoundDrawablePadding(dp(5));
 }

 void applyMapIcon(TextView view,String kind,boolean primary){
  int tint=primary?accent:ink;
  view.setCompoundDrawables(DesktopIcon.create(activity,kind,dp(15),tint),null,null,null);
  view.setCompoundDrawablePadding(dp(4));
 }

 /** 播控图标：主胶囊上用 onAccent，其余用 ink，统一 22dp。 */
 Drawable transportIcon(String kind,boolean primary){
  return DesktopIcon.create(activity,kind,dp(TRANSPORT_ICON_DP),primary?onAccent:ink);
 }
 /** 辅助键图标（模式/收藏）：未激活 muted；激活时红心用收藏红，其余用强调色。 */
 Drawable auxIcon(String kind,boolean active){
  int color=!active?muted:kind.startsWith("heart")?fav:accent;
  return DesktopIcon.create(activity,kind,dp(AUX_ICON_DP),color);
 }

 /**
  * 递归按 Tag 刷新第二桌面控件主题，跳过异常胎压红框与已独立刷新的 AppHost。
  * 文字 Tag：muted / lyric-current / lyric-context / map-primary；
  * 背景 Tag：glass-card / glass-control / ghost-control / primary-control / glass-cover / segment-track / segment-thumb /
  * map-panel / map-bar / map-primary / map-secondary / section-divider；
  * 图标角色（TAG_ROLE）：transport / transport-primary / transport-aux（激活态读 TAG_ACTIVE）/ map-action。
  */
 void recolor(View view){
  if(view instanceof AppHost){((AppHost)view).refreshTheme(dark);return;}
  Object tag=view.getTag();
  if(view instanceof TextView){
   TextView text=(TextView)view;
   boolean warnCell="tyre-cell-warn".equals(view.getParent() instanceof View?((View)view.getParent()).getTag():null);
   if(!warnCell){
    boolean primaryMap="map-primary".equals(tag);
    text.setTextColor("muted".equals(tag)?muted:("lyric-current".equals(tag)||primaryMap)?accent:ink);
   }
   if("lyric-current".equals(tag))applyLyricShadow(text);
   Object icon=view.getTag(TAG_ICON);
   if(icon instanceof String){
    String kind=(String)icon;
    Object role=view.getTag(TAG_ROLE);
    if("transport".equals(role))text.setCompoundDrawables(null,transportIcon(kind,false),null,null);
    else if("transport-primary".equals(role))text.setCompoundDrawables(null,transportIcon(kind,true),null,null);
    else if("transport-aux".equals(role))text.setCompoundDrawables(null,auxIcon(kind,Boolean.TRUE.equals(view.getTag(TAG_ACTIVE))),null,null);
    else if("map-action".equals(role))applyMapIcon(text,kind,"map-primary".equals(tag));
    else applyIcon(text,kind);
   }
  }
  if("map-panel".equals(tag)){view.setBackground(mapPanelBackground());view.setElevation(0);}
  else if("map-bar".equals(tag))view.setBackground(mapBarBackground());
  else if("map-primary".equals(tag))view.setBackground(mapPrimaryBackground());
  else if("map-secondary".equals(tag))view.setBackground(mapSecondaryRipple());
  else if("section-divider".equals(tag))view.setBackgroundColor(hairline);
  // 胎压格背景由 TyreCard.refreshStyles 按（告警, 日夜）统一下发，此处不再重复构建。
  else if("segment-track".equals(tag))view.setBackground(segmentTrack());
  else if("segment-thumb".equals(tag))view.setBackground(segmentThumb());
  else if("glass-card".equals(tag)){view.setBackground(glassCard());view.setElevation(0);}
  else if("glass-control".equals(tag))view.setBackground(control());
  else if("ghost-control".equals(tag))view.setBackground(ghostControl());
  else if("primary-control".equals(tag))view.setBackground(primaryControl());
  else if("glass-cover".equals(tag)){view.setBackground(coverPlaceholder());if(view instanceof android.widget.FrameLayout)((android.widget.FrameLayout)view).setForeground(coverForeground());}
  if("header".equals(view.getTag(TAG_HEADER)))view.invalidate();
  if(view instanceof ViewGroup){
   ViewGroup group=(ViewGroup)view;
   for(int i=0;i<group.getChildCount();i++)recolor(group.getChildAt(i));
  }
 }
}
