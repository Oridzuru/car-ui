# 智UI 双模式车机桌面

工程目录：`~/gitProject/personProject/car-ui`。基于用户提供的智UI 1.0 APK，保留旧版桌面并增加可选择的第二桌面。这是 APK 补丁工程，原应用主体由原始 APK 提供；Java 模块、限定 smali 补丁、资源覆盖和测试均在本工程维护。

目标：驱逐舰05 2022年55km尊贵型，Android10 / 1920×1080 / density240；高德社区版 `com.autonavi.amapautoclone` 8.1.0.600185，QQ音乐车机版 `com.tencent.qqmusiccar` 3.16.0.2。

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

## 当前版本 test14

`outputs/zhui-mode2/test14/智UI-1.1-mode2-test14.apk`，versionCode16。保留地图默认85%显示密度及100%选项、全宽歌词、胎压、原车控和旧版模式。

本轮修复原版收藏导航入口主屏路由、音乐外部打开后的分屏状态、ADB触摸异步失败后的取消事件；补强缺失原类、额外DEX和优化模式下的发布校验。详见 [深度审查记录](docs/reviews/test14-deep-review.md)。

原 ADB 保持 localhost 默认5555、候选5037；8888是独立车辆IPC。当前仅完成本地构建/模拟/静态校验。高德真实触摸、厂商任务移屏、显示残影、QQ歌词覆盖率及真实胎压/车控须在停稳的目标车机继续验收。
