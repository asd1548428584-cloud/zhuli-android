# P1-A 后台可靠性与状态真实性专项 · 验证记录（2026-12-26）

> 对应总方案 V2.0 §18「P1-A：后台可靠性与状态真实性专项」（R-01~R-05 + eligibility 真实接线 + Handler 盘点）。
> **状态口径**：P1-A 代码**已提交并推送**：commit `3b8f5c6b71cb21d504e55d91d5751139dadc3c96`（短 `3b8f5c6`），GitHub Actions Run `51916467495` completed/success（head_sha=`3b8f5c6`，URL <https://github.com/asd1548428584-cloud/zhuli-android/actions/runs/51916467495>）。前一基线仍为 `main`@`d9b544046ca663c8be7ed32f0d27fed6e7e8a86d`（`d9b5440`，748 JVM / APK 46,409,537 / CI Run `51912100726`）。
> 验证级别：代码存在 ✅（源码核实）/ JVM 通过 ✅ / 真机 instrumented ✅（NX733J）/ 真机手工矩阵 🧪 未做。

## 0. 结论摘要

- R-01~R-05 五项代码全部落地并通过全模块 JVM 测试与真机 instrumented，已提交 `3b8f5c6`（CI Run `51916467495` success）。
- **未做**：真实 WorkManager 周期触发、系统杀进程恢复、预算耗尽、撤权真机手工矩阵（见 §8 边界）；MEMORY_MAINTENANCE/BACKUP 未实现（明确边界，不是已完成）。P1-B（R-06/R-09/来源删除级联/审批取消竞态）已完成代码+自动化验证并随本轮统一提交交付（见 `docs/evidence/P1-B-验证记录.md`）。
- 本批不写"已完成发布"，只写"代码+自动化验证通过并已提交；真机手工矩阵未做"。

## 1. R-01 数据层租约 fencing 与续租

- `core/data/.../db/BackgroundDaos.kt`：`claim` 条件为租约过期或空，写入 `leaseOwner`/`leaseExpiresAt` 并 `attemptCount + 1`；`heartbeat`/`complete`/`retryWait`/`fail`/`pause` 全部带 `status='RUNNING' AND leaseOwner=:owner AND attemptCount=:attempt` 条件——旧 Worker 迟到写回影响 0 行（fencing）。
- `BackgroundJobRepository.claim` 返回 `JobLease(id, owner, attempt)`；heartbeat 同时续租并写进度/游标（只更新进度不算续租的要求已满足）。
- `BackgroundRuntime` 处理 `LEASE_LOST` 时不再把任务记为成功。
- 证据：`core/data/src/androidTest/.../BackgroundJobLeaseTest.kt`（新增 8 个租约测试，含旧 Worker 写回失败断言）。

## 2. R-02 eligibility 真实门控

- 新增 `app/.../capability/BackgroundCapabilityProvider.kt`：设置项 `background.enabled`（默认 true，userConfigurable），通用与外观设置页自动出现开关。
- `DefaultEligibilityProbe` 读取：网络状态、后台开关、**真实预算用量**（非硬编码）、外部来源云端授权（allowApi）。
- `BackgroundEligibility.decideFor(jobType, sourceType)` 按任务门控：**CHAT 来源不受外部来源云端授权门控**（用户输入本就随聊天出网）；其余来源按 allowApi 判定。
- 证据：`BackgroundEligibilityTest`（扩展至真实门控分支）。

## 3. R-03 网络门控接入领取循环

- 领取循环按 jobType 过滤：离线时联网任务（BATCH_ANALYZE/EMBEDDING_REBUILD/MEMORY_MAINTENANCE）不领取，安全等待；本地保留清理（RETENTION_SWEEP）与本地模板简报（DAILY_BRIEF/WEEKLY_REPORT）继续执行。
- 证据：`BackgroundRuntime`/`ZhuliBackgroundWorker` 接线 + `BackgroundEligibilityTest`。

## 4. R-04 BriefHandler 分段状态与 RetentionSweep 级联

- `BriefHandler` 生成/落盘/完成三阶段分段：
  - 生成失败 → `RetryWait(BRIEF_GENERATE_FAILED)`；
  - AES-GCM 历史落盘失败 → `RetryWait(BRIEF_HISTORY_WRITE_FAILED)`（不再吞掉后返回 Success，无假成功）；
  - 两阶段均成功才记完成。
- `RetentionSweepHandler` 级联墓碑失败 → `RetryWait(RETENTION_CASCADE_FAILED)`。
- 证据：`BriefHandlerTest` 覆盖生成/落盘失败；`RetentionSweepHandler` 的级联失败分支已改为 RetryWait，但尚未补失败注入测试（保留为测试边界）。

## 5. R-05 提醒 ID 统一

- 全链路统一稳定字符串 ID：新提醒 `rem-<uuid>`，历史提醒为数字字符串；Intent data 为 `zhuli://reminder/<id>`，extra 为字符串 ID，**读取兼容旧 Long extra**。
- `requestCodeFor(reminderId)`：FNV-1a 32 位哈希取正，跨进程/重启确定，不再用 `Long.toInt()` 截断。
- Receiver 与重排覆盖**全部未来 PENDING**（含 UUID 型）；`CaptureRuntime` 回调改为 String id。
- 证据：`platform/capture/src/test/.../ReminderIdRulesTest.kt`（ID 规则与 requestCode 稳定性）。

## 6. Handler 注册盘点

| JobType | 状态 | 说明 |
|---|---|---|
| BATCH_ANALYZE | 已注册接入 | ExtractHandler |
| EMBEDDING_REBUILD | 已注册接入 | EmbeddingHandler |
| DAILY_BRIEF | 已注册接入 | BriefHandler(weekly=false) |
| WEEKLY_REPORT | 已注册接入 | BriefHandler(weekly=true) |
| RETENTION_SWEEP | 已注册接入 | RetentionSweepHandler |
| MEMORY_MAINTENANCE | **未实现** | 无 handler；若入队保持 PAUSED/HANDLER_NOT_REGISTERED，明确边界 |
| BACKUP | **未实现** | 同上 |
| PROACTIVE_SCAN | 未定义（P6 范围） | 不在本批 |

> 未注册类型保持明确暂停并报错，不伪装成功——这是边界声明，不是完成项。

## 7. 门禁结果（P1-A commit `3b8f5c6`）

| 门禁 | 结果 |
|---|---|
| 全模块 JVM 单元测试 | **772 / 772 通过**（原 748 + 新增 24） |
| core:data connectedDebugAndroidTest | **49 / 49 通过**（NX733J / Android 16 / API36；含新增 8 个租约测试） |
| app connectedDebugAndroidTest | **1 / 1 通过**（NX733J；顺带修正 MainNavigationTest：等待 booting 结束并滚动到计划页后置卡片，适配计划页布局调整） |
| Android lint（`:app:lintDebug`） | **0 error**（17 warning + 1 hint，均为既有项，改动文件无新增告警） |
| assembleDebug | BUILD SUCCESSFUL |
| Debug APK | **46,765,089 字节**，SHA-256 `4727684A2B600BAA9B4E0DA1C1A226132A309F6B21C7344791FFF3B5DA0780F7`（含 P1-A 改动；原基线 `d9b5440` APK 为 46,409,537 字节） |

## 8. 边界与未覆盖（不得写成 DONE）

- **未做真机手工矩阵**：真实 WorkManager 周期触发时机、系统杀进程后任务恢复、预算耗尽挂起、用户撤权后立即阻断出网——以上只有代码路径与 JVM/instrumented 覆盖，缺真机手工逐项验证。
- **P1-B（后续批次）**：Chat 记忆策略 fail-closed（R-06）、WebPageReader DNS 实际连接目标校验（R-09）、来源删除级联（方案 P1-B 项）——不在 P1-A 本批，其后已完成（见 `docs/evidence/P1-B-验证记录.md`）。
- **MEMORY_MAINTENANCE/BACKUP 未实现**：见 §6 盘点表。
- **提交与 CI**：P1-A 代码已提交 `3b8f5c6b71cb21d504e55d91d5751139dadc3c96` 并推送，CI Run `51916467495` completed/success（head_sha=`3b8f5c6`）；门禁数字与提交内容一致。文档同步提交只做记录更新，不改变代码或验证结果。
