"""独立审计精修后的导航 APK：校验签名、对齐、未改动资源零篡改及原包字节码语义与新增视图的独立重编结果。"""
from __future__ import annotations

import hashlib
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parents[1]
sys.path.insert(0, str(PROJECT / 'scripts'))
sys.path.insert(0, str(HERE))

from project import APKTOOL, BT, JAVA_HOME, digest, run  # noqa: E402
from build import ensure_dextool, is_arm64_library, reset_tmp_dir  # noqa: E402
from road_lane import LISTENER, PRESENTER, ROAD_DEX, VIEW, compile_road_lane  # noqa: E402
from patch import (  # noqa: E402
    ANDROID_NS,
    BYD_COMMON_PERMISSIONS,
    EXPECTED_CHANGED_SMALI,
    FIXED_CARLIFE,
    HOME_CATEGORY,
    INPUT_REL,
    INPUT_SHA256,
    MAIN_ACTIVITY,
    OUTPUT_REL,
    PACKAGE,
    TARGET_DEX_TO_DIR,
    TYPO_CARLIE,
    WHITELISTED_BYD_PROXIES,
    canonical_smali,
    patch_smali,
)

VERIFY_TMP = Path(os.environ.get('LANEGUIDE_VERIFY_TMP', '/tmp/nav-carbon/laneguide-fix-verify')).resolve()
_SIGNER_HEADER_RE = re.compile(r'^Signer #(\d+)\b')
_CERT_SHA256_LINE_RE = re.compile(r'^Signer #(\d+) certificate SHA-256 digest:[ \t]*([0-9a-fA-F]{64})[ \t]*$')


def ensure_assertions_enabled(debug_enabled: bool = __debug__) -> None:
    """拒绝在 Python -O/-OO 优化模式下执行校验，防止 assert 完整性门禁被静默剥离。"""
    if not debug_enabled:
        raise RuntimeError('verify.py 禁止在 Python -O/-OO 优化模式下运行')


def sha256_bytes(data: bytes) -> str:
    """计算字节流 SHA-256。"""
    return hashlib.sha256(data).hexdigest()


def parse_apksigner_cert_sha256(output: str) -> str:
    """严格整行解析 apksigner --print-certs 输出：仅放行唯一签名者 Signer #1 的精确 64 位十六进制 SHA-256。"""
    signer_ids: set[str] = set()
    digests: list[tuple[str, str]] = []
    for raw_line in output.splitlines():
        line = raw_line.strip('\r')
        hdr = _SIGNER_HEADER_RE.match(line)
        if hdr:
            signer_ids.add(hdr.group(1))
        if line.startswith('Signer #') and 'certificate SHA-256 digest:' in line:
            match = _CERT_SHA256_LINE_RE.fullmatch(line)
            if not match:
                raise RuntimeError(f'Malformed apksigner SHA-256 digest line: {line!r}')
            digests.append((match.group(1), match.group(2).lower()))
    if signer_ids != {'1'} or len(digests) != 1 or digests[0][0] != '1':
        raise RuntimeError(
            f'Expected exactly 1 valid Signer #1 SHA-256 digest, found signers={sorted(signer_ids)}, count={len(digests)}'
        )
    return digests[0][1]


def extract_apk_cert_sha256(apk_path: Path, log_path: Path | None = None) -> str:
    """校验 APK 签名并提取签名证书 SHA-256 指纹。"""
    target_log = log_path or (VERIFY_TMP / f'{apk_path.stem}-signature.txt')
    target_log.parent.mkdir(parents=True, exist_ok=True)
    with target_log.open('w', encoding='utf-8') as f:
        run([BT / 'apksigner', 'verify', '--verbose', '--print-certs', apk_path], stdout=f)
    return parse_apksigner_cert_sha256(target_log.read_text(encoding='utf-8'))


def build_signing_cert_comparison(input_cert_sha256: str, output_cert_sha256: str) -> dict:
    """比对原车机包与精修构建产物的签名证书指纹，明确提示是否允许直接覆盖升级。"""
    src_fp = input_cert_sha256.strip().lower()
    dst_fp = output_cert_sha256.strip().lower()
    matched = src_fp == dst_fp
    notice = (
        '签名证书一致，支持直接覆盖安装升级'
        if matched
        else '签名证书不同（原包与重签密钥不一致），禁止静默覆盖升级，安装前须先备份数据并卸载旧包后重装'
    )
    return {
        'input_signing_cert_sha256': src_fp,
        'output_signing_cert_sha256': dst_fp,
        'signing_cert_matched': matched,
        'install_upgrade_notice': notice,
    }


def verify_entries(src_zf: zipfile.ZipFile, dst_zf: zipfile.ZipFile) -> tuple[int, dict]:
    """逐条对账未修改的内容，单独核查原生库集合、压缩方式和摘要。"""
    src = set(src_zf.namelist())
    dst = set(dst_zf.namelist())
    assert len(dst) == len(dst_zf.infolist()), '产物存在重名条目'
    libraries = {name for name in src if is_arm64_library(name)}
    assert len(libraries) == 33 and libraries == {name for name in dst if is_arm64_library(name)}, 'ARM64 库集合异常'
    assert dst_zf.getinfo('resources.arsc').compress_type == zipfile.ZIP_STORED, 'resources.arsc 必须保持未压缩'
    assert {name for name in dst - src if not name.startswith('META-INF/')} == {ROAD_DEX}
    checked = 0
    hashes = {}
    for info in src_zf.infolist():
        name = info.filename
        if name.startswith('META-INF/'):
            continue
        assert name in dst, f'产物缺少条目 {name}'
        if name == 'AndroidManifest.xml' or name in TARGET_DEX_TO_DIR:
            continue
        method = dst_zf.getinfo(name).compress_type
        if name in libraries:
            assert method == zipfile.ZIP_DEFLATED, f'未压缩原生库 {name}'
            before, after = src_zf.read(name), dst_zf.read(name)
            hashes[name] = sha256_bytes(after)
            assert hashes[name] == sha256_bytes(before), f'原生库摘要变化 {name}'
            assert after == before, f'原生库内容变化 {name}'
            del before, after
        else:
            assert method == info.compress_type, f'意外更改压缩方式 {name}'
            assert dst_zf.read(name) == src_zf.read(name), f'条目内容变化 {name}'
        checked += 1
    return checked, {
        'count': len(libraries),
        'input_bytes': sum(src_zf.getinfo(n).compress_size for n in libraries),
        'output_bytes': sum(dst_zf.getinfo(n).compress_size for n in libraries),
        'sha256': hashes,
    }


def assert_trip_tracking_patches(smali_root: Path) -> None:
    """统一核查正式导航行程修复与巡航自动追踪的全部 Smali 语义不变量，供 verify.py 与 test_patch.py 共享。"""
    loc_base = (smali_root / 'smali_classes10/com/autosdk/bussiness/location/instrument/LocationBaseInstrument.smali').read_text(encoding='utf-8')
    assert 'PortableTripTracker;->onLocInfo(Ljava/lang/Object;)V' in loc_base

    ut_model = (smali_root / 'smali_classes10/com/autosdk/bussiness/user/model/UserTrackModel.smali').read_text(encoding='utf-8')
    assert '.field private volatile iGpsInfoGetter:' in ut_model
    add_obs = ut_model.split('.method public declared-synchronized addObserver(', 1)[1].split('.end method', 1)[0]
    assert 'Ljava/util/List;->contains(Ljava/lang/Object;)Z' in add_obs and 'monitor-enter p0' in add_obs

    navi_p = (smali_root / 'smali_classes10/com/autosdk/drive/navi/presenter/NaviPresenter.smali').read_text(encoding='utf-8')
    navi_init = navi_p.split('.method public constructor <init>(', 1)[1].split('.end method', 1)[0]
    assert 'iput-boolean p1, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->isTripTrack:Z' in navi_init
    assert 'const-string v3, ""\n\n    iput-object v3, p0, Lcom/autosdk/drive/navi/presenter/NaviPresenter;->trackFileName:Ljava/lang/String;' in navi_init
    assert '->startGpsTrack(' not in navi_init
    assert '->addObserver(Lcom/autonavi/gbl/user/usertrack/observer/IUserTrackObserver;)V' in navi_init
    assert 'PortableTripTracker;->onNaviDestroy(Ljava/lang/Object;)V' in navi_p
    assert navi_p.count('PortableTripTracker;->onExitNavi(Ljava/lang/Object;)V') == 2

    # 副驾三处方法均完整校验开关、实时设置、关闭态、文件名与当前会话归属
    dep_req = navi_p.split('.method private synthetic lambda$obtainGpsTrackDepInfo$53()V', 1)[1].split('.end method', 1)[0]
    for token in ('->isTripTrack:Z', '->isInvolvedCloseGpsTrack:Z', 'TextUtils;->isEmpty(',
                  'PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z',
                  'PortableTripTracker;->isTripTrackEnabled()Z'):
        assert token in dep_req and dep_req.index(token) < dep_req.index('->closeGpsTrack(')
    dep_cb = navi_p.split('.method public onGpsTrackDepInfo(', 1)[1].split('.end method', 1)[0]
    for token in ('->isTripTrack:Z', '->isInvolvedCloseGpsTrack:Z', 'Ljava/lang/String;->equals(Ljava/lang/Object;)Z',
                  'PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z',
                  'PortableTripTracker;->isTripTrackEnabled()Z'):
        assert token in dep_cb and dep_cb.index(token) < dep_cb.index('Lspi/j60;->a()')
    dep_restart = navi_p.split('.method private synthetic lambda$onGpsTrackDepInfo$39(', 1)[1].split('.end method', 1)[0]
    for token in ('->isTripTrack:Z', '->isInvolvedCloseGpsTrack:Z', 'TextUtils;->isEmpty(',
                  'PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z',
                  'PortableTripTracker;->isTripTrackEnabled()Z'):
        assert token in dep_restart and dep_restart.index(token) < dep_restart.index('PortableTripTracker;->restartNaviTrackIfAllowed(')
    assert 'UserTrackUtil;->startGpsTrack(' not in dep_restart
    assert 'move-object v1, p0' in dep_restart
    restart_slice = dep_restart.split('move-object v1, p0', 1)[1].split('PortableTripTracker;->restartNaviTrackIfAllowed(', 1)[0]
    assert not re.search(r'\b(?:move[^\n]*|const[^\n]*|iget[^\n]*|invoke[^\n]*\n\s*move-result[^\n]*)\bv1\b', restart_slice), \
        'lambda$onGpsTrackDepInfo$39 v1(owner) 被意外覆写'
    assert re.search(
        r'move-object v2, p1\s+'
        r'invoke-static/range \{v1 \.\. v6\}, Lcom/autonavi/portable/PortableTripTracker;->restartNaviTrackIfAllowed\(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;JLjava/lang/Object;\)V',
        dep_restart,
    )

    # 导航退出的 closeGpsTrack 均受会话归属门控保护，并位于 onExitNavi 之前
    on_dv = navi_p.split('.method public onDestroyView()V', 1)[1].split('.end method', 1)[0]
    assert on_dv.index('PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z') < on_dv.index('->closeGpsTrack(')
    assert on_dv.index('->closeGpsTrack(') < on_dv.index('PortableTripTracker;->onExitNavi(Ljava/lang/Object;)V')
    on_stop = navi_p.split('.method public onNaviStop(JI)V', 1)[1].split('.end method', 1)[0]
    assert on_stop.index('PortableTripTracker;->isActiveNaviOwner(Ljava/lang/Object;)Z') < on_stop.index('->closeGpsTrack(')
    assert on_stop.index('->closeGpsTrack(') < on_stop.index('PortableTripTracker;->onExitNavi(Ljava/lang/Object;)V')

    navi_y0 = (smali_root / 'smali_classes10/com/autosdk/drive/navi/presenter/NaviPresenter$y0.smali').read_text(encoding='utf-8')
    assert 'PortableTripTracker;->onEnterNavi(Ljava/lang/Object;)V' in navi_y0
    assert 'PortableTripTracker;->resolveContinueTrackFile(Ljava/lang/String;)Ljava/lang/String;' in navi_y0
    assert '->getIncompleteTrailIds(I)[I' not in navi_y0
    assert 'isTripTrack:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;\n\n    invoke-virtual {v4, v5, v1}' in navi_y0

    ut = (smali_root / 'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil.smali').read_text(encoding='utf-8')
    ut_close = ut.split('.method public onCloseGpsTrack(', 1)[1].split('.end method', 1)[0]
    # 校验巡航写删前归属守卫分支方向、早退返回及精确跳转落点（通过反向引用防止跳错标签）
    assert re.search(
        r'invoke-static \{v3\}, Lcom/autonavi/portable/PortableTripTracker;->shouldProcessCruiseClose\(Ljava/lang/String;\)Z\s+'
        r'move-result v7\s+'
        r'if-nez v7, (:cond_\w+)\s+'
        r'return-void\s+'
        r'\1\s+'
        r'if-nez v4, :cond_\w+',
        ut_close,
    ), 'onCloseGpsTrack 入口归属守卫分支方向或跳转落点错误'
    assert ut_close.index('shouldProcessCruiseClose(') < ut_close.index('cleanupRejectedTrack(')
    assert ut_close.index('shouldProcessCruiseClose(') < ut_close.index('persistBasicTripSnapshot(')
    # 校验 v8=0 与 v9=-1 在传入回调/清理前保持恒定不被覆写（含无逗号的 move-result 形式）
    assert 'const/4 v8, 0x0' in ut_close and 'const/4 v9, -0x1' in ut_close and 'const/4 v13, 0x1' in ut_close
    v8_to_last_cb = ut_close.split('const/4 v8, 0x0', 1)[1].rsplit('cleanupRejectedTrack(', 1)[0]
    assert not re.search(r'^\s*(?:const|move|iget|sget|aget)[^\n]*\bv8(?:\b|,)', v8_to_last_cb, re.MULTILINE), \
        'onCloseGpsTrack 中 v8(false/0) 在回调/清理前被覆写'
    v9_to_status = ut_close.split('const/4 v9, -0x1', 1)[1].split('if-ne v1, v9,', 1)[0]
    assert not re.search(r'^\s*(?:const|move|iget|sget|aget)[^\n]*\bv9(?:\b|,)', v9_to_status, re.MULTILINE), \
        'onCloseGpsTrack 中 v9(-1) 在 status 比较前被覆写'
    assert ut_close.count('invoke-static {v3, v1, v8}, Lcom/autonavi/portable/PortableTripTracker;->onCruiseCloseCallback(Ljava/lang/String;IZ)V') == 2
    assert re.search(
        r'if-ne v1, v9, :cond_\w+\s+'
        r'invoke-static \{v7, v2, v3, v9\}, Lcom/autonavi/portable/PortableTripTracker;->cleanupRejectedTrack\(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;I\)V\s+'
        r'return-void',
        ut_close,
    ), 'status==-1 分支清理调用与参数不匹配'
    # 严格锁定原厂 1000m (0x3e8) 门槛常量与比较方向
    assert re.search(
        r'const-wide/16 v16, 0x3e8\s+'
        r'cmp-long v1, v14, v16\s+'
        r'if-gez v1, :cond_\w+\s+'
        r'invoke-static \{v7, v2, v3, v8\}, Lcom/autonavi/portable/PortableTripTracker;->cleanupRejectedTrack\(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;I\)V\s+'
        r'return-void',
        ut_close,
    ), '原厂 1000m (0x3e8) 门槛或短距离清理分支异常'
    # 严格锁定空点清洗后 trackPoints.isEmpty() 的比较方向与清理调用
    assert re.search(
        r'invoke-static \{v4\}, Lcom/autonavi/portable/PortableTripTracker;->sanitizeDepthInfo\(Ljava/lang/Object;\)V\s+'
        r'iget-object v1, v4, Lcom/autonavi/gbl/user/usertrack/model/GpsTrackDepthInfo;->trackPoints:Ljava/util/ArrayList;\s+'
        r'invoke-virtual \{v1\}, Ljava/util/ArrayList;->isEmpty\(\)Z\s+'
        r'move-result v1\s+'
        r'if-eqz v1, :cond_\w+\s+'
        r'new-array v1, v8, \[Ljava/lang/Object;\s+'
        r'const-string v4, "onCloseGpsTrack\\uff1atrackPoints\.isEmpty ! "\s+'
        r'invoke-static \{v10, v4, v1\}, Lcom/autosdk/bussiness/common/utils/Logger;->d\(Ljava/lang/String;Ljava/lang/String;\[Ljava/lang/Object;\)V\s+'
        r'invoke-static \{v7, v2, v3, v8\}, Lcom/autonavi/portable/PortableTripTracker;->cleanupRejectedTrack\(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;I\)V\s+'
        r'return-void',
        ut_close,
    ), 'trackPoints.isEmpty() 清洗或分支方向异常'
    assert ut_close.count('invoke-static {v7, v2, v3, v8}, Lcom/autonavi/portable/PortableTripTracker;->cleanupRejectedTrack(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;I)V') == 2
    assert '->delBehaviorData(' not in ut_close, 'onCloseGpsTrack 不应绕过 cleanupRejectedTrack 直接删库'
    assert 'PortableTripTracker;->safeAverageSpeed(JJ)F' in ut_close and 'Ljava/math/BigDecimal;' not in ut
    assert 'PortableTripTracker;->persistBasicTripSnapshot(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;)V' in ut_close
    ut_dep = ut.split('.method public onGpsTrackDepInfo(', 1)[1].split('.end method', 1)[0]
    assert re.search(
        r'invoke-static \{p3\}, Lcom/autonavi/portable/PortableTripTracker;->shouldSettleRecoveredCruise\(Ljava/lang/String;\)Z\s+'
        r'move-result v0\s+'
        r'if-eqz v0, :cond_\w+\s+'
        r'invoke-virtual \{p0, p1, p2, p3, p4\}, Lcom/autosdk/drive/navi/utils/UserTrackUtil;->onCloseGpsTrack\(',
        ut_dep,
    )
    assert 'PortableTripTracker;->isCruiseTrackFile(' not in ut_dep
    ut_start = ut.split('.method public onStartGpsTrack(', 1)[1].split('.end method', 1)[0]
    assert 'PortableTripTracker;->onCruiseStartFailed(Ljava/lang/String;)V' in ut_start
    assert 'PortableTripTracker;->isCruiseTrackFile(Ljava/lang/String;)Z' in ut_start

    ut_c = (smali_root / 'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$c.smali').read_text(encoding='utf-8')
    assert 'const/4 p1, 0x0' in ut_c
    p1_to_ea0 = ut_c.split('const/4 p1, 0x0', 1)[1].split('Lspi/ea0;->A(I)V', 1)[0]
    assert not re.search(r'^\s*(?:const|move|iget|sget|aget)[^\n]*\bp1(?:\b|,)', p1_to_ea0, re.MULTILINE), \
        'UserTrackUtil$c 中 p1(0) 在调用 ea0.A(0) 前被覆写'
    assert '->setBehaviorData(' not in ut_c, 'UserTrackUtil$c 不应绕过 commitFinalTripRecord 直接写库'
    assert re.search(
        r'invoke-static \{v0, v1, v2\}, Lcom/autonavi/portable/PortableTripTracker;->commitFinalTripRecord\(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;\)I\s+'
        r'move-result v0\s+if-nez v0, :cond_\w+\s+'
        r'invoke-static \{v1\}, Lcom/autonavi/portable/PortableTripTracker;->isCruiseTrackFile\(Ljava/lang/String;\)Z\s+'
        r'move-result v0\s+if-nez v0, :cond_\w+\s+'
        r'invoke-static \{p1\}, Lspi/ea0;->A\(I\)V',
        ut_c,
    ), 'UserTrackUtil$c 最终写库入口或成功分支异常'
    assert '"trip_change"' in ut_c and '"local"' in ut_c
    ut_g = (smali_root / 'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$g.smali').read_text(encoding='utf-8')
    assert 'PortableTripTracker;->isCruiseTrackFile(Ljava/lang/String;)Z' in ut_g
    assert 'if-eqz v3,' in ut_g and 'invoke-virtual {v3}, Lcom/autosdk/bussiness/common/POI;->getName()Ljava/lang/String;' in ut_g
    ut_e = (smali_root / 'smali_classes10/com/autosdk/drive/navi/utils/UserTrackUtil$e.smali').read_text(encoding='utf-8')
    assert 'PortableTripTracker;->isCruiseTrackFile(Ljava/lang/String;)Z' in ut_e and 'if-eqz v1, :cond_0' in ut_e

    my_trip = (smali_root / 'smali_classes14/com/autosdk/user/presenter/mytrip/MyTripPresenter.smali').read_text(encoding='utf-8')
    trip_io = my_trip.split('.method private synthetic lambda$getTripData$0(', 1)[1].split('.end method', 1)[0]
    assert 'PortableTripTracker;->loadTripListSnapshot(Ljava/lang/Object;)Ljava/util/List;' in trip_io
    assert '->mMyTripIds:[I' not in trip_io
    trip_main = my_trip.split('.method private synthetic lambda$getTripData$1(', 1)[1].split('.end method', 1)[0]
    assert re.search(
        r'invoke-static \{p0, p1\}, Lcom/autonavi/portable/PortableTripTracker;->acceptTripListSnapshot\(Ljava/lang/Object;Ljava/util/List;\)\[I\s+'
        r'move-result-object v0\s+'
        r'if-nez v0, :cond_\w+\s+'
        r'return-void\s+'
        r':cond_\w+\s+'
        r'iput-object v0, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripIds:\[I',
        trip_main,
    ), 'lambda$getTripData$1 过期快照拒绝分支方向或写回顺序异常'
    trip_sel = my_trip.split('.method public onItemSelect(I)V', 1)[1].split('.end method', 1)[0]
    assert re.search(
        r'if-ltz p1, :cond_\w+\s+'
        r'iget-object v1, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripItems:Ljava/util/ArrayList;\s+'
        r'invoke-virtual \{v1\}, Ljava/util/ArrayList;->size\(\)I\s+'
        r'move-result v1\s+'
        r'if-ge p1, v1, :cond_\w+\s+'
        r'iget-object v1, p0, Lcom/autosdk/user/presenter/mytrip/MyTripPresenter;->mMyTripIds:\[I\s+'
        r'if-eqz v1, :cond_\w+\s+'
        r'array-length v1, v1\s+'
        r'if-lt p1, v1, :cond_\w+',
        trip_sel,
    ), 'onItemSelect 点击双边界条件被削弱或反转'
    assert 'PortableTripTracker;->clearTripListState(Ljava/lang/Object;)V' in my_trip
    assert '.method public onTripChangeEvent(Lspi/jc1;)V' in my_trip
    assert 'Lspi/ps5;->q(Ljava/lang/Object;)V' in my_trip and 'Lspi/ps5;->t(Ljava/lang/Object;)V' in my_trip

    yk2 = (smali_root / 'smali_classes14/spi/yk2.smali').read_text(encoding='utf-8')
    yk2_r0 = yk2.split('.method public final R0()V', 1)[1].split('.end method', 1)[0]
    assert 'const/4 v3, 0x1' in yk2_r0 and 'invoke-virtual {v1, v2, v3}, Lcom/autosdk/common/storage/MapSharePreference;->d(' in yk2_r0
    yk2_a = (smali_root / 'smali_classes14/spi/yk2$a.smali').read_text(encoding='utf-8')
    assert 'PortableTripTracker;->onTripSwitchDisabled()V' in yk2_a

    main_act = (smali_root / 'smali_classes15/com/byd/automap/activity/MainActivity.smali').read_text(encoding='utf-8')
    assert 'PortableTripTracker;->onPowerDown()V' in main_act
    assert 'PortableTripTracker;->onAppDestroy()V' in main_act

    shutdown_rx = (smali_root / 'smali_classes2/com/byd/automap/receiver/ShutdownBroadcastReceiver.smali').read_text(encoding='utf-8')
    assert 'PortableTripTracker;->onPowerDown()V' in shutdown_rx


def verify(apk_arg: Path | str | None = None) -> dict:
    """对产出的精修 APK 与车机原始包执行端到端一致性与边界验证。"""
    ensure_assertions_enabled()
    apk = Path(apk_arg).resolve() if apk_arg else (PROJECT / OUTPUT_REL).resolve()
    out_dir = apk.parent
    record_path = out_dir / 'build-record.json'
    if not apk.is_file() or not record_path.is_file():
        raise RuntimeError(f'Missing built APK or build-record.json in {out_dir}')

    record = json.loads(record_path.read_text(encoding='utf-8'))
    assert digest(apk) == record['apk_sha256'], 'APK SHA-256 differs from build-record.json'

    original = (PROJECT / INPUT_REL).resolve()
    assert digest(original) == INPUT_SHA256 == record['input_sha256'], 'Original input APK SHA-256 mismatch'

    reset_tmp_dir(VERIFY_TMP)

    # 1. 校验原包与产物 APK 签名指纹、4 字节页对齐与 aapt2 元数据解析
    orig_cert_sha256 = extract_apk_cert_sha256(original, VERIFY_TMP / 'original-signature.txt')
    built_cert_sha256 = extract_apk_cert_sha256(apk, VERIFY_TMP / 'signature.txt')
    assert built_cert_sha256 == record['signing_cert_sha256'].lower(), 'Signing certificate mismatch'
    cert_comparison = build_signing_cert_comparison(orig_cert_sha256, built_cert_sha256)

    run([BT / 'zipalign', '-c', '-p', '4', apk])

    badging_log = VERIFY_TMP / 'badging.txt'
    with badging_log.open('w', encoding='utf-8') as f:
        run([BT / 'aapt2', 'dump', 'badging', apk], stdout=f)
    assert f"package: name='{PACKAGE}'" in badging_log.read_text(encoding='utf-8')

    # 2. 逐条目核查 ZIP 容器：除 Manifest、签名与目标 DEX 外，其余条目必须逐字节无损一致
    with zipfile.ZipFile(original, 'r') as src_zf, zipfile.ZipFile(apk, 'r') as dst_zf:
        assert dst_zf.testzip() is None
        preserved_checked, libraries = verify_entries(src_zf, dst_zf)
        road = dst_zf.read(ROAD_DEX)
        assert road == compile_road_lane(VERIFY_TMP / 'road_lane')
        assert b'Lcom/autonavi/portable/PortableTripTracker;' in road
        assert record['added_dex'] == {'dex': ROAD_DEX, 'sha256': sha256_bytes(road)}

    # 3. 独立解码 Manifest 并验证权限、CATEGORY_HOME 移除及拼写修正
    decoded_manifest_dir = VERIFY_TMP / 'decoded_manifest'
    run([
        JAVA_HOME / 'bin/java',
        '-jar', APKTOOL,
        'd', '-f', '-s', '--no-assets',
        apk,
        '-o', decoded_manifest_dir,
    ])
    manifest_text = (decoded_manifest_dir / 'AndroidManifest.xml').read_text(encoding='utf-8')
    assert TYPO_CARLIE not in manifest_text, 'Typo carlie still present in patched AndroidManifest.xml'
    assert FIXED_CARLIFE in manifest_text, 'Fixed carlife permission missing in patched AndroidManifest.xml'

    manifest = ET.fromstring(manifest_text)
    assert manifest.get('package') == PACKAGE
    declared_uses = {e.get(ANDROID_NS + 'name') for e in manifest.findall('uses-permission')}
    for perm in BYD_COMMON_PERMISSIONS:
        assert perm in declared_uses, f'Missing BYD common permission: {perm}'

    app_elem = manifest.find('application')
    assert app_elem is not None
    assert app_elem.get(ANDROID_NS + 'extractNativeLibs') == 'true', '安装时必须解压原生库'
    main_act = next(a for a in app_elem.findall('activity') if a.get(ANDROID_NS + 'name') == MAIN_ACTIVITY)
    main_cats = {
        c.get(ANDROID_NS + 'name')
        for flt in main_act.findall('intent-filter')
        for c in flt.findall('category')
    }
    assert HOME_CATEGORY not in main_cats, 'CATEGORY_HOME must be removed from MainActivity'
    assert 'android.intent.category.LAUNCHER' in main_cats
    assert 'android.intent.category.HOME_ONLY' in main_cats

    # 4. 独立反汇编原始与目标 DEX，逐类对账字节码语义
    dextool_cp = f'{ensure_dextool(VERIFY_TMP / "dextool")}:{APKTOOL}'
    orig_smali_root = VERIFY_TMP / 'orig_smali'
    patched_smali_root = VERIFY_TMP / 'patched_smali'
    total_classes_checked = 0
    verified_changed = []

    for dex_name, dir_name in sorted(TARGET_DEX_TO_DIR.items()):
        orig_sub = orig_smali_root / dir_name
        patched_sub = patched_smali_root / dir_name
        orig_sub.mkdir(parents=True, exist_ok=True)
        patched_sub.mkdir(parents=True, exist_ok=True)
        run([JAVA_HOME / 'bin/java', '-cp', dextool_cp, 'DexTool', 'decode', original, dex_name, orig_sub])
        run([JAVA_HOME / 'bin/java', '-cp', dextool_cp, 'DexTool', 'decode', apk, dex_name, patched_sub])

        old_set = {p.relative_to(orig_smali_root).as_posix() for p in orig_sub.rglob('*.smali')}
        new_set = {p.relative_to(patched_smali_root).as_posix() for p in patched_sub.rglob('*.smali')}
        assert old_set == new_set, f'Class set changed unexpectedly in {dex_name}'

        for rel in sorted(old_set):
            before = (orig_smali_root / rel).read_text(encoding='utf-8')
            expected = patch_smali(before, rel)
            actual = (patched_smali_root / rel).read_text(encoding='utf-8')
            if expected != before:
                verified_changed.append(rel)
            assert canonical_smali(expected) == canonical_smali(actual), f'Smali semantic mismatch in {rel}'
            total_classes_checked += 1

    assert tuple(sorted(verified_changed)) == EXPECTED_CHANGED_SMALI

    # 5. 关键修复语义显式断言
    assert 'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoHub.smali' in EXPECTED_CHANGED_SMALI
    assert 'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoSpeed.smali' in EXPECTED_CHANGED_SMALI

    h70 = (patched_smali_root / 'smali_classes10/spi/h70.smali').read_text(encoding='utf-8')
    assert 'dispatchGnssStatus' in h70 and 'const/16 v1, 0x1e' in h70
    assert '->acceptIfFresh(Landroid/location/Location;)Z' in h70
    assert 'Landroid/location/Location;->getTime()J' in h70
    assert 'Landroid/location/Location;->getElapsedRealtimeNanos()J' in h70 and '0xf4240' in h70
    assert 'resolveUsedSatellites' in h70 and 'const/16 v1, 0x9' not in h70

    hub = (patched_smali_root / 'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoHub.smali').read_text(encoding='utf-8')
    hub_init = hub.split('.method private onInit(Landroid/content/Context;)V', 1)[1].split('.end method', 1)[0]
    assert hub_init.index('Cannot initialize BydAutoHub without a Context') < hub_init.index('isTargetProject')
    assert '.catchall' in hub_init

    speed = (patched_smali_root / 'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoSpeed.smali').read_text(encoding='utf-8')
    assert '.method private readCanSpeed()D' in speed and 'isFreshCanSpeed(DJJ)Z' in speed
    assert '0xbb8' in speed and 'PortableSpeed;->kmh()D' in speed

    proxy = (patched_smali_root / 'smali_classes10/com/autosdk/bussiness/vehicle/proxy/AbsAutoProxy.smali').read_text(encoding='utf-8')
    for cls_desc in WHITELISTED_BYD_PROXIES:
        assert cls_desc in proxy
    assert '.catchall' in proxy

    presenter = (patched_smali_root / PRESENTER).read_text(encoding='utf-8')
    listener = (patched_smali_root / LISTENER).read_text(encoding='utf-8')
    assert VIEW + '->show(' in presenter and VIEW + '->progress(' in presenter
    assert VIEW + '->hide(' in listener and '->setEnterLane(Z)V' in listener
    assert '->laneOpen:' in presenter and '->getPreviewMode()Z' in presenter
    assert '->w(Ljava/util/ArrayList;Ljava/util/ArrayList;Ljava/util/ArrayList;Ljava/util/ArrayList;)V' in presenter

    lane_aos = (patched_smali_root / 'smali_classes5/com/byd/sdk_model_lane/aos/LaneAosManager.smali').read_text(encoding='utf-8')
    assert 'shouldSkipAuthSync' not in lane_aos
    assert 'vid real:' not in lane_aos and 'setVid vid:' not in lane_aos
    assert '->isActivate:Z' in lane_aos
    assert 'GsonUtils;->toJson' not in lane_aos

    sdk_imp = (patched_smali_root / 'smali_classes5/com/byd/sdk_model_lane/LaneSdkServiceImp.smali').read_text(encoding='utf-8')
    destroy_body = sdk_imp.split('.method public destroyLaneRender(I)V', 1)[1].split('.end method', 1)[0]
    assert 'const/4 v1, 0x2' not in destroy_body and 'clearHashLaneResource()V' in destroy_body

    map_obs = (patched_smali_root / 'smali_classes5/com/byd/sdk_model_lane/observer/LaneMapViewObserver.smali').read_text(encoding='utf-8')
    obs_destroy = map_obs.split('.method public onMapViewDestory(J)V', 1)[1].split('.end method', 1)[0]
    assert '->destroyLaneRender(I)V' in obs_destroy and '.catchall' in obs_destroy

    lane_defaults = (patched_smali_root / 'smali_classes16/com/autonavi/portable/LaneDefaults.smali').read_text(encoding='utf-8')
    assert 'const/16 v1, 0x18' in lane_defaults and 'laneNaviEnable' in lane_defaults
    assert '0x12c' not in lane_defaults and '.method private static insertTop16(' in lane_defaults
    apply = lane_defaults.split('.method public static apply()V', 1)[1].split('.end method', 1)[0]
    assert 'laneNaviEnable' in apply and 'laneOpen' in apply
    assert apply.count('MapSharePreference;->c(') == 1 and apply.count('MapSharePreference;->j(') == 2
    navi_pos = apply.index('->laneNaviEnable:')
    navi_write = apply.index('MapSharePreference;->j(', navi_pos)
    assert 'MapSharePreference;->c(' not in apply[navi_pos:navi_write]
    effective = lane_defaults.split('.method public static effectiveLocalState(I)I', 1)[1].split('.end method', 1)[0]
    assert 'authState real=' in effective and 'return p0' in effective
    assert 'const/4 p0, 0x5' in effective and 'if-' not in effective
    assert 'shouldSkipAuthSync' not in lane_defaults

    map_func = (patched_smali_root / 'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo.smali').read_text(encoding='utf-8')
    map_func_i = map_func.split('.method public static synthetic i(Z)V', 1)[1].split('.end method', 1)[0]
    assert 'const/4 p0, 0x1' in map_func_i and 'SharePreferenceKeyEnum;->laneNaviEnable' in map_func_i
    gray = (patched_smali_root / 'smali_classes2/spi/pa3$b.smali').read_text(encoding='utf-8')
    assert 'move-result v4\n\n    const/4 v4, 0x1' in gray and 'SharePreferenceKeyEnum;->laneNaviEnable' in gray

    recovery = (patched_smali_root / 'smali_classes17/com/autonavi/portable/PortableLaneRecovery.smali').read_text(encoding='utf-8')
    assert 'LaneDefaults;->getRealAuthState()I' in recovery
    assert '->attempt:I' in recovery and 'if-le v8, v9,' in recovery

    gd1 = (patched_smali_root / 'smali_classes9/spi/gd1.smali').read_text(encoding='utf-8')
    assert '.field public M3:I' in gd1 and '.field public N3:Ljava/lang/Runnable;' in gd1
    assert 'Landroid/content/res/Configuration;->densityDpi:I' in gd1
    assert 'Lspi/l70;->n()Lspi/l70;' in gd1 and 'Lspi/n70;->n()Lspi/n70;' in gd1 and 'Lspi/m70;->n()Lspi/m70;' in gd1
    assert gd1.count('TaskManager;->removeCallbacks(Ljava/lang/Runnable;)V') == 5
    assert 'Landroidx/fragment/app/Fragment;->isAdded()Z' in gd1
    gd1_f = gd1.split('.method public F(Landroid/content/res/Configuration;)V', 1)[1].split('.end method', 1)[0]
    assert '.locals 13' in gd1_f
    assert 'iget v12, p1, Landroid/content/res/Configuration;->densityDpi:I' in gd1_f
    # 严禁在公共汇聚尾部再引用已被多分支覆写的 p1（防止 Android 10 ART VerifyError）
    gd1_f_tail = gd1_f.rsplit('iput v4, p0, Lspi/gd1;->I3:I', 1)[1]
    assert 'iput v12, p0, Lspi/gd1;->M3:I' in gd1_f_tail and 'p1' not in gd1_f_tail

    dpi_util = (patched_smali_root / 'smali_classes10/com/autosdk/common/utils/DPIUtil.smali').read_text(encoding='utf-8')
    dpi_y = dpi_util.split('.method public static declared-synchronized y(', 1)[1].split('.end method', 1)[0]
    assert 'instance-of v4, v0, Landroid/app/Activity;' in dpi_y
    assert 'Landroid/util/DisplayMetrics;->widthPixels:I' in dpi_y
    assert 'Landroid/util/DisplayMetrics;->heightPixels:I' in dpi_y
    assert dpi_y.count('Landroid/content/res/Resources;->updateConfiguration(') == 2

    speed_layout = (patched_smali_root / 'smali_classes17/com/autonavi/portable/PortableSpeedLayout.smali').read_text(encoding='utf-8')
    assert 'PortableSpeedLayout$1' not in speed_layout
    assert '.method static access$000(Landroid/widget/TextView;F)V' in speed_layout
    assert '.method private static syncCircularChrome(Landroid/view/View;)V' in speed_layout
    assert '.method private static syncChromeTree(' in speed_layout
    assert '.method private static syncRingDrawable(' in speed_layout
    assert 'GradientDrawable;->setInnerRadius(I)V' in speed_layout
    assert 'GradientDrawable;->setThickness(I)V' in speed_layout
    assert 'GradientDrawable;->setCornerRadius(F)V' in speed_layout

    # 导航行程记录修复与巡航自动里程追踪门禁断言（共享辅助函数）
    assert_trip_tracking_patches(patched_smali_root)

    result = {
        'apk_sha256': record['apk_sha256'],
        'input_sha256': INPUT_SHA256,
        **cert_comparison,
        'signature_alignment_crc': 'PASS',
        'resources_arsc_stored': 'PASS',
        'extract_native_libs': True,
        'arm64_libraries': libraries,
        'input_apk_bytes': original.stat().st_size,
        'output_apk_bytes': apk.stat().st_size,
        'preserved_entries_checked': preserved_checked,
        'smali_classes_audited': total_classes_checked,
        'bounded_modified_classes': len(verified_changed),
        'expected_changed_smali': list(EXPECTED_CHANGED_SMALI),
        'road_guidance_dex_rebuilt': ROAD_DEX,
        'manifest_byd_common_permissions': list(BYD_COMMON_PERMISSIONS),
        'manifest_home_category_removed': True,
        'manifest_carlife_typo_fixed': True,
        'local_state_forced_5_checked': True,
        'real_auth_state_log_checked': True,
        'cloud_lane_flag_force_checked': True,
        'trip_tracking_and_cruise_checked': True,
    }
    (out_dir / 'verification.json').write_text(
        json.dumps(result, ensure_ascii=False, indent=2) + '\n',
        encoding='utf-8',
    )
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return result


if __name__ == '__main__':
    target = sys.argv[1] if len(sys.argv) > 1 else None
    verify(target)
