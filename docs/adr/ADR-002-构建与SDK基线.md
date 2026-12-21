# ADR-002 · A0 构建与 SDK 依赖基线

- 状态：**A0 采用**（版本变更须记录并重跑 PoC）
- 日期：2026-12-21
- 关联：V1.4 §4.1、A0、§16、§19.2（ADR-002/009）

## 决定

| 项 | 值 | 依据 |
|---|---|---|
| JDK toolchain | 17（Microsoft Build of OpenJDK 17.0.21） | AGP 9.5 最低/默认 JDK 17 |
| Gradle | 9.6.1（wrapper 固定 SHA-256） | AGP 9.5 最低 Gradle 9.6.0；取 9.6 分支最新补丁 |
| Android Gradle Plugin | 9.5.3 | 官方 9.5 版本支持的最高 API 级别为 37；9.5.3 为当期稳定补丁 |
| Kotlin | 2.3.20（由 Compose compiler 插件带入） | Android CLI 模板基线；配合 AGP 9 内置 Kotlin |
| compileSdk / targetSdk | 37 / 37 | V1.4 §4.1 基线；安装的 SDK Platform 为 `platforms;android-37.0` |
| minSdk | 28 | V1.4 首版建议值 |
| build-tools | 37.0.0 | SDK 仓库当前稳定版 |
| Compose BOM | 2026.03.01 | Android CLI 模板（与 Kotlin 2.3.20 匹配） |
| Activity / Lifecycle | 1.13.0 / 2.10.0 | 同上 |
| Room | 2.8.5 | Google Maven 当期稳定；KSP 2.3.16 |
| SQLCipher for Android | 4.22.0 | Maven Central 4.22.0；官方说明需与 `androidx.sqlite:sqlite:2.7.0+` 配合 |
| androidx.sqlite | 2.7.1 | 高于 SQLCipher 4.22.0 README 要求的 2.7.0 |
| Coroutines | 1.10.2 | 模板基线 |
| JUnit / Truth | 4.13.2 / 1.4.5 | JVM 单测 |

## 说明

- Gradle wrapper 的 `distributionUrl` 指向 `mirrors.cloud.tencent.com`：本机直连 `services.gradle.org` 会重定向到
  被网络阻断的 GitHub 地址（旧仓库执行记录也遇到同一问题）。`distributionSha256Sum` 取自官方 `.sha256`。
- `org.gradle.java.installations.auto-download=false`：不在构建时自动下载 JDK；CI 通过 `setup-java` 提供 JDK 17。
- AGP 9 的 built-in Kotlin：Android 模块不单独 apply `org.jetbrains.kotlin.android`；pure-JVM 模块（`:core:model`、
  `:core:privacy`）使用 `org.jetbrains.kotlin.jvm` 2.3.20。
- 首次构建（2026-12-21）的 AGP 9.0.1 模板会对 compileSdk 37 报“tested up to 36.1”警告，因此升级为 AGP 9.5.3
  + Gradle 9.6.1，使用官方支持 API 37 的组合。

## 待复核

- 每次升级依赖都要按 V1.4 §16 检查许可证、维护状态、CVE、native `.so` 与 16 KB 对齐；不得只凭版本号。
- Room 3.x 传闻/方案不在本基线内；本工程 A0 实测版本是 Room 2.8.5。
