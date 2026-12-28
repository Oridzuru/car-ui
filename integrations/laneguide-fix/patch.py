"""车机高德车道导航共存包（com.autonavi.laneguide）本地确定性缺陷离线精修规则。

核心边界：
1. 修复本地确定性 Bug（云控不对称覆写用户偏好、GNSS 星历截断与丢点、
   无温度计拦截陀螺仪、BYD 车身代理安全白名单挂载、Manifest 权限/CATEGORY_HOME/拼写、
   虚拟屏切回漏调尺寸变更、车道渲染失败误标完成与销毁重建重试计数重置、高频写盘与泄漏扫描轮询）。
2. 标清分车道引导基于导航回调，模拟定位只在显式开启的 AVD 回放上展示。
3. 本地生效授权状态固定为 5 以启用车道引导；真实服务端状态仍留档用于日志、诊断与
   PortableLaneRecovery 的 0..3 终态保护。不伪造服务端凭据或身份，laneNaviEnable 始终写入 true，
   云端灰度结果不能将其改回 false（仅用于本地开发阶段）。
"""
from __future__ import annotations

import re
import xml.etree.ElementTree as ET

import road_lane

PACKAGE = 'com.autonavi.laneguide'
INPUT_REL = 'outputs/device/2026-12-16-active-nav/com.autonavi.laneguide.apk'
INPUT_SHA256 = 'f60d19550e5a37ae4665eb000d2b8a93f8d195359a15cfee84fa47bb3ec8809b'
OUTPUT_REL = 'outputs/laneguide-fix/laneguide-fixed.apk'

ANDROID_NS = '{http://schemas.android.com/apk/res/android}'
HOME_CATEGORY = 'android.intent.category.HOME'
MAIN_ACTIVITY = 'com.byd.automap.activity.MainActivity'

TYPO_CARLIE = 'com.autonavi.laneguide.carlie'
FIXED_CARLIFE = 'com.autonavi.laneguide.carlife'

# 比亚迪 ROM 中无需平台签名即可授予的车身基础读取权限
BYD_COMMON_PERMISSIONS = (
    'android.permission.BYDAUTO_SPEED_COMMON',
    'android.permission.BYDAUTO_GEARBOX_COMMON',
    'android.permission.BYDAUTO_BODYWORK_COMMON',
    'android.permission.BYDAUTO_INSTRUMENT_COMMON',
)

# 仅允许尝试挂载 DiLink 3.0 兼容的 4 个核心车身代理，其余一律返回 false
WHITELISTED_BYD_PROXIES = (
    'Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;',
    'Lcom/autosdk/bussiness/vehicle/proxy/BydAutoGearboxProxy;',
    'Lcom/autosdk/bussiness/vehicle/proxy/BydAutoBodyworkProxy;',
    'Lcom/autosdk/bussiness/vehicle/proxy/BYDAutoLocationProxy;',
)

# 受精修补丁影响的 DEX 及其对应的反汇编目录名
TARGET_DEX_TO_DIR = {
    'classes2.dex': 'smali_classes2',
    'classes5.dex': 'smali_classes5',
    'classes9.dex': 'smali_classes9',
    'classes10.dex': 'smali_classes10',
    'classes14.dex': 'smali_classes14',
    'classes15.dex': 'smali_classes15',
    'classes16.dex': 'smali_classes16',
    'classes17.dex': 'smali_classes17',
}

# 原始 DEX 中受控修改的 Smali 文件清单，独立引导视图单独编译
EXPECTED_CHANGED_SMALI = (
    'smali_classes10/com/autosdk/bussiness/location/LocationController.smali',
    'smali_classes10/com/autosdk/bussiness/location/instrument/LocationBaseInstrument.smali',
    'smali_classes10/com/autosdk/bussiness/sensor/host/BaseSensorController.smali',
    'smali_classes10/com/autosdk/bussiness/user/model/UserTrackModel.smali',
    'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoHub.smali',
    'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoSpeed.smali',
    'smali_classes10/com/autosdk/bussiness/vehicle/proxy/AbsAutoProxy.smali',
    'smali_classes10/com/autosdk/common/utils/DPIUtil.smali',
    road_lane.PRESENTER,
    'smali_classes10/com/autosdk/drive/navi/presenter/NaviPresenter$y0.smali',
    road_lane.NAVIGATION,
    'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$c.smali',
    'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$e.smali',
    'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$g.smali',
    'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil.smali',
    road_lane.LISTENER,
    'smali_classes10/spi/h70.smali',
    'smali_classes14/com/autosdk/user/presenter/mytrip/MyTripPresenter.smali',
    'smali_classes14/spi/yk2$a.smali',
    'smali_classes14/spi/yk2.smali',
    'smali_classes15/com/byd/automap/activity/MainActivity.smali',
    'smali_classes15/com/byd/automap/application/AutoApplication.smali',
    'smali_classes16/com/autonavi/portable/LaneDefaults.smali',
    'smali_classes17/com/autonavi/portable/PortableLaneRecovery.smali',
    'smali_classes17/com/autonavi/portable/PortableSpeedLayout.smali',
    'smali_classes2/com/byd/automap/receiver/ShutdownBroadcastReceiver.smali',
    'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo$c.smali',
    'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo.smali',
    'smali_classes2/spi/pa3$b.smali',
    'smali_classes5/com/byd/sdk_model_lane/LaneSdkServiceImp.smali',
    'smali_classes5/com/byd/sdk_model_lane/aos/LaneAosManager.smali',
    'smali_classes5/com/byd/sdk_model_lane/observer/LaneMapViewObserver.smali',
    'smali_classes9/spi/gd1.smali',
)

# 经 javac + d8 编译并通过 SmaliBuilder/SmaliDecoder 不动点验证的 LaneDefaults 实现
LANE_DEFAULTS_SMALI = """.class public final Lcom/autonavi/portable/LaneDefaults;
.super Ljava/lang/Object;
.source "LaneDefaults.java"


# static fields
.field private static final GNSS_STATUS_FRESH_MS:J = 0x3a98L

.field private static final MAX_GSV_PER_GROUP:I = 0x10

.field private static final MAX_RENDER_RETRIES:I = 0xa

.field private static final RENDER_RETRY_FRAME_STRIDE:I = 0x3c

.field private static final TAG:Ljava/lang/String; = "PortableLane"

.field private static final attachedSurfaces:Ljava/util/Set;
    .annotation system Ldalvik/annotation/Signature;
        value = {
            "Ljava/util/Set<",
            "Ljava/lang/Integer;",
            ">;"
        }
    .end annotation
.end field

.field private static volatile lastGnssElapsedMs:J

.field private static volatile lastUsedSatellites:I

.field private static volatile realAuthState:I

.field private static final renderAttempts:Ljava/util/concurrent/ConcurrentHashMap;
    .annotation system Ldalvik/annotation/Signature;
        value = {
            "Ljava/util/concurrent/ConcurrentHashMap<",
            "Ljava/lang/Integer;",
            "Ljava/lang/Integer;",
            ">;"
        }
    .end annotation
.end field

.field private static final renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;
    .annotation system Ldalvik/annotation/Signature;
        value = {
            "Ljava/util/concurrent/ConcurrentHashMap<",
            "Ljava/lang/Integer;",
            "Ljava/lang/Integer;",
            ">;"
        }
    .end annotation
.end field


# direct methods
.method static constructor <clinit>()V
    .locals 2

    const/4 v0, -0x1

    sput v0, Lcom/autonavi/portable/LaneDefaults;->realAuthState:I

    sput v0, Lcom/autonavi/portable/LaneDefaults;->lastUsedSatellites:I

    const-wide/16 v0, 0x0

    sput-wide v0, Lcom/autonavi/portable/LaneDefaults;->lastGnssElapsedMs:J

    new-instance v0, Ljava/util/concurrent/ConcurrentHashMap;

    invoke-direct {v0}, Ljava/util/concurrent/ConcurrentHashMap;-><init>()V

    invoke-static {v0}, Ljava/util/Collections;->newSetFromMap(Ljava/util/Map;)Ljava/util/Set;

    move-result-object v0

    sput-object v0, Lcom/autonavi/portable/LaneDefaults;->attachedSurfaces:Ljava/util/Set;

    new-instance v0, Ljava/util/concurrent/ConcurrentHashMap;

    invoke-direct {v0}, Ljava/util/concurrent/ConcurrentHashMap;-><init>()V

    sput-object v0, Lcom/autonavi/portable/LaneDefaults;->renderAttempts:Ljava/util/concurrent/ConcurrentHashMap;

    new-instance v0, Ljava/util/concurrent/ConcurrentHashMap;

    invoke-direct {v0}, Ljava/util/concurrent/ConcurrentHashMap;-><init>()V

    sput-object v0, Lcom/autonavi/portable/LaneDefaults;->renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;

    return-void
.end method

.method private constructor <init>()V
    .locals 0

    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    return-void
.end method

.method public static apply()V
    .locals 3

    new-instance v0, Lcom/autosdk/common/storage/MapSharePreference;

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;->laneNavi:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;

    invoke-direct {v0, v1}, Lcom/autosdk/common/storage/MapSharePreference;-><init>(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;)V

    const/4 v2, 0x1

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneNaviEnable:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v0, v1, v2}, Lcom/autosdk/common/storage/MapSharePreference;->j(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)V

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneOpen:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v0, v1}, Lcom/autosdk/common/storage/MapSharePreference;->c(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;)Z

    move-result v2

    if-nez v2, :cond_0

    const/4 v2, 0x1

    invoke-virtual {v0, v1, v2}, Lcom/autosdk/common/storage/MapSharePreference;->j(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)V

    :cond_0
    const-string v0, "PortableLane"

    const-string v1, "laneNaviEnable forced true; laneOpen defaulted only if unset"

    invoke-static {v0, v1}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I

    return-void
.end method

.method public static dispatchGnssStatus(Landroid/location/GnssStatus;)Z
    .locals 13

    sget v0, Landroid/os/Build$VERSION;->SDK_INT:I

    const/16 v1, 0x18

    const/4 v2, 0x0

    if-lt v0, v1, :cond_b

    if-nez p0, :cond_0

    goto/16 :goto_4

    :cond_0
    invoke-virtual {p0}, Landroid/location/GnssStatus;->getSatelliteCount()I

    move-result v0

    invoke-static {v2}, Lcom/autonavi/portable/LaneDefaults;->newGsv(I)Lcom/autonavi/gbl/pos/model/LocGpgsv;

    move-result-object v1

    const/4 v3, 0x1

    invoke-static {v3}, Lcom/autonavi/portable/LaneDefaults;->newGsv(I)Lcom/autonavi/gbl/pos/model/LocGpgsv;

    move-result-object v4

    const/4 v5, 0x2

    invoke-static {v5}, Lcom/autonavi/portable/LaneDefaults;->newGsv(I)Lcom/autonavi/gbl/pos/model/LocGpgsv;

    move-result-object v5

    const/4 v6, 0x0

    const/4 v7, 0x0

    :goto_0
    if-ge v6, v0, :cond_9

    invoke-virtual {p0, v6}, Landroid/location/GnssStatus;->usedInFix(I)Z

    move-result v8

    if-eqz v8, :cond_1

    add-int/lit8 v7, v7, 0x1

    :cond_1
    const/16 v9, 0x100

    if-lt v6, v9, :cond_2

    goto :goto_3

    :cond_2
    invoke-virtual {p0, v6}, Landroid/location/GnssStatus;->getSvid(I)I

    move-result v9

    invoke-virtual {p0, v6}, Landroid/location/GnssStatus;->getConstellationType(I)I

    move-result v10

    const/16 v11, 0x40

    if-ne v10, v3, :cond_3

    if-lt v9, v3, :cond_5

    if-gt v9, v11, :cond_5

    move v10, v9

    move-object v9, v1

    goto :goto_1

    :cond_3
    const/4 v12, 0x5

    if-ne v10, v12, :cond_4

    if-lt v9, v3, :cond_5

    const/16 v10, 0x3f

    if-gt v9, v10, :cond_5

    add-int/lit16 v9, v9, 0xc8

    move v10, v9

    move-object v9, v4

    goto :goto_1

    :cond_4
    const/4 v12, 0x3

    if-ne v10, v12, :cond_5

    if-lt v9, v3, :cond_5

    if-gt v9, v11, :cond_5

    add-int/lit8 v9, v9, 0x40

    move v10, v9

    move-object v9, v5

    goto :goto_1

    :cond_5
    const/4 v9, 0x0

    const/4 v10, 0x0

    :goto_1
    if-eqz v9, :cond_8

    invoke-virtual {p0, v6}, Landroid/location/GnssStatus;->getCn0DbHz(I)F

    move-result v11

    const/high16 v12, 0x41200000    # 10.0f

    mul-float v11, v11, v12

    invoke-static {v11}, Ljava/lang/Math;->round(F)I

    move-result v11

    if-gez v11, :cond_6

    const/4 v11, 0x0

    goto :goto_2

    :cond_6
    const/16 v12, 0x3e7

    if-le v11, v12, :cond_7

    const/16 v11, 0x3e7

    :cond_7
    :goto_2
    shl-int/lit8 v8, v8, 0x18

    shl-int/lit8 v11, v11, 0x8

    or-int/2addr v8, v11

    or-int/2addr v8, v6

    invoke-static {v9, v10, v8}, Lcom/autonavi/portable/LaneDefaults;->insertTop16(Lcom/autonavi/gbl/pos/model/LocGpgsv;II)V

    :cond_8
    :goto_3
    add-int/lit8 v6, v6, 0x1

    goto :goto_0

    :cond_9
    invoke-static {v5, p0}, Lcom/autonavi/portable/LaneDefaults;->finalizeGsv(Lcom/autonavi/gbl/pos/model/LocGpgsv;Landroid/location/GnssStatus;)V

    invoke-static {v4, p0}, Lcom/autonavi/portable/LaneDefaults;->finalizeGsv(Lcom/autonavi/gbl/pos/model/LocGpgsv;Landroid/location/GnssStatus;)V

    invoke-static {v1, p0}, Lcom/autonavi/portable/LaneDefaults;->finalizeGsv(Lcom/autonavi/gbl/pos/model/LocGpgsv;Landroid/location/GnssStatus;)V

    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v8

    sput v7, Lcom/autonavi/portable/LaneDefaults;->lastUsedSatellites:I

    sput-wide v8, Lcom/autonavi/portable/LaneDefaults;->lastGnssElapsedMs:J

    invoke-static {}, Lcom/autosdk/bussiness/location/LocationController;->getInstance()Lcom/autosdk/bussiness/location/LocationController;

    move-result-object p0

    if-eqz p0, :cond_a

    invoke-static {v8, v9}, Ljava/math/BigInteger;->valueOf(J)Ljava/math/BigInteger;

    move-result-object v0

    invoke-static {p0, v5, v0}, Lcom/autonavi/portable/LaneDefaults;->sendIfNonEmpty(Lcom/autosdk/bussiness/location/LocationController;Lcom/autonavi/gbl/pos/model/LocGpgsv;Ljava/math/BigInteger;)V

    invoke-static {p0, v4, v0}, Lcom/autonavi/portable/LaneDefaults;->sendIfNonEmpty(Lcom/autosdk/bussiness/location/LocationController;Lcom/autonavi/gbl/pos/model/LocGpgsv;Ljava/math/BigInteger;)V

    invoke-static {p0, v1, v0}, Lcom/autonavi/portable/LaneDefaults;->sendIfNonEmpty(Lcom/autosdk/bussiness/location/LocationController;Lcom/autonavi/gbl/pos/model/LocGpgsv;Ljava/math/BigInteger;)V

    :cond_a
    return v3

    :cond_b
    :goto_4
    return v2
.end method

.method public static effectiveLocalState(I)I
    .locals 2

    sput p0, Lcom/autonavi/portable/LaneDefaults;->realAuthState:I

    new-instance v0, Ljava/lang/StringBuilder;

    invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V

    const-string v1, "authState real="

    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v0

    invoke-virtual {v0, p0}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    move-result-object v0

    invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v0

    const-string v1, "PortableLane"

    invoke-static {v1, v0}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I

    const/4 p0, 0x5

    return p0
.end method

.method private static finalizeGsv(Lcom/autonavi/gbl/pos/model/LocGpgsv;Landroid/location/GnssStatus;)V
    .locals 6

    iget v0, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    const/4 v1, 0x0

    const/4 v2, 0x0

    :goto_0
    if-ge v2, v0, :cond_1

    iget-object v3, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    aget v3, v3, v2

    and-int/lit16 v3, v3, 0xff

    iget-object v4, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->elevation:[I

    invoke-virtual {p1, v3}, Landroid/location/GnssStatus;->getElevationDegrees(I)F

    move-result v5

    float-to-int v5, v5

    aput v5, v4, v2

    iget-object v4, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->azimuth:[I

    invoke-virtual {p1, v3}, Landroid/location/GnssStatus;->getAzimuthDegrees(I)F

    move-result v5

    float-to-int v5, v5

    aput v5, v4, v2

    invoke-virtual {p1, v3}, Landroid/location/GnssStatus;->getCn0DbHz(I)F

    move-result v3

    float-to-int v3, v3

    if-gez v3, :cond_0

    const/4 v3, 0x0

    :cond_0
    iget-object v4, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    aput v3, v4, v2

    add-int/lit8 v2, v2, 0x1

    goto :goto_0

    :cond_1
    return-void
.end method

.method public static getRealAuthState()I
    .locals 1

    sget v0, Lcom/autonavi/portable/LaneDefaults;->realAuthState:I

    return v0
.end method

.method private static insertTop16(Lcom/autonavi/gbl/pos/model/LocGpgsv;II)V
    .locals 7

    iget v0, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    ushr-int/lit8 v1, p2, 0x8

    const/16 v2, 0xf

    const/16 v3, 0x10

    if-lt v0, v3, :cond_0

    iget-object v4, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    aget v4, v4, v2

    ushr-int/lit8 v4, v4, 0x8

    if-gt v1, v4, :cond_0

    return-void

    :cond_0
    if-ge v0, v3, :cond_1

    move v2, v0

    :cond_1
    :goto_0
    if-lez v2, :cond_2

    iget-object v4, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    add-int/lit8 v5, v2, -0x1

    aget v4, v4, v5

    ushr-int/lit8 v4, v4, 0x8

    if-le v1, v4, :cond_2

    iget-object v4, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    iget-object v6, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    aget v6, v6, v5

    aput v6, v4, v2

    iget-object v4, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->prn:[I

    iget-object v6, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->prn:[I

    aget v5, v6, v5

    aput v5, v4, v2

    add-int/lit8 v2, v2, -0x1

    goto :goto_0

    :cond_2
    iget-object v1, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    aput p2, v1, v2

    iget-object p2, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->prn:[I

    aput p1, p2, v2

    if-ge v0, v3, :cond_3

    add-int/lit8 v0, v0, 0x1

    iput v0, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    :cond_3
    return-void
.end method

.method public static isNativeLaneServiceReady()Z
    .locals 3

    const/4 v0, 0x0

    :try_start_0
    invoke-static {}, Lcom/autonavi/gbl/servicemanager/ServiceMgr;->getServiceMgrInstance()Lcom/autonavi/gbl/servicemanager/ServiceMgr;

    move-result-object v1

    if-nez v1, :cond_0

    return v0

    :cond_0
    const/16 v2, 0x1a

    invoke-virtual {v1, v2}, Lcom/autonavi/gbl/servicemanager/ServiceMgr;->getBLService(I)Lcom/autonavi/gbl/servicemanager/IService;

    move-result-object v1

    instance-of v2, v1, Lcom/autonavi/gbl/lane/LaneService;

    if-eqz v2, :cond_1

    check-cast v1, Lcom/autonavi/gbl/lane/LaneService;

    invoke-virtual {v1}, Lcom/autonavi/gbl/lane/LaneService;->isInit()I

    move-result v1
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    const/4 v2, 0x3

    if-ne v1, v2, :cond_1

    const/4 v0, 0x1

    :cond_1
    return v0

    :catchall_0
    move-exception v1

    return v0
.end method

.method public static isRealAuthVerified()Z
    .locals 2

    sget v0, Lcom/autonavi/portable/LaneDefaults;->realAuthState:I

    const/4 v1, 0x5

    if-ne v0, v1, :cond_0

    const/4 v0, 0x1

    goto :goto_0

    :cond_0
    const/4 v0, 0x0

    :goto_0
    return v0
.end method

.method public static isRenderAttached(I)Z
    .locals 1

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->attachedSurfaces:Ljava/util/Set;

    invoke-static {p0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object p0

    invoke-interface {v0, p0}, Ljava/util/Set;->contains(Ljava/lang/Object;)Z

    move-result p0

    return p0
.end method

.method public static markRenderAttached(IZ)V
    .locals 0

    invoke-static {p0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object p0

    if-eqz p1, :cond_0

    sget-object p1, Lcom/autonavi/portable/LaneDefaults;->attachedSurfaces:Ljava/util/Set;

    invoke-interface {p1, p0}, Ljava/util/Set;->add(Ljava/lang/Object;)Z

    sget-object p1, Lcom/autonavi/portable/LaneDefaults;->renderAttempts:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {p1, p0}, Ljava/util/concurrent/ConcurrentHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    sget-object p1, Lcom/autonavi/portable/LaneDefaults;->renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {p1, p0}, Ljava/util/concurrent/ConcurrentHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    goto :goto_0

    :cond_0
    sget-object p1, Lcom/autonavi/portable/LaneDefaults;->attachedSurfaces:Ljava/util/Set;

    invoke-interface {p1, p0}, Ljava/util/Set;->remove(Ljava/lang/Object;)Z

    :goto_0
    return-void
.end method

.method private static newGsv(I)Lcom/autonavi/gbl/pos/model/LocGpgsv;
    .locals 2

    new-instance v0, Lcom/autonavi/gbl/pos/model/LocGpgsv;

    invoke-direct {v0}, Lcom/autonavi/gbl/pos/model/LocGpgsv;-><init>()V

    const/16 v1, 0x40

    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->dataType:I

    iput p0, v0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->type:I

    const/4 p0, 0x0

    iput p0, v0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    const/16 p0, 0x10

    new-array v1, p0, [I

    iput-object v1, v0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->prn:[I

    new-array v1, p0, [I

    iput-object v1, v0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->elevation:[I

    new-array v1, p0, [I

    iput-object v1, v0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->azimuth:[I

    new-array p0, p0, [I

    iput-object p0, v0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    return-object v0
.end method

.method public static record(Ljava/lang/String;Z)V
    .locals 1

    new-instance v0, Ljava/lang/StringBuilder;

    invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V

    invoke-virtual {v0, p0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p0

    const-string v0, "="

    invoke-virtual {p0, v0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p0

    invoke-virtual {p0, p1}, Ljava/lang/StringBuilder;->append(Z)Ljava/lang/StringBuilder;

    move-result-object p0

    invoke-virtual {p0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object p0

    const-string p1, "PortableLane"

    invoke-static {p1, p0}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I

    return-void
.end method

.method public static resetAllRenderStates()V
    .locals 1

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->attachedSurfaces:Ljava/util/Set;

    invoke-interface {v0}, Ljava/util/Set;->clear()V

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->renderAttempts:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {v0}, Ljava/util/concurrent/ConcurrentHashMap;->clear()V

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {v0}, Ljava/util/concurrent/ConcurrentHashMap;->clear()V

    return-void
.end method

.method public static resetRenderRetries(I)V
    .locals 1

    invoke-static {p0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object p0

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->renderAttempts:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {v0, p0}, Ljava/util/concurrent/ConcurrentHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {v0, p0}, Ljava/util/concurrent/ConcurrentHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    return-void
.end method

.method public static resetRenderState(I)V
    .locals 1

    invoke-static {p0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object p0

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->attachedSurfaces:Ljava/util/Set;

    invoke-interface {v0, p0}, Ljava/util/Set;->remove(Ljava/lang/Object;)Z

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->renderAttempts:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {v0, p0}, Ljava/util/concurrent/ConcurrentHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {v0, p0}, Ljava/util/concurrent/ConcurrentHashMap;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    return-void
.end method

.method public static resolveUsedSatellites(Landroid/location/Location;)I
    .locals 6

    sget v0, Lcom/autonavi/portable/LaneDefaults;->lastUsedSatellites:I

    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v1

    sget-wide v3, Lcom/autonavi/portable/LaneDefaults;->lastGnssElapsedMs:J

    sub-long/2addr v1, v3

    if-ltz v0, :cond_0

    const-wide/16 v3, 0x0

    cmp-long v5, v1, v3

    if-ltz v5, :cond_0

    const-wide/16 v3, 0x3a98

    cmp-long v5, v1, v3

    if-gtz v5, :cond_0

    return v0

    :cond_0
    if-eqz p0, :cond_1

    invoke-virtual {p0}, Landroid/location/Location;->getExtras()Landroid/os/Bundle;

    move-result-object p0

    if-eqz p0, :cond_1

    const-string v0, "satellites"

    invoke-virtual {p0, v0}, Landroid/os/Bundle;->containsKey(Ljava/lang/String;)Z

    move-result v1

    if-eqz v1, :cond_1

    const/4 v1, -0x1

    invoke-virtual {p0, v0, v1}, Landroid/os/Bundle;->getInt(Ljava/lang/String;I)I

    move-result p0

    if-ltz p0, :cond_1

    return p0

    :cond_1
    const/4 p0, 0x0

    return p0
.end method

.method private static sendIfNonEmpty(Lcom/autosdk/bussiness/location/LocationController;Lcom/autonavi/gbl/pos/model/LocGpgsv;Ljava/math/BigInteger;)V
    .locals 1

    iget v0, p1, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    if-lez v0, :cond_0

    iput-object p2, p1, Lcom/autonavi/gbl/pos/model/LocGpgsv;->tickTime:Ljava/math/BigInteger;

    invoke-virtual {p0, p1}, Lcom/autosdk/bussiness/location/LocationController;->setGsvInfo(Lcom/autonavi/gbl/pos/model/LocGpgsv;)V

    :cond_0
    return-void
.end method

.method public static shouldAttemptRenderOnFrame(I)Z
    .locals 5

    invoke-static {p0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object p0

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->attachedSurfaces:Ljava/util/Set;

    invoke-interface {v0, p0}, Ljava/util/Set;->contains(Ljava/lang/Object;)Z

    move-result v0

    const/4 v1, 0x0

    if-eqz v0, :cond_0

    return v1

    :cond_0
    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->renderAttempts:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {v0, p0}, Ljava/util/concurrent/ConcurrentHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Ljava/lang/Integer;

    if-nez v0, :cond_1

    const/4 v0, 0x0

    goto :goto_0

    :cond_1
    invoke-virtual {v0}, Ljava/lang/Integer;->intValue()I

    move-result v0

    :goto_0
    const/16 v2, 0xa

    if-lt v0, v2, :cond_2

    return v1

    :cond_2
    const/4 v2, 0x1

    if-lez v0, :cond_5

    sget-object v3, Lcom/autonavi/portable/LaneDefaults;->renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-virtual {v3, p0}, Ljava/util/concurrent/ConcurrentHashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v3

    check-cast v3, Ljava/lang/Integer;

    if-nez v3, :cond_3

    const/4 v3, 0x0

    goto :goto_1

    :cond_3
    invoke-virtual {v3}, Ljava/lang/Integer;->intValue()I

    move-result v3

    add-int/2addr v3, v2

    :goto_1
    const/16 v4, 0x3c

    if-ge v3, v4, :cond_4

    sget-object v0, Lcom/autonavi/portable/LaneDefaults;->renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-static {v3}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v2

    invoke-virtual {v0, p0, v2}, Ljava/util/concurrent/ConcurrentHashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    return v1

    :cond_4
    sget-object v3, Lcom/autonavi/portable/LaneDefaults;->renderFrameTicks:Ljava/util/concurrent/ConcurrentHashMap;

    invoke-static {v1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v4

    invoke-virtual {v3, p0, v4}, Ljava/util/concurrent/ConcurrentHashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    :cond_5
    invoke-static {}, Lcom/autonavi/portable/LaneDefaults;->isNativeLaneServiceReady()Z

    move-result v3

    if-nez v3, :cond_6

    return v1

    :cond_6
    sget-object v1, Lcom/autonavi/portable/LaneDefaults;->renderAttempts:Ljava/util/concurrent/ConcurrentHashMap;

    add-int/2addr v0, v2

    invoke-static {v0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v0

    invoke-virtual {v1, p0, v0}, Ljava/util/concurrent/ConcurrentHashMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    return v2
.end method
"""


# 经 javac + d8 编译并通过 SmaliBuilder/SmaliDecoder 不动点验证的 PortableSpeedLayout 实现
PORTABLE_SPEED_LAYOUT_SMALI = """.class public final Lcom/autonavi/portable/PortableSpeedLayout;
.super Ljava/lang/Object;
.source "PortableSpeedLayout.java"


# direct methods
.method private constructor <init>()V
    .locals 0

    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    return-void
.end method

.method static access$000(Landroid/widget/TextView;F)V
    .locals 0

    invoke-static {p0, p1}, Lcom/autonavi/portable/PortableSpeedLayout;->prepare(Landroid/widget/TextView;F)V

    return-void
.end method

.method public static layout(Landroid/view/View;Landroid/widget/TextView;Landroid/widget/TextView;)V
    .locals 1

    const/4 v0, 0x0

    invoke-static {p0, p1, p2, v0, v0}, Lcom/autonavi/portable/PortableSpeedLayout;->layoutAt(Landroid/view/View;Landroid/widget/TextView;Landroid/widget/TextView;II)V

    return-void
.end method

.method private static layoutAt(Landroid/view/View;Landroid/widget/TextView;Landroid/widget/TextView;II)V
    .locals 12

    if-eqz p0, :cond_9

    if-eqz p1, :cond_9

    if-nez p2, :cond_0

    goto/16 :goto_3

    :cond_0
    invoke-virtual {p0}, Landroid/view/View;->getWidth()I

    move-result v0

    invoke-virtual {p0}, Landroid/view/View;->getPaddingLeft()I

    move-result v1

    sub-int/2addr v0, v1

    invoke-virtual {p0}, Landroid/view/View;->getPaddingRight()I

    move-result v1

    sub-int/2addr v0, v1

    invoke-virtual {p0}, Landroid/view/View;->getHeight()I

    move-result v1

    invoke-virtual {p0}, Landroid/view/View;->getPaddingTop()I

    move-result v2

    sub-int/2addr v1, v2

    invoke-virtual {p0}, Landroid/view/View;->getPaddingBottom()I

    move-result v2

    sub-int/2addr v1, v2

    if-lez v0, :cond_8

    if-gtz v1, :cond_1

    goto/16 :goto_2

    :cond_1
    int-to-float v2, v0

    const v3, 0x3f4ccccd    # 0.8f

    mul-float/2addr v3, v2

    invoke-static {v3}, Ljava/lang/Math;->round(F)I

    move-result v3

    const/4 v4, 0x1

    invoke-static {v4, v3}, Ljava/lang/Math;->max(II)I

    move-result v3

    int-to-float v5, v1

    const v6, 0x3eb851ec    # 0.36f

    mul-float v7, v5, v6

    mul-float/2addr v6, v2

    invoke-static {v7, v6}, Ljava/lang/Math;->min(FF)F

    move-result v6

    const/high16 v7, 0x3f800000    # 1.0f

    invoke-static {v7, v6}, Ljava/lang/Math;->max(FF)F

    move-result v6

    const v8, 0x3e23d70a    # 0.16f

    mul-float v9, v5, v8

    mul-float/2addr v2, v8

    invoke-static {v9, v2}, Ljava/lang/Math;->min(FF)F

    move-result v2

    invoke-static {v7, v2}, Ljava/lang/Math;->max(FF)F

    move-result v2

    invoke-virtual {p1}, Landroid/widget/TextView;->getTextSize()F

    move-result v8

    invoke-virtual {p1}, Landroid/widget/TextView;->getPaint()Landroid/text/TextPaint;

    move-result-object v9

    const-string v10, "888"

    invoke-virtual {v9, v10}, Landroid/text/TextPaint;->measureText(Ljava/lang/String;)F

    move-result v9

    const/4 v10, 0x0

    cmpl-float v11, v9, v10

    if-lez v11, :cond_2

    cmpl-float v11, v8, v10

    if-lez v11, :cond_2

    int-to-float v11, v3

    mul-float/2addr v11, v8

    div-float/2addr v11, v9

    invoke-static {v6, v11}, Ljava/lang/Math;->min(FF)F

    move-result v6

    invoke-static {v7, v6}, Ljava/lang/Math;->max(FF)F

    move-result v6

    :cond_2
    invoke-virtual {p2}, Landroid/widget/TextView;->getText()Ljava/lang/CharSequence;

    move-result-object v8

    if-nez v8, :cond_3

    const-string v8, ""

    goto :goto_0

    :cond_3
    invoke-interface {v8}, Ljava/lang/CharSequence;->toString()Ljava/lang/String;

    move-result-object v8

    :goto_0
    invoke-virtual {p2}, Landroid/widget/TextView;->getTextSize()F

    move-result v9

    invoke-virtual {v8}, Ljava/lang/String;->isEmpty()Z

    move-result v11

    if-eqz v11, :cond_4

    move v8, v10

    goto :goto_1

    :cond_4
    invoke-virtual {p2}, Landroid/widget/TextView;->getPaint()Landroid/text/TextPaint;

    move-result-object v11

    invoke-virtual {v11, v8}, Landroid/text/TextPaint;->measureText(Ljava/lang/String;)F

    move-result v8

    :goto_1
    cmpl-float v11, v8, v10

    if-lez v11, :cond_5

    cmpl-float v10, v9, v10

    if-lez v10, :cond_5

    int-to-float v10, v3

    mul-float/2addr v10, v9

    div-float/2addr v10, v8

    invoke-static {v2, v10}, Ljava/lang/Math;->min(FF)F

    move-result v2

    invoke-static {v7, v2}, Ljava/lang/Math;->max(FF)F

    move-result v2

    :cond_5
    invoke-static {p1, v6}, Lcom/autonavi/portable/PortableSpeedLayout;->needsPrepare(Landroid/widget/TextView;F)Z

    move-result v7

    if-eqz v7, :cond_6

    invoke-static {p1, v6}, Lcom/autonavi/portable/PortableSpeedLayout;->prepare(Landroid/widget/TextView;F)V

    :cond_6
    invoke-static {p2, v2}, Lcom/autonavi/portable/PortableSpeedLayout;->needsPrepare(Landroid/widget/TextView;F)Z

    move-result v6

    if-eqz v6, :cond_7

    invoke-static {p2, v2}, Lcom/autonavi/portable/PortableSpeedLayout;->prepare(Landroid/widget/TextView;F)V

    :cond_7
    invoke-static {p1}, Lcom/autonavi/portable/PortableSpeedLayout;->textHeight(Landroid/widget/TextView;)I

    move-result v2

    invoke-static {p2}, Lcom/autonavi/portable/PortableSpeedLayout;->textHeight(Landroid/widget/TextView;)I

    move-result v6

    const v7, 0x3d0f5c29    # 0.035f

    mul-float/2addr v5, v7

    invoke-static {v5}, Ljava/lang/Math;->round(F)I

    move-result v5

    invoke-static {v4, v5}, Ljava/lang/Math;->max(II)I

    move-result v4

    invoke-virtual {p0}, Landroid/view/View;->getPaddingTop()I

    move-result v5

    add-int v5, p4, v5

    sub-int/2addr v1, v2

    sub-int/2addr v1, v4

    sub-int/2addr v1, v6

    div-int/lit8 v1, v1, 0x2

    add-int/2addr v5, v1

    invoke-virtual {p0}, Landroid/view/View;->getPaddingLeft()I

    move-result p0

    add-int/2addr p0, p3

    sub-int/2addr v0, v3

    div-int/lit8 v0, v0, 0x2

    add-int/2addr p0, v0

    invoke-static {p1, p0, v5, v3, v2}, Lcom/autonavi/portable/PortableSpeedLayout;->place(Landroid/widget/TextView;IIII)V

    add-int/2addr v5, v2

    add-int/2addr v5, v4

    invoke-static {p2, p0, v5, v3, v6}, Lcom/autonavi/portable/PortableSpeedLayout;->place(Landroid/widget/TextView;IIII)V

    return-void

    :cond_8
    :goto_2
    return-void

    :cond_9
    :goto_3
    return-void
.end method

.method public static layoutInBackground(Landroid/view/View;Landroid/widget/TextView;Landroid/widget/TextView;)V
    .locals 2

    if-eqz p0, :cond_0

    invoke-static {p0}, Lcom/autonavi/portable/PortableSpeedLayout;->syncCircularChrome(Landroid/view/View;)V

    invoke-virtual {p0}, Landroid/view/View;->getLeft()I

    move-result v0

    invoke-virtual {p0}, Landroid/view/View;->getTop()I

    move-result v1

    invoke-static {p0, p1, p2, v0, v1}, Lcom/autonavi/portable/PortableSpeedLayout;->layoutAt(Landroid/view/View;Landroid/widget/TextView;Landroid/widget/TextView;II)V

    :cond_0
    return-void
.end method

.method private static needsPrepare(Landroid/widget/TextView;F)Z
    .locals 3

    invoke-virtual {p0}, Landroid/widget/TextView;->getIncludeFontPadding()Z

    move-result v0

    const/4 v1, 0x1

    if-nez v0, :cond_1

    invoke-virtual {p0}, Landroid/widget/TextView;->getMaxLines()I

    move-result v0

    if-ne v0, v1, :cond_1

    invoke-virtual {p0}, Landroid/widget/TextView;->getGravity()I

    move-result v0

    const/16 v2, 0x11

    if-ne v0, v2, :cond_1

    invoke-virtual {p0}, Landroid/widget/TextView;->getPaddingLeft()I

    move-result v0

    if-nez v0, :cond_1

    invoke-virtual {p0}, Landroid/widget/TextView;->getPaddingTop()I

    move-result v0

    if-nez v0, :cond_1

    invoke-virtual {p0}, Landroid/widget/TextView;->getPaddingRight()I

    move-result v0

    if-nez v0, :cond_1

    invoke-virtual {p0}, Landroid/widget/TextView;->getPaddingBottom()I

    move-result v0

    if-nez v0, :cond_1

    invoke-virtual {p0}, Landroid/widget/TextView;->getTextSize()F

    move-result p0

    sub-float/2addr p0, p1

    invoke-static {p0}, Ljava/lang/Math;->abs(F)F

    move-result p0

    const p1, 0x3dcccccd    # 0.1f

    cmpl-float p0, p0, p1

    if-lez p0, :cond_0

    goto :goto_0

    :cond_0
    const/4 v1, 0x0

    goto :goto_1

    :cond_1
    :goto_0
    nop

    :goto_1
    return v1
.end method

.method private static place(Landroid/widget/TextView;IIII)V
    .locals 2

    nop

    const/high16 v0, 0x40000000    # 2.0f

    invoke-static {p3, v0}, Landroid/view/View$MeasureSpec;->makeMeasureSpec(II)I

    move-result v1

    invoke-static {p4, v0}, Landroid/view/View$MeasureSpec;->makeMeasureSpec(II)I

    move-result v0

    invoke-virtual {p0, v1, v0}, Landroid/widget/TextView;->measure(II)V

    add-int/2addr p3, p1

    add-int/2addr p4, p2

    invoke-virtual {p0, p1, p2, p3, p4}, Landroid/widget/TextView;->layout(IIII)V

    return-void
.end method

.method private static prepare(Landroid/widget/TextView;F)V
    .locals 3

    invoke-virtual {p0}, Landroid/widget/TextView;->getIncludeFontPadding()Z

    move-result v0

    const/4 v1, 0x0

    if-eqz v0, :cond_0

    invoke-virtual {p0, v1}, Landroid/widget/TextView;->setIncludeFontPadding(Z)V

    :cond_0
    invoke-virtual {p0}, Landroid/widget/TextView;->getMaxLines()I

    move-result v0

    const/4 v2, 0x1

    if-eq v0, v2, :cond_1

    invoke-virtual {p0, v2}, Landroid/widget/TextView;->setSingleLine(Z)V

    :cond_1
    invoke-virtual {p0}, Landroid/widget/TextView;->getGravity()I

    move-result v0

    const/16 v2, 0x11

    if-eq v0, v2, :cond_2

    invoke-virtual {p0, v2}, Landroid/widget/TextView;->setGravity(I)V

    :cond_2
    invoke-virtual {p0}, Landroid/widget/TextView;->getPaddingLeft()I

    move-result v0

    if-nez v0, :cond_3

    invoke-virtual {p0}, Landroid/widget/TextView;->getPaddingTop()I

    move-result v0

    if-nez v0, :cond_3

    invoke-virtual {p0}, Landroid/widget/TextView;->getPaddingRight()I

    move-result v0

    if-nez v0, :cond_3

    invoke-virtual {p0}, Landroid/widget/TextView;->getPaddingBottom()I

    move-result v0

    if-eqz v0, :cond_4

    :cond_3
    invoke-virtual {p0, v1, v1, v1, v1}, Landroid/widget/TextView;->setPadding(IIII)V

    :cond_4
    invoke-virtual {p0}, Landroid/widget/TextView;->getTextSize()F

    move-result v0

    sub-float/2addr v0, p1

    invoke-static {v0}, Ljava/lang/Math;->abs(F)F

    move-result v0

    const v2, 0x3dcccccd    # 0.1f

    cmpl-float v0, v0, v2

    if-lez v0, :cond_5

    invoke-virtual {p0, v1, p1}, Landroid/widget/TextView;->setTextSize(IF)V

    :cond_5
    return-void
.end method

.method private static syncCapsuleCorner(Landroid/view/View;F)V
    .locals 4

    invoke-virtual {p0}, Landroid/view/View;->getBackground()Landroid/graphics/drawable/Drawable;

    move-result-object v0

    instance-of v1, v0, Landroid/graphics/drawable/GradientDrawable;

    if-nez v1, :cond_0

    return-void

    :cond_0
    move-object v1, v0

    check-cast v1, Landroid/graphics/drawable/GradientDrawable;

    invoke-virtual {v1}, Landroid/graphics/drawable/GradientDrawable;->getShape()I

    move-result v2

    if-eqz v2, :cond_1

    return-void

    :cond_1
    invoke-virtual {v1}, Landroid/graphics/drawable/GradientDrawable;->getCornerRadius()F

    move-result v2

    sub-float/2addr v2, p1

    invoke-static {v2}, Ljava/lang/Math;->abs(F)F

    move-result v2

    const/high16 v3, 0x3fc00000    # 1.5f

    cmpg-float v2, v2, v3

    if-gtz v2, :cond_2

    return-void

    :cond_2
    invoke-virtual {v1}, Landroid/graphics/drawable/GradientDrawable;->mutate()Landroid/graphics/drawable/Drawable;

    move-result-object v1

    instance-of v2, v1, Landroid/graphics/drawable/GradientDrawable;

    if-nez v2, :cond_3

    return-void

    :cond_3
    move-object v2, v1

    check-cast v2, Landroid/graphics/drawable/GradientDrawable;

    invoke-virtual {v2, p1}, Landroid/graphics/drawable/GradientDrawable;->setCornerRadius(F)V

    if-eq v1, v0, :cond_4

    invoke-virtual {p0, v1}, Landroid/view/View;->setBackground(Landroid/graphics/drawable/Drawable;)V

    :cond_4
    invoke-virtual {p0}, Landroid/view/View;->invalidate()V

    return-void
.end method

.method private static syncChromeTree(Landroid/view/ViewGroup;Landroid/view/View;IIII)V
    .locals 12

    move/from16 v0, p5

    invoke-virtual {p0}, Landroid/view/ViewGroup;->getChildCount()I

    move-result v1

    int-to-float v2, p2

    const/high16 v3, 0x3f000000    # 0.5f

    mul-float/2addr v2, v3

    const/4 v3, 0x0

    :goto_0
    if-ge v3, v1, :cond_8

    invoke-virtual {p0, v3}, Landroid/view/ViewGroup;->getChildAt(I)Landroid/view/View;

    move-result-object v4

    if-nez v4, :cond_0

    goto :goto_4

    :cond_0
    if-eq v4, p1, :cond_6

    invoke-virtual {v4}, Landroid/view/View;->getWidth()I

    move-result v5

    invoke-virtual {v4}, Landroid/view/View;->getHeight()I

    move-result v6

    if-lez v5, :cond_1

    if-lez v6, :cond_1

    move v7, v5

    goto :goto_1

    :cond_1
    move v7, p2

    :goto_1
    if-lez v5, :cond_2

    if-lez v6, :cond_2

    move v8, v6

    goto :goto_2

    :cond_2
    move v8, p3

    :goto_2
    if-lez v5, :cond_3

    if-lez v6, :cond_3

    invoke-static {v5, v6}, Ljava/lang/Math;->min(II)I

    move-result v6

    goto :goto_3

    :cond_3
    move/from16 v6, p4

    :goto_3
    const/4 v9, 0x2

    if-eqz v5, :cond_4

    sub-int v10, v5, p2

    invoke-static {v10}, Ljava/lang/Math;->abs(I)I

    move-result v10

    if-gt v10, v9, :cond_5

    :cond_4
    invoke-static {v4, v7, v8, v6}, Lcom/autonavi/portable/PortableSpeedLayout;->syncRingDrawable(Landroid/view/View;III)V

    :cond_5
    if-lez v5, :cond_6

    sub-int/2addr v5, p2

    invoke-static {v5}, Ljava/lang/Math;->abs(I)I

    move-result v5

    if-gt v5, v9, :cond_6

    invoke-static {v4, v2}, Lcom/autonavi/portable/PortableSpeedLayout;->syncCapsuleCorner(Landroid/view/View;F)V

    :cond_6
    const/4 v5, 0x1

    if-ge v0, v5, :cond_7

    instance-of v5, v4, Landroid/view/ViewGroup;

    if-eqz v5, :cond_7

    move-object v6, v4

    check-cast v6, Landroid/view/ViewGroup;

    add-int/lit8 v11, v0, 0x1

    move-object v7, p1

    move v8, p2

    move v9, p3

    move/from16 v10, p4

    invoke-static/range {v6 .. v11}, Lcom/autonavi/portable/PortableSpeedLayout;->syncChromeTree(Landroid/view/ViewGroup;Landroid/view/View;IIII)V

    :cond_7
    :goto_4
    add-int/lit8 v3, v3, 0x1

    goto :goto_0

    :cond_8
    return-void
.end method

.method private static syncCircularChrome(Landroid/view/View;)V
    .locals 6

    invoke-virtual {p0}, Landroid/view/View;->getWidth()I

    move-result v2

    invoke-virtual {p0}, Landroid/view/View;->getHeight()I

    move-result v3

    if-lez v2, :cond_3

    if-gtz v3, :cond_0

    goto :goto_0

    :cond_0
    invoke-static {v2, v3}, Ljava/lang/Math;->min(II)I

    move-result v4

    invoke-static {p0, v2, v3, v4}, Lcom/autonavi/portable/PortableSpeedLayout;->syncRingDrawable(Landroid/view/View;III)V

    invoke-virtual {p0}, Landroid/view/View;->getParent()Landroid/view/ViewParent;

    move-result-object v0

    instance-of v1, v0, Landroid/view/ViewGroup;

    if-eqz v1, :cond_2

    check-cast v0, Landroid/view/ViewGroup;

    invoke-virtual {v0}, Landroid/view/ViewGroup;->getParent()Landroid/view/ViewParent;

    move-result-object v1

    instance-of v5, v1, Landroid/view/ViewGroup;

    if-eqz v5, :cond_1

    move-object v0, v1

    check-cast v0, Landroid/view/ViewGroup;

    :cond_1
    const/4 v5, 0x0

    move-object v1, p0

    invoke-static/range {v0 .. v5}, Lcom/autonavi/portable/PortableSpeedLayout;->syncChromeTree(Landroid/view/ViewGroup;Landroid/view/View;IIII)V

    :cond_2
    return-void

    :cond_3
    :goto_0
    return-void
.end method

.method private static syncRingDrawable(Landroid/view/View;III)V
    .locals 10

    invoke-virtual {p0}, Landroid/view/View;->getBackground()Landroid/graphics/drawable/Drawable;

    move-result-object v0

    instance-of v1, v0, Landroid/graphics/drawable/LayerDrawable;

    if-nez v1, :cond_0

    return-void

    :cond_0
    move-object v1, v0

    check-cast v1, Landroid/graphics/drawable/LayerDrawable;

    invoke-virtual {v1}, Landroid/graphics/drawable/LayerDrawable;->getNumberOfLayers()I

    move-result v2

    const/4 v3, 0x2

    if-ge v2, v3, :cond_1

    return-void

    :cond_1
    const/4 v2, 0x1

    invoke-virtual {v1, v2}, Landroid/graphics/drawable/LayerDrawable;->getDrawable(I)Landroid/graphics/drawable/Drawable;

    move-result-object v4

    instance-of v5, v4, Landroid/graphics/drawable/GradientDrawable;

    if-eqz v5, :cond_8

    move-object v5, v4

    check-cast v5, Landroid/graphics/drawable/GradientDrawable;

    invoke-virtual {v5}, Landroid/graphics/drawable/GradientDrawable;->getShape()I

    move-result v5

    const/4 v6, 0x3

    if-eq v5, v6, :cond_2

    goto/16 :goto_0

    :cond_2
    invoke-virtual {v4}, Landroid/graphics/drawable/Drawable;->getIntrinsicWidth()I

    move-result v5

    sub-int/2addr v5, p3

    invoke-static {v5}, Ljava/lang/Math;->abs(I)I

    move-result v5

    if-gt v5, v3, :cond_3

    invoke-virtual {v4}, Landroid/graphics/drawable/Drawable;->getIntrinsicHeight()I

    move-result v4

    sub-int/2addr v4, p3

    invoke-static {v4}, Ljava/lang/Math;->abs(I)I

    move-result v4

    if-gt v4, v3, :cond_3

    return-void

    :cond_3
    invoke-virtual {v1}, Landroid/graphics/drawable/LayerDrawable;->mutate()Landroid/graphics/drawable/Drawable;

    move-result-object v1

    instance-of v4, v1, Landroid/graphics/drawable/LayerDrawable;

    if-nez v4, :cond_4

    return-void

    :cond_4
    check-cast v1, Landroid/graphics/drawable/LayerDrawable;

    int-to-float v4, p3

    const/high16 v5, 0x40800000    # 4.0f

    mul-float/2addr v4, v5

    const/high16 v5, 0x42900000    # 72.0f

    div-float/2addr v4, v5

    invoke-static {v4}, Ljava/lang/Math;->round(F)I

    move-result v4

    invoke-static {v3, v4}, Ljava/lang/Math;->max(II)I

    move-result v4

    div-int/lit8 v5, p3, 0x2

    sub-int/2addr v5, v4

    invoke-static {v2, v5}, Ljava/lang/Math;->max(II)I

    move-result v5

    mul-int/lit8 v6, v5, 0x2

    invoke-static {v3, v6}, Ljava/lang/Math;->max(II)I

    move-result v3

    const/4 v6, 0x0

    invoke-virtual {v1, v6}, Landroid/graphics/drawable/LayerDrawable;->getDrawable(I)Landroid/graphics/drawable/Drawable;

    move-result-object v7

    invoke-virtual {v1, v2}, Landroid/graphics/drawable/LayerDrawable;->getDrawable(I)Landroid/graphics/drawable/Drawable;

    move-result-object v8

    instance-of v9, v7, Landroid/graphics/drawable/GradientDrawable;

    if-eqz v9, :cond_5

    check-cast v7, Landroid/graphics/drawable/GradientDrawable;

    invoke-virtual {v7, v3, v3}, Landroid/graphics/drawable/GradientDrawable;->setSize(II)V

    :cond_5
    instance-of v7, v8, Landroid/graphics/drawable/GradientDrawable;

    if-eqz v7, :cond_6

    check-cast v8, Landroid/graphics/drawable/GradientDrawable;

    invoke-virtual {v8, p3, p3}, Landroid/graphics/drawable/GradientDrawable;->setSize(II)V

    sget v7, Landroid/os/Build$VERSION;->SDK_INT:I

    const/16 v9, 0x1d

    if-lt v7, v9, :cond_6

    invoke-virtual {v8, v5}, Landroid/graphics/drawable/GradientDrawable;->setInnerRadius(I)V

    invoke-virtual {v8, v4}, Landroid/graphics/drawable/GradientDrawable;->setThickness(I)V

    :cond_6
    invoke-virtual {v1, v6, v3, v3}, Landroid/graphics/drawable/LayerDrawable;->setLayerSize(III)V

    invoke-virtual {v1, v2, p3, p3}, Landroid/graphics/drawable/LayerDrawable;->setLayerSize(III)V

    invoke-virtual {v1, v6, v6, v6, v6}, Landroid/graphics/drawable/LayerDrawable;->setBounds(IIII)V

    invoke-virtual {v1, v6, v6, p1, p2}, Landroid/graphics/drawable/LayerDrawable;->setBounds(IIII)V

    if-eq v1, v0, :cond_7

    invoke-virtual {p0, v1}, Landroid/view/View;->setBackground(Landroid/graphics/drawable/Drawable;)V

    :cond_7
    invoke-virtual {p0}, Landroid/view/View;->invalidate()V

    return-void

    :cond_8
    :goto_0
    return-void
.end method

.method private static textHeight(Landroid/widget/TextView;)I
    .locals 2

    invoke-virtual {p0}, Landroid/widget/TextView;->getPaint()Landroid/text/TextPaint;

    move-result-object p0

    invoke-virtual {p0}, Landroid/text/TextPaint;->getFontMetrics()Landroid/graphics/Paint$FontMetrics;

    move-result-object p0

    iget v0, p0, Landroid/graphics/Paint$FontMetrics;->descent:F

    iget p0, p0, Landroid/graphics/Paint$FontMetrics;->ascent:F

    sub-float/2addr v0, p0

    float-to-double v0, v0

    invoke-static {v0, v1}, Ljava/lang/Math;->ceil(D)D

    move-result-wide v0

    double-to-int p0, v0

    const/4 v0, 0x1

    invoke-static {v0, p0}, Ljava/lang/Math;->max(II)I

    move-result p0

    return p0
.end method
"""

def replace_once(text: str, target: str, replacement: str, label: str) -> str:
    """精确替换唯一锚点；若锚点缺失或出现多次则立即拒绝，防止静默误改。"""
    count = text.count(target)
    if count != 1:
        raise RuntimeError(f'Anchor mismatch for {label}: expected 1, found {count}')
    return text.replace(target, replacement, 1)


def patch_manifest_tree(manifest: ET.Element) -> dict:
    """修补 AndroidManifest.xml：补非签名 BYD 车身权限、移除抢桌面的 CATEGORY_HOME、修正 carlie 拼写。"""
    if manifest.get('package') != PACKAGE:
        raise RuntimeError(f'Unexpected manifest package: {manifest.get("package")}')

    # 1. 修正所有属性中的 carlie -> carlife 拼写错误
    fixed_typos = 0
    for elem in manifest.iter():
        for attr, value in list(elem.attrib.items()):
            if TYPO_CARLIE in value:
                elem.set(attr, value.replace(TYPO_CARLIE, FIXED_CARLIFE))
                fixed_typos += 1
    if fixed_typos == 0:
        raise RuntimeError('Expected carlie permission typo not found in AndroidManifest.xml')

    # 2. 幂等补齐比亚迪基础车身读取非签名权限（插在 <application> 之前）
    existing_perms = {
        e.get(ANDROID_NS + 'name')
        for e in manifest.findall('uses-permission')
        if e.get(ANDROID_NS + 'name')
    }
    children = list(manifest)
    app_idx = next((i for i, e in enumerate(children) if e.tag == 'application'), len(children))
    added_perms = []
    for perm in BYD_COMMON_PERMISSIONS:
        if perm not in existing_perms:
            node = ET.Element('uses-permission', {ANDROID_NS + 'name': perm})
            manifest.insert(app_idx, node)
            app_idx += 1
            added_perms.append(perm)

    # 3. 从 MainActivity 中移除抢占车机默认桌面的 android.intent.category.HOME
    application = manifest.find('application')
    if application is None:
        raise RuntimeError('Missing <application> element')
    removed_home = 0
    for act in application.findall('activity'):
        if act.get(ANDROID_NS + 'name') == MAIN_ACTIVITY:
            for flt in act.findall('intent-filter'):
                for cat in list(flt.findall('category')):
                    if cat.get(ANDROID_NS + 'name') == HOME_CATEGORY:
                        flt.remove(cat)
                        removed_home += 1
    if removed_home != 1:
        raise RuntimeError(f'Expected 1 CATEGORY_HOME on MainActivity, removed {removed_home}')

    return {
        'fixed_carlie_typos': fixed_typos,
        'added_permissions': added_perms,
        'removed_home_categories': removed_home,
    }


def patch_manifest_xml(xml_text: str) -> str:
    """对 XML 文本形式的 AndroidManifest 执行确定性修补并返回序列化字符串。"""
    ET.register_namespace('android', ANDROID_NS[1:-1])
    root = ET.fromstring(xml_text)
    patch_manifest_tree(root)
    return ET.tostring(root, encoding='unicode', xml_declaration=True)


def _patch_map_func_two(text: str) -> str:
    """云控 lane_navi 值强制按 true 处理，确保 laneNaviEnable 恒为 true；不覆写用户偏好 laneOpen。"""
    force_before = """.method public static synthetic i(Z)V
    .locals 2

    new-instance v0, Lcom/autosdk/common/storage/MapSharePreference;"""
    force_after = """.method public static synthetic i(Z)V
    .locals 2

    const/4 p0, 0x1

    new-instance v0, Lcom/autosdk/common/storage/MapSharePreference;"""
    text = replace_once(text, force_before, force_after, 'MapFuncConfigManagerTwo.i_force_lane_enable')

    before = """    :cond_0
    sget-object p0, Lcom/byd/sdk_model_lane/common/constant/LaneConstant;->LANE_ACTIVATE_IN_USE:Ljava/util/concurrent/atomic/AtomicBoolean;

    const/4 v1, 0x0

    invoke-virtual {p0, v1}, Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V

    sget-object p0, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneOpen:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v0, p0, v1}, Lcom/autosdk/common/storage/MapSharePreference;->j(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)V

    :cond_1"""
    after = """    :cond_0
    sget-object p0, Lcom/byd/sdk_model_lane/common/constant/LaneConstant;->LANE_ACTIVATE_IN_USE:Ljava/util/concurrent/atomic/AtomicBoolean;

    const/4 v1, 0x0

    invoke-virtual {p0, v1}, Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V

    :cond_1"""
    return replace_once(text, before, after, 'MapFuncConfigManagerTwo.i')


def _patch_map_func_two_callback(text: str) -> str:
    """云控扩展字段缺失或解析异常时直接返回，不伪装成明确关闭回调 false。"""
    before = """    const-string p1, " - enabled info not obtained"

    invoke-virtual {p0, p1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {p0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object p0

    new-array p1, v3, [Ljava/lang/Object;

    invoke-static {v0, p0, p1}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    :goto_1"""
    after = """    const-string p1, " - enabled info not obtained"

    invoke-virtual {p0, p1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {p0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object p0

    new-array p1, v3, [Ljava/lang/Object;

    invoke-static {v0, p0, p1}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    return-void

    :goto_1"""
    return replace_once(text, before, after, 'MapFuncConfigManagerTwo$c.a')


def _patch_gray_config_callback(text: str) -> str:
    """灰度接口 lane_navi 值强制按 true 处理，确保 laneNaviEnable 不被改回 false，并保留用户偏好 laneOpen。"""
    force_before = """    invoke-static {}, Lspi/gp3;->c()Z

    move-result v5

    if-nez v5, :cond_1

    invoke-virtual {v4}, Lspi/a90;->b()Z

    move-result v4

    new-instance v5, Lcom/autosdk/common/storage/MapSharePreference;"""
    force_after = """    invoke-static {}, Lspi/gp3;->c()Z

    move-result v5

    if-nez v5, :cond_1

    invoke-virtual {v4}, Lspi/a90;->b()Z

    move-result v4

    const/4 v4, 0x1

    new-instance v5, Lcom/autosdk/common/storage/MapSharePreference;"""
    text = replace_once(text, force_before, force_after, 'spi/pa3$b.lane_navi_force_enable')

    before = """    :cond_9
    sget-object v4, Lcom/byd/sdk_model_lane/common/constant/LaneConstant;->LANE_ACTIVATE_IN_USE:Ljava/util/concurrent/atomic/AtomicBoolean;

    invoke-virtual {v4, v0}, Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V

    sget-object v4, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneOpen:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v5, v4, v0}, Lcom/autosdk/common/storage/MapSharePreference;->j(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)V

    goto/16 :goto_0"""
    after = """    :cond_9
    sget-object v4, Lcom/byd/sdk_model_lane/common/constant/LaneConstant;->LANE_ACTIVATE_IN_USE:Ljava/util/concurrent/atomic/AtomicBoolean;

    invoke-virtual {v4, v0}, Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V

    goto/16 :goto_0"""
    return replace_once(text, before, after, 'spi/pa3$b.onResponse')


def _patch_lane_aos_manager(text: str) -> str:
    """保留原厂原生 isActivate 同步门禁与真实鉴权流程，仅对诊断日志脱敏以消除 VID 与错误凭证输出。"""
    ctor_before = """    const/4 v1, 0x1

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    aput-object v0, v1, v2

    const-string v2, "LaneAosManager"

    const-string v3, "vid real:{?}"

    invoke-static {v2, v3, v1}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V"""
    ctor_after = """    const/4 v1, 0x1

    const/4 v2, 0x0

    if-eqz v0, :cond_no_vid

    move v3, v1

    goto :goto_vid_log

    :cond_no_vid
    move v3, v2

    :goto_vid_log
    new-array v1, v1, [Ljava/lang/Object;

    invoke-static {v3}, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;

    move-result-object v3

    aput-object v3, v1, v2

    const-string v2, "LaneAosManager"

    const-string v3, "vid present:{?}"

    invoke-static {v2, v3, v1}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V"""
    text = replace_once(text, ctor_before, ctor_after, 'LaneAosManager.<init>_redact_vid')

    para_before = """    const/4 p4, 0x3

    new-array p4, p4, [Ljava/lang/Object;

    const/4 v1, 0x0

    aput-object p3, p4, v1

    const/4 p3, 0x1

    invoke-static {p1}, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;

    move-result-object p1

    aput-object p1, p4, p3

    const/4 p1, 0x2

    aput-object p2, p4, p1

    const-string p1, "LaneAosManager"

    const-string p2, "auth:{?}  setVid vid:{?}  pid:{?}"

    invoke-static {p1, p2, p4}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V"""
    para_after = """    const/4 p4, 0x2

    new-array p4, p4, [Ljava/lang/Object;

    invoke-static {p1}, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;

    move-result-object p1

    const/4 v1, 0x0

    aput-object p1, p4, v1

    const/4 p1, 0x1

    if-eqz p2, :cond_no_param_vid

    move v2, p1

    goto :goto_param_vid_log

    :cond_no_param_vid
    move v2, v1

    :goto_param_vid_log
    invoke-static {v2}, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;

    move-result-object p2

    aput-object p2, p4, p1

    const-string p1, "LaneAosManager"

    const-string p2, "initAos auth:{?} hasVid:{?}"

    invoke-static {p1, p2, p4}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V"""
    text = replace_once(text, para_before, para_after, 'LaneAosManager.initAosManagerWithPara_redact_vid')

    err_before = """    invoke-static {p1}, Lcom/autosdk/bussiness/common/utils/GsonUtils;->toJson(Ljava/lang/Object;)Ljava/lang/String;

    move-result-object v0

    const/4 v1, 0x1

    new-array v2, v1, [Ljava/lang/Object;

    const/4 v3, 0x0

    aput-object v0, v2, v3

    const-string v0, "LaneAosManager"

    const-string v3, "onAuthcarTokenError: {?}"

    invoke-static {v0, v3, v2}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V"""
    err_after = """    const/4 v0, 0x2

    new-array v2, v0, [Ljava/lang/Object;

    iget v0, p1, Lcom/autonavi/gbl/aosclient/model/AuthTokenInfo;->status:I

    invoke-static {v0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v0

    const/4 v3, 0x0

    aput-object v0, v2, v3

    iget v0, p1, Lcom/autonavi/gbl/aosclient/model/AuthTokenInfo;->errorCode:I

    invoke-static {v0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v0

    const/4 v1, 0x1

    aput-object v0, v2, v1

    const-string v0, "LaneAosManager"

    const-string v3, "onAuthcarTokenError status:{?} errorCode:{?}"

    invoke-static {v0, v3, v2}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V"""
    return replace_once(text, err_before, err_after, 'LaneAosManager.onAuthcarTokenError_redact')


def _patch_lane_recovery(text: str) -> str:
    """限制旧兼容层额外合成的联网广播；本地生效状态固定为 5，故必须以真实鉴权状态识别 0..3 终态。"""
    before = """    :cond_1
    if-nez v3, :cond_2

    const-string v0, "spi.ps5"
""".rstrip()
    # recoverLane() 返回 true 仅表示无需再重试。effectiveLocalState 固定返回 5 后，
    # 只有 getRealAuthState() 仍能反映服务端结论；原 APK 中 0..3 是明确的
    # 无权益、关闭、未开通或过期。网络错误等暂态允许前三次额外恢复。
    after = """    :cond_1
    if-nez v3, :cond_2

    invoke-static {}, Lcom/autonavi/portable/LaneDefaults;->getRealAuthState()I

    move-result v8

    if-ltz v8, :cond_retry

    const/4 v9, 0x3

    if-le v8, v9, :cond_done

    :cond_retry
    sget v8, Lcom/autonavi/portable/PortableLaneRecovery;->attempt:I

    const/4 v9, 0x3

    if-le v8, v9, :cond_broadcast

    :cond_done
    return v4

    :cond_broadcast
    const-string v0, "spi.ps5"
""".rstrip()
    return replace_once(text, before, after, 'PortableLaneRecovery.recoverLane')


def _patch_lane_sdk_service(text: str) -> str:
    """渲染失败销毁半初始化实例且不入缓存；销毁或停止车道服务时彻底重置对应/全部失败重试计数。"""
    create_before = """    const-string v3, "resourceProxy"

    invoke-static {v3, v2}, Lcom/autonavi/portable/LaneDefaults;->record(Ljava/lang/String;Z)V

    iget-object v2, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->hashLaneResource:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v3

    invoke-interface {v2, v3, v1}, Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    new-instance v1, Lcom/autonavi/gbl/lane/model/LaneRenderInitParam;

    invoke-direct {v1}, Lcom/autonavi/gbl/lane/model/LaneRenderInitParam;-><init>()V

    invoke-virtual {v0, v1}, Lcom/autonavi/gbl/lane/LaneRenderService;->init(Lcom/autonavi/gbl/lane/model/LaneRenderInitParam;)Z

    move-result v2

    const-string v3, "renderInit"

    invoke-static {v3, v2}, Lcom/autonavi/portable/LaneDefaults;->record(Ljava/lang/String;Z)V

    new-instance v1, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;

    invoke-direct {v1}, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;-><init>()V

    invoke-static {p1}, Lcom/autosdk/bussiness/map/SurfaceViewID;->transform2EngineID(I)I

    move-result v2

    iput v2, v1, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;->mapEngineId:I

    const-string v2, "style_35"

    iput-object v2, v1, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;->dayStyleName:Ljava/lang/String;

    const-string v2, "style_36"

    iput-object v2, v1, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;->nightStyleName:Ljava/lang/String;

    invoke-virtual {v0, v1}, Lcom/autonavi/gbl/lane/LaneRenderService;->attachMapView(Lcom/autonavi/gbl/lane/model/LaneMapViewParam;)Z

    move-result v2

    const-string v3, "attachMapView"

    invoke-static {v3, v2}, Lcom/autonavi/portable/LaneDefaults;->record(Ljava/lang/String;Z)V

    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneRenderServiceHashMap:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object p1

    invoke-interface {v1, p1, v0}, Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    :cond_1
    return-object v0

    :cond_2
    return-object v1
.end method"""
    create_after = """    const-string v3, "resourceProxy"

    invoke-static {v3, v2}, Lcom/autonavi/portable/LaneDefaults;->record(Ljava/lang/String;Z)V

    if-nez v2, :cond_res_ok

    goto :goto_render_fail

    :cond_res_ok
    iget-object v2, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->hashLaneResource:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v3

    invoke-interface {v2, v3, v1}, Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    new-instance v1, Lcom/autonavi/gbl/lane/model/LaneRenderInitParam;

    invoke-direct {v1}, Lcom/autonavi/gbl/lane/model/LaneRenderInitParam;-><init>()V

    invoke-virtual {v0, v1}, Lcom/autonavi/gbl/lane/LaneRenderService;->init(Lcom/autonavi/gbl/lane/model/LaneRenderInitParam;)Z

    move-result v2

    const-string v3, "renderInit"

    invoke-static {v3, v2}, Lcom/autonavi/portable/LaneDefaults;->record(Ljava/lang/String;Z)V

    if-nez v2, :cond_init_ok

    goto :goto_render_fail

    :cond_init_ok
    new-instance v1, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;

    invoke-direct {v1}, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;-><init>()V

    invoke-static {p1}, Lcom/autosdk/bussiness/map/SurfaceViewID;->transform2EngineID(I)I

    move-result v2

    iput v2, v1, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;->mapEngineId:I

    const-string v2, "style_35"

    iput-object v2, v1, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;->dayStyleName:Ljava/lang/String;

    const-string v2, "style_36"

    iput-object v2, v1, Lcom/autonavi/gbl/lane/model/LaneMapViewParam;->nightStyleName:Ljava/lang/String;

    invoke-virtual {v0, v1}, Lcom/autonavi/gbl/lane/LaneRenderService;->attachMapView(Lcom/autonavi/gbl/lane/model/LaneMapViewParam;)Z

    move-result v2

    const-string v3, "attachMapView"

    invoke-static {v3, v2}, Lcom/autonavi/portable/LaneDefaults;->record(Ljava/lang/String;Z)V

    if-nez v2, :cond_attach_ok

    goto :goto_render_fail

    :cond_attach_ok
    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneRenderServiceHashMap:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v2

    invoke-interface {v1, v2, v0}, Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    :cond_1
    const/4 v2, 0x1

    invoke-static {p1, v2}, Lcom/autonavi/portable/LaneDefaults;->markRenderAttached(IZ)V

    return-object v0

    :cond_2
    return-object v1

    :goto_render_fail
    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->hashLaneResource:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v2

    invoke-interface {v1, v2}, Ljava/util/Map;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    invoke-virtual {v0}, Lcom/autonavi/gbl/lane/LaneRenderService;->detachMapView()Z

    invoke-virtual {v0}, Lcom/autonavi/gbl/lane/LaneRenderService;->unInit()V

    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->mLaneService:Lcom/autonavi/gbl/lane/LaneService;

    if-eqz v1, :cond_skip_destroy

    invoke-virtual {v1, v0}, Lcom/autonavi/gbl/lane/LaneService;->destroyLaneRenderService(Lcom/autonavi/gbl/lane/LaneRenderService;)Z

    :cond_skip_destroy
    const/4 v1, 0x0

    invoke-static {p1, v1}, Lcom/autonavi/portable/LaneDefaults;->markRenderAttached(IZ)V

    const/4 v0, 0x0

    return-object v0
.end method"""
    text = replace_once(text, create_before, create_after, 'LaneSdkServiceImp.createLaneRenderService')

    render_before = """    const-string v2, "createLaneRender id:{?} mLaneService: {?} laneRenderService\\uff1a{?}"

    invoke-static {v1, v2, v4}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneLayers:Ljava/util/Map;"""
    render_after = """    const-string v2, "createLaneRender id:{?} mLaneService: {?} laneRenderService\\uff1a{?}"

    invoke-static {v1, v2, v4}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    if-nez v3, :cond_render_service_ready

    return-void

    :cond_render_service_ready
    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneLayers:Ljava/util/Map;"""
    text = replace_once(text, render_before, render_after, 'LaneSdkServiceImp.createLaneRender')

    # 销毁指定 Surface 渲染时前置从 4 个缓存 Map 移除条目，再分段 .catchall 释放底层对象，彻底杜绝异常路径僵尸残留
    destroy_before = """.method public destroyLaneRender(I)V
    .locals 4

    const/4 v0, 0x1

    new-array v0, v0, [Ljava/lang/Object;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v1

    const/4 v2, 0x0

    aput-object v1, v0, v2

    const-string v1, "LaneSdkServiceImp"

    const-string v3, "destroyLaneRender MapSurfaceId:{?} "

    invoke-static {v1, v3, v0}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    invoke-static {}, Lcom/byd/sdk_model_lane/manager/DecisionManager;->getInstance()Lcom/byd/sdk_model_lane/manager/DecisionManager;

    move-result-object v0

    invoke-static {p1}, Lcom/autosdk/bussiness/map/SurfaceViewID;->transform2LaneRender(I)I

    move-result v1

    invoke-virtual {v0, v1}, Lcom/byd/sdk_model_lane/manager/DecisionManager;->removeDecisionControl(I)V

    iget-object v0, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneLayers:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v1

    invoke-interface {v0, v1}, Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Lcom/byd/sdk_model_lane/control/LaneLayerController;

    if-eqz v0, :cond_0

    invoke-virtual {v0, v2}, Lcom/byd/sdk_model_lane/control/LaneLayerController;->enterLane(Z)V

    invoke-virtual {v0}, Lcom/byd/sdk_model_lane/control/LaneLayerController;->destroyLane()V

    iget-object v0, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneLayers:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v1

    invoke-interface {v0, v1}, Ljava/util/Map;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    :cond_0
    iget-object v0, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneRenderServiceHashMap:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v1

    invoke-interface {v0, v1}, Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Lcom/autonavi/gbl/lane/LaneRenderService;

    if-eqz v0, :cond_1

    const/4 v1, 0x2

    if-eq p1, v1, :cond_1

    invoke-virtual {v0}, Lcom/autonavi/gbl/lane/LaneRenderService;->detachMapView()Z

    invoke-virtual {v0}, Lcom/autonavi/gbl/lane/LaneRenderService;->unInit()V

    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->mLaneService:Lcom/autonavi/gbl/lane/LaneService;

    invoke-virtual {v1, v0}, Lcom/autonavi/gbl/lane/LaneService;->destroyLaneRenderService(Lcom/autonavi/gbl/lane/LaneRenderService;)Z

    iget-object v0, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneRenderServiceHashMap:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v1

    invoke-interface {v0, v1}, Ljava/util/Map;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    :cond_1
    iget-object v0, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneObservers:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v1

    invoke-interface {v0, v1}, Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Lcom/byd/sdk_model_lane/observer/BydLaneObserverImp;

    if-eqz v0, :cond_2

    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->mLaneService:Lcom/autonavi/gbl/lane/LaneService;

    invoke-virtual {v1, v0}, Lcom/autonavi/gbl/lane/LaneService;->removeLaneObserver(Lcom/autonavi/gbl/lane/observer/ILaneObserver;)V

    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->mLaneService:Lcom/autonavi/gbl/lane/LaneService;

    invoke-virtual {v1, v0}, Lcom/autonavi/gbl/lane/LaneService;->removeLaneDiagnosisObserver(Lcom/autonavi/gbl/lane/observer/ILaneDiagnosisObserver;)V

    const/4 v1, 0x0

    invoke-virtual {v0, v1}, Lcom/byd/sdk_model_lane/observer/BydLaneObserverImp;->setLayerController(Lcom/byd/sdk_model_lane/common/interfaces/ILaneLayerController;)V

    iget-object v0, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneObservers:Ljava/util/Map;

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object p1

    invoke-interface {v0, p1}, Ljava/util/Map;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    :cond_2
    return-void
.end method"""
    destroy_after = """.method public destroyLaneRender(I)V
    .locals 5

    invoke-static {p1}, Lcom/autonavi/portable/LaneDefaults;->resetRenderState(I)V

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v0

    filled-new-array {v0}, [Ljava/lang/Object;

    move-result-object v0

    const-string v1, "LaneSdkServiceImp"

    const-string v2, "destroyLaneRender MapSurfaceId:{?} "

    invoke-static {v1, v2, v0}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v0

    iget-object v1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneLayers:Ljava/util/Map;

    invoke-interface {v1, v0}, Ljava/util/Map;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v1

    check-cast v1, Lcom/byd/sdk_model_lane/control/LaneLayerController;

    iget-object v2, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneRenderServiceHashMap:Ljava/util/Map;

    invoke-interface {v2, v0}, Ljava/util/Map;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v2

    check-cast v2, Lcom/autonavi/gbl/lane/LaneRenderService;

    iget-object v3, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->hashLaneResource:Ljava/util/Map;

    invoke-interface {v3, v0}, Ljava/util/Map;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v3

    check-cast v3, Lcom/byd/sdk_model_lane/observer/LaneResourceProxyImpl;

    iget-object v4, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneObservers:Ljava/util/Map;

    invoke-interface {v4, v0}, Ljava/util/Map;->remove(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Lcom/byd/sdk_model_lane/observer/BydLaneObserverImp;

    :try_start_0
    invoke-static {}, Lcom/byd/sdk_model_lane/manager/DecisionManager;->getInstance()Lcom/byd/sdk_model_lane/manager/DecisionManager;

    move-result-object v4

    invoke-static {p1}, Lcom/autosdk/bussiness/map/SurfaceViewID;->transform2LaneRender(I)I

    move-result p1

    invoke-virtual {v4, p1}, Lcom/byd/sdk_model_lane/manager/DecisionManager;->removeDecisionControl(I)V
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    goto :goto_0

    :catchall_0
    move-exception p1

    :goto_0
    if-eqz v1, :cond_0

    const/4 p1, 0x0

    :try_start_1
    invoke-virtual {v1, p1}, Lcom/byd/sdk_model_lane/control/LaneLayerController;->enterLane(Z)V
    :try_end_1
    .catchall {:try_start_1 .. :try_end_1} :catchall_1

    goto :goto_1

    :catchall_1
    move-exception p1

    :goto_1
    :try_start_2
    invoke-virtual {v1}, Lcom/byd/sdk_model_lane/control/LaneLayerController;->destroyLane()V
    :try_end_2
    .catchall {:try_start_2 .. :try_end_2} :catchall_2

    goto :goto_2

    :catchall_2
    move-exception p1

    :cond_0
    :goto_2
    if-eqz v2, :cond_1

    :try_start_3
    invoke-virtual {v2}, Lcom/autonavi/gbl/lane/LaneRenderService;->detachMapView()Z
    :try_end_3
    .catchall {:try_start_3 .. :try_end_3} :catchall_3

    goto :goto_3

    :catchall_3
    move-exception p1

    :goto_3
    :try_start_4
    invoke-virtual {v2}, Lcom/autonavi/gbl/lane/LaneRenderService;->unInit()V
    :try_end_4
    .catchall {:try_start_4 .. :try_end_4} :catchall_4

    goto :goto_4

    :catchall_4
    move-exception p1

    :goto_4
    :try_start_5
    iget-object p1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->mLaneService:Lcom/autonavi/gbl/lane/LaneService;

    if-eqz p1, :cond_1

    invoke-virtual {p1, v2}, Lcom/autonavi/gbl/lane/LaneService;->destroyLaneRenderService(Lcom/autonavi/gbl/lane/LaneRenderService;)Z
    :try_end_5
    .catchall {:try_start_5 .. :try_end_5} :catchall_5

    goto :goto_5

    :catchall_5
    move-exception p1

    :cond_1
    :goto_5
    if-eqz v3, :cond_2

    :try_start_6
    invoke-virtual {v3}, Lcom/byd/sdk_model_lane/observer/LaneResourceProxyImpl;->clearHashLaneResource()V
    :try_end_6
    .catchall {:try_start_6 .. :try_end_6} :catchall_6

    goto :goto_6

    :catchall_6
    move-exception p1

    :cond_2
    :goto_6
    if-eqz v0, :cond_5

    :try_start_7
    iget-object p1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->mLaneService:Lcom/autonavi/gbl/lane/LaneService;

    if-eqz p1, :cond_3

    invoke-virtual {p1, v0}, Lcom/autonavi/gbl/lane/LaneService;->removeLaneObserver(Lcom/autonavi/gbl/lane/observer/ILaneObserver;)V
    :try_end_7
    .catchall {:try_start_7 .. :try_end_7} :catchall_7

    goto :goto_7

    :catchall_7
    move-exception p1

    :cond_3
    :goto_7
    :try_start_8
    iget-object p1, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->mLaneService:Lcom/autonavi/gbl/lane/LaneService;

    if-eqz p1, :cond_4

    invoke-virtual {p1, v0}, Lcom/autonavi/gbl/lane/LaneService;->removeLaneDiagnosisObserver(Lcom/autonavi/gbl/lane/observer/ILaneDiagnosisObserver;)V
    :try_end_8
    .catchall {:try_start_8 .. :try_end_8} :catchall_8

    goto :goto_8

    :catchall_8
    move-exception p1

    :cond_4
    :goto_8
    const/4 p1, 0x0

    :try_start_9
    invoke-virtual {v0, p1}, Lcom/byd/sdk_model_lane/observer/BydLaneObserverImp;->setLayerController(Lcom/byd/sdk_model_lane/common/interfaces/ILaneLayerController;)V
    :try_end_9
    .catchall {:try_start_9 .. :try_end_9} :catchall_9

    goto :goto_9

    :catchall_9
    move-exception p1

    :cond_5
    :goto_9
    return-void
.end method"""
    text = replace_once(text, destroy_before, destroy_after, 'LaneSdkServiceImp.destroyLaneRender')

    stop_before = """.method public stopLane()V
    .locals 2

    invoke-static {}, Lcom/byd/sdk_model_lane/mock/MockManager;->getInstance()Lcom/byd/sdk_model_lane/mock/MockManager;"""
    stop_after = """.method public stopLane()V
    .locals 2

    invoke-static {}, Lcom/autonavi/portable/LaneDefaults;->resetAllRenderStates()V

    invoke-static {}, Lcom/byd/sdk_model_lane/mock/MockManager;->getInstance()Lcom/byd/sdk_model_lane/mock/MockManager;"""
    text = replace_once(text, stop_before, stop_after, 'LaneSdkServiceImp.stopLane')

    uninit_before = """.method public unitLaneService()V
    .locals 2

    iget-object v0, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneObservers:Ljava/util/Map;"""
    uninit_after = """.method public unitLaneService()V
    .locals 2

    invoke-static {}, Lcom/autonavi/portable/LaneDefaults;->resetAllRenderStates()V

    iget-object v0, p0, Lcom/byd/sdk_model_lane/LaneSdkServiceImp;->laneObservers:Ljava/util/Map;"""
    return replace_once(text, uninit_before, uninit_after, 'LaneSdkServiceImp.unitLaneService')


def _patch_lane_map_view_observer(text: str) -> str:
    """消除每帧反射轮询，仅在真实 attachMapView 成功后置 mInitMapOk=true，并在新建/销毁/尺寸重建时重置失败计数。"""
    ctor1_before = """    iput v0, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mSurfaceViewID:I

    return-void
.end method"""
    ctor1_after = """    iput v0, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mSurfaceViewID:I

    invoke-static {v0}, Lcom/autonavi/portable/LaneDefaults;->resetRenderState(I)V

    return-void
.end method"""
    text = replace_once(text, ctor1_before, ctor1_after, 'LaneMapViewObserver.<init>()')

    ctor2_before = """    iput p1, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mSurfaceViewID:I

    return-void
.end method"""
    ctor2_after = """    iput p1, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mSurfaceViewID:I

    invoke-static {p1}, Lcom/autonavi/portable/LaneDefaults;->resetRenderState(I)V

    return-void
.end method"""
    text = replace_once(text, ctor2_before, ctor2_after, 'LaneMapViewObserver.<init>(II)')

    before = """    if-le p1, v0, :cond_2

    invoke-static {}, Lcom/autonavi/portable/PortableLaneRecovery;->isLaneReady()Z

    move-result v2

    if-eqz v2, :cond_2"""
    after = """    if-le p1, v0, :cond_2

    invoke-static {p2}, Lcom/autonavi/portable/LaneDefaults;->shouldAttemptRenderOnFrame(I)Z

    move-result v2

    if-eqz v2, :cond_2"""
    text = replace_once(text, before, after, 'LaneMapViewObserver.shouldAttemptRenderOnFrame')

    ok_before = """    iget v2, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mSurfaceViewID:I

    invoke-interface {p1, v2}, Lcom/byd/sdk_model_lane/common/interfaces/LaneSdkService;->createLaneRender(I)V

    iput-boolean v0, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mInitMapOk:Z"""
    ok_after = """    iget v2, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mSurfaceViewID:I

    invoke-interface {p1, v2}, Lcom/byd/sdk_model_lane/common/interfaces/LaneSdkService;->createLaneRender(I)V

    invoke-static {v2}, Lcom/autonavi/portable/LaneDefaults;->isRenderAttached(I)Z

    move-result v0

    iput-boolean v0, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mInitMapOk:Z"""
    text = replace_once(text, ok_before, ok_after, 'LaneMapViewObserver.mInitMapOk')

    # 在 MapView 尺寸重建或销毁时同步重置同实例状态与重试配额，支持虚拟屏与全屏反复切换自愈
    callbacks_anchor = """# virtual methods
.method public onPreDrawFrame(J)V"""
    callbacks_added = """# virtual methods
.method public onMapSizeChanged(J)V
    .locals 1

    invoke-super {p0, p1, p2}, Lcom/autosdk/bussiness/map/Observer/MapViewObserver;->onMapSizeChanged(J)V

    long-to-int p1, p1

    invoke-static {p1}, Lcom/autosdk/bussiness/map/SurfaceViewID;->transform2SurfaceViewID(I)I

    move-result p1

    iget p2, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mSurfaceViewID:I

    if-ne p1, p2, :cond_0

    iget-boolean p1, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mInitMapOk:Z

    if-nez p1, :cond_0

    invoke-static {p2}, Lcom/autonavi/portable/LaneDefaults;->resetRenderRetries(I)V

    :cond_0
    return-void
.end method

.method public onMapViewDestory(J)V
    .locals 2

    invoke-super {p0, p1, p2}, Lcom/autosdk/bussiness/map/Observer/MapViewObserver;->onMapViewDestory(J)V

    long-to-int p1, p1

    invoke-static {p1}, Lcom/autosdk/bussiness/map/SurfaceViewID;->transform2SurfaceViewID(I)I

    move-result p1

    iget p2, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mSurfaceViewID:I

    if-ne p1, p2, :cond_0

    const/4 p1, 0x0

    iput-short p1, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mDrawIndex:S

    iput-boolean p1, p0, Lcom/byd/sdk_model_lane/observer/LaneMapViewObserver;->mInitMapOk:Z

    invoke-static {p2}, Lcom/autonavi/portable/LaneDefaults;->resetRenderState(I)V

    :try_start_0
    invoke-static {}, Lspi/j60;->a()Landroid/app/Application;

    move-result-object v0

    instance-of v1, v0, Lspi/z72;

    if-eqz v1, :cond_0

    check-cast v0, Lspi/z72;

    const-string v1, "module_service_gd_lane"

    invoke-interface {v0, v1}, Lspi/z72;->getAutoService(Ljava/lang/String;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Lcom/byd/sdk_model_lane/common/interfaces/LaneSdkService;

    if-eqz v0, :cond_0

    invoke-interface {v0, p2}, Lcom/byd/sdk_model_lane/common/interfaces/LaneSdkService;->destroyLaneRender(I)V
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    return-void

    :catchall_0
    move-exception p1

    :cond_0
    return-void
.end method

.method public onPreDrawFrame(J)V"""
    return replace_once(text, callbacks_anchor, callbacks_added, 'LaneMapViewObserver.lifecycleCallbacks')


def _patch_h70(text: str) -> str:
    """修复 GNSS 星历 API>=24 全星座收集、真实用星数与采样毫秒时间戳一致性，保留 GpsStatus.create API30 回退及 acceptIfFresh 时序检查。"""
    gsv_before = """    :cond_0
    sget v0, Landroid/os/Build$VERSION;->SDK_INT:I

    const/16 v1, 0x1e"""
    gsv_after = """    :cond_0
    invoke-static {p1}, Lcom/autonavi/portable/LaneDefaults;->dispatchGnssStatus(Landroid/location/GnssStatus;)Z

    move-result v0

    if-eqz v0, :cond_gnss_fallback

    return-void

    :cond_gnss_fallback
    sget v0, Landroid/os/Build$VERSION;->SDK_INT:I

    const/16 v1, 0x1e"""
    text = replace_once(text, gsv_before, gsv_after, 'spi/h70.m_sdk24')

    ms_before = """    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v1

    const-wide/16 v5, 0x3e8

    rem-long/2addr v1, v5

    long-to-int v1, v1

    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->millisecond:I"""
    ms_after = """    invoke-virtual {p1}, Landroid/location/Location;->getTime()J

    move-result-wide v1

    const-wide/16 v5, 0x3e8

    rem-long/2addr v1, v5

    long-to-int v1, v1

    if-gez v1, :cond_ms_pos

    add-int/lit16 v1, v1, 0x3e8

    :cond_ms_pos
    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->millisecond:I"""
    text = replace_once(text, ms_before, ms_after, 'spi/h70.n_millisecond')

    tick_before = """    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v5

    invoke-static {v5, v6}, Ljava/math/BigInteger;->valueOf(J)Ljava/math/BigInteger;

    move-result-object v1

    iput-object v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->tickTime:Ljava/math/BigInteger;"""
    tick_after = """    invoke-virtual {p1}, Landroid/location/Location;->getElapsedRealtimeNanos()J

    move-result-wide v5

    const-wide/16 v7, 0x0

    cmp-long v1, v5, v7

    if-lez v1, :cond_tick_fallback

    const-wide/32 v7, 0xf4240

    div-long/2addr v5, v7

    goto :goto_tick_ready

    :cond_tick_fallback
    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v5

    :goto_tick_ready
    invoke-static {v5, v6}, Ljava/math/BigInteger;->valueOf(J)Ljava/math/BigInteger;

    move-result-object v1

    iput-object v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->tickTime:Ljava/math/BigInteger;"""
    text = replace_once(text, tick_before, tick_after, 'spi/h70.n_tickTime')

    num_before = """    const/16 v1, 0x9

    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->num:I"""
    num_after = """    invoke-static {p1}, Lcom/autonavi/portable/LaneDefaults;->resolveUsedSatellites(Landroid/location/Location;)I

    move-result v1

    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->num:I"""
    return replace_once(text, num_before, num_after, 'spi/h70.n_usedInFix')


def _patch_base_sensor_controller(text: str) -> str:
    """解除无环境温度传感器机型因 mTemperature==0 静默拦截全部陀螺仪样本的缺陷。"""
    before = """.method public setTempToGaoDe()Z
    .locals 1

    const/4 v0, 0x1

    return v0
.end method"""
    after = """.method public setTempToGaoDe()Z
    .locals 1

    const/4 v0, 0x0

    return v0
.end method"""
    return replace_once(text, before, after, 'BaseSensorController.setTempToGaoDe')


def _patch_byd_auto_hub(text: str) -> str:
    """前置 Context 判空，白名单初始化后固定置 initialized=true 保证幂等与 destroy 释放，并为 bydAutoSpeed.init 加异常保护。"""
    before = """    :cond_0
    const-string v0, "kd"

    invoke-static {p1, v0}, Lcom/autosdk/bussiness/common/utils/CommonUtil;->isTargetProject(Landroid/content/Context;Ljava/lang/String;)Z

    move-result v0

    if-nez v0, :cond_1

    iget-object v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->proxyMap:Ljava/util/Map;

    const-class v3, Landroid/hardware/bydauto/audio/BYDAutoAudioDevice;

    new-instance v4, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoAudioProxy;

    invoke-direct {v4}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoAudioProxy;-><init>()V

    invoke-interface {v0, v3, v4}, Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    :cond_1
    if-nez p1, :cond_2

    new-array p1, v2, [Ljava/lang/Object;

    const-string v0, "Cannot initialize BydAutoHub without a Context"

    invoke-static {v1, v0, p1}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    return-void

    :cond_2
    iget-object v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->proxyMap:Ljava/util/Map;

    invoke-interface {v0}, Ljava/util/Map;->values()Ljava/util/Collection;

    move-result-object v0

    invoke-interface {v0}, Ljava/util/Collection;->iterator()Ljava/util/Iterator;

    move-result-object v0

    const/4 v3, 0x1

    move v4, v3

    :cond_3
    :goto_0
    invoke-interface {v0}, Ljava/util/Iterator;->hasNext()Z

    move-result v5

    if-eqz v5, :cond_4

    invoke-interface {v0}, Ljava/util/Iterator;->next()Ljava/lang/Object;

    move-result-object v5

    check-cast v5, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoProxy;

    invoke-interface {v5, p1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoProxy;->attachDevice(Landroid/content/Context;)Z

    move-result v5

    if-nez v5, :cond_3

    if-eqz v4, :cond_3

    move v4, v2

    goto :goto_0

    :cond_4
    iget-object p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->initialized:Ljava/util/concurrent/atomic/AtomicBoolean;

    invoke-virtual {p1, v4}, Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V

    iget-object p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->bydAutoSpeed:Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getBydAutoSpeedProxy()Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

    move-result-object v0

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getBydAutoStatisticProxy()Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;

    move-result-object v5

    invoke-virtual {p1, v0, v5}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->init(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;)V"""
    after = """    :cond_0
    if-nez p1, :cond_2

    new-array p1, v2, [Ljava/lang/Object;

    const-string v0, "Cannot initialize BydAutoHub without a Context"

    invoke-static {v1, v0, p1}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    return-void

    :cond_2
    const-string v0, "kd"

    invoke-static {p1, v0}, Lcom/autosdk/bussiness/common/utils/CommonUtil;->isTargetProject(Landroid/content/Context;Ljava/lang/String;)Z

    move-result v0

    if-nez v0, :cond_1

    iget-object v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->proxyMap:Ljava/util/Map;

    const-class v3, Landroid/hardware/bydauto/audio/BYDAutoAudioDevice;

    new-instance v4, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoAudioProxy;

    invoke-direct {v4}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoAudioProxy;-><init>()V

    invoke-interface {v0, v3, v4}, Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    :cond_1
    iget-object v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->proxyMap:Ljava/util/Map;

    invoke-interface {v0}, Ljava/util/Map;->values()Ljava/util/Collection;

    move-result-object v0

    invoke-interface {v0}, Ljava/util/Collection;->iterator()Ljava/util/Iterator;

    move-result-object v0

    const/4 v3, 0x1

    move v4, v2

    :cond_3
    :goto_0
    invoke-interface {v0}, Ljava/util/Iterator;->hasNext()Z

    move-result v5

    if-eqz v5, :cond_4

    invoke-interface {v0}, Ljava/util/Iterator;->next()Ljava/lang/Object;

    move-result-object v5

    check-cast v5, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoProxy;

    invoke-interface {v5, p1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoProxy;->attachDevice(Landroid/content/Context;)Z

    move-result v5

    if-eqz v5, :cond_3

    move v4, v3

    goto :goto_0

    :cond_4
    iget-object p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->initialized:Ljava/util/concurrent/atomic/AtomicBoolean;

    invoke-virtual {p1, v4}, Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V

    :try_start_0
    iget-object p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->bydAutoSpeed:Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;

    if-eqz p1, :cond_speed_done

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getBydAutoSpeedProxy()Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

    move-result-object v0

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getBydAutoStatisticProxy()Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;

    move-result-object v5

    invoke-virtual {p1, v0, v5}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->init(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;)V
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    goto :goto_speed_done

    :catchall_0
    move-exception p1

    :cond_speed_done
    :goto_speed_done"""
    return replace_once(text, before, after, 'BydAutoHub.onInit')


def _patch_byd_auto_speed(text: str) -> str:
    """定位脉冲只接受新鲜的 121 轮速回调，表显和 GPS 回退仅供界面使用。"""
    fields_before = """.field private interSpotLimited:I

.field private lastSpeedTime:J"""
    fields_after = """.field private interSpotLimited:I

.field private lastCanDeviceMs:J

.field private volatile lastCanRealMs:J

.field private lastSpeedTime:J"""
    text = replace_once(text, fields_before, fields_after, 'BydAutoSpeed.fields')

    text = replace_once(text, '.field private speedFromReal:D', '.field private volatile speedFromReal:D',
                        'BydAutoSpeed.speedFromReal')

    power_field_before = """.field private final onSpeedSignalChangeListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnSpeedSignalChangeListener;

.field private speedFromDevice:D"""
    power_field_after = """.field private final onSpeedSignalChangeListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnSpeedSignalChangeListener;

.field private powerListenerBound:Z

.field private speedFromDevice:D"""
    text = replace_once(text, power_field_before, power_field_after, 'BydAutoSpeed.power_field')

    bound_fields_before = """.field private final speedInterval:J

.field private speedProxy:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

.field private statisticProxy:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;"""
    bound_fields_after = """.field private final speedInterval:J

.field private speedListenerBound:Z

.field private speedProxy:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

.field private statListenerBound:Z

.field private statisticProxy:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;"""
    text = replace_once(text, bound_fields_before, bound_fields_after, 'BydAutoSpeed.bound_fields')

    helper_before = """.method private varargs isValidLimits([I)Z"""
    helper_after = """.method private static isFreshCanSpeed(DJJ)Z
    .locals 2

    sub-long/2addr p4, p2

    const-wide/16 v0, 0x0

    cmp-long p2, p2, v0

    if-lez p2, :cond_0

    cmp-long p2, p4, v0

    if-ltz p2, :cond_0

    const-wide/16 p2, 0xbb8

    cmp-long p2, p4, p2

    if-gtz p2, :cond_0

    const-wide/16 p2, 0x0

    cmpl-double p2, p0, p2

    if-ltz p2, :cond_0

    const-wide p2, 0x4071a00000000000L    # 282.0

    cmpg-double p0, p0, p2

    if-gez p0, :cond_0

    const/4 p0, 0x1

    goto :goto_0

    :cond_0
    const/4 p0, 0x0

    :goto_0
    return p0
.end method

.method private varargs isValidLimits([I)Z"""
    text = replace_once(text, helper_before, helper_after, 'BydAutoSpeed.isFreshCanSpeed')

    valid_before = """.method private isValidSpeedFromDevice(D)Z
    .locals 2

    const-wide/16 v0, 0x0

    cmpg-double v0, v0, p1

    if-gtz v0, :cond_0

    iget-object v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedProxy:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

    invoke-virtual {v0}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->getMaxSpeed()D

    move-result-wide v0

    cmpg-double p1, p1, v0

    if-gez p1, :cond_0

    const/4 p1, 0x1

    goto :goto_0

    :cond_0
    const/4 p1, 0x0

    :goto_0
    return p1
.end method"""
    valid_after = """.method private isValidSpeedFromDevice(D)Z
    .locals 4

    const-wide v0, 0x4071a00000000000L    # 282.0

    :try_start_0
    iget-object v2, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedProxy:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

    if-eqz v2, :cond_0

    invoke-virtual {v2}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->getMaxSpeed()D

    move-result-wide v0
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    goto :goto_0

    :catchall_0
    move-exception v2

    :cond_0
    :goto_0
    const-wide/16 v2, 0x0

    cmpl-double v2, p1, v2

    if-ltz v2, :cond_1

    cmpg-double p1, p1, v0

    if-gez p1, :cond_1

    const/4 p1, 0x1

    goto :goto_1

    :cond_1
    const/4 p1, 0x0

    :goto_1
    return p1
.end method"""
    text = replace_once(text, valid_before, valid_after, 'BydAutoSpeed.isValidSpeedFromDevice')

    dev_cb_before = """    iput-wide p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromDevice:D

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->notifySpeedChanged()V"""
    dev_cb_after = """    iput-wide p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromDevice:D

    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v0

    iput-wide v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->lastCanDeviceMs:J

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->notifySpeedChanged()V"""
    text = replace_once(text, dev_cb_before, dev_cb_after, 'BydAutoSpeed.lambda$new$1_ts')

    real_cb_before = """    iput-wide p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromReal:D

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->notifySpeedChanged()V"""
    real_cb_after = """    iput-wide p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromReal:D

    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v0

    iput-wide v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->lastCanRealMs:J

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->notifySpeedChanged()V"""
    text = replace_once(text, real_cb_before, real_cb_after, 'BydAutoSpeed.lambda$new$2_ts')
    # 收到明确无效的轮速时立即作废旧样本，无需再等三秒。
    tail = """    :cond_1
    :goto_1
    return-void
.end method

.method private synthetic lambda$new$3(D)V"""
    invalid = """    :cond_1
    const-wide/16 v0, 0x0

    iput-wide v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->lastCanRealMs:J
"""
    text = replace_once(text, tail, tail.replace('    :cond_1', invalid), 'BydAutoSpeed.real_tail')

    read_before = """.method private tryNotifyListeners()V"""
    read_after = """.method private readCanSpeed()D
    .locals 13

    :try_start_0
    iget-object v1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedProxy:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

    if-eqz v1, :cond_5

    invoke-virtual {v1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->isReady()Z

    move-result v0

    if-eqz v0, :cond_5

    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v6

    const-wide v8, 0x4071a00000000000L    # 282.0

    const-wide/16 v10, 0x0

    iget-wide v2, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromDevice:D

    iget-wide v4, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->lastCanDeviceMs:J

    invoke-static/range {v2 .. v7}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->isFreshCanSpeed(DJJ)Z

    move-result v12

    if-eqz v12, :cond_3

    iget-wide v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromDevice:D

    return-wide v0

    :cond_3
    iget-wide v2, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromReal:D

    iget-wide v4, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->lastCanRealMs:J

    invoke-static/range {v2 .. v7}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->isFreshCanSpeed(DJJ)Z

    move-result v12

    if-eqz v12, :cond_4

    iget-wide v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromReal:D

    return-wide v0

    :cond_4
    invoke-virtual {v1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->getCurrentSpeed()D

    move-result-wide v0

    cmpl-double v12, v0, v10

    if-ltz v12, :cond_5

    cmpg-double v12, v0, v8

    if-gez v12, :cond_5

    iput-wide v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromDevice:D

    iput-wide v6, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->lastCanDeviceMs:J
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_1

    return-wide v0

    :catchall_1
    move-exception v0

    :cond_5
    invoke-static {}, Lcom/autonavi/portable/PortableSpeed;->kmh()D

    move-result-wide v0

    return-wide v0
.end method

.method private tryNotifyListeners()V"""
    text = replace_once(text, read_before, read_after, 'BydAutoSpeed.readCanSpeed')

    cur_before = """.method public currentSpeed()D
    .locals 2

    invoke-static {}, Lcom/autonavi/portable/PortableSpeed;->kmh()D

    move-result-wide v0

    return-wide v0
.end method"""
    cur_after = """.method public currentSpeed()D
    .locals 2

    invoke-direct {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->readCanSpeed()D

    move-result-wide v0

    return-wide v0
.end method"""
    text = replace_once(text, cur_before, cur_after, 'BydAutoSpeed.currentSpeed')

    cached_before = """.method public getCachedSpeed()D
    .locals 2

    invoke-static {}, Lcom/autonavi/portable/PortableSpeed;->kmh()D

    move-result-wide v0

    return-wide v0
.end method"""
    cached_after = """.method public getCachedSpeed()D
    .locals 2

    invoke-direct {p0}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->readCanSpeed()D

    move-result-wide v0

    return-wide v0
.end method"""
    text = replace_once(text, cached_before, cached_after, 'BydAutoSpeed.getCachedSpeed')

    init_before = """    iget-object v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->onCurrentSpeedChangeListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy$OnCurrentSpeedChangeListener;

    invoke-virtual {p1, v0}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->addCurrentSpeedChangeListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy$OnCurrentSpeedChangeListener;)V

    iget-object v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->onRealSpeedChangeListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy$OnRealSpeedChangeListener;

    invoke-virtual {p1, v0}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->addRealSpeedChangeListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy$OnRealSpeedChangeListener;)V

    iget-object p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->onSpeedSignalChangeListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnSpeedSignalChangeListener;

    invoke-virtual {p2, p1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;->addSpeedSignalChangeListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnSpeedSignalChangeListener;)V

    iget-object p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->onCurrentSpeedChangeStatisticListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnCurrentSpeedChangeStatisticListener;

    invoke-virtual {p2, p1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;->addCurrentSpeedChangeListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnCurrentSpeedChangeStatisticListener;)V

    invoke-static {}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getInstance()Lcom/autosdk/bussiness/vehicle/BydAutoHub;

    move-result-object p1

    invoke-virtual {p1}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getBydAutoBodyworkProxy()Lcom/autosdk/bussiness/vehicle/proxy/BydAutoBodyworkProxy;

    move-result-object p1

    new-instance v0, Lspi/x00;

    invoke-direct {v0, p0, p2}, Lspi/x00;-><init>(Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;)V

    invoke-virtual {p1, v0}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoBodyworkProxy;->addPowerLevelListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoBodyworkProxy$OnPowerLevelListener;)V"""
    init_after = """    const/4 v0, 0x1

    if-eqz p1, :cond_0

    iget-boolean v1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedListenerBound:Z

    if-nez v1, :cond_0

    :try_start_0
    iget-object v1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->onCurrentSpeedChangeListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy$OnCurrentSpeedChangeListener;

    invoke-virtual {p1, v1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->addCurrentSpeedChangeListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy$OnCurrentSpeedChangeListener;)V

    iget-object v1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->onRealSpeedChangeListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy$OnRealSpeedChangeListener;

    invoke-virtual {p1, v1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->addRealSpeedChangeListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy$OnRealSpeedChangeListener;)V

    iput-boolean v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedListenerBound:Z
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    goto :goto_0

    :catchall_0
    move-exception p1

    :cond_0
    :goto_0
    if-eqz p2, :cond_1

    iget-boolean p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->statListenerBound:Z

    if-nez p1, :cond_1

    :try_start_1
    iget-object p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->onSpeedSignalChangeListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnSpeedSignalChangeListener;

    invoke-virtual {p2, p1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;->addSpeedSignalChangeListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnSpeedSignalChangeListener;)V

    iget-object p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->onCurrentSpeedChangeStatisticListener:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnCurrentSpeedChangeStatisticListener;

    invoke-virtual {p2, p1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;->addCurrentSpeedChangeListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy$OnCurrentSpeedChangeStatisticListener;)V

    iput-boolean v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->statListenerBound:Z
    :try_end_1
    .catchall {:try_start_1 .. :try_end_1} :catchall_1

    goto :goto_1

    :catchall_1
    move-exception p1

    :cond_1
    :goto_1
    iget-boolean p1, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->powerListenerBound:Z

    if-nez p1, :cond_3

    :try_start_2
    invoke-static {}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getInstance()Lcom/autosdk/bussiness/vehicle/BydAutoHub;

    move-result-object p1

    if-eqz p1, :cond_2

    invoke-virtual {p1}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getBydAutoBodyworkProxy()Lcom/autosdk/bussiness/vehicle/proxy/BydAutoBodyworkProxy;

    move-result-object p1

    goto :goto_2

    :cond_2
    const/4 p1, 0x0

    :goto_2
    if-eqz p1, :cond_3

    if-eqz p2, :cond_3

    new-instance v1, Lspi/x00;

    invoke-direct {v1, p0, p2}, Lspi/x00;-><init>(Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;Lcom/autosdk/bussiness/vehicle/proxy/BydAutoStatisticProxy;)V

    invoke-virtual {p1, v1}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoBodyworkProxy;->addPowerLevelListener(Lcom/autosdk/bussiness/vehicle/proxy/BydAutoBodyworkProxy$OnPowerLevelListener;)V

    iput-boolean v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->powerListenerBound:Z
    :try_end_2
    .catchall {:try_start_2 .. :try_end_2} :catchall_2

    goto :goto_3

    :catchall_2
    move-exception p1

    :cond_3
    :goto_3"""
    text = replace_once(text, init_before, init_after, 'BydAutoSpeed.init')

    real_before = """.method public realSpeed()D
    .locals 2

    invoke-static {}, Lcom/autonavi/portable/PortableSpeed;->kmh()D

    move-result-wide v0

    return-wide v0
.end method"""
    # 直接查询接口不附采样时间，不能用查询时间给过期的轮速续期。
    real_after = """.method public realSpeed()D
    .locals 6

    :try_start_0
    iget-object v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedProxy:Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

    if-eqz v0, :cond_invalid

    invoke-virtual {v0}, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;->isReady()Z

    move-result v0

    if-eqz v0, :cond_invalid

    iget-wide v2, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->lastCanRealMs:J

    iget-wide v0, p0, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->speedFromReal:D

    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v4

    invoke-static/range {v0 .. v5}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->isFreshCanSpeed(DJJ)Z

    move-result v2
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    if-eqz v2, :cond_invalid

    return-wide v0

    :catchall_0
    move-exception v0

    :cond_invalid
    sget-wide v0, Ljava/lang/Double;->NaN:D

    return-wide v0
.end method"""
    return replace_once(text, real_before, real_after, 'BydAutoSpeed.realSpeed')


def _patch_abs_auto_proxy(text: str) -> str:
    """仅对 Speed/Gearbox/Bodywork/Location 四个车身代理做 try-catch(Throwable) 安全挂载，无 BYD 框架设备零异常回退。"""
    before = """.method public attachDevice(Landroid/content/Context;)Z
    .locals 1

    const/4 v0, 0x0

    return v0
.end method"""
    after = """.method public attachDevice(Landroid/content/Context;)Z
    .locals 4

    const/4 v0, 0x0

    if-nez p1, :cond_ctx

    return v0

    :cond_ctx
    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->isReady()Z

    move-result v1

    const/4 v2, 0x1

    if-eqz v1, :cond_check_whitelist

    return v2

    :cond_check_whitelist
    instance-of v1, p0, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoSpeedProxy;

    if-nez v1, :cond_try_attach

    instance-of v1, p0, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoGearboxProxy;

    if-nez v1, :cond_try_attach

    instance-of v1, p0, Lcom/autosdk/bussiness/vehicle/proxy/BydAutoBodyworkProxy;

    if-nez v1, :cond_try_attach

    instance-of v1, p0, Lcom/autosdk/bussiness/vehicle/proxy/BYDAutoLocationProxy;

    if-nez v1, :cond_try_attach

    return v0

    :cond_try_attach
    :try_start_0
    invoke-virtual {p0, p1}, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->onCreateDevice(Landroid/content/Context;)Landroid/hardware/IBYDAutoDevice;

    move-result-object v1

    if-nez v1, :cond_got_dev

    return v0

    :cond_got_dev
    iget-object v3, p0, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->devRef:Ljava/util/concurrent/atomic/AtomicReference;

    invoke-virtual {v3, v1}, Ljava/util/concurrent/atomic/AtomicReference;->set(Ljava/lang/Object;)V

    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->onCreateListener()Landroid/hardware/IBYDAutoListener;

    move-result-object v1

    iput-object v1, p0, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->listener:Landroid/hardware/IBYDAutoListener;

    if-eqz v1, :cond_after_lis

    invoke-virtual {p0, v1}, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->registerListener(Landroid/hardware/IBYDAutoListener;)V

    :cond_after_lis
    invoke-virtual {p0}, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->onAttachDevice()V
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    return v2

    :catchall_0
    move-exception v1

    iget-object v1, p0, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->devRef:Ljava/util/concurrent/atomic/AtomicReference;

    const/4 v2, 0x0

    invoke-virtual {v1, v2}, Ljava/util/concurrent/atomic/AtomicReference;->set(Ljava/lang/Object;)V

    iput-object v2, p0, Lcom/autosdk/bussiness/vehicle/proxy/AbsAutoProxy;->listener:Landroid/hardware/IBYDAutoListener;

    return v0
.end method"""
    return replace_once(text, before, after, 'AbsAutoProxy.attachDevice')


def _patch_mvp_fragment_config(text: str) -> str:
    """修复全屏与虚拟屏往返时漏检 densityDpi、复用旧 DPI 预加载缓存池及连续配置变更旧回调覆盖问题。"""
    # 1) 新增 densityDpi 记忆字段 M3 与在途延迟回调引用 N3（按 DEX 字段字典序置于 L3 之后）
    field_before = """.field public final L3:Lcom/autosdk/common/storage/MapSharePreference;

.field public v1:Lspi/fd1;"""
    field_after = """.field public final L3:Lcom/autosdk/common/storage/MapSharePreference;

.field public M3:I

.field public N3:Ljava/lang/Runnable;

.field public v1:Lspi/fd1;"""
    text = replace_once(text, field_before, field_after, 'spi/gd1.fields')

    # 2) 构造方法初始化 M3 = -1
    ctor_before = """    iput v0, p0, Lspi/gd1;->I3:I

    iput v0, p0, Lspi/gd1;->J3:I"""
    ctor_after = """    iput v0, p0, Lspi/gd1;->I3:I

    iput v0, p0, Lspi/gd1;->J3:I

    iput v0, p0, Lspi/gd1;->M3:I"""
    text = replace_once(text, ctor_before, ctor_after, 'spi/gd1.<init>')

    # 3) 视图初始化时同步记录当前 densityDpi 到 M3
    init_before = """    iget p2, p1, Landroid/content/res/Configuration;->screenHeightDp:I

    iput p2, p0, Lspi/gd1;->I3:I

    iget p1, p1, Landroid/content/res/Configuration;->orientation:I"""
    init_after = """    iget p2, p1, Landroid/content/res/Configuration;->screenHeightDp:I

    iput p2, p0, Lspi/gd1;->I3:I

    iget p2, p1, Landroid/content/res/Configuration;->densityDpi:I

    iput p2, p0, Lspi/gd1;->M3:I

    iget p1, p1, Landroid/content/res/Configuration;->orientation:I"""
    text = replace_once(text, init_before, init_after, 'spi/gd1.initConfig')

    # 4) H(Configuration) 纳入 densityDpi 比对，避免自适应虚拟屏逻辑视口接近主屏时被短路忽略
    h_before = """    iget v0, p0, Lspi/gd1;->J3:I

    if-ne v6, v0, :cond_2

    if-nez v8, :cond_2

    return-object v1"""
    h_after = """    iget v0, p0, Lspi/gd1;->J3:I

    if-ne v6, v0, :cond_2

    iget v0, p1, Landroid/content/res/Configuration;->densityDpi:I

    iget v2, p0, Lspi/gd1;->M3:I

    if-ne v0, v2, :cond_2

    if-nez v8, :cond_2

    return-object v1"""
    text = replace_once(text, h_before, h_after, 'spi/gd1.H')

    # 5) F(Configuration) 扩为 .locals 13（v12 独立缓存 densityDpi，严禁在汇合点 :goto_1 后再读已被覆写的 p1）；
    # 入口先撤回并清空在途 N3，再校验 Fragment 处于 added 状态。
    f_entry_before = """.method public F(Landroid/content/res/Configuration;)V
    .locals 12

    const/4 v0, 0x1"""
    f_entry_after = """.method public F(Landroid/content/res/Configuration;)V
    .locals 13

    iget-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    if-eqz v0, :cond_no_pending_cfg

    invoke-static {v0}, Lcom/autosdk/bussiness/common/task/TaskManager;->removeCallbacks(Ljava/lang/Runnable;)V

    const/4 v0, 0x0

    iput-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    :cond_no_pending_cfg
    invoke-virtual {p0}, Landroidx/fragment/app/Fragment;->isAdded()Z

    move-result v0

    if-nez v0, :cond_added_ok

    return-void

    :cond_added_ok
    const/4 v0, 0x1"""
    text = replace_once(text, f_entry_before, f_entry_after, 'spi/gd1.F.entry')

    # 6) 入口将 p1.densityDpi 存入独立寄存器 v12（后续多个分支会复用 p1 存 Object[] 或 MapSharePreference）
    f_read_dpi_before = """    iget v6, p1, Landroid/content/res/Configuration;->orientation:I

    const/4 v7, 0x2"""
    f_read_dpi_after = """    iget v6, p1, Landroid/content/res/Configuration;->orientation:I

    iget v12, p1, Landroid/content/res/Configuration;->densityDpi:I

    const/4 v7, 0x2"""
    text = replace_once(text, f_read_dpi_before, f_read_dpi_after, 'spi/gd1.F.readDpi')

    # 7) 语言变更提前返回分支同步记录最新 densityDpi
    f_lang_before = """    invoke-virtual {p1, v0, v1}, Lcom/autosdk/bussiness/layer/LayerController;->updateStyle(IZ)V

    return-void"""
    f_lang_after = """    invoke-virtual {p1, v0, v1}, Lcom/autosdk/bussiness/layer/LayerController;->updateStyle(IZ)V

    iput v12, p0, Lspi/gd1;->M3:I

    return-void"""
    text = replace_once(text, f_lang_before, f_lang_after, 'spi/gd1.F.langSaveDpi')

    # 8) 屏幕方向/尺寸/DPI 变更分发前统一清空 l70/n70/m70 预加载缓存池，杜绝复用主屏 240dpi 旧视图
    f_dispatch_before = """    :goto_0
    iget-object v0, p0, Lspi/gd1;->v2:Lspi/ed1;

    invoke-interface {v0, p1}, Lspi/ed1;->onConfigurationChanged(Landroid/content/res/Configuration;)V

    goto/16 :goto_1"""
    f_dispatch_after = """    :goto_0
    invoke-static {}, Lspi/l70;->n()Lspi/l70;

    move-result-object v0

    invoke-virtual {v0}, Lspi/k70;->m()V

    invoke-static {}, Lspi/n70;->n()Lspi/n70;

    move-result-object v0

    invoke-virtual {v0}, Lspi/k70;->m()V

    invoke-static {}, Lspi/m70;->n()Lspi/m70;

    move-result-object v0

    invoke-virtual {v0}, Lspi/k70;->m()V

    iget-object v0, p0, Lspi/gd1;->v2:Lspi/ed1;

    invoke-interface {v0, p1}, Lspi/ed1;->onConfigurationChanged(Landroid/content/res/Configuration;)V

    goto/16 :goto_1"""
    text = replace_once(text, f_dispatch_before, f_dispatch_after, 'spi/gd1.F.clearPreload')

    # 9) 补齐纯 densityDpi 变更分发分支，并在公共尾部直接从 v12 写入 M3（严禁访问 p1）
    f_dpi_before = """    :cond_6
    invoke-static {}, Lspi/ac0;->B()Z"""
    f_dpi_after = """    :cond_6
    iget v9, p0, Lspi/gd1;->M3:I

    if-eq v12, v9, :cond_dpi_same

    iput v12, p0, Lspi/gd1;->M3:I

    iget-object v8, p0, Lspi/gd1;->v2:Lspi/ed1;

    if-eqz v8, :cond_dpi_same

    goto/16 :goto_0

    :cond_dpi_same
    invoke-static {}, Lspi/ac0;->B()Z"""
    text = replace_once(text, f_dpi_before, f_dpi_after, 'spi/gd1.F.dpiBranch')

    f_tail_before = """    iput v4, p0, Lspi/gd1;->I3:I

    iput v5, p0, Lspi/gd1;->J3:I

    return-void"""
    f_tail_after = """    iput v4, p0, Lspi/gd1;->I3:I

    iput v5, p0, Lspi/gd1;->J3:I

    iput v12, p0, Lspi/gd1;->M3:I

    return-void"""
    text = replace_once(text, f_tail_before, f_tail_after, 'spi/gd1.F.tail')

    # 10) onConfigurationChanged 在 H()==null 早退路径取消旧延迟任务（消除 A->B->A 快速回弹反向覆盖）
    cancel_null_before = """    if-nez v0, :cond_0

    iget-object p1, p1, Landroid/content/res/Configuration;->locale:Ljava/util/Locale;"""
    cancel_null_after = """    if-nez v0, :cond_0

    iget-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    if-eqz v0, :cond_cancel_null_done

    invoke-static {v0}, Lcom/autosdk/bussiness/common/task/TaskManager;->removeCallbacks(Ljava/lang/Runnable;)V

    const/4 v0, 0x0

    iput-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    :cond_cancel_null_done
    iget-object p1, p1, Landroid/content/res/Configuration;->locale:Ljava/util/Locale;"""
    text = replace_once(text, cancel_null_before, cancel_null_after, 'spi/gd1.onConfigurationChanged.cancelOnNull')

    # 11) onDestroy / onDestroyView 撤回并清空在途 N3，防止 back stack 已销毁视图被旧配置回调穿透
    destroy_before = """.method public onDestroy()V
    .locals 3

    const/4 v0, 0x1"""
    destroy_after = """.method public onDestroy()V
    .locals 3

    iget-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    if-eqz v0, :cond_d_no_cfg

    invoke-static {v0}, Lcom/autosdk/bussiness/common/task/TaskManager;->removeCallbacks(Ljava/lang/Runnable;)V

    const/4 v0, 0x0

    iput-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    :cond_d_no_cfg
    const/4 v0, 0x1"""
    text = replace_once(text, destroy_before, destroy_after, 'spi/gd1.onDestroy')

    destroy_view_before = """.method public onDestroyView()V
    .locals 3

    const/4 v0, 0x1"""
    destroy_view_after = """.method public onDestroyView()V
    .locals 3

    iget-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    if-eqz v0, :cond_dv_no_cfg

    invoke-static {v0}, Lcom/autosdk/bussiness/common/task/TaskManager;->removeCallbacks(Ljava/lang/Runnable;)V

    const/4 v0, 0x0

    iput-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    :cond_dv_no_cfg
    const/4 v0, 0x1"""
    text = replace_once(text, destroy_view_before, destroy_view_after, 'spi/gd1.onDestroyView')

    # 12) onConfigurationChanged 去掉语言限制，并在连发配置变更时取消旧延迟任务仅保留最新配置
    before = """    iput-boolean v0, p0, Lcom/autosdk/framework/fragmentcontainer/BaseFragment;->u:Z

    invoke-virtual {p0, p1}, Lspi/gd1;->G(Landroid/content/res/Configuration;)V

    if-eqz v0, :cond_2

    new-instance v0, Lspi/gd1$b;

    invoke-direct {v0, p0, p1}, Lspi/gd1$b;-><init>(Lspi/gd1;Landroid/content/res/Configuration;)V

    const-wide/16 v1, 0x64

    invoke-static {v0, v1, v2}, Lcom/autosdk/bussiness/common/task/TaskManager;->postDelayed(Ljava/lang/Runnable;J)V"""
    after = """    iput-boolean v0, p0, Lcom/autosdk/framework/fragmentcontainer/BaseFragment;->u:Z

    invoke-virtual {p0, p1}, Lspi/gd1;->G(Landroid/content/res/Configuration;)V

    iget-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    if-eqz v0, :cond_no_prev_cfg

    invoke-static {v0}, Lcom/autosdk/bussiness/common/task/TaskManager;->removeCallbacks(Ljava/lang/Runnable;)V

    :cond_no_prev_cfg
    new-instance v0, Lspi/gd1$b;

    invoke-direct {v0, p0, p1}, Lspi/gd1$b;-><init>(Lspi/gd1;Landroid/content/res/Configuration;)V

    iput-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;

    const-wide/16 v1, 0x64

    invoke-static {v0, v1, v2}, Lcom/autosdk/bussiness/common/task/TaskManager;->postDelayed(Ljava/lang/Runnable;J)V"""
    return replace_once(text, before, after, 'spi/gd1.onConfigurationChanged')


def _patch_dpi_util(text: str) -> str:
    """修复 DiLink 3.0(isRPlatform) 下 DPIUtil.y 仅更新 Application 资源及跨屏 widthPixels/heightPixels 僵死问题。"""
    before = """    invoke-virtual/range {p0 .. p0}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;

    move-result-object v3

    invoke-virtual {v3}, Landroid/content/res/Resources;->getDisplayMetrics()Landroid/util/DisplayMetrics;

    move-result-object v3

    invoke-virtual/range {p0 .. p0}, Landroid/content/Context;->getApplicationContext()Landroid/content/Context;

    move-result-object v4

    invoke-virtual {v4}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;

    move-result-object v4

    invoke-virtual {v4, v1, v3}, Landroid/content/res/Resources;->updateConfiguration(Landroid/content/res/Configuration;Landroid/util/DisplayMetrics;)V"""
    after = """    invoke-virtual/range {p0 .. p0}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;

    move-result-object v3

    invoke-virtual {v3}, Landroid/content/res/Resources;->getDisplayMetrics()Landroid/util/DisplayMetrics;

    move-result-object v3

    new-instance v5, Landroid/util/DisplayMetrics;

    invoke-direct {v5}, Landroid/util/DisplayMetrics;-><init>()V

    invoke-virtual {v5, v3}, Landroid/util/DisplayMetrics;->setTo(Landroid/util/DisplayMetrics;)V

    iget v6, v1, Landroid/content/res/Configuration;->screenWidthDp:I

    if-lez v6, :cond_keep_metrics_px

    iget v7, v1, Landroid/content/res/Configuration;->screenHeightDp:I

    if-lez v7, :cond_keep_metrics_px

    iget v8, v1, Landroid/content/res/Configuration;->densityDpi:I

    if-lez v8, :cond_keep_metrics_px

    int-to-float v8, v8

    const/high16 v9, 0x43200000    # 160.0f

    div-float/2addr v8, v9

    int-to-float v6, v6

    mul-float/2addr v6, v8

    invoke-static {v6}, Ljava/lang/Math;->round(F)I

    move-result v6

    iput v6, v5, Landroid/util/DisplayMetrics;->widthPixels:I

    int-to-float v7, v7

    mul-float/2addr v7, v8

    invoke-static {v7}, Ljava/lang/Math;->round(F)I

    move-result v7

    iput v7, v5, Landroid/util/DisplayMetrics;->heightPixels:I

    :cond_keep_metrics_px
    instance-of v4, v0, Landroid/app/Activity;

    if-eqz v4, :cond_sync_app_res

    invoke-virtual/range {p0 .. p0}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;

    move-result-object v4

    invoke-virtual {v4, v1, v5}, Landroid/content/res/Resources;->updateConfiguration(Landroid/content/res/Configuration;Landroid/util/DisplayMetrics;)V

    :cond_sync_app_res
    invoke-virtual/range {p0 .. p0}, Landroid/content/Context;->getApplicationContext()Landroid/content/Context;

    move-result-object v4

    invoke-virtual {v4}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;

    move-result-object v4

    invoke-virtual {v4, v1, v5}, Landroid/content/res/Resources;->updateConfiguration(Landroid/content/res/Configuration;Landroid/util/DisplayMetrics;)V"""
    return replace_once(text, before, after, 'DPIUtil.y.syncActivityResources')


def _patch_portable_speed_layout(text: str) -> str:
    """将车速球排版改为同步更新字号并自适应校准跨 DPI 圆环内径与底盘圆角，根除异步 post 竞态与圆环缩水。"""
    if '.class public final Lcom/autonavi/portable/PortableSpeedLayout;' not in text:
        raise RuntimeError('Unexpected PortableSpeedLayout.smali header')
    if 'Lcom/autonavi/portable/PortableSpeedLayout$1;' not in text:
        raise RuntimeError('Missing original async PortableSpeedLayout$1 anchor')
    return PORTABLE_SPEED_LAYOUT_SMALI


def _patch_location_controller(text: str) -> str:
    """关闭默认开启的 240MB×5 定位原始信号常驻写盘开关 signalRecordSwitch。"""
    before = """    iget-object p5, p0, Lcom/autosdk/bussiness/location/LocationController;->mPosService:Lcom/autonavi/gbl/pos/PosService;

    invoke-virtual {p5, v1, p4}, Lcom/autonavi/gbl/pos/PosService;->signalRecordSwitch(ZLcom/autonavi/gbl/pos/model/LocLogConf;)V"""
    after = """    iget-object p5, p0, Lcom/autosdk/bussiness/location/LocationController;->mPosService:Lcom/autonavi/gbl/pos/PosService;

    invoke-virtual {p5, v0, p4}, Lcom/autonavi/gbl/pos/PosService;->signalRecordSwitch(ZLcom/autonavi/gbl/pos/model/LocLogConf;)V"""
    text = replace_once(text, before, after, 'LocationController.signalRecordSwitch')
    # 原厂接口缺失时传 -999，轮速过期时传 NaN。两者均丢弃，保留 R 档负速度和真实零速。
    entry = """.method public setSpeed(DIJ)V
    .locals 3"""
    guard = """
    const-wide/16 v0, -0x3e7

    long-to-double v0, v0

    cmpl-double v0, p1, v0

    if-gtz v0, :cond_valid_speed

    return-void

    :cond_valid_speed"""
    return replace_once(text, entry, entry + '\n' + guard, 'LocationController.setSpeed')


def _patch_auto_application(text: str) -> str:
    """关闭默认每 6 秒执行一次的 MemTool 内存泄漏后台轮询 startTrackLeak。"""
    before = """    invoke-direct {p0, v0}, Lcom/byd/automap/application/AutoApplication;->startTrackLeak(Z)V"""
    after = """    invoke-direct {p0, v3}, Lcom/byd/automap/application/AutoApplication;->startTrackLeak(Z)V"""
    return replace_once(text, before, after, 'AutoApplication.startTrackLeak')


def _patch_location_base_instrument(text: str) -> str:
    """将真实定位回调接入 PortableTripTracker，驱动非导航巡航态自动记录行程。"""
    before = """    iget v2, p1, Lcom/autonavi/gbl/pos/model/LocInfo;->isSimulate:I

    const/4 v3, 0x1

    if-ne v2, v3, :cond_1

    return-void

    :cond_1
    iget-object v2, p1, Lcom/autonavi/gbl/pos/model/LocInfo;->matchInfo:Ljava/util/ArrayList;"""
    after = """    iget v2, p1, Lcom/autonavi/gbl/pos/model/LocInfo;->isSimulate:I

    const/4 v3, 0x1

    if-ne v2, v3, :cond_1

    return-void

    :cond_1
    invoke-static {p1}, Lcom/autonavi/portable/PortableTripTracker;->onLocInfo(Ljava/lang/Object;)V

    iget-object v2, p1, Lcom/autonavi/gbl/pos/model/LocInfo;->matchInfo:Ljava/util/ArrayList;"""
    return replace_once(text, before, after, 'LocationBaseInstrument.onLocInfoUpdate.trip')


def _patch_navi_presenter(text: str) -> str:
    """在车道引导隐藏补丁基础上，修复 NaviPresenter 构造重复启动、副驾回调竞态并按会话归属衔接巡航。"""
    text = road_lane.patch_navigation(text)

    # 1) 构造默认 isTripTrack=false，由 NaviPresenter$y0 读取开关后再决定是否开启，避免提前销毁误关闭
    init_flag_before = """    iput-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    iput-boolean p1, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z"""
    init_flag_after = """    iput-boolean p1, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    iput-boolean p1, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z"""
    text = replace_once(text, init_flag_before, init_flag_after, 'NaviPresenter.init.isTripTrackDefault')

    # 2) 移除构造函数内无视开关提前启动 startGpsTrack 的冗余逻辑，保留 trackFileName="" 初始化与 addObserver(p0)
    init_start_before = """    const-string v5, "Constructor, LocationController.lastLocation={?}"

    invoke-static {v4, v5, v3}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    new-instance v3, Ljava/lang/StringBuilder;

    invoke-direct {v3}, Ljava/lang/StringBuilder;-><init>()V

    invoke-static {}, Ljava/lang/System;->currentTimeMillis()J

    move-result-wide v5

    invoke-virtual {v3, v5, v6}, Ljava/lang/StringBuilder;->append(J)Ljava/lang/StringBuilder;

    const-string v5, "_"

    invoke-virtual {v3, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v3, v0}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    const-string v5, "_devicecode"

    invoke-virtual {v3, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v3}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v3

    iput-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    iget-boolean v3, p0, Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;->isContinueTrip:Z

    if-eqz v3, :cond_4

    invoke-static {}, Lcom/autosdk/bussiness/user/UserController;->getInstance()Lcom/autosdk/bussiness/user/UserController;

    move-result-object v3

    invoke-virtual {v3}, Lcom/autosdk/bussiness/user/UserController;->getUserTrackModel()Lcom/autosdk/bussiness/user/model/UserTrackModel;

    move-result-object v3

    const/16 v5, 0x193

    invoke-virtual {v3, v5}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->getIncompleteTrailIds(I)[I

    move-result-object v3

    new-instance v6, Ljava/lang/StringBuilder;

    invoke-direct {v6}, Ljava/lang/StringBuilder;-><init>()V

    const-string v7, "getTripData111\\uff1amMyTripIds.length==="

    invoke-virtual {v6, v7}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    if-nez v3, :cond_3

    const-string v7, "null"

    goto :goto_2

    :cond_3
    array-length v7, v3

    invoke-static {v7}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v7

    :goto_2
    invoke-virtual {v6, v7}, Ljava/lang/StringBuilder;->append(Ljava/lang/Object;)Ljava/lang/StringBuilder;

    invoke-virtual {v6}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v6

    new-array v7, p1, [Ljava/lang/Object;

    invoke-static {v4, v6, v7}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    if-eqz v3, :cond_4

    array-length v6, v3

    if-eqz v6, :cond_4

    invoke-static {}, Lcom/autosdk/bussiness/user/UserController;->getInstance()Lcom/autosdk/bussiness/user/UserController;

    move-result-object v6

    invoke-virtual {v6}, Lcom/autosdk/bussiness/user/UserController;->getUserTrackModel()Lcom/autosdk/bussiness/user/model/UserTrackModel;

    move-result-object v6

    array-length v7, v3

    sub-int/2addr v7, v0

    aget v0, v3, v7

    invoke-virtual {v6, v5, v0}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->getBehaviorDataById(II)Ljava/lang/String;

    move-result-object v0

    const-class v3, Lcom/autosdk/bussiness/user/bean/UserTripBean;

    invoke-static {v0, v3}, Lspi/uc0;->h(Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Lcom/autosdk/bussiness/user/bean/UserTripBean;

    invoke-virtual {v0}, Lcom/autosdk/bussiness/user/bean/UserTripBean;->getTrackFileName()Ljava/lang/String;

    move-result-object v0

    iput-object v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    new-instance v0, Ljava/lang/StringBuilder;

    invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V

    const-string v3, "onCreate startGpsTrack trackFileName\\uff1a"

    invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    iget-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    invoke-virtual {v0, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v0

    new-array p1, p1, [Ljava/lang/Object;

    invoke-static {v4, v0, p1}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    :cond_4
    invoke-static {}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->getInstance()Lcom/autosdk/drive/navi/utils/UserTrackUtil;

    move-result-object p1

    invoke-virtual {p1, v1}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->registerIGpsInfoGetter(Lcom/autonavi/gbl/user/usertrack/observer/IGpsInfoGetter;)V

    invoke-static {}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->getInstance()Lcom/autosdk/drive/navi/utils/UserTrackUtil;

    move-result-object v3

    iget-object p1, p0, Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;->mContext:Landroid/content/Context;

    invoke-static {p1}, Lspi/c60;->C(Landroid/content/Context;)Ljava/lang/String;

    move-result-object v4

    iget-object v5, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    const-wide/16 v6, 0x3e8

    invoke-direct {p0}, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->getFromPoiName()Ljava/lang/String;

    move-result-object p1

    invoke-static {p1, v2}, Lcom/autosdk/bussiness/common/POIFactory;->createPOI(Ljava/lang/String;Lcom/autosdk/bussiness/common/GeoPoint;)Lcom/autosdk/bussiness/common/POI;

    move-result-object v8

    invoke-virtual/range {v3 .. v8}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->startGpsTrack(Ljava/lang/String;Ljava/lang/String;JLcom/autosdk/bussiness/common/POI;)V

    invoke-static {}, Lcom/autosdk/bussiness/user/UserController;->getInstance()Lcom/autosdk/bussiness/user/UserController;"""
    init_start_after = """    const-string v5, "Constructor, LocationController.lastLocation={?}"

    invoke-static {v4, v5, v3}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    const-string v3, ""

    iput-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    invoke-static {}, Lcom/autosdk/bussiness/user/UserController;->getInstance()Lcom/autosdk/bussiness/user/UserController;"""
    text = replace_once(text, init_start_before, init_start_after, 'NaviPresenter.init.removeDuplicateStartTrack')

    # 3) 副驾拉取/回调/重启三处入口统一校验开关、实时设置、关闭态、文件名与当前会话归属
    dep_req_before = """.method private synthetic lambda$obtainGpsTrackDepInfo$53()V
    .locals 5

    invoke-static {}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->getInstance()Lcom/autosdk/drive/navi/utils/UserTrackUtil;"""
    dep_req_after = """.method private synthetic lambda$obtainGpsTrackDepInfo$53()V
    .locals 5

    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    if-eqz v0, :cond_skip_dep_req

    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z

    if-nez v0, :cond_skip_dep_req

    iget-object v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    invoke-static {v0}, Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z

    move-result v0

    if-nez v0, :cond_skip_dep_req

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :cond_skip_dep_req

    invoke-static {}, Lcom/autonavi/portable/PortableTripTracker;->isTripTrackEnabled()Z

    move-result v0

    if-nez v0, :cond_allow_dep_req

    :cond_skip_dep_req
    return-void

    :cond_allow_dep_req
    invoke-static {}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->getInstance()Lcom/autosdk/drive/navi/utils/UserTrackUtil;"""
    text = replace_once(text, dep_req_before, dep_req_after, 'NaviPresenter.obtainGpsTrackDepInfo.guard')

    dep_restart_before = """.method private synthetic lambda$onGpsTrackDepInfo$39(Ljava/lang/String;)V
    .locals 11

    invoke-static {}, Lcom/autosdk/bussiness/manager/SDKManager;->getInstance()Lcom/autosdk/bussiness/manager/SDKManager;"""
    dep_restart_after = """.method private synthetic lambda$onGpsTrackDepInfo$39(Ljava/lang/String;)V
    .locals 11

    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    if-eqz v0, :cond_skip_dep_restart

    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z

    if-nez v0, :cond_skip_dep_restart

    iget-object v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    invoke-static {v0}, Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z

    move-result v0

    if-nez v0, :cond_skip_dep_restart

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :cond_skip_dep_restart

    invoke-static {}, Lcom/autonavi/portable/PortableTripTracker;->isTripTrackEnabled()Z

    move-result v0

    if-nez v0, :cond_allow_dep_restart

    :cond_skip_dep_restart
    return-void

    :cond_allow_dep_restart
    invoke-static {}, Lcom/autosdk/bussiness/manager/SDKManager;->getInstance()Lcom/autosdk/bussiness/manager/SDKManager;"""
    text = replace_once(text, dep_restart_before, dep_restart_after, 'NaviPresenter.onGpsTrackDepInfo.restartGuard')

    dep_restart_call_before = """    invoke-static {}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->getInstance()Lcom/autosdk/drive/navi/utils/UserTrackUtil;

    move-result-object v1

    iget-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    const-wide/16 v4, 0x3e8

    invoke-direct {p0}, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->getFromPoiName()Ljava/lang/String;

    move-result-object v2

    new-instance v6, Lcom/autosdk/bussiness/common/GeoPoint;

    invoke-virtual {v0}, Landroid/location/Location;->getLongitude()D

    move-result-wide v7

    invoke-virtual {v0}, Landroid/location/Location;->getLatitude()D

    move-result-wide v9

    invoke-direct {v6, v7, v8, v9, v10}, Lcom/autosdk/bussiness/common/GeoPoint;-><init>(DD)V

    invoke-static {v2, v6}, Lcom/autosdk/bussiness/common/POIFactory;->createPOI(Ljava/lang/String;Lcom/autosdk/bussiness/common/GeoPoint;)Lcom/autosdk/bussiness/common/POI;

    move-result-object v6

    move-object v2, p1

    invoke-virtual/range {v1 .. v6}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->startGpsTrack(Ljava/lang/String;Ljava/lang/String;JLcom/autosdk/bussiness/common/POI;)V"""
    dep_restart_call_after = """    move-object v1, p0

    iget-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    const-wide/16 v4, 0x3e8

    invoke-direct {p0}, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->getFromPoiName()Ljava/lang/String;

    move-result-object v2

    new-instance v6, Lcom/autosdk/bussiness/common/GeoPoint;

    invoke-virtual {v0}, Landroid/location/Location;->getLongitude()D

    move-result-wide v7

    invoke-virtual {v0}, Landroid/location/Location;->getLatitude()D

    move-result-wide v9

    invoke-direct {v6, v7, v8, v9, v10}, Lcom/autosdk/bussiness/common/GeoPoint;-><init>(DD)V

    invoke-static {v2, v6}, Lcom/autosdk/bussiness/common/POIFactory;->createPOI(Ljava/lang/String;Lcom/autosdk/bussiness/common/GeoPoint;)Lcom/autosdk/bussiness/common/POI;

    move-result-object v6

    move-object v2, p1

    invoke-static/range {v1 .. v6}, Lcom/autonavi/portable/PortableTripTracker;->restartNaviTrackIfAllowed(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;JLjava/lang/Object;)V"""
    text = replace_once(text, dep_restart_call_before, dep_restart_call_after, 'NaviPresenter.onGpsTrackDepInfo.atomicRestart')

    dep_cb_before = """.method public onGpsTrackDepInfo(ILjava/lang/String;Ljava/lang/String;Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;)V
    .locals 4

    if-nez p4, :cond_0

    return-void

    :cond_0
    invoke-static {}, Lspi/j60;->a()Landroid/app/Application;"""
    dep_cb_after = """.method public onGpsTrackDepInfo(ILjava/lang/String;Ljava/lang/String;Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;)V
    .locals 4

    if-nez p4, :cond_0

    return-void

    :cond_0
    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    if-eqz v0, :cond_skip_dep_cb

    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z

    if-nez v0, :cond_skip_dep_cb

    iget-object v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;

    if-eqz v0, :cond_skip_dep_cb

    invoke-virtual {v0, p3}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :cond_skip_dep_cb

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :cond_skip_dep_cb

    invoke-static {}, Lcom/autonavi/portable/PortableTripTracker;->isTripTrackEnabled()Z

    move-result v0

    if-nez v0, :cond_allow_dep_cb

    :cond_skip_dep_cb
    return-void

    :cond_allow_dep_cb
    invoke-static {}, Lspi/j60;->a()Landroid/app/Application;"""
    text = replace_once(text, dep_cb_before, dep_cb_after, 'NaviPresenter.onGpsTrackDepInfo.ownerGuard')

    # 4) onDestroy 改由 PortableTripTracker.onNaviDestroy(p0) 按会话归属释放引用并条件解绑定位提供器
    destroy_before = """    invoke-static {}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->getInstance()Lcom/autosdk/drive/navi/utils/UserTrackUtil;

    move-result-object v0

    invoke-virtual {v0}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->unRegisterIGpsInfoGetter()V"""
    destroy_after = """    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->onNaviDestroy(Ljava/lang/Object;)V"""
    text = replace_once(text, destroy_before, destroy_after, 'NaviPresenter.onDestroy.onNaviDestroy')

    # 5) onDestroyView 与 onNaviStop(0) 的 closeGpsTrack 纳入会话归属校验，再调用 onExitNavi(p0)
    destroy_close_before = """    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    const/4 v2, 0x1

    if-eqz v0, :cond_1

    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z

    if-nez v0, :cond_1"""
    destroy_close_after = """    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    const/4 v2, 0x1

    if-eqz v0, :cond_1

    iget-boolean v0, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z

    if-nez v0, :cond_1

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :cond_1"""
    text = replace_once(text, destroy_close_before, destroy_close_after, 'NaviPresenter.onDestroyView.closeOwnerGuard')

    destroy_view_before = """    iget-object v0, p0, Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;->laneControl:Lcom/autosdk/drive/navi/presenter/LaneControl;

    invoke-virtual {v0}, Lcom/autosdk/drive/navi/presenter/LaneControl;->i()V

    return-void"""
    destroy_view_after = """    iget-object v0, p0, Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;->laneControl:Lcom/autosdk/drive/navi/presenter/LaneControl;

    invoke-virtual {v0}, Lcom/autosdk/drive/navi/presenter/LaneControl;->i()V

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->onExitNavi(Ljava/lang/Object;)V

    return-void"""
    text = replace_once(text, destroy_view_before, destroy_view_after, 'NaviPresenter.onDestroyView.onExitNavi')

    stop_close_before = """    iget-boolean p3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    if-eqz p3, :cond_0

    iget-boolean p3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z

    if-nez p3, :cond_0"""
    stop_close_after = """    iget-boolean p3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z

    if-eqz p3, :cond_0

    iget-boolean p3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isInvolvedCloseGpsTrack:Z

    if-nez p3, :cond_0

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z

    move-result p3

    if-eqz p3, :cond_0"""
    text = replace_once(text, stop_close_before, stop_close_after, 'NaviPresenter.onNaviStop.closeOwnerGuard')

    navi_stop_before = """    :cond_0
    iget-object p3, p0, Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;->laneControl:Lcom/autosdk/drive/navi/presenter/LaneControl;

    invoke-virtual {p3}, Lcom/autosdk/drive/navi/presenter/LaneControl;->j()V

    :cond_1"""
    navi_stop_after = """    :cond_0
    iget-object p3, p0, Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;->laneControl:Lcom/autosdk/drive/navi/presenter/LaneControl;

    invoke-virtual {p3}, Lcom/autosdk/drive/navi/presenter/LaneControl;->j()V

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->onExitNavi(Ljava/lang/Object;)V

    :cond_1"""
    return replace_once(text, navi_stop_before, navi_stop_after, 'NaviPresenter.onNaviStop.onExitNavi')


def _patch_navi_presenter_y0(text: str) -> str:
    """导航启动前绑定会话并结算巡航，将 isTripTrack 默认值改为 true，且断点续接安全过滤巡航与损坏记录。"""
    enter_before = """    invoke-virtual {v3}, Lcom/byd/sdk_model_lane/control/LaneRecorderController;->startDnpRecorder()V

    iget-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter$y0;->b:Lcom/autosdk/drive/navi/presenter/NaviPresenter;"""
    enter_after = """    invoke-virtual {v3}, Lcom/byd/sdk_model_lane/control/LaneRecorderController;->startDnpRecorder()V

    iget-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter$y0;->b:Lcom/autosdk/drive/navi/presenter/NaviPresenter;

    invoke-static {v3}, Lcom/autonavi/portable/PortableTripTracker;->onEnterNavi(Ljava/lang/Object;)V

    iget-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter$y0;->b:Lcom/autosdk/drive/navi/presenter/NaviPresenter;"""
    text = replace_once(text, enter_before, enter_after, 'NaviPresenter$y0.onEnterNavi')

    sp_before = """    sget-object v5, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->isTripTrack:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v4, v5, v0}, Lcom/autosdk/common/storage/MapSharePreference;->d(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)Z"""
    sp_after = """    sget-object v5, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->isTripTrack:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v4, v5, v1}, Lcom/autosdk/common/storage/MapSharePreference;->d(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)Z"""
    text = replace_once(text, sp_before, sp_after, 'NaviPresenter$y0.isTripTrackDefaultTrue')

    continue_before = """    iget-boolean v3, v3, Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;->isContinueTrip:Z

    if-eqz v3, :cond_e

    invoke-static {}, Lcom/autosdk/bussiness/user/UserController;->getInstance()Lcom/autosdk/bussiness/user/UserController;

    move-result-object v3

    invoke-virtual {v3}, Lcom/autosdk/bussiness/user/UserController;->getUserTrackModel()Lcom/autosdk/bussiness/user/model/UserTrackModel;

    move-result-object v3

    const/16 v4, 0x193

    invoke-virtual {v3, v4}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->getIncompleteTrailIds(I)[I

    move-result-object v3

    new-instance v5, Ljava/lang/StringBuilder;

    invoke-direct {v5}, Ljava/lang/StringBuilder;-><init>()V

    const-string v6, "getTripData111\\uff1amMyTripIds.length==="

    invoke-virtual {v5, v6}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    if-nez v3, :cond_d

    const-string v6, "null"

    goto :goto_6

    :cond_d
    array-length v6, v3

    invoke-static {v6}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v6

    :goto_6
    invoke-virtual {v5, v6}, Ljava/lang/StringBuilder;->append(Ljava/lang/Object;)Ljava/lang/StringBuilder;

    invoke-virtual {v5}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v5

    new-array v6, v0, [Ljava/lang/Object;

    invoke-static {v2, v5, v6}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    if-eqz v3, :cond_e

    array-length v5, v3

    if-eqz v5, :cond_e

    invoke-static {}, Lcom/autosdk/bussiness/user/UserController;->getInstance()Lcom/autosdk/bussiness/user/UserController;

    move-result-object v5

    invoke-virtual {v5}, Lcom/autosdk/bussiness/user/UserController;->getUserTrackModel()Lcom/autosdk/bussiness/user/model/UserTrackModel;

    move-result-object v5

    array-length v6, v3

    sub-int/2addr v6, v1

    aget v3, v3, v6

    invoke-virtual {v5, v4, v3}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->getBehaviorDataById(II)Ljava/lang/String;

    move-result-object v3

    const-class v4, Lcom/autosdk/bussiness/user/bean/UserTripBean;

    invoke-static {v3, v4}, Lspi/uc0;->h(Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;

    move-result-object v3

    check-cast v3, Lcom/autosdk/bussiness/user/bean/UserTripBean;

    invoke-virtual {v3}, Lcom/autosdk/bussiness/user/bean/UserTripBean;->getTrackFileName()Ljava/lang/String;

    move-result-object v3

    iget-object v4, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter$y0;->b:Lcom/autosdk/drive/navi/presenter/NaviPresenter;

    invoke-static {v4, v3}, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->access$1002(Lcom/autosdk/drive/navi/presenter/NaviPresenter;Ljava/lang/String;)Ljava/lang/String;

    new-instance v3, Ljava/lang/StringBuilder;

    invoke-direct {v3}, Ljava/lang/StringBuilder;-><init>()V

    const-string v4, "onCreate startGpsTrack trackFileName\\uff1a"

    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    iget-object v4, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter$y0;->b:Lcom/autosdk/drive/navi/presenter/NaviPresenter;

    invoke-static {v4}, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->access$1000(Lcom/autosdk/drive/navi/presenter/NaviPresenter;)Ljava/lang/String;

    move-result-object v4

    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v3}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v3

    new-array v4, v0, [Ljava/lang/Object;

    invoke-static {v2, v3, v4}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    :cond_e"""
    continue_after = """    iget-boolean v3, v3, Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;->isContinueTrip:Z

    if-eqz v3, :cond_e

    iget-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter$y0;->b:Lcom/autosdk/drive/navi/presenter/NaviPresenter;

    invoke-static {v3}, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->access$1000(Lcom/autosdk/drive/navi/presenter/NaviPresenter;)Ljava/lang/String;

    move-result-object v4

    invoke-static {v4}, Lcom/autonavi/portable/PortableTripTracker;->resolveContinueTrackFile(Ljava/lang/String;)Ljava/lang/String;

    move-result-object v4

    invoke-static {v3, v4}, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->access$1002(Lcom/autosdk/drive/navi/presenter/NaviPresenter;Ljava/lang/String;)Ljava/lang/String;

    :cond_e"""
    return replace_once(text, continue_before, continue_after, 'NaviPresenter$y0.safeContinueTrackFile')


def _patch_user_track_model(text: str) -> str:
    """在底层 UserTrackModel 统一做观察者原子去重，并为 iGpsInfoGetter 补齐 volatile 跨线程可见性。"""
    getter_before = """.field private iGpsInfoGetter:Lcom/autonavi/gbl/user/usertrack/observer/IGpsInfoGetter;"""
    getter_after = """.field private volatile iGpsInfoGetter:Lcom/autonavi/gbl/user/usertrack/observer/IGpsInfoGetter;"""
    text = replace_once(text, getter_before, getter_after, 'UserTrackModel.iGpsInfoGetter.volatile')

    before = """.method public addObserver(Lcom/autonavi/gbl/user/usertrack/observer/IUserTrackObserver;)V
    .locals 1

    if-eqz p1, :cond_0

    iget-object v0, p0, Lcom/autosdk/bussiness/user/model/UserTrackModel;->observers:Ljava/util/List;

    invoke-interface {v0, p1}, Ljava/util/List;->add(Ljava/lang/Object;)Z

    :cond_0
    return-void
.end method"""
    after = """.method public declared-synchronized addObserver(Lcom/autonavi/gbl/user/usertrack/observer/IUserTrackObserver;)V
    .locals 2

    monitor-enter p0

    if-eqz p1, :cond_0

    :try_start_0
    iget-object v0, p0, Lcom/autosdk/bussiness/user/model/UserTrackModel;->observers:Ljava/util/List;

    invoke-interface {v0, p1}, Ljava/util/List;->contains(Ljava/lang/Object;)Z

    move-result v1

    if-nez v1, :cond_0

    invoke-interface {v0, p1}, Ljava/util/List;->add(Ljava/lang/Object;)Z
    :try_end_0
    .catchall {:try_start_0 .. :try_end_0} :catchall_0

    :cond_0
    monitor-exit p0

    return-void

    :catchall_0
    move-exception p1

    monitor-exit p0

    throw p1
.end method"""
    return replace_once(text, before, after, 'UserTrackModel.addObserver.dedup')


def _patch_user_track_util(text: str) -> str:
    """修复平均速度除零、巡航写删前归属守卫、不写空壳、同步持久化基础里程快照并精确回传关闭结果。"""
    close_guard_before = """    invoke-static {v10, v7, v9}, Lcom/autosdk/bussiness/common/utils/Logger;->d(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    if-nez v4, :cond_0

    new-array v1, v8, [Ljava/lang/Object;

    const-string v2, "onCloseGpsTrack\\uff1agpsTrackDepthInfo is no so return !\""""
    close_guard_after = """    invoke-static {v10, v7, v9}, Lcom/autosdk/bussiness/common/utils/Logger;->d(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    invoke-static {v3}, Lcom/autonavi/portable/PortableTripTracker;->shouldProcessCruiseClose(Ljava/lang/String;)Z

    move-result v7

    if-nez v7, :cond_allow_close

    return-void

    :cond_allow_close
    if-nez v4, :cond_0

    invoke-static {v3, v1, v8}, Lcom/autonavi/portable/PortableTripTracker;->onCruiseCloseCallback(Ljava/lang/String;IZ)V

    new-array v1, v8, [Ljava/lang/Object;

    const-string v2, "onCloseGpsTrack\\uff1agpsTrackDepthInfo is no so return !\""""
    text = replace_once(text, close_guard_before, close_guard_after, 'UserTrackUtil.onCloseGpsTrack.ownerGuardAndNullDepthCb')

    null_model_before = """    if-nez v7, :cond_1

    new-array v1, v8, [Ljava/lang/Object;

    const-string v2, "onCloseGpsTrack\\uff1auserTrackModel is no so return !\""""
    null_model_after = """    if-nez v7, :cond_1

    invoke-static {v3, v1, v8}, Lcom/autonavi/portable/PortableTripTracker;->onCruiseCloseCallback(Ljava/lang/String;IZ)V

    new-array v1, v8, [Ljava/lang/Object;

    const-string v2, "onCloseGpsTrack\\uff1auserTrackModel is no so return !\""""
    text = replace_once(text, null_model_before, null_model_after, 'UserTrackUtil.onCloseGpsTrack.nullModelCb')

    fail_status_before = """    if-ne v1, v9, :cond_2

    invoke-virtual {v7, v12, v3, v13}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->delBehaviorData(ILjava/lang/String;I)I

    new-instance v1, Ljava/lang/StringBuilder;

    invoke-direct {v1}, Ljava/lang/StringBuilder;-><init>()V

    invoke-virtual {v1, v2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1, v11}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v1

    invoke-static {v1}, Lcom/autosdk/bussiness/common/utils/FileUtils;->deleteFile(Ljava/lang/String;)Z

    return-void

    :cond_2"""
    fail_status_after = """    if-ne v1, v9, :cond_2

    invoke-static {v7, v2, v3, v9}, Lcom/autonavi/portable/PortableTripTracker;->cleanupRejectedTrack(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;I)V

    return-void

    :cond_2"""
    text = replace_once(text, fail_status_before, fail_status_after, 'UserTrackUtil.onCloseGpsTrack.failStatusCleanup')

    short_dist_before = """    if-gez v1, :cond_3

    invoke-virtual {v7, v12, v3, v13}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->delBehaviorData(ILjava/lang/String;I)I

    new-instance v1, Ljava/lang/StringBuilder;

    invoke-direct {v1}, Ljava/lang/StringBuilder;-><init>()V

    invoke-virtual {v1, v2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1, v11}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v1

    invoke-static {v1}, Lcom/autosdk/bussiness/common/utils/FileUtils;->deleteFile(Ljava/lang/String;)Z

    return-void

    :cond_3"""
    short_dist_after = """    if-gez v1, :cond_3

    invoke-static {v7, v2, v3, v8}, Lcom/autonavi/portable/PortableTripTracker;->cleanupRejectedTrack(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;I)V

    return-void

    :cond_3"""
    text = replace_once(text, short_dist_before, short_dist_after, 'UserTrackUtil.onCloseGpsTrack.shortDistCleanup')

    sanitize_before = """    :cond_3
    iget-object v1, v4, Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;->trackPoints:Ljava/util/ArrayList;"""
    sanitize_after = """    :cond_3
    invoke-static {v4}, Lcom/autonavi/portable/PortableTripTracker;->sanitizeDepthInfo(Ljava/lang/Object;)V

    iget-object v1, v4, Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;->trackPoints:Ljava/util/ArrayList;"""
    text = replace_once(text, sanitize_before, sanitize_after, 'UserTrackUtil.onCloseGpsTrack.sanitizeDepthInfo')

    empty_pts_before = """    const-string v4, "onCloseGpsTrack\\uff1atrackPoints.isEmpty ! "

    invoke-static {v10, v4, v1}, Lcom/autosdk/bussiness/common/utils/Logger;->d(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    invoke-virtual {v7, v12, v3, v13}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->delBehaviorData(ILjava/lang/String;I)I

    new-instance v1, Ljava/lang/StringBuilder;

    invoke-direct {v1}, Ljava/lang/StringBuilder;-><init>()V

    invoke-virtual {v1, v2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1, v11}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    invoke-virtual {v1}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v1

    invoke-static {v1}, Lcom/autosdk/bussiness/common/utils/FileUtils;->deleteFile(Ljava/lang/String;)Z

    return-void

    :cond_4"""
    empty_pts_after = """    const-string v4, "onCloseGpsTrack\\uff1atrackPoints.isEmpty ! "

    invoke-static {v10, v4, v1}, Lcom/autosdk/bussiness/common/utils/Logger;->d(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    invoke-static {v7, v2, v3, v8}, Lcom/autonavi/portable/PortableTripTracker;->cleanupRejectedTrack(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;I)V

    return-void

    :cond_4"""
    text = replace_once(text, empty_pts_before, empty_pts_after, 'UserTrackUtil.onCloseGpsTrack.emptyPointsCleanup')

    avg_before = """    new-instance v11, Ljava/math/BigDecimal;

    div-float/2addr v9, v2

    float-to-double v14, v9

    invoke-direct {v11, v14, v15}, Ljava/math/BigDecimal;-><init>(D)V

    const/4 v2, 0x2

    const/4 v9, 0x4

    invoke-virtual {v11, v2, v9}, Ljava/math/BigDecimal;->setScale(II)Ljava/math/BigDecimal;

    move-result-object v2

    invoke-virtual {v2}, Ljava/math/BigDecimal;->floatValue()F

    move-result v2"""
    avg_after = """    iget-wide v11, v4, Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;->distance:J

    iget-wide v14, v4, Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;->duration:J

    invoke-static {v11, v12, v14, v15}, Lcom/autonavi/portable/PortableTripTracker;->safeAverageSpeed(JJ)F

    move-result v2"""
    text = replace_once(text, avg_before, avg_after, 'UserTrackUtil.safeAverageSpeed')

    snapshot_before = """    :goto_0
    new-instance v2, Lcom/autosdk/bussiness/common/GeoPoint;"""
    snapshot_after = """    :goto_0
    invoke-static {v7, v3, v1}, Lcom/autonavi/portable/PortableTripTracker;->persistBasicTripSnapshot(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;)V

    new-instance v2, Lcom/autosdk/bussiness/common/GeoPoint;"""
    text = replace_once(text, snapshot_before, snapshot_after, 'UserTrackUtil.onCloseGpsTrack.persistBasicSnapshot')

    dep_recover_before = """.method public onGpsTrackDepInfo(ILjava/lang/String;Ljava/lang/String;Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;)V
    .locals 0

    return-void
.end method"""
    dep_recover_after = """.method public onGpsTrackDepInfo(ILjava/lang/String;Ljava/lang/String;Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;)V
    .locals 1

    invoke-static {p3}, Lcom/autonavi/portable/PortableTripTracker;->shouldSettleRecoveredCruise(Ljava/lang/String;)Z

    move-result v0

    if-eqz v0, :cond_0

    invoke-virtual {p0, p1, p2, p3, p4}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->onCloseGpsTrack(ILjava/lang/String;Ljava/lang/String;Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;)V

    :cond_0
    return-void
.end method"""
    text = replace_once(text, dep_recover_before, dep_recover_after, 'UserTrackUtil.onGpsTrackDepInfo.recoverCruise')

    start_before = """    const/4 p2, -0x1

    if-ne p1, p2, :cond_0

    return-void

    :cond_0
    const/4 p2, 0x1"""
    start_after = """    const/4 p2, -0x1

    if-ne p1, p2, :cond_0

    invoke-static {p3}, Lcom/autonavi/portable/PortableTripTracker;->onCruiseStartFailed(Ljava/lang/String;)V

    return-void

    :cond_0
    invoke-static {p3}, Lcom/autonavi/portable/PortableTripTracker;->isCruiseTrackFile(Ljava/lang/String;)Z

    move-result p2

    if-eqz p2, :cond_not_cruise_start

    return-void

    :cond_not_cruise_start
    const/4 p2, 0x1"""
    return replace_once(text, start_before, start_after, 'UserTrackUtil.onStartGpsTrack.cruiseGuard')


def _patch_user_track_util_c(text: str) -> str:
    """将逆地理最终写库纳入 CRUISE_SETTLE_LOCK 一致性保护，落库成功（ret==0）后发送本地 trip_change 事件并按类型决定是否重置导航计数。"""
    before = """    const/16 v3, 0x193

    const/4 v4, 0x1

    invoke-virtual {v0, v3, v1, v2, v4}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->setBehaviorData(ILjava/lang/String;Ljava/lang/String;I)I

    invoke-static {p1}, Lspi/ea0;->A(I)V

    return-void"""
    after = """    invoke-static {v0, v1, v2}, Lcom/autonavi/portable/PortableTripTracker;->commitFinalTripRecord(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;)I

    move-result v0

    if-nez v0, :cond_skip_notify

    invoke-static {v1}, Lcom/autonavi/portable/PortableTripTracker;->isCruiseTrackFile(Ljava/lang/String;)Z

    move-result v0

    if-nez v0, :cond_emit_trip_change

    invoke-static {p1}, Lspi/ea0;->A(I)V

    :cond_emit_trip_change
    invoke-static {}, Lspi/ps5;->c()Lspi/ps5;

    move-result-object v0

    new-instance v1, Lspi/jc1;

    const-string v2, "trip_change"

    const-string v3, "local"

    invoke-direct {v1, v2, v3}, Lspi/jc1;-><init>(Ljava/lang/String;Ljava/lang/String;)V

    invoke-virtual {v0, v1}, Lspi/ps5;->l(Ljava/lang/Object;)V

    :cond_skip_notify
    return-void"""
    return replace_once(text, before, after, 'UserTrackUtil$c.notifyTripChange')


def _patch_user_track_util_g(text: str) -> str:
    """巡航起点隔离导航 mStartPoi 直接逆地理命名，并修复正式导航 mStartPoi 为空导致 NPE 丢弃行程。"""
    before = """    if-eqz v1, :cond_2

    const/4 v1, 0x1

    new-array v1, v1, [Ljava/lang/Object;

    iget-object v3, p0, Lcom/autosdk/drive/navi/utils/UserTrackUtil$g;->d:Lcom/autosdk/drive/navi/utils/UserTrackUtil;

    invoke-static {v3}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->access$300(Lcom/autosdk/drive/navi/utils/UserTrackUtil;)Lcom/autosdk/bussiness/common/POI;

    move-result-object v3

    invoke-virtual {v3}, Lcom/autosdk/bussiness/common/POI;->getName()Ljava/lang/String;

    move-result-object v3

    aput-object v3, v1, v0

    const-string v3, "startPoiName :{?}"

    invoke-static {v2, v3, v1}, Lcom/autosdk/bussiness/common/utils/Logger;->d(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V"""
    after = """    if-eqz v1, :cond_2

    iget-object v1, p0, Lcom/autosdk/drive/navi/utils/UserTrackUtil$g;->b:Lcom/autosdk/bussiness/user/bean/UserTripBean;

    invoke-virtual {v1}, Lcom/autosdk/bussiness/user/bean/UserTripBean;->getTrackFileName()Ljava/lang/String;

    move-result-object v1

    invoke-static {v1}, Lcom/autonavi/portable/PortableTripTracker;->isCruiseTrackFile(Ljava/lang/String;)Z

    move-result v1

    if-eqz v1, :cond_navi_start_poi

    const/4 v1, 0x0

    invoke-static {p1, v1}, Lspi/zn0;->y(Lcom/autonavi/gbl/search/model/SearchNearestResult;Lcom/autosdk/bussiness/common/POI;)Ljava/lang/String;

    move-result-object p1

    goto/16 :goto_1

    :cond_navi_start_poi
    const/4 v1, 0x1

    new-array v1, v1, [Ljava/lang/Object;

    iget-object v3, p0, Lcom/autosdk/drive/navi/utils/UserTrackUtil$g;->d:Lcom/autosdk/drive/navi/utils/UserTrackUtil;

    invoke-static {v3}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->access$300(Lcom/autosdk/drive/navi/utils/UserTrackUtil;)Lcom/autosdk/bussiness/common/POI;

    move-result-object v3

    if-eqz v3, :cond_null_start_poi

    invoke-virtual {v3}, Lcom/autosdk/bussiness/common/POI;->getName()Ljava/lang/String;

    move-result-object v3

    goto :cond_log_start_poi

    :cond_null_start_poi
    const/4 v3, 0x0

    :cond_log_start_poi
    aput-object v3, v1, v0

    const-string v3, "startPoiName :{?}"

    invoke-static {v2, v3, v1}, Lcom/autosdk/bussiness/common/utils/Logger;->d(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V"""
    return replace_once(text, before, after, 'UserTrackUtil$g.nullSafeAndCruiseStartPoi')


def _patch_user_track_util_e(text: str) -> str:
    """巡航终点隔离导航 mEndPoi 直接逆地理命名，并修复正式导航 mIsArriveDestination 拆箱 NPE。"""
    before = """    if-eqz v1, :cond_1

    iget-object v1, p0, Lcom/autosdk/drive/navi/utils/UserTrackUtil$e;->c:Lcom/autosdk/drive/navi/utils/UserTrackUtil;

    invoke-static {v1}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->access$100(Lcom/autosdk/drive/navi/utils/UserTrackUtil;)Ljava/lang/Boolean;

    move-result-object v1

    invoke-virtual {v1}, Ljava/lang/Boolean;->booleanValue()Z

    move-result v1"""
    after = """    if-eqz v1, :cond_1

    iget-object v1, p0, Lcom/autosdk/drive/navi/utils/UserTrackUtil$e;->b:Lcom/autosdk/bussiness/user/bean/UserTripBean;

    invoke-virtual {v1}, Lcom/autosdk/bussiness/user/bean/UserTripBean;->getTrackFileName()Ljava/lang/String;

    move-result-object v1

    invoke-static {v1}, Lcom/autonavi/portable/PortableTripTracker;->isCruiseTrackFile(Ljava/lang/String;)Z

    move-result v1

    if-eqz v1, :cond_navi_end_poi

    const/4 v1, 0x0

    invoke-static {p1, v1}, Lspi/zn0;->y(Lcom/autonavi/gbl/search/model/SearchNearestResult;Lcom/autosdk/bussiness/common/POI;)Ljava/lang/String;

    move-result-object p1

    goto :goto_0

    :cond_navi_end_poi
    iget-object v1, p0, Lcom/autosdk/drive/navi/utils/UserTrackUtil$e;->c:Lcom/autosdk/drive/navi/utils/UserTrackUtil;

    invoke-static {v1}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->access$100(Lcom/autosdk/drive/navi/utils/UserTrackUtil;)Ljava/lang/Boolean;

    move-result-object v1

    if-eqz v1, :cond_0

    invoke-virtual {v1}, Ljava/lang/Boolean;->booleanValue()Z

    move-result v1"""
    return replace_once(text, before, after, 'UserTrackUtil$e.nullSafeAndCruiseEndPoi')


def _patch_trip_setting_view(text: str) -> str:
    """将“自动记录行程”设置页读取 SP 开关时的默认值改为 true，与实际默认开启行为一致。"""
    before = """    sget-object v2, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->isTripTrack:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v1, v2, v0}, Lcom/autosdk/common/storage/MapSharePreference;->d(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)Z"""
    after = """    sget-object v2, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->isTripTrack:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    const/4 v3, 0x1

    invoke-virtual {v1, v2, v3}, Lcom/autosdk/common/storage/MapSharePreference;->d(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)Z"""
    return replace_once(text, before, after, 'spi/yk2.R0.isTripTrackDefaultTrue')


def _patch_trip_setting_disable_cb(text: str) -> str:
    """用户确认关闭“自动记录行程”开关时，立即结算并停止当前进行中的巡航记录。"""
    before = """    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->isTripTrack:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {p1, v1, v0}, Lcom/autosdk/common/storage/MapSharePreference;->j(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)V

    invoke-static {}, Lcom/autosdk/bussiness/track/MapTrackUtil;->getInstance()Lcom/autosdk/bussiness/track/MapTrackUtil;"""
    after = """    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->isTripTrack:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {p1, v1, v0}, Lcom/autosdk/common/storage/MapSharePreference;->j(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)V

    invoke-static {}, Lcom/autonavi/portable/PortableTripTracker;->onTripSwitchDisabled()V

    invoke-static {}, Lcom/autosdk/bussiness/track/MapTrackUtil;->getInstance()Lcom/autosdk/bussiness/track/MapTrackUtil;"""
    return replace_once(text, before, after, 'spi/yk2$a.onTripSwitchDisabled')


def _patch_my_trip_presenter(text: str) -> str:
    """让出行记录列表页响应本地 trip_change 事件，并在 IO 线程构造快照、主线程统一发布与边界防护。"""
    io_load_before = """.method private synthetic lambda$getTripData$0(Lspi/e34;)V
    .locals 7
    .annotation system Ldalvik/annotation/Throws;
        value = {
            Ljava/lang/Exception;
        }
    .end annotation

    new-instance v0, Ljava/util/ArrayList;

    invoke-direct {v0}, Ljava/util/ArrayList;-><init>()V

    invoke-static {}, Lcom/autosdk/bussiness/user/UserController;->getInstance()Lcom/autosdk/bussiness/user/UserController;

    move-result-object v1

    invoke-virtual {v1}, Lcom/autosdk/bussiness/user/UserController;->getUserTrackModel()Lcom/autosdk/bussiness/user/model/UserTrackModel;

    move-result-object v1

    const/16 v2, 0x193

    invoke-virtual {v1, v2}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->getBehaviorDataIds(I)[I

    move-result-object v1

    iput-object v1, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripIds:[I

    sget-object v1, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->TAG:Ljava/lang/String;

    new-instance v3, Ljava/lang/StringBuilder;

    invoke-direct {v3}, Ljava/lang/StringBuilder;-><init>()V

    const-string v4, "getTripData\\uff1amMyTripIds.length==="

    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    iget-object v4, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripIds:[I

    if-nez v4, :cond_0

    const-string v4, "null"

    goto :goto_0

    :cond_0
    array-length v4, v4

    invoke-static {v4}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v4

    :goto_0
    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/Object;)Ljava/lang/StringBuilder;

    invoke-virtual {v3}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v3

    const/4 v4, 0x0

    new-array v5, v4, [Ljava/lang/Object;

    invoke-static {v1, v3, v5}, Lcom/autosdk/bussiness/common/utils/Logger;->d(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    iget-object v1, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripIds:[I

    if-eqz v1, :cond_4

    array-length v3, v1

    if-nez v3, :cond_1

    goto :goto_2

    :cond_1
    array-length v3, v1

    :goto_1
    if-ge v4, v3, :cond_2

    aget v5, v1, v4

    invoke-static {}, Lcom/autosdk/bussiness/user/UserController;->getInstance()Lcom/autosdk/bussiness/user/UserController;

    move-result-object v6

    invoke-virtual {v6}, Lcom/autosdk/bussiness/user/UserController;->getUserTrackModel()Lcom/autosdk/bussiness/user/model/UserTrackModel;

    move-result-object v6

    invoke-virtual {v6, v2, v5}, Lcom/autosdk/bussiness/user/model/UserTrackModel;->getBehaviorDataById(II)Ljava/lang/String;

    move-result-object v5

    const-class v6, Lcom/autosdk/bussiness/user/bean/UserTripBean;

    invoke-static {v5, v6}, Lspi/uc0;->h(Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;

    move-result-object v5

    check-cast v5, Lcom/autosdk/bussiness/user/bean/UserTripBean;

    invoke-interface {v0, v5}, Ljava/util/List;->add(Ljava/lang/Object;)Z

    add-int/lit8 v4, v4, 0x1

    goto :goto_1

    :cond_2
    invoke-interface {p1}, Lspi/e34;->isDisposed()Z

    move-result v1

    if-nez v1, :cond_3

    invoke-interface {p1, v0}, Lspi/u24;->onNext(Ljava/lang/Object;)V

    invoke-interface {p1}, Lspi/u24;->onComplete()V

    :cond_3
    return-void

    :cond_4
    :goto_2
    invoke-interface {p1}, Lspi/e34;->isDisposed()Z

    move-result v1

    if-nez v1, :cond_5

    invoke-interface {p1, v0}, Lspi/u24;->onNext(Ljava/lang/Object;)V

    invoke-interface {p1}, Lspi/u24;->onComplete()V

    :cond_5
    return-void
.end method"""
    io_load_after = """.method private synthetic lambda$getTripData$0(Lspi/e34;)V
    .locals 2
    .annotation system Ldalvik/annotation/Throws;
        value = {
            Ljava/lang/Exception;
        }
    .end annotation

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->loadTripListSnapshot(Ljava/lang/Object;)Ljava/util/List;

    move-result-object v0

    invoke-interface {p1}, Lspi/e34;->isDisposed()Z

    move-result v1

    if-nez v1, :cond_0

    invoke-interface {p1, v0}, Lspi/u24;->onNext(Ljava/lang/Object;)V

    invoke-interface {p1}, Lspi/u24;->onComplete()V

    :cond_0
    return-void
.end method"""
    text = replace_once(text, io_load_before, io_load_after, 'MyTripPresenter.getTripData.snapshotLoad')

    main_publish_before = """.method private synthetic lambda$getTripData$1(Ljava/util/List;)V
    .locals 3
    .annotation system Ldalvik/annotation/Throws;
        value = {
            Ljava/lang/Exception;
        }
    .end annotation

    sget-object v0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->TAG:Ljava/lang/String;"""
    main_publish_after = """.method private synthetic lambda$getTripData$1(Ljava/util/List;)V
    .locals 3
    .annotation system Ldalvik/annotation/Throws;
        value = {
            Ljava/lang/Exception;
        }
    .end annotation

    invoke-static {p0, p1}, Lcom/autonavi/portable/PortableTripTracker;->acceptTripListSnapshot(Ljava/lang/Object;Ljava/util/List;)[I

    move-result-object v0

    if-nez v0, :cond_accept_snap

    return-void

    :cond_accept_snap
    iput-object v0, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripIds:[I

    sget-object v0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->TAG:Ljava/lang/String;"""
    text = replace_once(text, main_publish_before, main_publish_after, 'MyTripPresenter.getTripData.atomicMainPublish')

    select_guard_before = """    if-ltz p1, :cond_4

    iget-object v1, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripItems:Ljava/util/ArrayList;

    invoke-virtual {v1}, Ljava/util/ArrayList;->size()I

    move-result v1

    if-lt p1, v1, :cond_0

    goto/16 :goto_1

    :cond_0"""
    select_guard_after = """    if-ltz p1, :cond_4

    iget-object v1, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripItems:Ljava/util/ArrayList;

    invoke-virtual {v1}, Ljava/util/ArrayList;->size()I

    move-result v1

    if-ge p1, v1, :cond_4

    iget-object v1, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripIds:[I

    if-eqz v1, :cond_4

    array-length v1, v1

    if-lt p1, v1, :cond_0

    goto/16 :goto_1

    :cond_0"""
    text = replace_once(text, select_guard_before, select_guard_after, 'MyTripPresenter.onItemSelect.idsBoundsGuard')

    create_before = """    invoke-virtual {v0, v1}, Lcom/autosdk/bussiness/user/model/SyncSdkModel;->addObserver(Lcom/autonavi/gbl/user/syncsdk/observer/ISyncSDKServiceObserver;)V

    return-void"""
    create_after = """    invoke-virtual {v0, v1}, Lcom/autosdk/bussiness/user/model/SyncSdkModel;->addObserver(Lcom/autonavi/gbl/user/syncsdk/observer/ISyncSDKServiceObserver;)V

    invoke-static {}, Lspi/ps5;->c()Lspi/ps5;

    move-result-object v0

    invoke-virtual {v0, p0}, Lspi/ps5;->j(Ljava/lang/Object;)Z

    move-result v0

    if-nez v0, :cond_eb_reg

    invoke-static {}, Lspi/ps5;->c()Lspi/ps5;

    move-result-object v0

    invoke-virtual {v0, p0}, Lspi/ps5;->q(Ljava/lang/Object;)V

    :cond_eb_reg
    return-void"""
    text = replace_once(text, create_before, create_after, 'MyTripPresenter.onCreate.registerEventBus')

    destroy_before = """    invoke-virtual {v0, v1}, Lcom/autosdk/bussiness/user/model/SyncSdkModel;->removeObserver(Lcom/autonavi/gbl/user/syncsdk/observer/ISyncSDKServiceObserver;)V

    iget-object v0, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->compositeDisposable:Lspi/r34;"""
    destroy_after = """    invoke-virtual {v0, v1}, Lcom/autosdk/bussiness/user/model/SyncSdkModel;->removeObserver(Lcom/autonavi/gbl/user/syncsdk/observer/ISyncSDKServiceObserver;)V

    invoke-static {p0}, Lcom/autonavi/portable/PortableTripTracker;->clearTripListState(Ljava/lang/Object;)V

    invoke-static {}, Lspi/ps5;->c()Lspi/ps5;

    move-result-object v0

    invoke-virtual {v0, p0}, Lspi/ps5;->j(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :cond_eb_unreg

    invoke-static {}, Lspi/ps5;->c()Lspi/ps5;

    move-result-object v0

    invoke-virtual {v0, p0}, Lspi/ps5;->t(Ljava/lang/Object;)V

    :cond_eb_unreg
    iget-object v0, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->compositeDisposable:Lspi/r34;"""
    text = replace_once(text, destroy_before, destroy_after, 'MyTripPresenter.onDestroyView.unregisterEventBus')

    handler_anchor = """.method public onStartGpsTrack(ILjava/lang/String;Ljava/lang/String;)V
    .locals 0

    return-void
.end method"""
    handler_added = handler_anchor + """

.method public onTripChangeEvent(Lspi/jc1;)V
    .locals 2
    .annotation runtime Lspi/ys5;
        threadMode = .enum Lorg/greenrobot/eventbus/ThreadMode;->MAIN:Lorg/greenrobot/eventbus/ThreadMode;
    .end annotation

    if-eqz p1, :cond_0

    const-string v0, "trip_change"

    invoke-virtual {p1}, Lspi/jc1;->b()Ljava/lang/String;

    move-result-object v1

    invoke-virtual {v0, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :cond_0

    const-string v0, "local"

    invoke-virtual {p1}, Lspi/jc1;->a()Ljava/lang/String;

    move-result-object v1

    invoke-virtual {v0, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :cond_0

    iget-object v0, p0, Lspi/cd1;->mMvpView:Lspi/fd1;

    if-eqz v0, :cond_0

    invoke-virtual {p0}, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->getTripData()V

    invoke-virtual {p0}, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->getTotalDistance()V

    :cond_0
    return-void
.end method"""
    return replace_once(text, handler_anchor, handler_added, 'MyTripPresenter.onTripChangeEvent')


def _patch_shutdown_receiver(text: str) -> str:
    """在系统关机与快速关机（killProcess）广播入口立即结算当前巡航行程。"""
    before = """    if-eqz v0, :cond_3

    const-string v0, "from_quickboot"

    const/4 v1, 0x0

    invoke-virtual {p2, v0, v1}, Landroid/content/Intent;->getBooleanExtra(Ljava/lang/String;Z)Z"""
    after = """    if-eqz v0, :cond_3

    invoke-static {}, Lcom/autonavi/portable/PortableTripTracker;->onPowerDown()V

    const-string v0, "from_quickboot"

    const/4 v1, 0x0

    invoke-virtual {p2, v0, v1}, Landroid/content/Intent;->getBooleanExtra(Ljava/lang/String;Z)Z"""
    return replace_once(text, before, after, 'ShutdownBroadcastReceiver.onPowerDown')


def _patch_main_activity(text: str) -> str:
    """比亚迪电源下电（powerLevel==0）及主界面真正销毁前均立即结算未完成的巡航行程。"""
    power_before = """    if-nez p0, :cond_0

    invoke-static {}, Lspi/re2;->h()V"""
    power_after = """    if-nez p0, :cond_0

    invoke-static {}, Lcom/autonavi/portable/PortableTripTracker;->onPowerDown()V

    invoke-static {}, Lspi/re2;->h()V"""
    text = replace_once(text, power_before, power_after, 'MainActivity.checkIsPowerDown.onPowerDown')

    destroy_before = """    iget-boolean v1, p0, Lcom/byd/automap/activity/MainActivity;->isSecondMainActivityFinish:Z

    if-eqz v1, :cond_0

    return-void

    :cond_0
    invoke-static {}, Lcom/autonavi/skin/uitls/AppChannelUtils;->clearFirstStartAppTag()V"""
    destroy_after = """    iget-boolean v1, p0, Lcom/byd/automap/activity/MainActivity;->isSecondMainActivityFinish:Z

    if-eqz v1, :cond_0

    return-void

    :cond_0
    invoke-static {}, Lcom/autonavi/portable/PortableTripTracker;->onAppDestroy()V

    invoke-static {}, Lcom/autonavi/skin/uitls/AppChannelUtils;->clearFirstStartAppTag()V"""
    return replace_once(text, destroy_before, destroy_after, 'MainActivity.onDestroy.onAppDestroy')


def _patch_lane_defaults(text: str) -> str:
    """替换 LaneDefaults 为生效状态固定 5、真实鉴权状态留档、laneNaviEnable 硬编码 true、全星座 GSV 与渲染状态重置的实现。"""
    if '.class public final Lcom/autonavi/portable/LaneDefaults;' not in text:
        raise RuntimeError('Unexpected LaneDefaults.smali header')
    if '.method public static effectiveLocalState(I)I' not in text:
        raise RuntimeError('Missing effectiveLocalState in original LaneDefaults.smali')
    return LANE_DEFAULTS_SMALI


_PATCHERS = {
    road_lane.PRESENTER: road_lane.patch_presenter,
    road_lane.NAVIGATION: _patch_navi_presenter,
    road_lane.LISTENER: road_lane.patch_listener,
    'smali_classes2/com/byd/automap/receiver/ShutdownBroadcastReceiver.smali': _patch_shutdown_receiver,
    'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo.smali': _patch_map_func_two,
    'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo$c.smali': _patch_map_func_two_callback,
    'smali_classes2/spi/pa3$b.smali': _patch_gray_config_callback,
    'smali_classes5/com/byd/sdk_model_lane/aos/LaneAosManager.smali': _patch_lane_aos_manager,
    'smali_classes5/com/byd/sdk_model_lane/LaneSdkServiceImp.smali': _patch_lane_sdk_service,
    'smali_classes5/com/byd/sdk_model_lane/observer/LaneMapViewObserver.smali': _patch_lane_map_view_observer,
    'smali_classes9/spi/gd1.smali': _patch_mvp_fragment_config,
    'smali_classes10/spi/h70.smali': _patch_h70,
    'smali_classes10/com/autosdk/bussiness/sensor/host/BaseSensorController.smali': _patch_base_sensor_controller,
    'smali_classes10/com/autosdk/bussiness/user/model/UserTrackModel.smali': _patch_user_track_model,
    'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoHub.smali': _patch_byd_auto_hub,
    'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoSpeed.smali': _patch_byd_auto_speed,
    'smali_classes10/com/autosdk/bussiness/vehicle/proxy/AbsAutoProxy.smali': _patch_abs_auto_proxy,
    'smali_classes10/com/autosdk/bussiness/location/LocationController.smali': _patch_location_controller,
    'smali_classes10/com/autosdk/bussiness/location/instrument/LocationBaseInstrument.smali': _patch_location_base_instrument,
    'smali_classes10/com/autosdk/common/utils/DPIUtil.smali': _patch_dpi_util,
    'smali_classes10/com/autosdk/drive/navi/presenter/NaviPresenter$y0.smali': _patch_navi_presenter_y0,
    'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil.smali': _patch_user_track_util,
    'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$c.smali': _patch_user_track_util_c,
    'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$e.smali': _patch_user_track_util_e,
    'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$g.smali': _patch_user_track_util_g,
    'smali_classes14/com/autosdk/user/presenter/mytrip/MyTripPresenter.smali': _patch_my_trip_presenter,
    'smali_classes14/spi/yk2.smali': _patch_trip_setting_view,
    'smali_classes14/spi/yk2$a.smali': _patch_trip_setting_disable_cb,
    'smali_classes15/com/byd/automap/activity/MainActivity.smali': _patch_main_activity,
    'smali_classes15/com/byd/automap/application/AutoApplication.smali': _patch_auto_application,
    'smali_classes16/com/autonavi/portable/LaneDefaults.smali': _patch_lane_defaults,
    'smali_classes17/com/autonavi/portable/PortableLaneRecovery.smali': _patch_lane_recovery,
    'smali_classes17/com/autonavi/portable/PortableSpeedLayout.smali': _patch_portable_speed_layout,
}

_LABEL_RE = re.compile(
    r'(?<![A-Za-z0-9_/;$]):((?:cond|goto|try_start|try_end|catchall|catch|pswitch|sswitch|array)_[A-Za-z0-9_]+)\b'
)
_METHOD_RE = re.compile(r'^\.method\b.*?^\.end method\b', re.M | re.S)


def patch_smali(text: str, relative: str) -> str:
    """对指定相对路径的 Smali 文本执行确定性修补；非目标文件原样返回。"""
    patcher = _PATCHERS.get(relative)
    if patcher is None:
        return text
    return patcher(text)


def canonical_smali(text: str) -> str:
    """规范化 DEX 重编译产生的静态零值省略、局部标签顺序编号及行号空白差异，严格保留全部指令与控制流拓扑。"""
    def _field(match: re.Match) -> str:
        declaration, value = match[1], match[2]
        if ' static ' not in declaration:
            return match[0]
        typ = declaration.split(':', 1)[1]
        if (
            (value == 'null' and typ.startswith(('L', '[')))
            or (typ == 'Z' and value == 'false')
            or (typ == 'I' and value == '0x0')
            or (typ == 'J' and value == '0x0L')
        ):
            return declaration
        return match[0]

    def _alpha_labels(method_match: re.Match) -> str:
        body = method_match.group(0)
        mapping: dict[str, str] = {}

        def _repl(lbl_match: re.Match) -> str:
            raw = lbl_match.group(1)
            if raw not in mapping:
                mapping[raw] = f':@L{len(mapping)}'
            return mapping[raw]

        return _LABEL_RE.sub(_repl, body)

    normalized = re.sub(
        r'^(\.field [^\n=]+?) = (null|false|0x0L|0x0)$',
        _field,
        text,
        flags=re.M,
    )
    normalized = re.sub(r'^\s*\.line \d+\n', '', normalized, flags=re.M)
    normalized = re.sub(r'^\s*nop\s*\n', '', normalized, flags=re.M)
    normalized = _METHOD_RE.sub(_alpha_labels, normalized)
    return '\n'.join(line.strip() for line in normalized.splitlines() if line.strip())
