# 第二桌面地图融合 test3 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 按用户确认的地图效果图改造第二桌面，正常字号、充分使用可用屏幕、原风格透明底栏、胎压数据和地图日夜联动，保留旧版选择，审查修复后打包。

**Architecture:** 继续复用现有 AppHost 的虚拟显示、输入和生命周期；地图占主要显示区，右侧时钟/音乐/胎压/应用入口，独立原风格功能栏。新增少量主题与胎压适配类，通过原 CoreServiceClient 只读接收胎压，通过高德已核实的定向广播同步主题。

**Tech Stack:** Android Java 8 / min24 target34，Apktool，D8，Robolectric Android29，原生 Android View 绘制。

**Spec:** 用户本轮确认的效果图 outputs/zhui-mode2/concepts/第二桌面-地图加载融合效果-v1.png 和原有 test2 模块；胎压来自原桌面接口，不是模拟值。

## Global Constraints

- 原版模式仍为首次默认，保存旧版/第二模式选择，保留原车辆服务、车辆底栏和原地图偏好。
- 不连接、安装或修改车机；仅在本地生成新 test3 APK，保留旧 APK。
- 不改变原作者 assets/native、已有资源 ID、权限和安全初始化。
- 卡片透明渐变不冒充实时毛玻璃；原生外部地图内容由高德控制，不伪造导航信息。
- 胎压未知/断连/错误/过期显示 -- kPa；只使用已核实 fl/fr/rl/rr 与 area/value。
- 高德主题接口须先从该版本代码确认，定向到用户选中的支持包；失败不重启地图。

## Review Focus

- 日夜/原设置变化保留同一地图会话，离开第二桌面后不持续发送。
- 胎压异步返回、断连与销毁不允许旧读数覆盖新状态；单轮未知不能复用过期值。
- 紧凑/大字体/50:50/左右交换/系统栏覆盖时功能不越界，地图有效输入坐标仍对应实际显示。
- 叠加控件只拦截自身区域，不吞掉地图手势，重试/全屏/失败恢复仍可用。
- 原风格底栏不遮挡原车控导航；首次使用和再次切模式均可恢复旧版。

### Task 1: 原生布局与原风格材质

**Files:** ModernDesktop.java, MediaCard.java, 新 LegacyStyle.java / DesktopIcon.java；DesktopTest.java, RenderTest.java。

- [x] 增加可用区域地图高度与字号/紧凑布局回归，运行确认红灯。
- [x] 取消跨屏顶部栏，地图全高；右侧紧凑信息；地图上方/下方小型透明入口；单一透明功能栏采用原图标与原透明度。
- [x] 复用真实壁纸系统，新增山海背景资源；正常主文字12-14sp，次要11-12sp，时钟28sp；触控目标保留40-44dp。
- [x] 运行完整框架测试和原生渲染，检查日夜/紧凑/50:50/交换布局。

### Task 2: 地图主题和胎压

**Files:** 新 MapTheme.java / TyreCard.java，CoreServiceClient 编译桩/测试边界，ModernDesktop.java / AppHost.java。

- [x] 用原版 DEX 确认主题广播类型与值、胎压接口/单位并保存证据。
- [x] 增加定向主题、手动/系统主题切换和胎压部分数据、断连、迟到回调回归，运行确认红灯。
- [x] 实现统一遵循 launcher_prefs 的主题，地图启动后/主题变化时发送定向广播，无主题变化不重复发送；允许关闭联动。
- [x] 实现可见时注册胎压监听/请求、停止时注销；断连/错误/新查询/过期清空未知；主线程更新和代次控制。
- [x] 完整测试，保留 test2 会话、触摸、壁纸、全屏恢复回归。

### Task 3: 深度 review、修复、打包与交付

**Files:** release.py / patch_apk.py / build.py / verify.py / package_sources.py，新 test3 报告。

- [x] 独立新上下文审查布局、主题、胎压、生命周期、输入、二次分屏与原版兼容；必要修复先红后绿。
- [x] 版本码5 / 1.1-mode2-test3，使用原本地测试证书；只更改既定原类。
- [x] 强制重建并签名，完整解码回读，签名/对齐/资源/权限/原文件/DEX边界校验。
- [x] 输出真实控件日夜截图、验证记录、源代码包、SHA256 与实机验收边界说明。

## Ledger

- 用户已明确批准按效果图实施与打包，并追加胎压和原底栏风格；本轮直接执行，不再重复审批。
- 当前目录不是 Git 仓库；test2 源码/脚本已归档到 work/zhui-mode2/test2-baseline.zip，旧交付目录保留。
- REA Android provider 缺调用方 jadx-headless-mcp JAR；使用已安装 JADX CLI 做定点静态反编译，REA 继续用于最终 APK 清点；不改全局配置、不下载分析引擎。

- 最终结果：32逻辑、3原生渲染、2组JVM通过，独立复核无新增重要问题；版本5/test3签名与解码差异校验通过，REA最终静态归档清点0矛盾。未实机验收。
