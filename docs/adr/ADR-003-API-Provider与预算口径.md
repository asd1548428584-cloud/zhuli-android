# ADR-003 · A1 API Provider、流式会话与预算口径

- 状态：**A1 采用**（Provider 供应商与具体模型由用户配置；后续变更另记）
- 日期：2026-12-21
- 关联：V1.4 §5、§8.3、§13.5、A1、§19.2（ADR-003）

## 决定

1. **协议与边界**：`:core:ai` 提供纯 Kotlin 的 `ChatModelClient` 契约与 `OpenAiCompatibleClient`
   （OkHttp 4.12，Json 手工映射）。首版只接一个用户配置的 OpenAI-compatible Chat Completions Provider；
   不内置默认模型、默认 base URL 或回退供应商。
2. **Base URL / 密钥**：
   - Base URL 仅允许 `https`（本机回环 `localhost`/`127.0.0.1` 允许 `http`，仅供开发/mock 测试）；
     禁止 userinfo、query、fragment；保存前规范化并校验。
   - API Key 不进入 `ChatRequest`、Room、日志、诊断属性或 UI 消息；只在发请求时从
     `KeystoreSecretStore` 取出，以 `Authorization: Bearer …` 注入 OkHttp 请求头。
     配置表 `provider_config` 没有 API Key 列（instrumented 测试用 PRAGMA 断言）。
3. **流式与取消**：`stream()` 使用 OkHttp `enqueue` + `callbackFlow`；取消 Flow 时 `awaitClose` 立刻
   `call.cancel()`。每个文本增量落库为 assistant 消息当前内容并显示；取消/错误保留已有部分并标记终态。
   SSE 解析 `data:` 行、`[DONE]`、usage-only chunk、文本 delta 与 tool_call delta；缺 `[DONE]` 且无 finish_reason、
   非 JSON、未知 shape 一律 `INVALID_RESPONSE`（不猜自然语言）。
4. **错误分类**：固定 `ProviderErrorKind`：AUTH(401/403)、RATE_LIMITED(429，读取 Retry-After)、
   SERVER(5xx)、TIMEOUT、NETWORK、INVALID_RESPONSE、BAD_REQUEST。异常只带 kind/状态码/请求 ID/是否可重试，
   **不包含供应商响应 body 或异常原文**。A1 客户端不自动重试（由后续任务层按 kind 重试）；失败后下一次请求可恢复。
5. **用量与费用**：
   - `api_usage` 表记录 requestId、provider/model、purpose、requestedAt、输入/输出/总 token、
     estimatedCostMicros、usageEstimated、success、retryCount、latencyMs、errorCode。无正文/密钥。
   - 金额内部单位是**微元**（1 元 = 1,000,000 微元），单价由用户填“元 / 百万 token”换算成
     “微元 / 百万 token”；费用按输入/输出分别向上取整到 1 微元。0 单价表示未知/免费，仍统计 token。
   - 供应商返回 usage 时优先使用；缺失时用 `TokenEstimator`（ASCII ≈ 4 字符/token，非 ASCII 每字符 1 token）
     估算并标记 `usageEstimated=true`。
6. **预算硬门**：`BudgetPolicy` 为纯函数；每次请求**在本机、网络之前**检查：
   月度限额（>0 且已达到）→ 每日限额（>0 且已达到）→ 单任务调用上限（>0 且已达到）。
   0 表示不限额；达到限额不发起新请求、不丢数据；`budget.*` 设置不标记为 `autoTunable`，
   模型、技能和自动学习不能修改或绕过。用户可在设置中改限额。预算按本地时区自然日/自然月边界计算。
7. **聊天持久化**：
   - `conversation`（id、title、时间、provider/model）与 `message`（role、content、status、requestId、errorCode…）。
   - 发送时先落用户消息、assistant STREAMING 占位；每次增量更新内容；终态 COMPLETE/CANCELLED/FAILED。
   - 下次启动会把遗留 STREAMING 标为 INTERRUPTED（errorCode=PROCESS_RESTARTED）并保留已有部分。
   - 发送到模型的上下文只包含本会话中 COMPLETE 的 assistant 文本与用户消息（最近 40 条）；不把失败/中断的
     半截回答当事实上下文。
8. **A2 接口预留**：当前 `OpenAiCompatibleClient.buildChatRequestBody` 是唯一请求体构造点。A2 将在该点前
   接入统一 EgressGateway（扫描/脱敏/硬阻断/审计，fail-closed），并移除未经网关的调用路径。
   **A1 不宣称已完成 EgressGateway**；当前仅保证密钥不进入内容、无隐式模型切换。

## 验证

见 `docs/evidence/A1-验证记录.md`。
