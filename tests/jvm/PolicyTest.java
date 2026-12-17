package com.xy.launcher.mode2;
import java.util.*;
public class PolicyTest {
 static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
 public static void main(String[]args){
  check(!Policy.modern(null)&&!Policy.modern("bogus")&&!Policy.modern("classic"),"missing/invalid mode must preserve classic");
  check(Policy.modern("modern"),"explicit modern selection");
  check(Policy.isMap("com.autonavi.amapautoclone")&&Policy.isMap("com.byd.automap")&&!Policy.isMap("com.music.player"),"map task preservation");
  String[][] options=Policy.extendOptions(new String[][]{{"com.byd.automap","BYD"},{"com.autonavi.amapautoclone","Existing"}});
  check(options.length==3&&Arrays.stream(options).anyMatch(v->v[0].equals("com.autonavi.amapautoclone")&&v[1].equals("Existing")),"registry duplicate must preserve original");
  check(Policy.extendOptions(new String[][]{{"com.byd.automap","BYD"}}).length==3,"both coexisting maps offered in old selector");
  check(Policy.isMap("com.autonavi.laneguide"),"lane navigation must retain its embedded task in classic desktop");
  String[][] laneOptions=Policy.extendOptions(new String[][]{{"com.autonavi.laneguide","Saved name"},{"com.byd.automap","BYD"}});
  check(Arrays.stream(laneOptions).filter(v->v[0].equals("com.autonavi.laneguide")).count()==1&&laneOptions[0][1].equals("Saved name"),"lane navigation selector entry is not duplicated or renamed");
  check("androidauto://navi2SpecialDest?sourceApplication=com.xy.launcher&dest=crop".equals(Policy.destination("com.autonavi.amapautoclone","company")),"company protocol");
  check("bydautomap://launch_go_home".equals(Policy.destination("com.byd.automap","home"))&&"bydautomap://launch_go_company".equals(Policy.destination("com.byd.automap","company")),"byd map saved destinations");
  check("baidumap://map/navi/common?addr=home&coord_type=bd09ll&src=andr.companyName.appName".equals(Policy.destination("com.baidu.naviauto","home"))&&"baidumap://map/navi/common?addr=company&coord_type=bd09ll&src=andr.companyName.appName".equals(Policy.destination("com.baidu.BaiduMap","company")),"baidu map saved destinations");
  check(Policy.destination("com.autonavi.amapautoclone","unknown")==null&&Policy.destination("com.other","home")==null,"unsupported URI rejected");
  check(Policy.destination("com.autonavi.laneguide","home")==null&&Policy.savedProtocol("com.autonavi.laneguide","unknown")==null&&Policy.savedProtocol("com.autonavi.amapautoclone","home")==null,"lane MainActivity protocol cannot leak into other packages or guess a saved-place URI");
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
  check(Policy.ratio(Float.NaN)==Policy.DEFAULT_RATIO&&Policy.DEFAULT_RATIO==0.78f&&Policy.ratio(0.2f)==0.5f&&Policy.ratio(0.9f)==0.82f,"persisted ratio bounds");
  check(!Policy.tyreAbnormal(0)&&!Policy.tyreAbnormal(-1)&&!Policy.tyreAbnormal(210)&&!Policy.tyreAbnormal(245)&&!Policy.tyreAbnormal(280),"normal or empty tyre pressure");
  check(Policy.tyreAbnormal(209)&&Policy.tyreAbnormal(180)&&Policy.tyreAbnormal(281)&&Policy.tyreAbnormal(310),"abnormal tyre warning bounds");
  check(Policy.displayDensity(240,.85f)==204&&Policy.displayDensity(240,1f)==240&&Policy.displayDensity(160,.85f)==136&&Policy.displayDensity(320,.85f)==204,"embedded density scales dp without changing pixel viewport");
  check(Policy.mapScale(Float.NaN)==.85f&&Policy.mapScale(Float.POSITIVE_INFINITY)==.85f&&Policy.mapScale(-1)==.85f&&Policy.mapScale(.85f)==.85f&&Policy.mapScale(1)==1,"invalid map scale preferences safely fall back to85");
  check(Policy.LANE_SCALE_AUTO.equals(Policy.laneScaleMode(null))&&Policy.LANE_SCALE_AUTO.equals(Policy.laneScaleMode("bogus"))&&Policy.LANE_SCALE_85.equals(Policy.laneScaleMode("85"))&&Policy.LANE_SCALE_100.equals(Policy.laneScaleMode("100")),"lane scale mode defaults safely to auto");
  check(Policy.laneDisplayDensity(240,1537,813,Policy.LANE_SCALE_AUTO)==180&&Policy.laneDisplayDensity(240,1462,813,Policy.LANE_SCALE_AUTO)==180&&Policy.laneDisplayDensity(240,1350,813,Policy.LANE_SCALE_AUTO)==167&&Policy.laneDisplayDensity(240,1125,813,Policy.LANE_SCALE_AUTO)==160&&Policy.laneDisplayDensity(240,937,813,Policy.LANE_SCALE_AUTO)==160,"lane auto density fits 1288x720dp with 160dpi readability floor");
  check(Policy.laneDisplayDensity(240,1462,813,Policy.LANE_SCALE_85)==204&&Policy.laneDisplayDensity(240,1462,813,Policy.LANE_SCALE_100)==240&&Policy.laneDisplayDensity(240,0,813,Policy.LANE_SCALE_AUTO)==204&&Policy.laneDisplayDensity(120,1462,813,Policy.LANE_SCALE_AUTO)==120,"lane manual override and bounds respected");
  check(Policy.coordinate(100,200,1000)==500&&Policy.coordinate(-3,200,1000)==0&&Policy.coordinate(300,200,1000)==999,"scaled bounded coordinates");
  check(Policy.coordinate(12,0,0)==0,"zero-size surface safe");
  check("'a'\\''b'".equals(Policy.quote("a'b")),"ADB shell quote exact");
  System.out.println("PASS: mode defaults, map registry/navigation, 400 wallpaper transitions, lifecycle gating, ratio/touch bounds, shell quoting");
 }
}
