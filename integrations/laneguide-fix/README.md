# 车道引导与 Android 10 模拟器回放

适用包为 `com.autonavi.laneguide` 3.0.605.1。保留已有共存和启动逻辑，使用原导航页面的路线与车道回调。脚本会在指定模拟器上重启导航进程并回放位置。请在可联网、已完成应用首启并授予定位权限的测试 AVD 中运行。

## 如何判断画面

| 观察项 | 数据和含义 |
| --- | --- |
| 推荐车道 | 根据普通导航的 `backLane`、`frontLane` 画车道方向与推荐范围。没有定位标记时只表示路线建议。 |
| 模拟定位 | 仅在显式传入 `--lane-changes` 的 Android Emulator 上，根据 GPS 位置到测试参考线的有符号横向距离推算车道。左起编号，跨线时暂不报车道号。 |
| 原生车道图层 | `enterLaneChanged enterLane: true` 表示原生页面发生了切换，需结合实际画面核验。SDK 数据可用、普通车道箭头、推荐视图都不能单独证明原生图层显示。 |
| 原生单车道定位 | 另查 `onUpdateNaviDiagnosis:1` 是否持续、原生定位标签和画面是否一致。模拟车辆和模拟车道序号不作为实车精度证据。 |

## 构建和运行

在项目根目录执行。依赖仓库的 Android SDK、JDK、apktool 和本地签名配置。构建器按 `patch.py` 的 SHA-256 锁定本地车机包。APK、密钥和测试记录均不随源码分发。

```sh
base=integrations/laneguide-fix
apk=outputs/laneguide-fix/avd/laneguide-compatible.apk
python3 -m unittest discover -s "$base/tests" -v
python3 "$base/build.py" "$apk"
python3 "$base/verify.py" "$apk"
```

将 Android SDK 的 `platform-tools` 加入 PATH 并设置 `ANDROID_HOME`。本轮使用 ARM64 的 `byd_di3_api29`，分辨率 1920×1080、密度 240、Host GLES。可在单独的终端启动隔离实例。退出时丢弃本次安装、GPS 和应用数据变化。

```sh
"$ANDROID_HOME/emulator/emulator" -avd byd_di3_api29 -port 5580 \
  -read-only -no-snapshot -gpu host -no-audio -no-boot-anim
```

在能使用 `adb` 的终端中，确认 Android 已启动，再执行以下命令。安装仅适用于无同名应用或已安装相同签名版本的测试 AVD。原车机提取包签名与本地构建不同，勿直接用于实车升级。

```sh
serial=emulator-5580
test "$(adb -s "$serial" shell getprop ro.kernel.qemu)" = 1 &&
  adb -s "$serial" install --no-incremental -r "$apk"
run=$(mktemp -d)
python3 "$base/replay.py" --serial "$serial" --route g4 --lane-changes --out "$run/g4"
python3 "$base/replay.py" --serial "$serial" --route north --seconds 75 --lane-changes --out "$run/north"
python3 "$base/replay.py" --serial "$serial" --route g4 --seconds 20 --out "$run/control"
```

脚本通过路线协议进入普通“开始导航”页面，等待自动算路后按秒发送轨迹。默认每 8 秒截图。每次使用新目录，保存截图、白名单信号 `signals.txt` 和汇总 `summary.json`。退出时发送零速度，清理本次临时参考线。测试前已存在的同名文件会使脚本中止。进程被强制杀死时可能留下过期文件，需确认来源后再清理。

## 测试几何和限制

- 两条道路的参考折线取自 [OSRM](https://project-osrm.org/docs/v5.24.0/api/) 路由结果，地图数据 © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright)，使用 ODbL 1.0。回放使用打包在仓库中的折线，实际算路由导航应用完成，路线和车道提示可能随服务状态变化。
- 测试把折线定义为左起第三车道中心，假设等宽 3.6 米。脚本只上传折线与过期时间，随后向右偏移 3.6 米起步，在第 8–16、24–32、40–48 秒平滑变道。应用独立读取模拟器 GPS 并投影。连续有车道信息时，预期车道顺序为 4 → 3 → 2 → 3。该模型不能用于真实道路识别。
- 只有 `ranchu` 或 `goldfish` 上有效的临时文件和新鲜 GPS 样本可触发模拟标记。测试参考线只适用于本次的四车道和五车道样本。参考线失效、坐标超界、缺少定位时，仅保留可用的路线建议。无有效推荐或导航信息过期时收起视图。原生图层接管时，普通引导视图退出。
- 用户关闭 `laneOpen` 后，兼容视图也会停用。本地生效授权状态固定为 `5` 以启用车道引导，真实服务端状态（`authState real=`）仍写入日志用于诊断；`laneNaviEnable` 在本地开发阶段始终写入 `true`，云端灰度结果不会将其改回 `false`。`laneOpen` 仅在未设置时默认开启，不覆盖用户关闭状态。服务明确返回无权益、关闭、未开通或过期（`0..3`）时会停止旧兼容层合成的额外联网事件。厂商授权、地图覆盖与车端高精度定位仍需独立验证。


## 结果复核

1. 检查 `signals.navigation_progress` 中的路程增长和崩溃数，再看 `standard_lane_guidance` 是否有普通车道回调。
2. 对照 `recommended_lane_overlay.samples` 和同一时刻的截图。标记车辆的位置只由模拟器 GPS 与参考折线计算，`signals.emulated_lanes` 记录实际绘制时的编号，去掉相邻重复值。
3. 不传 `--lane-changes` 的对照组应有推荐信息，`emulated_lanes` 为空。原生图层切换和单车道诊断在 `native_lane_level` 下单独计数。无错误码记录不能证明服务已经开通。
4. 复跑时保持导航页面在前台。若只看到地图，可检查路线是否已经算出、网络和应用位置权限、是否停在全览或曾手动关闭车道功能。无方向或有矛盾的车道数据不作推测。特别用途车道和超过八条车道的路段可能只保留原应用的提示。

本次 AVD 的位置接收器将 RMC 中的数值直接传入 Android 的米每秒字段。脚本按该镜像实测行为发送，不能将这组构造的报文用于真实 GNSS 设备。`geo fix` 后读取的航向可能暂时为零，横向定位采用折线走向，不依赖该瞬时值。截图可能包含当前页面内容，请在分享前检查。
