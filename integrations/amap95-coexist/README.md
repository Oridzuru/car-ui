# 高德 9.5 独立共存测试版

本模块基于高德车机官网下载的 `9.5.0.600013` 构建用户授权的独立安装副本。它采用本地签名，**不是高德官方签名版，也不是社区发布者提供的版本**。

- 应用 ID：`com.autonavi.amapui95`
- 应用名称：高德地图 9.5 共存测试版
- 地图外部数据根：`amapui095`；额外诊断目录：`amapui095log`
- Android 最低 API 21，原包仅包含 arm64-v8a；签名启用 v1 和 v2。
- 原 Java/JNI 类名和公开资源 ID 保留；不要批量改名 Java 包。
- 四个 Provider 与自定义读写权限分别隔离。
- 共存副本的开机自启动接收器、官方自更新服务禁用。主程序内导航及前台服务仍保留。
- 不卸载原厂地图或社区版 8.1，不停止现有地图进程，不读取或迁移其他版本私有数据。

## 在 car-ui 工程内构建

使用工程现有 `scripts/project.py` 的 Java、Android SDK、Apktool 和本地签名配置。私钥和密码文件通过未纳入 Git 的 `local.config.json` 或已有 `CAR_UI_SIGNING_*` 配置提供。当前身份校验限定工程现有测试证书；更换证书必须明确修改校验值并重新测试。

将官方原包放在 `inputs/maps/Auto_9.5.0.600013_release_signed.apk`，SHA-256 必须为：

```text
f2855369c11b346756ff828fa453447c812563b0cda678fcc6a36326d385fa00
```

每次构建从该原包重新解码，自动导出并检查公开签名证书。使用新的 `testN` 目录，完成的包不会覆盖。

```sh
.local/venv/bin/python -m unittest discover -s integrations/amap95-coexist/tests
.local/venv/bin/python integrations/amap95-coexist/build.py test7
.local/venv/bin/python integrations/amap95-coexist/verify.py outputs/amap95-coexist/test7/高德地图-9.5.0.600013-独立共存-test7.apk
```

输出包含 APK、构建记录、签名/版本信息及 `verification.json`。这些文件位于 Git 忽略的 `outputs/` 下。验证脚本必须与对应最终源码一起使用；旧中间包不符合最终的自启动与目录策略。

## 本地身份校验

原启动检查接受原包名/原签名，因此无法直接用于改名签名后的副本。修改仅在 `q3` 的本地启动入口，保留原 Application 类与系统 PackageManager 检查、原 `b.O()` 库加载副作用；新 `OwnIdentity` 必须同时匹配精确应用 ID 和指定证书。未知证书、原应用 ID、空签名和篡改证书均拒绝。

未修改原 `Sign` 原生方法、定位 SDK 授权、联网签名、付费功能或服务端检查。通过本地身份测试不能证明服务端会接受改名/重签名应用。

## 实机验证边界

2026-10-14 已补充官方模拟器并进行 Android 16 ARM64 本地运行测试。test6 和路径修正后的 test7 均未进入地图主界面，不能宣称联网正常，暂不作为可用车机包。详细结果见 [EMULATOR_REVIEW.md](EMULATOR_REVIEW.md)。尚未将共存版安装到车机。

后续车辆停稳并挂 P 挡后，先独立启动共存版，验证权限、地图渲染、定位、搜索、语音及数据目录；通过后再接入智UI卡片，验证连续拖动/缩放、全屏打开与返回、休眠恢复。不进行道路行驶测试，不修改已有地图数据。

智UI test16 的通用应用选择与卡片宿主可以选用这个应用 ID，但它的地图专用识别表仍不包含该新包名。因此 **回家/去公司、自动昼夜联动、旧版地图识别不能宣称已兼容**；待 9.5 独立运行通过后，再单独更新桌面适配。保留当前 test16 安装包。

通用车机协议和广播仍沿用原协议，多版本运行时，外部调用必须指定目标包或组件；本次没有验证语音助手、仪表导航或车辆服务选用哪个版本。定位 SDK 中的原包名产品分支保留原样，其改名后的运行行为须实机确认。

官网下载来源：https://auto.amap.com/download
