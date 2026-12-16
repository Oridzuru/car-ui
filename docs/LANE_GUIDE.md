# 人工驾驶车道导航接入

2026-12-16 更新。关于普通导航分车道引导、模拟变道定位和原生车道图层的独立验收，请参阅[模拟器回放说明](../integrations/laneguide-fix/README.md)。下文保留第二桌面的历史验收记录。

目标导航版本为 3.0.605.1，共存应用 ID 为 `com.autonavi.laneguide`，启动类仍为 `com.byd.automap.activity.MainActivity`。桌面不需要定位、账户或车辆身份数据的新权限。

当前用户确认主要围绕第二桌面mode2兼容。主验收版本为test20，覆盖新导航热、冷启动嵌入、搜索与交互、全屏打开后返回，以及第二桌面内持续路线画面。旧PiP渲染调查停止；已有证据和限制作为历史记录保留，不再据此扩展本轮修复范围。

## 默认与已有选择

三个选择分别保留，不互相覆盖用户的非空持久值：

| 用途 | SharedPreferences | 键 |
| --- | --- | --- |
| 原桌面地图按钮 | `launcher_prefs` | `map_app_package` |
| 原桌面嵌入卡片 | `pip_manager_prefs` | `pip_right_app` |
| 第二模式地图 | `mode2_prefs` | `map_package` |

原地图按钮缺省时优先已安装且有启动入口的车道导航，其次社区版高德，最后保留原来的 BYD 地图回退，并保存所选包。第二模式缺省时继承该选择并保存；第二模式中选择地图不会改原桌面的显式选择。

当原地图选择为车道导航且卡片组件缺省时，保存 PackageManager 返回的真实启动组件。`q60.Φ()` 在读取卡片偏好前触发这个初始化，然后继续原版的包校验、显示区创建与嵌入流程。已有 `pip_right_app` 不迁移。旧版 `mu0.Π(Context)` 地图 getter 也调用统一选择逻辑。

因此安装升级不强制改写已有地图。要在已有设置的车机上切换默认，需要在原桌面地图设置、原卡片选择及第二模式选择中按实际需求选择新导航。源码默认策略和设备已保存的选择应分开验收。

## 启动、收藏路线与显示区

新包加入原地图选项、旧 PiP 地图资格和进程保留策略，同时加入 manifest 的包查询；其他包与原权限集合保持原样。AppHost 通过 PackageManager 获取新包的真实 Activity，不把应用 ID 当作 Java 类包名。全屏与返回继续使用现有显示区所有权和启动票据。

新包源码中的 `EmptyJumpActivity → ia3.a()` 冷启动分支强制使用 display 0。第二模式的坐标 URI 请求直接启动 MainActivity 并指定当前虚拟显示区，避免经过该中转 Activity。

回家与公司使用该版本 MainActivity 已实现的 String extra：

| 快捷入口 | extra 键 | extra 值 |
| --- | --- | --- |
| 回家 | `protocol_type` | `protocol_type_go_home` |
| 去公司 | `protocol_type` | `protocol_type_go_company` |

MainActivity 的 `protocolCallProcess()` 分发到收藏路线模块，并在处理后删除 extra。旧版按钮使用显式 MainActivity 和主屏 launch options；第二模式指定原虚拟 display。未猜测 `bydautomap://navi2SpecialDest` 的查询参数。社区版仍使用其已有 `androidauto` 协议；社区版专有日夜广播不发给车道导航。

## 第二桌面正常用户路径

旧桌面右上方的“桌面模式”按钮打开“默认桌面模式”对话框，选择第二项“第二桌面模式”。选择通过原对话框保存 `mode2_prefs/desktop_mode=modern`，并自动打开已保存的地图。第二桌面底部六项dock最右侧也有“桌面模式”；侧栏顶部最右设置图标中的首项“默认桌面模式”通向同一对话框。

地图面板默认在左侧，占76%；已有比例和左右交换选择继续保留。地图右上角操作条依次为“选地图 / 重试 / 放大”。点击“选地图”，在“选择桌面地图（优先车道导航）”中选择包名 `com.autonavi.laneguide` 的条目，即保存mode2地图选择并启动嵌入；导航已运行或未运行时都使用同一入口，失败时可点“重试”。

地图左下角快捷条依次为“回家 / 去公司 / 全屏打开”。“全屏打开”使用显示区所有权交接打开主屏导航；右上角“放大”只扩大当前桌面内地图面板，不能替代全屏往返验收。之后通过系统HOME（智UI为默认桌面时）或最近任务返回智UI，恢复已保存的第二桌面与地图卡片。布局依据见 `ModernDesktop.java` 的 `modeDialog()`、`build()`、`pickApplication()` 和 `resume()`。

test20为地图AppHost预留底部60dp，即快捷条44dp、底部8dp及原生画面与快捷条间8dp；真实Surface在快捷条上方结束，原生退出/更多按钮可单独点击。仅地图AppHost有此预留，侧栏应用、右上操作条和地图比例不变。

## 安装与生命周期接受门槛

安装时分别核对桌面APK与导航APK摘要；正式选定组合为上述test20桌面及 `automap3_integration_release.apk`；本次9795m长路线所用导航SHA256为 `3901f0a41cc592f5112b2cc91d823e92f7c9213df668f4b948d00946fe964866`。更换导航兼容变体后的结果须另记新摘要，不能将此前整条路线结果直接归给新变体。完成原版ADB/辅助功能授权和Core连接后，通过正常地图选择入口嵌入；已有显式地图偏好保留。

- 冷启动：导航未运行时由第二桌面打开，在真实卡片内点击Search并返回Main，页面树与宿主画面均正确更新。
- 全屏返回：通过“全屏打开”实际移到主屏，再正常返回智UI；确认地图恢复虚拟显示区后，再点击Search并返回Main。PID稳定、Surface有效、AppHost active/started或Core DOWN/UP已送达均不能单独算交互通过；原生按钮必须实际触发目标页面，像素与页面树一致。
- 生命周期：允许Android按原生命周期重建Activity，记录前后Activity identity、导航PID及display归属；不以禁止recreate为目标，也不能将人工调用recreate作为用户路径已经修复的证明。

test20冷nav PID6251曾通过Search/back；随后全屏返回虽同PID重嵌display2且坐标送达，Search未进入（Main树88节点），实际recreate后进入Search树121节点。后续从未attach的干净重启仍复现短点击无响应，因此正常冷/热短点击与全屏返回交互尚未通过，按用户授权暂搁。不能用早期成功样本、同PID或hooks期间的成功率替代通过结论。

仅移除新增manifest density的fe451导航实验仍未解决问题，也没有完整长路线证据，不作为final交付。正式交付保留3901导航与test20桌面；人工recreate、Frida/Core probe、输入状态检查及AVD渲染实验仅作诊断，没有注入生产delay、补造终点、定时invalidate或软件渲染fallback。外部辅助尚未给出可验证fix；OpenCode实际Grok4.7/xhigh运行300.45秒达上限，无分析正文；Kimi实际K3/max运行300.63秒、退出143，也没有最终rootcause、patch或生产改动。标准源码ZIP可以在明确这些限制后交付，不能标整体无障碍输入兼容通过。

## 本地验证与设备验收

test19补充原版PiP的触摸通道。原Surface监听器仅支持 `byd.launcher.touch` Binder；独立Core服务已经连接并不代表该Binder存在。`LegacyTouch`包装原监听器，DOWN先尝试原Binder连接，缺失时通过已有CoreTouch发送 `injectTouch`。每段手势固定通道，Core的终端事件和写入检查完成后才允许下一段切回Binder；坐标用原始Surface本地坐标按实际虚拟显示尺寸缩放一次。

桌面模式、全屏所有权、最小化、PiP隐藏和显示释放会取消旧触摸；原版双指上滑关闭与应用选择菜单继续使用原处理。快捷卡地图logo是全屏打开入口，实际地图画面来自右侧PiP Surface，两者分开验收。test19没有改变原版首启关闭PiP的默认设置；AVD验收fixture须记录并恢复原偏好，不作为APK默认值。

2026-10-17，test20的本地验证（继承test19输入回归，并增加原生Surface与footer实际布局不重叠断言）：

- `python3 scripts/test.py logic`：127项通过，包含13项旧PiP触摸回归，并覆盖缺省持久化、既有选择保留、原卡片组件、全屏返回、新包坐标URI与回家/公司命令。
- `python3 scripts/test.py render`：13项通过。
- `python3 scripts/test.py jvm`：Policy、SessionState、LyricTimeline 三套通过。
- `python3 scripts/test.py tooling`：20项通过。
- 最终签名APK重新解包门禁、签名、对齐、原类/权限/资产保留和5682个资源ID检查通过；1131项资源审计无意外变化，最终smali地图保活谓词九输入通过。详见 [test20记录](reviews/test20-mode2-map-footer.md)；test19保留为 [历史记录](reviews/test19-legacy-pip-touch.md)。

自动化测试中的外部命令通道是test fake；以下是父进程另行执行的AVD真实验收，不能互相替代：

| 版本与路径 | 已确认 | 不能据此认定 |
| --- | --- | --- |
| test20，APK SHA256 `cfb784be181aa6e89046e20fb3e6997db3ca40784c842c1d5b6d5073d1d83c2e` | 已实际安装、Core真实连接、Surface高747px且footer独立显示；原生搜索/设置/导航页正常点击；第二桌面“回家”真实protocol路线9795m/14段/13灯完成927帧、927.3秒，79次TTS全部完成、焦点79次取得/释放、错误0；进程及display2全程稳定，原生到达一次，最终正常回Main；多时点文字、GL地图、自车、绿路和相机同步 | 截图仍为道路定位，NaviDiagnosis原始6/2（NaviRestore/RecommendNavi），不是持续RefineNavi1；不能认定持续单车道定位通过。正常冷/热短点击与全屏返回未通过，按用户授权暂搁 |
| test19，APK SHA256 `b34d7cc4934ef580b9289671b94fe92f822fbe5b0d991c4ecc4fbb288fb54330` | 实际安装后三份地图偏好自然持久化为新导航；Core真实连接；旧PiP display3及Surface有效；touchprobe确认DOWN/UP全链收到，真实Search页面可见 | 整条路线持续在PiP正确渲染；拖动/多指及正常热、冷切换全部通过 |
| test18，第二模式短路径 | 已证明新导航嵌入、搜索、全屏打开与返回恢复 | test19第二模式热、冷切换已验收 |
| test18，导航PID31740的940帧、83次TTS长路线 | 导航过程与音频已有实际证据 | test19完整PiP路线通过；该次存在普通View像素滞后，且中途移回display0，不能算全程PiP验收 |

此前ANGLE/Vulkan SwiftShader AVD中，旧PiP与mode2均有实际页面树/数据更新而宿主像素停留旧页的证据。软件Decor layer和HWUI partial/buffer-age实验未解决问题；AVD改用host GLES（Google/Apple M1 Pro/Metal）后，mode2冷启动Search已有像素与树同步的实际对照，test20继续在该backend验收。这是AVD测试环境变更，相关探测没有作为生产软件渲染fallback或定时invalidate写入APK。旧PiP调查已停止；操作路径错误的weather-script截图继续排除。

test20完整第二桌面路线已完成。GPS回放间隔中位数0.999996秒、最大1.033498秒，Frida server全程不存在、debug_app为null；导航PID3755/zygote176和桌面PID4475保持，display2全程嵌入，未中途全屏。25/115/160/340/655/835秒截图确认距离与GL同步，自车、绿路和相机跟随持续可见，到达后正常回Main。原始记录为本地证据目录中的 `mode2-final-summary.json`、`mode2-final-result.json`、`mode2-final-launcher.jsonl` 及对应截图。

本次3D画面与SD→HD回退不等于真正持续单车道定位：截图UI一直显示道路定位，NaviDiagnosis原始6/2（NaviRestore/RecommendNavi），并非持续RefineNavi1，因此持续单车道定位仍未通过。短点击与全屏返回尚未通过并按用户授权暂搁；去公司收藏协议未完成本轮最终实测；旧版PiP不再作为本轮主验收目标。未连接真实车机，车辆音频、真实GPS、胎压与车控仍待实车验收。
