# 智UI 双模式车机桌面

工程目录：`~/gitProject/personProject/car-ui`。基于用户提供的智UI 1.0 APK，保留旧版桌面并增加可选择的第二桌面。这是 APK 补丁工程，原应用主体由原始 APK 提供；Java 模块、限定 smali 补丁、资源覆盖和测试均在本工程维护。

目标：驱逐舰05 2022年55km尊贵型，Android10 / 1920×1080 / density240；当前主验收为第二桌面mode2接入人工驾驶车道导航 `com.autonavi.laneguide` 3.0.605.1，保留高德社区版 `com.autonavi.amapautoclone` 8.1.0.600185与其他显式地图选择；音乐使用QQ车机版 `com.tencent.qqmusiccar` 3.16.0.2。

## 目录

| 路径 | 内容 |
|---|---|
| `app/src/main/java/` | 第二桌面生产 Java 模块 |
| `app/src/compileOnly/java/` | 原应用接口编译桩，仅供编译，不进入 APK |
| `app/src/main/assets/`、`resource-overrides/` | 新增壁纸和限定原版资源修改 |
| `scripts/` | 准备、构建、测试、最终 APK 校验和源码打包 |
| `tests/android/`、`jvm/`、`smali/`、`tooling/` | Android 控件/输入、纯 JVM、原版地图保活、构建工具回归 |
| `tests/device/` | 仅本机保留的独立实机探针，由 Git 忽略 |
| `build/` | 自动生成的 Apktool 工程、原版基线、DEX、测试类及日志，Git 忽略 |
| `cache/` | Robolectric 离线依赖，Git 忽略 |
| `inputs/`、`tools/` | 原 APK 和本机 Apktool；二进制 Git 忽略 |
| `outputs/zhui-mode2/` | 各版本 APK、校验报告及预览，Git 忽略 |
| `archive/work/` | 完整保留的旧开发目录、反编译和设备证据，Git 忽略 |
| `work` | 指向 `archive/work` 的历史链接兼容入口，后续开发使用上面的新目录 |
| `docs/` | 重建说明、迁移校验、审查记录和历史设计 |

## 开发

JDK17、Android SDK35、build-tools36.1.0、Apktool3.0.3、Python3.11+。将 `local.config.example.json` 复制为 Git 忽略的 `local.config.json`，填写工具与项目外现有签名文件路径。口令只存在独立口令文件中，不写入配置。环境变量可覆盖本机配置。

```sh
python3 -m venv .local/venv
.local/venv/bin/python -m pip install -r requirements-dev.txt
.local/venv/bin/python scripts/build.py
.local/venv/bin/python scripts/verify.py
.local/venv/bin/python scripts/resource_audit.py
.local/venv/bin/python scripts/test.py logic
.local/venv/bin/python scripts/test.py render
.local/venv/bin/python scripts/test.py jvm
.local/venv/bin/python scripts/test.py smali
.local/venv/bin/python scripts/test.py tooling
.local/venv/bin/python scripts/package_sources.py
```

`build.py` 每次从校验过摘要的原 APK 重建，不依赖旧 `work/`。`verify.py` 重新解码最终签名 APK，不使用手工留下的校验目录。构建类与测试类分别生成。详见 [重建说明](docs/REBUILD.md)。

## 当前版本 test20：第二桌面长路线已完成

`outputs/zhui-mode2/test20/智UI-1.1-mode2-test20.apk`，versionCode22，SHA256 `cfb784be181aa6e89046e20fb3e6997db3ca40784c842c1d5b6d5073d1d83c2e`。地图AppHost底部预留60dp，使原生导航退出/更多按钮与桌面快捷条分开，间隔8dp；侧栏AppHost、右上工具条、比例及旧桌面保持。

本地逻辑127项、渲染13项、工具20项、JVM三套、最终smali九输入及签名APK门禁通过。AVD已实际安装并连接Core，原生Surface高747px，宿主正常点击能打开原生搜索/设置/导航页，底部按钮与footer互不遮挡。第二桌面“回家”真实protocol启动的9795m/14段/13灯路线已完成：927帧、927.3秒，79次TTS全部完成且音频焦点全部释放，错误0；导航与桌面进程稳定，全程保留display2嵌入，没有中途切全屏。多时点截图中距离文字与GL地图同步，自车、绿色路线及相机跟随真实可见，原生到达回调一次并正常返回Main。

**本次只能确认第二桌面整条路线嵌入、音频和3D画面持续工作，不能认定真正持续单车道定位通过。** 截图UI一直为“道路定位”，NaviDiagnosis原始值为6/2（NaviRestore/RecommendNavi），并非持续RefineNavi1；3D渲染及SD→HD回退不能代替该定位结论。

正式交付组合为桌面test20与导航 `automap3_integration_release.apk`（SHA256 `3901f0a41cc592f5112b2cc91d823e92f7c9213df668f4b948d00946fe964866`），对应上述完整路线。**短点击、Search/back及全屏返回交互仍不稳定，尚未通过；按用户授权暂搁，不能称整体无障碍输入兼容通过。** 移除manifest density的fe451实验未解决问题、未完成整条路线，不作为final交付。

当前AVD采用host GLES（Google/Apple M1 Pro/Metal）。人工recreate、Frida hooks、Core输入probe及软件渲染/HWUI实验均仅为诊断证据，没有成为生产修复。外部辅助尚未给出可验证fix：OpenCode实际Grok4.7/xhigh运行300.45秒、Kimi实际K3/max运行300.63秒，均达到上限而没有最终根因、可验证patch或生产改动。详细边界见 [接入说明](docs/LANE_GUIDE.md) 和 [test20记录](docs/reviews/test20-mode2-map-footer.md)。标准源码包为 `outputs/zhui-mode2/test20/第二模式修改源码与测试.zip`，配套逐文件 `source-manifest.json`；历史“路线待完成”ZIP保留。

## test19 历史版本

`outputs/zhui-mode2/test19/智UI-1.1-mode2-test19.apk`，versionCode21。在test18车道导航接入上补齐原版PiP缺少 `byd.launcher.touch` Binder时的触摸：复用原Core服务，按实际Surface与虚拟显示尺寸映射坐标，并在全屏、切换桌面、隐藏或释放PiP时取消旧手势。Binder正常时仍走原监听器；旧PiP默认开关和用户已有地图选择保持。

## test18 导航接入

`outputs/zhui-mode2/test18/智UI-1.1-mode2-test18.apk`，versionCode20。支持高德车道导航 `com.autonavi.laneguide` 3.0.605.1，覆盖旧桌面按钮、默认嵌入卡片及第二模式；使用该包真实 MainActivity 与收藏路线协议，保留已有显式地图选择。默认策略、三处偏好及验收边界见 [车道导航接入说明](docs/LANE_GUIDE.md)。

## test17 基础版本

`outputs/zhui-mode2/test17/智UI-1.1-mode2-test17.apk`，versionCode19。

比例菜单新增“默认比例”，恢复地图76%、应用24%，保留左右顺序。QQ音乐卡片新增播放进度条和已播放/总时长；QQ车机3.16的系统会话计时可跨歌曲保持不变，改用QQ第三方播放信息广播校准实际进度，并同步歌词与播放/暂停按钮。仅在卡片运行期间读取，停止后注销；标题、专辑与时长用于过滤旧歌消息。真实进度失联时等待新样本，避免退回失效会话计时。较小卡片优先保留歌词、进度和控制；点击歌曲信息仍可打开音乐。

本版在test16基础上继续修改，保留其全屏、旧PiP与车控处理。校验和实机记录见 `docs/reviews/test17-ratio-qq-progress.md`。

## test16 基础版本

`outputs/zhui-mode2/test16/智UI-1.1-mode2-test16.apk`，versionCode18。保留地图默认85%显示密度及100%选项、全宽歌词、胎压、原车控和旧版模式。

本轮继续审查test15：显式桌面模式选择会取消过期全屏请求；离开后延迟旧PiP恢复等到可见再执行；更换地图及时恢复卡片。最小化/退出和全屏期间拦截旧自启动、PiP关闭的返回首页回调；成功全屏的保护在同进程Activity销毁后保留至用户返回。旧清理和普通自启动功能保留，不强停高德。test15的小按钮、上下居中及间距保持。详见 [深度审查记录](docs/reviews/test16-deep-review.md)。

最小化将智UI任务退到后台；退出先打开其他桌面，再移除智UI任务。两者均不结束高德进程，不修改默认桌面或权限；退出保留原车控后台服务。

原 ADB 保持 localhost 默认5555、候选5037；8888是独立车辆IPC。当前已有本地构建、自动化测试和AVD部分真实交互证据，mode2完整长路线已完成，短点击及全屏返回交互未通过并按用户授权暂搁。尚未连接目标车辆；厂商任务移屏、音频、QQ歌词覆盖率及真实胎压/车控须在停稳的目标车机继续验收。
