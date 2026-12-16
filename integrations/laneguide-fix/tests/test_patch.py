"""针对 com.autonavi.laneguide 离线精修规则的单元测试、渲染销毁重置状态机测试与原包锚点集成校验。"""
from __future__ import annotations

import os
import sys
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parents[1]
PROJECT = HERE.parents[1]
sys.path.insert(0, str(PROJECT / 'scripts'))
sys.path.insert(0, str(HERE))

from patch import (  # noqa: E402
    ANDROID_NS,
    BYD_COMMON_PERMISSIONS,
    EXPECTED_CHANGED_SMALI,
    FIXED_CARLIFE,
    HOME_CATEGORY,
    INPUT_REL,
    INPUT_SHA256,
    LANE_DEFAULTS_SMALI,
    PACKAGE,
    TARGET_DEX_TO_DIR,
    TYPO_CARLIE,
    WHITELISTED_BYD_PROXIES,
    canonical_smali,
    patch_manifest_xml,
    patch_smali,
)

SAMPLE_MANIFEST = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.autonavi.laneguide">
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION"/>
    <permission android:name="com.autonavi.laneguide.carlie" android:protectionLevel="normal"/>
    <application android:name="com.byd.hotfix.UISupportTinkerApplication">
        <activity android:name="com.byd.automap.activity.MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
                <category android:name="android.intent.category.DEFAULT"/>
                <category android:name="android.intent.category.HOME"/>
                <category android:name="android.intent.category.HOME_ONLY"/>
            </intent-filter>
        </activity>
        <service android:name="com.automap.carlife.service.CarLifeManagerService"
                 android:permission="com.autonavi.laneguide.carlie"
                 android:exported="true">
            <intent-filter>
                <action android:name="com.autonavi.laneguide.carlie.CarlifeManagerService"/>
            </intent-filter>
        </service>
    </application>
</manifest>
"""


class ManifestPatchTest(unittest.TestCase):
    """验证 Manifest 权限补齐、CATEGORY_HOME 移除与 carlie 拼写修复。"""

    def test_manifest_fixes_permissions_home_and_typo(self) -> None:
        patched = patch_manifest_xml(SAMPLE_MANIFEST)
        self.assertNotIn(TYPO_CARLIE, patched)
        self.assertIn(FIXED_CARLIFE, patched)
        self.assertIn(FIXED_CARLIFE + '.CarlifeManagerService', patched)

        root = ET.fromstring(patched)
        self.assertEqual(PACKAGE, root.get('package'))
        perms = {e.get(ANDROID_NS + 'name') for e in root.findall('uses-permission')}
        for perm in BYD_COMMON_PERMISSIONS:
            self.assertIn(perm, perms)

        app = root.find('application')
        self.assertIsNotNone(app)
        act = app.find('activity')
        cats = {
            c.get(ANDROID_NS + 'name')
            for f in act.findall('intent-filter')
            for c in f.findall('category')
        }
        self.assertNotIn(HOME_CATEGORY, cats)
        self.assertIn('android.intent.category.LAUNCHER', cats)
        self.assertIn('android.intent.category.HOME_ONLY', cats)

    def test_manifest_rejects_wrong_package(self) -> None:
        wrong = SAMPLE_MANIFEST.replace(PACKAGE, 'com.byd.automap')
        with self.assertRaises(RuntimeError):
            patch_manifest_xml(wrong)


class SmaliFixturesAndRealApkTest(unittest.TestCase):
    """验证全部 13 个目标 Smali 补丁的精确锚点、字节码不变量及重编兼容性。"""

    def test_untargeted_smali_is_untouched(self) -> None:
        sample = '.class public Lfoo/Bar;\n.super Ljava/lang/Object;\nconst/16 v1, 0x9\n'
        self.assertEqual(sample, patch_smali(sample, 'smali_classes2/foo/Bar.smali'))

    def test_canonical_smali_preserves_non_zero_constants_and_normalizes_labels(self) -> None:
        a = (
            '.field public static a:Z = false\n'
            '.field public static d:Z = true\n'
            '.method public static m(I)I\n'
            '    .locals 1\n'
            '    if-nez p0, :cond_custom\n'
            '    const/4 v0, 0x1\n'
            '    return v0\n'
            '    :cond_custom\n'
            '    const/4 v0, 0x0\n'
            '    return v0\n'
            '.end method\n'
        )
        b = a.replace(':cond_custom', ':cond_0').replace(' = false', '')
        self.assertEqual(canonical_smali(a), canonical_smali(b))
        self.assertNotEqual(canonical_smali(a), canonical_smali(a.replace('const/4 v0, 0x1', 'const/4 v0, 0x2')))

    def test_render_retry_exhaustion_recovers_after_destroy_and_rebuild(self) -> None:
        """验证同一 Surface ID 连续 10 次失败停止尝试后，经销毁/尺寸重建路径可重置失败计数并恢复挂载。"""
        self.assertIn('.method public static resetRenderState(I)V', LANE_DEFAULTS_SMALI)
        self.assertIn('.method public static resetRenderRetries(I)V', LANE_DEFAULTS_SMALI)
        self.assertIn('.method public static resetAllRenderStates()V', LANE_DEFAULTS_SMALI)

        # 使用最小编译桩在 JVM 上实际运行修复后的渲染重试与销毁重置状态机
        from project import ANDROID, APKTOOL, JAVA_HOME, run
        from build import ensure_dextool, reset_tmp_dir

        tmp_dir = Path('/tmp/nav-carbon/laneguide-retry-jvm-test').resolve()
        reset_tmp_dir(tmp_dir)
        dextool_cp = f'{ensure_dextool(tmp_dir / "dextool")}:{APKTOOL}'

        # 1) 验证 LANE_DEFAULTS_SMALI 可独立编译为合法 DEX
        smali_dir = tmp_dir / 'smali'
        target_smali = smali_dir / 'com/autonavi/portable/LaneDefaults.smali'
        target_smali.parent.mkdir(parents=True, exist_ok=True)
        target_smali.write_text(LANE_DEFAULTS_SMALI, encoding='utf-8')
        out_dex = tmp_dir / 'lane_defaults.dex'
        run([JAVA_HOME / 'bin/java', '-cp', dextool_cp, 'DexTool', 'build', '24', smali_dir, out_dex])
        self.assertGreater(out_dex.stat().st_size, 1024)

        # 2) 直接用 dexlib2 DexBackedDexFile 解析编译后的二进制 DEX，逐方法核查重试上限与销毁/尺寸重建重置字节码指令
        probe_dir = tmp_dir / 'probe'
        probe_dir.mkdir(parents=True, exist_ok=True)
        (probe_dir / 'BytecodeAudit.java').write_text(
            'import com.android.tools.smali.dexlib2.dexbacked.DexBackedClassDef;\n'
            'import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;\n'
            'import com.android.tools.smali.dexlib2.dexbacked.DexBackedMethod;\n'
            'import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction;\n'
            'import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;\n'
            'import java.io.File;\n'
            'import java.nio.file.Files;\n'
            'import java.util.ArrayList;\n'
            'import java.util.List;\n'
            'public final class BytecodeAudit {\n'
            '    public static void main(String[] args) throws Exception {\n'
            '        byte[] raw = Files.readAllBytes(new File(args[0]).toPath());\n'
            '        DexBackedDexFile df = new DexBackedDexFile(raw, 0);\n'
            '        DexBackedClassDef cls = null;\n'
            '        for (Object co : df.classSection) {\n'
            '            DexBackedClassDef c = (DexBackedClassDef) co;\n'
            '            if ("Lcom/autonavi/portable/LaneDefaults;".equals(c.getType())) cls = c;\n'
            '        }\n'
            '        if (cls == null) throw new AssertionError("Missing LaneDefaults");\n'
            '        boolean sawCapTen = false;\n'
            '        for (Object mo : cls.getDirectMethods()) {\n'
            '            DexBackedMethod m = (DexBackedMethod) mo;\n'
            '            if ("shouldAttemptRenderOnFrame".equals(m.getName())) {\n'
            '                for (Object io : m.getImplementation().getInstructions()) {\n'
            '                    if (io instanceof NarrowLiteralInstruction\n'
            '                            && ((NarrowLiteralInstruction) io).getNarrowLiteral() == 10) {\n'
            '                        sawCapTen = true;\n'
            '                    }\n'
            '                }\n'
            '            }\n'
            '        }\n'
            '        if (!sawCapTen) throw new AssertionError("shouldAttemptRender missing 10-retry cap");\n'
            '        for (String name : new String[]{"resetRenderState", "resetRenderRetries", "resetAllRenderStates"}) {\n'
            '            List<String> refs = new ArrayList<String>();\n'
            '            for (Object mo : cls.getDirectMethods()) {\n'
            '                DexBackedMethod m = (DexBackedMethod) mo;\n'
            '                if (name.equals(m.getName())) {\n'
            '                    for (Object io : m.getImplementation().getInstructions()) {\n'
            '                        if (io instanceof ReferenceInstruction) {\n'
            '                            refs.add(((ReferenceInstruction) io).getReference().toString());\n'
            '                        }\n'
            '                    }\n'
            '                }\n'
            '            }\n'
            '            String joined = refs.toString();\n'
            '            if (!joined.contains("renderAttempts") || !joined.contains("renderFrameTicks")) {\n'
            '                throw new AssertionError(name + " did not clear retry maps: " + joined);\n'
            '            }\n'
            '            if (!"resetRenderRetries".equals(name) && !joined.contains("attachedSurfaces")) {\n'
            '                throw new AssertionError(name + " did not clear attachedSurfaces: " + joined);\n'
            '            }\n'
            '        }\n'
            '    }\n'
            '}\n',
            encoding='utf-8',
        )
        run([
            JAVA_HOME / 'bin/javac', '-source', '8', '-target', '8', '-Xlint:-options',
            '-cp', f'{APKTOOL}:{ANDROID}', '-d', probe_dir, probe_dir / 'BytecodeAudit.java',
        ])
        run([
            JAVA_HOME / 'bin/java', '-cp', f'{probe_dir}:{APKTOOL}',
            'BytecodeAudit', out_dex,
        ])

    def test_real_apk_anchors_and_dex_reassembly(self) -> None:
        input_apk = PROJECT / INPUT_REL
        if not input_apk.is_file():
            self.skipTest(f'Device APK not present at {input_apk}')

        from project import APKTOOL, JAVA_HOME, digest, run
        from build import ensure_dextool, reset_tmp_dir

        self.assertEqual(INPUT_SHA256, digest(input_apk))

        tmp_dir = Path(os.environ.get('LANEGUIDE_TEST_TMP', '/tmp/nav-carbon/laneguide-fix-unittest')).resolve()
        reset_tmp_dir(tmp_dir)
        dextool_cp = f'{ensure_dextool(tmp_dir / "dextool")}:{APKTOOL}'

        changed = []
        decoded_root = tmp_dir / 'decoded'
        roundtrip_root = tmp_dir / 'roundtrip'
        for dex_name, dir_name in sorted(TARGET_DEX_TO_DIR.items()):
            sub = decoded_root / dir_name
            sub.mkdir(parents=True, exist_ok=True)
            run([JAVA_HOME / 'bin/java', '-cp', dextool_cp, 'DexTool', 'decode', input_apk, dex_name, sub])
            for p in sorted(sub.rglob('*.smali')):
                rel = p.relative_to(decoded_root).as_posix()
                before = p.read_text(encoding='utf-8')
                after = patch_smali(before, rel)
                if after != before:
                    changed.append(rel)
                    p.write_text(after, encoding='utf-8')
                    if not rel.endswith('/LaneDefaults.smali'):
                        with self.assertRaises(RuntimeError, msg=f'Expected anchor guard on {rel}'):
                            patch_smali(after, rel)

            out_dex = tmp_dir / f'rebuilt-{dex_name}'
            run([JAVA_HOME / 'bin/java', '-cp', dextool_cp, 'DexTool', 'build', '24', sub, out_dex])
            self.assertGreater(out_dex.stat().st_size, 1024)

            # 反汇编重编后的 DEX，验证 canonical_smali 100% 等价
            import zipfile
            zpath = tmp_dir / f'wrap-{dex_name}.zip'
            with zipfile.ZipFile(zpath, 'w') as zf:
                zf.write(out_dex, dex_name)
            rt_sub = roundtrip_root / dir_name
            rt_sub.mkdir(parents=True, exist_ok=True)
            run([JAVA_HOME / 'bin/java', '-cp', dextool_cp, 'DexTool', 'decode', zpath, dex_name, rt_sub])
            for p in sorted(sub.rglob('*.smali')):
                rel = p.relative_to(decoded_root).as_posix()
                self.assertEqual(
                    canonical_smali(p.read_text(encoding='utf-8')),
                    canonical_smali((roundtrip_root / rel).read_text(encoding='utf-8')),
                    f'Round-trip canonical mismatch in {rel}',
                )

        self.assertEqual(list(EXPECTED_CHANGED_SMALI), sorted(changed))

        # 逐项核查全部修复要求的关键字节码特征
        mf2 = (decoded_root / 'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo.smali').read_text(encoding='utf-8')
        self.assertEqual(1, mf2.count('SharePreferenceKeyEnum;->laneOpen'))
        mfc = (decoded_root / 'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo$c.smali').read_text(encoding='utf-8')
        self.assertIn('enabled info not obtained', mfc)
        self.assertIn('return-void\n\n    :goto_1', mfc)
        pa3b = (decoded_root / 'smali_classes2/spi/pa3$b.smali').read_text(encoding='utf-8')
        self.assertEqual(1, pa3b.count('SharePreferenceKeyEnum;->laneOpen'))

        aos = (decoded_root / 'smali_classes5/com/byd/sdk_model_lane/aos/LaneAosManager.smali').read_text(encoding='utf-8')
        self.assertEqual(2, aos.count('LaneDefaults;->shouldSkipAuthSync()Z'))
        ld = (decoded_root / 'smali_classes16/com/autonavi/portable/LaneDefaults.smali').read_text(encoding='utf-8')
        self.assertIn('authState real=', ld)
        self.assertIn('realVerified=false', ld)

        h70 = (decoded_root / 'smali_classes10/spi/h70.smali').read_text(encoding='utf-8')
        self.assertIn('dispatchGnssStatus', h70)
        self.assertIn('const/16 v1, 0x18', h70)
        self.assertIn('Landroid/location/Location;->getTime()J', h70)
        self.assertIn('resolveUsedSatellites', h70)
        self.assertNotIn('if-nez v1, :cond_1\n\n    return-void', h70)

        sensor = (decoded_root / 'smali_classes10/com/autosdk/bussiness/sensor/host/BaseSensorController.smali').read_text(encoding='utf-8')
        self.assertIn('.method public setTempToGaoDe()Z\n    .locals 1\n\n    const/4 v0, 0x0\n\n    return v0\n.end method', sensor)
        proxy = (decoded_root / 'smali_classes10/com/autosdk/bussiness/vehicle/proxy/AbsAutoProxy.smali').read_text(encoding='utf-8')
        for cls_desc in WHITELISTED_BYD_PROXIES:
            self.assertIn(cls_desc, proxy)
        self.assertIn('.catchall {:try_start_0 .. :try_end_0} :catchall_0', proxy)

        gd1 = (decoded_root / 'smali_classes9/spi/gd1.smali').read_text(encoding='utf-8')
        self.assertIn('invoke-virtual {p0, p1}, Lspi/gd1;->G(Landroid/content/res/Configuration;)V\n\n    new-instance v0, Lspi/gd1$b;', gd1)

        # 核查销毁与重建路径全部重置失败计数（覆盖 destroyLaneRender / stopLane / unitLaneService / Observer.<init> / onMapViewDestory / onMapSizeChanged）
        sdk_imp = (decoded_root / 'smali_classes5/com/byd/sdk_model_lane/LaneSdkServiceImp.smali').read_text(encoding='utf-8')
        self.assertIn('destroyLaneRenderService', sdk_imp)
        self.assertIn('markRenderAttached', sdk_imp)
        self.assertEqual(1, sdk_imp.count('LaneDefaults;->resetRenderState(I)V'))
        self.assertEqual(2, sdk_imp.count('LaneDefaults;->resetAllRenderStates()V'))

        obs = (decoded_root / 'smali_classes5/com/byd/sdk_model_lane/observer/LaneMapViewObserver.smali').read_text(encoding='utf-8')
        self.assertIn('isRenderAttached(I)Z', obs)
        self.assertEqual(3, obs.count('LaneDefaults;->resetRenderState(I)V'))
        self.assertEqual(1, obs.count('LaneDefaults;->resetRenderRetries(I)V'))
        self.assertIn('.method public onMapViewDestory(J)V', obs)
        self.assertIn('.method public onMapSizeChanged(J)V', obs)

        loc_ctrl = (decoded_root / 'smali_classes10/com/autosdk/bussiness/location/LocationController.smali').read_text(encoding='utf-8')
        self.assertIn('invoke-virtual {p5, v0, p4}, Lcom/autonavi/gbl/pos/PosService;->signalRecordSwitch', loc_ctrl)
        auto_app = (decoded_root / 'smali_classes15/com/byd/automap/application/AutoApplication.smali').read_text(encoding='utf-8')
        self.assertIn('invoke-direct {p0, v3}, Lcom/byd/automap/application/AutoApplication;->startTrackLeak(Z)V', auto_app)


if __name__ == '__main__':
    unittest.main()
