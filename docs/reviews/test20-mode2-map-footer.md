# test20 第二桌面地图底部操作区

产物为 `outputs/zhui-mode2/test20/智UI-1.1-mode2-test20.apk`，versionCode22 / versionName1.1-mode2-test20，SHA256 `cfb784be181aa6e89046e20fb3e6997db3ca40784c842c1d5b6d5073d1d83c2e`。**正式交付保留本版桌面与3901导航；完整路线与footer布局通过，短点击/back/全屏返回交互未通过并按用户授权暂搁。持续单车道定位尚未通过，不标整体无障碍输入兼容通过。**

## 精确源码与产物复核

以留存test19源码ZIP逐文件对照当前 `app/`、`scripts/`、`tests/`，代码差异仅三个文件：

- `ModernDesktop.java`：仅把地图AppHost的FrameLayout底边距设为60dp，组成是快捷条44dp、底部8dp及原生画面间隔8dp。右上工具条、地图比例、侧栏AppHost、旧桌面和原生导航逻辑保持。
- `scripts/release.py`：versionCode21→22、test19→test20及对应输出目录。
- `tests/android/RenderTest.java`：现有渲染用例增加实际Surface与快捷条转到共同坐标系后的边界断言，要求间隔至少8dp、宽度保留且原生显示高度不少于100px。覆盖普通布局、紧凑分屏/左右交换、大字体、1280×720及手机横屏。

没有在test20修改AppHost/CoreTouch协议或导航APK。最终签名APK重新解包后，`ModernDesktop.smali`实际包含 `dp(60)` 写入地图LayoutParams.bottomMargin，再把该params交给mapHost，证实产物包含本次布局修改。现有未提交工作均保留，没有stage、commit或push。

## 本地验证与发布门禁

| 命令 | 结果 | 日志 |
| --- | --- | --- |
| `python3 scripts/build.py` | 从校验过的原APK全新构建、对齐、重签成功 | `build/test20-build.log` |
| `python3 scripts/verify.py` | 对上述精确SHA签名APK重新解包，20项聚合发布门禁通过，包含15项原PiP所有权/触摸hook检查 | `build/test20-verify.log` |
| `.local/venv/bin/python scripts/resource_audit.py` | 1131项资源无意外变化，既有4项定向修改保留 | `build/test20-resources.log` |
| `python3 scripts/test.py logic` | 127项通过 | `build/test20-logic.log` |
| `python3 scripts/test.py render` | 13项通过，包含新增实际布局非重叠断言 | `build/test20-render-final.log` |
| `python3 scripts/test.py tooling` | 20项通过 | `build/test20-tooling.log` |
| `python3 scripts/test.py jvm` | Policy、SessionState、LyricTimeline三套通过 | `build/test20-jvm.log` |
| `python3 scripts/test.py smali` | 最终APK地图保活谓词九输入通过 | `build/test20-smali.log` |

新增语义断言先红复现：普通布局Surface底部952px、快捷条顶部848px；紧凑布局分别540px与436px，存在实际重叠。预留后通过，代表性紧凑布局的Surface仍达到可用高度，无需另加缩小预留分支。红日志为 `build/test20-layout-red.log`。初次渲染与构建同时读取重建中的资源目录，导致原图标暂缺；构建结束后顺序重跑的完整渲染13项通过，以 `test20-render-final.log` 为准。

门禁还验证原类完整保留、11个原类白名单、原ADB类及原assets/native逐字一致、DEX范围及注入DEX与构建匹配、编译桩/测试类未入包、权限集合、5682个资源ID、minSdk24/targetSdk34、签名证书及对齐。当前APK摘要与 `verification.json`、实际解包 `verified.sha256` 一致；没有发现缺失门禁或额外生产代码差异。

## 真实AVD交互与完整路线验收

以下实际操作由父进程执行，本复核子任务没有操作AVD、ADB或Frida。

- test20已实际安装，Core真实连接；新地图Surface高度747px，桌面footer独立显示。原生底部退出/更多按钮与footer分开，宿主display0正常点击原生更多后能打开设置/导航页。
- 已查看 `test20-ready.png` 的真实Search页、`test20-explicit-host-settings.png` 的真实设置页，以及 `test20-home-route.png` 的真实路线页；这些图像不是Robolectric占位预览。证据位于 `/Users/kamibako/Downloads/automap_build/evidence/20261017-network-long/`。
- 从第二桌面快捷“回家”使用真实protocol启动9795m路线，14段、13个信号灯，pathId1162487360；该次nav PID3755、car-ui PID4475、display2。主控停诊断server后进行GPS回放。
- 约25秒检查点，主控确认真实3D自车、绿色路线与相机跟随；距离9.7→9.5km、转向67m左转→117m右转，原生底部按钮与footer互不遮挡。该初始检查点之后继续完成以下完整路线验收。

完整 `mode2-final` 回放结果由主控提供，并已对照本地 `mode2-final-summary.json` 和 `mode2-final-result.json`：

- 9795m、14段、13灯；927帧、927.3秒；GPS间隔中位数0.999996秒、最大1.033498秒。
- TTS提交79次、完成79次；焦点取得79次、释放79次；错误0。原生 `onNaviArrive:0,0` 恰好一次，最终正常回Main。
- nav PID3755、zygote176稳定；launcher监控全程car-ui PID4475/nav3755/display2，没有中途全屏。Frida server全程不存在，debug_app为null。
- `mode2-final-25/115/160/340/655/835.png` 多时点截图中，距离文字与GL地图同步更新，真实自车、绿色路线及相机跟随可见。持续显示区归属记录为 `mode2-final-launcher.jsonl`；完整记录与截图均位于前述本地证据目录。

**定位能力限制：截图UI一直显示“道路定位”，NaviDiagnosis原始值为6/2（NaviRestore/RecommendNavi），并非持续RefineNavi1。此次3D渲染及SD→HD回退不能认定真正持续单车道定位通过。** 第二桌面完整路线嵌入、画面/文字同步和音频通过，与持续单车道定位未通过分别记录。

## 测试环境与最终已知限制

### 冷启动与全屏返回对照

完整路线所用导航SHA256为 `3901f0a41cc592f5112b2cc91d823e92f7c9213df668f4b948d00946fe964866`。路线后冷启nav PID6251，Search/back实际通过；正常点击“全屏打开”移到display0，再返回智UI后，同PID实际重嵌display2，但Search未进入。AppHost为active/started且fullscreen=false，Surface与VD均1429×747；CoreTouch到Activity实际收到同一display2的DOWN/UP `(221,51)`，位于Search控件实际范围内，fresh树仍为Main的88节点。这次故障不能仅解释为画面像素滞后。

主控实际调用Activity.recreate后，同一坐标恢复进入Search，fresh树121节点，证据 `test20-warm-recreated-search.png`。这是定位对照，不是正常用户路径修复。后续从未attach的正常重启仍有短点击Search/back失败；hooks有时改变成功率，2秒手势也有完整流和真实Search成功样本，但这些均不足以通过正常短点击和全屏生命周期验收。仅移除新增manifest density的fe451签名实验未解决、未完整重跑长路线，不作为final交付。允许系统正常重建Activity，但要求回卡片后真实按钮和页面树/画面同步工作，该接受门槛保持。

用户授权在外部辅助仍无法确认修复时暂搁此问题。本次OpenCode实际会话元信息确认 `xai/grok-4.7#xhigh`，只读plan、独立standalone、300.45秒达上限后终止，仅有step_start及终止时socket错误，无分析正文或可验证patch；Kimi实际模型K3、effort=max，有效只读辅助运行300.63秒达上限，SIGTERM退出143，没有最终rootcause、patch或生产改动；阶段性观察不作为最终结论。没有以模型名义推断rootcause。诊断工具和hooks未改入交付APK，没有补造UP、固定delay或强制recreate修复。

本次再核对当前完整 `app/`、`scripts/`、`tests/` 文件集合和字节，与签名构建阶段源码快照无差异；实际签名APK的classes2.dex仍与已验证构建逐字一致，桌面APK保持 `cfb784…`。没有为本轮导航变体改动桌面生产代码或重签桌面APK。

此前ANGLE/Vulkan SwiftShader AVD中，Core输入及实际Activity树正确，宿主像素仍可能停在旧页；HWUI partial/buffer-age或软件Decor layer实验没有成为可靠修复。现在AVD采用host GLES，实际字符串为Google/Apple M1 Pro/Metal；mode2冷启动Search像素与树已同步。该renderer变更仅属AVD环境，未修改导航APK或加入生产软件渲染fallback。

最终选定导航为 `automap3_integration_release.apk`，SHA256 `3901f0a41cc592f5112b2cc91d823e92f7c9213df668f4b948d00946fe964866`；与本版test20组成完整9795m路线的已验组合。短点击/back/全屏返回交互未通过并暂搁；去公司收藏协议也不声称已完成最终实测。test18的940帧/83次TTS长路线及test19交互保留历史，不能代作本版结论。旧PiP调查已停止，真实车辆尚未验收。

## 最终源码包

标准 `第二模式修改源码与测试.zip` 按现有 `scripts/package_sources.py` 的79文件白名单收集，包含源码、构建/测试脚本与文档，配套 `source-manifest.json` 逐成员摘要与 `SHA256SUMS.txt`。不包含APK、密钥、设备截图或诊断日志。最终打包核对当前app/scripts/tests完整文件集合与签名构建阶段快照相同，签名桌面classes2.dex与已验证构建一致；CRC与每成员hash校验后交付。历史 `第二模式修改源码与测试-路线待完成.zip` 保持不变，不作为最终文档快照。
