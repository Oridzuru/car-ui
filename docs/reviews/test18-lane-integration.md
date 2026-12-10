# test18 车道导航接入记录

本次在保留现有未提交工作基础上接入 com.autonavi.laneguide 3.0.605.1。当前APK versionCode20/versionName1.1-mode2-test18，SHA256 1309400d27ffe617df81d3e7649f096eed2084d150741f1e27932c1076eb893b。默认与协议逻辑详见../LANE_GUIDE.md。

源码接入经独立只读复核，未发现新问题。Android逻辑114项、渲染13项、JVM三套、工具17项及最终实际解包旧地图谓词9项通过；最终APK重解包签名/对齐/原类/原权限/资源ID/ADB原类和所有权门禁通过。1131项原资源仅有既有4项说明/二维码定向修改，无意外改变。原应用主体/native资产保持。

设备验收正在同一Android10 arm64 AVD执行，尚未连接真实车辆。旧默认桌面快捷卡与实时PiP右图必须分别检查；旧PiP原版默认关闭（pip_enabled/floating_window_enabled均false），并不能把首装隐藏状态误判成导航不兼容。已有非空地图及PiP选择保留。AVD模拟不同配置只改AVD，不更改实车持久值。

导航最终重建APK在无Frida服务、普通1Hz GPS条件下已跑完7.762km/8路段/15信号灯长路线：737帧、737.2秒，原生到达、应用和zygote不变、零崩溃，58条TTS完成，56次音频焦点申请释放。真实三维车道/自车/绿轨迹/相机跟随及绿波建议车速均有截图；这些导航证据独立于桌面嵌入验收，不能互相替代。证据位于 /Users/kamibako/Downloads/automap_build/evidence/20261017-network-long/。

实际车机安装、真实GPS/车道精度、OEM14通道主驾压音、车辆/胎压/仪表等保留待实车验收；模拟器不作这些保证。
