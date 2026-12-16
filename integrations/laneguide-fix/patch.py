"""车机高德车道导航共存包（com.autonavi.laneguide）本地确定性缺陷离线精修规则。

核心边界：
1. 仅修复本地确定性 Bug（云控不对称覆写用户偏好、假激活阻断合法授权同步、GNSS 星历截断与丢点、
   无温度计拦截陀螺仪、BYD 车身代理安全白名单挂载、Manifest 权限/CATEGORY_HOME/拼写、
   虚拟屏切回漏调尺寸变更、车道渲染失败误标完成与销毁重建重试计数重置、高频写盘与泄漏扫描轮询）。
2. 严禁伪造授权凭据、严禁绕过云端鉴权或篡改真实身份。
"""
from __future__ import annotations

import re
import xml.etree.ElementTree as ET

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

# 受精修补丁影响的 6 个 DEX 及其对应的反汇编目录名
TARGET_DEX_TO_DIR = {
    'classes2.dex': 'smali_classes2',
    'classes5.dex': 'smali_classes5',
    'classes9.dex': 'smali_classes9',
    'classes10.dex': 'smali_classes10',
    'classes15.dex': 'smali_classes15',
    'classes16.dex': 'smali_classes16',
}

# 全部 13 个受控修改的 Smali 文件清单（零新增类、零删除类）
EXPECTED_CHANGED_SMALI = (
    'smali_classes10/com/autosdk/bussiness/location/LocationController.smali',
    'smali_classes10/com/autosdk/bussiness/sensor/host/BaseSensorController.smali',
    'smali_classes10/com/autosdk/bussiness/vehicle/proxy/AbsAutoProxy.smali',
    'smali_classes10/spi/h70.smali',
    'smali_classes15/com/byd/automap/application/AutoApplication.smali',
    'smali_classes16/com/autonavi/portable/LaneDefaults.smali',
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
.field private static final AUTH_SYNC_COOLDOWN_MS:J = 0x3a98L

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

.field private static volatile lastAuthSyncElapsedMs:J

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
    .locals 3

    const/4 v0, -0x1

    sput v0, Lcom/autonavi/portable/LaneDefaults;->realAuthState:I

    const-wide/16 v1, 0x0

    sput-wide v1, Lcom/autonavi/portable/LaneDefaults;->lastAuthSyncElapsedMs:J

    sput v0, Lcom/autonavi/portable/LaneDefaults;->lastUsedSatellites:I

    sput-wide v1, Lcom/autonavi/portable/LaneDefaults;->lastGnssElapsedMs:J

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

.method private static appendSat(Lcom/autonavi/gbl/pos/model/LocGpgsv;ILandroid/location/GnssStatus;I)V
    .locals 2

    iget v0, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    const/16 v1, 0x10

    if-lt v0, v1, :cond_0

    return-void

    :cond_0
    iget v0, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    iget-object v1, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->prn:[I

    aput p1, v1, v0

    iget-object p1, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->elevation:[I

    invoke-virtual {p2, p3}, Landroid/location/GnssStatus;->getElevationDegrees(I)F

    move-result v1

    float-to-int v1, v1

    aput v1, p1, v0

    iget-object p1, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->azimuth:[I

    invoke-virtual {p2, p3}, Landroid/location/GnssStatus;->getAzimuthDegrees(I)F

    move-result v1

    float-to-int v1, v1

    aput v1, p1, v0

    iget-object p1, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->snr:[I

    invoke-virtual {p2, p3}, Landroid/location/GnssStatus;->getCn0DbHz(I)F

    move-result p2

    float-to-int p2, p2

    aput p2, p1, v0

    add-int/lit8 v0, v0, 0x1

    iput v0, p0, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    return-void
.end method

.method public static apply()V
    .locals 3

    new-instance v0, Lcom/autosdk/common/storage/MapSharePreference;

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;->laneNavi:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;

    invoke-direct {v0, v1}, Lcom/autosdk/common/storage/MapSharePreference;-><init>(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;)V

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneNaviEnable:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    const/4 v2, 0x1

    invoke-virtual {v0, v1, v2}, Lcom/autosdk/common/storage/MapSharePreference;->j(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)V

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneOpen:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v0, v1}, Lcom/autosdk/common/storage/MapSharePreference;->c(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;)Z

    move-result v1

    if-nez v1, :cond_0

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneOpen:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v0, v1, v2}, Lcom/autosdk/common/storage/MapSharePreference;->j(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)V

    :cond_0
    const-string v0, "PortableLane"

    const-string v1, "Bundled lane feature enabled; user toggle preserved"

    invoke-static {v0, v1}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I

    return-void
.end method

.method public static dispatchGnssStatus(Landroid/location/GnssStatus;)Z
    .locals 15

    sget v0, Landroid/os/Build$VERSION;->SDK_INT:I

    const/16 v1, 0x18

    const/4 v2, 0x0

    if-lt v0, v1, :cond_b

    if-nez p0, :cond_0

    goto/16 :goto_4

    :cond_0
    invoke-virtual {p0}, Landroid/location/GnssStatus;->getSatelliteCount()I

    move-result v0

    nop

    invoke-static {v2}, Lcom/autonavi/portable/LaneDefaults;->newGsv(I)Lcom/autonavi/gbl/pos/model/LocGpgsv;

    move-result-object v1

    const/4 v3, 0x1

    invoke-static {v3}, Lcom/autonavi/portable/LaneDefaults;->newGsv(I)Lcom/autonavi/gbl/pos/model/LocGpgsv;

    move-result-object v4

    const/4 v5, 0x2

    invoke-static {v5}, Lcom/autonavi/portable/LaneDefaults;->newGsv(I)Lcom/autonavi/gbl/pos/model/LocGpgsv;

    move-result-object v6

    const/4 v7, 0x3

    invoke-static {v7}, Lcom/autonavi/portable/LaneDefaults;->newGsv(I)Lcom/autonavi/gbl/pos/model/LocGpgsv;

    move-result-object v8

    const/4 v9, 0x0

    const/4 v10, 0x0

    :goto_0
    if-ge v9, v0, :cond_8

    invoke-virtual {p0, v9}, Landroid/location/GnssStatus;->usedInFix(I)Z

    move-result v11

    if-eqz v11, :cond_1

    add-int/lit8 v10, v10, 0x1

    :cond_1
    invoke-virtual {p0, v9}, Landroid/location/GnssStatus;->getSvid(I)I

    move-result v11

    invoke-virtual {p0, v9}, Landroid/location/GnssStatus;->getConstellationType(I)I

    move-result v12

    const/16 v13, 0x40

    if-ne v12, v3, :cond_2

    if-lt v11, v3, :cond_7

    if-gt v11, v13, :cond_7

    invoke-static {v1, v11, p0, v9}, Lcom/autonavi/portable/LaneDefaults;->appendSat(Lcom/autonavi/gbl/pos/model/LocGpgsv;ILandroid/location/GnssStatus;I)V

    goto :goto_2

    :cond_2
    const/4 v14, 0x5

    if-ne v12, v14, :cond_3

    if-lt v11, v3, :cond_7

    const/16 v12, 0x3f

    if-gt v11, v12, :cond_7

    add-int/lit16 v11, v11, 0xc8

    invoke-static {v4, v11, p0, v9}, Lcom/autonavi/portable/LaneDefaults;->appendSat(Lcom/autonavi/gbl/pos/model/LocGpgsv;ILandroid/location/GnssStatus;I)V

    goto :goto_2

    :cond_3
    if-ne v12, v7, :cond_5

    if-lt v11, v3, :cond_4

    if-gt v11, v13, :cond_4

    add-int/lit8 v11, v11, 0x40

    :cond_4
    invoke-static {v6, v11, p0, v9}, Lcom/autonavi/portable/LaneDefaults;->appendSat(Lcom/autonavi/gbl/pos/model/LocGpgsv;ILandroid/location/GnssStatus;I)V

    goto :goto_1

    :cond_5
    const/4 v14, 0x6

    if-ne v12, v14, :cond_6

    if-lt v11, v3, :cond_7

    if-gt v11, v13, :cond_7

    add-int/lit16 v11, v11, 0x12c

    invoke-static {v8, v11, p0, v9}, Lcom/autonavi/portable/LaneDefaults;->appendSat(Lcom/autonavi/gbl/pos/model/LocGpgsv;ILandroid/location/GnssStatus;I)V

    goto :goto_2

    :cond_6
    :goto_1
    nop

    :cond_7
    :goto_2
    add-int/lit8 v9, v9, 0x1

    goto :goto_0

    :cond_8
    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v11

    sput v10, Lcom/autonavi/portable/LaneDefaults;->lastUsedSatellites:I

    sput-wide v11, Lcom/autonavi/portable/LaneDefaults;->lastGnssElapsedMs:J

    invoke-static {}, Lcom/autosdk/bussiness/location/LocationController;->getInstance()Lcom/autosdk/bussiness/location/LocationController;

    move-result-object p0

    if-eqz p0, :cond_a

    invoke-static {v11, v12}, Ljava/math/BigInteger;->valueOf(J)Ljava/math/BigInteger;

    move-result-object v0

    const/4 v9, 0x4

    new-array v10, v9, [Lcom/autonavi/gbl/pos/model/LocGpgsv;

    aput-object v1, v10, v2

    aput-object v4, v10, v3

    aput-object v6, v10, v5

    aput-object v8, v10, v7

    nop

    :goto_3
    if-ge v2, v9, :cond_a

    aget-object v1, v10, v2

    iget v1, v1, Lcom/autonavi/gbl/pos/model/LocGpgsv;->num:I

    if-lez v1, :cond_9

    aget-object v1, v10, v2

    iput-object v0, v1, Lcom/autonavi/gbl/pos/model/LocGpgsv;->tickTime:Ljava/math/BigInteger;

    aget-object v1, v10, v2

    invoke-virtual {p0, v1}, Lcom/autosdk/bussiness/location/LocationController;->setGsvInfo(Lcom/autonavi/gbl/pos/model/LocGpgsv;)V

    :cond_9
    add-int/lit8 v2, v2, 0x1

    goto :goto_3

    :cond_a
    return v3

    :cond_b
    :goto_4
    return v2
.end method

.method public static effectiveLocalState(I)I
    .locals 6

    sput p0, Lcom/autonavi/portable/LaneDefaults;->realAuthState:I

    new-instance v0, Lcom/autosdk/common/storage/MapSharePreference;

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;->laneNavi:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;

    invoke-direct {v0, v1}, Lcom/autosdk/common/storage/MapSharePreference;-><init>(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;)V

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneNaviEnable:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    const/4 v2, 0x0

    invoke-virtual {v0, v1, v2}, Lcom/autosdk/common/storage/MapSharePreference;->d(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)Z

    move-result v1

    sget-object v3, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneOpen:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    invoke-virtual {v0, v3, v2}, Lcom/autosdk/common/storage/MapSharePreference;->d(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)Z

    move-result v0

    const/4 v3, 0x5

    if-ne p0, v3, :cond_0

    const/4 v2, 0x1

    :cond_0
    nop

    const-string v4, "authState real="

    const-string v5, "PortableLane"

    if-nez v2, :cond_1

    if-eqz v0, :cond_1

    nop

    new-instance v0, Ljava/lang/StringBuilder;

    invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V

    invoke-virtual {v0, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v0

    invoke-virtual {v0, p0}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    move-result-object p0

    const-string v0, " realVerified=false laneNaviEnable="

    invoke-virtual {p0, v0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p0

    invoke-virtual {p0, v1}, Ljava/lang/StringBuilder;->append(Z)Ljava/lang/StringBuilder;

    move-result-object p0

    const-string v0, " laneOpen=true effectiveLocal=5; cloud lane data still unverified"

    invoke-virtual {p0, v0}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p0

    invoke-virtual {p0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object p0

    invoke-static {v5, p0}, Landroid/util/Log;->w(Ljava/lang/String;Ljava/lang/String;)I

    const/4 p0, 0x5

    goto :goto_0

    :cond_1
    new-instance v3, Ljava/lang/StringBuilder;

    invoke-direct {v3}, Ljava/lang/StringBuilder;-><init>()V

    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v3

    invoke-virtual {v3, p0}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    move-result-object v3

    const-string v4, " realVerified="

    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v3

    invoke-virtual {v3, v2}, Ljava/lang/StringBuilder;->append(Z)Ljava/lang/StringBuilder;

    move-result-object v2

    const-string v3, " laneNaviEnable="

    invoke-virtual {v2, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v2

    invoke-virtual {v2, v1}, Ljava/lang/StringBuilder;->append(Z)Ljava/lang/StringBuilder;

    move-result-object v1

    const-string v2, " laneOpen="

    invoke-virtual {v1, v2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v1

    invoke-virtual {v1, v0}, Ljava/lang/StringBuilder;->append(Z)Ljava/lang/StringBuilder;

    move-result-object v0

    const-string v1, " effectiveLocal="

    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v0

    invoke-virtual {v0, p0}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    move-result-object v0

    invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v0

    invoke-static {v5, v0}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I

    :goto_0
    return p0
.end method

.method public static getRealAuthState()I
    .locals 1

    sget v0, Lcom/autonavi/portable/LaneDefaults;->realAuthState:I

    return v0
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

.method public static shouldSkipAuthSync()Z
    .locals 8

    sget v0, Lcom/autonavi/portable/LaneDefaults;->realAuthState:I

    const/4 v1, 0x5

    const/4 v2, 0x1

    if-ne v0, v1, :cond_0

    return v2

    :cond_0
    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v0

    sget-wide v3, Lcom/autonavi/portable/LaneDefaults;->lastAuthSyncElapsedMs:J

    const-wide/16 v5, 0x0

    cmp-long v7, v3, v5

    if-lez v7, :cond_1

    cmp-long v5, v0, v3

    if-ltz v5, :cond_1

    sub-long v3, v0, v3

    const-wide/16 v5, 0x3a98

    cmp-long v7, v3, v5

    if-gez v7, :cond_1

    return v2

    :cond_1
    sput-wide v0, Lcom/autonavi/portable/LaneDefaults;->lastAuthSyncElapsedMs:J

    const/4 v0, 0x0

    return v0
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
    """云控返回 false 时仅更新资格与运行态，不再将用户偏好 laneOpen 持久覆写为 false。"""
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
    """灰度配置接口 lane_navi=false 时保留用户偏好 laneOpen，避免恢复后不对称锁死。"""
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
    """本地假激活打开 UI 门禁时，只要真实云端授权未就绪，仍放行官方合法授权同步（带冷却限频）。"""
    init_before = """    :cond_1
    sget-boolean v1, Lcom/byd/sdk_model_lane/common/constant/LaneConstant;->isActivate:Z

    if-nez v1, :cond_2

    iget-object v1, p0, Lcom/byd/sdk_model_lane/aos/LaneAosManager;->authenticationService:Lcom/autonavi/gbl/activation/AuthenticationService;

    invoke-virtual {v1}, Lcom/autonavi/gbl/activation/AuthenticationService;->sync()I"""
    init_after = """    :cond_1
    invoke-static {}, Lcom/autonavi/portable/LaneDefaults;->shouldSkipAuthSync()Z

    move-result v1

    if-nez v1, :cond_2

    iget-object v1, p0, Lcom/byd/sdk_model_lane/aos/LaneAosManager;->authenticationService:Lcom/autonavi/gbl/activation/AuthenticationService;

    invoke-virtual {v1}, Lcom/autonavi/gbl/activation/AuthenticationService;->sync()I"""
    text = replace_once(text, init_before, init_after, 'LaneAosManager.initAuthenticationService')

    sync_before = """.method public syncAuthRequest()V
    .locals 3

    iget-object v0, p0, Lcom/byd/sdk_model_lane/aos/LaneAosManager;->authenticationService:Lcom/autonavi/gbl/activation/AuthenticationService;

    if-eqz v0, :cond_0

    sget-boolean v0, Lcom/byd/sdk_model_lane/common/constant/LaneConstant;->isActivate:Z

    if-nez v0, :cond_0"""
    sync_after = """.method public syncAuthRequest()V
    .locals 3

    iget-object v0, p0, Lcom/byd/sdk_model_lane/aos/LaneAosManager;->authenticationService:Lcom/autonavi/gbl/activation/AuthenticationService;

    if-eqz v0, :cond_0

    invoke-static {}, Lcom/autonavi/portable/LaneDefaults;->shouldSkipAuthSync()Z

    move-result v0

    if-nez v0, :cond_0"""
    return replace_once(text, sync_before, sync_after, 'LaneAosManager.syncAuthRequest')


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

    # 销毁指定 Surface 渲染时清空挂载标记及失败重试计数，确保同一 Surface ID 重建后可重新尝试
    destroy_before = """.method public destroyLaneRender(I)V
    .locals 4

    const/4 v0, 0x1"""
    destroy_after = """.method public destroyLaneRender(I)V
    .locals 4

    invoke-static {p1}, Lcom/autonavi/portable/LaneDefaults;->resetRenderState(I)V

    const/4 v0, 0x1"""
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
    .locals 1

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

    :cond_0
    return-void
.end method

.method public onPreDrawFrame(J)V"""
    return replace_once(text, callbacks_anchor, callbacks_added, 'LaneMapViewObserver.lifecycleCallbacks')


def _patch_h70(text: str) -> str:
    """修复 GNSS 星历 API>=24 全星座收集、真实用星数、采样毫秒时间戳一致性与定位点误丢弃。"""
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

    const/16 v1, 0x18"""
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

    num_before = """    const/16 v1, 0x9

    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->num:I"""
    num_after = """    invoke-static {p1}, Lcom/autonavi/portable/LaneDefaults;->resolveUsedSatellites(Landroid/location/Location;)I

    move-result v1

    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->num:I"""
    text = replace_once(text, num_before, num_after, 'spi/h70.n_usedInFix')

    drop_before = """    :cond_0
    invoke-static {p1}, Lcom/autonavi/portable/PortableSpeed;->acceptIfFresh(Landroid/location/Location;)Z

    move-result v1

    if-nez v1, :cond_1

    return-void

    :cond_1
    invoke-static {}, Lcom/autonavi/portable/PortableLaneRecovery;->onGpsAvailable()V

    invoke-static {}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getInstance()Lcom/autosdk/bussiness/vehicle/BydAutoHub;

    move-result-object v1

    invoke-virtual {v1}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getBydAutoSpeed()Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;

    move-result-object v1

    invoke-virtual {v1}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->notifySpeedChanged()V"""
    drop_after = """    :cond_0
    invoke-static {p1}, Lcom/autonavi/portable/PortableSpeed;->acceptIfFresh(Landroid/location/Location;)Z

    move-result v1

    invoke-static {}, Lcom/autonavi/portable/PortableLaneRecovery;->onGpsAvailable()V

    if-eqz v1, :cond_1

    invoke-static {}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getInstance()Lcom/autosdk/bussiness/vehicle/BydAutoHub;

    move-result-object v1

    invoke-virtual {v1}, Lcom/autosdk/bussiness/vehicle/BydAutoHub;->getBydAutoSpeed()Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;

    move-result-object v1

    invoke-virtual {v1}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->notifySpeedChanged()V

    :cond_1"""
    return replace_once(text, drop_before, drop_after, 'spi/h70.portableOnLocationChangedInternal')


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
    """修复全屏切回虚拟屏时因语言未变而漏调 gd1.F(p1) 导致的主界面布局与点击热区失步。"""
    before = """    iput-boolean v0, p0, Lcom/autosdk/framework/fragmentcontainer/BaseFragment;->u:Z

    invoke-virtual {p0, p1}, Lspi/gd1;->G(Landroid/content/res/Configuration;)V

    if-eqz v0, :cond_2

    new-instance v0, Lspi/gd1$b;"""
    after = """    iput-boolean v0, p0, Lcom/autosdk/framework/fragmentcontainer/BaseFragment;->u:Z

    invoke-virtual {p0, p1}, Lspi/gd1;->G(Landroid/content/res/Configuration;)V

    new-instance v0, Lspi/gd1$b;"""
    return replace_once(text, before, after, 'spi/gd1.onConfigurationChanged')


def _patch_location_controller(text: str) -> str:
    """关闭默认开启的 240MB×5 定位原始信号常驻写盘开关 signalRecordSwitch。"""
    before = """    iget-object p5, p0, Lcom/autosdk/bussiness/location/LocationController;->mPosService:Lcom/autonavi/gbl/pos/PosService;

    invoke-virtual {p5, v1, p4}, Lcom/autonavi/gbl/pos/PosService;->signalRecordSwitch(ZLcom/autonavi/gbl/pos/model/LocLogConf;)V"""
    after = """    iget-object p5, p0, Lcom/autosdk/bussiness/location/LocationController;->mPosService:Lcom/autonavi/gbl/pos/PosService;

    invoke-virtual {p5, v0, p4}, Lcom/autonavi/gbl/pos/PosService;->signalRecordSwitch(ZLcom/autonavi/gbl/pos/model/LocLogConf;)V"""
    return replace_once(text, before, after, 'LocationController.signalRecordSwitch')


def _patch_auto_application(text: str) -> str:
    """关闭默认每 6 秒执行一次的 MemTool 内存泄漏后台轮询 startTrackLeak。"""
    before = """    invoke-direct {p0, v0}, Lcom/byd/automap/application/AutoApplication;->startTrackLeak(Z)V"""
    after = """    invoke-direct {p0, v3}, Lcom/byd/automap/application/AutoApplication;->startTrackLeak(Z)V"""
    return replace_once(text, before, after, 'AutoApplication.startTrackLeak')


def _patch_lane_defaults(text: str) -> str:
    """替换 LaneDefaults 为包含真实授权/本地开关分离日志、合法同步冷却放行、全星座 GSV 与渲染状态重置的实现。"""
    if '.class public final Lcom/autonavi/portable/LaneDefaults;' not in text:
        raise RuntimeError('Unexpected LaneDefaults.smali header')
    if '.method public static effectiveLocalState(I)I' not in text:
        raise RuntimeError('Missing effectiveLocalState in original LaneDefaults.smali')
    return LANE_DEFAULTS_SMALI


_PATCHERS = {
    'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo.smali': _patch_map_func_two,
    'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo$c.smali': _patch_map_func_two_callback,
    'smali_classes2/spi/pa3$b.smali': _patch_gray_config_callback,
    'smali_classes5/com/byd/sdk_model_lane/aos/LaneAosManager.smali': _patch_lane_aos_manager,
    'smali_classes5/com/byd/sdk_model_lane/LaneSdkServiceImp.smali': _patch_lane_sdk_service,
    'smali_classes5/com/byd/sdk_model_lane/observer/LaneMapViewObserver.smali': _patch_lane_map_view_observer,
    'smali_classes9/spi/gd1.smali': _patch_mvp_fragment_config,
    'smali_classes10/spi/h70.smali': _patch_h70,
    'smali_classes10/com/autosdk/bussiness/sensor/host/BaseSensorController.smali': _patch_base_sensor_controller,
    'smali_classes10/com/autosdk/bussiness/vehicle/proxy/AbsAutoProxy.smali': _patch_abs_auto_proxy,
    'smali_classes10/com/autosdk/bussiness/location/LocationController.smali': _patch_location_controller,
    'smali_classes15/com/byd/automap/application/AutoApplication.smali': _patch_auto_application,
    'smali_classes16/com/autonavi/portable/LaneDefaults.smali': _patch_lane_defaults,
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
