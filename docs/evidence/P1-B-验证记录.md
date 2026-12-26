# P1-B 隐私与数据生命周期专项 · 验证记录（2026-12-26）

> 对应总方案 V2.0 §18「P1-B：隐私与数据生命周期专项」（R-06/R-09/来源删除级联/审批取消竞态）。
> **状态口径**：P1-B 代码**完成 + 自动化验证通过，已随本轮统一提交交付**——本轮统一提交不写新 commit SHA / CI Run；P1-A 已提交 `3b8f5c6b71cb21d504e55d91d5751139dadc3c96`（CI Run `51916467495` success）与原基线 `d9b5440`（CI Run `51912100726`）历史记录保留。
> 前一基线：P1-A 已提交 `3b8f5c6b71cb21d504e55d91d5751139dadc3c96`（CI Run `51916467495` success，772 JVM）；再前基线 `d9b5440`（CI Run `51912100726`）。
> 验证级别：代码存在 ✅（源码核实）/ JVM 通过 ✅ / 真机 instrumented ✅（NX733J）/ 真机手工矩阵 🧪 未做。

## 0. 结论摘要

- R-06/R-09/删除级联/审批取消四项代码全部落地并通过全模块 JVM 测试与真机 instrumented。
- **未做**：真机手工矩阵（撤权即时阻断、删除级联端到端、取消后工具调用=0 的确定性测试）；WebSearchService 手动逐跳无 MockWebServer 覆盖。
- 本批不写"已完成发布"，只写"代码+自动化验证通过并已交付；真机手工矩阵未做"。

## 1. R-06 Chat 记忆策略 fail-closed

- 新增 `app/.../memory/MemoryInjectionPolicy.kt`：策略为空或判断异常时 fail-closed（不注入）。
- `ChatViewModel` 不再在 `policy == null` 时直接注入原始检索结果；只有策略明确放行才注入。
- 证据：4 个 JVM 测试（MemoryInjectionPolicy 相关）。

## 2. R-09 网络层公网地址绑定与逐跳校验

- 新增 `app/.../websearch/PublicNetwork.kt`：`PublicDns`/`PublicNetwork` 作为 OkHttp `Dns`，连接层只拿**已验证的公网地址**，拒绝私有/回环/CGNAT/链路本地/多播/ULA/IPv4-mapped 等形态（防 DNS rebinding / TOCTOU：校验目标与实际连接目标一致）。
- `UrlNormalization` 增加字节级地址判定。
- `WebPageReader` 每跳重定向**先校验再发请求**；`SECRET_IN_URL` 先于网络预检并记录阻断审计。
- `HttpDefaults` 搜索/页面客户端均使用 `PublicDns`；搜索关闭自动重定向并手动逐跳校验。
- **`WebNetworkAudit` 事件**（purpose/host/allowed/reason，**无查询原文**）在 ChatViewModel 接线。
- **App 聊天路径接线口径（如实描述）**：`WebPageReader` 通过 `WebNetworkAudit` 回调**逐跳记录 PAGE_READ**；`WebSearchService` 使用**无 audit 的默认构造**（`ChatViewModel.kt:132`），搜索完成后按**一次结果记聚合审计**（purpose=WEB_SEARCH, host=search, allowed=…, reason=errorCode），避免引擎级重复事件。`WebNetworkAudit`/`WebSearchService` 的逐引擎审计能力仍在并有单测，但 App 当前聊天搜索路径使用聚合记录——不是每个引擎都逐条落库。
- 证据：`PublicNetworkTest`、`WebPageReaderTest`、`WebSearchServiceTest` 通过。

## 3. 来源删除级联

- `MemoryRepository.tombstoneFactsWithGoneEvidence`：墓碑成功后**同步删 embedding**（防向量残留"复活"）。
- 新增 `rejectCandidatesFromSource`（候选置 REJECTED / SOURCE_GONE）。
- `AppViewModel.deleteSourceRecord`：softDelete 成功后立即墓碑外部事实 + 作废来源候选；级联失败不做删除（保持数据安全）。
- 证据：`MemoryCascadeTest` 扩展（墓碑+embedding 级联、候选作废、部分计数行为）。

## 4. 审批取消竞态

- `AgentRuntime` 私有 `Mutex`（`mutationMutex`）串行化 `executeTask`/`approveAndContinue`/`denyApproval`/`cancelTask`（task-10 竞态修复）。
- `AgentRepository.transition` 乐观重试最多 3 次（`MAX_TRANSITION_ATTEMPTS = 3`）。
- 证据：`AgentPersistenceTest` 新增并发 decide/cancelPending/transition 测试。

## 5. Handler 注册盘点（P1-B 无新增 handler）

沿用 P1-A 盘点：BATCH_ANALYZE / EMBEDDING_REBUILD / DAILY_BRIEF / WEEKLY_REPORT / RETENTION_SWEEP 已注册接入；MEMORY_MAINTENANCE / BACKUP 未实现（若入队保持 PAUSED/HANDLER_NOT_REGISTERED）。

## 6. 边界与未覆盖（不得写成 DONE）

- **WebSearchService 手动逐跳**：无 MockWebServer 覆盖（引擎 URL 硬编码），逐跳校验逻辑有单测但未在真实多跳链路上验证。
- **WebSearchSettingsCard 自测路径**：未接审计回调。
- **AgentRuntime 级取消后工具调用=0**：无确定性端到端测试（有 Mutex 串行化 + 代码路径 + repository 并发测试佐证）。
- **UNKNOWN 语义、consume 返回值、只读 FAILED 重领、resolveUnknown UI**：未改。
- **删除级联 repository 内异常**：仍返回部分计数，无失败注入测试。
- **真机手工矩阵**：撤权后立即阻断出网、来源删除级联端到端、取消竞态真机复验未做。

## 7. 门禁结果（P1-B 本轮统一提交交付）

| 门禁 | 结果 |
|---|---|
| 全模块 JVM 单元测试 | **791 / 791 通过**（原 772 + 新增 19） |
| core:data connectedDebugAndroidTest | **55 / 55 通过**（NX733J / Android 16 / API36；原 49 + 新增 6） |
| app UI instrumented | **1 / 1 通过** |
| Android lint（`:app:lintDebug`） | **0 error**（17 warning + 1 hint，均为既有项） |
| 16 KB 静态门禁 | PASS |
| assembleDebug | BUILD SUCCESSFUL |
| Debug APK | **46,016,194 字节**，SHA-256 `DB8CF212E368A9041FE17A157CC46885D73BF8C41BE2392EF69E0308CFD38CE6`（含 P1-B 改动；P1-A `3b8f5c6` APK 为 46,765,089 字节） |