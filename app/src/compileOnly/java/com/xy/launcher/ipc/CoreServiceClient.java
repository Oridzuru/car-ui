package com.xy.launcher.ipc;
public class CoreServiceClient { public static CoreServiceClient getInstance(){throw new UnsupportedOperationException();} public void connect(){}
 public boolean isConnected(){throw new UnsupportedOperationException();} public void sendRawDirect(String command){throw new UnsupportedOperationException();}
 public void sendRaw(String command){throw new UnsupportedOperationException();} public void sendCommand(String command,org.json.JSONObject params,ICoreServiceCallback callback){throw new UnsupportedOperationException();} public void addListener(ICoreServiceListener listener){throw new UnsupportedOperationException();} public void removeListener(ICoreServiceListener listener){throw new UnsupportedOperationException();} }
