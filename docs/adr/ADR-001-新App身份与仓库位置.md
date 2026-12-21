# ADR-001 · 新 App 身份与仓库位置

- 状态：**暂定 / 已按此创建**（2026-12-21 用户指示“开工”后采用；已创建公开仓库 `asd1548428584-cloud/zhuli-android`；applicationId/仓库名仍可由用户显式改定）
- 日期：2026-12-21
- 关联：V1.4 §2.8、§4.1、§19.2

## 背景

V1.4 要求新 zhuli 是独立原生 Android 工程：独立 applicationId、namespace、Gradle 工程、数据目录和依赖图；
旧仓库 `asd1548428584-cloud/zhuli`（master @ `60b1253cacf2e90a7c694154644e585366c38a62`）只作源码参考与迁移来源，
不得让新 App 在编译或运行时依赖旧 `app`、`local-llm`、`workspace`、Web UI 或终端模块。
工作区原有文件只有主规格，没有新仓库。

## 决定

1. 新工程根目录：`D:\dshgongzuoqu\zhuli\zhuli-android`（本地独立 Git 仓库）。
   GitHub 远端：<https://github.com/asd1548428584-cloud/zhuli-android>（Public，默认分支 `main`，已推送并跟踪 `origin/main`）。
2. `namespace = com.zhuli.assistant`，`applicationId = com.zhuli.assistant`。
   - 与旧壳 `lastchat.rikkafork.cocolal` / 历史 `com.zhuli.app` 均不同，数据目录天然隔离。
3. 新工程数据库文件名为 `zhuli.db`（应用私有目录），由 SQLCipher 加密；不导入旧 App 数据库。
4. 旧仓库快照放在工作区的 `_ref/zhuli-upstream`（不进新仓库、不参与 Gradle 构建），
   归档 zip 的 SHA-256 为 `2AAD3A634C0DF1CD353E29B2F2573B06ECED3B9767737D35DAA6AEFB49727D03`。
5. A0 只做 debug 构建，不生成、不提交正式签名密钥；发布签名方案与 keystore 位置在发布前由用户决定。

## 后果

- 新 App 可与旧 App 同时安装而不共享数据；
- 旧数据迁移（若以后需要）必须走显式导出/导入，不自动读取旧应用私有数据库；
- 如用户要求改 applicationId，需在首次发布前通过修订 ADR 处理；已安装 debug 版本改 ID 会得到新的数据目录。
