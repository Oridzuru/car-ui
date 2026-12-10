# 高德 9.5 共存 test6：签名与功能深度复查

日期：2026-10-14。目标 APK SHA-256：`1f0c8f54bba4ce5ba344cc89573560fb7b8ab481b1e83942e1dc378520092bbc`。本轮未修改、重打包或安装 APK，未连接车机、登录账号或发起地图服务请求。

## 结论

当前 APK 的本地结构与签名有效，启动身份检查已针对新包名和本地证书适配。但是，不能把这个结论扩展为地图、联网定位、登录与车机联动全部正常。发现一处确定的定位产品配置差异，以及原联网安全模块仍读取实际应用身份的运行风险。test6 保持实机待验证状态。

须区分三个变化：重新签名、新应用 ID、普通独立安装失去原厂预装身份。它们的影响不是同一件事。

## 为什么原官方 APK 安装失败

官方原包无需重签。此前实际安装错误是 `INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package com.autonavi.amapauto signatures do not match previously installed version`。原厂定制地图和官方 9.5 使用同一个应用 ID，但签名证书不同，因此系统将其视为不可信覆盖升级。它不是 ABI 或 Android 版本不匹配错误。

本项目选择保留原厂及社区版 8.1，于是副本改为 `com.autonavi.amapui95`。修改 Manifest/DEX 等受签名保护的内容会使原签名失效，需以自己的密钥签名。没有官方私钥，不能修改 APK 后继续保留有效的官方签名。重签仅解决安装身份问题，不自动解决应用内或服务端的身份兼容。

Android 对应用升级及同签权限的说明：[官方签名文档](https://developer.android.com/studio/publish/app-signing)。

## 1. 本地启动校验：已适配，但没有执行验证

最终反解 `smali/q3.smali:273-275` 在原启动检查入口调用 `b.O()` 加 `OwnIdentity.verify(Context)`，替代 `b.e(Context)`。保留 Application 类名和真实系统 PackageManager 检查。

新增校验要求精确应用 ID、单个签名、固定本地证书 SHA-256；异常返回失败。签名校验与新增 DEX 独立重编译比较均通过。原 `Sign.checkSign` 仍在，但全部外层 Smali 未找到 `b.e(Context)` 的其他直接调用；原 MapApplication 与 UsbFillActivity 的入口通过 q3.d 进入新的校验。

原 `Sign.smali:94-144` 对当前证书取 MD5，交给 native `checkPackageSign`（71 行）；原 native `sign(String)` 也保留。未发现后者的直接 Smali 调用，不能排除 JNI/反射使用。这些结论仅覆盖已检查的 Java/Smali 路径。

## 2. 联网安全模块：重签后的接受情况未知

`MapApplication.smali:2003` 向 `WirelessSDK.setContext` 传实际 Context。`com/autonavi/wireless/WirelessSDK.smali:105-235` 初始化 SecurityGuard/UnifiedSecurity，包含登录模块配置；`406-964` 用请求内容及时间生成 `x-sign`、`x-mini-wua`、`x-umt`、`x-sgext`、`wua` 等请求因素。`586` 调 `getSecurityFactors`，`968-1046` 中有失败和异常后返回 null 的路径。

这不是单纯未使用的 SDK 声明：`libwireless.so` 导出 WirelessSDKInit/WirelessSDKSign，JNI_OnLoad 解析对应 Java 类与方法；`libGNet.so` 含 WirelessSDKSignAdapter 与 AosSign 相关符号。哪些搜索、登录、导航请求在运行时采用该模式，尚未确认。

嵌套安全插件 `libsgmain.so` 是插件 APK。进一步反解发现 `DeviceInfoCapturer.doCommandForString(22)` 可通过 `g()` 获取当前应用证书字符表示并求 SHA-1：`DeviceInfoCapturer.smali:695,948-998`，`com/alibaba/one/sdk/c.smali:61`。插件初始化也读取实际包名及 PackageInfo（SecurityGuardMainPlugin:2388-2409）。因此不能假定安全模块始终看不到新包名与新证书。最终是否拒绝、在哪些功能拒绝，需要实际原生执行和服务端响应证据。

原 `libwireless`、`libGNet`、`libdumpcrash`、安全插件及相关 native 的字节与官方原包相同。保留原代码只证明它未被替换，不能证明它接受新的签名。未绕过其授权或服务端检查。

## 3. 定位产品分支：确认的新包名兼容缺口

`LocationManagerProxy.init:2384/2391` 调初始化；`com/amap/location/sdk/a.smali:123` 读取真实应用 ID，188-200 在产品尚未设置时设默认 AMAP 产品配置；203-230 只识别官方 amapauto/amapautolite，再覆盖为 AUTO 产品及对应配置。共存应用 ID 必跳过 AUTO 分支。

全外层 Smali 只有该类的 default/AUTO/Papago 三组 setProductId/setLicense 调用。发现的普通 Java 初始化链没有其他提前配置；HeaderBuilder 实际读取这些配置并编码请求。因此这是已证实的配置变化，需继续适配。仍未排除 JNI/反射或外部运行配置提前设置，不能推断 GPS 或联网定位必然失败。

高德公开 Android SDK 的包名/SHA-1 绑定规则证明此类身份绑定存在：[获取 Key](https://lbs.amap.com/api/android-location-sdk/guide/create-project/get-key)。该规则不能直接当作高德自有车机 9.5 每个内部接口的授权规则；本包已发现的内部产品与 native 签名链要以实际运行结果为准。

## 4. 系统权限与车辆联动：不能继承原厂身份

最终及原包 Manifest 无 sharedUserId。自定义 Provider 权限是 normal；地图 Protocol/AIDL、讯飞 NavigationService 未声明同签权限。没有依据断言 APK 自己的这些入站组件因为重签而必然拒绝访问。

Manifest 请求的 MANAGE_USB、WRITE_MEDIA_STORAGE 在 AOSP Android 10 为 signature|privileged。普通独立安装不会仅靠声明获得原厂预装/白名单身份；OEM 的外部服务也可能自行校验 UID、包名或证书。这属于与原厂系统地图的差别，不能全部归因于重签；官方 9.5 普通侧载也不自动成为系统应用。

[AOSP Android 10 权限定义](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android10-release/core/res/AndroidManifest.xml)。车辆实际授权与 OEM 改动未读取，USB/外部服务是否受影响未确认。

## 5. AR 摄像头与外部默认地图选择

`cn.smali:3529/3554` 绑定外部摄像头服务，但 cn/cn$b 的注册、开启、初始化和关闭仍向其传原应用 ID（如 cn$b:276、cn:1564/2441/2842）。这和新 UID 的实际应用身份不一致。外部服务实现不在本 APK，是否拒绝、是否与原地图共用客户端槽未知；属于 AR 功能风险，不能据此断言普通地图渲染失败。

原车语音或桌面固定调用原包名时，会选原地图；未指定目标包的通用广播可能有多版本响应。关闭副本开机接收器减小自启动冲突，但没有重写所有外部协议，也不能改变原车代码。

## 6. 智UI 与内部自调用

内部 Widget 点击使用 Context+类及动态自身包名；通知点击使用 setClass(Context,Class)；Widget 广播定向自身包，内部 protocol 与自启动 URI 的包名已适配。没有发现它们因保留 Java 类名而误开原地图。

智UI test16 的通用宿主不强制停止应用，卡片选图也不校验证书，重签本身没有在这些代码中引入触摸阻断。但是新应用 ID 没有进入 Policy/MapTheme/MapBridge 的地图专用识别：回家/去公司返回未适配，自动昼夜同步跳过，旧版地图列表不会新增该项。

此外 `LegacyPip.execAdbCmd` 的不停止地图保护依赖 `Policy.isMap`。若旧版画中画以后对新包名发 force-stop 或带 -S 的命令，保护不会识别它。这是条件性的旧版集成缺口；第二桌面 ownership gate 会暂停旧版命令，不能将缺少白名单直接等同当前第二桌面必强停新地图。待桌面接入新包名时应一起修复和回归。

本地签名后的新应用也不自动继承原地图账号、收藏、权限与离线数据。本项目主动隔离了数据目录，旧数据未删除或迁移。

## 排除的误报

- 多处旧前缀是 Java/JNI 类名、AIDL 描述符或协议 Parcelable 前缀，应保持原样。
- h1 的默认应用 ID 随后被 Context.getPackageName 覆盖。
- PushService 比较 Activity 类名，原类名保留，不代表误判新应用 ID。
- AutoBackgroundService 的旧字符串是本应用 Notification channel ID，不是要打开的目标包。
- 外层部分证书摘要用于诊断报告；部分 SHA1 用于 UUID/普通字符串。不能都当作联网鉴权。
- apksigner 的 META-INF 元信息警告不等同车机签名失效；Android 10 使用的 v2 整包校验已通过。

## 验收顺序与限制

当前仍为本地验证通过、实机未验证。后续停稳挂 P 后：先独立运行确认启动和权限，再依次确认地图加载/GNSS、联网定位、在线搜索和规划、路况、账号登录与同步；然后接入桌面验证连续触摸、全屏/返回与休眠恢复。每项单独记录结果，看到地图不代表在线签名与登录全部正常。

本轮使用现有 Apktool/Smali、NDK 静态符号工具与原/新 ZIP 字节比较。REA 状态确认原生深度引擎未配置，Android JADX provider 仍缺少配置；没有安装分析引擎或声称完成所有 native 路径反编译。服务器身份策略与 OEM 服务源码不可见，报告保留这些未知项。
