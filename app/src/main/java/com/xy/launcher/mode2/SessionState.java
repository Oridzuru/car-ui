package com.xy.launcher.mode2;
/** A launch ticket belongs to exactly one selected app and one live host. */
public final class SessionState {
 private String target;private int generation;private boolean pending,started,closed;
 public synchronized void select(String next){if(closed)return;if(!java.util.Objects.equals(target,next)){target=next;generation++;pending=false;started=false;}}
 public synchronized int begin(){if(closed||target==null||target.isEmpty()||pending||started)return -1;pending=true;return ++generation;}
 public synchronized boolean finish(int ticket,boolean ok){if(closed||ticket!=generation||!pending)return false;pending=false;started=ok;return true;}
 public synchronized boolean current(int ticket){return !closed&&ticket==generation;}
 public synchronized int token(){return generation;}
 public synchronized boolean started(){return !closed&&started;}
 public synchronized void cancelPending(){if(closed)return;generation++;pending=false;}
 public synchronized void retry(){if(closed)return;generation++;pending=false;started=false;}
 public synchronized void close(){closed=true;generation++;pending=false;started=false;}
}
