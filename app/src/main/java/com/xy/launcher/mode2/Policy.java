package com.xy.launcher.mode2;
import java.util.*;
/** Android-independent rules shared by the injected desktop and APK compatibility hooks. */
public final class Policy {
 public static final String CLONE="com.autonavi.amapautoclone";
 private Policy(){}
 public static boolean modern(String mode){return "modern".equals(mode);}
 public static boolean isMap(String pkg){return CLONE.equals(pkg)||"com.autonavi.amapauto".equals(pkg)||"com.byd.automap".equals(pkg)||"com.baidu.naviauto".equals(pkg)||"com.baidu.BaiduMap".equals(pkg)||"com.tencent.map.navicar".equals(pkg)||"com.tencent.map".equals(pkg);}
 public static String[][] extendOptions(String[][] original){
  List<String[]> options=new ArrayList<>();if(original!=null)Collections.addAll(options,original);
  for(String[] option:options)if(option!=null&&option.length>0&&CLONE.equals(option[0]))return options.toArray(new String[0][]);
  options.add(new String[]{CLONE,"高德地图社区版（共存）"});return options.toArray(new String[0][]);
 }
 public static String destination(String pkg,String place){
  if(!CLONE.equals(pkg)&&!"com.autonavi.amapauto".equals(pkg))return null;
  String dest="home".equals(place)?"home":"company".equals(place)?"crop":null;
  return dest==null?null:"androidauto://navi2SpecialDest?sourceApplication=com.xy.launcher&dest="+dest;
 }
 public static float ratio(float value){return Float.isNaN(value)||Float.isInfinite(value)?0.7f:Math.max(0.5f,Math.min(0.8f,value));}
 /** Only offered UI scales are accepted; corrupt/old preferences fall back to the new map default. */
 public static float mapScale(float value){return value==1f?1f:0.85f;}
 public static int displayDensity(int deviceDensity,float uiScale){return Math.round(Math.max(120,Math.min(240,deviceDensity))*mapScale(uiScale));}
 public static float coordinate(float value,int source,int target){return source<=0||target<=0?0:Math.max(0,Math.min(target-1,value*target/source));}
 public static String quote(String value){return "'"+value.replace("'","'\\''")+"'";}
 public static final class Shuffle{
  private final Random random;private List<String> signature=new ArrayList<>(),bag=new ArrayList<>();
  public Shuffle(Random random){this.random=random;}
  public String next(List<String> entries,String last){
   if(entries.isEmpty()){signature.clear();bag.clear();return null;}
   if(!signature.equals(entries)){signature=new ArrayList<>(entries);bag.clear();}
   if(bag.isEmpty()){bag=new ArrayList<>(entries);Collections.shuffle(bag,random);}
   if(bag.size()>1&&Objects.equals(bag.get(0),last))Collections.swap(bag,0,1);
   // A changed directory can leave only the last image in the old cycle.
   if(entries.size()>1&&bag.size()==1&&Objects.equals(bag.get(0),last)){
    bag=new ArrayList<>(entries);Collections.shuffle(bag,random);
    if(Objects.equals(bag.get(0),last))Collections.swap(bag,0,1);
   }
   return bag.remove(0);
  }
 }
 public static final class ReturnGate{
  private boolean left;private long last=Long.MIN_VALUE;
  public void stop(boolean interactive,boolean configuration){left=interactive&&!configuration;}
  public boolean resume(long now){boolean was=left;left=false;if(!was||(last!=Long.MIN_VALUE&&now-last<400))return false;last=now;return true;}
 }
}
