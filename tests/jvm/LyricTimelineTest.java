package com.xy.launcher.mode2;
public final class LyricTimelineTest {
 private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
 public static void main(String[] args){
  LyricTimeline qq=LyricTimeline.parse("[00:00.05]A\r\n[00:01.50]B\r\n[00:02.500]C",true);
  check(qq.lineAt(4).isEmpty()&&qq.lineAt(5).equals("A")&&qq.lineAt(1049).equals("A")&&qq.lineAt(1050).equals("B")&&qq.lineAt(2500).equals("C"),"QQ Java raw milliseconds");
  LyricTimeline standard=LyricTimeline.parse("[00:00.05]A\n[00:01.5]B",false);check(standard.lineAt(49).isEmpty()&&standard.lineAt(50).equals("A")&&standard.lineAt(1500).equals("B"),"standard fractional seconds");
  LyricTimeline mixed=LyricTimeline.parse("[offset:+100]\n[00:03.00]C\n[00:01.00][00:02.00]A\n[00:01.00]译文\n[00:04.00]\n[99:99.99]bad\n[ar:artist]",false);
  check(mixed.lineAt(899).isEmpty()&&mixed.lineAt(900).equals("A / 译文")&&mixed.lineAt(1900).equals("A")&&mixed.lineAt(2900).equals("C")&&mixed.lineAt(3900).isEmpty(),"sorting, offset, repeated stamps, translation and empty instrumental lines");
  check(!LyricTimeline.parse(null,true).available()&&!LyricTimeline.parse("not timed lyrics",true).available()&&!LyricTimeline.parse(new String(new char[131073]),true).available(),"unknown and oversized payloads do not display stale lyrics");
  check(qq.indexAt(4)==-1&&qq.at(-1).isEmpty()&&qq.at(0).equals("A")&&qq.at(3).isEmpty()&&qq.indexAt(1050)==1,"context boundaries and exact transition");
  System.out.println("PASS: QQ/LRC time formats, offsets, sorting, repeats, translations, empty/invalid/oversized payloads");
 }
}
