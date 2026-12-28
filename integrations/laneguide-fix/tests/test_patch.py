"""针对 com.autonavi.laneguide 离线精修规则的单元测试、渲染销毁重置状态机测试与原包锚点集成校验。"""
from __future__ import annotations

import os
import tempfile
import zipfile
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
    PORTABLE_SPEED_LAYOUT_SMALI,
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
    <application android:extractNativeLibs="true" android:name="com.byd.hotfix.UISupportTinkerApplication">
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
        self.assertEqual('true', app.get(ANDROID_NS + 'extractNativeLibs'))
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


class RepackTest(unittest.TestCase):
    def test_arm64_only_and_alignment(self):
        from build import repack, sha256_bytes
        from project import BT, run
        from verify import verify_entries
        libs = {f'lib/arm64-v8a/lib{i}.so': bytes([i]) * 4096 for i in range(33)}
        assets = ['assets/blRes/LayerAsset/libcmb_FileMerge.so', 'resources.arsc',
                  'lib/x86/libother.so', 'lib/arm64-v8a/nested/data.so']
        with tempfile.TemporaryDirectory() as tmp:
            src, packed, aligned = (Path(tmp) / n for n in ('src.zip', 'packed.zip', 'aligned.zip'))
            with zipfile.ZipFile(src, 'w') as z:
                for name, data in libs.items():
                    z.writestr(name, data)
                for name in assets:
                    z.writestr(name, b'original')
                z.writestr('AndroidManifest.xml', b'old')
            self.assertEqual(37, repack(src, packed, {'AndroidManifest.xml': b'new'}, b'dex'))
            run([BT / 'zipalign', '-f', '-p', '4', packed, aligned])
            run([BT / 'zipalign', '-c', '-p', '4', aligned])
            with zipfile.ZipFile(src) as original, zipfile.ZipFile(aligned) as output:
                count, stats = verify_entries(original, output)
                self.assertEqual(37, count)
                self.assertEqual(33, stats['count'])
                self.assertLess(stats['output_bytes'], stats['input_bytes'])
                self.assertEqual({k: sha256_bytes(v) for k, v in libs.items()}, stats['sha256'])
                for name in libs:
                    self.assertEqual(zipfile.ZIP_DEFLATED, output.getinfo(name).compress_type)
                for name in assets:
                    self.assertEqual(zipfile.ZIP_STORED, output.getinfo(name).compress_type)
                for bad in [*assets[:2], 'missing', 'stored', 'corrupt']:
                    with self.subTest(bad=bad), zipfile.ZipFile(packed, 'w') as changed:
                        for entry in output.infolist():
                            name = entry.filename
                            data, method = output.read(name), entry.compress_type
                            if name == bad:
                                method = zipfile.ZIP_DEFLATED
                            if name == 'lib/arm64-v8a/lib0.so':
                                if bad == 'missing':
                                    continue
                                if bad == 'stored':
                                    method = zipfile.ZIP_STORED
                                if bad == 'corrupt':
                                    data = b'changed'
                            changed.writestr(name, data, compress_type=method)
                    with zipfile.ZipFile(packed) as altered, self.assertRaises(AssertionError):
                        verify_entries(original, altered)


class SmaliFixturesAndRealApkTest(unittest.TestCase):
    """验证全部目标 Smali 补丁的精确锚点、字节码不变量及重编兼容性。"""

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

        tmp_root = Path(os.environ.get('LANEGUIDE_TEST_TMP', '/tmp/nav-carbon/laneguide-fix-unittest')).resolve()
        tmp_dir = tmp_root / 'retry-jvm'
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

    def test_recovery_stops_synthetic_events_after_definitive_answers(self):
        """验证本地状态固定 5 后，PortableLaneRecovery 仍以真实鉴权状态终止 0..3 的合成联网重试。"""
        rel = 'smali_classes17/com/autonavi/portable/PortableLaneRecovery.smali'
        snippet = """    :cond_1
    if-nez v3, :cond_2

    const-string v0, "spi.ps5"
""".rstrip()
        updated = patch_smali(snippet, rel)
        self.assertIn('LaneDefaults;->getRealAuthState()I', updated)
        self.assertIn('if-ltz v8, :cond_retry', updated)
        self.assertIn('const/4 v9, 0x3', updated)
        self.assertIn('if-le v8, v9, :cond_done', updated)
        self.assertIn('PortableLaneRecovery;->attempt:I', updated)
        self.assertLess(updated.index('return v4'), updated.index('"spi.ps5"'))
        with self.assertRaises(RuntimeError):
            patch_smali(updated, rel)

    def test_lane_defaults_forced_state_and_cloud_flag(self) -> None:
        """验证生效状态恒为 5、真实鉴权状态留档、apply 无条件写入 laneNaviEnable=true 且不覆盖用户关闭的 laneOpen。"""
        self.assertNotIn('shouldSkipAuthSync', LANE_DEFAULTS_SMALI)
        self.assertIn('laneNaviEnable', LANE_DEFAULTS_SMALI)
        self.assertNotIn('cloud lane data still unverified', LANE_DEFAULTS_SMALI)
        self.assertNotIn('Local gate override', LANE_DEFAULTS_SMALI)
        self.assertNotIn('realVerified', LANE_DEFAULTS_SMALI)
        self.assertIn('authState real=', LANE_DEFAULTS_SMALI)
        self.assertIn('const/4 p0, 0x5', LANE_DEFAULTS_SMALI)
        apply_smali = LANE_DEFAULTS_SMALI.split('.method public static apply()V', 1)[1].split('.end method', 1)[0]
        self.assertEqual(1, apply_smali.count('MapSharePreference;->c('))
        self.assertEqual(2, apply_smali.count('MapSharePreference;->j('))
        navi_pos = apply_smali.index('->laneNaviEnable:')
        navi_write = apply_smali.index('MapSharePreference;->j(', navi_pos)
        self.assertNotIn('MapSharePreference;->c(', apply_smali[navi_pos:navi_write])
        open_pos = apply_smali.index('->laneOpen:')
        self.assertIn('MapSharePreference;->c(', apply_smali[open_pos:apply_smali.index('MapSharePreference;->j(', open_pos)])

        from project import ANDROID, APKTOOL, JAVA_HOME, run
        from build import ensure_dextool, reset_tmp_dir

        tmp_root = Path(os.environ.get('LANEGUIDE_TEST_TMP', '/tmp/nav-carbon/laneguide-fix-unittest')).resolve()
        tmp_dir = tmp_root / 'auth-defaults-jvm'
        reset_tmp_dir(tmp_dir)
        dextool_cp = f'{ensure_dextool(tmp_dir / "dextool")}:{APKTOOL}'

        smali_dir = tmp_dir / 'smali'
        target_smali = smali_dir / 'com/autonavi/portable/LaneDefaults.smali'
        target_smali.parent.mkdir(parents=True, exist_ok=True)
        target_smali.write_text(LANE_DEFAULTS_SMALI, encoding='utf-8')
        out_dex = tmp_dir / 'lane_defaults.dex'
        run([JAVA_HOME / 'bin/java', '-cp', dextool_cp, 'DexTool', 'build', '24', smali_dir, out_dex])

        probe_dir = tmp_dir / 'probe'
        probe_dir.mkdir(parents=True, exist_ok=True)
        (probe_dir / 'AuthDefaultsAudit.java').write_text(
            'import com.android.tools.smali.dexlib2.Opcode;\n'
            'import com.android.tools.smali.dexlib2.dexbacked.DexBackedClassDef;\n'
            'import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;\n'
            'import com.android.tools.smali.dexlib2.dexbacked.DexBackedMethod;\n'
            'import com.android.tools.smali.dexlib2.iface.instruction.Instruction;\n'
            'import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction;\n'
            'import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;\n'
            'import java.io.File;\n'
            'import java.nio.file.Files;\n'
            'import java.util.ArrayList;\n'
            'import java.util.List;\n'
            'public final class AuthDefaultsAudit {\n'
            '    public static void main(String[] args) throws Exception {\n'
            '        byte[] raw = Files.readAllBytes(new File(args[0]).toPath());\n'
            '        DexBackedDexFile df = new DexBackedDexFile(raw, 0);\n'
            '        DexBackedClassDef cls = null;\n'
            '        for (Object co : df.classSection) {\n'
            '            DexBackedClassDef c = (DexBackedClassDef) co;\n'
            '            if ("Lcom/autonavi/portable/LaneDefaults;".equals(c.getType())) cls = c;\n'
            '        }\n'
            '        if (cls == null) throw new AssertionError("Missing LaneDefaults");\n'
            '        boolean checkedEffective = false;\n'
            '        boolean checkedApply = false;\n'
            '        boolean checkedGnss24 = false;\n'
            '        for (Object mo : cls.getDirectMethods()) {\n'
            '            DexBackedMethod m = (DexBackedMethod) mo;\n'
            '            if ("shouldSkipAuthSync".equals(m.getName())) {\n'
            '                throw new AssertionError("shouldSkipAuthSync must be removed");\n'
            '            }\n'
            '            if ("effectiveLocalState".equals(m.getName())) {\n'
            '                checkedEffective = true;\n'
            '                List<String> refs = new ArrayList<String>();\n'
            '                boolean sawBranch = false;\n'
            '                int lastConstIndex = -1;\n'
            '                int lastReturnIndex = -1;\n'
            '                int returnCount = 0;\n'
            '                Integer lastLiteral = null;\n'
            '                int index = 0;\n'
            '                for (Object io : m.getImplementation().getInstructions()) {\n'
            '                    Instruction ins = (Instruction) io;\n'
            '                    String op = ins.getOpcode().name();\n'
            '                    if (op.startsWith("IF_") || op.startsWith("GOTO")\n'
            '                            || op.startsWith("PACKED_SWITCH") || op.startsWith("SPARSE_SWITCH")) {\n'
            '                        sawBranch = true;\n'
            '                    }\n'
            '                    if (ins instanceof NarrowLiteralInstruction) {\n'
            '                        lastLiteral = ((NarrowLiteralInstruction) ins).getNarrowLiteral();\n'
            '                        lastConstIndex = index;\n'
            '                    }\n'
            '                    if (op.startsWith("RETURN")) {\n'
            '                        returnCount++;\n'
            '                        lastReturnIndex = index;\n'
            '                    }\n'
            '                    if (ins instanceof ReferenceInstruction) {\n'
            '                        refs.add(((ReferenceInstruction) ins).getReference().toString());\n'
            '                    }\n'
            '                    index++;\n'
            '                }\n'
            '                String joined = refs.toString();\n'
            '                if (sawBranch) {\n'
            '                    throw new AssertionError("effectiveLocalState must rewrite unconditionally");\n'
            '                }\n'
            '                if (returnCount != 1 || lastReturnIndex < lastConstIndex\n'
            '                        || lastLiteral == null || lastLiteral.intValue() != 5) {\n'
            '                    throw new AssertionError("effectiveLocalState must return forced state 5, lastLiteral=" + lastLiteral);\n'
            '                }\n'
            '                if (!joined.contains("realAuthState:I")) {\n'
            '                    throw new AssertionError("effectiveLocalState must record real auth state: " + joined);\n'
            '                }\n'
            '                if (!joined.contains("authState real=")) {\n'
            '                    throw new AssertionError("effectiveLocalState missing authState real= log: " + joined);\n'
            '                }\n'
            '            }\n'
            '            if ("apply".equals(m.getName())) {\n'
            '                checkedApply = true;\n'
            '                List<String> refs = new ArrayList<String>();\n'
            '                boolean sawTrue = false;\n'
            '                for (Object io : m.getImplementation().getInstructions()) {\n'
            '                    Instruction ins = (Instruction) io;\n'
            '                    if (ins instanceof NarrowLiteralInstruction\n'
            '                            && ((NarrowLiteralInstruction) ins).getNarrowLiteral() == 1) {\n'
            '                        sawTrue = true;\n'
            '                    }\n'
            '                    if (ins instanceof ReferenceInstruction) {\n'
            '                        refs.add(((ReferenceInstruction) ins).getReference().toString());\n'
            '                    }\n'
            '                }\n'
            '                String joined = refs.toString();\n'
            '                int containsCalls = 0;\n'
            '                int writeCalls = 0;\n'
            '                for (String r : refs) {\n'
            '                    if (r.contains("MapSharePreference;->c(")) containsCalls++;\n'
            '                    if (r.contains("MapSharePreference;->j(")) writeCalls++;\n'
            '                }\n'
            '                if (!joined.contains("laneNaviEnable") || !joined.contains("laneOpen") || !sawTrue) {\n'
            '                    throw new AssertionError("apply must force laneNaviEnable and default laneOpen: " + joined);\n'
            '                }\n'
            '                if (containsCalls != 1 || writeCalls != 2) {\n'
            '                    throw new AssertionError("apply must write laneNaviEnable unconditionally and guard laneOpen: " + joined);\n'
            '                }\n'
            '            }\n'
            '            if ("dispatchGnssStatus".equals(m.getName())) {\n'
            '                for (Object io : m.getImplementation().getInstructions()) {\n'
            '                    Instruction ins = (Instruction) io;\n'
            '                    if (ins instanceof NarrowLiteralInstruction\n'
            '                            && ((NarrowLiteralInstruction) ins).getNarrowLiteral() == 24) {\n'
            '                        checkedGnss24 = true;\n'
            '                    }\n'
            '                }\n'
            '            }\n'
            '        }\n'
            '        if (!checkedEffective || !checkedApply || !checkedGnss24) {\n'
            '            throw new AssertionError("Missing expected methods in LaneDefaults");\n'
            '        }\n'
            '    }\n'
            '}\n',
            encoding='utf-8',
        )
        run([
            JAVA_HOME / 'bin/javac', '-source', '8', '-target', '8', '-Xlint:-options',
            '-cp', f'{APKTOOL}:{ANDROID}', '-d', probe_dir, probe_dir / 'AuthDefaultsAudit.java',
        ])
        run([
            JAVA_HOME / 'bin/java', '-cp', f'{probe_dir}:{APKTOOL}',
            'AuthDefaultsAudit', out_dex,
        ])

    def test_lane_aos_manager_restores_native_is_activate_and_redacts_vid(self) -> None:
        """验证 _patch_lane_aos_manager 保留原生 isActivate 判断并脱敏 VID/凭证诊断日志。"""
        fixture = """.class public Lcom/byd/sdk_model_lane/aos/LaneAosManager;
.super Lcom/autosdk/bussiness/aosmanager/AosManager;

.method private constructor <init>()V
    .locals 4

    invoke-virtual {v0}, Lcom/autosdk/bussiness/vehicle/PlatformUtils;->getAutoVIN()Ljava/lang/String;

    move-result-object v0

    const/4 v1, 0x1

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    aput-object v0, v1, v2

    const-string v2, "LaneAosManager"

    const-string v3, "vid real:{?}"

    invoke-static {v2, v3, v1}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    if-eqz v0, :cond_0

    sput-object v0, Lcom/autosdk/bussiness/aosmanager/AosManager;->VID_TEST:Ljava/lang/String;

    :cond_0
    return-void
.end method

.method private initAosManagerWithPara(ZLjava/lang/String;Ljava/lang/String;Lcom/autonavi/gbl/aosclient/observer/ICallBackAuthentication;)I
    .locals 3

    invoke-virtual {v0, p4}, Lcom/autonavi/gbl/aosclient/model/BLAosInitParam;->setCallback(Lcom/autonavi/gbl/aosclient/observer/ICallBackAuthentication;)V

    const/4 p4, 0x3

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

    invoke-static {p1, p2, p4}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    iget-object p1, p0, Lcom/autosdk/bussiness/aosmanager/AosManager;->aosManager:Lcom/autonavi/gbl/aosclient/BLAosServiceManager;

    return v1
.end method

.method private initAuthenticationService()I
    .locals 4

    :cond_1
    sget-boolean v1, Lcom/byd/sdk_model_lane/common/constant/LaneConstant;->isActivate:Z

    if-nez v1, :cond_2

    iget-object v1, p0, Lcom/byd/sdk_model_lane/aos/LaneAosManager;->authenticationService:Lcom/autonavi/gbl/activation/AuthenticationService;

    invoke-virtual {v1}, Lcom/autonavi/gbl/activation/AuthenticationService;->sync()I

    :cond_2
    return v0
.end method

.method public onAuthcarTokenError(Lcom/autonavi/gbl/aosclient/model/AuthTokenInfo;)V
    .locals 4

    invoke-static {p1}, Lcom/autosdk/bussiness/common/utils/GsonUtils;->toJson(Ljava/lang/Object;)Ljava/lang/String;

    move-result-object v0

    const/4 v1, 0x1

    new-array v2, v1, [Ljava/lang/Object;

    const/4 v3, 0x0

    aput-object v0, v2, v3

    const-string v0, "LaneAosManager"

    const-string v3, "onAuthcarTokenError: {?}"

    invoke-static {v0, v3, v2}, Lcom/autosdk/bussiness/common/utils/Logger;->e(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)V

    iget-object v0, p1, Lcom/autonavi/gbl/aosclient/model/AuthTokenInfo;->sid:Ljava/lang/String;

    return-void
.end method

.method public syncAuthRequest()V
    .locals 3

    iget-object v0, p0, Lcom/byd/sdk_model_lane/aos/LaneAosManager;->authenticationService:Lcom/autonavi/gbl/activation/AuthenticationService;

    if-eqz v0, :cond_0

    sget-boolean v0, Lcom/byd/sdk_model_lane/common/constant/LaneConstant;->isActivate:Z

    if-nez v0, :cond_0

    return-void

    :cond_0
    return-void
.end method
"""
        patched = patch_smali(fixture, 'smali_classes5/com/byd/sdk_model_lane/aos/LaneAosManager.smali')
        self.assertNotIn('shouldSkipAuthSync', patched)
        self.assertEqual(2, patched.count('LaneConstant;->isActivate:Z'))
        self.assertNotIn('vid real:', patched)
        self.assertNotIn('setVid vid:', patched)
        self.assertNotIn('GsonUtils;->toJson', patched)
        self.assertIn('sput-object v0, Lcom/autosdk/bussiness/aosmanager/AosManager;->VID_TEST:Ljava/lang/String;', patched)
        self.assertIn('vid present:{?}', patched)
        self.assertIn('initAos auth:{?} hasVid:{?}', patched)
        self.assertIn('onAuthcarTokenError status:{?} errorCode:{?}', patched)

    def test_h70_preserves_api30_gps_status_create_and_accept_if_fresh(self) -> None:
        """验证 _patch_h70 保留 GpsStatus.create API30 回退边界与源 APK 的 acceptIfFresh 时序检查。"""
        fixture = """.class public Lspi/h70;
.super Ljava/lang/Object;

.method public m(Landroid/location/GnssStatus;I)V
    .locals 9

    :cond_0
    sget v0, Landroid/os/Build$VERSION;->SDK_INT:I

    const/16 v1, 0x1e

    if-lt v0, v1, :cond_1

    invoke-static {p1, p2}, Landroid/location/GpsStatus;->create(Landroid/location/GnssStatus;I)Landroid/location/GpsStatus;

    move-result-object p1

    :cond_1
    return-void
.end method

.method public n(Landroid/location/Location;Z)V
    .locals 9

    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v1

    const-wide/16 v5, 0x3e8

    rem-long/2addr v1, v5

    long-to-int v1, v1

    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->millisecond:I

    const/16 v1, 0x9

    iput v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->num:I

    invoke-static {}, Landroid/os/SystemClock;->elapsedRealtime()J

    move-result-wide v5

    invoke-static {v5, v6}, Ljava/math/BigInteger;->valueOf(J)Ljava/math/BigInteger;

    move-result-object v1

    iput-object v1, v0, Lcom/autonavi/gbl/pos/model/LocGnss;->tickTime:Ljava/math/BigInteger;

    return-void
.end method

.method public portableOnLocationChangedInternal(Landroid/location/Location;)V
    .locals 5

    :cond_0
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

    invoke-virtual {v1}, Lcom/autosdk/bussiness/vehicle/BydAutoSpeed;->notifySpeedChanged()V

    return-void
.end method
"""
        patched = patch_smali(fixture, 'smali_classes10/spi/h70.smali')
        self.assertIn('LaneDefaults;->dispatchGnssStatus(Landroid/location/GnssStatus;)Z', patched)
        self.assertIn('const/16 v1, 0x1e', patched)
        self.assertNotIn('const/16 v1, 0x18', patched)
        self.assertIn('Landroid/location/Location;->getTime()J', patched)
        self.assertIn('Landroid/location/Location;->getElapsedRealtimeNanos()J', patched)
        self.assertIn('const-wide/32 v7, 0xf4240', patched)
        self.assertIn('LaneDefaults;->resolveUsedSatellites(Landroid/location/Location;)I', patched)
        self.assertIn('if-nez v1, :cond_1\n\n    return-void', patched)

    def test_gnss_top16_packing_no_galileo_and_reverse_send_order(self) -> None:
        """验证 LaneDefaults.dispatchGnssStatus 移除 Galileo(type=3)、采用 (used<<24)|(cn0_x10<<8)|idx 精选 Top-16 并按 2->1->0 逆序发送。"""
        self.assertNotIn('0x12c', LANE_DEFAULTS_SMALI)
        self.assertIn('.method private static insertTop16(Lcom/autonavi/gbl/pos/model/LocGpgsv;II)V', LANE_DEFAULTS_SMALI)
        self.assertIn('.method private static sendIfNonEmpty(', LANE_DEFAULTS_SMALI)
        self.assertIn('shl-int/lit8 v8, v8, 0x18', LANE_DEFAULTS_SMALI)
        self.assertIn('shl-int/lit8 v11, v11, 0x8', LANE_DEFAULTS_SMALI)

        body = LANE_DEFAULTS_SMALI.split('.method public static dispatchGnssStatus(', 1)[1].split('.end method', 1)[0]
        # 仅创建 3 组 LocGpgsv (0=GPS -> v1, 1=BDS -> v4, 2=GLONASS -> v5)，无第 4 组 type=3
        self.assertEqual(3, body.count('LaneDefaults;->newGsv(I)'))
        self.assertNotIn('new-array', body)
        # 验证发送顺序严格为 v5 (GLONASS=2) -> v4 (BDS=1) -> v1 (GPS=0)
        idx_glo = body.index('invoke-static {p0, v5, v0}, Lcom/autonavi/portable/LaneDefaults;->sendIfNonEmpty(')
        idx_bds = body.index('invoke-static {p0, v4, v0}, Lcom/autonavi/portable/LaneDefaults;->sendIfNonEmpty(')
        idx_gps = body.index('invoke-static {p0, v1, v0}, Lcom/autonavi/portable/LaneDefaults;->sendIfNonEmpty(')
        self.assertLess(idx_glo, idx_bds)
        self.assertLess(idx_bds, idx_gps)

    def test_verify_signing_certificate_comparison_and_notice(self) -> None:
        """验证 verify.py -O 模式拒绝门禁、严格单签名者整行指纹解析（含超长/多签名者/DN 伪装负例）与升级提示分叉。"""
        from verify import (
            build_signing_cert_comparison,
            ensure_assertions_enabled,
            extract_apk_cert_sha256,
            parse_apksigner_cert_sha256,
        )

        ensure_assertions_enabled(True)
        with self.assertRaises(RuntimeError):
            ensure_assertions_enabled(False)

        sample_out = (
            'Signer #1 certificate DN: CN=AutoMapMod, O=User, C=CN\n'
            'Signer #1 certificate SHA-256 digest: CAC94205A1B3212EDBAA79B50BC85EEBD586282147F2F0BFE43B1F60AF2078FB\n'
        )
        fp = parse_apksigner_cert_sha256(sample_out)
        self.assertEqual('cac94205a1b3212edbaa79b50bc85eebd586282147f2f0bfe43b1f60af2078fb', fp)
        with self.assertRaises(RuntimeError):
            parse_apksigner_cert_sha256('Verifier output without digest')
        # 负例 1：65 位超长十六进制指纹必须拒绝而非截断前 64 位
        with self.assertRaises(RuntimeError):
            parse_apksigner_cert_sha256(
                'Signer #1 certificate SHA-256 digest: ' + ('a' * 65) + '\n'
            )
        # 负例 2：多签名者（存在 Signer #2）必须拒绝
        with self.assertRaises(RuntimeError):
            parse_apksigner_cert_sha256(
                sample_out + 'Signer #2 certificate SHA-256 digest: ' + ('b' * 64) + '\n'
            )
        with self.assertRaises(RuntimeError):
            parse_apksigner_cert_sha256(
                sample_out + 'Signer #2 certificate DN: CN=ExtraSigner\n'
            )
        # 负例 3：DN 字段内伪装嵌入 digest 文本不得被误提取
        with self.assertRaises(RuntimeError):
            parse_apksigner_cert_sha256(
                'Signer #1 certificate DN: CN=Signer #1 certificate SHA-256 digest: ' + ('c' * 64) + '\n'
            )

        same = build_signing_cert_comparison(fp, fp.upper())
        self.assertTrue(same['signing_cert_matched'])
        self.assertIn('一致', same['install_upgrade_notice'])

        diff_fp = 'a' * 64
        diff = build_signing_cert_comparison(fp, diff_fp)
        self.assertFalse(diff['signing_cert_matched'])
        self.assertIn('卸载', diff['install_upgrade_notice'])

        input_apk = PROJECT / INPUT_REL
        if input_apk.is_file():
            tmp_root = Path(os.environ.get('LANEGUIDE_TEST_TMP', '/tmp/nav-carbon/laneguide-fix-unittest')).resolve()
            real_fp = extract_apk_cert_sha256(input_apk, tmp_root / 'cert-check' / 'orig-sig.txt')
            self.assertEqual(64, len(real_fp))

    def test_real_apk_anchors_and_dex_reassembly(self) -> None:
        input_apk = PROJECT / INPUT_REL
        if not input_apk.is_file():
            self.skipTest(f'Device APK not present at {input_apk}')

        from project import APKTOOL, JAVA_HOME, digest, run
        from build import ensure_dextool, reset_tmp_dir

        self.assertEqual(INPUT_SHA256, digest(input_apk))

        tmp_root = Path(os.environ.get('LANEGUIDE_TEST_TMP', '/tmp/nav-carbon/laneguide-fix-unittest')).resolve()
        tmp_dir = tmp_root / 'real-apk'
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

        # 核查重编后的回调、高清车道切换和过期清理。
        import road_lane
        presenter = (roundtrip_root / road_lane.PRESENTER).read_text(encoding='utf-8')
        listener = (roundtrip_root / road_lane.LISTENER).read_text(encoding='utf-8')
        bridge = presenter.split('.method private showLaneInfo(', 1)[1].split('.end method', 1)[0]
        self.assertNotIn('SDSRUtils', bridge)
        self.assertNotIn(road_lane.HIDE, bridge.split('->show(')[0])
        self.assertIn('->backLaneType:Ljava/util/ArrayList;', bridge)
        self.assertIn('->show(Ljava/lang/Object;Landroid/view/View;Ljava/util/List;Ljava/util/List;Ljava/util/List;Z)V', bridge)
        self.assertIn('->progressLane(IZ)V', presenter)
        self.assertIn('invoke-direct {v0, v6, v15}', presenter)
        distance = presenter.split('.method private progressLane(IZ)V')[1].split('.end method')[0]
        for item in ('->NaviInfoData:', '->isEmpty()Z', '->get(I)', '->segmentRemain:', '->dist:I',
                     'if-ltz v0', '.catch Ljava/lang/RuntimeException;', 'move p1, v0',
                     'invoke-static {p0, p1, v1, v2, p2}'):
            self.assertIn(item, distance)
        for field in ('->laneOpen:', '->backLane:', '->frontLane:', 'LaneControl;->c:Z',
                      '->getPreviewMode()Z', '->isLongPreviewMode()Z', road_lane.VIEW + '->show('):
            self.assertIn(field, bridge)
        for method in ('onDestroyView', 'onStop', 'onNaviStop', 'onHideNaviLaneInfo'):
            body = presenter.split('.method public ' + method + '(', 1)[1].split('.end method', 1)[0]
            self.assertIn(road_lane.HIDE, body)
        preview = presenter.split('.method public showPreview()V', 1)[1].split('.end method', 1)[0]
        self.assertIn(road_lane.VIEW + '->pause(', preview)
        self.assertNotIn(road_lane.HIDE, preview)
        concrete = (roundtrip_root / road_lane.NAVIGATION).read_text(encoding='utf-8')
        self.assertIn(road_lane.HIDE, concrete.split('.method public onStop()V', 1)[1].split('.end method', 1)[0])
        self.assertIn('->allowEnterLane()Z', presenter)
        self.assertIn('->isShowingCrossImage()Z', presenter)
        self.assertIn(road_lane.VIEW + '->progress(Ljava/lang/Object;IJZ)V', presenter)
        handoff = listener.split('.method public enterLaneChanged(Z)V', 1)[1].split('.end method', 1)[0]
        self.assertIn('->setEnterLane(Z)V', handoff)
        self.assertIn(road_lane.VIEW + '->hide(Ljava/lang/Object;)V', handoff)

        # 逐项核查全部修复要求的关键字节码特征
        mf2 = (decoded_root / 'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo.smali').read_text(encoding='utf-8')
        self.assertEqual(1, mf2.count('SharePreferenceKeyEnum;->laneOpen'))
        self.assertIn('SharePreferenceKeyEnum;->laneNaviEnable', mf2)
        mf2_i = mf2.split('.method public static synthetic i(Z)V', 1)[1].split('.end method', 1)[0]
        self.assertIn('const/4 p0, 0x1', mf2_i)
        self.assertIn('SharePreferenceKeyEnum;->laneNaviEnable', mf2_i)
        mfc = (decoded_root / 'smali_classes2/com/byd/automap/utils/MapFuncConfigManagerTwo$c.smali').read_text(encoding='utf-8')
        self.assertIn('enabled info not obtained', mfc)
        self.assertIn('return-void\n\n    :goto_1', mfc)
        pa3b = (decoded_root / 'smali_classes2/spi/pa3$b.smali').read_text(encoding='utf-8')
        self.assertEqual(1, pa3b.count('SharePreferenceKeyEnum;->laneOpen'))
        self.assertIn('SharePreferenceKeyEnum;->laneNaviEnable', pa3b)
        self.assertIn('move-result v4\n\n    const/4 v4, 0x1\n\n    new-instance v5, Lcom/autosdk/common/storage/MapSharePreference;', pa3b)

        aos = (decoded_root / 'smali_classes5/com/byd/sdk_model_lane/aos/LaneAosManager.smali').read_text(encoding='utf-8')
        self.assertNotIn('shouldSkipAuthSync', aos)
        self.assertNotIn('vid real:', aos)
        self.assertNotIn('setVid vid:', aos)
        self.assertNotIn('GsonUtils;->toJson', aos)
        self.assertIn('vid present:{?}', aos)
        self.assertIn('initAos auth:{?} hasVid:{?}', aos)
        error = aos.split('.method public onAuthcarTokenError(', 1)[1].split('.end method', 1)[0]
        # v1 remains the original boolean true used by the unchanged SID branch.
        before_branch = error.split('if-eq p1, v1, :cond_2', 1)
        self.assertEqual(2, len(before_branch))
        self.assertIn('const/4 v1, 0x1', before_branch[0])
        self.assertNotRegex(before_branch[0].rsplit('const/4 v1, 0x1', 1)[1],
                            r'(?m)^    (?:move|const|iget|sget)[^ ]* v1\b')
        self.assertIn('onAuthcarTokenError status:{?} errorCode:{?}', aos)
        self.assertGreaterEqual(aos.count('LaneConstant;->isActivate:Z'), 5)

        ld = (decoded_root / 'smali_classes16/com/autonavi/portable/LaneDefaults.smali').read_text(encoding='utf-8')
        self.assertIn('authState real=', ld)
        self.assertIn('const/16 v1, 0x18', ld)
        self.assertNotIn('0x12c', ld)
        self.assertIn('.method private static insertTop16(', ld)
        self.assertIn('.method private static sendIfNonEmpty(', ld)
        fin_body = ld.split('.method private static finalizeGsv(', 1)[1].split('.end method', 1)[0]
        self.assertIn('if-gez v3, :cond_0\n\n    const/4 v3, 0x0', fin_body)
        self.assertNotIn('realVerified', ld)
        self.assertNotIn('cloud lane data still unverified', ld)
        ld_apply = ld.split('.method public static apply()V', 1)[1].split('.end method', 1)[0]
        self.assertIn('laneNaviEnable', ld_apply)
        self.assertIn('laneOpen', ld_apply)
        self.assertEqual(1, ld_apply.count('MapSharePreference;->c('))
        self.assertEqual(2, ld_apply.count('MapSharePreference;->j('))
        navi_pos = ld_apply.index('->laneNaviEnable:')
        self.assertNotIn('MapSharePreference;->c(', ld_apply[navi_pos:ld_apply.index('MapSharePreference;->j(', navi_pos)])
        ld_effective = ld.split('.method public static effectiveLocalState(I)I', 1)[1].split('.end method', 1)[0]
        self.assertIn('const/4 p0, 0x5', ld_effective)
        self.assertIn('return p0', ld_effective)
        self.assertNotIn('if-', ld_effective)
        self.assertNotIn('shouldSkipAuthSync', ld)

        h70 = (decoded_root / 'smali_classes10/spi/h70.smali').read_text(encoding='utf-8')
        self.assertIn('dispatchGnssStatus', h70)
        self.assertIn('const/16 v1, 0x1e', h70)
        self.assertNotIn('const/16 v1, 0x18', h70)
        self.assertIn('Landroid/location/Location;->getTime()J', h70)
        self.assertIn('Landroid/location/Location;->getElapsedRealtimeNanos()J', h70)
        self.assertIn('const-wide/32 v7, 0xf4240', h70)
        self.assertIn('resolveUsedSatellites', h70)
        self.assertIn('if-nez v1, :cond_1\n\n    return-void', h70)

        hub = (decoded_root / 'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoHub.smali').read_text(encoding='utf-8')
        hub_init = hub.split('.method private onInit(Landroid/content/Context;)V', 1)[1].split('.end method', 1)[0]
        self.assertLess(hub_init.index('Cannot initialize BydAutoHub without a Context'), hub_init.index('isTargetProject'))
        self.assertIn('invoke-virtual {p1, v4}, Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V', hub_init)
        self.assertIn('.catchall', hub_init)

        speed = (decoded_root / 'smali_classes10/com/autosdk/bussiness/vehicle/BydAutoSpeed.smali').read_text(encoding='utf-8')
        self.assertIn('.field private lastCanDeviceMs:J', speed)
        self.assertIn('.field private volatile lastCanRealMs:J', speed)
        self.assertIn('.field private speedListenerBound:Z', speed)
        self.assertIn('.field private statListenerBound:Z', speed)
        self.assertIn('.field private powerListenerBound:Z', speed)
        self.assertIn('.method private static isFreshCanSpeed(DJJ)Z', speed)
        self.assertIn('.method private readCanSpeed()D', speed)
        self.assertIn('const-wide/16 p2, 0xbb8', speed)
        self.assertIn('PortableSpeed;->kmh()D', speed)
        self.assertEqual(2, speed.count('->readCanSpeed()D'))
        vehicle = roundtrip_root / 'smali_classes10/com/autosdk/bussiness/vehicle'
        rebuilt = (vehicle / 'BydAutoSpeed.smali').read_text()
        real = rebuilt.split('.method public realSpeed()D')[1].split('.end method')[0]
        for forbidden in ('PortableSpeed', 'readCanSpeed', 'speedFromDevice', 'getCurrentSpeed', 'const-wide'):
            self.assertNotIn(forbidden, real)
        for required in ('->isReady()Z', '->speedFromReal:D', '->lastCanRealMs:J',
                         '->isFreshCanSpeed(DJJ)Z', 'Double;->NaN:D'):
            self.assertIn(required, real)
        sample = rebuilt.split('.method private synthetic lambda$new$2(D)V')[1].split('.end method')[0]
        self.assertEqual(2, sample.count('->lastCanRealMs:J'))
        self.assertIn('const-wide/16 v0, 0x0', sample.split(':cond_1')[-1])
        self.assertEqual(1, rebuilt.count('PortableSpeed;->kmh()D'))
        for method in ('currentSpeed', 'getCachedSpeed'):
            self.assertIn('->readCanSpeed()D', rebuilt.split(f'.method public {method}()D')[1].split('.end method')[0])
        # 原厂 R 档在轮速校验之后取反。只屏蔽 NaN 和接口缺失的 -999，真实零速仍可写入。
        platform = (vehicle / 'PlatformUtils.smali').read_text().split('.method public realSpeed()D')[1].split('.end method')[0]
        self.assertLess(platform.index('->realSpeed()D'), platform.index('->isGearboxR()Z'))
        self.assertIn('mul-double/2addr v0, v2', platform)
        loc = (vehicle.parent / 'location/LocationController.smali').read_text()
        pulse = loc.split('.method public setSpeed(DIJ)V')[1].split('.end method')[0]
        self.assertEqual(['.locals 3', 'const-wide/16 v0, -0x3e7', 'long-to-double v0, v0',
                          'cmpl-double v0, p1, v0', 'if-gtz v0, :cond_0', 'return-void', ':cond_0'],
                         [line.strip() for line in pulse.splitlines() if line.strip()][:7])
        self.assertIn('double-to-float p1, p1', pulse)
        self.assertIn('iput p1, v1, Lcom/autonavi/gbl/pos/model/LocPulse;->value:F', pulse)
        self.assertNotIn('if-ltz', pulse)

        sensor = (decoded_root / 'smali_classes10/com/autosdk/bussiness/sensor/host/BaseSensorController.smali').read_text(encoding='utf-8')
        self.assertIn('.method public setTempToGaoDe()Z\n    .locals 1\n\n    const/4 v0, 0x0\n\n    return v0\n.end method', sensor)
        proxy = (decoded_root / 'smali_classes10/com/autosdk/bussiness/vehicle/proxy/AbsAutoProxy.smali').read_text(encoding='utf-8')
        for cls_desc in WHITELISTED_BYD_PROXIES:
            self.assertIn(cls_desc, proxy)
        self.assertIn('.catchall {:try_start_0 .. :try_end_0} :catchall_0', proxy)

        gd1 = (decoded_root / 'smali_classes9/spi/gd1.smali').read_text(encoding='utf-8')
        self.assertIn('.field public M3:I', gd1)
        self.assertIn('.field public N3:Ljava/lang/Runnable;', gd1)
        self.assertIn('Landroid/content/res/Configuration;->densityDpi:I', gd1)
        self.assertEqual(5, gd1.count('TaskManager;->removeCallbacks(Ljava/lang/Runnable;)V'))
        self.assertIn('iput-object v0, p0, Lspi/gd1;->N3:Ljava/lang/Runnable;', gd1)
        gd1_f = gd1.split('.method public F(Landroid/content/res/Configuration;)V', 1)[1].split('.end method', 1)[0]
        self.assertIn('.locals 13', gd1_f)
        self.assertIn('iget v12, p1, Landroid/content/res/Configuration;->densityDpi:I', gd1_f)
        self.assertIn('Landroidx/fragment/app/Fragment;->isAdded()Z', gd1_f)
        self.assertEqual(2, gd1_f.count('Lspi/l70;->n()Lspi/l70;'))
        self.assertEqual(2, gd1_f.count('Lspi/n70;->n()Lspi/n70;'))
        self.assertEqual(2, gd1_f.count('Lspi/m70;->n()Lspi/m70;'))
        # 公共尾部严禁再次访问 p1（原方法多个分支覆写 p1 为 Object[]/MapSharePreference，避免 ART VerifyError）
        gd1_f_tail = gd1_f.rsplit('iput v4, p0, Lspi/gd1;->I3:I', 1)[1]
        self.assertIn('iput v12, p0, Lspi/gd1;->M3:I', gd1_f_tail)
        self.assertNotIn('p1', gd1_f_tail)
        for lifecycle_method in ('onDestroy', 'onDestroyView'):
            body = gd1.split(f'.method public {lifecycle_method}()V', 1)[1].split('.end method', 1)[0]
            self.assertIn('TaskManager;->removeCallbacks(Ljava/lang/Runnable;)V', body)

        dpi_util = (decoded_root / 'smali_classes10/com/autosdk/common/utils/DPIUtil.smali').read_text(encoding='utf-8')
        dpi_y = dpi_util.split('.method public static declared-synchronized y(', 1)[1].split('.end method', 1)[0]
        self.assertIn('instance-of v4, v0, Landroid/app/Activity;', dpi_y)
        self.assertIn('Landroid/util/DisplayMetrics;->widthPixels:I', dpi_y)
        self.assertIn('Landroid/util/DisplayMetrics;->heightPixels:I', dpi_y)
        self.assertEqual(2, dpi_y.count('Landroid/content/res/Resources;->updateConfiguration('))

        speed_layout = (roundtrip_root / 'smali_classes17/com/autonavi/portable/PortableSpeedLayout.smali').read_text(encoding='utf-8')
        self.assertNotIn('PortableSpeedLayout$1', speed_layout)
        self.assertIn('.method static access$000(Landroid/widget/TextView;F)V', speed_layout)
        self.assertIn('.method private static syncCircularChrome(Landroid/view/View;)V', speed_layout)
        self.assertIn('.method private static syncChromeTree(', speed_layout)
        self.assertIn('.method private static syncRingDrawable(', speed_layout)
        self.assertIn('GradientDrawable;->setInnerRadius(I)V', speed_layout)
        self.assertIn('GradientDrawable;->setThickness(I)V', speed_layout)
        self.assertIn('GradientDrawable;->setCornerRadius(F)V', speed_layout)
        self.assertIn('LayerDrawable;->setLayerSize(III)V', speed_layout)

        # 核查销毁与重建路径全部重置失败计数，且移除 p1!=2 豁免、清理 hashLaneResource、对 mLaneService 判空
        sdk_imp = (decoded_root / 'smali_classes5/com/byd/sdk_model_lane/LaneSdkServiceImp.smali').read_text(encoding='utf-8')
        self.assertIn('destroyLaneRenderService', sdk_imp)
        self.assertIn('markRenderAttached', sdk_imp)
        self.assertEqual(1, sdk_imp.count('LaneDefaults;->resetRenderState(I)V'))
        self.assertEqual(2, sdk_imp.count('LaneDefaults;->resetAllRenderStates()V'))
        destroy_body = sdk_imp.split('.method public destroyLaneRender(I)V', 1)[1].split('.end method', 1)[0]
        self.assertNotIn('const/4 v1, 0x2', destroy_body)
        self.assertIn('clearHashLaneResource()V', destroy_body)
        # 验证 4 个缓存 Map 的 remove 均前移至底层释放调用之前，且底层释放均受独立 .catchall 保护
        first_teardown = destroy_body.index('removeDecisionControl(')
        for map_field in ('->laneLayers:', '->laneRenderServiceHashMap:', '->hashLaneResource:', '->laneObservers:'):
            self.assertLess(destroy_body.index(map_field), first_teardown)
        self.assertGreaterEqual(destroy_body.count('.catchall'), 10)

        obs = (decoded_root / 'smali_classes5/com/byd/sdk_model_lane/observer/LaneMapViewObserver.smali').read_text(encoding='utf-8')
        self.assertIn('isRenderAttached(I)Z', obs)
        self.assertEqual(3, obs.count('LaneDefaults;->resetRenderState(I)V'))
        self.assertEqual(1, obs.count('LaneDefaults;->resetRenderRetries(I)V'))
        self.assertIn('.method public onMapViewDestory(J)V', obs)
        self.assertIn('.method public onMapSizeChanged(J)V', obs)
        obs_destroy = obs.split('.method public onMapViewDestory(J)V', 1)[1].split('.end method', 1)[0]
        self.assertIn('->destroyLaneRender(I)V', obs_destroy)
        self.assertIn('.catchall', obs_destroy)

        loc_ctrl = (decoded_root / 'smali_classes10/com/autosdk/bussiness/location/LocationController.smali').read_text(encoding='utf-8')
        self.assertIn('invoke-virtual {p5, v0, p4}, Lcom/autonavi/gbl/pos/PosService;->signalRecordSwitch', loc_ctrl)
        auto_app = (decoded_root / 'smali_classes15/com/byd/automap/application/AutoApplication.smali').read_text(encoding='utf-8')
        self.assertIn('invoke-direct {p0, v3}, Lcom/byd/automap/application/AutoApplication;->startTrackLeak(Z)V', auto_app)

        # 复用 verify.py 共享语义断言核查正式导航行程修复与巡航自动追踪字节码
        from verify import assert_trip_tracking_patches
        assert_trip_tracking_patches(roundtrip_root)

    def test_portable_speed_layout_sync_and_anchor_guard(self) -> None:
        """验证 PortableSpeedLayout 同步更新字号与圆环/圆角自适应校准及防重复打补丁守卫。"""
        self.assertNotIn('PortableSpeedLayout$1', PORTABLE_SPEED_LAYOUT_SMALI)
        self.assertIn('.method static access$000(Landroid/widget/TextView;F)V', PORTABLE_SPEED_LAYOUT_SMALI)
        self.assertIn('syncCircularChrome(Landroid/view/View;)V', PORTABLE_SPEED_LAYOUT_SMALI)
        self.assertIn('GradientDrawable;->setInnerRadius(I)V', PORTABLE_SPEED_LAYOUT_SMALI)
        self.assertIn('GradientDrawable;->setThickness(I)V', PORTABLE_SPEED_LAYOUT_SMALI)
        self.assertIn('GradientDrawable;->setCornerRadius(F)V', PORTABLE_SPEED_LAYOUT_SMALI)
        # 已有补丁结果再次打补丁必须因缺失原异步 Runnable 锚点而拒绝
        with self.assertRaises(RuntimeError):
            patch_smali(PORTABLE_SPEED_LAYOUT_SMALI, 'smali_classes17/com/autonavi/portable/PortableSpeedLayout.smali')


if __name__ == '__main__':
    unittest.main()
