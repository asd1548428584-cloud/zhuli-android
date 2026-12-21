# zhuli · 独立原生 Android 工程（V1.4 / A0）

按《zhuli 产品技术开发总规格 V1.4（需求校准 + 模块化能力 + 自动经验学习版）》建立的**新独立原生 Android 工程**。
不是旧 LastChat/RikkaHub 壳的延续，也还不是可发布产品；当前处于 **A0：独立工程、构建基线、加密数据库与基础契约**。

GitHub：<https://github.com/asd1548428584-cloud/zhuli-android>（Public，`main`）。
CI 工作流 `ci` 已在 GitHub 上通过（unit tests / lint / Debug build / 16 KB 静态门禁）。

| 项 | 当前值 |
|---|---|
| applicationId / namespace | `com.zhuli.assistant`（ADR-001 暂定） |
| 构建 | AGP 9.5.3 · Gradle 9.6.1 · Kotlin 2.3.20（Compose 插件带入）· JDK 17 |
| SDK | compileSdk / targetSdk 37 · minSdk 28 · build-tools 37.0.0 |
| 数据库 | Room 2.8.5 + SQLCipher for Android 4.22.0 · `zhuli.db` · schema v2 |
| 版本 | `0.1.0-a0` (versionCode 1) |
| Android 权限 | **0**（AndroidManifest 未声明任何 `uses-permission`） |
| 旧仓库 | `asd1548428584-cloud/zhuli` @ `60b1253…` 仅作参考/迁移来源；不参与构建 |

## A0 已实现

- 独立 Gradle 工程：`:app`、`:core:model`（纯 Kotlin 契约）、`:core:privacy`（秘密扫描与诊断属性策略）、`:core:data`（Room/SQLCipher/Keystore/Repository）。
- 单 Activity、Compose + Material3、四个主入口：**聊天 / 工作台 / 记忆 / 设置**。聊天与记忆为 A0 占位页；工作台显示真实运行状态。
- **Capability 契约**：`CapabilityManifest` / `CapabilityProvider` / `CapabilityHost` / `CapabilityRegistry`，含版本兼容校验、依赖顺序启动、逆序停止、固定失败码。内置模块 `core.appearance` 注册唯一的示例设置。
- **开放设置契约**：`SettingDefinition`（类型/默认值/范围/选项/影响说明/是否自动可调）、`SettingsRegistry`、Room 持久化、统一设置 UI（ENUM/BOOLEAN/INTEGER/STRING 编辑器，恢复默认）。
- **加密数据库**：首次启动生成 32 字节随机口令；AndroidKeyStore AES-256-GCM 包装后存 `zhuli_db_key` SharedPreferences；SQLCipher `SupportOpenHelperFactory` 打开 Room。启动时强制打开并检查文件头，若仍是明文 SQLite 头则 `ENCRYPTION_NOT_ACTIVE` 阻塞，不回退明文。固定阻塞码见 `AppContainer`。
- **SecretStore**：`KeystoreSecretStore` 以独立 Keystore 密钥逐项 AES-GCM 包装，不落明文；已用测试用假秘密验证。
- **结构化诊断**：`diagnostic_event` 表没有正文字段；属性通过 `DiagnosticAttributePolicy` 白名单过滤（内容类键、自由文本、秘密形态一律丢弃）。`core:privacy` 提供 `SecretScanner` 基线（API Key、JWT、Bearer、私钥块、卡号 Luhn、证件号、验证码等）。
- **A0 本地数据测试**：工作台按钮写入 `LOCAL_PROBE` 诊断事件并立即读回核对（不是业务数据）。
- Room schema `1.json`（仅诊断表）与 `2.json`（加重设置表）已导出并提交；`MIGRATION_1_2` 与真实 SQLCipher 库的 v1→v2 迁移测试已实现。
- 系统备份关闭：`allowBackup=false`，`backup_rules.xml` 与 `data_extraction_rules.xml` 排除全部 domain。
- 16 KB 静态门禁脚本 `scripts/check-16kb.py`；CI 工作流 `.github/workflows/ci.yml`（单测、lint、Debug 构建、16 KB 静态门禁）。

## 模块

```text
zhuli-android/
├── app/                     # 单 Activity、Compose UI、AppContainer、AppViewModel、core.appearance
├── core/model/              # 纯 Kotlin：Capability、Settings、Diagnostic、SecretStore、DataClass/RiskLevel
├── core/privacy/            # 纯 Kotlin：SecretScanner、DiagnosticAttributePolicy（A2 的起点，不是完整 EgressGateway）
├── core/data/               # Room Schema/DAO、SQLCipher 工厂、KeystoreCipher、SecretStore、Repositories
├── docs/adr/                # ADR-001 / ADR-002 / ADR-004（草案）
├── docs/evidence/           # A0 验证记录（命令、AVD/API/page size、真实结果与边界）
├── scripts/                 # check-16kb.py、dev-env.ps1
└── .github/workflows/       # CI
```

依赖方向：`app → core:data → core:privacy → core:model`。**新工程没有旧仓库任何模块依赖**，也没有 `local-llm`、`workspace`、`web-ui`、终端或 React 壳。

## 本地构建（本机）

```powershell
cd D:\dshgongzuoqu\zhuli\zhuli-android
. .\scripts\dev-env.ps1                          # JDK 17 + Android SDK（D:\Android\Sdk）

.\gradlew.bat --no-daemon :core:model:test :core:privacy:test :app:testDebugUnitTest
.\gradlew.bat --no-daemon :app:assembleDebug
.\gradlew.bat --no-daemon :app:lintDebug

# 需要先起一个 AVD，见 docs/evidence/A0-验证记录.md
$env:ANDROID_SERIAL = "emulator-5554"
.\gradlew.bat --no-daemon :core:data:connectedDebugAndroidTest :app:connectedDebugAndroidTest
```

首次克隆后启用本地钩子（检查空白、禁止入库的数据库/密钥/截图路径、拦截真实形态的秘密值）：

```powershell
git config core.hooksPath .githooks
```

本机 AVD：`zhuli_api36`（Android 16 / API 36 / google_apis x86_64）、`zhuli_api37`（Android 17 / API 37）、
`zhuli_api36_16k`（Android 16 / API 36 / 16 KB 页，`google_apis_ps16k`）。
Gradle wrapper 走腾讯镜像（本机直连 services.gradle.org 会重定向到被阻断的 GitHub 地址）；校验和来自官方 `.sha256`。

CI 需要可访问 `mirrors.cloud.tencent.com`、Google Maven 与 Maven Central。若远端 CI 无法访问镜像，可把 wrapper 的
`distributionUrl` 改成官方地址，但需先确认校验和一致。

## 验证

所有数字以 `docs/evidence/A0-验证记录.md` 为准；该文件记录实际执行的命令、AVD/API/page size 与未覆盖范围。
不要在未执行的情况下把 JVM 单测写成“模拟器通过”，也不要把模拟器写成“真机通过”。

## A0 明确未做（不宣称已实现）

- 云端 Provider / 聊天 / Agent / 记忆抽取 / 采集 / EgressGateway / 预算 / 技能工作流等业务模块尚未接入；
- Capability 的工具执行器、Policy/Approval、迁移注册等只有最小声明/注册契约，不是完整 Agent；
- A0 的备份测试是**关闭数据库后的加密文件复制** PoC，不是用户可见备份；跨设备加密导出与用户口令 KDF 在 A11 前定稿；
- 未连接/验证努比亚 Z70 Ultra / 星云 OS；目标 ROM 专项按规格留到 Release Candidate；
- CI 只跑在 `ubuntu-latest`（JVM 单测、lint、Debug 构建、16 KB 静态门禁）；三台模拟器的 instrumented 测试是本地执行的，CI 未包含模拟器任务。

## 相关文档

- `docs/adr/ADR-001-新App身份与仓库位置.md`（暂定）
- `docs/adr/ADR-002-构建与SDK基线.md`
- `docs/adr/ADR-004-数据库加密与A0备份口径.md`（草案）
- `docs/legacy-inventory.md`
- `docs/evidence/A0-验证记录.md`
