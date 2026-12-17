"""com.autonavi.laneguide 实车无损只读诊断脚本单元测试。"""
from __future__ import annotations

import hashlib
import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import diagnose  # noqa: E402


SAMPLE_CERT_HEX = '3082010a0282010100' + ('ab' * 40)
SAMPLE_CERT_SHA256 = hashlib.sha256(bytes.fromhex(SAMPLE_CERT_HEX)).hexdigest()

SAMPLE_DUMPSYS_PACKAGE_OK = f"""
Packages:
  Package [com.autonavi.laneguide] (1234567):
    versionCode=30060501 minSdk=23 targetSdk=30
    versionName=3.0.605.1
    signatures:[{SAMPLE_CERT_HEX}]
    install permissions:
      android.permission.BYDAUTO_SPEED_COMMON: granted=true
      android.permission.BYDAUTO_GEARBOX_COMMON: granted=true
      android.permission.BYDAUTO_BODYWORK_COMMON: granted=true
      android.permission.BYDAUTO_INSTRUMENT_COMMON: granted=true
    runtime permissions:
      android.permission.ACCESS_FINE_LOCATION: granted=true, flags=[ USER_SET ]
      android.permission.ACCESS_COARSE_LOCATION: granted=true, flags=[ USER_SET ]
      android.permission.READ_EXTERNAL_STORAGE: granted=true
      android.permission.WRITE_EXTERNAL_STORAGE: granted=true
"""

SAMPLE_DUMPSYS_PACKAGE_MISSING_BYD = """
Packages:
  Package [com.autonavi.laneguide] (1234567):
    versionCode=30060501 minSdk=23 targetSdk=30
    versionName=3.0.605.1
    signatures:[abcd1234]
    requested permissions:
      android.permission.BYDAUTO_SPEED_COMMON
      android.permission.BYDAUTO_GEARBOX_COMMON
    install permissions:
      android.permission.BYDAUTO_BODYWORK_COMMON: granted=true
      android.permission.BYDAUTO_INSTRUMENT_COMMON: granted=true
    runtime permissions:
      android.permission.ACCESS_FINE_LOCATION: granted=true
      android.permission.ACCESS_COARSE_LOCATION: granted=true
      android.permission.READ_EXTERNAL_STORAGE: granted=true
      android.permission.WRITE_EXTERNAL_STORAGE: granted=true
"""

SAMPLE_SENSORSERVICE_NO_TEMP = """
Sensor List:
0x00000001) BMI160 Accelerometer | Bosch | ver: 1 | type: android.sensor.accelerometer(1) | perm: n/a
0x00000002) BMI160 Gyroscope | Bosch | ver: 1 | type: android.sensor.gyroscope(4) | perm: n/a
0x00000003) AK09918 Magnetometer | AKM | ver: 1 | type: android.sensor.magnetic_field(2) | perm: n/a
0x00000004) BMI160 Uncalibrated Gyroscope | Bosch | ver: 1 | type: android.sensor.gyroscope_uncalibrated(16) | perm: n/a
Fusion States:
9-axis fusion disabled
"""

SAMPLE_SDCARD_LS = """
total 32
drwxrwx--x 6 root sdcard_rw 4096 2026-10-14 08:00 .
drwxrwx--x 9 root sdcard_rw 4096 2026-10-14 08:00 ..
drwxrwx--x 4 root sdcard_rw 4096 2026-10-14 08:00 data
drwxrwx--x 2 root sdcard_rw 4096 2026-10-14 08:00 lnds
drwxrwx--x 2 root sdcard_rw 4096 2026-10-14 08:00 log
-rw-rw---- 1 root sdcard_rw  512 2026-10-14 08:00 user_LGXC76C49N0123456.txt
"""


class DiagnoseReadOnlyGuardTest(unittest.TestCase):
    """验证只读 adb 命令白名单与危险命令拦截。"""

    def test_allows_whitelisted_readonly_commands(self) -> None:
        valid_cases = [
            ['get-state'],
            ['devices'],
            ['devices', '-l'],
            ['-s', '10.0.0.1:5555', 'shell', 'dumpsys', 'package', 'com.autonavi.laneguide'],
            ['shell', 'dumpsys', 'sensorservice'],
            ['shell', 'ls', '-la', '/sdcard/BydAutoMap/'],
            ['shell', 'getprop', 'ro.board.platform'],
            ['shell', 'date', '+%s'],
            ['logcat', '-d', '-v', 'time', '-T', '1734343200.000'],
        ]
        for args in valid_cases:
            diagnose.validate_readonly_adb_args(args)

    def test_rejects_mutating_and_unsafe_commands(self) -> None:
        forbidden_cases = [
            ['uninstall', 'com.autonavi.laneguide'],
            ['install', '-r', 'foo.apk'],
            ['shell', 'pm', 'clear', 'com.autonavi.laneguide'],
            ['shell', 'pm', 'grant', 'com.autonavi.laneguide', 'android.permission.ACCESS_FINE_LOCATION'],
            ['shell', 'settings', 'put', 'secure', 'mock_location', '1'],
            ['logcat', '-c'],
            ['logcat', '-d', '-v', 'time', '-T', '12-16 10:00:00.000'],  # 含空格易在远端 sh 拆参
            ['shell', 'date', '+%m-%d %H:%M:%S.000'],  # 含空格易拆参
            ['shell', 'rm', '-rf', '/sdcard/BydAutoMap'],
            ['shell', 'am', 'force-stop', 'com.autonavi.laneguide'],
            ['shell', 'ls', '-la', '/sdcard/BydAutoMap/; rm -rf /sdcard/x'],
            ['shell', 'ls', '-la', '/sdcard/a\nsetprop foo bar'],  # 换行注入
            ['shell', 'ls', '-la', '/sdcard/../data/system'],  # 路径穿越
            ['shell', 'ls', '-la', '/sdcard/$HOME'],  # 变量展开
            ['devices', 'extra-arg'],
            ['-s', 'bad;serial', 'get-state'],
            ['shell', 'getprop', 'ro.serialno'],  # 不在白名单的敏感属性
            ['pull', '/sdcard/BydAutoMap/a.txt', '.'],
        ]
        for args in forbidden_cases:
            with self.subTest(args=args):
                with self.assertRaises(diagnose.ReadOnlyViolationError):
                    diagnose.validate_readonly_adb_args(args)


class DiagnoseRedactionTest(unittest.TestCase):
    """验证所有敏感字段（VIN/VID/DIU/手机号/Token/账号/原始响应）严格脱敏。"""

    def test_sensitive_fields_never_leak_into_report_or_text(self) -> None:
        fake_vin = 'LGXC76C49N0123456'
        fake_vid = 'BYDVID998877665544332211AABBCCDD'
        fake_diu = 'DIU_SECRET_99887766554433221100FF'
        fake_phone = '13812345678'
        fake_token = 'eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9_REAL_SECRET_TOKEN_XYZ'
        fake_account = 'driver_real_account_001'

        raw_logs = [
            f'12-16 10:00:01.100 E/LaneAosManager( 1234): vid real:{fake_vin}',
            # 原厂 LaneAosManager.smali:416 实参错位模板：pid 字段实际是真实 VID！
            f'12-16 10:00:01.200 E/LaneAosManager( 1234): auth:025006  setVid vid:true  pid:{fake_vid}',
            '12-16 10:00:01.250 E/LaneAosManager( 1234): onRecvAuthcarServerlist鉴权 sid:secret_custom_sid_xyz  name:test',
            (
                '12-16 10:00:02.300 E/LaneAosManager( 1234): onAuthcarTokenError: '
                f'{{"status":-1,"errorCode":10028,"token":"{fake_token}","diu":"{fake_diu}",'
                f'"vin":"{fake_vin}","mobile":"{fake_phone}","account":"{fake_account}","msg":"denied"}}'
            ),
            '12-16 10:00:02.400 I/PortableLane( 1234): authState real=2',
            '12-16 10:00:03.000 I/BydLaneObserverImp( 1234): onUpdateNaviDiagnosis:6 0',
        ]

        log_info = diagnose.parse_logcat_lines(raw_logs)
        pkg_info = diagnose.parse_dumpsys_package(SAMPLE_DUMPSYS_PACKAGE_OK)
        sd_info = diagnose.parse_sdcard_listing(
            SAMPLE_SDCARD_LS + f'\n-rw-rw---- 1 root sdcard_rw 12 2026-10-14 08:00 lnds_{fake_vin}.dat\n',
            0,
        )
        sen_info = diagnose.parse_sensorservice(SAMPLE_SENSORSERVICE_NO_TEMP)
        diag = diagnose.evaluate_diagnosis(pkg_info, sd_info, sen_info, log_info)
        report = {
            'mode': 'live_readonly',
            'generated_at': '2026-12-16T10:00:25',
            'device': {'ro.board.platform': 'trinket'},
            'package': pkg_info,
            'sdcard': sd_info,
            'sensors': sen_info,
            'logs': log_info,
            'diagnosis': diag,
        }

        dumped_json = json.dumps(report, ensure_ascii=False)
        rendered_text = diagnose.format_report_text(report)

        for secret in (fake_vin, fake_vid, fake_diu, fake_phone, fake_token, fake_account, 'secret_custom_sid_xyz'):
            self.assertNotIn(secret, dumped_json, f'JSON 报告泄露了敏感字段: {secret}')
            self.assertNotIn(secret, rendered_text, f'文本报告泄露了敏感字段: {secret}')

        # 确认原厂错位模板正确解析 pid=025006，不泄露 VID
        self.assertEqual(log_info['auth']['pids'], ['025006'])
        self.assertEqual(log_info['auth']['serverlist_sids'], [])
        self.assertEqual(sd_info['notable_entries'], ['data', 'lnds', 'log'])
        self.assertTrue(log_info['auth']['real_vid_present'])
        self.assertTrue(log_info['auth']['init_has_vid'])
        self.assertEqual(log_info['auth']['auth_token_errors'], [{'status': -1, 'errorCode': 10028}])
        self.assertEqual(log_info['auth']['auth_state_real_values'], [2])
        self.assertEqual(diag['verdict'], 'no_official_lnds_entitlement')

    def test_sanitize_text_directly_redacts_json_kv_bearer_and_jwt(self) -> None:
        jwt = 'eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c'
        sample = (
            '{"account":"driver_real_account_001","diu":"short_diu_123","vin":"LGXC76C49N0123456"} '
            f'Authorization: Bearer {jwt} phone=13812345678 LaneAosManager'
        )
        cleaned = diagnose.sanitize_text(sample)
        for secret in ('driver_real_account_001', 'short_diu_123', 'LGXC76C49N0123456', jwt, '13812345678'):
            self.assertNotIn(secret, cleaned, f'sanitize_text 漏脱敏: {secret}')
        # 不误伤纯英文类名
        self.assertIn('LaneAosManager', cleaned)


class DiagnoseScenariosTest(unittest.TestCase):
    """验证各类车机分叉判定与端到端 mock adb 流程。"""

    def test_verdict_official_lnds_entitled_and_enum_separation(self) -> None:
        # 1) Token status=3 + LaneConstant authState real=5 -> 真正已开通
        logs = [
            '12-16 10:00:01.000 E/LaneAosManager(100): vid present:true',
            '12-16 10:00:02.000 E/LaneAosManager(100): onRecvAuthcarServerlist鉴权 sid:lnds  name:lane',
            '12-16 10:00:02.500 E/LaneAosManager(100): onRecvAuthcarToken status:3  time:99999  sid:lnds  desc:ok',
            '12-16 10:00:02.600 E/LaneAosManager(100): doAosStateResult:5 isLaneActivate:true true',
            '12-16 10:00:02.700 I/PortableLane(100): authState real=5',
            '12-16 10:00:10.000 I/BydLaneObserverImp(100): onLaneStatus enter:true status:1  LaneSetting:1  diagnosisState:1',
            '12-16 10:00:11.000 I/BydLaneObserverImp(100): onUpdateNaviDiagnosis:1 0',
        ]
        pkg = diagnose.parse_dumpsys_package(SAMPLE_DUMPSYS_PACKAGE_OK)
        sd = diagnose.parse_sdcard_listing(SAMPLE_SDCARD_LS, 0)
        sen = diagnose.parse_sensorservice(SAMPLE_SENSORSERVICE_NO_TEMP)
        log_info = diagnose.parse_logcat_lines(logs)
        diag = diagnose.evaluate_diagnosis(pkg, sd, sen, log_info)

        self.assertEqual(diag['verdict'], 'official_lnds_entitled')
        self.assertEqual(log_info['lane']['lane_enter_true_count'], 1)
        self.assertEqual(log_info['lane']['navi_diagnosis_counts'], {'1': 1})
        self.assertTrue(sen['missing_temperature_blocks_stock_gyro'])
        self.assertTrue(any('温度计' in w for w in diag['warnings']))

        # 2) authState real=5 单独出现（精修包）必须判为已开通，绝不误判为证据不足
        log_only_5 = diagnose.parse_logcat_lines([
            '12-16 10:00:01.000 E/LaneAosManager(100): vid present:true',
            '12-16 10:00:02.000 I/PortableLane(100): authState real=5',
        ])
        self.assertEqual(diagnose.evaluate_diagnosis(pkg, sd, sen, log_only_5)['verdict'], 'official_lnds_entitled')

        # 3) authState real=3 在 LaneConstant 枚举中代表“已过期”，绝不能误判成已开通！
        log_expired_3 = diagnose.parse_logcat_lines([
            '12-16 10:00:01.000 E/LaneAosManager(100): vid present:true',
            '12-16 10:00:02.000 I/PortableLane(100): authState real=3',
        ])
        self.assertEqual(
            diagnose.evaluate_diagnosis(pkg, sd, sen, log_expired_3)['verdict'],
            'no_official_lnds_entitlement',
        )

        # 4) authState real=6 代表网络错误，绝不误判为无权益
        log_net_6 = diagnose.parse_logcat_lines([
            '12-16 10:00:01.000 E/LaneAosManager(100): vid present:true',
            '12-16 10:00:02.000 I/PortableLane(100): authState real=6',
        ])
        diag_net = diagnose.evaluate_diagnosis(pkg, sd, sen, log_net_6)
        self.assertEqual(diag_net['verdict'], 'insufficient_log_evidence')
        self.assertIn('网络异常', diag_net['title'])

        # 5) 时序先拒后通（续期/同步后最终成功）：按最后强态判为已开通
        log_recovered = diagnose.parse_logcat_lines([
            '12-16 10:00:01.000 E/LaneAosManager(100): vid present:true',
            '12-16 10:00:02.000 I/PortableLane(100): authState real=2',
            '12-16 10:00:05.000 E/LaneAosManager(100): onRecvAuthcarToken status:3  time:99999  sid:lnds  desc:ok',
            '12-16 10:00:05.100 I/PortableLane(100): authState real=5',
        ])
        self.assertEqual(diagnose.evaluate_diagnosis(pkg, sd, sen, log_recovered)['verdict'], 'official_lnds_entitled')

    def test_verdict_missing_byd_permission_location_or_real_vid(self) -> None:
        sd = diagnose.parse_sdcard_listing(SAMPLE_SDCARD_LS, 0)
        sen = diagnose.parse_sensorservice(SAMPLE_SENSORSERVICE_NO_TEMP)

        # 子场景 1：缺失 BYD 车身权限且无明确 10028
        pkg_missing = diagnose.parse_dumpsys_package(SAMPLE_DUMPSYS_PACKAGE_MISSING_BYD)
        log_empty = diagnose.parse_logcat_lines(['12-16 10:00:01.000 I/BydAutoHub(100): BydAutoHub initialize failure'])
        diag1 = diagnose.evaluate_diagnosis(pkg_missing, sd, sen, log_empty)
        self.assertEqual(diag1['verdict'], 'missing_permission_or_vid')
        self.assertIn('android.permission.BYDAUTO_SPEED_COMMON', pkg_missing['missing_byd_permissions'])

        # 子场景 2：real_vid_present=false 即使后面 initAos hasVid:true（占位 VID_TEST）与 10028 报错，仍必须判缺 VID
        pkg_ok = diagnose.parse_dumpsys_package(SAMPLE_DUMPSYS_PACKAGE_OK)
        log_no_real_vid = diagnose.parse_logcat_lines([
            '12-16 10:00:01.000 E/LaneAosManager(100): vid present:false',
            '12-16 10:00:01.200 E/LaneAosManager(100): initAos auth:true hasVid:true',
            '12-16 10:00:02.000 E/LaneAosManager(100): onAuthcarTokenError status:-1 errorCode:10028',
        ])
        self.assertFalse(log_no_real_vid['auth']['real_vid_present'])
        self.assertTrue(log_no_real_vid['auth']['init_has_vid'])
        diag2 = diagnose.evaluate_diagnosis(pkg_ok, sd, sen, log_no_real_vid)
        self.assertEqual(diag2['verdict'], 'missing_permission_or_vid')

        # 子场景 3：仅缺失 ACCESS_FINE_LOCATION 且无鉴权日志时也应归入权限缺失
        pkg_no_loc = diagnose.parse_dumpsys_package(
            SAMPLE_DUMPSYS_PACKAGE_OK.replace(
                'android.permission.ACCESS_FINE_LOCATION: granted=true',
                'android.permission.ACCESS_FINE_LOCATION: granted=false',
            )
        )
        diag3 = diagnose.evaluate_diagnosis(pkg_no_loc, sd, sen, diagnose.parse_logcat_lines([]))
        self.assertEqual(diag3['verdict'], 'missing_permission_or_vid')

    def test_verdict_collection_error_not_installed_and_non_lnds_error(self) -> None:
        sd = diagnose.parse_sdcard_listing('ls: /sdcard/BydAutoMap/: No such file or directory', 1)
        sen = diagnose.parse_sensorservice('')
        log_none = diagnose.parse_logcat_lines([])

        # ADB 异常 / Permission Denial 归入 collection_error，绝不误判为 not_installed
        pkg_err = diagnose.parse_dumpsys_package('Permission Denial: can not dump', returncode=1)
        self.assertEqual(diagnose.evaluate_diagnosis(pkg_err, sd, sen, log_none)['verdict'], 'collection_error')

        pkg_none = diagnose.parse_dumpsys_package('Unable to find package: com.autonavi.laneguide')
        self.assertEqual(diagnose.evaluate_diagnosis(pkg_none, sd, sen, log_none)['verdict'], 'not_installed')

        # errorCode=0 或非 lnds 的 10028 绝不误判为无 LNDS 权益
        pkg_ok = diagnose.parse_dumpsys_package(SAMPLE_DUMPSYS_PACKAGE_OK)
        log_benign = diagnose.parse_logcat_lines([
            '12-16 10:00:01.000 E/LaneAosManager(100): vid present:true',
            '12-16 10:00:02.000 E/LaneAosManager(100): onAuthcarTokenError status:-1 errorCode:0',
            '12-16 10:00:03.000 E/LaneAosManager(100): onAuthcarTokenError: {"status":-1,"errorCode":10028,"sid":"weather"}',
        ])
        self.assertEqual(diagnose.evaluate_diagnosis(pkg_ok, sd, sen, log_benign)['verdict'], 'insufficient_log_evidence')

    def test_stock_unpatched_do_aos_state_and_fake_activation_conflict(self) -> None:
        pkg_ok = diagnose.parse_dumpsys_package(SAMPLE_DUMPSYS_PACKAGE_OK)
        sd = diagnose.parse_sdcard_listing(SAMPLE_SDCARD_LS, 0)
        sen = diagnose.parse_sensorservice(SAMPLE_SENSORSERVICE_NO_TEMP)

        # 未精修原包仅打印 doAosStateResult:2 isLaneActivate:false 与无参 onStatusUpdated
        stock_denied = diagnose.parse_logcat_lines([
            '12-16 10:00:01.000 E/LaneAosManager(100): vid real:LGXC76C49N0123456',
            '12-16 10:00:02.000 E/LaneAosManager(100): onStatusUpdated',
            '12-16 10:00:02.500 E/LaneAosManager(100): doAosStateResult:2 isLaneActivate:false false',
        ])
        self.assertEqual(stock_denied['auth']['status_updated_hits'], 1)
        self.assertEqual(
            diagnose.evaluate_diagnosis(pkg_ok, sd, sen, stock_denied)['verdict'],
            'no_official_lnds_entitlement',
        )

        # 同时存在 10028 拒绝与旧改包假激活 doAosStateResult:5 时，绝不误判为已获官方权益
        conflict_logs = diagnose.parse_logcat_lines([
            '12-16 10:00:01.000 E/LaneAosManager(100): vid present:true',
            '12-16 10:00:02.000 E/LaneAosManager(100): onAuthcarTokenError status:-1 errorCode:10028',
            '12-16 10:00:02.500 E/LaneAosManager(100): doAosStateResult:5 isLaneActivate:true true',
        ])
        diag_conflict = diagnose.evaluate_diagnosis(pkg_ok, sd, sen, conflict_logs)
        self.assertEqual(diag_conflict['verdict'], 'no_official_lnds_entitlement')
        self.assertTrue(any('假激活' in w for w in diag_conflict['warnings']))

    def test_dumpsys_package_section_isolation_and_short_sig_label(self) -> None:
        mixed_dumpsys = (
            SAMPLE_DUMPSYS_PACKAGE_MISSING_BYD
            + '\nHidden system packages:\n'
            + '  Package [com.byd.automap] (9999):\n'
            + '    versionName=9.9.9\n'
            + '    install permissions:\n'
            + '      android.permission.BYDAUTO_SPEED_COMMON: granted=true\n'
            + '      android.permission.BYDAUTO_GEARBOX_COMMON: granted=true\n'
        )
        pkg = diagnose.parse_dumpsys_package(mixed_dumpsys)
        # 绝不能串读到后面 Hidden system packages 的 granted=true
        self.assertIn('android.permission.BYDAUTO_SPEED_COMMON', pkg['missing_byd_permissions'])
        self.assertEqual(pkg['signature_ids'], ['abcd1234'])
        text = diagnose.format_report_text({
            'mode': 'live_readonly',
            'generated_at': '2026-12-16T10:00:00',
            'device': {},
            'package': pkg,
            'sdcard': {'path': '/sdcard/BydAutoMap/', 'readable': None, 'entry_count': 0},
            'sensors': {'total_sensors': 0},
            'logs': diagnose.parse_logcat_lines([]),
            'diagnosis': diagnose.evaluate_diagnosis(pkg, {'readable': None}, {}, diagnose.parse_logcat_lines([])),
        })
        self.assertIn('签名短ID(仅dumpsys摘要):abcd1234', text)

    def test_positioning_and_pulse_signals_are_redacted(self) -> None:
        result = diagnose.parse_logcat_lines([
            'I/PosServiceManager(10): hasAngleRow:true locType:1 funcs:0x40f79ba laneAlgType:2',
            'D/k82: {"locType":2,"funcs":484868,"laneAlgType":2,"mountAngleSource":"sensor"}',
            'D/k82: 安装角数据：pitch:6.9876, roll:1.4567, yaw:3.2198',
            'D/PosServiceManager: drBackAngleYawSp=2.5432',
            'D/PosServiceManager: installAngleSource=secretKey funcs:13800138000 locType:1234567',
            'D/BydAutoSpeed(10): speed=88.888 vid=secretKey',
            'D/VelocityPulse(10): speed=77.777',
            'D/VelocityPulse(10): tickTime=111111111',
            'D/BaseSensorController: lat=23.123456',
            'D/Other: locType:3 funcs:100 laneAlgType:4',
        ])
        pos = result['positioning']
        self.assertEqual(5, pos['pos_service_manager_hits'])
        self.assertEqual({'true': 1}, pos['has_angle_row_hits'])
        self.assertEqual([1, 2], pos['loc_types'])
        self.assertEqual([2], pos['lane_alg_types'])
        self.assertEqual([484868, 0x40f79ba], pos['funcs'])
        self.assertEqual({'preferences_or_default': 2, 'sensor': 1}, pos['mount_angle_source_hits'])
        self.assertEqual(1, result['vehicle']['byd_speed_log_hits'])
        self.assertEqual(2, result['vehicle']['velocity_pulse_log_hits'])
        self.assertEqual(1, result['vehicle']['base_sensor_controller_log_hits'])
        for secret in ('6.9876', '1.4567', '3.2198', '2.5432', 'secretKey', '88.888', '77.777',
                       '111111111', '23.123456', '13800138000', '1234567'):
            self.assertNotIn(secret, json.dumps(result))

    def test_collect_live_report_uses_only_readonly_adb_and_no_logcat_clear(self) -> None:
        recorded_cmds: list[list[str]] = []
        slept: list[int] = []

        def fake_runner(cmd: list[str], **_kwargs: object) -> SimpleNamespace:
            recorded_cmds.append(cmd)
            joined = ' '.join(cmd)
            if 'getprop ro.board.platform' in joined:
                return SimpleNamespace(returncode=0, stdout='trinket\n', stderr='')
            if 'getprop ro.build.version.release' in joined:
                return SimpleNamespace(returncode=0, stdout='10\n', stderr='')
            if 'getprop ro.build.version.sdk' in joined:
                return SimpleNamespace(returncode=0, stdout='29\n', stderr='')
            if 'getprop apps.setting.product.outswver' in joined:
                return SimpleNamespace(returncode=0, stdout='13.1.22.2205262.1\n', stderr='')
            if 'dumpsys package' in joined:
                return SimpleNamespace(returncode=0, stdout=SAMPLE_DUMPSYS_PACKAGE_OK, stderr='')
            if 'ls -la /sdcard/BydAutoMap/' in joined:
                return SimpleNamespace(returncode=0, stdout=SAMPLE_SDCARD_LS, stderr='')
            if 'dumpsys sensorservice' in joined:
                return SimpleNamespace(returncode=0, stdout=SAMPLE_SENSORSERVICE_NO_TEMP, stderr='')
            if 'date +%s' in joined:
                return SimpleNamespace(returncode=0, stdout='1734343200\n', stderr='')
            if 'logcat -d' in joined:
                self.assertIn('-T 1734343200.000', joined)
                self.assertIn('*:S', joined)
                self.assertIn('LaneAosManager:V', joined)
                for tag in ('PosServiceManager', 'k82', 'BydAutoSpeed', 'VelocityPulse', 'BaseSensorController'):
                    self.assertIn(tag + ':V', cmd)
                return SimpleNamespace(
                    returncode=0,
                    stdout=(
                        '12-16 10:00:01.000 E/LaneAosManager(100): initAos auth:true hasVid:true\n'
                        '12-16 10:00:02.000 E/LaneAosManager(100): onAuthcarTokenError status:-1 errorCode:10028\n'
                        '12-16 10:00:02.100 I/PortableLane(100): authState real=2\n'
                        '12-16 10:00:03.000 I/BydAutoHub(100): BydAutoHub initialize success\n'
                        '12-16 10:00:03.100 I/PosServiceManager(100): init locType:1 laneAlgType:2\n'
                        '12-16 10:00:04.000 I/BydLaneObserverImp(100): onUpdateNaviDiagnosis:2 0\n'
                    ),
                    stderr='',
                )
            raise AssertionError(f'意外命令: {cmd}')

        report = diagnose.collect_live_report(
            serial='10.109.84.226:5555',
            seconds=20,
            adb_bin='adb',
            runner=fake_runner,
            sleeper=lambda s: slept.append(s),
        )

        self.assertEqual(slept, [20])
        self.assertEqual(report['diagnosis']['verdict'], 'no_official_lnds_entitlement')
        self.assertEqual(report['package']['cert_sha256'], [SAMPLE_CERT_SHA256])
        self.assertEqual(report['sensors']['accelerometer_count'], 1)
        self.assertEqual(report['sensors']['gyroscope_count'], 1)
        self.assertEqual(report['sensors']['temperature_count'], 0)
        self.assertEqual(report['logs']['positioning']['loc_types'], [1])
        self.assertEqual(report['logs']['positioning']['lane_alg_types'], [2])
        # 确保没有任何写入/清日志命令
        for cmd in recorded_cmds:
            self.assertNotIn('-c', cmd)
            diagnose.validate_readonly_adb_args(cmd[1:])

    def test_live_report_never_falls_back_to_unbounded_logcat_when_date_fails(self) -> None:
        recorded_cmds: list[list[str]] = []

        def fake_runner(cmd: list[str], **_kwargs: object) -> SimpleNamespace:
            recorded_cmds.append(cmd)
            joined = ' '.join(cmd)
            if 'dumpsys package' in joined:
                return SimpleNamespace(returncode=0, stdout=SAMPLE_DUMPSYS_PACKAGE_OK, stderr='')
            if 'date +%s' in joined:
                return SimpleNamespace(returncode=1, stdout='', stderr='date error')
            return SimpleNamespace(returncode=0, stdout='', stderr='')

        report = diagnose.collect_live_report(
            seconds=5,
            adb_bin='adb',
            runner=fake_runner,
            sleeper=lambda _s: None,
        )
        self.assertFalse(any('logcat' in c for c in recorded_cmds))
        self.assertEqual(report['diagnosis']['verdict'], 'insufficient_log_evidence')

    def test_cli_offline_log_file_and_out_json(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            log_path = Path(tmp) / 'sample.log'
            out_path = Path(tmp) / 'report.json'
            log_path.write_text(
                '12-16 10:00:01.000 E/LaneAosManager(100): vid present:true\n'
                '12-16 10:00:02.000 E/LaneAosManager(100): onAuthcarTokenError status:-1 errorCode:10028\n'
                '12-16 10:00:02.500 I/PortableLane(100): authState real=2\n',
                encoding='utf-8',
            )
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = diagnose.main(['--log-file', str(log_path), '--json', '--out', str(out_path)])

            self.assertEqual(rc, 0)
            parsed = json.loads(buf.getvalue())
            saved = json.loads(out_path.read_text(encoding='utf-8'))
            self.assertEqual(parsed['mode'], 'offline_log')
            # 确认离线报告不包含本机原始文件路径
            self.assertNotIn('log_file', parsed)
            self.assertNotIn(str(log_path), buf.getvalue())
            self.assertEqual(parsed['diagnosis']['verdict'], 'no_official_lnds_entitlement')
            self.assertEqual(parsed, saved)


if __name__ == '__main__':
    unittest.main()
