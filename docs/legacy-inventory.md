# 旧 zhuli 仓库资产锚点（A0 初查，待 A3 正式盘点）

> 旧仓库快照：`_ref/zhuli-upstream`（GitHub `asd1548428584-cloud/zhuli` `master` @
> `60b1253cacf2e90a7c694154644e585366c38a62`，2026-12-21 拉取）。本文件只是给 A3 迁移清单的锚点，
> **不代表新工程已移植或已验收**。V1.4 §2.8/§6.1 要求优先迁移既有能力，A3 需逐项核对代码和测试证据。

## 已定位到的源码锚点

| 能力 | 旧仓库路径（相对 `zhuli/lastchat/`） | A0 状态 |
|---|---|---|
| 通知解析/过滤 | `app/src/main/java/com/zhuli/core/NotificationCapture.kt`、`NoiseGuard.kt` | 待 A3 盘点 |
| 通知 Listener 生命周期 | `app/src/main/java/me/rerere/rikkahub/service/AssistantNotificationListener.kt` | 待 A3 盘点 |
| 采集诊断（隐私缺陷点） | `app/src/main/java/com/zhuli/core/CapturePrefs.kt` | 待 A3；新工程诊断表无正文字段 |
| 隐私规则/脱敏 | `app/src/main/java/com/zhuli/core/PrivacyPipeline.kt`、`SensitiveGuard.kt`、`PrivacyDecision.kt`、`PrivacyRouter.kt`、`OutgoingGate.kt` | 待 A2/A3；新工程已建 `core:privacy` 秘密扫描基线 |
| 统一出网旁路证据 | `app/src/main/java/com/zhuli/core/CloudClient.kt` | 待 A2（新工程 A0 无网络权限） |
| 数据库/迁移 | `app/src/main/java/com/zhuli/core/InboxDatabase.kt`、`memory/MemorySchema.kt`、`MemoryStore.kt`、`MemoryMigrator.kt`、`MemoryRepo.kt` | 待 A3/A4；不直接复制旧 SQLiteOpenHelper |
| Agent 状态机/策略 | `app/src/main/java/com/zhuli/agent/AgentLoop.kt`、`Policy.kt`、`PlanGate.kt`、`SqlAgentStore.kt`、`Gateway.kt` | 待 A7，参考重写 |
| 提醒/日历/闹钟 | `app/src/main/java/com/zhuli/core/Reminder*.kt`、`CalendarWriter.kt`、`AlarmReceiver.kt`、`BootReceiver.kt` | 待 A8 |
| 分享/链接/快递/账本 | `ShareIntake.kt`、`LinkExtractor.kt`、`CourierIntake.kt`、`Express.kt`、`Ledger.kt` | 待 A3 |
| 备份/导出 | `BackupJson.kt`、`DiagnosticReport.kt`、`ZhuliLog.kt` | 待 A11；旧格式不直接搬 |
| 旧权限面（仅作风险参考） | `app/src/main/AndroidManifest.xml`：CAMERA、RECORD_AUDIO、READ_SMS、READ/WRITE_CALENDAR、定位、REQUEST_INSTALL_PACKAGES 等 | 新 A0 清单**零权限**；后续逐项按功能申请 |

## 旧仓库文档中与本项目直接相关的约束

- `reports/README.md`：旧仓库当前阶段为 B1-1B/B5/诊断等；最后一轮模拟器验收报告为 2026-12-01，**不是新 App 测试结果**。
- `docs/zhuli_隐私与数据分级.md`、`reports/B5_收尾_问题与运行诊断_体验版验收报告.md` 需在 A2/A3 对照阅读。
- 旧仓库的 `local-llm`、`workspace`、`web-ui`、终端、React 前端等**不进入**新工程依赖。

## A3 开工前还缺的资料

- V1.4 提到的《zhuli 全量源码与开源项目审计报告 V1.0》未在工作区或旧仓库中找到，需用户补充，或由 A3 盘点时重新生成覆盖矩阵。
- 旧需求文档（短信分类、位置使用场景、Health Connect、联系人/通话、App 使用情况的原始口径）需逐项对照旧仓库 `docs/` 与 `reports/` 补齐来源。
