package com.xy.launcher.mode2;
import android.app.Activity;
import android.os.*;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.*;
import android.widget.*;
import com.xy.launcher.ipc.*;
import org.json.JSONObject;

/**
 * 64dp 紧凑 2×2 胎压胶囊条：只读复用原车辆服务，正常态静默展示，异常胎压（<210 或 >280 kPa）自动告警格高亮；
 * 数值单位「 kPa」缩小弱化，文本内容仍为「245 kPa」；背景按（告警, 日夜）、文本按（数值, 告警, 日夜）分别脏检查，读数微变不重建 Drawable。
 */
final class TyreCard extends LinearLayout {
 private static final long POLL_MS=30000L;
 private final ModernDesktop ui;private final Handler handler=new Handler(Looper.getMainLooper());
 private final LinearLayout[] cells=new LinearLayout[4];
 private final TextView[] labels=new TextView[4];
 private final TextView[] values=new TextView[4];
 private final int[] currentValues=new int[4];
 /** 已应用到格子的样式键：背景只看（告警, 日夜），文本看（数值, 告警, 日夜）；-1 表示需要强制刷新。 */
 private final int[] backgroundKeys={-1,-1,-1,-1};
 private final long[] textKeys={-1,-1,-1,-1};
 private final long[] updated=new long[4];private final int[] revisions=new int[4];
 private final TextView status;private CoreServiceClient client;private boolean running,pending,connected,snapshotReady;private ICoreServiceListener listener;private int epoch,requestToken,subscription;private long requested;private int diagnostics;
 private int lastMeasureW=-1;private float lastScaled=-1f;
 private void trace(String event){if(diagnostics++<48)android.util.Log.i("ZhuiTyre",event+" running="+running+" connected="+connected+" pending="+pending+" epoch="+epoch+" token="+requestToken);}
 private final Runnable poll=new Runnable(){public void run(){if(!running)return;trace("poll");expire();if(!pending||SystemClock.uptimeMillis()-requested>=16000)query();handler.postDelayed(this,POLL_MS);}};

 TyreCard(Activity activity,ModernDesktop ui){
  super(activity);this.ui=ui;setOrientation(VERTICAL);setPadding(ui.dp(8),ui.dp(4),ui.dp(8),ui.dp(4));
  // 隐藏式状态描述文本保留用于无障碍与诊断，不占用宝贵的 64dp 垂直空间。
  status=ui.text("等待车辆数据",10,false);status.setTag("muted");status.setVisibility(GONE);addView(status);
  String[] positions={"左前","右前","左后","右后"};
  for(int row=0;row<2;row++){
   LinearLayout line=new LinearLayout(activity);
   for(int col=0;col<2;col++){
    int i=row*2+col;
    LinearLayout cell=new LinearLayout(activity);
    // 背景由 build 末尾的主题刷新（recolor + refreshStyles）统一下发。
    cell.setTag("tyre-cell");
    cell.setPadding(ui.dp(6),0,ui.dp(6),0);cell.setGravity(Gravity.CENTER_VERTICAL);
    TextView name=ui.text(positions[i],10,false);name.setTag("muted");
    cell.addView(name,new LinearLayout.LayoutParams(-2,-2));
    TextView val=ui.text("-- kPa",11,true);val.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
    cell.addView(val,new LinearLayout.LayoutParams(0,-2,1));
    cells[i]=cell;labels[i]=name;values[i]=val;
    LinearLayout.LayoutParams pos=new LinearLayout.LayoutParams(0,-1,1);
    pos.setMargins(col==0?0:ui.dp(3),0,col==0?ui.dp(3):0,0);
    line.addView(cell,pos);
   }
   LinearLayout.LayoutParams rowPos=new LinearLayout.LayoutParams(-1,0,1);
   if(row==0)rowPos.bottomMargin=ui.dp(4);
   addView(line,rowPos);
  }
  setOnClickListener(v->{if(running)query();});setContentDescription("胎压监测，点击刷新");setFocusable(true);
 }

 @Override protected void onMeasure(int widthMeasureSpec,int heightMeasureSpec){
  int totalW=View.MeasureSpec.getSize(widthMeasureSpec);
  float scaledDensity=getResources().getDisplayMetrics().scaledDensity;
  // 仅宽度或字体缩放变化时重新适配字号（文案变化由 fitCell 单格处理）。
  if(totalW>0&&(totalW!=lastMeasureW||scaledDensity!=lastScaled)){
   lastMeasureW=totalW;lastScaled=scaledDensity;
   for(int i=0;i<4;i++)fitCell(i);
  }
  super.onMeasure(widthMeasureSpec,heightMeasureSpec);
 }

 /** 窄侧翼 + 大字体（如 80% 比例 + 1.3x 字体）一次求出最终字号与内边距，确保四轮读数 0 省略。 */
 private void fitCell(int i){
  int totalW=lastMeasureW;
  if(totalW<=0)return;
  int cellW=Math.max(1,(totalW-getPaddingLeft()-getPaddingRight()-ui.dp(6))/2);
  float scaledDensity=lastScaled;
  float baseLabelPx=10f*scaledDensity,baseValPx=11f*scaledDensity;
  int pad=cellW<ui.dp(100)?ui.dp(2):ui.dp(6);
  int innerW=Math.max(1,cellW-pad*2);
  if(cells[i].getPaddingLeft()!=pad)cells[i].setPadding(pad,0,pad,0);
  float labelW=labels[i].getPaint().measureText(labels[i].getText().toString())*(baseLabelPx/Math.max(1f,labels[i].getTextSize()));
  float valueW=values[i].getPaint().measureText(values[i].getText().toString())*(baseValPx/Math.max(1f,values[i].getTextSize()));
  float needed=labelW+valueW+ui.dp(2);
  float scale=needed>innerW?Math.max(0.55f,innerW/needed):1f;
  setPx(labels[i],baseLabelPx*scale);
  setPx(values[i],baseValPx*scale);
 }
 private static void setPx(TextView view,float px){if(Math.abs(view.getTextSize()-px)>0.5f)view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px);}

 /** 主题切换：作废样式缓存并强制重刷四格。 */
 void refreshStyles(){
  for(int i=0;i<4;i++){backgroundKeys[i]=-1;textKeys[i]=-1;applyCellStyle(i);}
 }

 private void applyCellStyle(int i){
  DesktopTheme theme=ui.theme();
  boolean warn=Policy.tyreAbnormal(currentValues[i]);
  int bgKey=(warn?2:0)+(theme.dark?1:0);
  long textKey=(long)currentValues[i]*4+bgKey;
  // 读数微变（如 ±1 kPa）只重设文本；告警态或日夜变化才重建背景与配色。
  if(backgroundKeys[i]!=bgKey){
   backgroundKeys[i]=bgKey;
   cells[i].setTag(warn?"tyre-cell-warn":"tyre-cell");
   cells[i].setBackground(warn?theme.tyreWarnSurface():theme.insetSurface());
   labels[i].setTextColor(warn?theme.warnText:theme.muted);
   values[i].setTextColor(warn?theme.warnValue:theme.ink);
  }
  if(textKeys[i]==textKey)return;
  textKeys[i]=textKey;
  values[i].setText(valueText(currentValues[i],warn?theme.warnText:theme.muted));
  // 文案宽度可能变化（-- 与三位数），单格重新适配字号。
  fitCell(i);
 }

 /** 「245 kPa」：数值保持主色，单位缩小至 0.8 并弱化；toString 仍为完整文案以兼容查找与断言。 */
 private static CharSequence valueText(int value,int unitColor){
  String number=value>0?String.valueOf(value):"--";
  SpannableString text=new SpannableString(number+" kPa");
  text.setSpan(new RelativeSizeSpan(0.8f),number.length(),text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  text.setSpan(new ForegroundColorSpan(unitColor),number.length(),text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  return text;
 }

 void start(){if(running)return;running=true;try{bindClient();query();handler.postDelayed(poll,POLL_MS);}catch(Throwable ignored){connected=false;status.setText("等待车辆连接");handler.postDelayed(poll,POLL_MS);}}
 private void bindClient(){CoreServiceClient current=CoreServiceClient.getInstance();if(client==current&&listener!=null)return;
  trace("bind replacement="+(client!=null));if(client!=null&&listener!=null)client.removeListener(listener);client=current;snapshotReady=false;epoch++;requestToken++;pending=false;connected=client.isConnected();clear();final int ticket=++subscription;
  listener=new ICoreServiceListener(){public void onConnectionChanged(boolean value){main(()->{if(running&&ticket==subscription)connectionChanged(value);});}public void onNotification(String event,JSONObject data){main(()->{if(running&&ticket==subscription)notification(event,data);});}};client.addListener(listener);
 }
 // 停止时必须清空读数（DesktopTest 要求退到后台后不残留旧胎压，防止过期数据被误读）。
 void stop(){if(!running)return;running=false;connected=false;snapshotReady=false;subscription++;epoch++;requestToken++;pending=false;handler.removeCallbacksAndMessages(null);if(client!=null)try{client.removeListener(listener);}catch(Throwable ignored){}client=null;listener=null;clear();}
 private void main(Runnable task){if(Looper.myLooper()==Looper.getMainLooper())task.run();else handler.post(task);}
 private void clear(){for(int i=0;i<4;i++){currentValues[i]=0;updated[i]=0;revisions[i]++;applyCellStyle(i);}status.setText("等待车辆数据");}
 private void expire(){long now=SystemClock.uptimeMillis();boolean valid=false;for(int i=0;i<4;i++){if(updated[i]>0&&now-updated[i]>=45000){currentValues[i]=0;updated[i]=0;revisions[i]++;applyCellStyle(i);}valid|=updated[i]>0;}if(!valid)status.setText("等待读数");}
 private void reading(int index,int value){
  boolean ok=value>0&&value<=1000;
  currentValues[index]=ok?value:0;
  updated[index]=ok?Math.max(1,SystemClock.uptimeMillis()):0;
  revisions[index]++;
  // 数值与告警态未变时 applyCellStyle 内部脏检查直接返回，不重设文本与背景。
  applyCellStyle(index);
 }
 private void query(){
  if(!running)return;try{bindClient();boolean actual=client.isConnected();if(actual!=connected){connected=actual;snapshotReady=false;epoch++;requestToken++;pending=false;clear();}if(!actual){client.connect();status.setText("等待车辆连接");return;}}catch(Throwable ignored){status.setText("等待车辆连接");return;}
  trace("query client="+client.isConnected());if(pending&&SystemClock.uptimeMillis()-requested<16000)return;
  pending=true;requested=SystemClock.uptimeMillis();int generation=epoch,token=++requestToken;int[] before=revisions.clone();
  try{client.sendCommand("getAllTyrePressure",null,new ICoreServiceCallback(){
   public void onSuccess(JSONObject data){main(()->{trace("success age="+(SystemClock.uptimeMillis()-requested)+" values="+(data==null?"null":data.optInt("fl",-1)+","+data.optInt("fr",-1)+","+data.optInt("rl",-1)+","+data.optInt("rr",-1))+" generation="+generation+" token="+token+" revisions="+java.util.Arrays.toString(revisions)+" before="+java.util.Arrays.toString(before));if(!running||!connected||generation!=epoch||token!=requestToken)return;pending=false;snapshotReady=true;String[] names={"fl","fr","rl","rr"};for(int i=0;i<4;i++)if(before[i]==revisions[i])reading(i,data==null?-1:data.optInt(names[i],-1));status.setText("来自车辆 · kPa");expire();});}
   public void onError(String error){main(()->{trace("error="+error);if(!running||!connected||generation!=epoch||token!=requestToken)return;pending=false;for(int i=0;i<4;i++)if(before[i]==revisions[i])reading(i,-1);status.setText("等待车辆连接");});}
  });}catch(Throwable ignored){pending=false;clear();status.setText("等待车辆连接");}
 }
 private void connectionChanged(boolean value){trace("connection="+value);connected=value;snapshotReady=false;epoch++;requestToken++;pending=false;clear();if(connected)query();else status.setText("车辆连接已断开");}
 private void notification(String event,JSONObject data){if(!connected||!snapshotReady||!"tyrePressureChanged".equals(event)||data==null)return;int area=data.optInt("area",0);if(area<1||area>4)return;reading(area-1,data.optInt("value",-1));status.setText("来自车辆 · kPa");expire();}
}
