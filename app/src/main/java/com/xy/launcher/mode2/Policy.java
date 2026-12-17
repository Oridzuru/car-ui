package com.xy.launcher.mode2;
import java.util.*;
/** Android-independent rules shared by the injected desktop and APK compatibility hooks. */
public final class Policy {
 public static final float DEFAULT_RATIO=0.78f;
 /** 胎压异常阈值（kPa）：低于 210 或高于 280 触发高亮预警。 */
 public static boolean tyreAbnormal(int kpa){return kpa>0&&(kpa<210||kpa>280);}
 public static final String CLONE="com.autonavi.amapautoclone";
 public static final String LANE_GUIDE="com.autonavi.laneguide";
 /** 百度车机地图公版与比亚迪实车常见车机包名。 */
 public static final String BAIDU_AUTO="com.baidu.naviauto";
 public static final String BAIDU_MAP_AUTO="com.baidu.mapauto";
 /** 常见合规手机互联投屏宿主包名（CarLife+/亿连/车连易/Carlink/CarWith）。 */
 static final String[] PROJECTION_PACKAGES={
  "com.baidu.carlifevehicle",
  "net.easyconn",
  "cn.manstep.phonemirrorBox",
  "com.carbit.carlink",
  "com.ucar.connect",
  "com.byd.carlink"
 };
 private Policy(){}
 public static boolean modern(String mode){return "modern".equals(mode);}
 /** 判断是否为百度系地图（公版车机、实车车机或手机版）。 */
 public static boolean isBaiduMap(String pkg){return BAIDU_AUTO.equals(pkg)||BAIDU_MAP_AUTO.equals(pkg)||"com.baidu.BaiduMap".equals(pkg);}
 /** 判断是否为常见合规手机互联投屏宿主。 */
 public static boolean isProjection(String pkg){
  if(pkg==null)return false;
  for(String candidate:PROJECTION_PACKAGES)if(candidate.equals(pkg))return true;
  return false;
 }
 public static boolean isMap(String pkg){return LANE_GUIDE.equals(pkg)||CLONE.equals(pkg)||"com.autonavi.amapauto".equals(pkg)||"com.byd.automap".equals(pkg)||isBaiduMap(pkg)||"com.tencent.map.navicar".equals(pkg)||"com.tencent.map".equals(pkg)||isProjection(pkg);}
 public static String[][] extendOptions(String[][] original){
  List<String[]> options=new ArrayList<>();if(original!=null)Collections.addAll(options,original);
  boolean clone=false,lane=false;
  for(String[] option:options)if(option!=null&&option.length>0){clone|=CLONE.equals(option[0]);lane|=LANE_GUIDE.equals(option[0]);}
  if(!clone)options.add(new String[]{CLONE,"高德地图社区版（共存）"});
  if(!lane)options.add(0,new String[]{LANE_GUIDE,"高德车道导航（人工驾驶）"});
  return options.toArray(new String[0][]);
 }
 public static String destination(String pkg,String place){
  boolean home="home".equals(place),company="company".equals(place);
  if(!home&&!company)return null;
  if(CLONE.equals(pkg)||"com.autonavi.amapauto".equals(pkg))return "androidauto://navi2SpecialDest?sourceApplication=com.xy.launcher&dest="+(home?"home":"crop");
  if("com.byd.automap".equals(pkg))return home?"bydautomap://launch_go_home":"bydautomap://launch_go_company";
  if(isBaiduMap(pkg))return "baidumap://map/navi/common?addr="+(home?"home":"company")+"&coord_type=bd09ll&src=andr.companyName.appName";
  return null;
 }
 /** 人工驾驶车道导航 3.0.605.1 已核实的 MainActivity protocolCallProcess 参数。 */
 public static String savedProtocol(String pkg,String place){
  if(!LANE_GUIDE.equals(pkg))return null;
  return "home".equals(place)?"protocol_type_go_home":"company".equals(place)?"protocol_type_go_company":null;
 }
 public static float ratio(float value){return Float.isNaN(value)||Float.isInfinite(value)?DEFAULT_RATIO:Math.max(0.5f,Math.min(0.82f,value));}
 /** 仅接受内置缩放选项（100% / 85%）；异常或旧偏好值安全回退为 85%，新安装默认读取 100%。 */
 public static float mapScale(float value){return value==1f?1f:0.85f;}
 public static int displayDensity(int deviceDensity,float uiScale){return Math.round(Math.max(120,Math.min(240,deviceDensity))*mapScale(uiScale));}
 /** 高德车道导航专用缩放模式：默认按 1288×720dp 逻辑视口自动适配（设 160dpi 可读地板），避免设置五页及协议弹窗裁切。 */
 public static final String LANE_SCALE_AUTO="auto",LANE_SCALE_85="85",LANE_SCALE_100="100";
 public static String laneScaleMode(String value){return LANE_SCALE_85.equals(value)?LANE_SCALE_85:LANE_SCALE_100.equals(value)?LANE_SCALE_100:LANE_SCALE_AUTO;}
 public static int laneDisplayDensity(int deviceDensity,int widthPx,int heightPx,String mode){
  String normalized=laneScaleMode(mode);
  if(LANE_SCALE_85.equals(normalized))return displayDensity(deviceDensity,0.85f);
  if(LANE_SCALE_100.equals(normalized))return displayDensity(deviceDensity,1f);
  if(widthPx<=0||heightPx<=0)return displayDensity(deviceDensity,0.85f);
  int fit=Math.min((int)(widthPx*160L/1288),(int)(heightPx*160L/720));
  int limit=Math.min(Math.max(120,deviceDensity),240);
  return Math.min(limit,Math.max(160,fit));
 }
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
