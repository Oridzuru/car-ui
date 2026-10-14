package com.xy.launcher.mode2;
import android.app.Activity;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.xy.launcher.ipc.*;
import org.json.JSONObject;
/** Read-only consumer of the original service. Unknown and expired readings are never presented as current. */
final class TyreCard extends LinearLayout {
 private final ModernDesktop ui;private final Handler handler=new Handler(Looper.getMainLooper());
 private final TextView[] values=new TextView[4];private final long[] updated=new long[4];private final int[] revisions=new int[4];
 private final TextView status;private CoreServiceClient client;private boolean running,pending,connected,snapshotReady;private ICoreServiceListener listener;private int epoch,requestToken,subscription;private long requested;private int diagnostics;
 private void trace(String event){if(diagnostics++<48)android.util.Log.i("ZhuiTyre",event+" running="+running+" connected="+connected+" pending="+pending+" epoch="+epoch+" token="+requestToken);}
 private final Runnable poll=new Runnable(){public void run(){if(!running)return;trace("poll");expire();if(!pending||SystemClock.uptimeMillis()-requested>=16000)query();handler.postDelayed(this,15000);}};
 TyreCard(Activity activity,ModernDesktop ui){
  super(activity);this.ui=ui;setOrientation(VERTICAL);setPadding(ui.dp(10),ui.dp(6),ui.dp(10),ui.dp(6));
  LinearLayout header=new LinearLayout(activity);header.setGravity(Gravity.CENTER_VERTICAL);header.addView(ui.text("胎压监测",13,true),new LinearLayout.LayoutParams(0,ui.dp(24),1));
  status=ui.text("等待车辆数据",10,false);status.setTag("muted");header.addView(status);addView(header);
  String[] positions={"左前","右前","左后","右后"};
  for(int row=0;row<2;row++){LinearLayout line=new LinearLayout(activity);line.setGravity(Gravity.CENTER_VERTICAL);for(int col=0;col<2;col++){int i=row*2+col;LinearLayout cell=new LinearLayout(activity);cell.setTag("tyre-cell");cell.setBackground(ui.insetSurface());cell.setPadding(ui.dp(2),0,ui.dp(2),0);cell.setOrientation(VERTICAL);cell.setGravity(Gravity.CENTER_VERTICAL);TextView name=ui.text(positions[i],11,false);name.setTag("muted");cell.addView(name,new LinearLayout.LayoutParams(-1,0,1));values[i]=ui.text("-- kPa",12,false);values[i].setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);cell.addView(values[i],new LinearLayout.LayoutParams(-1,0,1));LinearLayout.LayoutParams pos=new LinearLayout.LayoutParams(0,-1,1);pos.setMargins(col==0?0:ui.dp(4),0,col==0?ui.dp(4):0,0);line.addView(cell,pos);}addView(line,new LinearLayout.LayoutParams(-1,0,1));}
  setOnClickListener(v->{if(running)query();});setContentDescription("胎压监测，点击刷新");setFocusable(true);
 }
 void start(){if(running)return;running=true;try{bindClient();query();handler.postDelayed(poll,15000);}catch(Throwable ignored){connected=false;status.setText("等待车辆连接");handler.postDelayed(poll,15000);}}
 private void bindClient(){CoreServiceClient current=CoreServiceClient.getInstance();if(client==current&&listener!=null)return;
  trace("bind replacement="+(client!=null));if(client!=null&&listener!=null)client.removeListener(listener);client=current;snapshotReady=false;epoch++;requestToken++;pending=false;connected=client.isConnected();clear();final int ticket=++subscription;
  listener=new ICoreServiceListener(){public void onConnectionChanged(boolean value){main(()->{if(running&&ticket==subscription)connectionChanged(value);});}public void onNotification(String event,JSONObject data){main(()->{if(running&&ticket==subscription)notification(event,data);});}};client.addListener(listener);
 }
 void stop(){if(!running)return;running=false;connected=false;snapshotReady=false;subscription++;epoch++;requestToken++;pending=false;handler.removeCallbacksAndMessages(null);if(client!=null)try{client.removeListener(listener);}catch(Throwable ignored){}client=null;listener=null;clear();}
 private void main(Runnable task){if(Looper.myLooper()==Looper.getMainLooper())task.run();else handler.post(task);}
 private void clear(){for(int i=0;i<4;i++){values[i].setText("-- kPa");updated[i]=0;revisions[i]++;}status.setText("等待车辆数据");}
 private void expire(){long now=SystemClock.uptimeMillis();boolean valid=false;for(int i=0;i<4;i++){if(updated[i]>0&&now-updated[i]>=45000){values[i].setText("-- kPa");updated[i]=0;revisions[i]++;}valid|=updated[i]>0;}if(!valid)status.setText("等待读数");}
 private void reading(int index,int value){values[index].setText(value>0&&value<=1000?value+" kPa":"-- kPa");updated[index]=value>0&&value<=1000?Math.max(1,SystemClock.uptimeMillis()):0;revisions[index]++;}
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
 // Core queues dispatchers against current listeners; require a fresh snapshot before accepting live events.
 private void notification(String event,JSONObject data){if(!connected||!snapshotReady||!"tyrePressureChanged".equals(event)||data==null)return;int area=data.optInt("area",0);if(area<1||area>4)return;reading(area-1,data.optInt("value",-1));status.setText("来自车辆 · kPa");expire();}
}
