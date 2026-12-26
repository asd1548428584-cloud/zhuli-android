# zhuli · 独立原生 Android 工程（P1-A 已提交 `3b8f5c6`；P1-B 已随统一提交交付；P2–P5/P7 首批增量随最终统一提交交付；原基线 1.2.0 · `d9b5440`）

按《zhuli 产品技术开发总规格 V1.4》建立的**新独立原生 Android 工程**，不是旧 LastChat/RikkaHub 壳的延续。
产品定位：聊天为主入口、Android 本机能力为执行基础、云端模型为推理核心的本地优先个人助理。

GitHub：<https://github.com/asd1548428584-cloud/zhuli-android>（Public，`main`）。

> **提交状态**：原基线 `main`@`d9b544046ca663c8be7ed32f0d27fed6e7e8a86d`（`d9b5440`，CI Run `51912100726` success）。
> **P1-A（后台可靠性与状态真实性专项）已提交并推送**：commit [`3b8f5c6b71cb21d504e55d91d5751139dadc3c96`](https://github.com/asd1548428584-cloud/zhuli-android/commit/3b8f5c6b71cb21d504e55d91d5751139dadc3c96)（短 `3b8f5c6`），CI Run [`51916467495`](https://github.com/asd1548428584-cloud/zhuli-android/actions/runs/51916467495) **success**（head_sha=`3b8f5c6`）。
> 本文档记录的是 P1-A 代码提交 `3b8f5c6` 的验证结果；文档同步提交只做记录更新，不改变代码或验证结果。
> **P1-B（隐私与数据生命周期专项）已随统一提交交付**：R-06/R-09/来源删除级联/审批取消竞态代码完成 + 自动化验证通过（见下）；统一提交不写新 commit SHA / CI Run，P1-A `3b8f5c6` 与原基线 `d9b5440` 历史记录保留。
> **P2–P5/P7 首批增量（P2 聊天写桥/工具可见、P3 来源幂等键+撤权门控、P4 记忆注入限额、P5 工作流分支校验、P7 UI 收敛首批）已随最终统一提交交付**：代码完成 + 自动化验证通过（见下）；最终统一提交不写新 commit SHA / CI Run（尚未产生），P1-A/P1-B 历史提交与 CI 记录保留。

> **当前总方案**：《[zhuli 个人助理 Android 项目总体建设方案 V2.0](docs/plans/zhuli_个人助理_成熟产品标准_总体建设方案_V2.0.md)》
> 已入库 `docs/plans/`，是产品标准、架构原则与阶段顺序（P0–P9）的唯一总方案事实源；
> 任务追踪见 `docs/implementation/目标态任务追踪.md`，验收指标见 `docs/implementation/验收指标对照_A1-A43.md`。

## 当前状态总览（2026-12-26）

**原基线（已提交，`main`@`d9b5440`）**

| 项 | 值 |
|---|---|
| 版本 | **`1.2.0`**（versionCode 5，`BUILD_STAGE=1.2`） |
| 提交 | `d9b544046ca663c8be7ed32f0d27fed6e7e8a86d`（CI Run [`51912100726`](https://github.com/asd1548428584-cloud/zhuli-android/actions/runs/51912100726) success） |
| JVM 单元测试（原基线） | 748 / 748 通过 |
| Debug APK（原基线） | 46,409,537 字节，SHA-256 `49E8397881B6F6D93DE1C12C73050F2F84BE27721EF6223A4F8EFF60F58E6489` |

**P1-A 已提交（commit `3b8f5c6`，CI Run `51916467495` success）**

| 项 | 值 |
|---|---|
| 提交 | [`3b8f5c6b71cb21d504e55d91d5751139dadc3c96`](https://github.com/asd1548428584-cloud/zhuli-android/commit/3b8f5c6b71cb21d504e55d91d5751139dadc3c96)（短 `3b8f5c6`） |
| P1-A 状态 | **代码完成 + 自动化验证通过**（R-01~R-05：租约 fencing/续租、eligibility 真实门控、网络领取过滤、BriefHandler 分段、提醒统一字符串 ID）；真机手工矩阵未做（见边界） |
| JVM 单元测试 | **772 / 772 通过**（原 748 + 新增 24） |
| core:data instrumented（NX733J） | 49 / 49 通过（含新增 8 个租约测试） |
| app instrumented（NX733J） | 1 / 1 通过（顺带修正 MainNavigationTest 适配计划页布局） |
| Android lint | **0 error**（17 warning + 1 hint，既有项，改动文件无新增告警） |
| Debug APK | **46,765,089 字节**，SHA-256 `4727684A2B600BAA9B4E0DA1C1A226132A309F6B21C7344791FFF3B5DA0780F7` |
| 证据 | `docs/evidence/P1-A-验证记录.md` |

**P1-B 已随本轮统一提交交付（代码完成 + 自动化验证通过）**

| 项 | 值 |
|---|---|
| P1-B 状态 | **代码完成 + 自动化验证通过**（R-06 记忆注入 fail-closed、R-09 PublicDns 连接层公网绑定+逐跳校验、来源删除级联、审批取消 Mutex 串行化）；真机手工矩阵未做（见边界） |
| JVM 单元测试 | **791 / 791 通过**（原 772 + 新增 19） |
| core:data instrumented（NX733J/Android16） | 55 / 55 通过（原 49 + 新增 6） |
| app UI instrumented（NX733J） | 1 / 1 通过 |
| Android lint | **0 error**（17 warning + 1 hint，既有项，改动文件无新增告警） |
| 16 KB 静态门禁 | PASS |
| Debug APK | **46,016,194 字节**，SHA-256 `DB8CF212E368A9041FE17A157CC46885D73BF8C41BE2392EF69E0308CFD38CE6`（含 P1-B 改动；P1-A `3b8f5c6` APK 为 46,765,089 字节） |
| 证据 | `docs/evidence/P1-B-验证记录.md` |

**P2–P5/P7 首批增量（随最终统一提交交付，代码完成 + 自动化验证通过）**

| 项 | 值 |
|---|---|
| 增量内容 | P2：Chat 写操作审批桥（requestDirectToolCall→PolicyEngine→ApprovalBinder→持久化审批→WaitingApproval；R0 直接执行、R2 生成 ChatPendingWriteUi 预览卡 chat_write_preview/approve/deny；批准只对当次参数生效）+ 工具调用可见卡片 + 多轮预算重查与重复调用上限（TOOL_CALL_LOOP_STOPPED）+ AgentViewModel 风险等级走 riskLevelOf；P3：CaptureKeyFactory 内容哈希幂等键（分享/短信/通知）、MemoryExtractionAccessPolicy 来源 enabled 检查（撤权后已入队任务不出网）；P4：MemoryInjectionPolicy 默认 5 条/1200 字符限额+敏感二次过滤；P5：WorkflowExecutor branchOnTrue/branchOnFalse 分支跳转与汇聚、WorkflowValidator 拒绝未知/向后/自指分支；P7：工具卡/审批卡有效期与过期禁用、ZhuliDesign.Success 成功色、SettingsMessage 分色、Today bootBlocked 错误态 |
| JVM 单元测试 | **824 / 824 通过**（P1-B 后 791 + 本批新增 33） |
| core:data instrumented（zhuli_api36 模拟器 API36/16KB） | 55 / 55 通过 |
| app UI instrumented（zhuli_api36 模拟器） | 1 / 1 通过 |
| Android lint | **0 error**（17 warning + 1 hint，既有项，改动文件无新增告警） |
| 16 KB 静态门禁 | PASS |
| Debug APK | **46,098,114 字节**，SHA-256 `31AF33FB87EC160598BDA0A53CC1745470399A33B96573DE9639A4D4E407C89D`（含本批改动；P1-B APK 为 46,016,194 字节） |
| 证据 | `docs/evidence/P2-P5-首批增量-验证记录.md` |

| 项 | 值 |
|---|---|
| applicationId / namespace | `com.zhuli.assistant` |
| 构建 | AGP 9.5.3 · Gradle 9.6.1 · Kotlin 2.3.20 · JDK 17 |
| SDK | compileSdk / targetSdk 37 · minSdk 28 · build-tools 37.0.0 |
| 数据库 | Room 2.8.5 + SQLCipher 4.22.0 · `zhuli.db` · **schema v7**（MIGRATION_1_2…6_7，无 destructive；v5→v6 审批参数持久化，v6→v7 parcel 表） |

### 真机验收（2026-12-26，努比亚 NX733J / Android 16 / API36）

最小闭环在真机实测**全部通过**：采集 → 记忆抽取 → 接受/检索 → Agent 规划 → 审批 → 工具执行 → 提醒创建/注册/**到点通知(FIRED)** → 简报（**AI 生成**）→ 出网审计计数 → 云模型流式聊天 → Chat 入口只读工具自主执行 → 分享来源注入。
真机暴露并修复 **3 个阻断级缺陷 + 1 个隐私门误阻断**，均在 1.2.0 覆盖安装复验通过：

| 缺陷 | 根因 | 修复 |
|---|---|---|
| D1（P0 崩溃） | 记忆页 LazyColumn 三段 items 共用 key 命名空间，同 id 候选+事实同屏必崩 | `MemoryScreen.kt` 分段 key 前缀，真机复验通过 |
| D2（P0 规划） | `AgentPlanner` 未注入当前时间，相对时间算成过去 epoch；初版 13 位毫秒命中银行卡红线致 `PRIVACY_BLOCKED` | 注入 10 位 Unix 秒时间基准 + 回归单测，真机复验正确规划 |
| D3（P0 提醒 FIRED） | `ReminderScheduler` 用隐式广播 PendingIntent，Android 8+ 不投递到清单接收器（rc=0/sz=0） | 改显式组件广播，真机复验到点弹通知且状态变 FIRED |
| D4（P1 简报） | AI 简报把来源标题（短信正文）拼入请求命中 SecretScanner 硬红线，回退本地模板 | 发送前过滤敏感标题/样本 + 时间改 Unix 秒，真机复验「AI 生成」成功 |

详细矩阵、截图与边界见 `docs/evidence/真机验收-验证记录.md`。

### 历史版本（仅作记录，不是当前状态）

- **1.1.0（可用版完善）**：来源权限一键开启、真实应用白名单、来源同步、DLP/云端处理授权生效、设置中心、免费多引擎搜索与网页阅读、分享网址阅读、API 日报/周报、对话历史。636 JVM 测试 / lint 0 error / 三台 AVD instrumented 通过；CI Run `51601953796` success。历史记录见 `docs/evidence/1.1-验证记录.md`、`docs/plans/编写进度.md`。
- **1.0.0（基座）**：A0/A1 基座（Room/SQLCipher/Keystore/Capability/设置/诊断/SecretStore；OpenAI-compatible 流式 Chat、用量与预算硬门）、A2 EgressGateway、A3 采集适配、A4/A5 记忆/Embedding、A6 后台 WorkManager、A7/A8 Agent 工具与审批、A9/A10 学习技能、A11 口令加密备份。524 JVM 测试 / 三台 AVD 通过；CI Run `50829200115` success。历史记录见 `docs/evidence/1.0-验证记录.md`。

## 目标态改造进度（B0–B9，按 V2.0 总方案口径）

状态统一为：**代码存在 / JVM 通过 / 模拟器通过 / 真实 API 通过 / 真机通过 / 发布**，不与单一 DONE 混写。

| 批次 | 状态 | 要点 |
|---|---|---|
| B0 现状锁定 | DONE | 差距清单 + 追踪表 + 基线构建 |
| BUX UI/UX 与 Design System | PARTIAL | docs/design 4 文档 + ZhuliDesign 令牌 + StatTile；全站主题与逐屏重做待续（A25/A26 部分落地） |
| B1 安全与来源可信度 | DONE | 出网旁路封堵、来源授权统一、模型不自授信、SSRF/DNS、国际号脱敏、简报 AES-GCM 加密 |
| B2 Agent 执行可靠性 | DONE | 审批参数持久化(argsJson)、取消安全、step-ID 复合键、租约回收/UNKNOWN（DB 迁移需设备专项） |
| B3 聊天与原生工具打通 | PARTIAL | Chat 复用单一工具注册表，自主执行只读 R0 工具，写走审批；**P2 首批已接聊天写操作预览卡**（requestDirectToolCall→审批桥、chat_write_preview/approve/deny、批准只对当次参数生效）；真实 Provider E2E 与 Orchestrator 统一/时间解析/冲突检测未做 |
| B3.2 官方服务连接器 | PARTIAL | ConnectorRegistry 渠道骨架 + 官方接口优先；**OAuth 真实交换/刷新/撤销未做**（见下） |
| B3.5 GUI 跨应用自动化 | TODO | 无障碍服务未做，V2.0 列为后期可选 |
| B4 采集/后台队列/提醒闭环 | PARTIAL | FIRED 回写 + 开机重排 + **P1-A 后台可靠性（R-01~R-05：租约 fencing/续租、eligibility 真实门控、网络领取过滤、简报分段、提醒统一字符串 ID）已完成并验证**；**P3 首批：来源幂等键改内容哈希（CaptureKeyFactory，分享/短信/通知）、撤权后已入队任务不出网**；剩余：MEMORY_MAINTENANCE/BACKUP 未实现 |
| B5 自动记忆闭环 | DONE | Chat 语义检索 + 对话结束抽取管线 + CHAT 源保守自动保存 |
| B6 经验学习与技能 | DONE | 统一真实工具 ID + 静态校验/dry-run，去掉假 testReport |
| B7 日报/周报与主动服务 | PARTIAL | 定时入队+本地模板+加密历史完成；PROACTIVE_SCAN 与通知接线未完成 |
| B8 工作台模块化能力 | PARTIAL | 真实队列/记忆/审批/出网计数接入；Capability Provider 示例与脱敏导出待补 |
| B9 数据生命周期与交付 | TODO | 备份恢复端到端、Release、交付 |

> **P1-A（后台可靠性与状态真实性专项，R-01~R-05 + eligibility 真实接线 + handler 盘点）已提交 `3b8f5c6` 并推送，CI Run `51916467495` success**：772 JVM / core:data 49 + app 1 instrumented（NX733J）/ lint 0 error / APK 46,765,089 字节（见 `docs/evidence/P1-A-验证记录.md`）。
> **P1-B（隐私与数据生命周期专项，R-06/R-09/来源删除级联/审批取消竞态）已随统一提交交付**：791 JVM / core:data 55 + app UI 1 instrumented（NX733J）/ lint 0 error / 16KB gate PASS / APK 46,016,194 字节（见 `docs/evidence/P1-B-验证记录.md`）。
> **P2–P5/P7 首批增量已随最终统一提交交付**：824 JVM / core:data 55 + app UI 1 instrumented（`zhuli_api36` 模拟器 API36/16KB）/ lint 0 error / 16KB gate PASS / APK 46,098,114 字节（见 `docs/evidence/P2-P5-首批增量-验证记录.md`）。
> **仍未覆盖（不得写成完成）**：真实 WorkManager 周期触发、系统杀进程恢复、预算耗尽、撤权真机手工矩阵；P1-B 的 WebSearchService 手动逐跳无 MockWebServer 覆盖、WebSearchSettingsCard 自测未接审计、取消后工具调用=0 无确定性测试、删除级联 repository 内异常仍返回部分计数、UNKNOWN 语义等未改项（见 P1-B 证据 §6）；本批未完成项：P2 真实 Provider E2E/Orchestrator 统一/时间解析/冲突检测/update_calendar_event、P3 canonicalKey 业务域与信息箱筛选详情忽略删除重处理、P4 embedding version/检索质量评估/批量删除、P5 经验候选生产管理复用、P6/P8/P9 全部（见本批证据 §6）；MEMORY_MAINTENANCE/BACKUP 未实现（若入队保持 PAUSED/HANDLER_NOT_REGISTERED）；分享 sourceKey 幂等（E-8）已由 P3 CaptureKeyFactory 内容哈希修复（JVM+单测），撤权后停止采集真机未验。

## 骨架边界（明确"有骨架 ≠ 可用"）

以下能力目前只有**骨架/策略层**，真实链路未通，界面不得显示虚假状态：

| 能力 | 现有骨架 | 未完成边界 |
|---|---|---|
| OAuth 连接器 | `ConnectorRegistry` 渠道登记 + 优先级选择 + PKCE/OAuth 配置模型 | 真实授权跳转回调、Token 交换/刷新/撤销、同步游标、连接状态页——均需外部资质/账号，未做 |
| Health Connect | 能力探测 + 未接通 adapter stub | 未申请读权限、未实际读取任何健康数据；仅显示能力状态，不显示虚构步数/睡眠 |
| GUI 自动化 | 无 | 无障碍服务未做；V2.0 列为后期可选，需政策评估后才考虑 |
| 媒体/文件 | MIME 分类与支持策略（`MultimodalCapabilityPolicy`） | Photo Picker / SAF 未接；上传前预览与云端授权未做；不默认扫描任何目录 |
| 信息箱时间线 | `InboxTimeline`/`CanonicalEventMerger` 归并算法 + 单测 | 各业务域 canonicalKey 生成与采集接线不完整；处理状态/计数尚非全真实 |
| 快递 | 运单规整/承运商识别/canonicalKey/归并模型 + `parcel` 表 | 仅"本地识别"；真实物流轨迹/官方接口未接通前只能显示"已识别运单号"，不得显示虚构运输状态 |
| 助手人格 | `AssistantPersona` 模型 + 范围校验 + 设置页人格卡（可编辑保存） | `ChatViewModel` 已把语气/详略/幽默/主动程度作为 system 提示注入；未做独立真机验收，人格只影响表达，不改变安全策略 |
| 经验学习 | 重复指令候选检测策略 + 单测 | Learning 持久化/停用/回滚、Chat 匹配复用未完成 |

## 验证（2026-12-26，本机 + 真机）

**P1-A 已提交门禁（commit `3b8f5c6`，CI Run `51916467495` success）**

| 门禁 | 结果 |
|---|---|
| 全模块 JVM 单元测试 | **772 / 772 通过**（failures 0, errors 0, skipped 0；原基线 748 + 新增 24） |
| Android lint（`:app:lintDebug`） | **0 error**（17 warning + 1 hint，均为既有项，改动文件无新增告警） |
| core:data connectedDebugAndroidTest | **49 / 49 通过**（NX733J / Android 16 / API36；含新增 8 个租约测试） |
| app connectedDebugAndroidTest | **1 / 1 通过**（NX733J；顺带修正 MainNavigationTest 适配计划页布局） |
| 统一构建 | `BUILD SUCCESSFUL`；Debug APK、androidTest APK 均成功 |
| Debug APK | `1.2.0` (versionCode 5)，**46,765,089 字节**，SHA-256 `4727684A…780F7`（含 P1-A 改动；原基线 `d9b5440` APK 为 46,409,537 字节） |

**P1-B 本轮统一提交交付门禁（代码完成 + 自动化验证通过）**

| 门禁 | 结果 |
|---|---|
| 全模块 JVM 单元测试 | **791 / 791 通过**（failures 0, errors 0, skipped 0；原 772 + 新增 19） |
| Android lint（`:app:lintDebug`） | **0 error**（17 warning + 1 hint，均为既有项，改动文件无新增告警） |
| core:data connectedDebugAndroidTest | **55 / 55 通过**（NX733J / Android 16 / API36；原 49 + 新增 6） |
| app UI instrumented | **1 / 1 通过**（NX733J） |
| 16 KB 静态门禁 | PASS |
| 统一构建 | `BUILD SUCCESSFUL`；Debug APK、androidTest APK 均成功 |
| Debug APK | `1.2.0` (versionCode 5)，**46,016,194 字节**，SHA-256 `DB8CF212…38CE6`（含 P1-B 改动；P1-A `3b8f5c6` APK 为 46,765,089 字节） |

**P2–P5/P7 首批增量门禁（随最终统一提交交付，代码完成 + 自动化验证通过）**

| 门禁 | 结果 |
|---|---|
| 全模块 JVM 单元测试 | **824 / 824 通过**（failures 0, errors 0, skipped 0；原 791 + 本批新增 33） |
| Android lint（`:app:lintDebug`） | **0 error**（17 warning + 1 hint，均为既有项，改动文件无新增告警） |
| core:data connectedDebugAndroidTest | **55 / 55 通过**（`zhuli_api36` 模拟器 / API36 / 16KB page） |
| app UI instrumented | **1 / 1 通过**（`zhuli_api36` 模拟器） |
| 16 KB 静态门禁 | PASS |
| 统一构建 | `BUILD SUCCESSFUL`；Debug APK、androidTest APK 均成功 |
| Debug APK | `1.2.0` (versionCode 5)，**46,098,114 字节**，SHA-256 `31AF33FB…7C89D`（含本批改动；P1-B APK 为 46,016,194 字节） |

**原基线 `d9b5440` 已验证项（历史，仍有效）**

| 门禁 | 结果 |
|---|---|
| JVM 单元测试（原基线） | 748 / 748 通过 |
| Debug APK（原基线） | 46,409,537 字节，SHA-256 `49E83978…6489` |
| CI（原基线） | Run `51912100726` success（`d9b5440`） |
| CI（P1-A `3b8f5c6`） | Run [`51916467495`](https://github.com/asd1548428584-cloud/zhuli-android/actions/runs/51916467495) success（head_sha=`3b8f5c6`） |
| 模拟器实测（2026-12-25） | API36 AVD 用真实免费模型 `xing4.1-preview` 跑通流式聊天与工具调用链路（详见 `docs/evidence/A02-模拟器实测-验证记录.md`） |
| 真机验收（2026-12-26） | NX733J 最小闭环全部通过（见上节与 `docs/evidence/真机验收-验证记录.md`） |

## 模块结构

```text
app/                单 Activity Compose UI、ViewModel、AppContainer、后台/记忆/Agent/备份/搜索接线
core/model/         Capability、Settings、Diagnostic、SecretStore、DataClass/RiskLevel、connector/inbox/persona/parcel 骨架
core/privacy/       SecretScanner、诊断属性策略、EgressGateway、payload 校验
core/ai/            Chat/Embedding 客户端、预算/费用、向量数学、Provider 配置
core/data/          Room v7、SQLCipher、DAO、仓储、迁移、instrumented 测试
core/memory/        记忆纯逻辑（校验/去重/冲突/修订/排序/经验策略）
core/agent/         任务/计划/策略/审批/工具/幂等/技能 DSL/工作流/安全内核
core/brief/         简报、勿扰、主动服务阈值纯逻辑
core/backup/        ZLB1 口令加密容器
platform/capture/   Android 采集适配器、权限/提醒/分享/通知
```

## 本地构建

```powershell
cd D:\dshgongzuoqu\zhuli\zhuli-android
. .\scripts\dev-env.ps1

.\gradlew.bat --no-daemon :core:model:test :core:privacy:test :core:ai:test :core:memory:test `
  :core:agent:test :core:brief:test :core:backup:test :platform:capture:testDebugUnitTest `
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug `
  :core:data:assembleDebugAndroidTest :app:assembleDebugAndroidTest

$env:ANDROID_SERIAL = "emulator-5554"
.\gradlew.bat --no-daemon :core:data:connectedDebugAndroidTest :app:connectedDebugAndroidTest
```

首次克隆后启用本地钩子：`git config core.hooksPath .githooks`。本机 AVD：`zhuli_api36`、`zhuli_api37`、`zhuli_api36_16k`。

## 明确未验证 / 未做（发布前重点看）

- **Release 未做**：无正式签名、无 Release 构建、无 GitHub Release；当前只有 Debug APK。
- **真机专项未做**：NX733J 只验证了最小闭环；厂商后台保活、耗电、覆盖升级全套、16KB page-size 真机、长期运行未验。
- **Embedding 向量索引**：当前 Provider（`xing4.1-preview`）不支持 Embedding，检索走关键词降级兜底；语义检索需支持 Embedding 的 Provider（外部凭据）。
- **后台可靠性（P1-A，已提交 `3b8f5c6` + CI `51916467495` success，代码完成+自动化验证通过）**：R-01~R-05 已落地（772 JVM / NX733J instrumented / lint 0 error，见 `docs/evidence/P1-A-验证记录.md`）；**仍未做**：真实 WorkManager 周期触发、系统杀进程恢复、预算耗尽、撤权真机手工矩阵；MEMORY_MAINTENANCE/BACKUP 未实现（若入队保持 PAUSED/HANDLER_NOT_REGISTERED）；分享 sourceKey 幂等（E-8）已由 P3 CaptureKeyFactory 内容哈希修复（JVM+单测），撤权后停止采集真机未验。
- **P1-B（隐私与数据生命周期专项，已随统一提交交付，代码完成 + 自动化验证通过）**：R-06 Chat 记忆策略 fail-closed、R-09 PublicDns 连接层公网绑定+逐跳校验、来源删除级联（墓碑→embedding 同步删、候选 REJECTED/SOURCE_GONE）、审批取消 Mutex 串行化（791 JVM / core:data 55 + app UI 1 instrumented NX733J / lint 0 error / 16KB gate PASS / APK 46,016,194 字节，见 `docs/evidence/P1-B-验证记录.md`）；**仍未做**：撤权/删除级联真机手工矩阵、WebSearchService 手动逐跳无 MockWebServer 覆盖（引擎 URL 硬编码）、WebSearchSettingsCard 自测未接审计回调、取消后工具调用=0 无确定性测试（有 Mutex+代码路径+repository 并发测试佐证）、删除级联 repository 内异常仍返回部分计数、UNKNOWN 语义/consume 返回值/只读 FAILED 重领/resolveUnknown UI 未改。
- **P2–P5/P7 首批增量（随最终统一提交交付，代码完成 + 自动化验证通过）**：P2 Chat 写操作审批桥（requestDirectToolCall→PolicyEngine→ApprovalBinder→持久化审批；R2 生成 chat_write_preview/approve/deny 预览卡，批准只对当次参数生效）+ 工具调用可见卡片 + 多轮预算重查与重复调用上限（TOOL_CALL_LOOP_STOPPED）+ riskLevelOf 单一风险源；P3 CaptureKeyFactory 内容哈希幂等键（分享/短信/通知）+ MemoryExtractionAccessPolicy 来源 enabled 检查；P4 MemoryInjectionPolicy 默认 5 条/1200 字符限额+敏感二次过滤；P5 WorkflowExecutor branchOnTrue/branchOnFalse 分支跳转汇聚 + WorkflowValidator 拒绝未知/向后/自指分支；P7 工具卡/审批卡有效期与过期禁用、ZhuliDesign.Success、SettingsMessage 分色、Today bootBlocked（824 JVM / core:data 55 + app UI 1 on `zhuli_api36` / lint 0 error / 16KB PASS / APK 46,098,114 字节，见 `docs/evidence/P2-P5-首批增量-验证记录.md`）；**仍未做**：P2 真实 Provider E2E 与手动审批流、Orchestrator 统一/时间解析/冲突检测/update_calendar_event；P3 canonicalKey 业务域、信息箱筛选/详情/忽略/删除/重处理、非空数据真机同步；P4 embedding version/检索质量评估/批量删除；P5 经验候选生产/管理/复用；P6 PROACTIVE_SCAN/DND/通知反馈、P8 OAuth/Health/真实轨迹、P9 Release 签名/R8/三 AVD 全矩阵/目标真机全部未完成。
- **备份恢复端到端**：加密容器/导出/预览/恢复代码存在；错误口令、损坏文件、恢复中断、恢复后重建任务与提醒未实测。
- **非空来源同步**：日历/联系人/通话等读取器已接入 SourceSyncService，但未在设备插入真实数据做非空同步验收；特殊权限逐项开启后采集未验。
- **DuckDuckGo/Lite、Yahoo、Brave、Mojeek、SearXNG** 在开发网络不可用（超时/403）；解析器有 fixture 测试但未真实可用验证。
- **通知采集白名单**已实测 19 个应用（API36），但撤权后停止采集的验证未做。
- 没有 Robolectric；模拟器自动化矩阵未纳入 CI（CI 只跑 JVM/lint/构建）。

## 相关文档

- 总方案：`docs/plans/zhuli_个人助理_成熟产品标准_总体建设方案_V2.0.md`
- 任务追踪：`docs/implementation/目标态任务追踪.md`
- 验收指标：`docs/implementation/验收指标对照_A1-A43.md`
- B0 差距快照：`docs/implementation/当前实现差距清单.md`（历史基线 5b499ae，当前状态以追踪表为准）
- 验证证据：`docs/evidence/P2-P5-首批增量-验证记录.md`（P2–P5/P7 首批增量，最终统一提交交付）、`P1-B-验证记录.md`、`P1-A-验证记录.md`、`真机验收-验证记录.md`、`A02-模拟器实测-验证记录.md`、`B1..B8-验证记录.md`、`A04/A08/A15/A18/A20/A28/A33/A35/A36/A38/A39/A40/A41/A42-验证记录.md`
- 历史：`docs/evidence/1.0-验证记录.md`、`1.1-验证记录.md`、`docs/plans/编写进度.md`（编写阶段日志）、`docs/adr/ADR-001..004`
