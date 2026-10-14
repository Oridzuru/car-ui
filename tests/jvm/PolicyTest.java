package com.xy.launcher.mode2;
import java.util.*;
public class PolicyTest {
 static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
 public static void main(String[]args){
  check(!Policy.modern(null)&&!Policy.modern("bogus")&&!Policy.modern("classic"),"missing/invalid mode must preserve classic");
  check(Policy.modern("modern"),"explicit modern selection");
  check(Policy.isMap("com.autonavi.amapautoclone")&&Policy.isMap("com.byd.automap")&&!Policy.isMap("com.music.player"),"map task preservation");
  String[][] options=Policy.extendOptions(new String[][]{{"com.byd.automap","BYD"},{"com.autonavi.amapautoclone","Existing"}});
  check(options.length==2&&options[1][1].equals("Existing"),"registry duplicate must preserve original");
  check(Policy.extendOptions(new String[][]{{"com.byd.automap","BYD"}}).length==2,"clone offered in old selector");
  check("androidauto://navi2SpecialDest?sourceApplication=com.xy.launcher&dest=crop".equals(Policy.destination("com.autonavi.amapautoclone","company")),"company protocol");
  check(Policy.destination("com.autonavi.amapautoclone","unknown")==null&&Policy.destination("com.other","home")==null,"unsupported URI rejected");
  Policy.Shuffle shuffle=new Policy.Shuffle(new Random(7));
  List<String> pictures=Arrays.asList("a","b","c","d");String last=null;Set<String> cycle=new HashSet<>();
  for(int n=0;n<400;n++){String next=shuffle.next(pictures,last);check(!next.equals(last),"no adjacent repeat");if(n<4)cycle.add(next);last=next;}
  check(cycle.size()==4,"visit all images before repeat");
  check(shuffle.next(Collections.<String>emptyList(),last)==null,"empty wallpaper fallback");
  check("only".equals(shuffle.next(Arrays.asList("only"),"only")),"single wallpaper safe");
  check("changed".equals(shuffle.next(Arrays.asList("changed"),last)),"directory change resets queue");
  Policy.ReturnGate gate=new Policy.ReturnGate();
  check(!gate.resume(1000),"cold resume is not return");
  gate.stop(false,true);check(!gate.resume(1200),"configuration does not randomize");
  gate.stop(false,false);check(!gate.resume(1500),"screen sleep does not randomize");
  gate.stop(true,false);check(gate.resume(2000)&&!gate.resume(2100),"real return once");
  gate.stop(true,false);check(!gate.resume(2200),"duplicate return debounced");
  check(Policy.ratio(Float.NaN)==0.7f&&Policy.ratio(0.2f)==0.5f&&Policy.ratio(0.9f)==0.8f,"persisted ratio bounds");
  check(Policy.displayDensity(240,.85f)==204&&Policy.displayDensity(240,1f)==240&&Policy.displayDensity(160,.85f)==136&&Policy.displayDensity(320,.85f)==204,"embedded density scales dp without changing pixel viewport");
  check(Policy.mapScale(Float.NaN)==.85f&&Policy.mapScale(Float.POSITIVE_INFINITY)==.85f&&Policy.mapScale(-1)==.85f&&Policy.mapScale(.85f)==.85f&&Policy.mapScale(1)==1,"invalid map scale preferences safely fall back to85");
  check(Policy.coordinate(100,200,1000)==500&&Policy.coordinate(-3,200,1000)==0&&Policy.coordinate(300,200,1000)==999,"scaled bounded coordinates");
  check(Policy.coordinate(12,0,0)==0,"zero-size surface safe");
  check("'a'\\''b'".equals(Policy.quote("a'b")),"ADB shell quote exact");
  System.out.println("PASS: mode defaults, map registry/navigation, 400 wallpaper transitions, lifecycle gating, ratio/touch bounds, shell quoting");
 }
}
