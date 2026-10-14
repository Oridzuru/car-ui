package com.xy.launcher.mode2;
public class SessionStateTest {
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[]a){
  SessionState state=new SessionState();state.select("map");int first=state.begin();
  check(first>=0&&state.begin()==-1,"concurrent launch suppressed");
  check(state.finish(first,true)&&state.begin()==-1,"surface reattach must not relaunch navigation");
  state.select("map");check(state.begin()==-1,"same target preserves started task");
  state.retry();int retry=state.begin();check(retry>first,"explicit retry gets fresh ticket");
  state.select("music");check(!state.finish(retry,true),"old app completion cannot clear new app state");
  int music=state.begin();check(state.finish(music,false),"failure accepted for current target");
  check(state.begin()>=0,"failed launch can retry");state.close();check(state.begin()==-1,"destroy prevents late launch");
  System.out.println("PASS: independent launch tickets, reuse, retry, stale completion, destroy");
 }
}
