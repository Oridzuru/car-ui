"""独立审计精修后的导航 APK：校验签名、对齐、未改动资源零篡改及原包字节码语义与新增视图的独立重编结果。"""
from __future__ import annotations

import hashlib
import json
import os
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parents[1]
sys.path.insert(0, str(PROJECT / 'scripts'))
sys.path.insert(0, str(HERE))

from project import APKTOOL, BT, JAVA_HOME, digest, run  # noqa: E402
from build import ensure_dextool, reset_tmp_dir  # noqa: E402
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


def sha256_bytes(data: bytes) -> str:
    """计算字节流 SHA-256。"""
    return hashlib.sha256(data).hexdigest()


def verify(apk_arg: Path | str | None = None) -> dict:
    """对产出的精修 APK 与车机原始包执行端到端一致性与边界验证。"""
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

    # 1. 校验 APK 签名、4 字节页对齐与 aapt2 元数据解析
    sig_log = VERIFY_TMP / 'signature.txt'
    with sig_log.open('w', encoding='utf-8') as f:
        run([BT / 'apksigner', 'verify', '--verbose', '--print-certs', apk], stdout=f)
    assert record['signing_cert_sha256'] in sig_log.read_text(encoding='utf-8'), 'Signing certificate mismatch'

    run([BT / 'zipalign', '-c', '-p', '4', apk])

    badging_log = VERIFY_TMP / 'badging.txt'
    with badging_log.open('w', encoding='utf-8') as f:
        run([BT / 'aapt2', 'dump', 'badging', apk], stdout=f)
    assert f"package: name='{PACKAGE}'" in badging_log.read_text(encoding='utf-8')

    # 2. 逐条目核查 ZIP 容器：除 Manifest、签名与目标 DEX 外，其余条目必须逐字节无损一致
    allowed_modified = {'AndroidManifest.xml', *TARGET_DEX_TO_DIR.keys()}
    preserved_checked = 0
    with zipfile.ZipFile(original, 'r') as src_zf, zipfile.ZipFile(apk, 'r') as dst_zf:
        assert dst_zf.testzip() is None
        assert len(dst_zf.namelist()) == len(set(dst_zf.namelist()))
        assert dst_zf.getinfo('resources.arsc').compress_type == zipfile.ZIP_STORED, 'resources.arsc must remain STORED'
        added = set(dst_zf.namelist()) - set(src_zf.namelist())
        assert {name for name in added if not name.startswith('META-INF/')} == {ROAD_DEX}
        road = dst_zf.read(ROAD_DEX)
        assert road == compile_road_lane(VERIFY_TMP / 'road_lane')
        assert record['added_dex'] == {'dex': ROAD_DEX, 'sha256': sha256_bytes(road)}
        for info in src_zf.infolist():
            name = info.filename
            if name.startswith('META-INF/'):
                continue
            assert name in dst_zf.namelist(), f'Missing entry in patched APK: {name}'
            if name in allowed_modified:
                continue
            assert dst_zf.read(name) == src_zf.read(name), f'Unintended byte change in entry: {name}'
            preserved_checked += 1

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
    h70 = (patched_smali_root / 'smali_classes10/spi/h70.smali').read_text(encoding='utf-8')
    assert 'dispatchGnssStatus' in h70 and 'const/16 v1, 0x1e' in h70
    assert '->acceptIfFresh(Landroid/location/Location;)Z' in h70
    assert 'Landroid/location/Location;->getTime()J' in h70
    assert 'resolveUsedSatellites' in h70 and 'const/16 v1, 0x9' not in h70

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

    lane_defaults = (patched_smali_root / 'smali_classes16/com/autonavi/portable/LaneDefaults.smali').read_text(encoding='utf-8')
    assert 'const/16 v1, 0x18' in lane_defaults and 'laneNaviEnable' not in lane_defaults
    effective = lane_defaults.split('.method public static effectiveLocalState(I)I', 1)[1].split('.end method', 1)[0]
    assert 'authState real=' in effective and 'return p0' in effective
    assert 'effectiveLocal=5' not in lane_defaults and 'shouldSkipAuthSync' not in lane_defaults

    recovery = (patched_smali_root / 'smali_classes17/com/autonavi/portable/PortableLaneRecovery.smali').read_text(encoding='utf-8')
    assert 'LaneDefaults;->getRealAuthState()I' in recovery
    assert '->attempt:I' in recovery and 'if-le v8, v9,' in recovery

    result = {
        'apk_sha256': record['apk_sha256'],
        'input_sha256': INPUT_SHA256,
        'signature_alignment_crc': 'PASS',
        'resources_arsc_stored': 'PASS',
        'preserved_entries_checked': preserved_checked,
        'smali_classes_audited': total_classes_checked,
        'bounded_modified_classes': len(verified_changed),
        'road_guidance_dex_rebuilt': ROAD_DEX,
        'manifest_byd_common_permissions': list(BYD_COMMON_PERMISSIONS),
        'manifest_home_category_removed': True,
        'manifest_carlife_typo_fixed': True,
        'auth_state_passthrough_checked': True,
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
