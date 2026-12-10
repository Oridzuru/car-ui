package com.xy.launcher.mode2;
/** Launch tickets and presentation ownership. Fullscreen survives ordinary layout refreshes. */
public final class SessionState {
 private String target;private int generation;private boolean pending,started,closed,fullscreen,launched,away;
 public synchronized void select(String next){if(closed)return;if(!java.util.Objects.equals(target,next)){target=next;generation++;pending=false;started=false;fullscreen=launched=away=false;}}
 public synchronized int begin(){if(closed||fullscreen||target==null||target.isEmpty()||pending||started)return -1;pending=true;return ++generation;}
 public synchronized boolean finish(int ticket,boolean ok){if(closed||ticket!=generation||!pending)return false;pending=false;started=ok;return true;}
 public synchronized boolean current(int ticket){return !closed&&ticket==generation;}
 public synchronized int token(){return generation;}
 public synchronized boolean started(){return !closed&&started;}
 public synchronized boolean fullscreen(){return !closed&&fullscreen;}
 public synchronized int beginFullscreen(){if(closed)return -1;generation++;pending=started=false;fullscreen=true;launched=away=false;return generation;}
 public synchronized boolean finishFullscreen(int ticket,boolean ok){if(!current(ticket)||!fullscreen)return false;launched=ok;if(!ok){fullscreen=away=false;generation++;}return true;}
 /** 判断全屏启动已返回但宿主迟迟未收到 onStop() 的滞留态，供超时自愈使用。 */
 public synchronized boolean fullscreenStalled(int ticket){return !closed&&ticket==generation&&fullscreen&&launched&&!away;}
 public synchronized void desktopStopped(){if(closed)return;if(fullscreen&&launched){away=true;return;}fullscreen=launched=away=false;generation++;pending=false;}
 public synchronized boolean desktopReturned(){if(closed||!fullscreen||!launched||!away)return false;fullscreen=launched=away=false;generation++;pending=started=false;return true;}
 public synchronized void cancelFullscreen(){if(closed||!fullscreen)return;fullscreen=launched=away=false;pending=started=false;generation++;}
 public synchronized void cancelPending(){if(closed||fullscreen)return;generation++;pending=false;}
 public synchronized void retry(){if(closed||fullscreen)return;generation++;pending=false;started=false;}
 public synchronized void close(){closed=true;generation++;pending=started=fullscreen=launched=away=false;}
}
