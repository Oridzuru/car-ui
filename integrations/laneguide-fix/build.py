"""基于哈希锁定的车机原包构建离线精修版 APK（工作目录完全隔离于 /tmp，不污染项目 build/）。"""
from __future__ import annotations

import hashlib
import json
import os
import shutil
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parents[1]
sys.path.insert(0, str(PROJECT / 'scripts'))
sys.path.insert(0, str(HERE))

from project import APKTOOL, BT, JAVA_HOME, digest, run, signing  # noqa: E402
from road_lane import ROAD_DEX, compile_road_lane  # noqa: E402
from patch import (  # noqa: E402
    ANDROID_NS,
    EXPECTED_CHANGED_SMALI,
    INPUT_REL,
    INPUT_SHA256,
    OUTPUT_REL,
    PACKAGE,
    TARGET_DEX_TO_DIR,
    patch_manifest_tree,
    patch_smali,
)

# 使用 /tmp 下的独立临时目录构建，严禁写入项目 build/ 以避免并行构建冲突
TMP_ROOT = Path(os.environ.get('LANEGUIDE_FIX_TMP', '/tmp/nav-carbon/laneguide-fix-build')).resolve()

DEX_TOOL_JAVA = """import brut.androlib.smali.SmaliBuilder;
import brut.androlib.smali.SmaliDecoder;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.writer.builder.DexBuilder;
import com.android.tools.smali.dexlib2.writer.io.FileDataStore;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class DexTool {
    public static void main(String[] args) throws Exception {
        String cmd = args[0];
        if ("decode".equals(cmd)) {
            File apkOrZip = new File(args[1]);
            String entryName = args[2];
            File outDir = new File(args[3]);
            SmaliDecoder decoder = new SmaliDecoder(apkOrZip, false);
            DexBackedDexFile dexFile =
                    (DexBackedDexFile) decoder.mDexContainer.getEntries().get(entryName);
            if (dexFile == null) {
                throw new IllegalArgumentException("Missing dex entry: " + entryName);
            }
            decoder.decodeFile(dexFile, outDir);
        } else if ("build".equals(cmd)) {
            int api = Integer.parseInt(args[1]);
            Path smaliDir = new File(args[2]).toPath();
            File outDex = new File(args[3]);
            int effApi = Math.min(api, 29);
            SmaliBuilder builder = new SmaliBuilder(effApi);
            DexBuilder dexBuilder = new DexBuilder(new Opcodes(effApi));
            List<Path> files;
            try (Stream<Path> s = Files.walk(smaliDir)) {
                files = s.filter(p -> p.toString().endsWith(".smali"))
                        .sorted()
                        .collect(Collectors.toList());
            }
            for (Path f : files) {
                if (!builder.buildFile(f.toFile(), dexBuilder)) {
                    throw new RuntimeException("Smali assemble failed: " + f);
                }
            }
            if (outDex.exists()) {
                outDex.delete();
            }
            dexBuilder.writeTo(new FileDataStore(outDex));
        } else {
            throw new IllegalArgumentException("Unknown command: " + cmd);
        }
    }
}
"""


def sha256_bytes(data: bytes) -> str:
    """计算字节流 SHA-256 摘要。"""
    return hashlib.sha256(data).hexdigest()


def reset_tmp_dir(path: Path) -> None:
    """安全重建 /tmp 下的临时子目录。"""
    resolved = path.resolve()
    if not str(resolved).startswith('/tmp/') and not str(resolved).startswith('/private/tmp/'):
        raise ValueError(f'Refusing to reset non-/tmp directory: {resolved}')
    if resolved.exists():
        shutil.rmtree(resolved)
    resolved.mkdir(parents=True, exist_ok=True)


def ensure_dextool(tool_dir: Path) -> Path:
    """在隔离临时目录内编译基于 apktool_3.0.3.jar 的单 DEX 编解码辅助器。"""
    cls_dir = tool_dir / 'classes'
    if (cls_dir / 'DexTool.class').is_file():
        return cls_dir
    cls_dir.mkdir(parents=True, exist_ok=True)
    src_file = tool_dir / 'DexTool.java'
    src_file.write_text(DEX_TOOL_JAVA, encoding='utf-8')
    run([
        JAVA_HOME / 'bin/javac',
        '-source', '8',
        '-target', '8',
        '-Xlint:-options',
        '-encoding', 'UTF-8',
        '-cp', APKTOOL,
        '-d', cls_dir,
        src_file,
    ])
    return cls_dir


def compile_patched_manifest(input_apk: Path, work_dir: Path) -> tuple[bytes, dict]:
    """仅解码 Manifest 与资源壳（跳过 17 个 DEX 与 500MB assets），修补并编译二进制 AndroidManifest.xml。"""
    manifest_dir = work_dir / 'manifest_apktool'
    reset_tmp_dir(manifest_dir)
    run([
        JAVA_HOME / 'bin/java',
        '-jar', APKTOOL,
        'd', '-f', '-s', '--no-assets',
        input_apk,
        '-o', manifest_dir,
    ])
    # 移除未反汇编的原始 classes*.dex 与 lib/，让 apktool b 仅极速链接编译 AndroidManifest.xml
    for dex_file in manifest_dir.glob('classes*.dex'):
        dex_file.unlink()
    lib_dir = manifest_dir / 'lib'
    if lib_dir.exists():
        shutil.rmtree(lib_dir)

    manifest_xml = manifest_dir / 'AndroidManifest.xml'
    ET.register_namespace('android', ANDROID_NS[1:-1])
    tree = ET.parse(manifest_xml)
    manifest_stats = patch_manifest_tree(tree.getroot())
    if tree.getroot().find('application').get(ANDROID_NS + 'extractNativeLibs') != 'true':
        raise RuntimeError('原生库压缩要求安装时解压到 nativeLibraryDir')
    tree.write(manifest_xml, encoding='utf-8', xml_declaration=True)

    manifest_only_apk = work_dir / 'manifest-compiled.apk'
    if manifest_only_apk.exists():
        manifest_only_apk.unlink()
    run([
        JAVA_HOME / 'bin/java',
        '-jar', APKTOOL,
        'b', '-f',
        manifest_dir,
        '-o', manifest_only_apk,
    ])
    with zipfile.ZipFile(manifest_only_apk) as zf:
        return zf.read('AndroidManifest.xml'), manifest_stats


def is_arm64_library(name: str) -> bool:
    return name.startswith('lib/arm64-v8a/') and name.count('/') == 2 and name.endswith('.so')


def repack(input_apk: Path, unsigned_apk: Path, replacements: dict[str, bytes], road: bytes) -> int:
    """保留原包资源与元数据，仅替换受控条目并重压缩安装时解出的库。"""
    preserved_count = 0
    with zipfile.ZipFile(input_apk, 'r') as src_zf, zipfile.ZipFile(unsigned_apk, 'w') as dst_zf:
        if ROAD_DEX in src_zf.namelist():
            raise RuntimeError(f'Input already contains {ROAD_DEX}')
        dst_zf.writestr(zipfile.ZipInfo(ROAD_DEX), road, compress_type=zipfile.ZIP_DEFLATED)
        for info in src_zf.infolist():
            name = info.filename
            if name.startswith('META-INF/') and (
                name.endswith(('.RSA', '.DSA', '.EC', '.SF')) or name == 'META-INF/MANIFEST.MF'
            ):
                continue
            zi = zipfile.ZipInfo(filename=name, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            zi.create_system = info.create_system
            if name in replacements:
                zi.compress_type = zipfile.ZIP_DEFLATED
                dst_zf.writestr(zi, replacements[name])
            else:
                data = src_zf.read(info)
                if is_arm64_library(name):
                    dst_zf.writestr(zi, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=6)
                else:
                    dst_zf.writestr(zi, data)
                preserved_count += 1
    return preserved_count


def build(output_path: Path | None = None) -> Path:
    """执行端到端确定性修补、ZIP 无损重封装、4 字节对齐与本地签名。"""
    input_apk = (PROJECT / INPUT_REL).resolve()
    if not input_apk.is_file():
        raise RuntimeError(f'Missing input APK: {input_apk}')
    actual_sha = digest(input_apk)
    if actual_sha != INPUT_SHA256:
        raise RuntimeError(f'Input APK SHA-256 mismatch: expected {INPUT_SHA256}, got {actual_sha}')

    target_apk = Path(output_path).resolve() if output_path else (PROJECT / OUTPUT_REL).resolve()
    out_dir = target_apk.parent
    out_dir.mkdir(parents=True, exist_ok=True)

    key, password, alias = signing()
    reset_tmp_dir(TMP_ROOT)
    cert_file = TMP_ROOT / 'signing-cert.der'
    run([
        JAVA_HOME / 'bin/keytool',
        '-exportcert',
        '-keystore', key,
        '-alias', alias,
        '-storepass:file', password,
        '-file', cert_file,
    ])
    cert_sha256 = sha256_bytes(cert_file.read_bytes())

    dextool_cp = f'{ensure_dextool(TMP_ROOT / "dextool")}:{APKTOOL}'

    # 1. 编译修补后的二进制 AndroidManifest.xml
    compiled_manifest, manifest_stats = compile_patched_manifest(input_apk, TMP_ROOT)

    # 2. 仅对包含目标类的 DEX 进行反汇编、精确打补丁与重编译，其余 DEX 原字节保留
    smali_work = TMP_ROOT / 'smali_work'
    dex_out_dir = TMP_ROOT / 'rebuilt_dex'
    smali_work.mkdir(parents=True, exist_ok=True)
    dex_out_dir.mkdir(parents=True, exist_ok=True)

    replacements: dict[str, bytes] = {'AndroidManifest.xml': compiled_manifest}
    changed_smali: list[str] = []
    dex_records: list[dict] = []

    for dex_name, dir_name in sorted(TARGET_DEX_TO_DIR.items()):
        sub_dir = smali_work / dir_name
        sub_dir.mkdir(parents=True, exist_ok=True)
        run([
            JAVA_HOME / 'bin/java',
            '-cp', dextool_cp,
            'DexTool', 'decode',
            input_apk, dex_name, sub_dir,
        ])
        dex_changed = []
        for smali_path in sorted(sub_dir.rglob('*.smali')):
            rel = smali_path.relative_to(smali_work).as_posix()
            before = smali_path.read_text(encoding='utf-8')
            after = patch_smali(before, rel)
            if after != before:
                smali_path.write_text(after, encoding='utf-8')
                changed_smali.append(rel)
                dex_changed.append(rel)
        if not dex_changed:
            raise RuntimeError(f'Expected smali changes in {dex_name}, but none matched')

        rebuilt_dex = dex_out_dir / dex_name
        run([
            JAVA_HOME / 'bin/java',
            '-cp', dextool_cp,
            'DexTool', 'build',
            '24', sub_dir, rebuilt_dex,
        ])
        dex_bytes = rebuilt_dex.read_bytes()
        replacements[dex_name] = dex_bytes
        dex_records.append({
            'dex': dex_name,
            'sha256': sha256_bytes(dex_bytes),
            'changed_smali': dex_changed,
        })

    if tuple(sorted(changed_smali)) != EXPECTED_CHANGED_SMALI:
        raise RuntimeError(
            f'Changed smali set mismatch:\n  actual={sorted(changed_smali)}\n  expected={list(EXPECTED_CHANGED_SMALI)}'
        )

    # 3. 仅重压缩 ARM64 原生库，保留资源的压缩方式。
    road = compile_road_lane(TMP_ROOT / 'road_lane')
    unsigned_apk = TMP_ROOT / 'laneguide-fixed-unsigned.apk'
    preserved_count = repack(input_apk, unsigned_apk, replacements, road)

    # 4. 对齐所有未压缩条目并签名。
    aligned_apk = TMP_ROOT / 'laneguide-fixed-aligned.apk'
    run([BT / 'zipalign', '-f', '-p', '4', unsigned_apk, aligned_apk])
    if target_apk.exists():
        target_apk.unlink()
    run([
        BT / 'apksigner', 'sign',
        '--ks', key,
        '--ks-key-alias', alias,
        '--ks-pass', f'file:{password}',
        '--v1-signing-enabled', 'true',
        '--v2-signing-enabled', 'true',
        '--v3-signing-enabled', 'false',
        '--out', target_apk,
        aligned_apk,
    ])

    final_sha = digest(target_apk)
    record = {
        'input_apk': INPUT_REL,
        'input_sha256': INPUT_SHA256,
        'package': PACKAGE,
        'output_apk': str(target_apk.relative_to(PROJECT)) if target_apk.is_relative_to(PROJECT) else str(target_apk),
        'apk_sha256': final_sha,
        'signing_cert_sha256': cert_sha256,
        'manifest_changes': manifest_stats,
        'modified_dex': dex_records,
        'added_dex': {'dex': ROAD_DEX, 'sha256': sha256_bytes(road)},
        'changed_smali': sorted(changed_smali),
        'preserved_entries_count': preserved_count,
    }
    (out_dir / 'build-record.json').write_text(
        json.dumps(record, ensure_ascii=False, indent=2) + '\n',
        encoding='utf-8',
    )
    print('Built:', target_apk, 'SHA256:', final_sha, 'changed_smali:', len(changed_smali))
    return target_apk


if __name__ == '__main__':
    out_arg = Path(sys.argv[1]) if len(sys.argv) > 1 else None
    build(out_arg)
