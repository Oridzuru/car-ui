package com.xy.launcher.ipc;
public interface ICoreServiceListener {void onConnectionChanged(boolean connected);void onNotification(String event,org.json.JSONObject data);}
