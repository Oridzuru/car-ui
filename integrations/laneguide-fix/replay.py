#!/usr/bin/env python3
"""Android 10 AVD 真实导航回放 CLI。

复用已验证的 AVD 定位双通道注入（emu geo fix + NMEA GGA/RMC）、Intent 算路、
周期截图与脱敏信号采集流程；内置模拟器护栏，防止误操作真车或覆盖旧目录。
"""
from __future__ import annotations

from collections import Counter
import argparse
import contextlib
import dataclasses
import datetime
import functools
import json
import math
import os
import re
import shlex
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import Callable, Iterator

HERE = Path(__file__).resolve().parent
DEFAULT_ROUTES_FILE = HERE / 'routes.json'

PACKAGE = 'com.autonavi.laneguide'
REFERENCE_DIR = f'/sdcard/Android/data/{PACKAGE}/files'
REFERENCE_FILE = f'{REFERENCE_DIR}/carui-lane-replay-v1.json'
COMPONENT = 'com.autonavi.laneguide/com.byd.automap.activity.MainActivity'

EMULATOR_SERIAL_RE = re.compile(r'^emulator-\d+$')
THREADTIME_RE = re.compile(
    r'^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+(\d+)\s+[VDIWEFA]\s+([^:]+?)\s*:\s*(.*)$'
)
ROAD_LANE_SHOWN_RE = re.compile(r'\bshown lanes=(\d+) recommended=(\d+)\b')
ROAD_LANE_HIDDEN_RE = re.compile(r'\bhidden\b')
REPLAY_LANE_RE = re.compile(r'\breplay lane=([1-9]\d?) count=([1-9]\d?)\b')
LANE_AUTH_RE = re.compile(r'\bonAuthcarTokenError status:-1 errorCode:10028\b')
LNDS_SID_RE = re.compile(r'"sid"\s*:\s*"lnds"')

# 严格白名单：仅提取脱敏后的导航/车道/鉴权错误片段，绝不保留整行原始 logcat 或凭据标识
SIGNAL_WHITELIST_RE = re.compile(
    r'(?:'
    r'\benterLaneChanged\b[\s:,()]{0,8}enterLane:\s*(?:true|false)'
    r'|\bLNDSDataDistance:[-\d.]+\s+showLane:(?:true|false)\s+LaneStatus:\d+'
    r'|\bonLanePositionStatus#LanePositionStatus:\d+'
    r'|\bonLaneStatus\s+enter:(?:true|false)\s+status:\d+'
    r'|\bentLaneSetting:(?:true|false)'
    r'|\bonUpdateNaviDiagnosis:\d+\s+\d+'
    r'|\bnaviDiagnosisState:\d+'
    r'|\battachMapView(?::\w+|=(?:true|false))'
    r'|\bauthState real=-?\d+'
    r'|\bpermissions\.size\(\) == 0\s+mNetworkStatus:\d+'
    r'|\bonShowNaviLaneInfo backLane = \[[-0-9, ]*\](?:, (?:frontLane|backLaneType|frontLaneType|optimalLane) = \[[-0-9, ]*\])*'
    r'|\bdriveDis = \d+'
    r'|\bonHideNaviLaneInfo\b'
    r'|\bonNaviArrive:\d+,\d+'
    r'|\bshowLaneInfo E java\.lang\.ClassNotFoundException: com\.autosdk\.sr\.SDSRUtils'
    r'|\bFATAL EXCEPTION\b'
    r'|\bonNewRouteError:\s*type=\d+,errorCode=\d+'
    r'|\b(?:routeRemainDist|remainDist|finishDist):\d+'
    r'|\bisEnterDnp:(?:false|true)'
    r'|\bsdkInLane:(?:false|true)'
    r'|"errorCode":\s*10028\b'
    r'|"sid":\s*"lnds"'
    r'|"status":\s*-1'
    r'|/lnds/tile/last_version'
    r'|\bNaviFragment\b'
    r'|updateGreenWaveCarSpeed:(?:maxSpeed=[-\d]+,minSpeed=[-\d]+,lightCount=[-\d]+|NULL|false)'
    r'|\[onUpdateGreenWaveCarSpeed\]'
    r'|\[onUpdateTrafficLightCountdown\]'
    r'|\bTrafficLightCountdown dir:[-\d]+'
    r'|\bisGreenWaveMode:(?:true|false)'
    r')'
)

GPS_LOCATION_RE = re.compile(
    r'gps:\s*Location\[gps\s+([-\d.]+),([-\d.]+)\b.*?\bvel=([-\d.]+)\s+bear=([-\d.]+)'
)

RunnerFn = Callable[[list[str]], bytes]


@dataclasses.dataclass(frozen=True)
class RoutePreset:
    """单条预设回放路线与默认驾驶参数。"""

    key: str
    label: str
    road_name: str
    osrm_step_index: int
    distance_m: float
    default_offset_m: float
    default_speed_mps: float
    default_seconds: int
    route_uri: str
    coordinates: tuple[tuple[float, float], ...]


@dataclasses.dataclass(frozen=True)
class SignalEvent:
    """脱敏后的单条白名单信号事件。"""

    timestamp: str
    tid: str
    text: str


def load_routes(path: Path = DEFAULT_ROUTES_FILE) -> dict[str, RoutePreset]:
    """加载仓库内置的紧凑 OSRM 轨迹配置。"""
    payload = json.loads(path.read_text(encoding='utf-8'))
    presets: dict[str, RoutePreset] = {}
    for key, item in payload['routes'].items():
        coords = tuple((float(lon), float(lat)) for lon, lat in item['coordinates'])
        presets[key] = RoutePreset(
            key=key,
            label=str(item['label']),
            road_name=str(item['road_name']),
            osrm_step_index=int(item['osrm_step_index']),
            distance_m=float(item['distance_m']),
            default_offset_m=float(item['default_offset_m']),
            default_speed_mps=float(item['default_speed_mps']),
            default_seconds=int(item['default_seconds']),
            route_uri=str(item['route_uri']),
            coordinates=coords,
        )
    return presets


def validate_emulator_serial(serial: str) -> str:
    """仅放行 emulator-N 格式的模拟器序列号，拒绝真机与非法注入字符。"""
    if not isinstance(serial, str) or not EMULATOR_SERIAL_RE.fullmatch(serial):
        raise ValueError(f'仅允许 emulator-N 模拟器序列号，已拒绝: {serial!r}')
    return serial


def default_adb_runner(argv: list[str]) -> bytes:
    """以显式 argv 列表执行 ADB 命令（禁用 shell 解析，隔离 ANDROID_SERIAL）。"""
    env = os.environ.copy()
    env.pop('ANDROID_SERIAL', None)
    return subprocess.check_output(argv, env=env, timeout=45)


def adb_argv(serial: str, *args: object) -> list[str]:
    """构造强制显式带 -s <serial> 的 ADB 参数列表。"""
    validate_emulator_serial(serial)
    return ['adb', '-s', serial, *(str(a) for a in args)]


def ensure_emulator_target(serial: str, runner: RunnerFn = default_adb_runner) -> None:
    """检查目标设备的 ro.kernel.qemu 必须为 1，防止误操作真车。"""
    validate_emulator_serial(serial)
    out = runner(adb_argv(serial, 'shell', 'getprop', 'ro.kernel.qemu'))
    qemu_flag = out.decode('utf-8', errors='replace').strip()
    if qemu_flag != '1':
        raise RuntimeError(
            f'设备 {serial} 的 ro.kernel.qemu={qemu_flag!r}，非 Android 模拟器环境，已中止操作'
        )


def prepare_output_dir(out_dir: Path | str) -> Path:
    """原子创建全新输出目录；若路径已存在则拒绝覆盖。"""
    target = Path(out_dir)
    if target.exists():
        raise FileExistsError(f'输出目录已存在，拒绝覆盖旧记录: {target}')
    target.mkdir(parents=True, exist_ok=False)
    return target


def interpolate_point(
    coords: tuple[tuple[float, float], ...] | list[tuple[float, float]],
    distance_m: float,
) -> tuple[float, float, float]:
    """按沿线累计距离线性插值经纬度并计算正北顺时针航向角（度）。"""
    if not coords:
        raise ValueError('轨迹坐标列表不能为空')
    remaining = max(0.0, float(distance_m))
    last_bearing = 270.0
    for (x0, y0), (x1, y1) in zip(coords, coords[1:]):
        dx = (x1 - x0) * 111195.0 * math.cos(math.radians(y0))
        dy = (y1 - y0) * 111195.0
        length = math.hypot(dx, dy)
        if length <= 0.0:
            continue
        last_bearing = math.degrees(math.atan2(dx, dy)) % 360.0
        if remaining < length:
            ratio = remaining / length
            return x0 + (x1 - x0) * ratio, y0 + (y1 - y0) * ratio, last_bearing
        remaining -= length
    end_lon, end_lat = coords[-1]
    return end_lon, end_lat, last_bearing


def shift_position(
    point: tuple[float, float, float], elapsed: float,
) -> tuple[float, float, float]:
    """按道路航向向右为正，以 8 秒平滑跨越 3.6 米，保留道路航向。"""
    def transition(start: float) -> float:
        t = min(1.0, max(0.0, (elapsed - start) / 8.0))
        return t * t * (3.0 - 2.0 * t)

    offset = 3.6 * (1 - transition(8) - transition(24) + transition(40))
    lon, lat, bearing = point
    angle = math.radians(bearing)
    east = offset * math.cos(angle)
    north = -offset * math.sin(angle)
    return (lon + east / (111195.0 * math.cos(math.radians(lat))),
            lat + north / 111195.0, bearing)


def format_nmea_degree(value: float, deg_width: int = 2) -> str:
    """将十进制度格式化为 NMEA ddmm.mmmmm / dddmm.mmmmm 字符串。"""
    abs_val = abs(value)
    deg = int(abs_val)
    minutes = (abs_val - deg) * 60.0
    return f'{deg:0{deg_width}d}{minutes:08.5f}'


def build_nmea_sentence(body: str) -> str:
    """为 NMEA 句体计算 XOR 校验和并封装为完整语句。"""
    checksum = functools.reduce(int.__xor__, body.encode('ascii'), 0)
    return f'${body}*{checksum:02X}'


def build_nmea_pair(
    lon: float,
    lat: float,
    speed_mps: float,
    bearing_deg: float,
    utc_now: datetime.datetime | None = None,
) -> tuple[str, str]:
    """构造 AVD 定位注入使用的 GPGGA 与 GPRMC 双句（与实测流程保持一致）。"""
    now = utc_now or datetime.datetime.now(datetime.timezone.utc)
    hhmmss = now.strftime('%H%M%S') + '.00'
    lat_hemi = 'N' if lat >= 0 else 'S'
    lon_hemi = 'E' if lon >= 0 else 'W'
    lat_str = format_nmea_degree(lat, deg_width=2)
    lon_str = format_nmea_degree(lon, deg_width=3)
    gga = build_nmea_sentence(
        f'GPGGA,{hhmmss},{lat_str},{lat_hemi},{lon_str},{lon_hemi},1,10,0.8,12.0,M,0.0,M,,'
    )
    # API 29 ranchu consumes this field as m/s: 20.0 gives Location.vel=20.0,
    # while converting to 38.88 knots incorrectly produced 38.88 m/s in dumpsys.
    # This sentence is for the AVD console only, not a physical GNSS receiver.
    rmc = build_nmea_sentence(
        f'GPRMC,{hhmmss},A,{lat_str},{lat_hemi},{lon_str},{lon_hemi},'
        f'{speed_mps:.2f},{bearing_deg:.2f},{now.strftime("%d%m%y")},,,A'
    )
    return gga, rmc


def parse_gps_sample(dumpsys_text: str, elapsed_s: int) -> dict[str, float | int] | None:
    """从 dumpsys location 输出中白名单提取脱敏 GPS 数值摘要。"""
    for line in dumpsys_text.splitlines():
        match = GPS_LOCATION_RE.search(line)
        if match:
            return {
                'elapsed_s': elapsed_s,
                'lat': float(match.group(1)),
                'lon': float(match.group(2)),
                'speed_mps': float(match.group(3)),
                'bearing_deg': float(match.group(4)),
            }
    return None


def extract_whitelisted_signals(
    logcat_text: str,
    since_timestamp: str | None = None,
) -> list[SignalEvent]:
    """从 threadtime logcat 中按严格白名单提取脱敏导航信号并执行本轮时间过滤。"""
    events: list[SignalEvent] = []
    for raw_line in logcat_text.splitlines():
        row = THREADTIME_RE.match(raw_line)
        if not row:
            continue
        timestamp, _pid, tid, tag, message = row.groups()
        if since_timestamp and timestamp < since_timestamp:
            continue

        clean_tag = tag.strip()
        if clean_tag == 'RoadLaneView':
            shown = ROAD_LANE_SHOWN_RE.search(message)
            replay = REPLAY_LANE_RE.search(message)
            if replay and int(replay[1]) <= int(replay[2]):
                events.append(SignalEvent(timestamp, tid, f'RoadLaneView: {replay[0]}'))
            elif shown:
                events.append(
                    SignalEvent(
                        timestamp=timestamp,
                        tid=tid,
                        text=f'RoadLaneView: shown lanes={shown.group(1)} recommended={shown.group(2)}',
                    )
                )
            elif ROAD_LANE_HIDDEN_RE.search(message):
                events.append(SignalEvent(timestamp=timestamp, tid=tid, text='RoadLaneView: hidden'))
            continue

        if clean_tag == 'PortableLaneRecovery':
            retry = re.search(r'\blane online event dispatched; attempt=\d+\b', message)
            if retry:
                events.append(SignalEvent(timestamp, tid, retry[0]))
            continue

        auth = LANE_AUTH_RE.search(message)
        if auth and clean_tag == 'LaneAosManager':
            events.append(SignalEvent(timestamp, tid, f'LaneAosManager: {auth[0]}'))
        for hit in SIGNAL_WHITELIST_RE.finditer(message):
            text = hit[0].strip()
            if text.startswith('"errorCode":') and LNDS_SID_RE.search(message):
                text = 'LNDS ' + text
            events.append(SignalEvent(timestamp, tid, text))
    return events


def format_signals_text(events: list[SignalEvent]) -> str:
    """将脱敏信号事件格式化为可读文本行。"""
    if not events:
        return ''
    return '\n'.join(f'{e.timestamp} {e.tid} {e.text}' for e in events) + '\n'


def summarize_signals(events: list[SignalEvent]) -> dict:
    """按原生车道级、标准车道回调与推荐车道视图三路独立统计，客观呈现不夸大。"""
    enter_lane_true = 0
    enter_lane_false = 0
    sdk_in_lane_true = 0
    lnds_show_lane_true = 0
    lnds_distance_events = 0
    lnds_error_10028 = 0
    lane_aos_error_10028 = 0
    emulated_lanes: list[int] = []

    refine_diagnosis = 0
    on_show_navi_lane = 0
    on_hide_navi_lane = 0

    road_lane_shown = 0
    road_lane_hidden = 0
    road_lane_samples: list[dict[str, int]] = []
    seen_road_samples: set[tuple[int, int]] = set()

    finish_dist_max: int | None = None
    remain_first: int | None = None
    remain_last: int | None = None
    fatal_exceptions = 0
    green_wave_active = 0
    green_wave_callbacks = 0
    traffic_light_callbacks = 0
    green_wave_samples: list[str] = []

    for event in events:
        text = event.text
        if text.startswith('RoadLaneView: '):
            shown = ROAD_LANE_SHOWN_RE.search(text)
            replay = REPLAY_LANE_RE.search(text)
            if replay:
                lane = int(replay[1])
                if not emulated_lanes or lane != emulated_lanes[-1]:
                    emulated_lanes.append(lane)
            elif shown:
                road_lane_shown += 1
                pair = (int(shown.group(1)), int(shown.group(2)))
                if pair not in seen_road_samples:
                    seen_road_samples.add(pair)
                    road_lane_samples.append({'lanes': pair[0], 'recommended': pair[1]})
            elif text == 'RoadLaneView: hidden':
                road_lane_hidden += 1
            continue

        if text.startswith('enterLaneChanged'):
            if text.endswith('true'):
                enter_lane_true += 1
            elif text.endswith('false'):
                enter_lane_false += 1
        elif text == 'sdkInLane:true':
            sdk_in_lane_true += 1
        elif text.startswith('LNDSDataDistance:'):
            lnds_distance_events += 1
            if 'showLane:true' in text:
                lnds_show_lane_true += 1
        elif text.startswith('LNDS "errorCode":'):
            lnds_error_10028 += 1
        elif text.startswith('LaneAosManager: onAuthcarTokenError'):
            lane_aos_error_10028 += 1
        elif text.startswith('onShowNaviLaneInfo'):
            on_show_navi_lane += 1
        elif text == 'onHideNaviLaneInfo':
            on_hide_navi_lane += 1
        elif text.startswith('onUpdateNaviDiagnosis:1 '):
            refine_diagnosis += 1
        elif text.startswith(('finishDist:', 'driveDis = ')):
            val = int(re.split('[:=]', text)[1])
            finish_dist_max = val if finish_dist_max is None else max(finish_dist_max, val)
        elif text.startswith('routeRemainDist:'):
            val = int(text.split(':', 1)[1])
            if remain_first is None:
                remain_first = val
            remain_last = val
        elif text == 'FATAL EXCEPTION':
            fatal_exceptions += 1
        elif text.startswith('updateGreenWaveCarSpeed:maxSpeed='):
            green_wave_active += 1
            if text not in green_wave_samples and len(green_wave_samples) < 8:
                green_wave_samples.append(text)
        elif text in ('[onUpdateGreenWaveCarSpeed]', 'isGreenWaveMode:true'):
            green_wave_callbacks += 1
        elif text.startswith(('[onUpdateTrafficLightCountdown]', 'TrafficLightCountdown dir:')):
            traffic_light_callbacks += 1

    # Count actual UI transitions separately from SDK state, map data and position.
    native_active = enter_lane_true > 0
    return {
        'total_whitelisted_events': len(events),
        'emulated_lanes': emulated_lanes,
        'compat_network_retry_events': sum(
            event.text.startswith('lane online event dispatched;') for event in events
        ),
        'native_lane_level': {
            'active': native_active,
            'refine_diagnosis_count': refine_diagnosis,
            'enter_lane_true_count': enter_lane_true,
            'enter_lane_false_count': enter_lane_false,
            'sdk_in_lane_true_count': sdk_in_lane_true,
            'lnds_show_lane_true_count': lnds_show_lane_true,
            'lnds_data_distance_events': lnds_distance_events,
            'lnds_auth_error_10028_count': lnds_error_10028,
            'lane_aos_auth_error_10028_count': lane_aos_error_10028,
        },
        'standard_lane_guidance': {
            'on_show_navi_lane_info_count': on_show_navi_lane,
            'on_hide_navi_lane_info_count': on_hide_navi_lane,
        },
        'recommended_lane_overlay': {
            'shown_count': road_lane_shown,
            'hidden_count': road_lane_hidden,
            'samples': road_lane_samples,
        },
        'navigation_progress': {
            'finish_dist_max_m': finish_dist_max,
            'route_remain_dist_first_m': remain_first,
            'route_remain_dist_last_m': remain_last,
            'fatal_exception_count': fatal_exceptions,
        },
        'green_wave_and_traffic_light': {
            'green_wave_active_count': green_wave_active,
            'green_wave_callback_count': green_wave_callbacks,
            'traffic_light_countdown_count': traffic_light_callbacks,
            'green_wave_samples': green_wave_samples,
        },
    }


def _resolve_pid(serial: str, runner: RunnerFn) -> int:
    raw = runner(adb_argv(serial, 'shell', 'pidof', PACKAGE)).decode('utf-8', errors='replace').strip()
    tokens = [tok for tok in raw.split() if tok.isdigit()]
    if not tokens:
        raise RuntimeError(f'未能获取 {PACKAGE} 进程 PID（pidof 返回 {raw!r}）')
    return int(tokens[0])


def _read_device_timestamp(serial: str, runner: RunnerFn) -> str | None:
    try:
        raw = runner(
            adb_argv(serial, 'shell', 'date', shlex.quote('+%m-%d %H:%M:%S.%3N'))
        ).decode('utf-8', errors='replace').strip()
    except Exception:
        return None
    if re.fullmatch(r'\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3}', raw):
        return raw
    return None


@contextlib.contextmanager
def _temporary_reference(
    serial: str, runner: RunnerFn, route: RoutePreset, ttl: int,
) -> Iterator[None]:
    """仅在通过模拟器及输出目录检查后使用，目录和文件名均为固定常量。"""
    if not 2 <= len(route.coordinates) <= 512 or any(
        not (abs(lon) <= 180 and abs(lat) < 90) for lon, lat in route.coordinates
    ):
        raise ValueError('模拟器参考线坐标无效')
    now = runner(adb_argv(serial, 'shell', 'date', '+%s')).strip()
    if not now.isdigit() or int(now) <= 0:
        raise RuntimeError('无法读取模拟器时间，拒绝写入参考线')
    payload = json.dumps(
        {'expires': int(now) + ttl, 'coordinates': route.coordinates},
        separators=(',', ':'), allow_nan=False,
    ).encode('ascii')
    if len(payload) > 32768:
        raise ValueError('模拟器参考线超过 32 KiB')

    with tempfile.NamedTemporaryFile(suffix='.json') as local:
        local.write(payload)
        local.flush()
        # Android sh 的 noclobber 独占创建，已有文件或符号链接均须保留。
        runner(adb_argv(serial, 'shell',
                        f'mkdir -p {REFERENCE_DIR} && test -w {REFERENCE_DIR} && '
                        f'test ! -e {REFERENCE_FILE} && test ! -L {REFERENCE_FILE} && '
                        f'set -C && : > {REFERENCE_FILE}'))
        try:
            runner(adb_argv(serial, 'push', local.name, REFERENCE_FILE))
            yield
        finally:
            runner(adb_argv(serial, 'shell', 'rm', '-f', REFERENCE_FILE))


def run_replay(
    *,
    serial: str,
    route_name: str,
    out_dir: Path | str,
    seconds: int | None = None,
    speed: float | None = None,
    offset: float | None = None,
    shot_interval: int = 8,
    warmup_seconds: int = 9,
    plan_wait: float = 3.0,
    start_wait: float = 9.0,
    skip_launch: bool = False,
    lane_changes: bool = False,
    routes_file: Path = DEFAULT_ROUTES_FILE,
    runner: RunnerFn = default_adb_runner,
    sleep_fn: Callable[[float], None] = time.sleep,
    monotonic_fn: Callable[[], float] = time.monotonic,
) -> dict:
    """执行一次完整的 AVD 导航轨迹回放，输出截图、脱敏信号与结构化汇总。"""
    validate_emulator_serial(serial)
    routes = load_routes(routes_file)
    if route_name not in routes:
        raise ValueError(f'未知路线 {route_name!r}，可选: {sorted(routes)}')
    route = routes[route_name]

    run_seconds = route.default_seconds if seconds is None else int(seconds)
    run_speed = route.default_speed_mps if speed is None else float(speed)
    run_offset = route.default_offset_m if offset is None else float(offset)

    if run_seconds <= 0:
        raise ValueError(f'--seconds 必须大于 0，当前为 {run_seconds}')
    if not math.isfinite(run_speed) or run_speed <= 0:
        raise ValueError(f'--speed 必须大于 0，当前为 {run_speed}')
    if not math.isfinite(run_offset) or run_offset < 0:
        raise ValueError(f'--offset 不能为负数，当前为 {run_offset}')
    if shot_interval <= 0:
        raise ValueError(f'--shot-interval 必须大于 0，当前为 {shot_interval}')
    if warmup_seconds < 0 or not all(math.isfinite(t) and t >= 0 for t in (plan_wait, start_wait)):
        raise ValueError('等待参数必须是非负有限数')

    # 1. 安全护栏：先验模拟器身份，再原子创建新输出目录（拒绝覆盖旧目录）
    ensure_emulator_target(serial, runner)
    folder = prepare_output_dir(out_dir)

    def send_fix(point: tuple[float, float, float], vel_mps: float) -> None:
        lon, lat, bearing = point
        runner(adb_argv(serial, 'emu', 'geo', 'fix', f'{lon:.7f}', f'{lat:.7f}', 15, 11, float(vel_mps)))
        for sentence in build_nmea_pair(lon, lat, float(vel_mps), bearing):
            runner(adb_argv(serial, 'emu', 'geo', 'nmea', sentence))

    def capture_shot(name: str) -> str:
        filename = f'{name}.png'
        (folder / filename).write_bytes(runner(adb_argv(serial, 'exec-out', 'screencap', '-p')))
        return filename

    def position(elapsed: int) -> tuple[float, float, float]:
        point = interpolate_point(route.coordinates, run_offset + elapsed * run_speed)
        return shift_position(point, elapsed) if lane_changes else point

    shots: list[str] = []
    gps_samples: list[dict[str, float | int]] = []
    start_point = position(0)
    last_point = start_point
    since_ts = _read_device_timestamp(serial, runner)
    pid: int | None = None

    reference = contextlib.nullcontext()
    if lane_changes:
        startup = 0 if skip_launch else warmup_seconds + math.ceil(plan_wait + start_wait)
        ttl = min(900, run_seconds + startup + 60)
        reference = _temporary_reference(serial, runner, route, ttl)

    with reference:
        # 2. 冷启动 + 本轮日志隔离 + 算路
        if not skip_launch:
            runner(adb_argv(serial, 'shell', 'am', 'force-stop', PACKAGE))
            since_ts = _read_device_timestamp(serial, runner) or since_ts
            send_fix(start_point, 0.0)
            runner(adb_argv(serial, 'shell', 'am', 'start', '-W', '-n', COMPONENT))
            for _ in range(warmup_seconds):
                send_fix(start_point, 0.0)
                sleep_fn(0.94)
            # adb shell 会交由远端 sh 解析参数，单引号保护 URI 中的 & 参数分隔符
            runner(
                adb_argv(
                    serial,
                    'shell',
                    'am',
                    'start',
                    '-W',
                    '-n',
                    COMPONENT,
                    '-a',
                    'android.intent.action.VIEW',
                    '-d',
                    shlex.quote(route.route_uri),
                )
            )
            if plan_wait > 0:
                sleep_fn(plan_wait)
            shots.append(capture_shot('plan'))
            if start_wait > 0:
                sleep_fn(start_wait)
            shots.append(capture_shot('start'))

        pid = _resolve_pid(serial, runner)

        # The Android log buffer can wrap before the end of even a two-minute
        # drive. Keep only parsed signals. Use occurrence counts to retain two
        # genuine callbacks with identical millisecond, thread and text.
        events: list[SignalEvent] = []
        seen: Counter[SignalEvent] = Counter()

        def collect_signals() -> None:
            try:
                raw = runner(adb_argv(serial, 'logcat', f'--pid={pid}', '-d', '-v', 'threadtime'))
            except (OSError, subprocess.SubprocessError) as exc:
                raise RuntimeError('无法读取本次进程日志，不能判定结果') from exc
            batch = extract_whitelisted_signals(raw.decode('utf-8', errors='replace'), since_ts)
            counts: Counter[SignalEvent] = Counter()
            for event in batch:
                counts[event] += 1
                if counts[event] > seen[event]:
                    events.append(event)
            for event, count in counts.items():
                seen[event] = max(seen[event], count)
            events.sort(key=lambda event: event.timestamp)
            (folder / 'signals.txt').write_text(format_signals_text(events), encoding='utf-8')

        collect_signals()
        # 3. 定时轨迹驱动 + 每 8s 截图 + finally 强制归零停稳与脱敏信号落盘
        t0 = monotonic_fn()
        result: dict = {}
        try:
            for idx in range(run_seconds + 1):
                point = position(idx)
                last_point = point
                send_fix(point, run_speed)
                if idx and idx % 45 == 0:
                    collect_signals()
                if idx >= 1 and (idx - 1) % shot_interval == 0:
                    shots.append(capture_shot(f'{idx:03d}'))
                    # The first fix can still have zero bearing until the RMC
                    # reaches the emulator. Sample late within the same tick.
                    sleep_fn(max(0.0, t0 + idx + 0.82 - monotonic_fn()))
                    loc_text = runner(adb_argv(serial, 'shell', 'dumpsys', 'location')).decode(
                        'utf-8', errors='replace'
                    )
                    sample = parse_gps_sample(loc_text, idx)
                    if sample is not None:
                        gps_samples.append(sample)
                sleep_fn(max(0.0, t0 + idx + 1 - monotonic_fn()))
        finally:
            # 无论正常完成还是异常中断，必须先将模拟车速归零
            try:
                send_fix(last_point, 0.0)
            finally:
                try:
                    shots.append(capture_shot('end'))
                except Exception:
                    pass
                if pid is not None:
                    collect_signals()
                    result = {
                        'serial': serial,
                        'route': route.key,
                        'route_label': route.label,
                        'osrm_step_index': route.osrm_step_index,
                        'offset_m': run_offset,
                        'speed_mps': run_speed,
                        'seconds': run_seconds,
                        'shot_interval_s': shot_interval,
                        'skip_launch': skip_launch,
                        'lane_changes': lane_changes,
                        'pid': pid,
                        'since_timestamp': since_ts,
                        'screenshots': shots,
                        'gps_samples': gps_samples,
                        'signals': summarize_signals(events),
                    }
                    (folder / 'summary.json').write_text(
                        json.dumps(result, ensure_ascii=False, indent=2) + '\n',
                        encoding='utf-8',
                    )
    return result


def build_arg_parser() -> argparse.ArgumentParser:
    """构建命令行参数解析器。"""
    parser = argparse.ArgumentParser(
        prog='replay.py',
        description='Android 10 AVD 真实导航轨迹回放与脱敏信号采集工具（仅允许 emulator-N）。',
    )
    parser.add_argument(
        '--serial',
        required=True,
        help='目标模拟器序列号，必须为 emulator-N（如 emulator-5580），且会检查 ro.kernel.qemu=1',
    )
    route_choices = tuple(sorted(load_routes()))
    parser.add_argument(
        '--route',
        required=True,
        choices=route_choices,
        help='预设轨迹（来自 routes.json，含深圳 g4/north 及东莞-广州城区与高速 dg_urban/gz_urban/dg_gz_g4/dg_gz_s3）',
    )
    parser.add_argument(
        '--out',
        required=True,
        type=Path,
        help='新建输出目录（若已存在则直接拒绝，防止覆盖旧记录）',
    )
    parser.add_argument(
        '--seconds',
        type=int,
        default=None,
        help='回放时长（秒），省略时采用所选路线默认值（g4=126，north=108）',
    )
    parser.add_argument(
        '--speed',
        type=float,
        default=None,
        help='模拟车速（m/s），省略时采用所选路线默认值（g4=25.0，north=20.0）',
    )
    parser.add_argument(
        '--offset',
        type=float,
        default=None,
        help='轨迹起始偏移（米），省略时采用所选路线默认值（g4=850.0，north=620.0）',
    )
    parser.add_argument(
        '--shot-interval',
        type=int,
        default=8,
        help='驱动阶段截图间隔秒数（默认 8）',
    )
    parser.add_argument(
        '--warmup-seconds',
        type=int,
        default=9,
        help='冷启动后发起算路前的起点定位预热秒数（默认 9）',
    )
    parser.add_argument(
        '--plan-wait',
        type=float,
        default=3.0,
        help='算路 Intent 发出后截 plan.png 的等待秒数（默认 3.0）',
    )
    parser.add_argument(
        '--start-wait',
        type=float,
        default=9.0,
        help='截 plan.png 后等待自动进入导航并截 start.png 的秒数（默认 9.0）',
    )
    parser.add_argument(
        '--lane-changes',
        action='store_true',
        help='仅限模拟器，临时提供 OSRM 参考线，并在 GPS 轨迹中模拟横向变道',
    )
    parser.add_argument(
        '--skip-launch',
        action='store_true',
        help='跳过 force-stop 与算路启动，直接在当前导航进程续跑（仍强制模拟器校验与 --pid 过滤）',
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    """CLI 入口。"""
    parser = build_arg_parser()
    args = parser.parse_args(argv)
    try:
        summary = run_replay(
            serial=args.serial,
            route_name=args.route,
            out_dir=args.out,
            seconds=args.seconds,
            speed=args.speed,
            offset=args.offset,
            shot_interval=args.shot_interval,
            warmup_seconds=args.warmup_seconds,
            plan_wait=args.plan_wait,
            start_wait=args.start_wait,
            skip_launch=args.skip_launch,
            lane_changes=args.lane_changes,
        )
    except (ValueError, FileExistsError, RuntimeError, subprocess.CalledProcessError) as exc:
        print(f'ERROR: {exc}', file=sys.stderr)
        return 2
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
