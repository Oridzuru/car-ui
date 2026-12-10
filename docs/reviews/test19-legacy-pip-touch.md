# test19 原版 PiP 触摸通道

产物为 `outputs/zhui-mode2/test19/智UI-1.1-mode2-test19.apk`，versionCode21 / versionName1.1-mode2-test19，SHA256 `b34d7cc4934ef580b9289671b94fe92f822fbe5b0d991c4ecc4fbb288fb54330`。保留工程原有未提交更改，没有stage、commit或push。

当前用户将主验收范围明确为第二桌面mode2兼容。后续以test19中新导航热、冷启动嵌入、搜索交互、全屏往返和持续路线画面为准，等待实际验收结论后再更新最终源码ZIP。旧PiP渲染研究停止；本记录保留其既有问题与验证结果，不把旧PiP成功或失败直接代作mode2结论。

## 问题与改动

原版PiP的右侧Surface监听器只使用 `byd.launcher.touch` Binder。父进程此前在AVD已确认PiP的真实虚拟显示、导航任务与画面存在，Surface/VD均1422×960，但Binder为空；Core服务连接正常。此状态下原版监听器仍消费触摸，却没有发送输入的备用通道。旧桌面快捷卡logo与实时PiP画面是两个独立入口，不能以logo显示证明PiP可交互。

本轮源码改动：

- 新增 `LegacyTouch.java`，包装原 `o.q60.ͼ()` 安装的Surface触摸监听器。DOWN尝试连接原Binder；Binder可用时委托原监听器，缺失时复用现有CoreTouch与原Core服务的 `injectTouch`。
- 每段手势固定通道。Core上一段终端事件及主线程写入检查全部完成前，下一段也继续使用同一Core队列，防止旧UP/CANCEL晚于新Binder DOWN。CoreTouch只增加同步确认计数和 `settled()` 判断，不更换原协议。
- Core使用原始Surface本地坐标及Surface/VD真实尺寸，只缩放一次。保留pointer ID、action index及downTime；原Binder路径继续自行缩放。
- q60隐藏时取消手势，VD释放前关闭旧队列；LegacyPip切换第二模式、取得全屏所有权、最小化/退出时取消旧输入。取消覆盖已抬手但终端事件仍排队的情况。新的DOWN保留已完成的快速连续点击。
- `scripts/patch_apk.py` 增加q60的监听器包装、隐藏取消及释放取消三个hook。均在现有寄存器内完成。最终APK的校验直接检查实际重解包后的hook及顺序，兼容Apktool重新命名label和插入debug指令。
- `scripts/release.py` 更新test19；README和导航接入说明记录触摸通道与验收边界。未增加权限，未改原ADB类、车辆逻辑或PiP默认偏好。

新增 `tests/android/LegacyTouchTest.java` 的13项行为回归；`scripts/test.py touch` 可单独运行。构建校验器新增三项工具回归，防止重解包格式变化掩盖缺失/反向hook。独立只读复核确认反射字段和方法匹配原public定义，三个smali hook寄存器合法。

## 已执行的本地验证

| 命令 | 结果 | 本机日志 |
| --- | --- | --- |
| `python3 scripts/build.py` | 从原APK全新解码、编译、对齐、签名成功 | `build/test19-final-build.log` |
| `python3 scripts/verify.py` | 对上述签名APK重新解包，全部发布门禁通过 | `build/test19-verify.log` |
| `.local/venv/bin/python scripts/resource_audit.py` | 1131项资源无意外变化，既有4项定向修改保留 | `build/test19-resources.log` |
| `python3 scripts/test.py logic` | 127项通过，包含13项LegacyTouch回归 | `build/test19-final-logic.log` |
| `python3 scripts/test.py render` | 13项通过 | `build/test19-render.log` |
| `python3 scripts/test.py jvm` | Policy、SessionState、LyricTimeline三套通过 | `build/test19-jvm.log` |
| `python3 scripts/test.py tooling` | 20项通过 | `build/test19-tooling.log` |
| `python3 scripts/test.py smali` | 对实际最终APK地图保活谓词的9个输入通过 | `build/test19-smali.log` |

TDD证据：缺少LegacyTouch时新增9项先失败；queued-UP生命周期取消、旧Core终端与新Binder手势交叉、CANCEL主线程确认三个边界也分别先红后修复。日志保留于 `build/test19-red.log`、`build/test19-terminal-red.log`、`build/test19-confirmation-red.log`。测试期间修正过Robolectric未附着Surface的清理空值；最终127项完整重跑通过。Robolectric旧套件仍有Surface CloseGuard提示，未形成断言失败；本轮fixture会关闭自己的Activity和输入队列。

最终发布门禁包括原类完整保留、11个原类改动白名单、原ADB类逐字一致、原assets/native逐字一致、DEX范围、测试桩未入包、原权限集合、5682个资源ID、签名证书及对齐。`verification.json`、`signature.txt`、`resource-audit.json`及源码包清单保存在test19输出目录。

## 当前真实AVD验收结论

以下由父进程实际操作并确认；本实现与构建子任务未操作AVD、ADB或Frida。签名APK保持本记录开头的 `b34d7cc4…` 摘要，没有因后续诊断或本次文档更新重建。

| 版本 | 当前证据 | 验收边界 |
| --- | --- | --- |
| test19 | 实际安装后，`launcher_prefs/map_app_package`、`mode2_prefs/map_package`及`pip_manager_prefs/pip_right_app`三份偏好自然持久化为新导航或其真实组件 | 这是AVD上的已保存选择，不能仅由静态fallback推导，也不代表修改了真实车机原有显式偏好 |
| test19旧PiP | 原生Core连接后display3真实创建、Surface有效；`legacy touch Core display=3`日志与touchprobe确认DOWN/UP全链接收；实际Search页面可见 | 证明真实Core输入到达并有原生UI响应，尚不代表所有页面持续正确合成、拖动/多指或完整路线通过 |
| test18第二模式短路径 | 已有嵌入、搜索、全屏打开及返回恢复的实际证据 | test19的正常热、冷切换仍待最终验收，不能借用旧版本结果直接判定 |
| test18长路线，导航PID31740 | 940帧、83次TTS的导航证据 | 该次发生PiP普通View像素滞后，且中途移回display0；不能记为test19整条PiP路线通过，也不能记为全程PiP画面通过 |

## 已停止调查的旧PiP渲染问题记录

已有有效证据包括实际Settings页面树与host旧MainMap像素不一致，以及长路线中TextView数据持续更新、画面公里数停在旧值。软件Decor layer探测只更新一帧，后续产生黑色残留，不能作为正式修复。AVD临时 `debug.hwui.use_partial_updates=false` 实验没有证明修复；未把软件fallback、定时invalidate、假文字或假回调加入生产源码。

此前weather-script在原生退出二次确认尚未结束时继续点搜索，路径操作有误；该组截图排除出渲染故障证据。不同冷启动后的PID与窗口状态快照分别归属各自进程，不能跨PID推定当前状态，也不预设强制recreate是根因。

旧q60与AppHost的五级VD flags相同，均为7179/3083/2059/2058/10，Surface format也同为-1；原SurfaceView显式willNotDraw与layer0符合Android默认行为。曾记录旧q60多处setFixedSize、mode2使用布局尺寸的初始化差异；当前不继续该对照实验，没有据此修改生产源码或宣称修复。

## 尚待第二桌面主验收

test19当前主验收为第二桌面mode2：新导航已运行和未运行时的正常嵌入、搜索交互、地图左下角“全屏打开”与返回智UI恢复，以及完整路线中普通View和native地图持续正确显示。正常入口为“桌面模式→第二桌面模式”，地图右上角“选地图”选择 `com.autonavi.laneguide`；右上“放大”只改变桌面内面板，不能替代主屏全屏验收。fallback日志必须结合实际原生页面与画面变化判断，不能仅凭DOWN日志、ViewHolder更新或到达/TTS判定持续渲染成功。旧PiP关闭/重建及其完整路线不再是本轮主验收目标。

原版PiP默认关闭及用户显式地图选择保持；AVD fixture只为验收使用，验收结束后须按原journal恢复，本文不将其记为已恢复。没有连接或修改真实车机。已进入底层 `sendRawDirect` 的一次在途写无法撤回，后续CANCEL按同一worker串行发送；该既有异步窗口不等于可以取消已经执行的操作。
