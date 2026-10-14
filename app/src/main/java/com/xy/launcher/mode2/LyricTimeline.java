package com.xy.launcher.mode2;

import java.util.*;
import java.util.regex.*;

/** Bounded, offline LRC timeline. QQ car 3.16 emits SimpleDateFormat("mm:ss.SS"):
 * fractional digits are raw milliseconds (".05" = 5 ms), not LRC centiseconds. */
final class LyricTimeline {
 private static final Pattern TIME=Pattern.compile("\\[(\\d{1,3}):([0-5]\\d)(?:\\.(\\d{1,3}))?\\]");
 private static final Pattern OFFSET=Pattern.compile("(?i)\\[offset:([+-]?\\d{1,7})\\]");
 private final long[] times;private final String[] lines;
 private LyricTimeline(TreeMap<Long,String> entries){times=new long[entries.size()];lines=new String[entries.size()];int i=0;for(Map.Entry<Long,String> e:entries.entrySet()){times[i]=e.getKey();lines[i++]=e.getValue();}}
 static LyricTimeline parse(String raw,boolean qqMilliseconds){
  TreeMap<Long,String> entries=new TreeMap<>();
  if(raw==null||raw.length()>131072)return new LyricTimeline(entries);
  long offset=0;Matcher adjust=OFFSET.matcher(raw);if(adjust.find())offset=Math.max(-600000,Math.min(600000,Long.parseLong(adjust.group(1))));
  int count=0;for(String line:raw.split("\\r?\\n")){
   if(++count>2000)break;if(line.length()>2048)continue;
   Matcher match=TIME.matcher(line);List<Long> stamps=new ArrayList<>();int end=0;
   while(match.find()&&stamps.size()<32){long fraction=match.group(3)==null?0:Long.parseLong(match.group(3));if(!qqMilliseconds&&match.group(3)!=null){if(match.group(3).length()==1)fraction*=100;else if(match.group(3).length()==2)fraction*=10;}
    stamps.add(Long.parseLong(match.group(1))*60000+Long.parseLong(match.group(2))*1000+fraction-offset);end=match.end();}
   if(stamps.isEmpty())continue;String text=line.substring(end).trim();if(text.length()>400)text=text.substring(0,400);
   for(long stamp:stamps){String prior=entries.get(stamp);String value=prior==null||prior.equals(text)||prior.isEmpty()?text:text.isEmpty()?prior:prior+" / "+text;entries.put(stamp,value.length()>400?value.substring(0,400):value);}
  }
  return new LyricTimeline(entries);
 }
 boolean available(){return times.length>0;}
 int indexAt(long position){if(position<0||times.length==0)return -1;int low=0,high=times.length;while(low<high){int mid=(low+high)>>>1;if(times[mid]<=position)low=mid+1;else high=mid;}return low-1;}
 String at(int index){return index<0||index>=lines.length?"":lines[index];}
 String lineAt(long position){return at(indexAt(position));}
}
