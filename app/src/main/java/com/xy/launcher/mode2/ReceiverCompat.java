package com.xy.launcher.mode2;
import android.content.*;
/** Explicit export behavior for the original mixed system/BYD wake receiver. */
public final class ReceiverCompat {
 private ReceiverCompat(){}
 public static Intent registerVehicleWake(Context context,BroadcastReceiver receiver,IntentFilter filter){if(android.os.Build.VERSION.SDK_INT>=33)return context.registerReceiver(receiver,filter,Context.RECEIVER_EXPORTED);
  return context.registerReceiver(receiver,filter);}
}
