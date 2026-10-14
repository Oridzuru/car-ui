package com.xy.launcher.ipc;
import java.util.*;
/** Test-only IPC boundary; does not start or modify the original service. */
public class CoreServiceClient {
 private static CoreServiceClient instance=new CoreServiceClient();
 public static final List<String> commands=new ArrayList<>();
 public static final List<ICoreServiceCallback> requests=new ArrayList<>();
 public static final List<ICoreServiceListener> listeners=new ArrayList<>();
 public static CoreServiceClient getInstance(){return instance;}
 public static void replaceInstance(){instance=new CoreServiceClient();}
 public static boolean connected=true;
 public static volatile boolean rejectDirectOnce,asyncRejectDirectOnce;
 public static final List<String> direct=java.util.Collections.synchronizedList(new ArrayList<>());
 public static final List<org.json.JSONObject> parameters=new ArrayList<>();
 public void connect(){}
 public boolean isConnected(){return connected;}
 public synchronized void sendRawDirect(String command){if(asyncRejectDirectOnce){asyncRejectDirectOnce=false;new android.os.Handler(android.os.Looper.getMainLooper()).post(()->connected=false);return;}if(rejectDirectOnce){rejectDirectOnce=false;throw new IllegalStateException("test write failure");}direct.add(command);}
 public void sendRaw(String command){commands.add(command);}
 public void sendCommand(String command,org.json.JSONObject params,ICoreServiceCallback callback){commands.add(command);requests.add(callback);parameters.add(params);}
 public void addListener(ICoreServiceListener listener){listeners.add(listener);}
 public void removeListener(ICoreServiceListener listener){listeners.remove(listener);}
}
