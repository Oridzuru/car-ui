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
