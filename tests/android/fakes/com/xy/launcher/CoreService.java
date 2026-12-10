package com.xy.launcher;
/** 原版特权任务聚焦边界的测试替身。 */
public final class CoreService {
 public static int display=-1,calls;
 public static boolean lastRefresh;
 public static boolean Ν(int target,boolean refresh){display=target;lastRefresh=refresh;calls++;return true;}
}
