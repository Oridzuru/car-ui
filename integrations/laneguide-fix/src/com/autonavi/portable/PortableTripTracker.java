package com.autonavi.portable;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.WeakHashMap;

/**
 * 巡航（非导航态）自动行程记录与原生行程链路安全辅助模块。
 * <p>
 * 复用高德原生 UserTrackService (BehaviorDataType=403) 轨迹采集、距离积分与账号同步链路，
 * 通过 "_1_cruise" 后缀与正式引导导航隔离；不向 0x193 写未完成空壳，并在有效结算（>=1000m）后
 * 先同步持久化基础里程快照再异步补全逆地理地名，同时支持快速关机/断电后开机安全补偿结算。
 */
public final class PortableTripTracker {
    private static final String TAG = "PortableTrip";

    public static final String CRUISE_FILE_SUFFIX = "_1_cruise";
    private static final String KEY_PENDING_CRUISE_FILE = "portable_pending_cruise_file";
    private static final String UNKNOWN_LOCATION_TEXT = "\u672a\u77e5\u540d\u79f0\u4f4d\u7f6e";

    public static final int ACTION_NONE = 0;
    public static final int ACTION_START = 1;
    public static final int ACTION_CLOSE = 2;

    /** 待处理巡航文件模式：区分离线冷启动恢复（obtainGpsTrackDepInfo）与正常关闭（closeGpsTrack）。 */
    public static final int PENDING_MODE_NONE = 0;
    public static final int PENDING_MODE_CLOSE = 1;
    public static final int PENDING_MODE_RECOVER = 2;

    /** 触发巡航轨迹记录的车速阈值（km/h），过滤原地漂移同时覆盖低速行驶。 */
    public static final float START_SPEED_KMH = 5.0f;
    /** 判定车辆静止的车速阈值（km/h）。 */
    public static final float STOP_SPEED_KMH = 1.5f;
    /** 挂 P 挡驻车判定的车速阈值（km/h）。 */
    public static final float PARK_SPEED_KMH = 1.0f;
    /** 合理车速上限（km/h），过滤异常跳变/无穷大速度。 */
    public static final float MAX_VALID_SPEED_KMH = 350.0f;
    /** 连续有效起速样本确认次数，过滤单帧定位速度毛刺。 */
    public static final int START_CONFIRM_SAMPLES = 2;
    /** 无 P 挡信号时，连续静止/丢星或休眠断流达到 3 分钟自动结算，避免红绿灯切碎与跨天合并。 */
    public static final long STOP_SETTLE_MS = 180_000L;
    /** 比亚迪 P 挡（GEARBOX_AUTO_MODE_P = 1）下静止 5 秒快捷结算，兼顾泊车后迅速熄火场景。 */
    public static final long PARK_SETTLE_MS = 5_000L;
    /** 挡位 Binder 查询节流缓存窗口（ms）。 */
    private static final long GEAR_CACHE_MS = 1_000L;
    /** 底层关闭/恢复失败后的退避重试间隔（ms）。 */
    public static final long CLOSE_RETRY_BACKOFF_MS = 5_000L;
    /** 冷启动离线恢复连续失败上限（防止断电损坏轨迹文件永久阻塞后续所有巡航）。 */
    public static final int MAX_RECOVER_ATTEMPTS = 5;
    /** 底层 UserTrackService 尚未初始化完成时的标准错误码（不应计作损坏文件失败）。 */
    public static final int RESULT_SERVICE_NOT_READY = Integer.MIN_VALUE;
    private static final int GEAR_AUTO_MODE_P = 1;
    private static final int BEHAVIOR_TYPE_TRIP = 0x193;

    private static final Object DEFAULT_NAVI_OWNER = new Object();
    private static final StateMachine STATE = new StateMachine();
    /** 巡航单文件结算写删互斥锁（严格位于 TRACK_LOCK 外层；所有原生关闭/恢复均在 TRACK_LOCK 锁外调用，杜绝同步重入反转）。 */
    private static final Object CRUISE_SETTLE_LOCK = new Object();
    private static final int MAX_SETTLE_HISTORY = 32;
    /** 近期已成功落库基础快照的巡航文件集合（受 CRUISE_SETTLE_LOCK 保护，允许逆地理异步补全真实地名）。 */
    private static final LinkedHashSet<String> SAVED_CRUISE_FILES = new LinkedHashSet<String>();
    /** 近期已被拒绝清理的巡航文件集合（受 CRUISE_SETTLE_LOCK 保护，阻止逆地理异步尾巴复活无轨迹僵尸记录）。 */
    private static final LinkedHashSet<String> REJECTED_CRUISE_FILES = new LinkedHashSet<String>();
    private static final Object TRACK_LOCK = new Object();
    private static final Object REFLECT_LOCK = new Object();
    private static final Object TRIP_LIST_LOAD_LOCK = new Object();
    private static final Object TRIP_LIST_PUB_LOCK = new Object();
    private static long tripListSeq;
    private static final WeakHashMap<Object, Long> LAST_PUBLISHED_TRIP_GEN = new WeakHashMap<Object, Long>();

    // 开关与持久化 SP 缓存：避免热路径反复构造 MapSharePreference 触发 SharedPreferences.edit()
    private static Object cachedSp;
    private static SharedPreferences cachedRawPrefs;
    private static Object spKeyIsTripTrack;
    private static Method spGetBool;
    private static boolean lastKnownTripEnabled = true;
    private static boolean startupRecoveryChecked;

    // 车身挡位反射与节流缓存
    private static boolean hubInited;
    private static Method hubGetInstance;
    private static Method hubGetGearbox;
    private static Method gearboxIsReady;
    private static Method gearboxGetMode;
    private static long lastGearReadElapsedMs = -1L;
    private static boolean lastKnownParkGear;

    // LocInfo 反射字段缓存，消除定位热路径高频 Class.getField 扫描
    private static Class<?> cachedLocInfoClass;
    private static Field fLocIsSimulate;
    private static Field fLocIsUse;
    private static Field fLocSpeed;
    private static Field fLocPosAcc;
    private static Field fLocAlt;
    private static Field fLocMatchInfo;
    private static Field fLocMatchRoadPos;
    private static Field fLocMatchRoadCourse;
    private static Field fLocGpsPos;
    private static Field fLocGpsCourse;
    private static Field fLocGpsDatetime;

    private static Class<?> cachedMatchClass;
    private static Field fMatchStPos;
    private static Field fMatchCourse;

    private static Class<?> cachedCoordClass;
    private static Field fCoordLon;
    private static Field fCoordLat;

    private static Method kc0ToMillis;
    private static boolean kc0Inited;

    private static Object cachedGpsGetterProxy;

    private PortableTripTracker() {
    }

    /** 采样动作决策，供纯 JVM 单元测试与运行时桥接共用。 */
    public static final class Decision {
        public final int action;
        public final String fileName;

        public Decision(int action, String fileName) {
            this.action = action;
            this.fileName = fileName;
        }
    }

    /** 待重试操作描述，精确区分关闭、离线恢复与超时放弃。 */
    public static final class PendingAction {
        public final int mode;
        public final String fileName;
        public final boolean abandoned;

        public PendingAction(int mode, String fileName, boolean abandoned) {
            this.mode = mode;
            this.fileName = fileName;
            this.abandoned = abandoned;
        }
    }

    /** 携带对齐 ID 数组与单调代次的行程列表快照（继承 ArrayList 兼容原 RxJava List 签名）。 */
    public static final class TripListSnapshot extends ArrayList<Object> {
        public final int[] ids;
        public final long generation;

        public TripListSnapshot(int[] ids, long generation) {
            this.ids = ids != null ? ids : new int[0];
            this.generation = generation;
        }
    }

    /** 未完成轨迹记录读取回调，供生产解析与纯 JVM 单测共用同一套倒序筛选与容错逻辑。 */
    public interface TrackNameResolver {
        String resolveTrackNameAt(int index) throws Throwable;
    }

    /** 行程列表条目解析回调，供生产列表加载与纯 JVM 单测共用同一套容错与 ID 紧凑对齐逻辑。 */
    public interface TripBeanLoader {
        Object loadTripBeanById(int id) throws Throwable;
    }

    /** 导航轨迹关闭回调，返回 true 表示已成功向底层提交关闭，供生产与纯 JVM 单测共用。 */
    public interface NaviTrackCloser {
        boolean closeTrack(Object context, String fileName, Object toPoi) throws Throwable;
    }

    /** 基础行程快照落库回调，返回 true 表示 setBehaviorData 返回 0。 */
    public interface SnapshotPersister {
        boolean persist(String fileName, Object tripBean) throws Throwable;
    }

    /** 拒绝轨迹（status=-1/短距/空点）清理回调，返回 true 表示服务可用且清理生效。 */
    public interface TrackCleaner {
        boolean cleanup(String fileName);
    }

    /** 最终逆地理写库回调，返回原生 setBehaviorData 结果码（0 表示成功）。 */
    public interface FinalTripCommitter {
        int commit(String fileName, String json) throws Throwable;
    }

    /** 锁外原生关闭/恢复派发凭证，由 TRACK_LOCK 内登记后交由锁外执行，物理消除同步重入死锁。 */
    static final class NativeDispatch {
        final int mode;
        final String fileName;
        final long reqId;
        final long elapsedMs;

        NativeDispatch(int mode, String fileName, long reqId, long elapsedMs) {
            this.mode = mode;
            this.fileName = fileName;
            this.reqId = reqId;
            this.elapsedMs = elapsedMs;
        }
    }

    /** 锁外原生关闭/恢复执行回调，供生产与双线程同步重入无死锁测试共用。 */
    interface PendingDispatchInvoker {
        int invoke(int mode, String fileName) throws Throwable;
    }

    /** 定位样本驱动巡航启停的内部回调，供生产 onLocInfo 与纯 JVM 真阳性回归测试共用。 */
    interface CruiseSampleActions {
        boolean startCruise(String fileName);
        void savePersistedFile(String fileName);
        void unregisterGetter();
        NativeDispatch prepareClose(String fileName, long elapsedMs);
    }

    /** SP 对象供应回调，供生产与缓存恢复测试共用同一初始化链。 */
    interface SharePrefSupplier {
        Object createSp() throws Exception;
    }

    /** 不可变 GpsTrackPoint 反射绑定：全部 final 字段保证 ARM64 下严格 JMM 安全发布。 */
    private static final class PointBinding {
        final Constructor<?> ctor;
        final Field fLon;
        final Field fLat;
        final Field fAlt;
        final Field fAcc;
        final Field fSpeed;
        final Field fCourse;
        final Field fTickTime;
        final Field fSectionId;

        PointBinding(Class<?> pointCls) throws Exception {
            this.ctor = pointCls.getDeclaredConstructor();
            this.fLon = pointCls.getField("f64Longitude");
            this.fLat = pointCls.getField("f64Latitude");
            this.fAlt = pointCls.getField("f64Altitude");
            this.fAcc = pointCls.getField("f32Accuracy");
            this.fSpeed = pointCls.getField("f32Speed");
            this.fCourse = pointCls.getField("f32Course");
            this.fTickTime = pointCls.getField("n64TickTime");
            this.fSectionId = pointCls.getField("nSectionId");
        }
    }

    /** 巡航轨迹状态机，不依赖 Android/高德运行时类，便于纯 JVM 单元测试。 */
    public static final class StateMachine {
        private Object activeNaviOwner;
        private Object lastNaviOwner;
        private boolean naviSwitchDisabled;
        private String activeCruiseFile;
        private String pendingCloseFile;
        private int pendingMode = PENDING_MODE_NONE;
        private int recoverAttempts;
        private long pendingRequestId;
        private long lastAbandonedRequestId;
        private boolean pendingRequestInFlight;
        private boolean pendingRequestFailedCounted;
        private long nextCloseRetryElapsedMs = -1L;
        private int startCandidateCount;
        private long stillSinceMs = -1L;
        private long parkSinceMs = -1L;
        private long lastSampleElapsedMs = -1L;
        private long lastSampleWallMs = -1L;

        private double lon;
        private double lat;
        private double alt;
        private float course;
        private float speedKmh;
        private float accuracy;
        private long tickTimeMs;

        synchronized void resetForTest() {
            activeNaviOwner = null;
            lastNaviOwner = null;
            naviSwitchDisabled = false;
            activeCruiseFile = null;
            pendingCloseFile = null;
            pendingMode = PENDING_MODE_NONE;
            recoverAttempts = 0;
            pendingRequestId = 0L;
            lastAbandonedRequestId = 0L;
            pendingRequestInFlight = false;
            pendingRequestFailedCounted = false;
            nextCloseRetryElapsedMs = -1L;
            startCandidateCount = 0;
            stillSinceMs = -1L;
            parkSinceMs = -1L;
            lastSampleElapsedMs = -1L;
            lastSampleWallMs = -1L;
            lon = 0.0;
            lat = 0.0;
            alt = 0.0;
            course = 0.0f;
            speedKmh = 0.0f;
            accuracy = 0.0f;
            tickTimeMs = 0L;
        }

        public synchronized Decision onSample(
                boolean locValid,
                double lon,
                double lat,
                double alt,
                float course,
                float speedKmh,
                float accuracy,
                long tickTimeMs,
                long elapsedMs,
                long wallMs,
                boolean tripEnabled,
                boolean isParkGear) {
            boolean validCoord = locValid && isValidCoord(lon, lat);
            boolean validSpeed = locValid && isValidSpeed(speedKmh);

            if (activeNaviOwner != null) {
                startCandidateCount = 0;
                return new Decision(ACTION_NONE, null);
            }
            // 先于采样覆写检测长休眠/断流间隔：保证关闭旧轨迹期间读取到的仍是休眠前最后有效点
            if (activeCruiseFile != null && isLongGap(elapsedMs, wallMs)) {
                return closeLocked();
            }
            // 存在未确认关闭或恢复中的旧巡航文件时，同样禁止覆写采样字段，全程冻结旧末点
            if (activeCruiseFile == null && pendingCloseFile != null) {
                startCandidateCount = 0;
                return new Decision(ACTION_NONE, null);
            }
            if (validCoord) {
                this.lon = lon;
                this.lat = lat;
                this.alt = Double.isNaN(alt) || Double.isInfinite(alt) ? 0.0 : alt;
                this.course = Float.isNaN(course) || Float.isInfinite(course) ? 0.0f : course;
                this.speedKmh = validSpeed ? speedKmh : 0.0f;
                this.accuracy = Float.isNaN(accuracy) || Float.isInfinite(accuracy) ? 0.0f : accuracy;
                this.tickTimeMs = tickTimeMs > 0L ? tickTimeMs : wallMs;
            }
            if (activeCruiseFile != null) {
                lastSampleElapsedMs = elapsedMs;
                lastSampleWallMs = wallMs;
                if (!tripEnabled) {
                    return closeLocked();
                }
                if (validSpeed && speedKmh >= STOP_SPEED_KMH && !isParkGear) {
                    stillSinceMs = -1L;
                    parkSinceMs = -1L;
                    return new Decision(ACTION_NONE, null);
                }
                if (isParkGear && (!validSpeed || speedKmh < PARK_SPEED_KMH)) {
                    if (parkSinceMs < 0L) {
                        parkSinceMs = elapsedMs;
                    } else if (elapsedMs - parkSinceMs >= PARK_SETTLE_MS) {
                        return closeLocked();
                    }
                } else {
                    parkSinceMs = -1L;
                }
                if (!validSpeed || speedKmh < STOP_SPEED_KMH) {
                    if (stillSinceMs < 0L) {
                        stillSinceMs = elapsedMs;
                    } else if (elapsedMs - stillSinceMs >= STOP_SETTLE_MS) {
                        return closeLocked();
                    }
                } else {
                    stillSinceMs = -1L;
                }
                return new Decision(ACTION_NONE, null);
            }
            if (tripEnabled && validCoord && validSpeed && !isParkGear && speedKmh >= START_SPEED_KMH) {
                startCandidateCount++;
                if (startCandidateCount >= START_CONFIRM_SAMPLES) {
                    activeCruiseFile = wallMs + CRUISE_FILE_SUFFIX;
                    startCandidateCount = 0;
                    stillSinceMs = -1L;
                    parkSinceMs = -1L;
                    lastSampleElapsedMs = elapsedMs;
                    lastSampleWallMs = wallMs;
                    return new Decision(ACTION_START, activeCruiseFile);
                }
            } else {
                startCandidateCount = 0;
            }
            return new Decision(ACTION_NONE, null);
        }

        private boolean isLongGap(long elapsedMs, long wallMs) {
            if (lastSampleElapsedMs >= 0L && elapsedMs - lastSampleElapsedMs >= STOP_SETTLE_MS) {
                return true;
            }
            return lastSampleWallMs >= 0L && wallMs - lastSampleWallMs >= STOP_SETTLE_MS;
        }

        public synchronized Decision enterNavi(Object owner) {
            Object resolved = owner != null ? owner : DEFAULT_NAVI_OWNER;
            activeNaviOwner = resolved;
            lastNaviOwner = resolved;
            naviSwitchDisabled = false;
            startCandidateCount = 0;
            if (activeCruiseFile != null) {
                return closeLocked();
            }
            stillSinceMs = -1L;
            parkSinceMs = -1L;
            return new Decision(ACTION_NONE, null);
        }

        /** 仅当 owner 匹配当前活跃导航会话（或未传 owner）时才退出导航态，防止旧 Presenter 销毁误清 B 会话。 */
        public synchronized boolean exitNavi(Object owner) {
            if (activeNaviOwner == null) {
                return false;
            }
            if (owner != null && activeNaviOwner != owner) {
                return false;
            }
            activeNaviOwner = null;
            naviSwitchDisabled = false;
            startCandidateCount = 0;
            stillSinceMs = -1L;
            parkSinceMs = -1L;
            return true;
        }

        /** 标记当前活跃导航会话已被用户手动关闭行程开关，即使关闭提交暂时失败也不允许副驾重启。 */
        public synchronized void markNaviSwitchDisabled() {
            if (activeNaviOwner != null) {
                naviSwitchDisabled = true;
            }
        }

        public synchronized boolean isNaviSwitchDisabled() {
            return naviSwitchDisabled;
        }

        /**
         * 处理导航 Presenter 销毁：始终先释放匹配该 owner 的强引用避免内存泄漏，
         * 再独立判断是否允许解绑原生 IGpsInfoGetter（仅当无新导航且无巡航活跃/待关闭时允许）。
         */
        public synchronized boolean onNaviOwnerDestroyed(Object owner) {
            if (activeNaviOwner != null && (owner == null || activeNaviOwner == owner)) {
                activeNaviOwner = null;
                naviSwitchDisabled = false;
                startCandidateCount = 0;
                stillSinceMs = -1L;
                parkSinceMs = -1L;
            }
            boolean wasLast = (owner == null || lastNaviOwner == owner);
            if (wasLast) {
                lastNaviOwner = null;
            }
            return wasLast && activeNaviOwner == null && activeCruiseFile == null && pendingCloseFile == null;
        }

        public synchronized void resetStartCandidates() {
            startCandidateCount = 0;
        }

        public synchronized Decision finishNow() {
            startCandidateCount = 0;
            if (activeCruiseFile != null) {
                return closeLocked();
            }
            stillSinceMs = -1L;
            parkSinceMs = -1L;
            return new Decision(ACTION_NONE, null);
        }

        /** 同步或异步启动失败时回滚活跃状态。 */
        public synchronized boolean abortActive(String fileName) {
            if (fileName != null && fileName.equals(activeCruiseFile)) {
                activeCruiseFile = null;
                stillSinceMs = -1L;
                parkSinceMs = -1L;
                lastSampleElapsedMs = -1L;
                lastSampleWallMs = -1L;
                return true;
            }
            return false;
        }

        /**
         * 在发起原生关闭或离线恢复之前登记本次在途请求，并返回单调递增的请求序号：
         * - 防止同步重入回调先完成后被误覆写；
         * - 为后续超时结算与“同步回调 + 同步返回失败”去重计数提供精确锚点。
         */
        public synchronized long beginPendingRequest(String fileName, int mode, long elapsedMs) {
            if (fileName == null || fileName.isEmpty() || mode == PENDING_MODE_NONE) {
                return 0L;
            }
            if (!fileName.equals(pendingCloseFile) || pendingMode != mode) {
                recoverAttempts = 0;
            }
            pendingCloseFile = fileName;
            pendingMode = mode;
            pendingRequestId++;
            pendingRequestInFlight = true;
            pendingRequestFailedCounted = false;
            nextCloseRetryElapsedMs = elapsedMs >= 0L ? elapsedMs + CLOSE_RETRY_BACKOFF_MS : 0L;
            return pendingRequestId;
        }

        /**
         * 处理对应文件的同步提交失败或异步非确认回调：
         * - 严格校验文件归属与请求序号，迟到或无关旧文件回调一律幂等忽略，绝不覆盖当前待处理文件；
         * - PENDING_MODE_RECOVER 下无请求序号（expectedRequestId==0L）的异步非确认回调不提前扣减本次额度，
         *   避免同文件上一轮迟到失败误杀新一轮有效恢复，统一由当前请求退避超时窗口按次结算；
         * - countRecoverAttempt=false 用于底层服务暂未就绪（RESULT_SERVICE_NOT_READY），只退避不消耗次数；
         * - PENDING_MODE_CLOSE 永不遗忘，PENDING_MODE_RECOVER 超过上限后返回 true 通知清理坏文件。
         */
        public synchronized boolean recordPendingFailure(
                String fileName, long elapsedMs, long expectedRequestId, boolean countRecoverAttempt) {
            if (fileName == null || !fileName.equals(pendingCloseFile)) {
                return false;
            }
            if (expectedRequestId > 0L && expectedRequestId != pendingRequestId) {
                return false;
            }
            if (pendingMode == PENDING_MODE_RECOVER && expectedRequestId <= 0L) {
                return false;
            }
            pendingRequestInFlight = false;
            nextCloseRetryElapsedMs = elapsedMs >= 0L ? elapsedMs + CLOSE_RETRY_BACKOFF_MS : 0L;
            if (pendingMode == PENDING_MODE_RECOVER && countRecoverAttempt && !pendingRequestFailedCounted) {
                pendingRequestFailedCounted = true;
                recoverAttempts++;
                if (recoverAttempts >= MAX_RECOVER_ATTEMPTS) {
                    lastAbandonedRequestId = pendingRequestId;
                    clearPendingLocked();
                    return true;
                }
            }
            return false;
        }

        public synchronized boolean recordPendingFailure(String fileName, long elapsedMs) {
            return recordPendingFailure(fileName, elapsedMs, 0L, true);
        }

        /**
         * 轮询当前应重试的操作与模式：
         * - 离线恢复请求仍在 5 秒窗口内在途等待时，即使 force=true（下电/切导航）也尊重原窗口不重复覆写；
         * - 若恢复请求已受理（inFlight=true）但超过退避窗口仍无任何回调，在此结算该次超时并计 1 次失败；
         * - 达到上限时返回 abandoned=true，由外层清理 SP 标记并停止重试，彻底避免无回调永久阻塞。
         */
        public synchronized PendingAction pollRetryablePendingAction(long elapsedMs, boolean force) {
            if (pendingCloseFile == null || pendingMode == PENDING_MODE_NONE) {
                return null;
            }
            boolean timedOut = nextCloseRetryElapsedMs < 0L || elapsedMs >= nextCloseRetryElapsedMs;
            if (pendingMode == PENDING_MODE_RECOVER && pendingRequestInFlight && !timedOut) {
                return null;
            }
            if (!force && !timedOut) {
                return null;
            }
            if (pendingMode == PENDING_MODE_RECOVER
                    && pendingRequestInFlight
                    && !pendingRequestFailedCounted
                    && timedOut) {
                pendingRequestInFlight = false;
                pendingRequestFailedCounted = true;
                recoverAttempts++;
                if (recoverAttempts >= MAX_RECOVER_ATTEMPTS) {
                    String abandonedFile = pendingCloseFile;
                    lastAbandonedRequestId = pendingRequestId;
                    clearPendingLocked();
                    return new PendingAction(PENDING_MODE_RECOVER, abandonedFile, true);
                }
            }
            return new PendingAction(pendingMode, pendingCloseFile, false);
        }

        /** 仅当 fileName 确为本轮冷启动主动发起的离线恢复目标时返回 true，彻底隔离历史详情回读。 */
        public synchronized boolean isPendingRecoverFile(String fileName) {
            return fileName != null
                    && pendingMode == PENDING_MODE_RECOVER
                    && fileName.equals(pendingCloseFile);
        }

        /** 判断巡航文件是否仍处于当前活跃录制或待关闭/待恢复状态，用于数据库写删前拦截已完成文件的迟到回调。 */
        public synchronized boolean isTrackedCruiseFile(String fileName) {
            return fileName != null
                    && (fileName.equals(activeCruiseFile) || fileName.equals(pendingCloseFile));
        }

        /** 原生关闭/恢复明确确认完成（成功落库或执行清理），按文件归属解除待处理状态。 */
        public synchronized boolean confirmClosed(String fileName) {
            if (fileName == null) {
                return false;
            }
            boolean matched = false;
            if (fileName.equals(pendingCloseFile)) {
                clearPendingLocked();
                matched = true;
            }
            if (fileName.equals(activeCruiseFile)) {
                activeCruiseFile = null;
                stillSinceMs = -1L;
                parkSinceMs = -1L;
                lastSampleElapsedMs = -1L;
                lastSampleWallMs = -1L;
                matched = true;
            }
            return matched && activeNaviOwner == null && activeCruiseFile == null && pendingCloseFile == null;
        }

        public synchronized int getRecoverAttempts() {
            return recoverAttempts;
        }

        public synchronized boolean wasRequestAbandoned(long reqId) {
            return reqId > 0L && lastAbandonedRequestId == reqId;
        }

        private void clearPendingLocked() {
            pendingCloseFile = null;
            pendingMode = PENDING_MODE_NONE;
            recoverAttempts = 0;
            pendingRequestInFlight = false;
            pendingRequestFailedCounted = false;
            nextCloseRetryElapsedMs = -1L;
        }

        public synchronized String getPendingCloseFile() {
            return pendingCloseFile;
        }

        public synchronized int getPendingMode() {
            return pendingMode;
        }

        public synchronized boolean isInActiveNavi() {
            return activeNaviOwner != null;
        }

        public synchronized Object getActiveNaviOwner() {
            return activeNaviOwner;
        }

        public synchronized boolean isActiveNaviOwner(Object owner) {
            return owner != null && activeNaviOwner == owner;
        }

        public synchronized Object getLastNaviOwnerForTest() {
            return lastNaviOwner;
        }

        public synchronized String getActiveCruiseFile() {
            return activeCruiseFile;
        }

        public synchronized double getLatestLon() {
            return lon;
        }

        public synchronized double getLatestLat() {
            return lat;
        }

        public synchronized long getLatestTickTimeMs() {
            return tickTimeMs;
        }

        /** 将当前有效采样直接写入目标 GpsTrackPoint（在锁内一次完成，无临时数组分配）。 */
        synchronized boolean fillPointFields(Object pt, PointBinding binding) throws IllegalAccessException {
            if (!isValidCoord(lon, lat)) {
                return false;
            }
            binding.fLon.setDouble(pt, lon);
            binding.fLat.setDouble(pt, lat);
            binding.fAlt.setDouble(pt, alt);
            binding.fAcc.setFloat(pt, accuracy);
            binding.fSpeed.setFloat(pt, speedKmh);
            binding.fCourse.setFloat(pt, course);
            binding.fTickTime.setLong(pt, tickTimeMs);
            binding.fSectionId.setInt(pt, 0);
            return true;
        }

        private Decision closeLocked() {
            String file = activeCruiseFile;
            activeCruiseFile = null;
            startCandidateCount = 0;
            stillSinceMs = -1L;
            parkSinceMs = -1L;
            lastSampleElapsedMs = -1L;
            lastSampleWallMs = -1L;
            return new Decision(ACTION_CLOSE, file);
        }
    }

    /** 判断文件名是否为巡航自动记录生成的轨迹，便于逆地理回调与导航起终点隔离。 */
    public static boolean isCruiseTrackFile(String fileName) {
        return fileName != null && fileName.endsWith(CRUISE_FILE_SUFFIX);
    }

    /** 仅当 fileName 匹配本轮冷启动主动发起的离线巡航恢复请求时返回 true，绝不误触发历史详情页。 */
    public static boolean shouldSettleRecoveredCruise(String fileName) {
        return isCruiseTrackFile(fileName) && STATE.isPendingRecoverFile(fileName);
    }

    /**
     * 在 UserTrackUtil.onCloseGpsTrack 执行任何数据库写删/文件删除之前校验归属：
     * - 非巡航（正式导航）文件直接放行；
     * - 巡航文件仅当仍处于当前活跃或待关闭/待恢复状态时放行，阻止已完成巡航的迟到失败回调误删记录。
     */
    public static boolean shouldProcessCruiseClose(String fileName) {
        if (!isCruiseTrackFile(fileName)) {
            return true;
        }
        return STATE.isTrackedCruiseFile(fileName);
    }

    /** 仅供同包单元测试重置全局内存状态，避免测试间串扰。 */
    static void resetForTest() {
        synchronized (CRUISE_SETTLE_LOCK) {
            SAVED_CRUISE_FILES.clear();
            REJECTED_CRUISE_FILES.clear();
        }
        synchronized (TRACK_LOCK) {
            STATE.resetForTest();
            startupRecoveryChecked = false;
            lastKnownTripEnabled = true;
            cachedSp = null;
            cachedRawPrefs = null;
        }
        synchronized (TRIP_LIST_PUB_LOCK) {
            LAST_PUBLISHED_TRIP_GEN.clear();
        }
    }

    static StateMachine getStateForTest() {
        return STATE;
    }

    static void setStartupRecoveryCheckedForTest(boolean checked) {
        synchronized (TRACK_LOCK) {
            startupRecoveryChecked = checked;
        }
    }

    static boolean hasTripListStateForTest(Object presenter) {
        synchronized (TRIP_LIST_PUB_LOCK) {
            return LAST_PUBLISHED_TRIP_GEN.containsKey(presenter);
        }
    }

    /** 判断经纬度是否有效，过滤未定位的零坐标与非法 NaN/越界值。 */
    public static boolean isValidCoord(double lon, double lat) {
        if (Double.isNaN(lon) || Double.isNaN(lat) || Double.isInfinite(lon) || Double.isInfinite(lat)) {
            return false;
        }
        if (Math.abs(lon) < 1e-6 && Math.abs(lat) < 1e-6) {
            return false;
        }
        return Math.abs(lon) <= 180.0 && Math.abs(lat) <= 90.0;
    }

    /** 判断车速（km/h）是否有效有限，过滤 NaN、Infinity、负值与异常超速毛刺。 */
    public static boolean isValidSpeed(float speedKmh) {
        return !Float.isNaN(speedKmh)
                && !Float.isInfinite(speedKmh)
                && speedKmh >= 0.0f
                && speedKmh <= MAX_VALID_SPEED_KMH;
    }

    /** 判断文件名是否可作为正式导航断点续接目标（排除空值与巡航文件）。 */
    public static boolean isValidContinueTrackName(String fileName) {
        return fileName != null && !fileName.isEmpty() && !isCruiseTrackFile(fileName);
    }

    /** 检查轨迹文件（无后缀采集裸文件或 GBL 压缩归档后的 .zip）在磁盘是否存在且非空。 */
    public static boolean trackFileExistsOnDisk(String savePath, String fileName) {
        if (savePath == null || savePath.isEmpty() || fileName == null || fileName.isEmpty()) {
            return false;
        }
        File raw = new File(savePath, fileName);
        if (raw.isFile() && raw.length() > 0L) {
            return true;
        }
        File zip = new File(savePath, fileName + ".zip");
        return zip.isFile() && zip.length() > 0L;
    }

    /** 冷启动专用：仅在保存目录确实可访问且裸文件与 .zip 均不存在时判定为已彻底消失。 */
    private static boolean isTrackFileDefinitelyAbsent(String savePath, String fileName) {
        if (savePath == null || savePath.isEmpty() || fileName == null || fileName.isEmpty()) {
            return false;
        }
        File dir = new File(savePath);
        if (!dir.isDirectory()) {
            return false;
        }
        return !new File(dir, fileName).exists() && !new File(dir, fileName + ".zip").exists();
    }

    /**
     * 清理 GpsTrackDepthInfo 中的空点并精确重映射 fastestIndex：
     * - 原最快点仍有效时保持映射到其在清洗后列表的新下标；
     * - 原最快点为空或原下标越界时，按剩余有效点的 f32Speed 重选最快点下标。
     */
    public static void sanitizeDepthInfo(Object depthInfo) {
        if (depthInfo == null) {
            return;
        }
        try {
            Class<?> cls = depthInfo.getClass();
            Field pointsField = cls.getField("trackPoints");
            Field fastestField = cls.getField("fastestIndex");
            Object ptsObj = pointsField.get(depthInfo);
            if (!(ptsObj instanceof List)) {
                pointsField.set(depthInfo, new ArrayList<Object>());
                fastestField.setInt(depthInfo, 0);
                return;
            }
            List<?> pts = (List<?>) ptsObj;
            int origIdx = fastestField.getInt(depthInfo);
            Object origFastest = (origIdx >= 0 && origIdx < pts.size()) ? pts.get(origIdx) : null;

            int mappedIdx = -1;
            int newIdx = 0;
            for (int i = 0; i < pts.size(); ) {
                Object pt = pts.get(i);
                if (pt == null) {
                    pts.remove(i);
                    continue;
                }
                if (pt == origFastest && mappedIdx < 0) {
                    mappedIdx = newIdx;
                }
                newIdx++;
                i++;
            }

            int size = pts.size();
            if (size <= 0) {
                fastestField.setInt(depthInfo, 0);
            } else if (mappedIdx >= 0) {
                fastestField.setInt(depthInfo, mappedIdx);
            } else {
                fastestField.setInt(depthInfo, findFastestPointIndex(pts));
            }
        } catch (Throwable ignored) {
        }
    }

    private static int findFastestPointIndex(List<?> pts) {
        int bestIdx = 0;
        float bestSpeed = Float.NEGATIVE_INFINITY;
        Class<?> lastCls = null;
        Field speedField = null;
        for (int i = 0; i < pts.size(); i++) {
            Object pt = pts.get(i);
            if (pt == null) {
                continue;
            }
            Class<?> cls = pt.getClass();
            if (cls != lastCls) {
                speedField = findField(cls, "f32Speed");
                lastCls = cls;
            }
            if (speedField == null) {
                continue;
            }
            try {
                float speed = speedField.getFloat(pt);
                if (!Float.isNaN(speed) && !Float.isInfinite(speed) && speed > bestSpeed) {
                    bestSpeed = speed;
                    bestIdx = i;
                }
            } catch (Throwable ignored) {
            }
        }
        return bestIdx;
    }

    /**
     * 生产与单测共用的行程列表容错加载核心：
     * 逐条捕获损坏 JSON 解析异常并过滤 null，同时紧凑对齐返回的 mMyTripIds 数组，杜绝列表点击下标错位。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static int[] filterValidTripRecords(int[] rawIds, TripBeanLoader loader, List outList) {
        if (rawIds == null || rawIds.length == 0 || loader == null || outList == null) {
            return new int[0];
        }
        int[] validIds = new int[rawIds.length];
        int count = 0;
        for (int i = 0; i < rawIds.length; i++) {
            int id = rawIds[i];
            try {
                Object bean = loader.loadTripBeanById(id);
                if (bean != null) {
                    outList.add(bean);
                    validIds[count++] = id;
                }
            } catch (Throwable ignored) {
                // 单条损坏 JSON 跳过，不中断其余有效记录加载
            }
        }
        return count == validIds.length ? validIds : Arrays.copyOf(validIds, count);
    }

    /**
     * 供 MyTripPresenter.lambda$getTripData$0（IO 线程）调用：
     * 在串行快照锁内读取 0x193 ID 列表与有效记录，生成携带单调代次和紧凑 ID 数组的 TripListSnapshot，
     * 全程不触碰主线程可见的 mMyTripIds 实例字段，彻底消除异步刷新交错与点击越界。
     */
    public static List<Object> loadTripListSnapshot(Object presenter) {
        synchronized (TRIP_LIST_LOAD_LOCK) {
            long gen = ++tripListSeq;
            ArrayList<Object> items = new ArrayList<Object>();
            int[] validIds = new int[0];
            try {
                final Object model = getUserTrackModel();
                if (model != null) {
                    Method getIds = model.getClass().getMethod("getBehaviorDataIds", int.class);
                    int[] rawIds = (int[]) getIds.invoke(model, Integer.valueOf(BEHAVIOR_TYPE_TRIP));
                    if (rawIds != null && rawIds.length > 0) {
                        final Method getById = model.getClass().getMethod("getBehaviorDataById", int.class, int.class);
                        final Class<?> jsonUtil = Class.forName("spi.uc0");
                        final Method fromJson = jsonUtil.getMethod("h", String.class, Class.class);
                        final Class<?> beanCls = Class.forName("com.autosdk.bussiness.user.bean.UserTripBean");
                        validIds = filterValidTripRecords(rawIds, new TripBeanLoader() {
                            @Override
                            public Object loadTripBeanById(int id) throws Throwable {
                                Object json = getById.invoke(
                                        model, Integer.valueOf(BEHAVIOR_TYPE_TRIP), Integer.valueOf(id));
                                if (!(json instanceof String) || ((String) json).isEmpty()) {
                                    return null;
                                }
                                return fromJson.invoke(null, json, beanCls);
                            }
                        }, items);
                    }
                }
            } catch (Throwable t) {
                logW("loadTripListSnapshot error: " + t.getMessage());
                items.clear();
                validIds = new int[0];
            }
            TripListSnapshot snapshot = new TripListSnapshot(validIds, gen);
            snapshot.addAll(items);
            return snapshot;
        }
    }

    /**
     * 供 MyTripPresenter.lambda$getTripData$1（主线程）调用：
     * 若快照代次落后于已发布代次则返回 null 直接丢弃；否则推进已发布代次并返回与条目 1:1 对齐的 ID 数组。
     */
    public static int[] acceptTripListSnapshot(Object presenter, List<?> list) {
        if (!(list instanceof TripListSnapshot)) {
            return new int[0];
        }
        TripListSnapshot snapshot = (TripListSnapshot) list;
        if (presenter != null) {
            synchronized (TRIP_LIST_PUB_LOCK) {
                Long prev = LAST_PUBLISHED_TRIP_GEN.get(presenter);
                if (prev != null && snapshot.generation <= prev.longValue()) {
                    return null;
                }
                LAST_PUBLISHED_TRIP_GEN.put(presenter, Long.valueOf(snapshot.generation));
            }
        }
        return snapshot.ids;
    }

    /** 页面销毁时清理对应 Presenter 的列表发布代次记录。 */
    public static void clearTripListState(Object presenter) {
        if (presenter != null) {
            synchronized (TRIP_LIST_PUB_LOCK) {
                LAST_PUBLISHED_TRIP_GEN.remove(presenter);
            }
        }
    }

    /**
     * 生产与单测共用的断点续接倒序筛选核心：
     * 倒序遍历索引，单条读取异常容错继续向前扫描，跳过空值与巡航文件，无合法项时回退默认新建名。
     */
    public static String selectValidContinueTrackFile(int count, TrackNameResolver resolver, String fallbackFileName) {
        if (resolver != null && count > 0) {
            for (int i = count - 1; i >= 0; i--) {
                try {
                    String name = resolver.resolveTrackNameAt(i);
                    if (isValidContinueTrackName(name)) {
                        return name;
                    }
                } catch (Throwable ignored) {
                    // 单条损坏 JSON 或读取异常不阻断继续向前检索
                }
            }
        }
        return fallbackFileName;
    }

    /** 正式导航断点续接安全解析入口（替换 NaviPresenter$y0 脆弱的末尾直取与未判空反序列化）。 */
    public static String resolveContinueTrackFile(String fallbackFileName) {
        try {
            final Object model = getUserTrackModel();
            if (model == null) {
                return fallbackFileName;
            }
            Method getIds = model.getClass().getMethod("getIncompleteTrailIds", int.class);
            final int[] ids = (int[]) getIds.invoke(model, Integer.valueOf(BEHAVIOR_TYPE_TRIP));
            if (ids == null || ids.length == 0) {
                return fallbackFileName;
            }
            final Method getById = model.getClass().getMethod("getBehaviorDataById", int.class, int.class);
            final Class<?> jsonUtil = Class.forName("spi.uc0");
            final Method fromJson = jsonUtil.getMethod("h", String.class, Class.class);
            final Class<?> beanCls = Class.forName("com.autosdk.bussiness.user.bean.UserTripBean");
            final Method getFileName = beanCls.getMethod("getTrackFileName");
            return selectValidContinueTrackFile(ids.length, new TrackNameResolver() {
                @Override
                public String resolveTrackNameAt(int index) throws Throwable {
                    Object jsonObj = getById.invoke(
                            model, Integer.valueOf(BEHAVIOR_TYPE_TRIP), Integer.valueOf(ids[index]));
                    if (!(jsonObj instanceof String) || ((String) jsonObj).isEmpty()) {
                        return null;
                    }
                    Object bean = fromJson.invoke(null, jsonObj, beanCls);
                    if (bean == null) {
                        return null;
                    }
                    Object nameObj = getFileName.invoke(bean);
                    return nameObj instanceof String ? (String) nameObj : null;
                }
            }, fallbackFileName);
        } catch (Throwable t) {
            logW("resolveContinueTrackFile fallback: " + t.getMessage());
            return fallbackFileName;
        }
    }

    /**
     * 生产与单测共用的“导航中关闭开关立即停止活跃导航轨迹”核心：
     * - 仅当 closer.closeTrack 真正提交成功（返回 true）后，才置位 isInvolvedCloseGpsTrack=true 与 isTripTrack=false；
     * - 提交失败或异常时保留原始标志，确保后续重试或退出导航（onNaviStop/onDestroyView）仍有补偿关闭机会，
     *   同时外层 STATE.markNaviSwitchDisabled() 与实时开关校验已禁止副驾重启。
     */
    public static boolean stopNaviOwnerTrack(Object naviOwner, NaviTrackCloser closer) {
        if (naviOwner == null || closer == null) {
            return false;
        }
        try {
            Field fTrip = findDeclaredFieldInHierarchy(naviOwner.getClass(), "isTripTrack");
            Field fClosed = findDeclaredFieldInHierarchy(naviOwner.getClass(), "isInvolvedCloseGpsTrack");
            Field fFile = findDeclaredFieldInHierarchy(naviOwner.getClass(), "trackFileName");
            if (fTrip == null || fClosed == null || fFile == null) {
                return false;
            }
            fTrip.setAccessible(true);
            fClosed.setAccessible(true);
            fFile.setAccessible(true);
            boolean tripOn = fTrip.getBoolean(naviOwner);
            boolean alreadyClosed = fClosed.getBoolean(naviOwner);
            Object fileObj = fFile.get(naviOwner);
            String fileName = fileObj instanceof String ? (String) fileObj : null;
            if (!tripOn || alreadyClosed || fileName == null || fileName.isEmpty()) {
                return false;
            }

            Field fCtx = findDeclaredFieldInHierarchy(naviOwner.getClass(), "mContext");
            Object ctx = null;
            if (fCtx != null) {
                fCtx.setAccessible(true);
                ctx = fCtx.get(naviOwner);
            }
            Object toPoi = null;
            Field fRoute = findDeclaredFieldInHierarchy(naviOwner.getClass(), "mRouteCarResultData");
            if (fRoute != null) {
                fRoute.setAccessible(true);
                Object routeData = fRoute.get(naviOwner);
                if (routeData != null) {
                    toPoi = routeData.getClass().getMethod("getToPOI").invoke(routeData);
                }
            }
            boolean submitted = closer.closeTrack(ctx, fileName, toPoi);
            if (!submitted) {
                return false;
            }
            fClosed.setBoolean(naviOwner, true);
            fTrip.setBoolean(naviOwner, false);
            return true;
        } catch (Throwable t) {
            logW("stopNaviOwnerTrack error: " + t.getMessage());
            return false;
        }
    }

    /** 与 onTripSwitchDisabled 共享 TRACK_LOCK 的原子副驾重启守卫，消除检查与启动之间的并发竞态。 */
    public static void restartNaviTrackIfAllowed(
            Object naviOwner, String savePath, String fileName, long intervalMs, Object fromPoi) {
        if (naviOwner == null || savePath == null || savePath.isEmpty() || fileName == null || fileName.isEmpty()) {
            return;
        }
        try {
            synchronized (TRACK_LOCK) {
                if (!canRestartNaviOwnerLocked(naviOwner, fileName, readTripTrackEnabledLocked())) {
                    return;
                }
                Class<?> utilCls = Class.forName("com.autosdk.drive.navi.utils.UserTrackUtil");
                Object util = utilCls.getMethod("getInstance").invoke(null);
                Class<?> poiCls = Class.forName("com.autosdk.bussiness.common.POI");
                Method startMethod = utilCls.getMethod(
                        "startGpsTrack", String.class, String.class, long.class, poiCls);
                startMethod.invoke(util, savePath, fileName, Long.valueOf(intervalMs), fromPoi);
            }
        } catch (Throwable t) {
            logW("restartNaviTrackIfAllowed error: " + t.getMessage());
        }
    }

    /** 生产与单测共用的副驾重启校验核心（必须在锁内调用）。 */
    static boolean canRestartNaviOwnerLocked(Object naviOwner, String fileName, boolean tripEnabled) {
        if (naviOwner == null || fileName == null || fileName.isEmpty()) {
            return false;
        }
        if (!tripEnabled || !STATE.isActiveNaviOwner(naviOwner) || STATE.isNaviSwitchDisabled()) {
            return false;
        }
        try {
            Field fTrip = findDeclaredFieldInHierarchy(naviOwner.getClass(), "isTripTrack");
            Field fClosed = findDeclaredFieldInHierarchy(naviOwner.getClass(), "isInvolvedCloseGpsTrack");
            Field fFile = findDeclaredFieldInHierarchy(naviOwner.getClass(), "trackFileName");
            if (fTrip == null || fClosed == null || fFile == null) {
                return false;
            }
            fTrip.setAccessible(true);
            fClosed.setAccessible(true);
            fFile.setAccessible(true);
            return fTrip.getBoolean(naviOwner)
                    && !fClosed.getBoolean(naviOwner)
                    && fileName.equals(fFile.get(naviOwner));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 安全计算行程平均速度（km/h，保留两位小数），防止 duration<=0 导致除零异常丢弃记录。 */
    public static float safeAverageSpeed(long distanceMeters, long durationSeconds) {
        if (distanceMeters <= 0L || durationSeconds <= 0L) {
            return 0.0f;
        }
        double avg = (distanceMeters * 3.6) / durationSeconds;
        if (Double.isNaN(avg) || Double.isInfinite(avg) || avg < 0.0) {
            return 0.0f;
        }
        return (float) (Math.round(avg * 100.0) / 100.0);
    }

    /** 实时查询“自动记录行程”开关状态，供导航副驾回调等处与设置同步。 */
    public static boolean isTripTrackEnabled() {
        synchronized (TRACK_LOCK) {
            return readTripTrackEnabledLocked();
        }
    }

    /**
     * 在逆地理异步链启动前，立即同步持久化有效行程（>=1000m）基础快照到 0x193，
     * 防止快速关机/断网/RxJava 异步中断丢失已行驶里程；随后逆地理完成会用精确地名覆写同一主键。
     */
    public static void persistBasicTripSnapshot(final Object model, String fileName, Object tripBean) {
        if (model == null || fileName == null || fileName.isEmpty() || tripBean == null) {
            return;
        }
        persistBasicTripSnapshotCore(fileName, tripBean, new SnapshotPersister() {
            @Override
            public boolean persist(String key, Object bean) throws Throwable {
                Class<?> jsonUtil = Class.forName("spi.uc0");
                String json = (String) jsonUtil.getMethod("j", Object.class).invoke(null, bean);
                if (json == null || json.isEmpty()) {
                    return false;
                }
                Method setBehavior = model.getClass().getMethod(
                        "setBehaviorData", int.class, String.class, String.class, int.class);
                Object ret = setBehavior.invoke(
                        model, Integer.valueOf(BEHAVIOR_TYPE_TRIP), key, json, Integer.valueOf(1));
                return ret instanceof Integer && ((Integer) ret).intValue() == 0;
            }
        });
    }

    /**
     * 拒绝轨迹（status==-1 / <1000m / 空点）统一清理入口：
     * - 正式导航文件直接按原厂语义删除行为数据与磁盘文件；
     * - 巡航文件在 CRUISE_SETTLE_LOCK 内原子执行：
     *   1) RECOVER 模式下对无序号 status==-1 保守不删文件，交由当前请求超时窗口按次结算；
     *   2) 二次校验归属 -> 校验服务与磁盘清理结果 -> 记录已拒绝标记并确认关闭；
     *   与基础快照落库和逆地理最终落库严格互斥。
     */
    public static void cleanupRejectedTrack(
            final Object model, final String savePath, final String fileName, int status) {
        cleanupRejectedTrackCore(fileName, status, new TrackCleaner() {
            @Override
            public boolean cleanup(String key) {
                boolean dbOk = true;
                if (model == null || key == null) {
                    dbOk = false;
                } else {
                    try {
                        Method del = model.getClass().getMethod("delBehaviorData", int.class, String.class, int.class);
                        Object ret = del.invoke(model, Integer.valueOf(BEHAVIOR_TYPE_TRIP), key, Integer.valueOf(1));
                        if (ret instanceof Integer && ((Integer) ret).intValue() == RESULT_SERVICE_NOT_READY) {
                            logW("cleanupRejectedTrack delBehaviorData service not ready: " + key);
                            dbOk = false;
                        }
                    } catch (Throwable t) {
                        logW("cleanupRejectedTrack delBehaviorData error: " + t.getMessage());
                        dbOk = false;
                    }
                }
                if (!dbOk) {
                    return false;
                }
                boolean filesOk = true;
                if (savePath != null && !savePath.isEmpty() && key != null) {
                    filesOk = deleteFileChecked(new File(savePath, key));
                    if (isCruiseTrackFile(key)) {
                        filesOk = deleteFileChecked(new File(savePath, key + ".zip")) && filesOk;
                    }
                }
                return filesOk;
            }
        });
    }

    /** 生产与单测共用的拒绝轨迹清理核心，在 CRUISE_SETTLE_LOCK 内与快照及最终落库严格互斥。 */
    static boolean cleanupRejectedTrackCore(String fileName, int status, TrackCleaner cleaner) {
        if (fileName == null || fileName.isEmpty() || cleaner == null) {
            return false;
        }
        if (!isCruiseTrackFile(fileName)) {
            return cleaner.cleanup(fileName);
        }
        synchronized (CRUISE_SETTLE_LOCK) {
            if (!shouldProcessCruiseClose(fileName)) {
                return false;
            }
            // 冷启动恢复模式下收到无请求序号的 status==-1 可能是上一轮迟到回调，保守不立即删文件
            if (status == -1 && STATE.isPendingRecoverFile(fileName)) {
                return false;
            }
            if (!cleaner.cleanup(fileName)) {
                return false;
            }
            recordBoundedSettleFile(REJECTED_CRUISE_FILES, fileName);
            SAVED_CRUISE_FILES.remove(fileName);
            onCruiseCloseCallback(fileName, status, true);
            return true;
        }
    }

    /** 区分文件原本不存在（视为已清理）与文件存在但删除失败（记录日志返回 false）。 */
    private static boolean deleteFileChecked(File file) {
        try {
            if (file == null || !file.exists()) {
                return true;
            }
            boolean deleted = file.delete();
            if (!deleted) {
                logW("deleteFile failed: " + file.getName());
            }
            return deleted;
        } catch (Throwable t) {
            logW("deleteFile error: " + t.getMessage());
            return false;
        }
    }

    private static void recordBoundedSettleFile(LinkedHashSet<String> set, String fileName) {
        set.remove(fileName);
        set.add(fileName);
        while (set.size() > MAX_SETTLE_HISTORY) {
            Iterator<String> it = set.iterator();
            if (!it.hasNext()) {
                break;
            }
            it.next();
            it.remove();
        }
    }

    /**
     * 供 UserTrackUtil$c（逆地理异步最终写库）调用的统一落库入口：
     * - 正式导航文件直接按原厂语义调用 setBehaviorData；
     * - 巡航文件在 CRUISE_SETTLE_LOCK 内校验结算一致性：
     *   允许已落库基础快照的地名补全或基础快照失败后的最终补落库；
     *   彻底阻止已被拒绝清理（轨迹文件已删）的巡航经异步尾巴复活为无轨迹僵尸记录。
     */
    public static int commitFinalTripRecord(final Object model, String fileName, String json) {
        if (model == null || fileName == null || fileName.isEmpty() || json == null || json.isEmpty()) {
            return -1;
        }
        return commitFinalTripRecordCore(fileName, json, new FinalTripCommitter() {
            @Override
            public int commit(String key, String payload) throws Throwable {
                Method setBehavior = model.getClass().getMethod(
                        "setBehaviorData", int.class, String.class, String.class, int.class);
                Object ret = setBehavior.invoke(
                        model, Integer.valueOf(BEHAVIOR_TYPE_TRIP), key, payload, Integer.valueOf(1));
                return ret instanceof Integer ? ((Integer) ret).intValue() : -1;
            }
        });
    }

    /** 生产与单测共用的最终写库核心，在 CRUISE_SETTLE_LOCK 内保证与拒绝清理严格互斥。 */
    static int commitFinalTripRecordCore(String fileName, String json, FinalTripCommitter committer) {
        if (fileName == null || fileName.isEmpty() || json == null || json.isEmpty() || committer == null) {
            return -1;
        }
        if (!isCruiseTrackFile(fileName)) {
            try {
                return committer.commit(fileName, json);
            } catch (Throwable t) {
                logW("commitFinalTripRecord navi error: " + t.getMessage());
                return -1;
            }
        }
        synchronized (CRUISE_SETTLE_LOCK) {
            if (REJECTED_CRUISE_FILES.contains(fileName)) {
                return -1;
            }
            if (!SAVED_CRUISE_FILES.contains(fileName) && !shouldProcessCruiseClose(fileName)) {
                return -1;
            }
            int code;
            try {
                code = committer.commit(fileName, json);
            } catch (Throwable t) {
                logW("commitFinalTripRecord cruise error: " + t.getMessage());
                return -1;
            }
            if (code == 0) {
                recordBoundedSettleFile(SAVED_CRUISE_FILES, fileName);
                REJECTED_CRUISE_FILES.remove(fileName);
                onCruiseCloseCallback(fileName, 0, true);
            }
            return code;
        }
    }

    /** 生产与单测共用的基础行程快照写库核心：在 CRUISE_SETTLE_LOCK 内原子落库并确认巡航，锁外发事件。 */
    static boolean persistBasicTripSnapshotCore(String fileName, Object tripBean, SnapshotPersister persister) {
        if (fileName == null || fileName.isEmpty() || tripBean == null || persister == null) {
            return false;
        }
        boolean isCruise = isCruiseTrackFile(fileName);
        boolean saved = false;
        if (isCruise) {
            synchronized (CRUISE_SETTLE_LOCK) {
                if (!shouldProcessCruiseClose(fileName) || REJECTED_CRUISE_FILES.contains(fileName)) {
                    return false;
                }
                saved = persistTripBeanQuietly(fileName, tripBean, persister);
                if (saved) {
                    recordBoundedSettleFile(SAVED_CRUISE_FILES, fileName);
                    REJECTED_CRUISE_FILES.remove(fileName);
                    onCruiseCloseCallback(fileName, 0, true);
                }
            }
        } else {
            saved = persistTripBeanQuietly(fileName, tripBean, persister);
        }
        if (saved) {
            postLocalTripChangeEvent();
        }
        return saved;
    }

    private static boolean persistTripBeanQuietly(String fileName, Object tripBean, SnapshotPersister persister) {
        try {
            Class<?> beanCls = tripBean.getClass();
            ensureDefaultPoiName(beanCls, tripBean, "getStartPoiName", "setStartPoiName");
            ensureDefaultPoiName(beanCls, tripBean, "getEndPoiName", "setEndPoiName");
            ensureDefaultPoiName(beanCls, tripBean, "getMaxSpeedPoiName", "setMaxSpeedPoiName");
            return persister.persist(fileName, tripBean);
        } catch (Throwable t) {
            logW("persistBasicTripSnapshot error: " + t.getMessage());
            return false;
        }
    }

    /** 由 LocationBaseInstrument.onLocInfoUpdate(LocInfo) 回调触发的全局定位入口。 */
    public static void onLocInfo(Object locInfo) {
        if (locInfo == null || STATE.isInActiveNavi()) {
            return;
        }
        NativeDispatch pendingDispatch = null;
        NativeDispatch closeDispatch = null;
        try {
            synchronized (TRACK_LOCK) {
                if (STATE.isInActiveNavi()) {
                    return;
                }
                long elapsedMs = safeElapsedRealtime();
                pendingDispatch = recoverInterruptedCruiseOnceLocked(elapsedMs);
                if (pendingDispatch == null) {
                    // 冷启动恢复检查尚未成功读出 SP 时，禁止启动新巡航以免覆盖未知的旧恢复标记
                    if (!startupRecoveryChecked && STATE.getActiveCruiseFile() == null) {
                        return;
                    }
                    pendingDispatch = preparePendingRetryLocked(elapsedMs, false);
                }
                if (pendingDispatch == null) {
                    boolean hasActive = STATE.getActiveCruiseFile() != null;
                    boolean tripEnabled = readTripTrackEnabledLocked();
                    if (!hasActive && !tripEnabled) {
                        return;
                    }
                    ensureLocInfoFields(locInfo.getClass());
                    if (fLocIsSimulate != null && fLocIsSimulate.getInt(locInfo) == 1) {
                        return;
                    }
                    boolean locValid = (fLocIsUse == null) || (fLocIsUse.getInt(locInfo) == 1);
                    float speedKmh = fLocSpeed != null ? fLocSpeed.getFloat(locInfo) : 0.0f;
                    boolean validSpeed = locValid && isValidSpeed(speedKmh);
                    if (!hasActive && (!validSpeed || speedKmh < START_SPEED_KMH)) {
                        STATE.onSample(
                                locValid, Double.NaN, Double.NaN, 0.0, 0.0f, speedKmh, 0.0f,
                                0L, elapsedMs, System.currentTimeMillis(), tripEnabled, false);
                        return;
                    }

                    double lon = Double.NaN;
                    double lat = Double.NaN;
                    float course = 0.0f;
                    if (locValid) {
                        double[] pos = extractPositionAndCourse(locInfo);
                        if (pos != null) {
                            lon = pos[0];
                            lat = pos[1];
                            course = (float) pos[2];
                        }
                    }
                    // 无活跃巡航且坐标无效时重置候选计数并返回，无需查询时间与挡位
                    if (!hasActive && !isValidCoord(lon, lat)) {
                        STATE.resetStartCandidates();
                        return;
                    }

                    long wallMs = System.currentTimeMillis();
                    float acc = fLocPosAcc != null ? fLocPosAcc.getFloat(locInfo) : 0.0f;
                    double alt = fLocAlt != null ? fLocAlt.getFloat(locInfo) : 0.0;
                    long tickMs = isValidCoord(lon, lat) ? extractTickTimeMs(locInfo, wallMs) : wallMs;

                    // 仅在可能起步或可能驻车结算时按需查询 P 挡（1 秒节流），高速巡航期间零 Binder IPC
                    boolean needGear = !hasActive || !validSpeed || speedKmh < PARK_SPEED_KMH;
                    boolean isParkGear = needGear && readIsParkGearCached(elapsedMs);

                    closeDispatch = dispatchLocSampleLocked(
                            locValid, lon, lat, alt, course, speedKmh, acc, tickMs,
                            elapsedMs, wallMs, tripEnabled, isParkGear, PRODUCTION_SAMPLE_ACTIONS);
                }
            }
        } catch (Throwable t) {
            logW("onLocInfo error: " + t.getMessage());
        }
        executeNativeDispatchOutsideLock(pendingDispatch);
        executeNativeDispatchOutsideLock(closeDispatch);
    }

    private static final CruiseSampleActions PRODUCTION_SAMPLE_ACTIONS = new CruiseSampleActions() {
        @Override
        public boolean startCruise(String fileName) {
            return startCruiseTrackLocked(fileName);
        }

        @Override
        public void savePersistedFile(String fileName) {
            savePersistedCruiseFileLocked(fileName);
        }

        @Override
        public void unregisterGetter() {
            unregisterGpsGetterQuietly();
        }

        @Override
        public NativeDispatch prepareClose(String fileName, long elapsedMs) {
            return prepareCloseLocked(fileName, elapsedMs);
        }
    };

    /** 生产 onLocInfo 与真阳性 SP 保护测试共用的样本驱动核心（必须在 TRACK_LOCK 内调用，关闭派发延迟至锁外执行）。 */
    static NativeDispatch dispatchLocSampleLocked(
            boolean locValid,
            double lon,
            double lat,
            double alt,
            float course,
            float speedKmh,
            float acc,
            long tickMs,
            long elapsedMs,
            long wallMs,
            boolean tripEnabled,
            boolean isParkGear,
            CruiseSampleActions actions) {
        if (!startupRecoveryChecked && STATE.getActiveCruiseFile() == null) {
            return null;
        }
        Decision decision = STATE.onSample(
                locValid, lon, lat, alt, course, speedKmh, acc, tickMs,
                elapsedMs, wallMs, tripEnabled, isParkGear);
        if (decision.action == ACTION_START) {
            if (actions.startCruise(decision.fileName)) {
                actions.savePersistedFile(decision.fileName);
            } else {
                STATE.abortActive(decision.fileName);
                if (!STATE.isInActiveNavi() && STATE.getPendingCloseFile() == null) {
                    actions.unregisterGetter();
                }
            }
        } else if (decision.action == ACTION_CLOSE) {
            return actions.prepareClose(decision.fileName, elapsedMs);
        }
        return null;
    }

    /** 正式引导导航启动前调用（绑定 NaviPresenter 会话）：锁内登记关闭请求，锁外提交原生关闭防止同步重入死锁。 */
    public static void onEnterNavi(Object owner) {
        NativeDispatch retryDispatch = null;
        NativeDispatch closeDispatch = null;
        try {
            synchronized (TRACK_LOCK) {
                long elapsedMs = safeElapsedRealtime();
                retryDispatch = preparePendingRetryLocked(elapsedMs, true);
                Decision decision = STATE.enterNavi(owner);
                if (decision.action == ACTION_CLOSE) {
                    closeDispatch = prepareCloseLocked(decision.fileName, elapsedMs);
                }
            }
        } catch (Throwable t) {
            logW("onEnterNavi error: " + t.getMessage());
        }
        executeNativeDispatchOutsideLock(retryDispatch);
        executeNativeDispatchOutsideLock(closeDispatch);
    }

    /** 兼容无参入口。 */
    public static void onEnterNavi() {
        onEnterNavi(null);
    }

    /** 正式引导导航停止或页面销毁时调用（校验会话归属）：仅当前导航所有者可解除导航态。 */
    public static void onExitNavi(Object owner) {
        synchronized (TRACK_LOCK) {
            STATE.exitNavi(owner);
        }
    }

    /** 兼容无参入口。 */
    public static void onExitNavi() {
        onExitNavi(null);
    }

    /** 判断指定 NaviPresenter 是否仍为当前活跃导航所有者（用于阻止旧会话关闭或延迟副驾回调重开）。 */
    public static boolean isActiveNaviOwner(Object owner) {
        return STATE.isActiveNaviOwner(owner);
    }

    /** 导航销毁时安全收尾：始终释放匹配 owner 的强引用，仅当无新导航且无巡航活跃/待关闭时解绑原生 Getter。 */
    public static void onNaviDestroy(Object owner) {
        synchronized (TRACK_LOCK) {
            if (STATE.onNaviOwnerDestroyed(owner)) {
                unregisterGpsGetterQuietly();
            }
        }
    }

    /** 兼容无参入口。 */
    public static void onNaviDestroy() {
        onNaviDestroy(null);
    }

    /** 底层异步 onStartGpsTrack 返回 status==-1 时回调：仅当仍匹配活跃巡航时回滚状态并清 SP，避免误清已转入 pending 的恢复标记。 */
    public static void onCruiseStartFailed(final String fileName) {
        handleCruiseStartFailed(fileName, new Runnable() {
            @Override
            public void run() {
                clearPersistedCruiseFileLocked(fileName);
            }
        }, new Runnable() {
            @Override
            public void run() {
                unregisterGpsGetterQuietly();
            }
        });
    }

    /** 生产与单测共用的启动失败回滚核心：先确认匹配并回滚 activeCruiseFile，再清理 SP 与释放 Getter。 */
    static boolean handleCruiseStartFailed(String fileName, Runnable clearSpAction, Runnable unregisterAction) {
        if (!isCruiseTrackFile(fileName)) {
            return false;
        }
        synchronized (TRACK_LOCK) {
            if (!STATE.abortActive(fileName)) {
                return false;
            }
            if (clearSpAction != null) {
                clearSpAction.run();
            }
            if (!STATE.isInActiveNavi() && STATE.getPendingCloseFile() == null && unregisterAction != null) {
                unregisterAction.run();
            }
            return true;
        }
    }

    /**
     * 底层异步 onCloseGpsTrack / 恢复回调结果通知：
     * - 严格按 fileName 归属校验，迟到旧文件回调绝不覆盖当前待处理文件；
     * - 仅当 confirmed==true（实际落库成功或已执行清理删除）才解除 pending 与 SP 标记，
     *   status==-1 但 depthInfo==null 时绝不无依据清除；
     * - 空闲时自动释放巡航 Getter。
     */
    public static void onCruiseCloseCallback(String fileName, int status, boolean confirmed) {
        if (!isCruiseTrackFile(fileName)) {
            return;
        }
        synchronized (TRACK_LOCK) {
            if (confirmed) {
                clearPersistedCruiseFileLocked(fileName);
                if (STATE.confirmClosed(fileName)) {
                    unregisterGpsGetterQuietly();
                }
            } else {
                STATE.recordPendingFailure(fileName, safeElapsedRealtime());
            }
        }
    }

    /** 用户手动关闭“自动记录行程”开关时立即停止当前巡航或活跃正式导航的行程录制。 */
    public static void onTripSwitchDisabled() {
        NativeDispatch retryDispatch = null;
        NativeDispatch closeDispatch = null;
        try {
            synchronized (TRACK_LOCK) {
                lastKnownTripEnabled = false;
                STATE.markNaviSwitchDisabled();
                long elapsedMs = safeElapsedRealtime();
                retryDispatch = preparePendingRetryLocked(elapsedMs, true);
                Decision decision = STATE.finishNow();
                if (decision.action == ACTION_CLOSE) {
                    logI("finishCruise (switch_disabled): " + decision.fileName);
                    closeDispatch = prepareCloseLocked(decision.fileName, elapsedMs);
                }
                Object naviOwner = STATE.getActiveNaviOwner();
                if (naviOwner != null && naviOwner != DEFAULT_NAVI_OWNER) {
                    stopNaviOwnerTrack(naviOwner, new NaviTrackCloser() {
                        @Override
                        public boolean closeTrack(Object context, String fileName, Object toPoi) throws Throwable {
                            String savePath = context instanceof Context
                                    ? getTrackSavePath((Context) context)
                                    : getTrackSavePath();
                            if (savePath == null || savePath.isEmpty()) {
                                return false;
                            }
                            Object model = getUserTrackModel();
                            if (model == null) {
                                return false;
                            }
                            Class<?> utilCls = Class.forName("com.autosdk.drive.navi.utils.UserTrackUtil");
                            Object util = utilCls.getMethod("getInstance").invoke(null);
                            if (util != null) {
                                Field fEnd = findDeclaredFieldInHierarchy(utilCls, "mEndPoi");
                                if (fEnd != null) {
                                    fEnd.setAccessible(true);
                                    fEnd.set(util, toPoi);
                                }
                                Field fArr = findDeclaredFieldInHierarchy(utilCls, "mIsArriveDestination");
                                if (fArr != null) {
                                    fArr.setAccessible(true);
                                    fArr.set(util, Boolean.FALSE);
                                }
                            }
                            Method closeMethod = model.getClass().getMethod("closeGpsTrack", String.class, String.class);
                            Object ret = closeMethod.invoke(model, savePath, fileName);
                            int code = ret instanceof Integer ? ((Integer) ret).intValue() : -1;
                            logI("closeNaviTrack (switch_disabled) file=" + fileName + " ret=" + code);
                            return code == 0;
                        }
                    });
                }
            }
        } catch (Throwable t) {
            logW("onTripSwitchDisabled error: " + t.getMessage());
        }
        executeNativeDispatchOutsideLock(retryDispatch);
        executeNativeDispatchOutsideLock(closeDispatch);
    }

    /** 比亚迪下电（powerLevel==0）或系统快速关机广播时立即提交关闭，锁外调用原生避免重入死锁。 */
    public static void onPowerDown() {
        finishCruiseQuietly("power_down");
    }

    /** 主界面销毁时尽力结算当前未完成的巡航轨迹。 */
    public static void onAppDestroy() {
        finishCruiseQuietly("app_destroy");
    }

    private static void finishCruiseQuietly(String reason) {
        NativeDispatch retryDispatch = null;
        NativeDispatch closeDispatch = null;
        try {
            synchronized (TRACK_LOCK) {
                long elapsedMs = safeElapsedRealtime();
                retryDispatch = preparePendingRetryLocked(elapsedMs, true);
                Decision decision = STATE.finishNow();
                if (decision.action == ACTION_CLOSE) {
                    logI("finishCruise (" + reason + "): " + decision.fileName);
                    closeDispatch = prepareCloseLocked(decision.fileName, elapsedMs);
                }
            }
        } catch (Throwable t) {
            logW("finishCruise error: " + t.getMessage());
        }
        executeNativeDispatchOutsideLock(retryDispatch);
        executeNativeDispatchOutsideLock(closeDispatch);
    }

    /** 进程冷启动补偿：锁内检查 SP 与文件并登记恢复请求，实际原生调用返回给锁外执行。 */
    private static NativeDispatch recoverInterruptedCruiseOnceLocked(long elapsedMs) {
        if (startupRecoveryChecked) {
            return null;
        }
        try {
            Object model = getUserTrackModel();
            String savePath = getTrackSavePath();
            if (model == null || savePath == null || savePath.isEmpty()) {
                return null;
            }
            ensureSharePreferenceLocked();
            if (cachedRawPrefs == null) {
                return null;
            }
            String stale = cachedRawPrefs.getString(KEY_PENDING_CRUISE_FILE, null);
            if (!isCruiseTrackFile(stale)) {
                startupRecoveryChecked = true;
                return null;
            }
            if (isTrackFileDefinitelyAbsent(savePath, stale)) {
                clearPersistedCruiseFileLocked(stale);
                startupRecoveryChecked = true;
                return null;
            }
            if (!trackFileExistsOnDisk(savePath, stale) && !new File(savePath).isDirectory()) {
                return null;
            }
            if (!ensureUserTrackObserverLocked(model)) {
                return null;
            }
            startupRecoveryChecked = true;
            long reqId = STATE.beginPendingRequest(stale, PENDING_MODE_RECOVER, elapsedMs);
            return new NativeDispatch(PENDING_MODE_RECOVER, stale, reqId, elapsedMs);
        } catch (Throwable t) {
            logW("recoverInterruptedCruise error: " + t.getMessage());
            return null;
        }
    }

    /** 锁内准备到期重试或清理超时放弃任务，不持有 TRACK_LOCK 调用原生接口。 */
    static NativeDispatch preparePendingRetryLocked(long elapsedMs, boolean force) {
        PendingAction action = STATE.pollRetryablePendingAction(elapsedMs, force);
        if (action == null) {
            return null;
        }
        if (action.abandoned) {
            clearPersistedCruiseFileLocked(action.fileName);
            logW("abandoned unresponsive recover cruise file after timeout retries: " + action.fileName);
            return null;
        }
        long reqId = STATE.beginPendingRequest(action.fileName, action.mode, elapsedMs);
        return new NativeDispatch(action.mode, action.fileName, reqId, elapsedMs);
    }

    /** 锁内登记待关闭请求，交由锁外发起原生 closeGpsTrack。 */
    static NativeDispatch prepareCloseLocked(String fileName, long elapsedMs) {
        if (fileName == null || fileName.isEmpty()) {
            return null;
        }
        long reqId = STATE.beginPendingRequest(fileName, PENDING_MODE_CLOSE, elapsedMs);
        return new NativeDispatch(PENDING_MODE_CLOSE, fileName, reqId, elapsedMs);
    }

    private static final PendingDispatchInvoker PRODUCTION_DISPATCH_INVOKER = new PendingDispatchInvoker() {
        @Override
        public int invoke(int mode, String fileName) {
            if (mode == PENDING_MODE_RECOVER) {
                return invokeObtainDepInfo(fileName);
            }
            return invokeCloseGpsTrack(fileName) ? 0 : -1;
        }
    };

    private static void executeNativeDispatchOutsideLock(NativeDispatch d) {
        executePendingDispatchOutsideLock(d, PRODUCTION_DISPATCH_INVOKER);
    }

    /**
     * 生产与双线程同步重入无死锁测试共用的锁外派发核心：
     * 严格在不持有 TRACK_LOCK / CRUISE_SETTLE_LOCK 时调用原生接口，返回后再按 reqId 加锁结算失败或放弃。
     */
    static void executePendingDispatchOutsideLock(NativeDispatch d, PendingDispatchInvoker invoker) {
        if (d == null || invoker == null) {
            return;
        }
        int code;
        try {
            code = invoker.invoke(d.mode, d.fileName);
        } catch (Throwable t) {
            logW("dispatch native pending error: " + t.getMessage());
            code = -1;
        }
        if (code == 0) {
            return;
        }
        synchronized (TRACK_LOCK) {
            boolean countAttempt = (d.mode == PENDING_MODE_RECOVER && code != RESULT_SERVICE_NOT_READY);
            boolean abandoned = STATE.recordPendingFailure(d.fileName, d.elapsedMs, d.reqId, countAttempt)
                    || STATE.wasRequestAbandoned(d.reqId);
            if (abandoned && d.mode == PENDING_MODE_RECOVER) {
                clearPersistedCruiseFileLocked(d.fileName);
                logW("abandoned corrupted recover cruise file after retries: " + d.fileName);
            }
        }
    }

    private static boolean startCruiseTrackLocked(String fileName) {
        try {
            Object model = getUserTrackModel();
            if (model == null) {
                return false;
            }
            String savePath = getTrackSavePath();
            if (savePath == null || savePath.isEmpty()) {
                return false;
            }
            if (!ensureUserTrackObserverLocked(model)) {
                return false;
            }
            ClassLoader loader = model.getClass().getClassLoader();
            Object getter = getOrCreateGpsGetterProxy(loader);
            if (getter == null) {
                return false;
            }
            Class<?> getterIface = Class.forName(
                    "com.autonavi.gbl.user.usertrack.observer.IGpsInfoGetter", false, loader);
            Method reg = model.getClass().getMethod("registerIGpsInfoGetter", getterIface);
            reg.invoke(model, getter);
            Method start = model.getClass().getMethod("startGpsTrack", String.class, String.class, long.class);
            Object ret = start.invoke(model, savePath, fileName, Long.valueOf(1000L));
            int code = ret instanceof Integer ? ((Integer) ret).intValue() : -1;
            logI("startCruiseTrack file=" + fileName + " ret=" + code);
            return code == 0;
        } catch (Throwable t) {
            logW("startCruiseTrack failed: " + t.getMessage());
            return false;
        }
    }

    private static boolean invokeCloseGpsTrack(String fileName) {
        try {
            Object model = getUserTrackModel();
            String savePath = getTrackSavePath();
            if (model == null || savePath == null || savePath.isEmpty()) {
                return false;
            }
            Method close = model.getClass().getMethod("closeGpsTrack", String.class, String.class);
            Object ret = close.invoke(model, savePath, fileName);
            int code = ret instanceof Integer ? ((Integer) ret).intValue() : -1;
            logI("closeCruiseTrack file=" + fileName + " ret=" + code);
            return code == 0;
        } catch (Throwable t) {
            logW("closeCruiseTrack failed: " + t.getMessage());
            return false;
        }
    }

    private static int invokeObtainDepInfo(String fileName) {
        try {
            Object model = getUserTrackModel();
            String savePath = getTrackSavePath();
            if (model == null || savePath == null || savePath.isEmpty()) {
                return RESULT_SERVICE_NOT_READY;
            }
            if (!ensureUserTrackObserverLocked(model)) {
                return RESULT_SERVICE_NOT_READY;
            }
            Method obtain = model.getClass().getMethod("obtainGpsTrackDepInfo", String.class, String.class);
            Object ret = obtain.invoke(model, savePath, fileName);
            int code = ret instanceof Integer ? ((Integer) ret).intValue() : -1;
            logI("recoverCruise obtainGpsTrackDepInfo file=" + fileName + " ret=" + code);
            return code;
        } catch (Throwable t) {
            logW("invokeObtainDepInfo failed: " + t.getMessage());
            return -1;
        }
    }

    /** 直接向当前非空 model 注册 UserTrackUtil（底层 UserTrackModel.addObserver 已做全局原子去重）。 */
    private static boolean ensureUserTrackObserverLocked(Object model) {
        if (model == null) {
            return false;
        }
        try {
            ClassLoader loader = model.getClass().getClassLoader();
            Class<?> utilCls = Class.forName("com.autosdk.drive.navi.utils.UserTrackUtil", false, loader);
            Object util = utilCls.getMethod("getInstance").invoke(null);
            if (util == null) {
                return false;
            }
            Class<?> obsIface = Class.forName(
                    "com.autonavi.gbl.user.usertrack.observer.IUserTrackObserver", false, loader);
            model.getClass().getMethod("addObserver", obsIface).invoke(model, util);
            return true;
        } catch (Throwable t) {
            logW("ensureUserTrackObserver failed: " + t.getMessage());
            return false;
        }
    }

    private static void unregisterGpsGetterQuietly() {
        try {
            Object model = getUserTrackModel();
            if (model != null) {
                model.getClass().getMethod("unRegisterIGpsInfoGetter").invoke(model);
            }
        } catch (Throwable t) {
            logW("unRegisterIGpsInfoGetter failed: " + t.getMessage());
        }
    }

    private static void ensureDefaultPoiName(
            Class<?> beanCls, Object bean, String getterName, String setterName) {
        try {
            Object cur = beanCls.getMethod(getterName).invoke(bean);
            if (!(cur instanceof String) || ((String) cur).isEmpty()) {
                beanCls.getMethod(setterName, String.class).invoke(bean, UNKNOWN_LOCATION_TEXT);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void postLocalTripChangeEvent() {
        try {
            Class<?> busCls = Class.forName("spi.ps5");
            Object bus = busCls.getMethod("c").invoke(null);
            Class<?> evtCls = Class.forName("spi.jc1");
            Object evt = evtCls.getConstructor(String.class, String.class).newInstance("trip_change", "local");
            busCls.getMethod("l", Object.class).invoke(bus, evt);
        } catch (Throwable ignored) {
        }
    }

    private static Object getUserTrackModel() throws Exception {
        Class<?> ctrlCls = Class.forName("com.autosdk.bussiness.user.UserController");
        Object ctrl = ctrlCls.getMethod("getInstance").invoke(null);
        if (ctrl == null) {
            return null;
        }
        return ctrlCls.getMethod("getUserTrackModel").invoke(ctrl);
    }

    private static String getTrackSavePath() throws Exception {
        Class<?> appHolder = Class.forName("spi.j60");
        Context ctx = (Context) appHolder.getMethod("a").invoke(null);
        return getTrackSavePath(ctx);
    }

    private static String getTrackSavePath(Context ctx) throws Exception {
        if (ctx == null) {
            return null;
        }
        Class<?> pathUtil = Class.forName("spi.c60");
        return (String) pathUtil.getMethod("C", Context.class).invoke(null, ctx);
    }

    /** 必须在 TRACK_LOCK 锁内调用：缓存 MapSharePreference 实例并记忆上次可信值，避免异常覆盖用户关闭设置。 */
    private static boolean readTripTrackEnabledLocked() {
        try {
            ensureSharePreferenceLocked();
            if (cachedSp != null && spGetBool != null) {
                Object val = spGetBool.invoke(cachedSp, spKeyIsTripTrack, Boolean.TRUE);
                if (val instanceof Boolean) {
                    lastKnownTripEnabled = ((Boolean) val).booleanValue();
                }
            }
            return lastKnownTripEnabled;
        } catch (Throwable t) {
            return lastKnownTripEnabled;
        }
    }

    private static void ensureSharePreferenceLocked() throws Exception {
        ensureSharePreferenceWithSupplierLocked(new SharePrefSupplier() {
            @Override
            public Object createSp() throws Exception {
                Class<?> spCls = Class.forName("com.autosdk.common.storage.MapSharePreference");
                Class<?> nameEnum = Class.forName("com.autosdk.common.storage.MapSharePreference$SharePreferenceName");
                Class<?> keyEnum = Class.forName("com.autosdk.common.storage.MapSharePreference$SharePreferenceKeyEnum");
                if (spKeyIsTripTrack == null) {
                    spKeyIsTripTrack = keyEnum.getField("isTripTrack").get(null);
                }
                if (spGetBool == null) {
                    spGetBool = spCls.getMethod("d", keyEnum, boolean.class);
                }
                Object loginUserInfo = nameEnum.getField("loginUserInfo").get(null);
                return spCls.getConstructor(nameEnum).newInstance(loginUserInfo);
            }
        });
    }

    /** 生产与单测共用的 SP 缓存初始化链：只有 cachedSp 与 cachedRawPrefs 均非空时才短路，否则持续可重试恢复。 */
    static SharedPreferences ensureSharePreferenceWithSupplierLocked(SharePrefSupplier supplier) throws Exception {
        if (cachedSp != null && cachedRawPrefs != null) {
            return cachedRawPrefs;
        }
        if (cachedSp == null && supplier != null) {
            cachedSp = supplier.createSp();
        }
        if (cachedRawPrefs == null && cachedSp != null) {
            Field rawField = findDeclaredFieldInHierarchy(cachedSp.getClass(), "a");
            if (rawField != null) {
                rawField.setAccessible(true);
                Object raw = rawField.get(cachedSp);
                if (raw instanceof SharedPreferences) {
                    cachedRawPrefs = (SharedPreferences) raw;
                }
            }
        }
        return cachedRawPrefs;
    }

    private static void savePersistedCruiseFileLocked(String fileName) {
        try {
            ensureSharePreferenceLocked();
            if (cachedRawPrefs != null && fileName != null) {
                boolean ok = cachedRawPrefs.edit().putString(KEY_PENDING_CRUISE_FILE, fileName).commit();
                if (!ok) {
                    logW("persist pending cruise commit returned false: " + fileName);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void clearPersistedCruiseFileLocked(String fileName) {
        try {
            ensureSharePreferenceLocked();
            if (cachedRawPrefs != null) {
                String cur = cachedRawPrefs.getString(KEY_PENDING_CRUISE_FILE, null);
                if (cur != null && (fileName == null || fileName.equals(cur))) {
                    boolean ok = cachedRawPrefs.edit().remove(KEY_PENDING_CRUISE_FILE).commit();
                    if (!ok) {
                        logW("clear pending cruise commit returned false: " + fileName);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static long safeElapsedRealtime() {
        try {
            return SystemClock.elapsedRealtime();
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static boolean readIsParkGearCached(long elapsedMs) {
        if (lastGearReadElapsedMs >= 0L && elapsedMs - lastGearReadElapsedMs < GEAR_CACHE_MS) {
            return lastKnownParkGear;
        }
        lastKnownParkGear = readIsParkGearNow();
        lastGearReadElapsedMs = elapsedMs;
        return lastKnownParkGear;
    }

    private static boolean readIsParkGearNow() {
        try {
            if (!hubInited) {
                Class<?> hubCls = Class.forName("com.autosdk.bussiness.vehicle.BydAutoHub");
                hubGetInstance = hubCls.getMethod("getInstance");
                hubGetGearbox = hubCls.getMethod("getBydAutoGearboxProxy");
                Class<?> gearCls = Class.forName("com.autosdk.bussiness.vehicle.proxy.BydAutoGearboxProxy");
                gearboxIsReady = gearCls.getMethod("isReady");
                gearboxGetMode = gearCls.getMethod("getGearboxAutoModeType");
                hubInited = true;
            }
            Object hub = hubGetInstance.invoke(null);
            if (hub == null) {
                return false;
            }
            Object gearbox = hubGetGearbox.invoke(hub);
            if (gearbox == null) {
                return false;
            }
            Object ready = gearboxIsReady.invoke(gearbox);
            if (!(ready instanceof Boolean) || !((Boolean) ready).booleanValue()) {
                return false;
            }
            Object gear = gearboxGetMode.invoke(gearbox);
            return gear instanceof Integer && ((Integer) gear).intValue() == GEAR_AUTO_MODE_P;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Object getOrCreateGpsGetterProxy(ClassLoader loader) throws Exception {
        synchronized (REFLECT_LOCK) {
            if (cachedGpsGetterProxy != null) {
                return cachedGpsGetterProxy;
            }
            final Class<?> iface = Class.forName(
                    "com.autonavi.gbl.user.usertrack.observer.IGpsInfoGetter", false, loader);
            final Class<?> pointCls = Class.forName(
                    "com.autonavi.gbl.user.usertrack.model.GpsTrackPoint", false, loader);
            final PointBinding binding = new PointBinding(pointCls);

            cachedGpsGetterProxy = Proxy.newProxyInstance(
                    loader,
                    new Class<?>[] { iface },
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("getGpsTrackPoint".equals(name)) {
                                return buildLatestTrackPoint(binding);
                            }
                            if ("equals".equals(name) && args != null && args.length == 1) {
                                return Boolean.valueOf(proxy == args[0]);
                            }
                            if ("hashCode".equals(name) && (args == null || args.length == 0)) {
                                return Integer.valueOf(System.identityHashCode(proxy));
                            }
                            if ("toString".equals(name) && (args == null || args.length == 0)) {
                                return "PortableTripGpsGetter";
                            }
                            return null;
                        }
                    });
            return cachedGpsGetterProxy;
        }
    }

    private static Object buildLatestTrackPoint(PointBinding binding) {
        try {
            Object pt = binding.ctor.newInstance();
            return STATE.fillPointFields(pt, binding) ? pt : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void ensureLocInfoFields(Class<?> cls) {
        if (cachedLocInfoClass == cls) {
            return;
        }
        fLocIsSimulate = findField(cls, "isSimulate");
        fLocIsUse = findField(cls, "isUse");
        fLocSpeed = findField(cls, "speed");
        fLocPosAcc = findField(cls, "posAcc");
        fLocAlt = findField(cls, "alt");
        fLocMatchInfo = findField(cls, "matchInfo");
        fLocMatchRoadPos = findField(cls, "stMatchRoadPos");
        fLocMatchRoadCourse = findField(cls, "matchRoadCourse");
        fLocGpsPos = findField(cls, "gpsPos");
        fLocGpsCourse = findField(cls, "gpsCourse");
        fLocGpsDatetime = findField(cls, "gpsDatetime");
        cachedLocInfoClass = cls;
    }

    /** 提取 LocInfo 坐标与航向（matchInfo -> stMatchRoadPos -> gpsPos 降级），供运行期与反射单测共用。 */
    public static double[] extractPositionAndCourse(Object locInfo) throws Exception {
        if (locInfo == null) {
            return null;
        }
        ensureLocInfoFields(locInfo.getClass());
        if (fLocMatchInfo != null) {
            Object matchObj = fLocMatchInfo.get(locInfo);
            if (matchObj instanceof List) {
                List<?> list = (List<?>) matchObj;
                if (!list.isEmpty()) {
                    Object first = list.get(0);
                    if (first != null) {
                        Class<?> mc = first.getClass();
                        if (cachedMatchClass != mc) {
                            fMatchStPos = findField(mc, "stPos");
                            fMatchCourse = findField(mc, "course");
                            cachedMatchClass = mc;
                        }
                        Object stPos = fMatchStPos != null ? fMatchStPos.get(first) : null;
                        double[] ll = readCoord(stPos);
                        if (ll != null) {
                            float course = fMatchCourse != null ? fMatchCourse.getFloat(first) : 0.0f;
                            return new double[] { ll[0], ll[1], course };
                        }
                    }
                }
            }
        }
        if (fLocMatchRoadPos != null) {
            double[] roadLL = readCoord(fLocMatchRoadPos.get(locInfo));
            if (roadLL != null) {
                float course = fLocMatchRoadCourse != null ? fLocMatchRoadCourse.getFloat(locInfo) : 0.0f;
                return new double[] { roadLL[0], roadLL[1], course };
            }
        }
        if (fLocGpsPos != null) {
            double[] gpsLL = readCoord(fLocGpsPos.get(locInfo));
            if (gpsLL != null) {
                float course = fLocGpsCourse != null ? fLocGpsCourse.getFloat(locInfo) : 0.0f;
                return new double[] { gpsLL[0], gpsLL[1], course };
            }
        }
        return null;
    }

    private static double[] readCoord(Object coord) throws Exception {
        if (coord == null) {
            return null;
        }
        Class<?> c = coord.getClass();
        if (cachedCoordClass != c) {
            fCoordLon = findField(c, "lon");
            fCoordLat = findField(c, "lat");
            cachedCoordClass = c;
        }
        if (fCoordLon == null || fCoordLat == null) {
            return null;
        }
        double lon = fCoordLon.getDouble(coord);
        double lat = fCoordLat.getDouble(coord);
        if (!isValidCoord(lon, lat)) {
            return null;
        }
        return new double[] { lon, lat };
    }

    private static long extractTickTimeMs(Object locInfo, long fallbackMs) {
        try {
            if (fLocGpsDatetime == null) {
                return fallbackMs;
            }
            Object dt = fLocGpsDatetime.get(locInfo);
            if (dt == null) {
                return fallbackMs;
            }
            if (!kc0Inited) {
                Class<?> utilCls = Class.forName("spi.kc0");
                kc0ToMillis = utilCls.getMethod("q", dt.getClass());
                kc0Inited = true;
            }
            if (kc0ToMillis != null) {
                Object ms = kc0ToMillis.invoke(null, dt);
                if (ms instanceof Long && ((Long) ms).longValue() > 0L) {
                    return ((Long) ms).longValue();
                }
            }
        } catch (Throwable ignored) {
        }
        return fallbackMs;
    }

    private static Field findField(Class<?> cls, String name) {
        try {
            return cls.getField(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findDeclaredFieldInHierarchy(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            try {
                return cur.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    private static void logI(String msg) {
        try {
            Log.i(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    private static void logW(String msg) {
        try {
            Log.w(TAG, msg);
        } catch (Throwable ignored) {
        }
    }
}
