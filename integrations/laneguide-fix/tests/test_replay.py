"""针对 Android 10 AVD 导航回放 CLI 的单元测试（纯离线 Mock，不触碰真实 ADB/模拟器）。"""
from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE))

import replay  # noqa: E402


class RouteDataAndGeometryTest(unittest.TestCase):
    """验证紧凑 OSRM 轨迹数据、ODbL 归属与插值/NMEA 计算。"""

    def test_lane_changes_shift_coordinates_but_never_send_a_lane_number(self):
        start = (114.0, 22.0, 0)
        right = replay.shift_position(start, 0)
        self.assertGreater(right[0], start[0])
        self.assertEqual(start, replay.shift_position(start, 21))
        self.assertLess(replay.shift_position(start, 34)[0], start[0])
        self.assertEqual(start, replay.shift_position(start, 52))
        self.assertAlmostEqual(22 + 3.6 / 111195, replay.shift_position((114, 22, 270), 0)[1])

    def test_lateral_motion_holds_between_three_smooth_transitions(self):
        eastbound = (114.0, 22.0, 90)
        for elapsed, offset in [(0, 3.6), (8, 3.6), (10, 3.0375), (12, 1.8),
                                (16, 0), (24, 0), (28, -1.8), (32, -3.6),
                                (40, -3.6), (44, -1.8), (48, 0), (120, 0)]:
            lon, lat, bearing = replay.shift_position(eastbound, elapsed)
            self.assertAlmostEqual(offset, (22 - lat) * 111195)
            self.assertEqual((114, 90), (lon, bearing))

    def test_routes_json_contains_attribution_and_expected_presets(self) -> None:
        raw = json.loads((HERE / 'routes.json').read_text(encoding='utf-8'))
        attribution = raw.get('attribution', '')
        self.assertIn('OpenStreetMap contributors', attribution)
        self.assertIn('ODbL', attribution)

        routes = replay.load_routes()
        self.assertIn('g4', routes)
        self.assertIn('north', routes)

        g4 = routes['g4']
        self.assertEqual(8, g4.osrm_step_index)
        self.assertEqual(850.0, g4.default_offset_m)
        self.assertEqual(25.0, g4.default_speed_mps)
        self.assertEqual(126, g4.default_seconds)
        self.assertIn('dlat=22.63330&dlon=113.81710&dname=Airport&dev=0', g4.route_uri)
        self.assertEqual(95, len(g4.coordinates))

        north = routes['north']
        self.assertEqual(3, north.osrm_step_index)
        self.assertEqual(620.0, north.default_offset_m)
        self.assertEqual(20.0, north.default_speed_mps)
        self.assertIn('dlat=22.54221&dlon=113.94123&dname=SciencePark&dev=0', north.route_uri)
        self.assertEqual(139, len(north.coordinates))

    def test_interpolate_point_tracks_distance_and_bearing(self) -> None:
        coords = [(114.000000, 22.500000), (114.000000, 22.501000)]
        lon0, lat0, bearing0 = replay.interpolate_point(coords, 0.0)
        self.assertAlmostEqual(114.0, lon0, places=6)
        self.assertAlmostEqual(22.5, lat0, places=6)
        self.assertAlmostEqual(0.0, bearing0, places=2)

        lon_mid, lat_mid, bearing_mid = replay.interpolate_point(coords, 55.5975)
        self.assertAlmostEqual(114.0, lon_mid, places=6)
        self.assertAlmostEqual(22.5005, lat_mid, places=4)
        self.assertAlmostEqual(0.0, bearing_mid, places=2)

        lon_end, lat_end, bearing_end = replay.interpolate_point(coords, 99999.0)
        self.assertAlmostEqual(114.0, lon_end, places=6)
        self.assertAlmostEqual(22.501, lat_end, places=6)
        self.assertAlmostEqual(0.0, bearing_end, places=2)

    def test_nmea_sentence_checksum_and_pair_format(self) -> None:
        dt = datetime(2026, 12, 16, 15, 3, 20, tzinfo=timezone.utc)
        gga, rmc = replay.build_nmea_pair(114.000781, 22.545127, 25.0, 282.92, utc_now=dt)
        self.assertTrue(gga.startswith('$GPGGA,150320.00,'))
        self.assertTrue(rmc.startswith('$GPRMC,150320.00,A,'))
        self.assertIn(',25.00,282.92,161226,,,A*', rmc)
        for sentence in (gga, rmc):
            body, checksum = sentence[1:].split('*')
            expected = 0
            for b in body.encode('ascii'):
                expected ^= b
            self.assertEqual(f'{expected:02X}', checksum)


class SafetyGuardTest(unittest.TestCase):
    """验证模拟器序列号校验、ro.kernel.qemu=1 强校验与目录防覆盖。"""

    def test_validate_emulator_serial(self) -> None:
        self.assertEqual('emulator-5580', replay.validate_emulator_serial('emulator-5580'))
        self.assertEqual('emulator-5554', replay.validate_emulator_serial('emulator-5554'))
        for bad in (
            '',
            'R5CN123456',
            '127.0.0.1:5555',
            'emulator-abc',
            'emulator-5580;id',
            'my-emulator-5580',
            'emulator-',
        ):
            with self.assertRaises(ValueError, msg=f'应当拒绝非法 serial: {bad!r}'):
                replay.validate_emulator_serial(bad)

    def test_ensure_emulator_target_requires_qemu_1(self) -> None:
        calls: list[list[str]] = []

        def fake_runner(argv: list[str]) -> bytes:
            calls.append(list(argv))
            return b'1\n'

        replay.ensure_emulator_target('emulator-5580', fake_runner)
        self.assertEqual(
            [['adb', '-s', 'emulator-5580', 'shell', 'getprop', 'ro.kernel.qemu']],
            calls,
        )

        for bad_prop in (b'0\n', b'\n', b'10\n', b'true\n'):
            with self.assertRaises(RuntimeError):
                replay.ensure_emulator_target('emulator-5580', lambda _argv, out=bad_prop: out)

    def test_prepare_output_dir_refuses_existing_directory_or_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            existing_dir = Path(tmp) / 'already_exists'
            existing_dir.mkdir()
            with self.assertRaises(FileExistsError):
                replay.prepare_output_dir(existing_dir)

            existing_file = Path(tmp) / 'file_exists'
            existing_file.write_text('keep', encoding='utf-8')
            with self.assertRaises(FileExistsError):
                replay.prepare_output_dir(existing_file)

            fresh = Path(tmp) / 'nested' / 'run_01'
            created = replay.prepare_output_dir(fresh)
            self.assertTrue(created.is_dir())


class SignalSanitizationAndSummaryTest(unittest.TestCase):
    """验证白名单脱敏过滤、本轮时间隔离以及原生/推荐结果严格区分。"""

    SAMPLE_LOGCAT = '\n'.join([
        '12-16 23:02:59.000  3064  3064 I RoadLaneView: shown lanes=4 recommended=2',
        '12-16 23:03:16.902  3064  3116 E HttpClient: {"errorCode": 10028, "sid": "lnds", "status": -1, "token": "SECRET_TOKEN_123", "vin": "LC0C123456789"} url=https://example/lnds/tile/last_version?diu=IMEI861234567',
        '12-16 23:03:36.359  3064  3234 I LaneMgr : LNDSDataDistance:-1.0  showLane:false LaneStatus:1 deviceId=DEV999',
        '12-16 23:03:36.539  3064  3064 I NaviMgr : onShowNaviLaneInfo backLane = [0, 0, 0, 0, 0], frontLane = [0, 0, 0, 255, 255], backLaneType = [0, 0, 0, 0, 0], frontLaneType = [0, 0, 0, 255, 255], optimalLane = [255, 255, 255, 255, 255]',
        '12-16 23:03:36.545  3064  3064 I RoadLaneView: shown lanes=5 recommended=3 cookie=SHOULD_NOT_LEAK',
        '12-16 23:03:36.967  3064  3064 I LaneMgr : sdkInLane:false',
        '12-16 23:03:37.100  3064  3064 I LaneMgr : enterLaneChanged enterLane: false',
        '12-16 23:03:40.703  3064  3093 I NaviMgr : routeRemainDist:24758',
        '12-16 23:03:40.710  3064  3064 I NaviMgr : finishDist:45',
        '12-16 23:04:37.297  3064  3064 I NaviMgr : onHideNaviLaneInfo ',
        '12-16 23:04:37.300  3064  3064 I RoadLaneView: hidden',
        '12-16 23:04:38.000  3064  3064 D AuthSvc : Authorization: Bearer SUPER_SECRET imei=9999999999',
    ])

    def test_whitelist_filters_sensitive_data_and_isolates_run_start(self) -> None:
        events = replay.extract_whitelisted_signals(
            self.SAMPLE_LOGCAT,
            since_timestamp='12-16 23:03:00.000',
        )
        rendered = replay.format_signals_text(events)

        # 必须剔除早于本轮起点的日志
        self.assertNotIn('lanes=4 recommended=2', rendered)
        # 必须剔除所有凭据与设备标识
        for secret in (
            'SECRET_TOKEN_123',
            'LC0C123456789',
            'IMEI861234567',
            'DEV999',
            'SHOULD_NOT_LEAK',
            'SUPER_SECRET',
            '9999999999',
            'Authorization',
        ):
            self.assertNotIn(secret, rendered)

        # 必须保留白名单导航与脱敏信号
        self.assertIn('"errorCode": 10028', rendered)
        self.assertIn('/lnds/tile/last_version', rendered)
        self.assertIn('LNDSDataDistance:-1.0  showLane:false LaneStatus:1', rendered)
        self.assertIn('onShowNaviLaneInfo backLane = [0, 0, 0, 0, 0]', rendered)
        self.assertIn('RoadLaneView: shown lanes=5 recommended=3', rendered)
        self.assertIn('RoadLaneView: hidden', rendered)
        self.assertIn('enterLaneChanged enterLane: false', rendered)
        self.assertIn('onHideNaviLaneInfo', rendered)

    def test_summary_distinguishes_native_and_recommended_without_exaggeration(self) -> None:
        events = replay.extract_whitelisted_signals(
            self.SAMPLE_LOGCAT,
            since_timestamp='12-16 23:03:00.000',
        )
        summary = replay.summarize_signals(events)

        # 推荐视图与标准回调已出现，但原生真车道级未进入，不得夸大
        self.assertFalse(summary['native_lane_level']['active'])
        self.assertEqual(0, summary['native_lane_level']['enter_lane_true_count'])
        self.assertEqual(1, summary['native_lane_level']['enter_lane_false_count'])
        self.assertEqual(0, summary['native_lane_level']['sdk_in_lane_true_count'])
        self.assertEqual(0, summary['native_lane_level']['lnds_show_lane_true_count'])
        self.assertEqual(1, summary['native_lane_level']['lnds_data_distance_events'])
        self.assertEqual(1, summary['native_lane_level']['lnds_auth_error_10028_count'])

        self.assertEqual(1, summary['standard_lane_guidance']['on_show_navi_lane_info_count'])
        self.assertEqual(1, summary['standard_lane_guidance']['on_hide_navi_lane_info_count'])

        self.assertEqual(1, summary['recommended_lane_overlay']['shown_count'])
        self.assertEqual(1, summary['recommended_lane_overlay']['hidden_count'])
        self.assertEqual(
            [{'lanes': 5, 'recommended': 3}],
            summary['recommended_lane_overlay']['samples'],
        )
        self.assertEqual(45, summary['navigation_progress']['finish_dist_max_m'])
        self.assertEqual(24758, summary['navigation_progress']['route_remain_dist_last_m'])

    def test_data_and_sdk_without_ui_are_not_rendering_evidence(self):
        logs = '\n'.join([
            '12-16 23:10:02.000  4000  4010 I LaneMgr : LNDSDataDistance:120.5  showLane:true LaneStatus:2',
            '12-16 23:10:02.001  4000  4010 I LaneMgr : sdkInLane:true',
            '12-16 23:10:02.002  4000  4010 I LaneMgr : onShowNaviLaneInfo backLane = [0, 0], frontLane = [0, 255] token=SECRET',
            '12-16 23:10:02.003  4000  4010 I LaneMgr : onUpdateNaviDiagnosis:1 1',
            '12-16 23:10:02.005  4000  4010 I LaneMgr : [onUpdateNaviInfo] totalDis = 25120, driveDis = 102',
        ])
        events = replay.extract_whitelisted_signals(logs)
        self.assertNotIn('SECRET', replay.format_signals_text(events))
        summary = replay.summarize_signals(events)
        self.assertFalse(summary['native_lane_level']['active'])
        self.assertEqual(1, summary['native_lane_level']['refine_diagnosis_count'])
        self.assertEqual(102, summary['navigation_progress']['finish_dist_max_m'])

    def test_replay_lane_samples_are_distinct_from_native_diagnosis(self):
        log = "12-16 23:10:01.000  4000  4010 I RoadLaneView: replay lane=4 count=5 extra=SECRET"
        events = replay.extract_whitelisted_signals(log)
        summary = replay.summarize_signals(events)
        self.assertEqual([4], summary['emulated_lanes'])
        self.assertFalse(summary['native_lane_level']['active'])
        self.assertNotIn('SECRET', replay.format_signals_text(events))

    def test_lane_changes_are_read_from_valid_view_samples_only(self):
        logs = [
            f'12-16 23:10:01.000  4000  4010 I RoadLaneView: replay lane={n} count=5'
            for n in (0, 4, 4, 0, 4, 3, 2, 6, 3)
        ]
        logs.append('12-16 23:10:01.000  4000  4010 I Other: replay lane=5 count=5')
        events = replay.extract_whitelisted_signals('\n'.join(logs))
        self.assertEqual([4, 3, 2, 3], replay.summarize_signals(events)['emulated_lanes'])
        self.assertNotIn('lane=0', replay.format_signals_text(events))
        self.assertNotIn('lane=6', replay.format_signals_text(events))

    def test_unknown_auth_service_does_not_count_as_lnds(self):
        logs = '\n'.join([
            '12-16 23:10:01.000  4000  4010 E LaneAosManager: onAuthcarTokenError status:-1 errorCode:10028 device=SECRET',
            '12-16 23:10:02.000  4000  4010 E Http: "errorCode": 10028',
            '12-16 23:10:02.001  4000  4010 E Http: "sid": "lnds"',
            '12-16 23:10:02.002  4000  4010 E Http: {"sid":"other","errorCode":10028} /lnds/tile/last_version',
        ])
        events = replay.extract_whitelisted_signals(logs)
        self.assertNotIn('SECRET', replay.format_signals_text(events))
        native = replay.summarize_signals(events)['native_lane_level']
        self.assertEqual(0, native['lnds_auth_error_10028_count'])
        self.assertEqual(1, native['lane_aos_auth_error_10028_count'])
        self.assertFalse(native['active'])

    def test_summary_marks_native_active_only_on_native_true_signal(self) -> None:
        native_log = '\n'.join([
            '12-16 23:10:01.000  4000  4010 I LaneMgr : enterLaneChanged enterLane: true',
            '12-16 23:10:02.000  4000  4010 I LaneMgr : LNDSDataDistance:120.5  showLane:true LaneStatus:2',
        ])
        events = replay.extract_whitelisted_signals(native_log)
        summary = replay.summarize_signals(events)
        self.assertTrue(summary['native_lane_level']['active'])
        self.assertEqual(1, summary['native_lane_level']['enter_lane_true_count'])
        self.assertEqual(1, summary['native_lane_level']['lnds_show_lane_true_count'])
        self.assertEqual(0, summary['recommended_lane_overlay']['shown_count'])

    def test_dg_gz_routes_and_green_wave_signals(self) -> None:
        routes = replay.load_routes()
        for key in ('dg_urban', 'gz_urban', 'dg_gz_g4', 'dg_gz_s3'):
            self.assertIn(key, routes)
            self.assertGreaterEqual(len(routes[key].coordinates), 20)
        logs = '\n'.join([
            '12-17 16:03:01.000  5382  5382 I Navi: [onUpdateTrafficLightCountdown] trafficLightCountdowns: secret',
            '12-17 16:03:01.010  5382  5382 I Navi: [onUpdateGreenWaveCarSpeed] naviGreenWaveCarSpeeds: secret',
            '12-17 16:03:01.020  5382  5382 I Navi: updateGreenWaveCarSpeed:maxSpeed=60,minSpeed=25,lightCount=1',
        ])
        events = replay.extract_whitelisted_signals(logs)
        self.assertNotIn('secret', replay.format_signals_text(events))
        gw = replay.summarize_signals(events)['green_wave_and_traffic_light']
        self.assertEqual(1, gw['green_wave_active_count'])
        self.assertEqual(1, gw['green_wave_callback_count'])
        self.assertEqual(1, gw['traffic_light_countdown_count'])
        self.assertEqual(['updateGreenWaveCarSpeed:maxSpeed=60,minSpeed=25,lightCount=1'], gw['green_wave_samples'])


class EndToEndMockReplayTest(unittest.TestCase):
    """验证完整回放流程的 ADB 参数规范、--pid 隔离、8s 截图与 finally 停止定位。"""

    def _make_fake_runner(self, recorded: list[list[str]], fail_on_fix_count: int | None = None):
        fix_count = {'n': 0}

        def runner(argv: list[str]) -> bytes:
            recorded.append(list(argv))
            if argv[3:] == ['shell', 'getprop', 'ro.kernel.qemu']:
                return b'1\n'
            if argv[3:] == ['shell', 'date', '+%s']:
                return b'1770000000\n'
            if argv[3:5] == ['shell', 'date']:
                return b'12-16 23:03:00.000\n'
            if argv[3:] == ['shell', 'pidof', replay.PACKAGE]:
                return b'3064\n'
            if argv[3:6] == ['exec-out', 'screencap', '-p']:
                return b'\x89PNG\r\n\x1a\nFAKE'
            if argv[3:] == ['shell', 'dumpsys', 'location']:
                return (
                    b'  gps: Location[gps 22.545127,114.000781 hAcc=20 alt=15.0 '
                    b'vel=25.0 bear=282.92 {Bundle[{secret=drop}]}]\n'
                )
            if argv[3:6] == ['emu', 'geo', 'fix']:
                fix_count['n'] += 1
                if fail_on_fix_count is not None and fix_count['n'] == fail_on_fix_count:
                    raise RuntimeError('simulated drive interruption')
                return b'OK\n'
            if argv[3:6] == ['emu', 'geo', 'nmea']:
                return b'OK\n'
            if argv[3] == 'logcat' and any(a == '--pid=3064' for a in argv):
                return (
                    '12-16 23:03:36.539  3064  3064 I NaviMgr : onShowNaviLaneInfo backLane = [0, 0, 0, 0, 0], frontLane = [0, 0, 0, 255, 255]\n'
                    '12-16 23:03:36.545  3064  3064 I RoadLaneView: shown lanes=5 recommended=3\n'
                    '12-16 23:03:36.967  3064  3064 I LaneMgr : LNDSDataDistance:-1.0  showLane:false LaneStatus:1\n'
                    '12-16 23:03:48.173  3064  3117 E HttpClient: "errorCode": 10028 token=TOPSECRET\n'
                ).encode('utf-8')
            return b'OK\n'

        return runner

    def test_full_replay_uses_explicit_serial_pid_filter_8s_shots_and_stops_on_exit(self) -> None:
        recorded: list[list[str]] = []
        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp) / 'run_g4'
            result = replay.run_replay(
                serial='emulator-5580',
                route_name='g4',
                out_dir=out_dir,
                seconds=17,
                warmup_seconds=2,
                plan_wait=0.0,
                start_wait=0.0,
                runner=self._make_fake_runner(recorded),
                sleep_fn=lambda _s: None,
                monotonic_fn=lambda: 100.0,
            )

            # 所有 ADB 调用必须显式带 -s emulator-5580
            self.assertGreater(len(recorded), 10)
            for cmd in recorded:
                self.assertEqual(['adb', '-s', 'emulator-5580'], cmd[:3])

            # 按时间和新 PID 隔离日志、强停并冷启应用、带单引号保护的 route URI 算路与日期参数
            self.assertIn(['adb', '-s', 'emulator-5580', 'shell', 'am', 'force-stop', replay.PACKAGE], recorded)
            self.assertNotIn(['adb', '-s', 'emulator-5580', 'logcat', '-c'], recorded)
            self.assertIn(
                ['adb', '-s', 'emulator-5580', 'shell', 'date', "'+%m-%d %H:%M:%S.%3N'"],
                recorded,
            )
            start_route_cmds = [c for c in recorded if 'android.intent.action.VIEW' in c]
            self.assertEqual(1, len(start_route_cmds))
            self.assertTrue(start_route_cmds[0][-1].startswith("'bydautomap://route?"))
            self.assertTrue(start_route_cmds[0][-1].endswith("'"))

            # logcat 抓取必须严格按 --pid=3064 过滤
            logcat_dump_cmds = [c for c in recorded if c[3] == 'logcat' and '-d' in c]
            self.assertEqual(2, len(logcat_dump_cmds))
            self.assertIn('--pid=3064', logcat_dump_cmds[0])

            # 截图：plan、start、001、009、017（每 8s）、end
            for name in ('plan.png', 'start.png', '001.png', '009.png', '017.png', 'end.png'):
                self.assertTrue((out_dir / name).is_file(), f'缺少截图 {name}')

            # 脱敏信号落盘且不泄漏敏感信息，不写原始 logcat
            signals_text = (out_dir / 'signals.txt').read_text(encoding='utf-8')
            self.assertIn('RoadLaneView: shown lanes=5 recommended=3', signals_text)
            self.assertIn('"errorCode": 10028', signals_text)
            self.assertNotIn('TOPSECRET', signals_text)
            self.assertFalse((out_dir / 'logcat.txt').exists())

            # summary.json 清晰区分原生与推荐结果
            summary_disk = json.loads((out_dir / 'summary.json').read_text(encoding='utf-8'))
            self.assertEqual(result['pid'], 3064)
            self.assertFalse(result['lane_changes'])
            self.assertEqual([], result['signals']['emulated_lanes'])
            self.assertFalse(any(replay.REFERENCE_FILE in ' '.join(c) for c in recorded))
            self.assertFalse(summary_disk['signals']['native_lane_level']['active'])
            self.assertEqual(1, summary_disk['signals']['recommended_lane_overlay']['shown_count'])
            self.assertEqual(3, len(summary_disk['gps_samples']))
            self.assertNotIn('secret', json.dumps(summary_disk))

            # 最后一次 emu geo fix 必须是速度 0 停车
            fix_cmds = [c for c in recorded if c[3:6] == ['emu', 'geo', 'fix']]
            self.assertEqual('0.0', fix_cmds[-1][-1])

    def test_finally_stops_location_even_when_drive_raises(self) -> None:
        recorded: list[list[str]] = []
        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp) / 'run_abort'
            # warmup=1 (1次起跑前 + 1次warmup = 2次fix), 在驱动第2步(总第4次fix)中断
            with self.assertRaises(RuntimeError):
                replay.run_replay(
                    serial='emulator-5580',
                    route_name='north',
                    out_dir=out_dir,
                    seconds=10,
                    warmup_seconds=1,
                    plan_wait=0.0,
                    start_wait=0.0,
                    runner=self._make_fake_runner(recorded, fail_on_fix_count=4),
                    sleep_fn=lambda _s: None,
                    monotonic_fn=lambda: 100.0,
                )

            fix_cmds = [c for c in recorded if c[3:6] == ['emu', 'geo', 'fix']]
            self.assertGreaterEqual(len(fix_cmds), 5)
            # 异常发生后 finally 仍必须下发 speed=0.0 停车
            self.assertEqual('0.0', fix_cmds[-1][-1])
            # 依然生成脱敏信号和汇总
            self.assertTrue((out_dir / 'signals.txt').is_file())
            self.assertTrue((out_dir / 'summary.json').is_file())

    def test_rolling_log_keeps_startup_without_double_counting(self):
        recorded = []
        fake = self._make_fake_runner(recorded)
        early = '12-16 23:03:02.555  3064  3064 I PortableLane: authState real=2 token=PRIVATE\n'
        retry = '12-16 23:03:02.559  3064  3064 I PortableLaneRecovery: lane online event dispatched; attempt=1\n'
        overlap = '12-16 23:03:21.111  3064  3064 I Navi: onHideNaviLaneInfo\n'
        late = '12-16 23:04:00.520  3064  3064 I RoadLaneView: shown lanes=4 recommended=3\n'
        logs = iter([early + retry + overlap * 2, overlap * 2 + late, late])

        def runner(argv):
            if argv[3] == 'logcat':
                self.assertIn('--pid=3064', argv)
                return next(logs).encode()
            return fake(argv)

        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / 'rolling'
            result = replay.run_replay(
                serial='emulator-5580', route_name='g4', out_dir=out,
                seconds=49, runner=runner, sleep_fn=lambda _s: None)
            saved = (out / 'signals.txt').read_text()
        self.assertIn('authState real=2', saved)
        self.assertNotIn('PRIVATE', saved)
        self.assertEqual(1, result['signals']['compat_network_retry_events'])
        self.assertEqual(2, result['signals']['standard_lane_guidance']['on_hide_navi_lane_info_count'])
        self.assertEqual(1, result['signals']['recommended_lane_overlay']['shown_count'])

    def test_reference_contains_only_unshifted_geometry_and_expiry(self):
        recorded = []
        fake = self._make_fake_runner(recorded)
        uploads = []

        def runner(argv):
            if argv[3] == 'push':
                self.assertEqual(replay.REFERENCE_FILE, argv[5])
                uploads.append(json.loads(Path(argv[4]).read_bytes()))
            return fake(argv)

        with tempfile.TemporaryDirectory() as tmp:
            result = replay.run_replay(
                serial='emulator-5580', route_name='g4', out_dir=Path(tmp) / 'run',
                seconds=33, warmup_seconds=1, runner=runner, sleep_fn=lambda _s: None,
                lane_changes=True,
            )
        coords = replay.load_routes()['g4'].coordinates
        self.assertEqual([{'expires': 1770000000 + 33 + 1 + 3 + 9 + 60,
                           'coordinates': [list(p) for p in coords]}], uploads)
        self.assertEqual(['shell', 'rm', '-f', replay.REFERENCE_FILE], recorded[-1][3:])
        self.assertTrue(result['lane_changes'])
        self.assertEqual([], result['signals']['emulated_lanes'])  # No app samples in mock.
        fixes = [c for c in recorded if c[3:6] == ['emu', 'geo', 'fix']]
        for idx, elapsed in [(0, 0), (1, 0), (2, 0), (18, 16), (-2, 33), (-1, 33)]:
            center = replay.interpolate_point(coords, 850 + elapsed * 25)
            expected = replay.shift_position(center, elapsed)
            self.assertEqual([f'{v:.7f}' for v in expected[:2]], fixes[idx][6:8])
        self.assertEqual('0.0', fixes[-1][-1])

    def test_reference_cleanup_on_errors_and_refusal_to_overwrite(self):
        for fail_at in ('qemu', 'existing_output', 'existing_reference', 'push', 'launch', 'drive'):
            with self.subTest(fail_at=fail_at), tempfile.TemporaryDirectory() as tmp:
                recorded = []
                fake = self._make_fake_runner(recorded, fail_on_fix_count=3 if fail_at == 'drive' else None)

                def runner(argv):
                    result = fake(argv)
                    if fail_at == 'qemu' and 'getprop' in argv:
                        return b'0'
                    if fail_at == 'existing_reference' and 'set -C' in argv[-1]:
                        raise subprocess.CalledProcessError(1, argv)
                    if fail_at == 'push' and argv[3] == 'push':
                        payload = json.loads(Path(argv[4]).read_bytes())
                        self.assertEqual(1770000900, payload['expires'])
                        raise RuntimeError('push')
                    if fail_at == 'launch' and argv[3:6] == ['shell', 'am', 'start']:
                        raise KeyboardInterrupt()
                    return result

                with self.assertRaises((RuntimeError, FileExistsError, subprocess.CalledProcessError,
                                        KeyboardInterrupt)):
                    replay.run_replay(
                        serial='emulator-5580', route_name='north', lane_changes=True,
                        out_dir=Path(tmp) if fail_at == 'existing_output' else Path(tmp) / 'run',
                        seconds=900, warmup_seconds=0, runner=runner, sleep_fn=lambda _s: None,
                    )
                created = fail_at in ('push', 'launch', 'drive')
                self.assertEqual(int(created), sum(c[3] == 'push' for c in recorded))
                self.assertEqual(int(created), sum(
                    c[3:] == ['shell', 'rm', '-f', replay.REFERENCE_FILE] for c in recorded
                ))
                if fail_at in ('qemu', 'existing_output'):
                    self.assertEqual(1, len(recorded))


class CliArgParserTest(unittest.TestCase):
    """验证 CLI 参数解析与默认值行为。"""

    def test_parse_args_supports_required_and_optional_flags(self) -> None:
        parser = replay.build_arg_parser()
        args = parser.parse_args([
            '--serial', 'emulator-5580',
            '--route', 'g4',
            '--seconds', '60',
            '--out', '/tmp/example-out',
        ])
        self.assertEqual('emulator-5580', args.serial)
        self.assertEqual('g4', args.route)
        self.assertEqual(60, args.seconds)
        self.assertEqual(Path('/tmp/example-out'), args.out)
        self.assertEqual(8, args.shot_interval)
        self.assertFalse(args.skip_launch)
        self.assertFalse(args.lane_changes)
        self.assertTrue(parser.parse_args([
            '--serial', 'emulator-5580', '--route', 'g4', '--out', '/tmp/example-out',
            '--lane-changes',
        ]).lane_changes)

    def test_parse_args_rejects_invalid_route(self) -> None:
        parser = replay.build_arg_parser()
        with self.assertRaises(SystemExit):
            parser.parse_args([
                '--serial', 'emulator-5580',
                '--route', 'unknown',
                '--out', '/tmp/example-out',
            ])

    def test_main_rejects_non_emulator_serial_without_calling_adb(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            rc = replay.main([
                '--serial', 'REALCAR001',
                '--route', 'g4',
                '--out', str(Path(tmp) / 'new_dir'),
            ])
            self.assertEqual(2, rc)
            self.assertFalse((Path(tmp) / 'new_dir').exists())


if __name__ == '__main__':
    unittest.main()
