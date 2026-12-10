# 从源码和原始 APK 重建

这是注入模块与补丁脚本工程，不包含原作者完整源码。历史解码目录不参与构建。

## 必需材料

- 用户提供的 `inputs/智UI_V1.0.apk`，摘要见 `inputs/README.md`。构建会拒绝不同输入。
- `tools/apktool_3.0.3.jar`，摘要见 `tools/manifest.json`。
- JDK17、Android平台 `android-35`、build-tools `36.1.0`，Python3.11+。
- 项目外现有测试签名 `.jks` 和独立口令文件；本轮保留原测试证书，`verify.py` 同时检查证书摘要。它不是原作者签名。替换证书是独立发布决策，需要同时调整验证期望并考虑升级限制。

复制 `local.config.example.json` 到 `local.config.json` 并填本机路径。该文件已忽略。也支持 `JAVA_HOME`、`ANDROID_HOME`（或 `ANDROID_SDK_ROOT`）、`CAR_UI_SIGNING_KEY`、`CAR_UI_SIGNING_PASS_FILE`、`CAR_UI_SIGNING_ALIAS`、`CAR_UI_BUILD_TOOLS`、`CAR_UI_ANDROID_PLATFORM`。不要把密钥、口令文件、设备原始截图或输入APK加入Git。

## Python 和测试依赖

```sh
python3 -m venv .local/venv
.local/venv/bin/python -m pip install -r requirements-dev.txt
```

Pillow用于原版PNG像素校验。项目中的 `cache/robolectric/` 已保留本机依赖。新机器需从 `tests/robolectric/pom.xml` 获取 Maven 依赖到 `cache/robolectric/lib/`，例如在工程根目录：

```sh
mvn -f tests/robolectric/pom.xml dependency:copy-dependencies -DoutputDirectory="$PWD/cache/robolectric/lib"
```

另需 Robolectric 离线SDK `org.robolectric:android-all-instrumented:10-robolectric-5803371-i7`，把对应JAR放到 `cache/robolectric/android/`，文件名保持 `android-all-instrumented-10-robolectric-5803371-i7.jar`。从 Maven Central 获取；原生渲染依赖 `org.robolectric:nativeruntime-dist-compat:1.0.16` 已写入POM。AAR的classes.jar由测试脚本自动提取。`tools/test-dependencies.json`记录当前依赖文件摘要供核对；依赖不进入APK或源码包。

## 构建和验证

```sh
.local/venv/bin/python scripts/build.py
.local/venv/bin/python scripts/verify.py
.local/venv/bin/python scripts/resource_audit.py
```

构建流程：预检签名和工具 → 校验原APK摘要 → 全新解码到 `build/baseline/resources/` → 独立保存原smali基线 → 复制到 `build/apk/` → 应用11个原类补丁、4个限定资源覆盖及新增壁纸 → 编译Java/D8 → Apktool重编资源 → 对齐 → 签名。版本只在 `scripts/release.py` 维护。

`prepare.py` 可单独重建解码工程。不要手工重复执行 `patch_apk.py`；它设计为在原版解码上执行一次。只在 `build/` 下删除和重建自身生成的目录；输入、历史产物和签名文件不被清理。

最终校验重新解码当前签名APK，检查签名/对齐/版本、原资源ID及权限、原类完整保留、改类白名单、原ADB类、原资产/native库、注入类及DEX范围。缺少基线或额外DEX直接失败；Python优化模式也不会跳过发布门禁。资源审计只接受当前APK成功校验的解码目录。

最终smali画中画所有权门禁校验：8个入口、延迟显示回调、旧ADB工作队列与焦点切换、PiP关闭直接HOME调用均须保留保护。test16为每个入口绑定对应策略，避免把PiP清理与自启动策略混用。共20项发布门禁；任何一项失败都不会写入成功标记。

## 本地测试与打包

```sh
.local/venv/bin/python scripts/test.py tooling
.local/venv/bin/python scripts/test.py jvm
.local/venv/bin/python scripts/test.py logic
.local/venv/bin/python scripts/test.py render
.local/venv/bin/python scripts/test.py smali
.local/venv/bin/python scripts/package_sources.py
```

原生布局测试需要先构建，以读取原版图标；输出中有日夜控件渲染和音乐卡片预览。模拟的外部地图/ADB边界不是真实高德或车机服务。不要同时启动两次Android测试，它们共享测试生成目录。构建与测试的生产类目录已经分离，但渲染仍需稳定的 `build/apk` 资源。

源码包按显式目录白名单生成，包含Java、资产/覆盖、脚本、测试和文档；不包含输入APK、测试依赖、签名材料、机器配置、`tests/device/`、本机Git状态快照或历史设备证据。完整交付摘要在对应版本 `SHA256SUMS.txt`。

## 历史目录和Git

旧 `work/` 整体迁到 `archive/work/`，逐文件摘要核对；兼容链接 `work -> archive/work` 仅供历史查阅。旧脚本使用旧布局，不再作为构建入口。完整清单保存在忽略目录 `archive/work-inventory.json`，摘要和文件数量在 `docs/reviews/migration-summary.json`。

整理与验证完成后，仅在工程根执行 `git init -b main`。不自动stage、commit、添加remote或push。以后按明确文件范围提交源码，生成物和个人配置保持忽略。
