package com.autonavi.portable;

import android.content.SharedPreferences;
import com.autonavi.portable.PortableTripTracker.CruiseSampleActions;
import com.autonavi.portable.PortableTripTracker.Decision;
import com.autonavi.portable.PortableTripTracker.FinalTripCommitter;
import com.autonavi.portable.PortableTripTracker.NativeDispatch;
import com.autonavi.portable.PortableTripTracker.NaviTrackCloser;
import com.autonavi.portable.PortableTripTracker.PendingAction;
import com.autonavi.portable.PortableTripTracker.PendingDispatchInvoker;
import com.autonavi.portable.PortableTripTracker.SharePrefSupplier;
import com.autonavi.portable.PortableTripTracker.SnapshotPersister;
import com.autonavi.portable.PortableTripTracker.StateMachine;
import com.autonavi.portable.PortableTripTracker.TrackCleaner;
import com.autonavi.portable.PortableTripTracker.TrackNameResolver;
import com.autonavi.portable.PortableTripTracker.TripBeanLoader;
import com.autonavi.portable.PortableTripTracker.TripListSnapshot;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 针对 PortableTripTracker 巡航状态机、双线程同步重入无死锁与写删互斥、逆地理最终写库一致性、
 * RECOVER 跨请求迟到保护、SP 恢复真阳性、启动失败交错、导航关开关补偿及最快点重映射的纯 JVM 回归测试。
 */
public final class TripTrackerTest {
    private static void writeDummyFile(File file) throws Exception {
        FileOutputStream fos = new FileOutputStream(file);
        try {
            fos.write(new byte[] { 1, 2, 3, 4 });
        } finally {
            fos.close();
        }
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " expected=" + expected + " actual=" + actual);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static Decision startCruise(StateMachine sm, long elapsedStart, long wallStart) {
        Decision first = sm.onSample(true, 113.9, 22.5, 10.0, 90.0f, 12.0f, 5.0f,
                wallStart, elapsedStart, wallStart, true, false);
        assertEq(PortableTripTracker.ACTION_NONE, first.action, "first moving sample should wait confirmation");
        Decision second = sm.onSample(true, 113.901, 22.501, 10.0, 90.0f, 14.0f, 5.0f,
                wallStart + 1000L, elapsedStart + 1000L, wallStart + 1000L, true, false);
        assertEq(PortableTripTracker.ACTION_START, second.action, "second moving sample should start cruise");
        return second;
    }

    public static void main(String[] args) throws Exception {
        testStartAndParkSettle();
        testParkGearReleaseResetsTimer();
        testRedLightAndLongStopSettle();
        testGarageSignalLossSettle();
        testSleepGapFreezesOldSampleAcrossMultipleWakeFrames();
        testMultiNaviSessionOwnershipAndLeakFreeRelease();
        testConcurrentReentrantNoDeadlockAndFinalCommitConsistency();
        testStartFailedInterleaveAndCleanupFailureCheck();
        testStartupRecoverySpGuardAndCacheRecoveryTruePositive();
        testRecoverTimeoutLateStatusForceRetryAndServiceNotReady();
        testSwitchDisableFailureCompensationAndAtomicRestart();
        testAbnormalSamplesResetStartConfirmation();
        testContinueTrackSelectionSharedWithProduction();
        testTripListSnapshotAtomicPublishAndPageStateRelease();
        testDepthInfoSanitizeRemapsFastestIndexAndZipDetection();
        testReflectiveLocExtractionAndAverageSpeed();
        System.out.println("TripTrackerTest PASSED");
    }

    private static void testStartAndParkSettle() {
        StateMachine sm = new StateMachine();
        Decision d0 = sm.onSample(true, 0.0, 0.0, 0.0, 0.0f, 20.0f, 5.0f, 1000L, 0L, 1000L, true, false);
        assertEq(PortableTripTracker.ACTION_NONE, d0.action, "zero coord must not start");
        Decision dSpike = sm.onSample(true, 113.9, 22.5, 10.0, 90.0f, 20.0f, 5.0f, 2000L, 1000L, 2000L, true, false);
        assertEq(PortableTripTracker.ACTION_NONE, dSpike.action, "single spike must not start");
        Decision dSlow = sm.onSample(true, 113.9, 22.5, 10.0, 90.0f, 2.0f, 5.0f, 3000L, 2000L, 3000L, true, false);
        assertEq(PortableTripTracker.ACTION_NONE, dSlow.action, "drop below threshold resets candidate");

        Decision dStart = startCruise(sm, 0L, 1_700_000_000_000L);
        assertTrue(PortableTripTracker.isCruiseTrackFile(dStart.fileName), "cruise filename suffix");

        Decision p0 = sm.onSample(true, 113.91, 22.51, 10.0, 90.0f, 0.0f, 5.0f,
                1_700_000_060_000L, 60_000L, 1_700_000_060_000L, true, true);
        assertEq(PortableTripTracker.ACTION_NONE, p0.action, "park t=0");
        Decision p4 = sm.onSample(true, 113.91, 22.51, 10.0, 90.0f, 0.0f, 5.0f,
                1_700_000_064_000L, 64_000L, 1_700_000_064_000L, true, true);
        assertEq(PortableTripTracker.ACTION_NONE, p4.action, "park t=4s");
        Decision p5 = sm.onSample(true, 113.91, 22.51, 10.0, 90.0f, 0.0f, 5.0f,
                1_700_000_065_000L, 65_000L, 1_700_000_065_000L, true, true);
        assertEq(PortableTripTracker.ACTION_CLOSE, p5.action, "park t=5s settles");
        assertEq(dStart.fileName, p5.fileName, "closed cruise filename matches");
        assertEq(null, sm.getActiveCruiseFile(), "active file cleared after park settle");
    }

    private static void testParkGearReleaseResetsTimer() {
        StateMachine sm = new StateMachine();
        startCruise(sm, 1_000L, 1_700_000_000_000L);
        sm.onSample(true, 113.91, 22.51, 0.0, 0.0f, 0.0f, 5.0f, 1_700_000_010_000L, 10_000L, 1_700_000_010_000L, true, true);
        sm.onSample(true, 113.91, 22.51, 0.0, 0.0f, 0.0f, 5.0f, 1_700_000_014_000L, 14_000L, 1_700_000_014_000L, true, true);
        sm.onSample(true, 113.92, 22.52, 0.0, 0.0f, 15.0f, 5.0f, 1_700_000_016_000L, 16_000L, 1_700_000_016_000L, true, false);
        sm.onSample(true, 113.93, 22.53, 0.0, 0.0f, 0.0f, 5.0f, 1_700_000_020_000L, 20_000L, 1_700_000_020_000L, true, true);
        Decision p3 = sm.onSample(true, 113.93, 22.53, 0.0, 0.0f, 0.0f, 5.0f, 1_700_000_023_000L, 23_000L, 1_700_000_023_000L, true, true);
        assertEq(PortableTripTracker.ACTION_NONE, p3.action, "park timer must reset after driving in D gear");
    }

    private static void testRedLightAndLongStopSettle() {
        StateMachine sm = new StateMachine();
        Decision start = startCruise(sm, 10_000L, 1_700_000_100_000L);
        sm.onSample(true, 113.9, 22.5, 0.0, 0.0f, 0.0f, 5.0f, 1_700_000_120_000L, 30_000L, 1_700_000_120_000L, true, false);
        Decision wait120 = sm.onSample(true, 113.9, 22.5, 0.0, 0.0f, 0.5f, 5.0f, 1_700_000_240_000L, 150_000L, 1_700_000_240_000L, true, false);
        assertEq(PortableTripTracker.ACTION_NONE, wait120.action, "120s red light must not split");
        sm.onSample(true, 113.91, 22.5, 0.0, 0.0f, 25.0f, 5.0f, 1_700_000_250_000L, 160_000L, 1_700_000_250_000L, true, false);
        sm.onSample(true, 113.92, 22.5, 0.0, 0.0f, 0.0f, 5.0f, 1_700_000_260_000L, 170_000L, 1_700_000_260_000L, true, false);
        sm.onSample(true, 113.92, 22.5, 0.0, 0.0f, 0.0f, 5.0f, 1_700_000_350_000L, 260_000L, 1_700_000_350_000L, true, false);
        Decision stop180 = sm.onSample(true, 113.92, 22.5, 0.0, 0.0f, 0.0f, 5.0f, 1_700_000_440_000L, 350_000L, 1_700_000_440_000L, true, false);
        assertEq(PortableTripTracker.ACTION_CLOSE, stop180.action, "180s stop settles without P gear");
        assertEq(start.fileName, stop180.fileName, "same cruise file closed");
    }

    private static void testGarageSignalLossSettle() {
        StateMachine sm = new StateMachine();
        Decision start = startCruise(sm, 1_000L, 1_700_000_000_000L);
        Decision g0 = sm.onSample(false, Double.NaN, Double.NaN, 0.0, 0.0f, Float.NaN, 0.0f,
                1_700_000_020_000L, 20_000L, 1_700_000_020_000L, true, true);
        assertEq(PortableTripTracker.ACTION_NONE, g0.action, "garage P t=0");
        Decision g5 = sm.onSample(false, Double.NaN, Double.NaN, 0.0, 0.0f, Float.NaN, 0.0f,
                1_700_000_025_000L, 25_000L, 1_700_000_025_000L, true, true);
        assertEq(PortableTripTracker.ACTION_CLOSE, g5.action, "garage signal loss must still settle on P gear");
        assertEq(start.fileName, g5.fileName, "garage settled file matches");
    }

    private static void testSleepGapFreezesOldSampleAcrossMultipleWakeFrames() {
        StateMachine sm = new StateMachine();
        Decision first = startCruise(sm, 10_000L, 1_700_000_000_000L);
        double oldLon = sm.getLatestLon();
        double oldLat = sm.getLatestLat();
        long oldTick = sm.getLatestTickTimeMs();

        Decision wake1 = sm.onSample(true, 114.8, 23.4, 10.0, 0.0f, 30.0f, 5.0f,
                1_700_020_000_000L, 20_010_000L, 1_700_020_000_000L, true, false);
        assertEq(PortableTripTracker.ACTION_CLOSE, wake1.action, "long sleep gap closes previous trip");
        assertEq(first.fileName, wake1.fileName, "old trip closed after sleep");
        sm.beginPendingRequest(wake1.fileName, PortableTripTracker.PENDING_MODE_CLOSE, 20_010_000L);

        for (int i = 0; i < 5; i++) {
            long t = 20_011_000L + i * 6_000L;
            sm.recordPendingFailure(wake1.fileName, t);
            Decision wakeNext = sm.onSample(true, 115.1 + i * 0.01, 23.9, 10.0, 0.0f, 45.0f, 5.0f,
                    1_700_020_001_000L + i * 6_000L, t, 1_700_020_001_000L + i * 6_000L, true, false);
            assertEq(PortableTripTracker.ACTION_NONE, wakeNext.action, "pending close blocks wake frame #" + (i + 2));
            assertTrue(Math.abs(sm.getLatestLon() - oldLon) < 1e-9, "old lon frozen during pending #" + (i + 2));
            assertTrue(Math.abs(sm.getLatestLat() - oldLat) < 1e-9, "old lat frozen during pending #" + (i + 2));
            assertEq(Long.valueOf(oldTick), Long.valueOf(sm.getLatestTickTimeMs()),
                    "old tickTime frozen during pending #" + (i + 2));
        }
    }

    private static void testMultiNaviSessionOwnershipAndLeakFreeRelease() {
        StateMachine sm = new StateMachine();
        Object naviA = new Object();
        Object naviB = new Object();

        Decision start = startCruise(sm, 1_000L, 1_700_000_000_000L);
        Decision enterA = sm.enterNavi(naviA);
        assertEq(PortableTripTracker.ACTION_CLOSE, enterA.action, "enterNavi A closes cruise");
        assertEq(start.fileName, enterA.fileName, "closed cruise matches");
        assertTrue(sm.isActiveNaviOwner(naviA), "owner is A");

        sm.enterNavi(naviB);
        assertTrue(!sm.exitNavi(naviA), "stale exitNavi A ignored");
        assertTrue(!sm.onNaviOwnerDestroyed(naviA), "stale destroy A must not unregister B getter");
        assertTrue(sm.isActiveNaviOwner(naviB), "owner still B");

        assertTrue(sm.exitNavi(naviB), "exitNavi B succeeds");
        assertTrue(!sm.onNaviOwnerDestroyed(naviA), "stale A still cannot unregister after B exit");
        assertTrue(sm.onNaviOwnerDestroyed(naviB), "normal B destroy can unregister");
        assertEq(null, sm.getLastNaviOwnerForTest(), "lastNaviOwner cleared after B destroy");
        assertTrue(!sm.onNaviOwnerDestroyed(naviB), "second B destroy does not double unregister");

        Object naviC = new Object();
        sm.enterNavi(naviC);
        sm.exitNavi(naviC);
        startCruise(sm, 70_000L, 1_700_000_070_000L);
        assertTrue(!sm.onNaviOwnerDestroyed(naviC), "destroy must not unregister while cruise active");
        assertEq(null, sm.getLastNaviOwnerForTest(), "lastNaviOwner strong ref released even when cruise active");
    }

    public static final class FakeTripBean {
        private String startPoiName;
        private String endPoiName;
        private String maxSpeedPoiName;

        public String getStartPoiName() {
            return startPoiName;
        }

        public void setStartPoiName(String s) {
            this.startPoiName = s;
        }

        public String getEndPoiName() {
            return endPoiName;
        }

        public void setEndPoiName(String s) {
            this.endPoiName = s;
        }

        public String getMaxSpeedPoiName() {
            return maxSpeedPoiName;
        }

        public void setMaxSpeedPoiName(String s) {
            this.maxSpeedPoiName = s;
        }
    }

    /**
     * 真双线程同步重入无死锁 + 结算写删互斥 + 逆地理最终写库一致性回归测试：
     * 1) 线程 A 持 CRUISE_SETTLE_LOCK 写入基础快照并等待确认；线程 B 经锁外派发调用原生关闭并同步重入
     *    cleanupRejectedTrackCore -> 证明 CRUISE_SETTLE_LOCK 确实阻塞 B 且 ThreadMXBean 零死锁，最终零误删；
     * 2) 基础快照落库成功后，后续逆地理 commitFinalTripRecordCore 放行补全真实地名；
     * 3) 基础快照落库失败后另一路拒绝清理完成，后续逆地理 commitFinalTripRecordCore 被拦截绝不复活僵尸记录。
     */
    private static void testConcurrentReentrantNoDeadlockAndFinalCommitConsistency() throws Exception {
        PortableTripTracker.resetForTest();
        try {
            StateMachine global = PortableTripTracker.getStateForTest();
            final String fileB = "1700000000000_1_cruise";
            global.beginPendingRequest(fileB, PortableTripTracker.PENDING_MODE_CLOSE, 10_000L);

            final CountDownLatch snapshotEnteredLock = new CountDownLatch(1);
            final CountDownLatch reentrantStarted = new CountDownLatch(1);
            final CountDownLatch allowSnapshotFinish = new CountDownLatch(1);
            final AtomicInteger deleteCalls = new AtomicInteger(0);
            final AtomicBoolean cleanupEnteredWhileSnapshotHeld = new AtomicBoolean(false);
            final AtomicBoolean snapshotOk = new AtomicBoolean(false);
            final FakeTripBean bean = new FakeTripBean();

            Thread threadSnapshot = new Thread(new Runnable() {
                @Override
                public void run() {
                    boolean ok = PortableTripTracker.persistBasicTripSnapshotCore(fileB, bean, new SnapshotPersister() {
                        @Override
                        public boolean persist(String key, Object b) throws InterruptedException {
                            snapshotEnteredLock.countDown();
                            allowSnapshotFinish.await(2, TimeUnit.SECONDS);
                            return true;
                        }
                    });
                    snapshotOk.set(ok);
                }
            }, "test-snapshot");

            final NativeDispatch powerDownDispatch = PortableTripTracker.preparePendingRetryLocked(10_500L, true);
            assertTrue(powerDownDispatch != null && fileB.equals(powerDownDispatch.fileName),
                    "force CLOSE retry prepared outside lock");

            Thread threadPowerDown = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        snapshotEnteredLock.await(2, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    PortableTripTracker.executePendingDispatchOutsideLock(
                            powerDownDispatch, new PendingDispatchInvoker() {
                                @Override
                                public int invoke(int mode, String fileName) {
                                    reentrantStarted.countDown();
                                    // 原生关闭同步重入拒绝清理回调：若仍持 TRACK_LOCK 将与 threadSnapshot 死锁
                                    PortableTripTracker.cleanupRejectedTrackCore(fileName, -1, new TrackCleaner() {
                                        @Override
                                        public boolean cleanup(String key) {
                                            if (allowSnapshotFinish.getCount() > 0) {
                                                cleanupEnteredWhileSnapshotHeld.set(true);
                                            }
                                            deleteCalls.incrementAndGet();
                                            return true;
                                        }
                                    });
                                    return 0;
                                }
                            });
                }
            }, "test-powerdown");

            threadSnapshot.start();
            threadPowerDown.start();
            assertTrue(reentrantStarted.await(2, TimeUnit.SECONDS), "powerdown thread entered reentrant callback");
            // 给 threadPowerDown 片刻尝试获取 CRUISE_SETTLE_LOCK，验证它被阻塞且未与快照线程死锁
            Thread.sleep(50L);
            assertTrue(!cleanupEnteredWhileSnapshotHeld.get(), "cleanup must be blocked while snapshot holds settle lock");
            allowSnapshotFinish.countDown();

            threadSnapshot.join(3_000L);
            threadPowerDown.join(3_000L);
            ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
            long[] deadlocked = mxBean.findMonitorDeadlockedThreads();
            assertEq(null, deadlocked, "no monitor deadlock under synchronous reentrant callback");
            assertTrue(!threadSnapshot.isAlive() && !threadPowerDown.isAlive(), "both threads completed cleanly");
            assertTrue(snapshotOk.get(), "snapshot persisted successfully");
            assertEq(0, deleteCalls.get(), "reentrant cleanup after saved snapshot must perform zero deletes");
            assertEq(null, global.getPendingCloseFile(), "pending B cleared after snapshot confirm");

            // 1) 基础快照成功后，逆地理异步补全真实地名（commitFinalTripRecordCore）必须放行
            final AtomicInteger finalWriteCalls = new AtomicInteger(0);
            int geocodeRet = PortableTripTracker.commitFinalTripRecordCore(fileB, "{\"end\":\"RealRoad\"}",
                    new FinalTripCommitter() {
                        @Override
                        public int commit(String fileName, String json) {
                            finalWriteCalls.incrementAndGet();
                            return 0;
                        }
                    });
            assertEq(0, geocodeRet, "geocode enrichment after saved basic snapshot must succeed");
            assertEq(1, finalWriteCalls.get(), "final committer invoked for saved snapshot enrichment");

            // 2) 基础快照失败 -> 另一路拒绝清理完成 -> 随后异步逆地理企图写库必须被拦截（绝不复活无轨迹僵尸记录）
            String fileC = "1700000222000_1_cruise";
            global.beginPendingRequest(fileC, PortableTripTracker.PENDING_MODE_CLOSE, 30_000L);
            boolean snapFail = PortableTripTracker.persistBasicTripSnapshotCore(fileC, new FakeTripBean(),
                    new SnapshotPersister() {
                        @Override
                        public boolean persist(String key, Object b) {
                            return false;
                        }
                    });
            assertTrue(!snapFail && fileC.equals(global.getPendingCloseFile()),
                    "failed snapshot keeps fileC pending");

            boolean cleanedC = PortableTripTracker.cleanupRejectedTrackCore(fileC, 0, new TrackCleaner() {
                @Override
                public boolean cleanup(String key) {
                    return true;
                }
            });
            assertTrue(cleanedC && global.getPendingCloseFile() == null, "rejected cleanup finished fileC");

            int zombieRet = PortableTripTracker.commitFinalTripRecordCore(fileC, "{\"end\":\"Zombie\"}",
                    new FinalTripCommitter() {
                        @Override
                        public int commit(String fileName, String json) {
                            finalWriteCalls.incrementAndGet();
                            return 0;
                        }
                    });
            assertTrue(zombieRet != 0, "final geocode write blocked after rejected cleanup");
            assertEq(1, finalWriteCalls.get(), "rejected cruise must never resurrect into 0x193");
        } finally {
            PortableTripTracker.resetForTest();
        }
    }

    /** 验证启动失败与下电关闭交错不误清 SP，以及清理失败（服务未就绪/删文件失败）不误报完成。 */
    private static void testStartFailedInterleaveAndCleanupFailureCheck() throws Exception {
        PortableTripTracker.resetForTest();
        try {
            StateMachine global = PortableTripTracker.getStateForTest();
            Decision started = startCruise(global, 50_000L, 1_700_000_050_000L);
            Decision closed = global.finishNow();
            global.beginPendingRequest(closed.fileName, PortableTripTracker.PENDING_MODE_CLOSE, 52_000L);

            final String[] fakeSp = new String[] { closed.fileName };
            final int[] unregCalls = new int[1];
            boolean aborted = PortableTripTracker.handleCruiseStartFailed(closed.fileName, new Runnable() {
                @Override
                public void run() {
                    fakeSp[0] = null;
                }
            }, new Runnable() {
                @Override
                public void run() {
                    unregCalls[0]++;
                }
            });
            assertTrue(!aborted, "late startFailed ignored once file moved to pending close");
            assertEq(closed.fileName, fakeSp[0], "SP recovery marker preserved after late startFailed");
            assertEq(closed.fileName, global.getPendingCloseFile(), "CLOSE pending intact");
            assertEq(0, unregCalls[0], "getter not unregistered while pending close");

            // 清理回调返回 false（例如服务未就绪或删文件失败）绝不得误确认解除 pending
            boolean failedClean = PortableTripTracker.cleanupRejectedTrackCore(closed.fileName, -1, new TrackCleaner() {
                @Override
                public boolean cleanup(String key) {
                    return false;
                }
            });
            assertTrue(!failedClean, "failed cleanup returns false");
            assertEq(closed.fileName, global.getPendingCloseFile(), "failed cleanup must not clear pending");

            // 经真实 cleanupRejectedTrack 入口：删库返回 RESULT_SERVICE_NOT_READY 或抛异常时必须保留磁盘轨迹文件
            File tmpDir = File.createTempFile("trip-cleanup-guard", "");
            assertTrue(tmpDir.delete() && tmpDir.mkdir(), "create temp dir for cleanup guard");
            File rawTrack = new File(tmpDir, closed.fileName);
            File zipTrack = new File(tmpDir, closed.fileName + ".zip");
            try {
                writeDummyFile(rawTrack);
                writeDummyFile(zipTrack);
                Object notReadyModel = new Object() {
                    @SuppressWarnings("unused")
                    public int delBehaviorData(int type, String id, int syncMode) {
                        return PortableTripTracker.RESULT_SERVICE_NOT_READY;
                    }
                };
                PortableTripTracker.cleanupRejectedTrack(notReadyModel, tmpDir.getAbsolutePath(), closed.fileName, 0);
                assertTrue(rawTrack.exists() && zipTrack.exists(),
                        "service-not-ready db delete must preserve raw and zip track files");
                assertEq(closed.fileName, global.getPendingCloseFile(),
                        "service-not-ready db delete must preserve pending");

                Object throwingModel = new Object() {
                    @SuppressWarnings("unused")
                    public int delBehaviorData(int type, String id, int syncMode) {
                        throw new IllegalStateException("db unavailable");
                    }
                };
                PortableTripTracker.cleanupRejectedTrack(throwingModel, tmpDir.getAbsolutePath(), closed.fileName, 0);
                assertTrue(rawTrack.exists() && zipTrack.exists(),
                        "throwing db delete must preserve raw and zip track files");
                assertEq(closed.fileName, global.getPendingCloseFile(),
                        "throwing db delete must preserve pending");
            } finally {
                rawTrack.delete();
                zipTrack.delete();
                tmpDir.delete();
            }

            // 活跃巡航期间启动失败则正常回滚并清 SP
            PortableTripTracker.onCruiseCloseCallback(closed.fileName, 0, true);
            Decision started2 = startCruise(global, 70_000L, 1_700_000_070_000L);
            fakeSp[0] = started2.fileName;
            boolean abortedActive = PortableTripTracker.handleCruiseStartFailed(started2.fileName, new Runnable() {
                @Override
                public void run() {
                    fakeSp[0] = null;
                }
            }, new Runnable() {
                @Override
                public void run() {
                    unregCalls[0]++;
                }
            });
            assertTrue(abortedActive && fakeSp[0] == null && unregCalls[0] == 1,
                    "active cruise rolled back and SP cleared on startFailed");
        } finally {
            PortableTripTracker.resetForTest();
        }
    }

    public static final class FakeMapSharePref {
        public SharedPreferences a;
    }

    /** 真阳性 SP 恢复保护与生产缓存初始化链重试测试（移除任意一项保护立即红灯）。 */
    private static void testStartupRecoverySpGuardAndCacheRecoveryTruePositive() throws Exception {
        PortableTripTracker.resetForTest();
        try {
            // 1) 直接走生产 ensureSharePreferenceWithSupplierLocked：首次 a==null 不锁死，补齐后可恢复读取
            final FakeMapSharePref spHolder = new FakeMapSharePref();
            SharedPreferences firstRead = PortableTripTracker.ensureSharePreferenceWithSupplierLocked(
                    new SharePrefSupplier() {
                        @Override
                        public Object createSp() {
                            return spHolder;
                        }
                    });
            assertEq(null, firstRead, "null raw prefs does not falsely populate cache");

            SharedPreferences fakeRaw = (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[] { SharedPreferences.class },
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            return null;
                        }
                    });
            spHolder.a = fakeRaw;
            SharedPreferences secondRead = PortableTripTracker.ensureSharePreferenceWithSupplierLocked(
                    new SharePrefSupplier() {
                        @Override
                        public Object createSp() {
                            return spHolder;
                        }
                    });
            assertTrue(secondRead == fakeRaw, "second call recovers raw SharedPreferences after partial failure");

            // 2) startupRecoveryChecked == false 时，即便启动替身返回成功也零起步、绝不覆盖旧 SP 标记
            final String[] persistedSp = new String[] { "1699000000000_1_cruise" };
            final int[] startCalls = new int[1];
            CruiseSampleActions succeedingActions = new CruiseSampleActions() {
                @Override
                public boolean startCruise(String fileName) {
                    startCalls[0]++;
                    return true;
                }

                @Override
                public void savePersistedFile(String fileName) {
                    persistedSp[0] = fileName;
                }

                @Override
                public void unregisterGetter() {
                }

                @Override
                public NativeDispatch prepareClose(String fileName, long elapsedMs) {
                    return PortableTripTracker.prepareCloseLocked(fileName, elapsedMs);
                }
            };

            PortableTripTracker.setStartupRecoveryCheckedForTest(false);
            PortableTripTracker.dispatchLocSampleLocked(
                    true, 113.91, 22.51, 10.0, 90.0f, 40.0f, 5.0f,
                    1_700_000_001_000L, 1_000L, 1_700_000_001_000L, true, false, succeedingActions);
            PortableTripTracker.dispatchLocSampleLocked(
                    true, 113.92, 22.52, 10.0, 90.0f, 45.0f, 5.0f,
                    1_700_000_002_000L, 2_000L, 1_700_000_002_000L, true, false, succeedingActions);
            assertEq(0, startCalls[0], "must not start cruise before startup recovery check completes");
            assertEq("1699000000000_1_cruise", persistedSp[0], "existing SP recovery marker must remain untouched");

            PortableTripTracker.setStartupRecoveryCheckedForTest(true);
            PortableTripTracker.dispatchLocSampleLocked(
                    true, 113.91, 22.51, 10.0, 90.0f, 40.0f, 5.0f,
                    1_700_000_003_000L, 3_000L, 1_700_000_003_000L, true, false, succeedingActions);
            PortableTripTracker.dispatchLocSampleLocked(
                    true, 113.92, 22.52, 10.0, 90.0f, 45.0f, 5.0f,
                    1_700_000_004_000L, 4_000L, 1_700_000_004_000L, true, false, succeedingActions);
            assertEq(1, startCalls[0], "cruise starts once startup recovery check completed");
            assertTrue(!"1699000000000_1_cruise".equals(persistedSp[0])
                    && PortableTripTracker.isCruiseTrackFile(persistedSp[0]), "new cruise persisted to SP");
        } finally {
            PortableTripTracker.resetForTest();
        }
    }

    /**
     * 验证恢复调度全闭环：
     * 1) 在途 RECOVER 期间高频 force=true 经真实派发入口绝不重复提交或重置超时；
     * 2) 同文件迟到 confirmed=false 与迟到非空深度 status==-1 均不得提前终止或删毁当前恢复文件；
     * 3) 连续 5 次受理后无回调精确超时放弃；
     * 4) 同步回调 + 非零返回严格计 1 次，且 RESULT_SERVICE_NOT_READY 不耗次数。
     */
    private static void testRecoverTimeoutLateStatusForceRetryAndServiceNotReady() {
        PortableTripTracker.resetForTest();
        try {
            StateMachine global = PortableTripTracker.getStateForTest();
            String recoverFile = "1700000100000_1_cruise";
            final int[] obtainCalls = new int[1];
            PendingDispatchInvoker silentObtain = new PendingDispatchInvoker() {
                @Override
                public int invoke(int mode, String fileName) {
                    assertEq(PortableTripTracker.PENDING_MODE_RECOVER, mode, "must invoke RECOVER mode");
                    obtainCalls[0]++;
                    return 0;
                }
            };

            long now = 1_000L;
            long req1 = global.beginPendingRequest(recoverFile, PortableTripTracker.PENDING_MODE_RECOVER, now);
            PortableTripTracker.executePendingDispatchOutsideLock(
                    new NativeDispatch(PortableTripTracker.PENDING_MODE_RECOVER, recoverFile, req1, now), silentObtain);
            assertEq(1, obtainCalls[0], "initial obtain dispatched");

            // 1s..4s 期间反复按 force=true（等价高频 onPowerDown）轮询与派发：零额外提交
            for (int sec = 1; sec <= 4; sec++) {
                NativeDispatch forced = PortableTripTracker.preparePendingRetryLocked(now + sec * 1_000L, true);
                PortableTripTracker.executePendingDispatchOutsideLock(forced, silentObtain);
            }
            assertEq(1, obtainCalls[0], "force=true during in-flight window sends zero duplicate obtains");

            // 推进 4 次超时，触发第 5 次有效恢复请求
            for (int i = 0; i < 4; i++) {
                now += PortableTripTracker.CLOSE_RETRY_BACKOFF_MS;
                NativeDispatch retry = PortableTripTracker.preparePendingRetryLocked(now, false);
                assertTrue(retry != null && retry.mode == PortableTripTracker.PENDING_MODE_RECOVER,
                        "timeout #" + (i + 1) + " prepares next recover dispatch");
                PortableTripTracker.executePendingDispatchOutsideLock(retry, silentObtain);
            }
            assertEq(5, obtainCalls[0], "5th recover request dispatched");
            assertEq(4, global.getRecoverAttempts(), "4 prior timeouts recorded");

            // 第 5 次刚发出后收到上一轮迟到的异步 confirmed=false 与非空深度 status==-1：均不得删除或终止第 5 次恢复
            PortableTripTracker.onCruiseCloseCallback(recoverFile, -1, false);
            assertTrue(PortableTripTracker.shouldSettleRecoveredCruise(recoverFile),
                    "late async confirmed=false preserves 5th recover attempt");

            final int[] deleteOnLateStatus = new int[1];
            boolean deletedOnLateStatus = PortableTripTracker.cleanupRejectedTrackCore(
                    recoverFile, -1, new TrackCleaner() {
                        @Override
                        public boolean cleanup(String key) {
                            deleteOnLateStatus[0]++;
                            return true;
                        }
                    });
            assertTrue(!deletedOnLateStatus && deleteOnLateStatus[0] == 0,
                    "late status==-1 in RECOVER mode must not delete file");
            assertTrue(PortableTripTracker.shouldSettleRecoveredCruise(recoverFile),
                    "5th recover attempt still active after late status==-1");

            // 第 5 次到期仍无回调时最终精准超时放弃
            now += PortableTripTracker.CLOSE_RETRY_BACKOFF_MS;
            assertEq(null, PortableTripTracker.preparePendingRetryLocked(now, false),
                    "5th timeout abandons without issuing 6th obtain");
            assertEq(null, global.getPendingCloseFile(), "pending cleared after 5th timeout");
            assertEq(5, obtainCalls[0], "exact 5 obtain calls total");

            // 同一次请求既同步回调 confirmed=false 又同步返回 -1：通过生产派发核心严格计 1 次，满 5 次放弃
            for (int i = 1; i <= PortableTripTracker.MAX_RECOVER_ATTEMPTS; i++) {
                final long t = 100_000L + i * 10_000L;
                long req = global.beginPendingRequest(recoverFile, PortableTripTracker.PENDING_MODE_RECOVER, t);
                PortableTripTracker.executePendingDispatchOutsideLock(
                        new NativeDispatch(PortableTripTracker.PENDING_MODE_RECOVER, recoverFile, req, t),
                        new PendingDispatchInvoker() {
                            @Override
                            public int invoke(int mode, String fileName) {
                                PortableTripTracker.onCruiseCloseCallback(fileName, -1, false);
                                return -1;
                            }
                        });
                if (i < PortableTripTracker.MAX_RECOVER_ATTEMPTS) {
                    assertTrue(recoverFile.equals(global.getPendingCloseFile())
                            && global.getRecoverAttempts() == i, "dedup count=" + i);
                } else {
                    assertEq(null, global.getPendingCloseFile(), "abandoned on 5th distinct request");
                }
            }

            // 底层服务暂未就绪（RESULT_SERVICE_NOT_READY）：通过生产派发核心不消耗恢复次数
            PendingDispatchInvoker notReadyInvoker = new PendingDispatchInvoker() {
                @Override
                public int invoke(int mode, String fileName) {
                    return PortableTripTracker.RESULT_SERVICE_NOT_READY;
                }
            };
            for (int i = 0; i < 8; i++) {
                long t = 200_000L + i * 6_000L;
                long req = global.beginPendingRequest(recoverFile, PortableTripTracker.PENDING_MODE_RECOVER, t);
                PortableTripTracker.executePendingDispatchOutsideLock(
                        new NativeDispatch(PortableTripTracker.PENDING_MODE_RECOVER, recoverFile, req, t),
                        notReadyInvoker);
            }
            assertEq(0, global.getRecoverAttempts(), "service not ready consumes zero attempts");
            assertEq(recoverFile, global.getPendingCloseFile(), "recover target preserved until service ready");
        } finally {
            PortableTripTracker.resetForTest();
        }
    }

    public static class FakeBaseNaviPresenter {
        public Object mContext = "fake-ctx";
        public Object mRouteCarResultData = new Object() {
            @SuppressWarnings("unused")
            public Object getToPOI() {
                return "fake-to-poi";
            }
        };
    }

    public static final class FakeNaviPresenter extends FakeBaseNaviPresenter {
        public boolean isInvolvedCloseGpsTrack = false;
        private boolean isTripTrack = true;
        private String trackFileName = "1700000123456_1_devicecode";
    }

    private static void testSwitchDisableFailureCompensationAndAtomicRestart() {
        PortableTripTracker.resetForTest();
        try {
            FakeNaviPresenter navi = new FakeNaviPresenter();
            StateMachine global = PortableTripTracker.getStateForTest();
            global.enterNavi(navi);
            assertTrue(PortableTripTracker.canRestartNaviOwnerLocked(navi, navi.trackFileName, true),
                    "restart allowed before switch off");

            PortableTripTracker.onTripSwitchDisabled();
            assertTrue(global.isNaviSwitchDisabled(), "onTripSwitchDisabled marks navi switch disabled");
            assertTrue(!PortableTripTracker.canRestartNaviOwnerLocked(navi, navi.trackFileName, true),
                    "atomic restart blocked immediately after switch disabled");
            assertTrue(!navi.isInvolvedCloseGpsTrack && navi.isTripTrack,
                    "failed production close keeps compensation flags intact");

            final int[] attempts = new int[1];
            boolean falseRet = PortableTripTracker.stopNaviOwnerTrack(navi, new NaviTrackCloser() {
                @Override
                public boolean closeTrack(Object context, String fileName, Object toPoi) {
                    attempts[0]++;
                    return false;
                }
            });
            assertTrue(!falseRet && !navi.isInvolvedCloseGpsTrack && navi.isTripTrack,
                    "nonzero native return keeps compensation opportunity");

            final String[] closedName = new String[1];
            boolean ok = PortableTripTracker.stopNaviOwnerTrack(navi, new NaviTrackCloser() {
                @Override
                public boolean closeTrack(Object context, String fileName, Object toPoi) {
                    attempts[0]++;
                    closedName[0] = fileName;
                    assertEq("fake-ctx", context, "context forwarded");
                    assertEq("fake-to-poi", toPoi, "toPoi forwarded");
                    return true;
                }
            });
            assertTrue(ok && "1700000123456_1_devicecode".equals(closedName[0]), "compensation close succeeds");
            assertTrue(navi.isInvolvedCloseGpsTrack && !navi.isTripTrack, "flags locked after success");
            assertTrue(!PortableTripTracker.stopNaviOwnerTrack(navi, new NaviTrackCloser() {
                @Override
                public boolean closeTrack(Object context, String fileName, Object toPoi) {
                    attempts[0]++;
                    return true;
                }
            }), "subsequent close ignored after success");
            assertEq(2, attempts[0], "closeTrack not invoked after lock");
        } finally {
            PortableTripTracker.resetForTest();
        }
    }

    private static void testAbnormalSamplesResetStartConfirmation() {
        StateMachine sm = new StateMachine();
        assertEq(PortableTripTracker.ACTION_NONE,
                sm.onSample(true, 113.9, 22.5, 0.0, 0.0f, 20.0f, 5.0f, 1000L, 1000L, 1000L, true, false).action,
                "first valid candidate");
        assertEq(PortableTripTracker.ACTION_NONE,
                sm.onSample(false, 113.9, 22.5, 0.0, 0.0f, 40.0f, 5.0f, 2000L, 2000L, 2000L, true, false).action,
                "isUse!=1 resets candidate");
        assertEq(PortableTripTracker.ACTION_NONE,
                sm.onSample(true, 113.9, 22.5, 0.0, 0.0f, Float.POSITIVE_INFINITY, 5.0f, 3000L, 3000L, 3000L, true, false).action,
                "Infinity resets candidate");
        assertEq(PortableTripTracker.ACTION_NONE,
                sm.onSample(true, 113.9, 22.5, 0.0, 0.0f, 500.0f, 5.0f, 4000L, 4000L, 4000L, true, false).action,
                "500km/h resets candidate");
        assertEq(PortableTripTracker.ACTION_NONE,
                sm.onSample(true, 113.9, 22.5, 0.0, 0.0f, 35.0f, 5.0f, 5000L, 5000L, 5000L, true, false).action,
                "first valid after abnormal samples stays at 1");
        assertEq(PortableTripTracker.ACTION_START,
                sm.onSample(true, 113.901, 22.501, 0.0, 0.0f, 36.0f, 5.0f, 6000L, 6000L, 6000L, true, false).action,
                "second consecutive valid starts cruise");
    }

    private static void testContinueTrackSelectionSharedWithProduction() {
        String fallback = "1700000999000_1_devicecode";
        final Object[] raw = new Object[] {
                "1700000100000_1_devicecode",
                new RuntimeException("corrupted json"),
                "",
                null,
                "1700000200000_1_cruise"
        };
        TrackNameResolver resolver = new TrackNameResolver() {
            @Override
            public String resolveTrackNameAt(int index) throws Throwable {
                Object v = raw[index];
                if (v instanceof Throwable) {
                    throw (Throwable) v;
                }
                return (String) v;
            }
        };
        String picked = PortableTripTracker.selectValidContinueTrackFile(raw.length, resolver, fallback);
        assertEq("1700000100000_1_devicecode", picked, "shared resolver skips cruise/null/empty/corrupted json");

        String onlyInvalid = PortableTripTracker.selectValidContinueTrackFile(3, new TrackNameResolver() {
            @Override
            public String resolveTrackNameAt(int index) {
                return index == 2 ? "1700000200000_1_cruise" : (index == 1 ? "" : null);
            }
        }, fallback);
        assertEq(fallback, onlyInvalid, "fallback when only cruise or empty records exist");
    }

    private static void testTripListSnapshotAtomicPublishAndPageStateRelease() {
        PortableTripTracker.resetForTest();
        try {
            int[] rawIds = new int[] { 101, 102, 103, 104 };
            List<Object> items = new ArrayList<Object>();
            int[] alignedIds = PortableTripTracker.filterValidTripRecords(rawIds, new TripBeanLoader() {
                @Override
                public Object loadTripBeanById(int id) {
                    if (id == 102) {
                        throw new IllegalStateException("malformed json syntax");
                    }
                    if (id == 103) {
                        return null;
                    }
                    return "TripBean-" + id;
                }
            }, items);
            assertEq(2, items.size(), "both valid records preserved despite corrupted middle entries");
            assertEq("TripBean-101", items.get(0), "first valid item");
            assertEq("TripBean-104", items.get(1), "second valid item");
            assertEq(2, alignedIds.length, "parallel mMyTripIds compacted to exact match");
            assertEq(101, alignedIds[0], "aligned id[0] matches items[0]");
            assertEq(104, alignedIds[1], "aligned id[1] matches items[1]");

            Object pageA = new Object();
            TripListSnapshot snap10 = new TripListSnapshot(new int[] { 101, 104, 105 }, 10L);
            snap10.add("A");
            snap10.add("B");
            snap10.add("C");
            TripListSnapshot snap11 = new TripListSnapshot(new int[] { 104 }, 11L);
            snap11.add("B-updated");

            int[] accepted11 = PortableTripTracker.acceptTripListSnapshot(pageA, snap11);
            assertTrue(accepted11 != null && accepted11.length == 1 && accepted11[0] == 104,
                    "newer snapshot accepted on pageA");
            assertTrue(PortableTripTracker.hasTripListStateForTest(pageA), "pageA state tracked");
            assertEq(null, PortableTripTracker.acceptTripListSnapshot(pageA, snap10),
                    "out-of-order older snapshot rejected on pageA");

            // 显式断言页面销毁释放 pageA 状态条目，且重建新页面独立隔离乱序结果
            PortableTripTracker.clearTripListState(pageA);
            assertTrue(!PortableTripTracker.hasTripListStateForTest(pageA),
                    "clearTripListState must release pageA generation entry");

            Object pageB = new Object();
            TripListSnapshot snap12 = new TripListSnapshot(new int[] { 104, 106 }, 12L);
            snap12.add("B-updated");
            snap12.add("D-new");
            int[] accepted12 = PortableTripTracker.acceptTripListSnapshot(pageB, snap12);
            assertTrue(accepted12 != null && accepted12.length == 2 && accepted12[1] == 106,
                    "new pageB accepts fresh snapshot");
            assertEq(null, PortableTripTracker.acceptTripListSnapshot(pageB, snap11),
                    "new pageB rejects older snapshot");
        } finally {
            PortableTripTracker.resetForTest();
        }
    }

    public static final class FakeTrackPoint {
        public float f32Speed;

        public FakeTrackPoint(float speed) {
            this.f32Speed = speed;
        }
    }

    public static final class FakeDepthInfo {
        public ArrayList<Object> trackPoints;
        public int fastestIndex;
    }

    private static void testDepthInfoSanitizeRemapsFastestIndexAndZipDetection() throws Exception {
        FakeDepthInfo remap = new FakeDepthInfo();
        FakeTrackPoint fast = new FakeTrackPoint(110.0f);
        FakeTrackPoint slow = new FakeTrackPoint(40.0f);
        remap.trackPoints = new ArrayList<Object>(Arrays.<Object>asList(null, fast, slow));
        remap.fastestIndex = 1;
        PortableTripTracker.sanitizeDepthInfo(remap);
        assertEq(2, remap.trackPoints.size(), "null track point removed");
        assertEq(0, remap.fastestIndex, "fastestIndex remapped from 1 to 0 after removing leading null");
        assertTrue(remap.trackPoints.get(remap.fastestIndex) == fast, "remapped index still points to fast");

        FakeDepthInfo reselect = new FakeDepthInfo();
        reselect.trackPoints = new ArrayList<Object>(Arrays.<Object>asList(null, slow, fast));
        reselect.fastestIndex = 0;
        PortableTripTracker.sanitizeDepthInfo(reselect);
        assertEq(1, reselect.fastestIndex, "reselected fastest point by f32Speed when original was null");

        FakeDepthInfo oob = new FakeDepthInfo();
        oob.trackPoints = new ArrayList<Object>(Arrays.<Object>asList(slow, null, fast));
        oob.fastestIndex = 99;
        PortableTripTracker.sanitizeDepthInfo(oob);
        assertEq(1, oob.fastestIndex, "reselected fastest point by f32Speed when original out of range");

        File tmpDir = File.createTempFile("trip-zip-test", "");
        assertTrue(tmpDir.delete() && tmpDir.mkdir(), "create temp dir");
        try {
            String name = "1700000555000_1_cruise";
            assertTrue(!PortableTripTracker.trackFileExistsOnDisk(tmpDir.getAbsolutePath(), name), "missing file");
            File zip = new File(tmpDir, name + ".zip");
            FileOutputStream fos = new FileOutputStream(zip);
            try {
                fos.write(new byte[] { 1, 2, 3, 4 });
            } finally {
                fos.close();
            }
            assertTrue(PortableTripTracker.trackFileExistsOnDisk(tmpDir.getAbsolutePath(), name),
                    "detects .zip archive intermediate state");
            assertTrue(zip.delete(), "cleanup zip");
        } finally {
            tmpDir.delete();
        }
    }

    public static final class FakeCoord {
        public double lon;
        public double lat;

        public FakeCoord(double lon, double lat) {
            this.lon = lon;
            this.lat = lat;
        }
    }

    public static final class FakeMatch {
        public FakeCoord stPos;
        public float course;

        public FakeMatch(FakeCoord stPos, float course) {
            this.stPos = stPos;
            this.course = course;
        }
    }

    public static final class FakeLocInfo {
        public int isSimulate;
        public int isUse = 1;
        public float speed;
        public float posAcc;
        public float alt;
        public java.util.List<FakeMatch> matchInfo;
        public FakeCoord stMatchRoadPos;
        public float matchRoadCourse;
        public FakeCoord gpsPos;
        public float gpsCourse;
        public Object gpsDatetime;
    }

    private static void testReflectiveLocExtractionAndAverageSpeed() {
        try {
            FakeLocInfo loc = new FakeLocInfo();
            loc.gpsPos = new FakeCoord(113.91, 22.51);
            loc.gpsCourse = 45.0f;
            double[] fromGps = PortableTripTracker.extractPositionAndCourse(loc);
            assertTrue(fromGps != null && Math.abs(fromGps[0] - 113.91) < 1e-6 && Math.abs(fromGps[2] - 45.0) < 1e-6,
                    "fallback to gpsPos");

            loc.stMatchRoadPos = new FakeCoord(113.92, 22.52);
            loc.matchRoadCourse = 90.0f;
            double[] fromRoad = PortableTripTracker.extractPositionAndCourse(loc);
            assertTrue(fromRoad != null && Math.abs(fromRoad[0] - 113.92) < 1e-6 && Math.abs(fromRoad[2] - 90.0) < 1e-6,
                    "prefer stMatchRoadPos over gpsPos");

            loc.matchInfo = Collections.singletonList(new FakeMatch(new FakeCoord(113.93, 22.53), 180.0f));
            double[] fromMatch = PortableTripTracker.extractPositionAndCourse(loc);
            assertTrue(fromMatch != null && Math.abs(fromMatch[0] - 113.93) < 1e-6 && Math.abs(fromMatch[2] - 180.0) < 1e-6,
                    "prefer matchInfo over stMatchRoadPos");

            FakeLocInfo garage = new FakeLocInfo();
            assertEq(null, PortableTripTracker.extractPositionAndCourse(garage), "garage lost signal returns null");
        } catch (Exception e) {
            throw new AssertionError("reflective extraction failed: " + e);
        }

        assertEq(0.0f, PortableTripTracker.safeAverageSpeed(1500L, 0L), "duration 0 safe");
        assertEq(0.0f, PortableTripTracker.safeAverageSpeed(0L, 120L), "distance 0 safe");
        assertEq(36.0f, PortableTripTracker.safeAverageSpeed(1000L, 100L), "1000m / 100s = 36 km/h");
        assertEq(33.33f, PortableTripTracker.safeAverageSpeed(1000L, 108L), "rounding to 2 decimals");
    }
}
