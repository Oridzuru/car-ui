"""比亚迪 DiLink 3.0 车机车道导航（com.autonavi.laneguide）1 分钟无损只读诊断脚本。

设计红线：
1. 100% 只读无损：仅允许执行白名单内的只读 adb 查询命令，严禁卸载、安装、清数据、改权限或写车机。
2. 严格脱敏：绝不输出完整 VIN、VID、DIU、手机号、Token、账号或服务端原始响应明文，仅提取布尔存在性、
   状态码、错误码、权限与传感器统计。
3. 支持真机限时只读采样（--serial / --seconds）与离线日志解析（--log-file）。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import shutil
import subprocess
import sys
import time
from collections import Counter
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Any, Iterable, Sequence

DEFAULT_PACKAGE = 'com.autonavi.laneguide'
DEFAULT_SDCARD_DIR = '/sdcard/BydAutoMap/'
DEFAULT_SECONDS = 20

# 仅允许查询的只读系统属性白名单
ALLOWED_GETPROPS = frozenset({
    'ro.build.version.release',
    'ro.build.version.sdk',
    'ro.board.platform',
    'apps.setting.product.outswver',
})

# 明确禁止出现的破坏性/写入类参数（双重兜底防误操作）
FORBIDDEN_ADB_TOKENS = frozenset({
    'uninstall', 'install', 'install-multiple', 'pm', 'settings',
    'rm', 'mv', 'cp', 'chmod', 'chown', 'mkdir', 'touch', 'am',
    'monkey', 'reboot', 'push', 'pull', 'root', 'remount', 'sideload',
    '-c', '--clear',
})

# 车机核心权限清单（比亚迪车身基础权限 + 定位/存储）
BYD_COMMON_PERMISSIONS = (
    'android.permission.BYDAUTO_SPEED_COMMON',
    'android.permission.BYDAUTO_GEARBOX_COMMON',
    'android.permission.BYDAUTO_BODYWORK_COMMON',
    'android.permission.BYDAUTO_INSTRUMENT_COMMON',
)
CORE_ANDROID_PERMISSIONS = (
    'android.permission.ACCESS_FINE_LOCATION',
    'android.permission.ACCESS_COARSE_LOCATION',
    'android.permission.READ_EXTERNAL_STORAGE',
    'android.permission.WRITE_EXTERNAL_STORAGE',
)
ALL_CHECKED_PERMISSIONS = BYD_COMMON_PERMISSIONS + CORE_ANDROID_PERMISSIONS

# 受控白名单常量（确保报告 JSON 绝不回显任意未受控字符串）
ALLOWED_PIDS = frozenset({'025006'})
ALLOWED_SIDS = frozenset({'lnds', 'lnds_License'})
ALLOWED_SDCARD_DIR_NAMES = frozenset({'data', 'lnds', 'ld', 'navi', 'offline', 'online', 'log', 'res', 'cache'})
LOGCAT_WHITELIST_FILTERS = (
    'LaneAosManager:V',
    'PortableLane:V',
    'PortableLaneRecovery:V',
    'BydAutoHub:V',
    'BydAutoSpeed:V',
    'PosServiceManager:V',
    'k82:V',
    'VelocityPulse:V',
    'BaseSensorController:V',
    'BydLaneObserverImp:V',
    '*:S',
)

# 日志白名单提取正则
RE_VID_PRESENT = re.compile(r'\bvid[\s_]+present\s*[:=]\s*(true|false)\b', re.IGNORECASE)
RE_VID_REAL = re.compile(r'\bvid\s+real\s*:\s*([^\s,;\}\]]*)', re.IGNORECASE)
RE_INIT_AOS_NEW = re.compile(r'\binitAos\s+auth:(true|false)\s+hasVid:(true|false)\b', re.IGNORECASE)
# 原厂 LaneAosManager.smali:416 实参错位: auth:{pid} setVid vid:{bool} pid:{realVid}
RE_INIT_AOS_OLD_SWAPPED = re.compile(
    r'\bauth:([A-Za-z0-9_-]+)\s+setVid\s+vid:(true|false)\s+pid:([^\s]*)',
    re.IGNORECASE,
)
# 兼容参数顺序正常的日志变体: auth:{bool} setVid vid:{vid} pid:{pid}
RE_INIT_AOS_OLD_NORMAL = re.compile(
    r'\bauth:(true|false)\s+setVid\s+vid:([^\s]*)\s+pid:([A-Za-z0-9_-]+)',
    re.IGNORECASE,
)
RE_AUTH_ERR_REDACTED = re.compile(r'\bonAuthcarTokenError\s+status:(-?\d+)\s+errorCode:(-?\d+)\b')
RE_AUTH_ERR_JSON = re.compile(r'\bonAuthcarTokenError\s*:\s*(\{.*\})')
RE_RECV_TOKEN = re.compile(
    r'\bonRecvAuthcarToken\s+status:(-?\d+)\b.*?\bsid:(lnds(?:_License)?)\b',
    re.IGNORECASE,
)
RE_RECV_SERVERLIST_SID = re.compile(r'\bonRecvAuthcarServerlist.*?\bsid:([A-Za-z0-9_]+)', re.IGNORECASE)
RE_STATUS_UPDATED = re.compile(
    r'\bonStatusUpdated\b(?:.*?\bsid\s*[:=]\s*(lnds(?:_License)?)\b.*?\bstatus\s*[:=]\s*(-?\d+))?',
    re.IGNORECASE,
)
RE_DO_AOS_STATE = re.compile(
    r'\bdoAosStateResult:(-?\d+)\s+isLaneActivate:(true|false)\b',
    re.IGNORECASE,
)
RE_AUTH_STATE_REAL = re.compile(r'\bauthState\s+real=(-?\d+)\b')
RE_NAVI_DIAGNOSIS = re.compile(r'\bonUpdateNaviDiagnosis:(\d+)\s+(\d+)\b')
RE_LANE_STATUS = re.compile(
    r'\bonLaneStatus\s+enter:(true|false)\s+status:(-?\d+)(?:.*?diagnosisState:(-?\d+))?',
    re.IGNORECASE,
)
RE_LNDS_DISTANCE = re.compile(
    r'\bLNDSDataDistance:(-?\d+)\s+showLane:(true|false)\s+LaneStatus:(-?\d+)',
    re.IGNORECASE,
)
RE_BYD_HUB_INIT = re.compile(r'\bBydAutoHub\s+initialize\s+(success|failure)\b', re.IGNORECASE)
RE_POS_MANAGER = re.compile(r'\b(?:PosServiceManager|k82)\b')
RE_POS_LOC_TYPE = re.compile(r'\blocType"?\s*[:=]\s*(\d{1,3})(?![\w.])', re.IGNORECASE)
RE_POS_LANE_ALG = re.compile(r'\blaneAlgType"?\s*[:=]\s*(\d{1,3})(?![\w.])', re.IGNORECASE)
RE_POS_FUNCS = re.compile(r'\bfuncs"?\s*[:=]\s*(0x[0-9a-f]{1,8}|\d{1,10})(?![\w.])', re.IGNORECASE)
RE_ANGLE_ROW = re.compile(r'\bhasAngleRow\s*[:=]\s*(true|false)\b', re.IGNORECASE)
RE_ANGLE_SOURCE = re.compile(
    r'(?:\b(?:mount|install)AngleSource|安装角来源)"?\s*[:=：]\s*"?(sp|preferences|default|sensor|factory)\b',
    re.IGNORECASE,
)
RE_ANGLE_SP = re.compile(r'\bdrBackAngle(?:Yaw|Roll|Pitch)Sp\b|安装角数据[：:]\s*pitch', re.IGNORECASE)
RE_PORTABLE_RECOVERY = re.compile(r'\bPortableLaneRecovery\b')
RE_RECOVERY_STOP = re.compile(r'\b(?:stop|skip|terminal|abort|give\s*up)\b', re.IGNORECASE)

# 脱敏兜底正则（匹配三段式 JWT、带引号 JSON/Bearer 敏感键值、17 位车架号、11 位手机号、长凭证串）
RE_JWT = re.compile(r'\beyJ[A-Za-z0-9_-]{4,}\.[A-Za-z0-9_-]{4,}\.[A-Za-z0-9_-]{4,}\b')
RE_SENSITIVE_KV = re.compile(
    r'(["\']?\b(?:vin|vid|virtualVin|diu|token|access_token|refresh_token|authorization|'
    r'mobile|phone|cardId|account|uid|cookie|password|secret)\b["\']?\s*[:=]\s*)'
    r'(?:Bearer\s+)?(["\']?)([^\s,"\'}\]]+)\2',
    re.IGNORECASE,
)
RE_VIN_17 = re.compile(r'(?<![A-Za-z0-9])[A-HJ-NPR-Z0-9]{17}(?![A-Za-z0-9])')
RE_PHONE_CN = re.compile(r'(?<!\d)1[3-9]\d{9}(?!\d)')
RE_LONG_TOKEN = re.compile(r'(?<![A-Za-z0-9_/-])[A-Za-z0-9+/=_-]{32,}(?![A-Za-z0-9_/-])')

# 只读白名单正则
RE_SAFE_SERIAL = re.compile(r'^[A-Za-z0-9._:-]+$')
RE_SAFE_PACKAGE = re.compile(r'^[A-Za-z0-9._]+$')
RE_SAFE_SDCARD_PATH = re.compile(r'^/sdcard/[A-Za-z0-9._/-]*$')
RE_SAFE_EPOCH = re.compile(r'^\d{9,12}(?:\.\d{1,3})?$')
RE_SAFE_LOGCAT_FILTER = re.compile(r'^[A-Za-z0-9_.*-]+:[VDIWEFS]$')
FORBIDDEN_SHELL_CHARS = frozenset({';', '|', '&', '>', '<', '`', '$', "'", '"', '\\', '(', ')'})
ALLOWED_LOGCAT_FORMATS = frozenset({'time', 'brief', 'threadtime', 'epoch'})
ALLOWED_LOGCAT_BUFFERS = frozenset({'main', 'system', 'crash', 'events'})


class ReadOnlyViolationError(ValueError):
    """尝试执行非白名单或可能写入/破坏车机的 adb 命令时抛出。"""


@dataclass(frozen=True)
class CommandResult:
    """只读命令执行结果。"""
    returncode: int
    stdout: str
    stderr: str


def sanitize_text(text: str) -> str:
    """对任意展示文本执行二级兜底脱敏，防止意外泄露 VIN/Token/JWT/手机号/账号。"""
    if not text:
        return ''
    out = RE_JWT.sub('<REDACTED_JWT>', text)
    out = RE_SENSITIVE_KV.sub(r'\1\2<REDACTED>\2', out)
    out = RE_PHONE_CN.sub('<REDACTED_PHONE>', out)

    def _mask_vin(match: re.Match[str]) -> str:
        token = match.group(0)
        # 仅当同时包含字母与数字时判定为疑似车架号/设备号，避免误伤纯英文类名
        if any(c.isdigit() for c in token) and any(c.isalpha() for c in token):
            return '<REDACTED_VIN>'
        return token

    out = RE_VIN_17.sub(_mask_vin, out)

    def _mask_long(match: re.Match[str]) -> str:
        token = match.group(0)
        if any(c.isdigit() for c in token) and any(c.isalpha() for c in token):
            return '<REDACTED_SECRET>'
        return token

    return RE_LONG_TOKEN.sub(_mask_long, out)


def _strip_serial_prefix(adb_args: Sequence[str]) -> list[str]:
    """校验并剥离可选的 `-s <serial>` 前缀，返回核心 adb 子命令列表。"""
    args = list(adb_args)
    if args and args[0] == '-s':
        if len(args) < 2 or not RE_SAFE_SERIAL.fullmatch(args[1]):
            raise ReadOnlyViolationError('非法的 adb -s 序列号参数')
        return args[2:]
    return args


def validate_readonly_adb_args(adb_args: Sequence[str]) -> None:
    """严格校验 adb 命令参数是否属于只读无损白名单。"""
    raw_args = list(adb_args)
    if not raw_args:
        raise ReadOnlyViolationError('adb 命令参数为空')

    # 第一层：全局字符安全与黑名单拦截（严禁控制字符、换行注入与 shell 元字符）
    for item in raw_args:
        if any(ord(ch) < 0x20 or ord(ch) == 0x7F for ch in item):
            raise ReadOnlyViolationError('拒绝包含控制字符或换行的参数')
        if any(ch in FORBIDDEN_SHELL_CHARS for ch in item):
            raise ReadOnlyViolationError(f'拒绝包含 shell 元字符的参数: {item}')

    core = _strip_serial_prefix(raw_args)
    if not core:
        raise ReadOnlyViolationError('adb 命令参数为空')

    for item in core:
        for tok in (item, *item.split()):
            if tok in FORBIDDEN_ADB_TOKENS:
                raise ReadOnlyViolationError(f'拒绝非只读参数: {tok}')

    # 第二层：严格白名单结构匹配
    if core == ['get-state'] or core in (['devices'], ['devices', '-l']):
        return

    if core[0] == 'logcat':
        # 仅允许 `-d`、`-v <fmt>`、`-T <epoch>`、`-t <count>`、`-b <buf>` 及标签过滤，严禁 `-c`
        i = 1
        while i < len(core):
            arg = core[i]
            if arg == '-d':
                i += 1
            elif arg == '-v':
                if i + 1 >= len(core) or core[i + 1] not in ALLOWED_LOGCAT_FORMATS:
                    raise ReadOnlyViolationError('不允许的 logcat -v 格式')
                i += 2
            elif arg == '-T':
                if i + 1 >= len(core) or not RE_SAFE_EPOCH.fullmatch(core[i + 1]):
                    raise ReadOnlyViolationError('logcat -T 仅允许无空格 epoch 时间戳')
                i += 2
            elif arg == '-t':
                if i + 1 >= len(core) or not re.fullmatch(r'\d{1,6}', core[i + 1]):
                    raise ReadOnlyViolationError('logcat -t 仅允许正整数行数')
                i += 2
            elif arg == '-b':
                if i + 1 >= len(core) or core[i + 1] not in ALLOWED_LOGCAT_BUFFERS:
                    raise ReadOnlyViolationError('不允许的 logcat -b 缓冲区')
                i += 2
            elif RE_SAFE_LOGCAT_FILTER.fullmatch(arg):
                i += 1
            else:
                raise ReadOnlyViolationError(f'不允许的 logcat 参数: {arg}')
        return

    if core[0] == 'shell' and len(core) >= 2:
        sub = core[1:]
        if len(sub) == 3 and sub[0] == 'dumpsys' and sub[1] == 'package' and RE_SAFE_PACKAGE.fullmatch(sub[2]):
            return
        if sub == ['dumpsys', 'sensorservice']:
            return
        if (
            len(sub) == 3
            and sub[0] == 'ls'
            and sub[1] == '-la'
            and RE_SAFE_SDCARD_PATH.fullmatch(sub[2])
            and '..' not in sub[2]
        ):
            return
        if len(sub) == 2 and sub[0] == 'getprop' and sub[1] in ALLOWED_GETPROPS:
            return
        if sub == ['date', '+%s']:
            return

    raise ReadOnlyViolationError(f'命令不在只读白名单内: {core}')


def run_readonly_adb(
    adb_args: Sequence[str],
    *,
    serial: str | None = None,
    adb_bin: str = 'adb',
    timeout: int = 15,
    runner: Any = subprocess.run,
) -> CommandResult:
    """校验并执行只读 adb 命令。"""
    full_args: list[str] = []
    if serial:
        full_args.extend(['-s', serial])
    full_args.extend(adb_args)
    validate_readonly_adb_args(full_args)

    proc = runner(
        [adb_bin, *full_args],
        capture_output=True,
        text=True,
        encoding='utf-8',
        errors='replace',
        timeout=timeout,
        check=False,
    )
    return CommandResult(proc.returncode, proc.stdout or '', proc.stderr or '')


def _extract_target_package_section(text: str, package: str) -> str:
    """精确截取 `Package [<pkg>]` 所在主区块，避免串读 Hidden system packages 或其它包段落。"""
    marker = f'Package [{package}]'
    start = text.find(marker)
    if start < 0:
        return ''
    tail = text[start:]
    # 截断到下一个顶层分段（例如 Hidden system packages / Shared users / 下一个 Package [...]）
    end_m = re.search(r'\n(?:Hidden system packages:|Shared users:|  Package \[)', tail[len(marker):])
    if end_m:
        return tail[:len(marker) + end_m.start()]
    return tail


def parse_dumpsys_package(
    text: str,
    package: str = DEFAULT_PACKAGE,
    *,
    returncode: int = 0,
    stderr: str = '',
) -> dict[str, Any]:
    """解析 `dumpsys package <pkg>` 输出：区分采集异常、未安装、版本、证书摘要与权限状态。"""
    combined_err = f'{text}\n{stderr}'.lower()
    if (
        returncode != 0
        or 'permission denial' in combined_err
        or 'device not found' in combined_err
        or 'device offline' in combined_err
        or (not text.strip() and 'unable to find package:' not in combined_err)
    ):
        return {
            'package': package,
            'installed': None,
            'collection_error': True,
            'version_name': None,
            'version_code': None,
            'cert_sha256': [],
            'signature_ids': [],
            'permissions': {perm: None for perm in ALL_CHECKED_PERMISSIONS},
            'missing_byd_permissions': [],
            'missing_location_permissions': [],
        }

    section = _extract_target_package_section(text or '', package)
    if not section or 'Unable to find package:' in text:
        return {
            'package': package,
            'installed': False,
            'collection_error': False,
            'version_name': None,
            'version_code': None,
            'cert_sha256': [],
            'signature_ids': [],
            'permissions': {perm: None for perm in ALL_CHECKED_PERMISSIONS},
            'missing_byd_permissions': list(BYD_COMMON_PERMISSIONS),
            'missing_location_permissions': ['android.permission.ACCESS_FINE_LOCATION'],
        }

    ver_name_m = re.search(r'\bversionName=([^\s]+)', section)
    ver_code_m = re.search(r'\bversionCode=(\d+)', section)

    # 提取证书信息（兼容 DER 十六进制与短 ID 两种 dumpsys 格式）
    cert_sha256: list[str] = []
    signature_ids: list[str] = []
    for sig_block in re.findall(r'signatures:\[([^\]]+)\]', section):
        for item in sig_block.split(','):
            tok = item.strip()
            if not tok:
                continue
            if re.fullmatch(r'[0-9a-fA-F]{64,}', tok) and len(tok) % 2 == 0:
                digest = hashlib.sha256(bytes.fromhex(tok)).hexdigest()
                if digest not in cert_sha256:
                    cert_sha256.append(digest)
            elif tok not in signature_ids:
                signature_ids.append(tok)

    # 也兼容部分 Android 10/11 输出的 `SHA-256` 行
    for sha_m in re.findall(r'SHA-?256[^0-9a-fA-F]*([0-9a-fA-F:]{64,95})', section):
        clean = sha_m.replace(':', '').lower()
        if len(clean) == 64 and clean not in cert_sha256:
            cert_sha256.append(clean)

    # 解析权限授予状态（区分 install permissions 与 runtime permissions）
    perm_states: dict[str, bool | None] = {perm: None for perm in ALL_CHECKED_PERMISSIONS}
    for line in section.splitlines():
        stripped = line.strip()
        for perm in ALL_CHECKED_PERMISSIONS:
            if stripped.startswith(perm + ':'):
                if 'granted=true' in stripped:
                    perm_states[perm] = True
                elif 'granted=false' in stripped:
                    perm_states[perm] = False
            elif stripped == perm and perm_states[perm] is None:
                # 仅在 requested permissions 中声明但未查到 granted 状态
                perm_states[perm] = False

    missing_byd = [p for p in BYD_COMMON_PERMISSIONS if perm_states.get(p) is not True]
    missing_loc = [
        p for p in ('android.permission.ACCESS_FINE_LOCATION',)
        if perm_states.get(p) is not True
    ]

    return {
        'package': package,
        'installed': True,
        'collection_error': False,
        'version_name': ver_name_m.group(1) if ver_name_m else None,
        'version_code': int(ver_code_m.group(1)) if ver_code_m else None,
        'cert_sha256': cert_sha256,
        'signature_ids': signature_ids,
        'permissions': perm_states,
        'missing_byd_permissions': missing_byd,
        'missing_location_permissions': missing_loc,
    }


def parse_sdcard_listing(stdout: str, returncode: int, path: str = DEFAULT_SDCARD_DIR) -> dict[str, Any]:
    """解析 `/sdcard/BydAutoMap/` 只读目录列表概况（仅统计白名单标准目录名，不透出任意文件名）。"""
    lower = stdout.lower()
    if returncode != 0 or 'no such file' in lower or 'permission denied' in lower:
        return {
            'path': path,
            'readable': False,
            'exists': 'no such file' not in lower and returncode == 0,
            'entry_count': 0,
            'dir_count': 0,
            'file_count': 0,
            'notable_entries': [],
        }

    dir_count = 0
    file_count = 0
    notable: set[str] = set()

    for raw in stdout.splitlines():
        line = raw.strip()
        if not line or line.startswith('total '):
            continue
        parts = line.split()
        if len(parts) < 6:
            continue
        mode = parts[0]
        name = parts[-1]
        if name in ('.', '..'):
            continue
        if mode.startswith('d'):
            dir_count += 1
        else:
            file_count += 1
        # 严格仅收录精确命中白名单的标准目录名，绝不透出任何带自定义后缀的原始文件名
        low_name = name.lower()
        if low_name in ALLOWED_SDCARD_DIR_NAMES:
            notable.add(low_name)

    return {
        'path': path,
        'readable': True,
        'exists': True,
        'entry_count': dir_count + file_count,
        'dir_count': dir_count,
        'file_count': file_count,
        'notable_entries': sorted(notable),
    }


def parse_sensorservice(text: str) -> dict[str, Any]:
    """解析 `dumpsys sensorservice` 中的核心导航传感器数量。"""
    accel = 0
    gyro = 0
    temp = 0
    mag = 0
    total = 0

    in_list = False
    for raw in text.splitlines():
        line = raw.strip()
        if line.startswith('Sensor List:'):
            in_list = True
            continue
        if in_list and (not line or line.startswith('Fusion States:') or line.startswith('Active sensors:')):
            in_list = False
            continue

        # 兼容无 `Sensor List:` 头部但直接传入传感器行的场景
        is_sensor_line = ('|' in line) and (
            'android.sensor.' in line or '0x' in line[:12]
        )
        if not (in_list or is_sensor_line):
            continue
        if '|' not in line:
            continue

        total += 1
        low = line.lower()
        if 'android.sensor.accelerometer' in low or 'accelerometer' in low:
            if 'uncalibrated' not in low and 'linear' not in low:
                accel += 1
        if 'android.sensor.gyroscope' in low or 'gyroscope' in low:
            if 'uncalibrated' not in low:
                gyro += 1
        if 'android.sensor.ambient_temperature' in low or 'android.sensor.temperature' in low or 'temperature' in low:
            temp += 1
        if 'android.sensor.magnetic_field' in low or 'magnetometer' in low:
            if 'uncalibrated' not in low:
                mag += 1

    return {
        'total_sensors': total,
        'accelerometer_count': accel,
        'gyroscope_count': gyro,
        'temperature_count': temp,
        'magnetometer_count': mag,
        'missing_temperature_blocks_stock_gyro': gyro > 0 and temp == 0,
    }


def _extract_json_status_and_error(json_blob: str) -> tuple[int | None, int | None]:
    """仅从原始未脱敏 JSON 响应中提取 status 与 errorCode 两个整数，其余字段一律丢弃。"""
    status: int | None = None
    error_code: int | None = None
    try:
        obj = json.loads(json_blob)
        if isinstance(obj, dict):
            if isinstance(obj.get('status'), int):
                status = obj['status']
            for key in ('errorCode', 'code', 'errCode'):
                if isinstance(obj.get(key), int):
                    error_code = obj[key]
                    break
            return status, error_code
    except Exception:
        pass

    # JSON 不完整时退回纯整数正则提取，绝不回传字符串字段
    st_m = re.search(r'"status"\s*:\s*(-?\d+)', json_blob)
    ec_m = re.search(r'"(?:errorCode|code|errCode)"\s*:\s*(-?\d+)', json_blob)
    if st_m:
        status = int(st_m.group(1))
    if ec_m:
        error_code = int(ec_m.group(1))
    return status, error_code


def _is_nonempty_vid(raw_vid: str) -> bool:
    """判断原始日志中的 VID 字段是否非空（绝不返回原文）。"""
    val = raw_vid.strip()
    return bool(val) and val.lower() not in ('null', 'none', 'empty', 'false')


def parse_logcat_lines(lines: Iterable[str], *, max_events: int = 50) -> dict[str, Any]:
    """从日志行中提取白名单脱敏信号，绝不保留原始敏感明文。"""
    # 分离真实车架 VID 与 initAos 占位 VID，防止默认 VID_TEST 覆盖真实 VID 缺失
    real_vid_present: bool | None = None
    init_has_vid: bool | None = None
    auth_enabled: bool | None = None
    pids: set[str] = set()
    auth_state_reals: list[int] = []
    auth_token_errors: list[dict[str, int | None]] = []
    lnds_token_statuses: dict[str, list[int]] = {}
    status_updated_hits = 0
    serverlist_sids: set[str] = set()
    do_aos_states: list[dict[str, Any]] = []
    # 按时序记录高置信授权/拒绝事件，便于处理“先拒后通”等状态迁移
    auth_timeline: list[str] = []

    hub_init_results: list[str] = []
    byd_speed_hits = 0
    velocity_hits = 0
    sensor_controller_hits = 0
    pos_manager_hits = 0
    pos_funcs: set[int] = set()
    angle_sources: Counter[str] = Counter()
    angle_rows: Counter[str] = Counter()
    pos_loc_types: set[int] = set()
    pos_lane_alg_types: set[int] = set()
    recovery_hits = 0
    recovery_stopped = False

    navi_diagnosis_counts: Counter[int] = Counter()
    lane_enter_true_count = 0
    lane_enter_false_count = 0
    lnds_distance_events = 0

    events: list[str] = []

    def _add_event(summary: str) -> None:
        clean = sanitize_text(summary)
        if len(events) < max_events and (not events or events[-1] != clean):
            events.append(clean)

    for raw in lines:
        line = raw.strip()
        if not line:
            continue

        # 1. LaneAosManager / PortableLane 授权与 VID 存在性（严格脱敏）
        if m := RE_VID_PRESENT.search(line):
            real_vid_present = m.group(1).lower() == 'true'
            _add_event(f'LaneAosManager: real_vid_present={real_vid_present}')
        elif m := RE_VID_REAL.search(line):
            real_vid_present = _is_nonempty_vid(m.group(1))
            _add_event(f'LaneAosManager: real_vid_present={real_vid_present} (由原包日志脱敏转换)')

        if m := RE_INIT_AOS_NEW.search(line):
            auth_enabled = m.group(1).lower() == 'true'
            init_has_vid = m.group(2).lower() == 'true'
            _add_event(f'LaneAosManager: initAos auth={auth_enabled} init_has_vid={init_has_vid}')
        elif m := RE_INIT_AOS_OLD_SWAPPED.search(line):
            # 原厂 LaneAosManager.smali:416 实参错位：group(1)=pid, group(2)=auth(bool), group(3)=vid(敏感!)
            raw_pid, raw_auth, raw_vid = m.group(1), m.group(2), m.group(3)
            auth_enabled = raw_auth.lower() == 'true'
            init_has_vid = _is_nonempty_vid(raw_vid)
            if raw_pid in ALLOWED_PIDS:
                pids.add(raw_pid)
                _add_event(f'LaneAosManager: initAos auth={auth_enabled} init_has_vid={init_has_vid} pid={raw_pid}')
            else:
                _add_event(f'LaneAosManager: initAos auth={auth_enabled} init_has_vid={init_has_vid}')
        elif m := RE_INIT_AOS_OLD_NORMAL.search(line):
            auth_enabled = m.group(1).lower() == 'true'
            init_has_vid = _is_nonempty_vid(m.group(2))
            raw_pid = m.group(3)
            if raw_pid in ALLOWED_PIDS:
                pids.add(raw_pid)
                _add_event(f'LaneAosManager: initAos auth={auth_enabled} init_has_vid={init_has_vid} pid={raw_pid}')
            else:
                _add_event(f'LaneAosManager: initAos auth={auth_enabled} init_has_vid={init_has_vid}')

        if m := RE_AUTH_ERR_REDACTED.search(line):
            st, ec = int(m.group(1)), int(m.group(2))
            # 若日志显式标注了非 lnds 的 sid，则不归为 LNDS 权益拒绝
            sid_m = re.search(r'\bsid\s*[:=]\s*([A-Za-z0-9_]+)', line, re.IGNORECASE)
            if not sid_m or sid_m.group(1).lower() in ('lnds', 'lnds_license'):
                auth_token_errors.append({'status': st, 'errorCode': ec})
                if ec == 10028 or (st == -1 and ec != 0):
                    auth_timeline.append('denied')
                _add_event(f'LaneAosManager: onAuthcarTokenError status={st} errorCode={ec}')
        elif m := RE_AUTH_ERR_JSON.search(line):
            st, ec = _extract_json_status_and_error(m.group(1))
            sid_m = re.search(r'"sid"\s*:\s*"([^"]+)"', m.group(1), re.IGNORECASE)
            if not sid_m or sid_m.group(1).lower() in ('lnds', 'lnds_license'):
                auth_token_errors.append({'status': st, 'errorCode': ec})
                if ec == 10028 or (st == -1 and ec not in (None, 0)):
                    auth_timeline.append('denied')
                _add_event(f'LaneAosManager: onAuthcarTokenError status={st} errorCode={ec}')

        if m := RE_RECV_TOKEN.search(line):
            st, sid = int(m.group(1)), m.group(2)
            # 仅收录受控 lnds sid
            canonical_sid = 'lnds_License' if sid.lower() == 'lnds_license' else 'lnds'
            lnds_token_statuses.setdefault(canonical_sid, []).append(st)
            auth_timeline.append('entitled' if st == 3 else 'denied')
            _add_event(f'LaneAosManager: onRecvAuthcarToken sid={canonical_sid} status={st}')

        if m := RE_STATUS_UPDATED.search(line):
            status_updated_hits += 1
            if m.group(1) and m.group(2):
                sid, st = m.group(1), int(m.group(2))
                canonical_sid = 'lnds_License' if sid.lower() == 'lnds_license' else 'lnds'
                lnds_token_statuses.setdefault(canonical_sid, []).append(st)
                auth_timeline.append('entitled' if st == 3 else 'denied')
                _add_event(f'LaneAosManager: onStatusUpdated sid={canonical_sid} status={st}')
            else:
                _add_event('LaneAosManager: onStatusUpdated (无参通知)')

        if m := RE_RECV_SERVERLIST_SID.search(line):
            raw_sid = m.group(1)
            for allowed in ALLOWED_SIDS:
                if raw_sid.lower() == allowed.lower():
                    serverlist_sids.add(allowed)
                    _add_event(f'LaneAosManager: serverlist sid={allowed}')
                    break

        if m := RE_DO_AOS_STATE.search(line):
            st = int(m.group(1))
            active = m.group(2).lower() == 'true'
            do_aos_states.append({'state': st, 'isLaneActivate': active})
            if st in (0, 1, 2, 3) and not active:
                auth_timeline.append('denied')
            elif st == 6:
                auth_timeline.append('network_error')
            _add_event(f'LaneAosManager: doAosStateResult state={st} isLaneActivate={active}')

        if m := RE_AUTH_STATE_REAL.search(line):
            val = int(m.group(1))
            auth_state_reals.append(val)
            # LaneConstant 枚举：5=已开通；0=无能力,1=关闭,2=未开通,3=已过期；4=其他错误；6=网络错误
            if val == 5:
                auth_timeline.append('entitled')
            elif val in (0, 1, 2, 3):
                auth_timeline.append('denied')
            elif val == 6:
                auth_timeline.append('network_error')
            _add_event(f'PortableLane: authState real={val}')

        if RE_PORTABLE_RECOVERY.search(line):
            recovery_hits += 1
            if RE_RECOVERY_STOP.search(line):
                recovery_stopped = True
                _add_event('PortableLaneRecovery: 检测到终端态停止重试')

        # 2. 车身代理与定位服务
        if m := RE_BYD_HUB_INIT.search(line):
            res = m.group(1).lower()
            hub_init_results.append(res)
            _add_event(f'BydAutoHub: initialize={res}')

        if re.search(r'\bBydAutoSpeed\b', line):
            byd_speed_hits += 1
        if re.search(r'\bVelocityPulse\b', line):
            velocity_hits += 1
        if re.search(r'\bBaseSensorController\b', line):
            sensor_controller_hits += 1

        if RE_POS_MANAGER.search(line):
            pos_manager_hits += 1
            if lt := RE_POS_LOC_TYPE.search(line):
                pos_loc_types.add(int(lt.group(1)))
            if la := RE_POS_LANE_ALG.search(line):
                pos_lane_alg_types.add(int(la.group(1)))
            if mask := RE_POS_FUNCS.search(line):
                value = mask.group(1)
                bits = int(value, 16 if value.lower().startswith('0x') else 10)
                if bits <= 0xffffffff:
                    pos_funcs.add(bits)
            # 原厂 k82.d 从偏好读取安装角，缺失时取零，日志无法区分是否已标定。
            if row := RE_ANGLE_ROW.search(line):
                angle_rows[row.group(1).lower()] += 1
            if source := RE_ANGLE_SOURCE.search(line):
                angle_sources[source.group(1).lower()] += 1
            elif RE_ANGLE_SP.search(line):
                angle_sources['preferences_or_default'] += 1

        # 3. 原生车道状态与单车道诊断
        if m := RE_NAVI_DIAGNOSIS.search(line):
            diag_code = int(m.group(1))
            navi_diagnosis_counts[diag_code] += 1
            _add_event(f'BydLaneObserverImp: NaviDiagnosis={diag_code}')

        if m := RE_LANE_STATUS.search(line):
            entered = m.group(1).lower() == 'true'
            st = int(m.group(2))
            if entered:
                lane_enter_true_count += 1
            else:
                lane_enter_false_count += 1
            _add_event(f'BydLaneObserverImp: onLaneStatus enter={entered} status={st}')

        if RE_LNDS_DISTANCE.search(line):
            lnds_distance_events += 1

    vid_present = real_vid_present if real_vid_present is not None else init_has_vid
    return {
        'auth': {
            'real_vid_present': real_vid_present,
            'init_has_vid': init_has_vid,
            'vid_present': vid_present,
            'auth_enabled': auth_enabled,
            'pids': sorted(pids),
            'auth_state_real_values': auth_state_reals,
            'auth_token_errors': auth_token_errors,
            'lnds_token_statuses': lnds_token_statuses,
            'status_updated_hits': status_updated_hits,
            'serverlist_sids': sorted(serverlist_sids),
            'do_aos_states': do_aos_states,
            'auth_timeline': auth_timeline,
            'recovery_hits': recovery_hits,
            'recovery_stopped': recovery_stopped,
        },
        'vehicle': {
            'byd_hub_init_results': hub_init_results,
            'byd_speed_log_hits': byd_speed_hits,
            'velocity_pulse_log_hits': velocity_hits,
            'base_sensor_controller_log_hits': sensor_controller_hits,
        },
        'positioning': {
            'pos_service_manager_hits': pos_manager_hits,
            'loc_types': sorted(pos_loc_types),
            'funcs': sorted(pos_funcs),
            'mount_angle_source_hits': dict(angle_sources),
            'has_angle_row_hits': dict(angle_rows),
            'lane_alg_types': sorted(pos_lane_alg_types),
        },
        'lane': {
            'navi_diagnosis_counts': {str(k): v for k, v in sorted(navi_diagnosis_counts.items())},
            'lane_enter_true_count': lane_enter_true_count,
            'lane_enter_false_count': lane_enter_false_count,
            'lnds_distance_events': lnds_distance_events,
        },
        'events': events,
    }


def evaluate_diagnosis(
    pkg_info: dict[str, Any],
    sdcard_info: dict[str, Any],
    sensor_info: dict[str, Any],
    log_info: dict[str, Any],
) -> dict[str, Any]:
    """综合车机包信息、存储、传感器与日志信号，输出结构化中文诊断结论。"""
    reasons: list[str] = []
    warnings: list[str] = []
    recommendations: list[str] = []

    if pkg_info.get('collection_error'):
        return {
            'verdict': 'collection_error',
            'title': 'ADB 采集失败或权限受限，无法确认安装与权限状态',
            'reasons': ['读取 dumpsys package 失败（ADB 异常或系统权限拒绝），不代表应用未安装。'],
            'warnings': [],
            'recommendations': ['请确认车机已开启 USB/网络调试并信任当前电脑后重试。'],
        }

    if pkg_info.get('installed') is False:
        return {
            'verdict': 'not_installed',
            'title': '车机未安装 com.autonavi.laneguide',
            'reasons': [f"未在设备上检测到目标包 {pkg_info.get('package', DEFAULT_PACKAGE)}"],
            'warnings': [],
            'recommendations': ['请确认目标包名是否正确，或先检查车机已装导航列表。'],
        }

    auth = log_info['auth']
    real_vid_present = auth.get('real_vid_present')
    init_has_vid = auth.get('init_has_vid')
    vid_present = real_vid_present if real_vid_present is not None else init_has_vid
    real_states: list[int] = auth['auth_state_real_values']
    token_errors: list[dict[str, int | None]] = auth['auth_token_errors']
    lnds_statuses: dict[str, list[int]] = auth['lnds_token_statuses']
    do_aos_states: list[dict[str, Any]] = auth['do_aos_states']
    timeline: list[str] = auth.get('auth_timeline', [])

    # 严格分离两套枚举：
    # 1) Token 状态：sid=lnds/lnds_License 且 status==3 为有效授权；
    # 2) LaneConstant 激活状态：5=已开通；0=无能力, 1=关闭, 2=未开通, 3=已过期；4=其他错误；6=网络错误。
    has_lnds_status_3 = any(
        3 in statuses
        for sid, statuses in lnds_statuses.items()
        if sid.lower() in ('lnds', 'lnds_license')
    )
    has_real_auth_5 = 5 in real_states
    has_aos_activated = any(
        item.get('state') == 5 and item.get('isLaneActivate') is True
        for item in do_aos_states
    )

    # 仅将有效错误码视为拒绝（errorCode=0 不误判为无权益）
    has_error_10028 = any(e.get('errorCode') == 10028 for e in token_errors)
    has_token_err_denied = any(
        e.get('status') == -1 and e.get('errorCode') not in (None, 0)
        for e in token_errors
    )
    has_denied_auth_state = any(s in (0, 1, 2, 3) for s in real_states)
    has_aos_denied = any(
        item.get('state') in (0, 1, 2, 3) and item.get('isLaneActivate') is False
        for item in do_aos_states
    )
    has_non3_lnds_status = any(
        any(st != 3 for st in statuses)
        for sid, statuses in lnds_statuses.items()
        if sid.lower() in ('lnds', 'lnds_license')
    )
    has_network_error = (
        6 in real_states
        or any(item.get('state') == 6 for item in do_aos_states)
    )
    has_explicit_denial = (
        has_error_10028
        or has_denied_auth_state
        or has_aos_denied
        or has_non3_lnds_status
        or (has_token_err_denied and real_vid_present is not False)
    )

    missing_byd = pkg_info.get('missing_byd_permissions') or []
    missing_loc = pkg_info.get('missing_location_permissions') or []
    missing_any_core_perm = bool(missing_byd or missing_loc)

    # 附加环境告警（独立于权益判定）
    if sensor_info.get('missing_temperature_blocks_stock_gyro'):
        warnings.append(
            '设备含陀螺仪但无温度计传感器：原包温度计门禁会拦截陀螺仪 DR 融合，建议配合精修补丁解除。'
        )
    if missing_byd:
        warnings.append(f"缺失比亚迪基础车身权限 {len(missing_byd)} 项（影响 CAN 轮速/档位读取）: {', '.join(missing_byd)}")
    if missing_loc:
        warnings.append(f"缺失定位权限: {', '.join(missing_loc)}")
    if sdcard_info.get('exists') is False or sdcard_info.get('readable') is False:
        warnings.append(f"目录 {sdcard_info.get('path', DEFAULT_SDCARD_DIR)} 不可读或不存在，请检查存储权限。")

    # 时序终态判断：同会话存在强凭证(entitled)与明确拒绝(denied)并存时，以最后一次强状态为准
    strong_states = [s for s in timeline if s in ('entitled', 'denied')]
    final_strong_state = strong_states[-1] if strong_states else None
    has_hard_entitlement = has_lnds_status_3 or has_real_auth_5

    # 1. 优先识别真实 VID 缺失（绝不被默认占位 init_has_vid 掩盖）
    if real_vid_present is False or (real_vid_present is None and init_has_vid is False):
        verdict = 'missing_permission_or_vid'
        title = '缺 BYDAUTO 权限或未读到真实 VID'
        reasons.append('LaneAosManager 未读取到有效真实车架标识（real_vid_present=false）。')
        if init_has_vid is True:
            warnings.append('检测到 initAos 存在默认占位 VID，但真实车架 VID 缺失，已优先按缺 VID 处理。')
        if missing_byd:
            reasons.append(f"未授予 BYD 车身基础权限: {', '.join(missing_byd)}。")
        if missing_loc:
            reasons.append(f"未授予精确定位权限: {', '.join(missing_loc)}。")
        recommendations.append('请先在车机应用管理中补齐定位与比亚迪基础权限后，冷启导航并联网复测。')
        recommendations.append('切勿在真实 VID 缺失状态下直接下结论为无权益，应先确认原厂车机基础服务正常。')
    # 2. 已获官方权益：需满足最后强态为 entitled，或无任何拒绝证据且出现 doAosStateResult=5
    elif (has_hard_entitlement and final_strong_state == 'entitled') or (
        has_aos_activated and not has_explicit_denial and not has_network_error
    ):
        verdict = 'official_lnds_entitled'
        title = '已获官方 lnds 权益'
        if has_lnds_status_3:
            reasons.append('服务端已下发 sid=lnds/lnds_License 且 token status=3（有效授权）。')
        if has_real_auth_5:
            reasons.append('PortableLane 记录 authState real=5（LaneConstant 已开通态）。')
        if has_aos_activated:
            reasons.append('LaneAosManager 记录 doAosStateResult=5 且 isLaneActivate=true。')
            if not has_hard_entitlement:
                warnings.append('仅捕获 doAosStateResult=5 而未见 sid=lnds status=3，若为未精修旧改包请警惕本地假激活干扰。')
        if has_explicit_denial:
            warnings.append('会话早期曾出现拒绝记录，但最终已转为有效授权态（按时序终态判定）。')
        recommendations.append('本车在云端具备官方 025006 LNDS 权益，可直接沿用官方合法通道。')
        recommendations.append('若安装本地精修版，请先比对证书 SHA-256，签名不同时需备份数据后重装。')
    # 3. 明确无官方权益或已过期（含旧改包假激活 doAosStateResult=5 与真实拒绝并存的防误报）
    elif has_explicit_denial and final_strong_state != 'entitled':
        verdict = 'no_official_lnds_entitlement'
        title = '服务端明确返回无 lnds 权益或已过期 (10028/authState=0..3)'
        if has_error_10028:
            reasons.append('LaneAosManager 捕获 onAuthcarTokenError errorCode=10028（高德服务端拒绝无权益车辆）。')
        if has_denied_auth_state:
            reasons.append(f'PortableLane 捕获真实授权状态 authState real={real_states}（0=无能力/1=关闭/2=未开通/3=已过期）。')
        if has_aos_denied:
            reasons.append(f'LaneAosManager 捕获原包未激活态 doAosStateResult={do_aos_states}。')
        if has_non3_lnds_status:
            reasons.append(f'服务端返回 lnds 令牌非有效状态: {lnds_statuses}。')
        if has_aos_activated:
            warnings.append('同时检测到旧改包假激活态 doAosStateResult=5 与明确拒绝码，已以真实服务端拒绝结论为准。')
        if real_vid_present is True:
            reasons.append('设备已正常读取真实车架标识（real_vid_present=true），排除本地漏读 VID 误报。')
        recommendations.append('原车 VIN 无高德商业 025006 LNDS 有效授权，严禁尝试任何鉴权绕过。')
        recommendations.append('推荐三轨合规落地方案：① 精修本包 SD 增强分车道引导；② 智UI 嵌入百度车机 V20（com.baidu.mapauto）；③ 双频手机免费北斗车道级无线投屏（CarWith/HiCar/Carlink）。')
    # 4. 缺失核心权限（含仅缺精确定位或 BYD 基础权限）且无明确拒绝结论
    elif missing_any_core_perm:
        verdict = 'missing_permission_or_vid'
        title = '缺 BYDAUTO 或精确定位权限'
        if missing_byd:
            reasons.append(f"未授予 BYD 车身基础权限: {', '.join(missing_byd)}。")
        if missing_loc:
            reasons.append(f"未授予精确定位权限: {', '.join(missing_loc)}。")
        recommendations.append('请先在车机应用管理中补齐精确定位与比亚迪基础权限后，冷启导航并联网复测。')
    # 5. 普通网络错误（state=6）不误判为无权益
    elif has_network_error:
        verdict = 'insufficient_log_evidence'
        title = '检测到网络异常 (authState=6)，暂无法确认云端权益'
        reasons.append('鉴权回调返回网络错误（state=6），不能据此判定无官方 LNDS 权益。')
        recommendations.append('请确认车机 4G/Wi-Fi 正常联网后，冷启动导航再用 --seconds 20 重新采样。')
    else:
        verdict = 'insufficient_log_evidence'
        title = '冷启动日志样本不足，尚未捕获鉴权结论'
        reasons.append('未在本次采样日志中捕获到 LaneAosManager 鉴权回调或 authState real 状态码。')
        recommendations.append('请确保车机已联网、冷启动 com.autonavi.laneguide 进入主图后，用 --seconds 20 重新采样。')

    return {
        'verdict': verdict,
        'title': title,
        'reasons': reasons,
        'warnings': warnings,
        'recommendations': recommendations,
    }


def collect_live_report(
    *,
    serial: str | None = None,
    package: str = DEFAULT_PACKAGE,
    seconds: int = DEFAULT_SECONDS,
    sdcard_dir: str = DEFAULT_SDCARD_DIR,
    adb_bin: str = 'adb',
    runner: Any = subprocess.run,
    sleeper: Any = time.sleep,
) -> dict[str, Any]:
    """通过 100% 只读 adb 命令采集实车诊断数据（不写盘、不清日志、不改设置）。"""
    props: dict[str, str] = {}
    for prop in sorted(ALLOWED_GETPROPS):
        res = run_readonly_adb(['shell', 'getprop', prop], serial=serial, adb_bin=adb_bin, runner=runner)
        if res.returncode == 0:
            props[prop] = res.stdout.strip()

    pkg_res = run_readonly_adb(
        ['shell', 'dumpsys', 'package', package],
        serial=serial,
        adb_bin=adb_bin,
        runner=runner,
    )
    pkg_info = parse_dumpsys_package(
        pkg_res.stdout,
        package=package,
        returncode=pkg_res.returncode,
        stderr=pkg_res.stderr,
    )

    sd_res = run_readonly_adb(
        ['shell', 'ls', '-la', sdcard_dir],
        serial=serial,
        adb_bin=adb_bin,
        runner=runner,
    )
    sdcard_info = parse_sdcard_listing(sd_res.stdout, sd_res.returncode, path=sdcard_dir)

    sensor_res = run_readonly_adb(
        ['shell', 'dumpsys', 'sensorservice'],
        serial=serial,
        adb_bin=adb_bin,
        runner=runner,
    )
    sensor_info = parse_sensorservice(sensor_res.stdout)

    # 只读限时采样：绝不调用 `logcat -c`，仅按白名单 TAG 过滤，并使用无空格 epoch 秒防止拆参或历史全量串读
    start_epoch: str | None = None
    if seconds > 0:
        ts_res = run_readonly_adb(
            ['shell', 'date', '+%s'],
            serial=serial,
            adb_bin=adb_bin,
            runner=runner,
        )
        raw_epoch = ts_res.stdout.strip()
        if ts_res.returncode == 0 and re.fullmatch(r'\d{9,12}', raw_epoch):
            start_epoch = f'{raw_epoch}.000'
        sleeper(seconds)

    if start_epoch:
        log_cmd = ['logcat', '-d', '-v', 'time', '-T', start_epoch, *LOGCAT_WHITELIST_FILTERS]
    elif seconds == 0:
        # 显式 0 秒模式：仅取最近 2000 条白名单日志，绝不拉无边界全量历史
        log_cmd = ['logcat', '-d', '-v', 'time', '-t', '2000', *LOGCAT_WHITELIST_FILTERS]
    else:
        # 实时采样但未能拿到设备 epoch 锚点时，拒绝回退全量历史日志
        log_cmd = None

    if log_cmd is not None:
        log_res = run_readonly_adb(log_cmd, serial=serial, adb_bin=adb_bin, timeout=max(20, seconds + 15), runner=runner)
        log_info = parse_logcat_lines(log_res.stdout.splitlines())
    else:
        log_info = parse_logcat_lines([])

    diagnosis = evaluate_diagnosis(pkg_info, sdcard_info, sensor_info, log_info)
    return {
        'mode': 'live_readonly',
        'generated_at': datetime.now().isoformat(timespec='seconds'),
        'device': props,
        'package': pkg_info,
        'sdcard': sdcard_info,
        'sensors': sensor_info,
        'logs': log_info,
        'diagnosis': diagnosis,
    }


def collect_offline_log_report(
    log_file: Path,
    *,
    package: str = DEFAULT_PACKAGE,
) -> dict[str, Any]:
    """离线解析已有日志文件（不调用任何 adb 命令，严格脱敏）。"""
    raw_lines = log_file.read_text(encoding='utf-8', errors='replace').splitlines()
    log_info = parse_logcat_lines(raw_lines)
    # 离线模式无车机在线查询数据，标注为未采集（None）以免误报未安装
    pkg_info = {
        'package': package,
        'installed': None,
        'collection_error': False,
        'version_name': None,
        'version_code': None,
        'cert_sha256': [],
        'signature_ids': [],
        'permissions': {},
        'missing_byd_permissions': [],
        'missing_location_permissions': [],
    }
    sdcard_info = {'path': DEFAULT_SDCARD_DIR, 'readable': None, 'exists': None, 'entry_count': 0, 'notable_entries': []}
    sensor_info = {
        'total_sensors': 0,
        'accelerometer_count': 0,
        'gyroscope_count': 0,
        'temperature_count': 0,
        'magnetometer_count': 0,
        'missing_temperature_blocks_stock_gyro': False,
    }
    diagnosis = evaluate_diagnosis(pkg_info, sdcard_info, sensor_info, log_info)
    return {
        'mode': 'offline_log',
        'generated_at': datetime.now().isoformat(timespec='seconds'),
        'device': {},
        'package': pkg_info,
        'sdcard': sdcard_info,
        'sensors': sensor_info,
        'logs': log_info,
        'diagnosis': diagnosis,
    }


def format_report_text(report: dict[str, Any]) -> str:
    """将脱敏后的诊断结构格式化为易读中文终端报告。"""
    diag = report['diagnosis']
    pkg = report['package']
    sd = report['sdcard']
    sen = report['sensors']
    auth = report['logs']['auth']
    lane = report['logs']['lane']

    lines = [
        '================ DiLink 3.0 车道导航无损只读诊断报告 ================',
        f"模式: {report['mode']} | 时间: {report['generated_at']}",
        f"【综合结论】[{diag['verdict']}] {diag['title']}",
    ]

    if report.get('device'):
        dev = report['device']
        lines.append(
            f"设备信息: Android {dev.get('ro.build.version.release', '?')} "
            f"(API {dev.get('ro.build.version.sdk', '?')}) | 平台={dev.get('ro.board.platform', '?')} | "
            f"系统={dev.get('apps.setting.product.outswver', '?')}"
        )

    if pkg.get('installed') is not None:
        if pkg.get('cert_sha256'):
            cert_desc = 'SHA-256:' + ', '.join(c[:16] + '...' for c in pkg['cert_sha256'])
        elif pkg.get('signature_ids'):
            cert_desc = '签名短ID(仅dumpsys摘要):' + ', '.join(pkg['signature_ids'])
        else:
            cert_desc = '未提取'
        lines.append(
            f"安装包: {pkg['package']} | 已安装={pkg['installed']} | "
            f"版本={pkg.get('version_name')} ({pkg.get('version_code')}) | 证书={cert_desc}"
        )
        byd_ok = len(BYD_COMMON_PERMISSIONS) - len(pkg.get('missing_byd_permissions', []))
        lines.append(f"BYD 基础权限: {byd_ok}/{len(BYD_COMMON_PERMISSIONS)} 已授予")

    if sd.get('readable') is not None:
        lines.append(
            f"存储目录 {sd['path']}: 可读={sd['readable']} | 条目数={sd['entry_count']} | "
            f"关键目录={sd.get('notable_entries', [])}"
        )

    if sen.get('total_sensors', 0) > 0:
        lines.append(
            f"传感器统计: 加速度计={sen['accelerometer_count']} | 陀螺仪={sen['gyroscope_count']} | "
            f"温度计={sen['temperature_count']} | 磁力计={sen['magnetometer_count']}"
        )

    lines.append(
        f"鉴权信号(已脱敏): real_vid_present={auth.get('real_vid_present')} | init_has_vid={auth.get('init_has_vid')} | "
        f"authState_real={auth['auth_state_real_values']} | "
        f"token_errors={auth['auth_token_errors']} | lnds_statuses={auth['lnds_token_statuses']}"
    )
    lines.append(
        f"车道信号: NaviDiagnosis={lane['navi_diagnosis_counts']} | "
        f"enterLane(true/false)={lane['lane_enter_true_count']}/{lane['lane_enter_false_count']}"
    )

    pos = report['logs']['positioning']
    vehicle = report['logs']['vehicle']
    lines.append(
        f"定位日志命中 PosServiceManager/k82={pos['pos_service_manager_hits']} | locType={pos['loc_types']} | "
        f"funcs={[hex(v) for v in pos['funcs']]} | laneAlgType={pos['lane_alg_types']} | "
        f"安装角来源={pos['mount_angle_source_hits']} | hasAngleRow={pos['has_angle_row_hits']}"
    )
    lines.append(
        f"车身日志命中 BydAutoSpeed={vehicle['byd_speed_log_hits']} | "
        f"VelocityPulse={vehicle['velocity_pulse_log_hits']} | "
        f"BaseSensorController={vehicle['base_sensor_controller_log_hits']}"
    )

    lines.append('--- 判定依据 ---')
    for r in diag['reasons']:
        lines.append(f'  • {sanitize_text(r)}')

    if diag['warnings']:
        lines.append('--- 环境告警 ---')
        for w in diag['warnings']:
            lines.append(f'  ! {sanitize_text(w)}')

    lines.append('--- 建议行动 ---')
    for rec in diag['recommendations']:
        lines.append(f'  -> {sanitize_text(rec)}')

    return '\n'.join(lines)


def build_arg_parser() -> argparse.ArgumentParser:
    """构造命令行参数解析器。"""
    parser = argparse.ArgumentParser(
        description='比亚迪 DiLink 3.0 车机 com.autonavi.laneguide 1 分钟无损只读诊断脚本（严格脱敏）',
    )
    parser.add_argument('--serial', help='指定 adb 设备序列号（可选）')
    parser.add_argument('--package', default=DEFAULT_PACKAGE, help=f'目标包名，默认 {DEFAULT_PACKAGE}')
    parser.add_argument('--seconds', type=int, default=DEFAULT_SECONDS, help=f'实时 logcat 采样秒数，默认 {DEFAULT_SECONDS}s（0 表示仅读当前缓冲）')
    parser.add_argument('--log-file', type=Path, help='离线解析已有日志文件路径（不执行任何 adb 命令）')
    parser.add_argument('--out', type=Path, help='可选：将脱敏后的 JSON 报告保存到本地文件')
    parser.add_argument('--json', action='store_true', help='以 JSON 格式输出诊断报告')
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)

    if args.seconds < 0:
        parser.error('--seconds 不能为负数')

    if args.log_file is not None:
        if not args.log_file.is_file():
            print(f'错误：日志文件不存在: {args.log_file}', file=sys.stderr)
            return 2
        report = collect_offline_log_report(args.log_file, package=args.package)
    else:
        adb_bin = shutil.which('adb') or 'adb'
        report = collect_live_report(
            serial=args.serial,
            package=args.package,
            seconds=args.seconds,
            adb_bin=adb_bin,
        )

    if args.out is not None:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(format_report_text(report))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
