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
  SessionState presentation=new SessionState();presentation.select("map");presentation.finish(presentation.begin(),true);int full=presentation.beginFullscreen();presentation.cancelPending();presentation.retry();check(presentation.current(full)&&presentation.begin()==-1,"layout/retry cannot steal a pending fullscreen");check(!presentation.fullscreenStalled(full),"unlaunched handoff is not stalled");check(presentation.finishFullscreen(full,true),"current handoff accepted");check(presentation.fullscreenStalled(full),"launched without onStop is stalled");check(!presentation.desktopReturned()&&presentation.begin()==-1,"resume without departure must not reembed");presentation.desktopStopped();check(!presentation.fullscreenStalled(full),"real onStop clears stalled state");check(presentation.desktopReturned()&&presentation.begin()>=0,"actual departure and return release external ownership");
  int stalled=presentation.beginFullscreen();check(presentation.finishFullscreen(stalled,true)&&presentation.fullscreenStalled(stalled),"stalled fullscreen detected");presentation.cancelFullscreen();check(!presentation.fullscreenStalled(stalled)&&!presentation.fullscreen()&&presentation.begin()>=0,"cancelFullscreen unlocks stalled card");
  int cancelled=presentation.beginFullscreen();presentation.desktopStopped();check(!presentation.current(cancelled)&&!presentation.fullscreen(),"leaving while handoff pending cancels it");
  int failed=presentation.beginFullscreen();check(presentation.finishFullscreen(failed,false)&&presentation.begin()>=0,"failed fullscreen restores embedding");
  System.out.println("PASS: independent launch tickets, reuse, retry, stale completion, destroy");
 }
}
