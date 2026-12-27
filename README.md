# zhuli · 独立原生 Android 工程（P1-A 已提交 `3b8f5c6`；P1-B 已随统一提交交付；P2–P7 与 P9 Release/备份首批随最终统一提交交付，P2 含更新日历与自然时间解析、P3 含信息箱真实化、P4 含记忆检索空间与评测、P5 含经验学习与复用首批；原基线 1.2.0 · `d9b5440`）

按《zhuli 产品技术开发总规格 V1.4》建立的**新独立原生 Android 工程**，不是旧 LastChat/RikkaHub 壳的延续。
产品定位：聊天为主入口、Android 本机能力为执行基础、云端模型为推理核心的本地优先个人助理。

GitHub：<https://github.com/asd1548428584-cloud/zhuli-android>（Public，`main`）。

> **提交状态**：原基线 `main`@`d9b544046ca663c8be7ed32f0d27fed6e7e8a86d`（`d9b5440`，CI Run `51912100726` success）。
> **P1-A（后台可靠性与状态真实性专项）已提交并推送**：commit [`3b8f5c6b71cb21d504e55d91d5751139dadc3c96`](https://github.com/asd1548428584-cloud/zhuli-android/commit/3b8f5c6b71cb21d504e55d91d5751139dadc3c96)（短 `3b8f5c6`），CI Run [`51916467495`](https://github.com/asd1548428584-cloud/zhuli-android/actions/runs/51916467495) **success**（head_sha=`3b8f5c6`）。
> 本文档记录的是 P1-A 代码提交 `3b8f5c6` 的验证结果；文档同步提交只做记录更新，不改变代码或验证结果。
> **P1-B（隐私与数据生命周期专项）已随统一提交交付**：R-06/R-09/来源删除级联/审批取消竞态代码完成 + 自动化验证通过（见下）；统一提交不写新 commit SHA / CI Run，P1-A `3b8f5c6` 与原基线 `d9b5440` 历史记录保留。
> **P2–P7 各首批增量（P2 聊天写桥/工具可见/**更新日历与自然时间解析首批（update_calendar_event + NaturalTimeParser）**、P3 来源幂等键+撤权门控与**信息箱真实化首批（业务域 canonicalKey/真实处理状态/信息箱交互）**、P4 记忆注入限额/**记忆检索空间与评测首批（EmbeddingSpaceSelection + 模型对齐 + 合成评测集）**、**P5 工作流分支校验与经验学习与复用首批（候选生产/生命周期版本/Chat 匹配注入/UI 管理）**、P6 主动服务与通知反馈、P7 UI 收敛首批）与 P9 Release 链路与备份 E2E 首批（R8/资源收缩、keystore.properties 可选签名、CI Release 门禁与产物上传、备份导出恢复 E2E）已随最终统一提交交付**：代码完成 + 自动化验证通过（见下）；最终统一提交不写新 commit SHA / CI Run（尚未产生），P1-A/P1-B 历史提交与 CI 记录保留。上一提交 `c19c088`（CI Run `51957723429` success），本批最终提交后以新 CI 为准。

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

**P2–P7 各首批增量（随最终统一提交交付，代码完成 + 自动化验证通过；含 P2 更新日历与自然时间解析、P3 信息箱真实化、P4 记忆检索空间与评测、P5 经验学习与复用首批）**

| 项 | 值 |
|---|---|
| 增量内容 | P2：Chat 写操作审批桥（requestDirectToolCall→PolicyEngine→ApprovalBinder→持久化审批→WaitingApproval；R0 直接执行、R2 生成 ChatPendingWriteUi 预览卡 chat_write_preview/approve/deny；批准只对当次参数生效）+ 工具调用可见卡片 + 多轮预算重查与重复调用上限（TOOL_CALL_LOOP_STOPPED）+ AgentViewModel 风险等级走 riskLevelOf + **更新日历与自然时间解析首批**（update_calendar_event 工具 R2/READ+WRITE_CALENDAR、CalendarUpdatePolicy 纯函数策略、NaturalTimeParser 中文自然时间、三处时间参数 natural-first、descriptor 时间属性 integer→string）；P3：CaptureKeyFactory 内容哈希幂等键（分享/短信/通知）、MemoryExtractionAccessPolicy 来源 enabled 检查（撤权后已入队任务不出网）、**信息箱真实化首批**（InboxCanonicalKey 业务域键：calendar:event / parcel:承运商:运单号 / pickup:取件码 / reminder:<id> / raw fallback；InboxProjection 真实处理状态与证据计数；Workbench 信息箱搜索/渠道/状态筛选、展开证据详情、忽略/恢复显示/整条重新处理/逐来源删除；数据库 v8 inboxState）；P4：MemoryInjectionPolicy 默认 5 条/1200 字符限额+敏感二次过滤 + **记忆检索空间与评测首批**（EmbeddingSpaceSelection 空间选择纯函数 providerId|modelId|version|dimension、MemoryRetrievalService 查询 embedding 模型对齐与 ACTIVE 向量统计、MemoryRetrievalQualityEvalTest 合成评测集、**记忆删除安全第二批**：MemoryDeletionPolicy 仅 DELETED 墓碑可彻底删除 + deletionImpact 计数 + 确认对话框 + 数据层拒绝直接物理删除 ACTIVE 事实）；**P5 经验学习与复用首批**（ExperienceCandidateProducer/Service 从 COMPLETED 任务历史生成 CANDIDATE 候选、稳定 id、SecretScanner 过滤、写工具逐次审批标注；ExperienceLifecycle 版本链 approve/disable/edit/rollback/delete；ExperienceMatcher 仅 ACTIVE 匹配+数字归一+Dice；ExperiencePromptBuilder SYSTEM 约束"仅建议不绕过审批"；Chat matchedExperiences 注入+ChatExperienceMatchesCard；LearningSection 候选生成/批准/停用/启用/回滚/编辑/删除 UI）；P5 工作流分支：WorkflowExecutor branchOnTrue/branchOnFalse 分支跳转与汇聚、WorkflowValidator 拒绝未知/向后/自指分支；P6：主动服务与通知反馈（见专项证据）；P7：工具卡/审批卡有效期与过期禁用、ZhuliDesign.Success 成功色、SettingsMessage 分色、Today bootBlocked 错误态 |
| JVM 单元测试 | **900 / 900 通过**（最终统一提交全量；P4 第四批增量构建（未另做 clean）：core:ai 53→58 +5、core:memory 71→79 +8（首批 +4、删除安全 +2、批量软删除 +1、批量彻底清理 +1）） |
| core:data instrumented（zhuli_api36 模拟器 API36/16KB） | 55 / 55 通过（含 DatabaseEncryptionTest，验证 v1→v8） |
| app UI instrumented（zhuli_api36 模拟器） | **15 / 15 通过**（MainNavigationTest + NaturalTimeReminderInstrumentedTest + BackupRoundTripInstrumentedTest + InboxProjectionInstrumentedTest + InboxUiInstrumentedTest + ExperienceFlowInstrumentedTest + ProactiveScanInstrumentedTest） |
| Android lint | **0 error**（16 warning + 3 hint，既有项，改动文件无新增告警） |
| 16 KB 静态门禁 | PASS（Debug 与未签名 Release 均 PASS，8 native entries） |
| Debug APK | **49,723,036 字节**，SHA-256 `8CC5FB6DC352B8ADD087EED47007B700F56677BFA5C01CFD21B10C3ECD32B9B6`（含本批改动；P1-B APK 为 46,016,194 字节） |
| 证据 | `docs/evidence/P4-记忆检索空间与评测-验证记录.md`、`docs/evidence/P2-更新日历与自然时间解析-验证记录.md`、`docs/evidence/P5-经验学习与复用首批-验证记录.md`、`docs/evidence/P3-信息箱真实化首批-验证记录.md`、`docs/evidence/P6-主动服务与通知反馈-验证记录.md`（批次快照）、`docs/evidence/P2-P5-首批增量-验证记录.md`（历史批次快照） |

**P9 Release 链路与备份 E2E 首批（随最终统一提交交付，代码完成 + 自动化验证通过；P9 仍 PARTIAL）**

| 项 | 值 |
|---|---|
| P9 状态 | **代码完成 + 自动化验证通过，但 P9 仍 PARTIAL**：Release 构建链路（R8+资源收缩+keystore.properties 可选签名）、CI Release 门禁（assembleRelease/lintVitalRelease/16KB/产物上传）、备份导出恢复 E2E 首批落地；无真实发布签名、无真机、三 AVD 未全跑、未 AAB/上架（见阻塞） |
| `:app:assembleRelease` / `:app:lintVitalRelease` | 均 BUILD SUCCESSFUL；R8 后未签名 Release APK **12,216,791 字节**，SHA-256 `3A475C930DC71BACAD566C10C12F5DED67203538C5DD5CFDF1C1830623AA7E77` |
| mapping.txt | **51,379,881 字节**（`app/build/outputs/mapping/release/mapping.txt`，随发布保存） |
| check-16kb / zipalign（未签名 Release APK） | PASS |
| 冒烟签名（一次性密钥，非发布密钥） | signed APK **12,224,983 字节** SHA-256 `ED69323AEFDF2A2C8D82B7A83BA27765DC924438F2329F52A41C69FCDBDE24B2`，apksigner v2 验证通过；`zhuli_api36` wipe 后安装启动 MainActivity（冷启动 1418ms）、五页签点击后进程存活、logcat 无致命异常；删除临时密钥后重建未签名 Release 指纹复现 5B4A…7A44 |
| App instrumented（`zhuli_api36`） | **15 / 15 通过**（MainNavigationTest 1 + NaturalTimeReminderInstrumentedTest 1 + BackupRoundTripInstrumentedTest 1 + InboxProjectionInstrumentedTest 1 + InboxUiInstrumentedTest 1 + ExperienceFlowInstrumentedTest 1 + ProactiveScanInstrumentedTest 1：真实加密库 export→preview→未确认拒绝→错口令拒绝→confirmed restore RequiresRestart 且主题 LIGHT→DARK） |
| Debug APK（最终统一提交构建） | **49,723,036 字节**，SHA-256 `8CC5FB6D…32B9B6` |
| 证据 | `docs/evidence/P9-Release与备份验证记录.md`、`docs/release/发布候选说明.md` |

| 项 | 值 |
|---|---|
| applicationId / namespace | `com.zhuli.assistant` |
| 构建 | AGP 9.5.3 · Gradle 9.6.1 · Kotlin 2.3.20 · JDK 17 |
| SDK | compileSdk / targetSdk 37 · minSdk 28 · build-tools 37.0.0 |
| 数据库 | Room 2.8.5 + SQLCipher 4.22.0 · `zhuli.db` · **schema v8**（MIGRATION_1_2…7_8，无 destructive；v5→v6 审批参数持久化，v6→v7 parcel 表，v7→v8 source_record.inboxState） |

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
| BUX UI/UX 与 Design System | PARTIAL | docs/design 4 文档 + ZhuliDesign 令牌 + StatTile；全站主题与逐屏重做待续（A25/A26 部分落地）；P7 无障碍语义批次：顶栏、记忆/设置/计划标题加 heading 语义，记忆/设置状态消息加 Polite liveRegion，新增 AccessibilitySemanticsInstrumentedTest；P7 无障碍触控批次：accessibleClickable 为自定义可点击入口补 Role.Button/onClickLabel 与 48dp 最小触控（对话来源、设置中心、信息箱条目、搜索来源、代理消息），新增 AccessibilityClickableInstrumentedTest；P7 第三批：记忆页批量操作行改用 FlowRow 适配 200% 字体，新增 AccessibilityFontScaleInstrumentedTest（fontScale=2 下验证批量/清理关键操作可见） |
| B1 安全与来源可信度 | DONE | 出网旁路封堵、来源授权统一、模型不自授信、SSRF/DNS、国际号脱敏、简报 AES-GCM 加密 |
| B2 Agent 执行可靠性 | DONE | 审批参数持久化(argsJson)、取消安全、step-ID 复合键、租约回收/UNKNOWN（DB 迁移需设备专项） |
| B3 聊天与原生工具打通 | PARTIAL | Chat 复用单一工具注册表（注册工具 7 个，含 update_calendar_event），自主执行只读 R0 工具，写走审批；**P2 首批已接聊天写操作预览卡**（requestDirectToolCall→审批桥、chat_write_preview/approve/deny、批准只对当次参数生效）+ **更新日历与自然时间解析首批**（update_calendar_event R2/READ+WRITE_CALENDAR、CalendarUpdatePolicy 纯函数策略、NaturalTimeParser 中文自然时间、三处时间参数 natural-first、descriptor 时间属性 integer→string）；剩余：真实 Provider E2E 与 Orchestrator 统一未做 |
| B3.2 官方服务连接器 | PARTIAL | ConnectorRegistry 渠道骨架 + 官方接口优先；**OAuth 真实交换/刷新/撤销未做**（见下） |
| B3.5 GUI 跨应用自动化 | TODO | 无障碍服务未做，V2.0 列为后期可选 |
| B4 采集/后台队列/提醒闭环 | PARTIAL | FIRED 回写 + 开机重排 + **P1-A 后台可靠性（R-01~R-05：租约 fencing/续租、eligibility 真实门控、网络领取过滤、简报分段、提醒统一字符串 ID）已完成并验证**；**P3 首批：来源幂等键改内容哈希（CaptureKeyFactory，分享/短信/通知）、撤权后已入队任务不出网、信息箱真实化（业务域 canonicalKey calendar:event/parcel/pickup/reminder、InboxProjection 真实处理状态与证据计数、搜索/筛选/忽略/恢复/重新处理/逐来源删除，数据库 v8 inboxState）已完成并验证**；剩余：BACKUP 未实现（MEMORY_MAINTENANCE 已由 P4 第五批实现日常残留向量清理）、其他业务域 canonicalKey 与整事件删除/批量操作未做 |
| B5 自动记忆闭环 | PARTIAL | Chat 语义检索 + 对话结束抽取管线 + CHAT 源保守自动保存；**P4 记忆检索空间与评测首批**：EmbeddingSpaceSelection 空间选择纯函数（providerId\|modelId\|version\|dimension、只允许当前 provider+model、support 多→v1→维度大→字典序）、MemoryRetrievalService 查询 embedding 模型对齐与 ACTIVE 向量统计（settings.EMBEDDING_MODEL_ID，否则 active config.modelId；无匹配 space 走关键词降级，不再跨 provider/model/维度混算）、MemoryRetrievalQualityEvalTest 合成评测集（12 事实/9 查询，Recall@3=100%、Recall@1≥0.8、DELETED 不入结果）已落地并验证；P4 删除安全第二批：仅 DELETED 墓碑可彻底删除；影响预览显示证据/修订/向量计数；确认对话框二次确认；数据层拒绝直接物理删除 ACTIVE 事实；P4 第三批：批量软删除（仅 ACTIVE 可选，批量选择/全选/删除所选与确认框；逐条写墓碑与 DELETE 修订、保留证据/修订，不物理清理）；P4 第四批：批量彻底清理（仅 DELETED 可选、聚合证据/修订/向量影响预览、确认框二次确认后逐条清理并如实提示成功/未执行，不可恢复）；P4 第五批：MEMORY_MAINTENANCE 每日幂等 Job，只清理非 ACTIVE/孤儿向量（保留墓碑/证据/修订/ACTIVE 向量），注册 handler 并由周期 Worker 入队；P4 第六批：MEMORY_MAINTENANCE 离线化（移出网络任务表），并在确定性选出当前空间时清理 ACTIVE 事实其他空间旧向量；P6 主动扫描去重取消 occurredAt<=now 过滤，修复墙钟回拨导致重复送达；剩余：真实 Embedding Provider E2E、自动重建/旧空间清理全覆盖、真实用户数据离线评测、自动保存规则版本与理由、备份等 |
| B6 经验学习与技能 | PARTIAL | 统一真实工具 ID + 静态校验/dry-run，去掉假 testReport；**P5 经验首批**：ExperienceCandidateProducer/Service 从 COMPLETED 任务历史生成 CANDIDATE 候选（稳定 id、SecretScanner 过滤、写工具逐次审批标注）、ExperienceLifecycle 版本链（approve/disable/edit/rollback/delete）、ExperienceMatcher 仅 ACTIVE 匹配+数字归一+Dice、ExperiencePromptBuilder SYSTEM 约束、Chat matchedExperiences 注入+匹配卡片、LearningSection 候选生成/批准/停用/启用/回滚/编辑/删除 UI 已落地并验证；剩余：Chat 真实 Provider E2E、技能 Mock/分支验证、LearningSection Compose UI 仪器未做 |
| B7 日报/周报与主动服务 | PARTIAL | 定时入队+本地模板+加密历史完成；**P6 首批：PROACTIVE_SCAN handler+门控（总开关/去重/每日上限+间隔/免打扰+紧急白名单突破）+ 独立渠道通知与「稍后 15 分钟/忽略」反馈 + 启动立即触发已落地并验证**；剩余：其他主动建议类型（冲突/到期/停滞等）、自定义稍后时长、逐条紧急引导未做 |
| B8 工作台模块化能力 | PARTIAL | 真实队列/记忆/审批/出网计数接入；Capability Provider 示例与脱敏导出待补 |
| B9 数据生命周期与交付 | PARTIAL | **P9 首批：Release 构建链路（R8+资源收缩、keystore.properties 可选签名）、CI Release 门禁（assembleRelease/lintVitalRelease/16KB/上传 unsigned APK+mapping.txt）、备份导出恢复 E2E（真实加密库 export→preview→未确认/错口令拒绝→confirmed restore RequiresRestart 且主题回切）已完成并验证**；剩余：无真实发布签名、未 AAB/上架、无真机、三 AVD 未全跑 |

> **P1-A（后台可靠性与状态真实性专项，R-01~R-05 + eligibility 真实接线 + handler 盘点）已提交 `3b8f5c6` 并推送，CI Run `51916467495` success**：772 JVM / core:data 49 + app 1 instrumented（NX733J）/ lint 0 error / APK 46,765,089 字节（见 `docs/evidence/P1-A-验证记录.md`）。
> **P1-B（隐私与数据生命周期专项，R-06/R-09/来源删除级联/审批取消竞态）已随统一提交交付**：791 JVM / core:data 55 + app UI 1 instrumented（NX733J）/ lint 0 error / 16KB gate PASS / APK 46,016,194 字节（见 `docs/evidence/P1-B-验证记录.md`）。
> **P2–P7 各首批增量已随最终统一提交交付**：900 JVM / core:data 57 + app UI 15 instrumented（`zhuli_api36` 模拟器 API36/16KB，含 DatabaseEncryptionTest 验证 v1→v8、ExperienceFlowInstrumentedTest、NaturalTimeReminderInstrumentedTest）/ lint 0 error(16 warning+3 hint) / 16KB gate PASS / Debug APK 49,723,036 字节 SHA-256 `8CC5FB6D…32B9B6`（见 `docs/evidence/P4-记忆检索空间与评测-验证记录.md`；历史批次快照见 P2-P5/P3/P5/P6 证据）。
> **P9 Release 链路与备份 E2E 首批已随最终统一提交交付（代码完成 + 自动化验证通过，P9 仍 PARTIAL）**：`:app:assembleRelease` 与 `:app:lintVitalRelease` BUILD SUCCESSFUL；R8 后未签名 Release APK **12,216,791 字节** SHA-256 `3A475C93…AA7E77`；check-16kb PASS；mapping.txt **51,379,881 字节**；最终 R8 冒烟（一次性密钥）signed APK **12,224,983 字节** SHA-256 `ED69323A…DE24B2` apksigner v2 通过且 `zhuli_api36` wipe 后冷启动 1418ms、五页签点击无致命异常；App instrumented **15/15**（含 BackupRoundTripInstrumentedTest、InboxProjectionInstrumentedTest、InboxUiInstrumentedTest、ExperienceFlowInstrumentedTest、NaturalTimeReminderInstrumentedTest 与 ProactiveScanInstrumentedTest）（见 `docs/evidence/P9-Release与备份验证记录.md`、`docs/release/发布候选说明.md`）。
> **仍未覆盖（不得写成完成）**：真实 WorkManager 周期触发、系统杀进程恢复、预算耗尽、撤权真机手工矩阵；P1-B 的 WebSearchService 手动逐跳无 MockWebServer 覆盖、WebSearchSettingsCard 自测未接审计、取消后工具调用=0 无确定性测试、删除级联 repository 内异常仍返回部分计数、UNKNOWN 语义等未改项（见 P1-B 证据 §6）；本批未完成项：**P4 记忆检索空间与评测首批已完成但仍 PARTIAL**：EmbeddingSpaceSelection 空间选择确定性与查询 embedding 模型对齐已落地（只允许当前 provider+model、support 多→v1→维度大→字典序、无匹配 space 走关键词降级），合成评测集 Recall@3=100%/Recall@1≥0.8；但未做真实 Embedding Provider 调用 E2E（真实模型/维度/费用未验）、未实现模型切换自动重建队列/自动清理旧空间向量（旧向量留在加密库但本次查询不混用）、无真实用户数据离线召回评测与阈值调优，合成评测仅衡量 MemoryRanker 本地排序不代表线上语义检索效果（见 `docs/evidence/P4-记忆检索空间与评测-验证记录.md` §边界）；P4 其余未做：自动保存规则版本与理由、备份等；**P2 更新日历与自然时间解析首批已完成但仍 PARTIAL**：update_calendar_event 只改标题/描述/开始/结束（不改参与人/重复规则/日历账户/提醒），冲突检查只读未来 30 天最多 200 条、全天事件改时间拒绝、无 READ_CALENDAR fail-closed；真实 CalendarProvider 上的 create/update/delete 与直接回读已做端到端仪器验证（CalendarToolInstrumentedTest，zhuli_api36）；NaturalTimeParser 仅限中文常见表达（非通用 NLP，不支持下个月/明年/工作日/农历/时区偏移），无明确时间返回 null 由工具固定码拒绝；未实现统一 ToolCallingOrchestrator，真实 Provider 工具调用/聊天手动审批 E2E 未验（见 `docs/evidence/P2-更新日历与自然时间解析-验证记录.md` §边界）；**P5 经验首批已完成但仍 PARTIAL**：候选只来自 COMPLETED 任务历史，不学习 Chat 自由对话、不记录参数模式、不做参数占位符模板；Chat 复用仅为提示注入+UI 匹配卡片（非自动执行），匹配为标题/别名启发式（数字归一+子串/Dice，最多 2 条，可能误配/漏配），真实 Provider 下 Chat 注入 E2E 未验；统计仅 use/success/failure、未关联单步结果或用户评分、不自动停用；编辑/回滚为单链、删除删当前及 previous 链；LearningSection Compose UI 仪器未覆盖；技能 Mock 工具结果/分支失败路径验证未做（见 `docs/evidence/P5-经验学习与复用首批-验证记录.md` §边界）；**P3 信息箱首批已完成但仍 PARTIAL**：canonicalKey 仅覆盖日历/快递/取件通知/提醒，OTP/银行/联系人/通话/位置/App 使用等域仍 raw fallback；处理状态取最近一次 BATCH_ANALYZE 任务、未细分排队/运行/暂停；最多加载 200 来源/500 任务、显示前 50 条，无全文检索/分页/多选/批量，整 canonical 一键删除未做；重新处理不清理旧任务/旧候选；最近成功同步/失败原因 UI 未补齐；仅 zhuli_api36 一个 AVD，真机授权同步矩阵与三 AVD 全矩阵未跑（见 `docs/evidence/P3-信息箱真实化首批-验证记录.md` §边界）；**P6 首批已完成但仍 PARTIAL**：仅覆盖"已到时超 60 秒未送达的 PENDING 提醒"主动补发，不扫描日程冲突/到期任务/审批/项目停滞/习惯变化/记忆冲突；免打扰只门控主动补发（用户普通提醒闹钟不受影响）；紧急突破依赖手动填写提醒 ID（UI 不展示提醒 ID，无逐条引导）；WorkManager 周期 60 分钟节奏可能延迟、通知权限未授予静默跳过；稍后固定 15 分钟、无已读/完成反馈（见 `docs/evidence/P6-主动服务与通知反馈-验证记录.md` §边界）；**P9 未完成**：无真实发布 keystore/签名凭据（当前产物 unsigned，冒烟用一次性密钥不是发布密钥）、未生成 AAB、未上架、未在目标真机 NX733J 验收、仅 `zhuli_api36` 一个 AVD（三 AVD 全矩阵未跑）、CI 新增步骤远端结果以最终提交后为准；BACKUP 仍未实现（若入队保持 PAUSED/HANDLER_NOT_REGISTERED）；MEMORY_MAINTENANCE 已由 P4 第五批实现每日残留向量清理；分享 sourceKey 幂等（E-8）已由 P3 CaptureKeyFactory 内容哈希修复（JVM+单测），撤权后停止采集真机未验。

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

**P2–P7 首批增量门禁（最终统一提交，代码完成 + 自动化验证通过；含 P2 更新日历与自然时间解析、P3 信息箱真实化、P4 记忆检索空间与评测、P5 经验学习与复用首批）**

| 门禁 | 结果 |
|---|---|
| 全模块 JVM 单元测试 | **900 / 900 通过**（failures 0, errors 0, skipped 0；P4 第四批增量构建（未另做 clean）：core:ai 53→58 +5、core:memory 71→79 +8（首批 +4、删除安全 +2、批量软删除 +1、批量彻底清理 +1）） |
| Android lint（`:app:lintDebug`） | **0 error**（16 warning + 3 hint，均为既有项，改动文件无新增告警） |
| core:data connectedDebugAndroidTest | **55 / 55 通过**（`zhuli_api36` 模拟器 / API36 / 16KB page；含 DatabaseEncryptionTest 验证 v1→v8） |
| app UI instrumented | **15 / 15 通过**（`zhuli_api36` 模拟器：MainNavigationTest + NaturalTimeReminderInstrumentedTest + BackupRoundTripInstrumentedTest + InboxProjectionInstrumentedTest + InboxUiInstrumentedTest + ExperienceFlowInstrumentedTest + ProactiveScanInstrumentedTest） |
| 16 KB 静态门禁 | PASS（Debug 与未签名 Release 均 PASS，8 native entries） |
| 统一构建 | `BUILD SUCCESSFUL`；Debug APK、androidTest APK 均成功 |
| Debug APK | `1.2.0` (versionCode 5)，**49,723,036 字节**，SHA-256 `8CC5FB6DC352B8ADD087EED47007B700F56677BFA5C01CFD21B10C3ECD32B9B6`（含本批改动；P1-B APK 为 46,016,194 字节） |

**P9 Release 链路与备份 E2E 首批门禁（随最终统一提交交付，代码完成 + 自动化验证通过；P9 仍 PARTIAL）**

| 门禁 | 结果 |
|---|---|
| `:app:assembleRelease`（R8 + 资源收缩） | BUILD SUCCESSFUL；未签名 Release APK **12,216,791 字节**，SHA-256 `3A475C930DC71BACAD566C10C12F5DED67203538C5DD5CFDF1C1830623AA7E77` |
| `:app:lintVitalRelease` | BUILD SUCCESSFUL |
| check-16kb / zipalign（未签名 Release APK） | PASS |
| mapping.txt | **51,379,881 字节**（`app/build/outputs/mapping/release/mapping.txt`，随发布保存） |
| 冒烟签名（一次性密钥库 + 临时 keystore.properties，测试后删除；非发布密钥） | signed APK **12,224,983 字节** SHA-256 `ED69323AEFDF2A2C8D82B7A83BA27765DC924438F2329F52A41C69FCDBDE24B2`，apksigner v2 验证通过 |
| 模拟器安装冒烟（`zhuli_api36` API36/16KB） | wipe 后 MainActivity 启动（冷启动 1418ms），对话/今日/计划/记忆/设置五页签点击，进程存活、UI 文本正常、logcat 无 FATAL/SQLite/NoSuchMethod/ClassNotFound 等致命异常 |
| App instrumented（`zhuli_api36`） | **15 / 15 通过**（MainNavigationTest 1 + NaturalTimeReminderInstrumentedTest 1 + BackupRoundTripInstrumentedTest 1 + InboxProjectionInstrumentedTest 1 + InboxUiInstrumentedTest 1 + ExperienceFlowInstrumentedTest 1 + ProactiveScanInstrumentedTest 1：真实加密库 exportSnapshot→previewImport→未确认 restore 拒绝 BACKUP_RESTORE_NOT_CONFIRMED→错口令拒绝 BACKUP_DECRYPT_FAILED→confirmed restore RequiresRestart 且 appearance.theme LIGHT→DARK） |
| 全模块 JVM（最终统一提交，schema v8） | 900 / 900 通过 |

**P9 未完成（不得写成 DONE）**：无真实发布 keystore/签名凭据（当前产物 unsigned，真实市场发布需用户提供密钥与发布凭据）；未生成 AAB、未上架；未在目标真机 Nubia NX733J 验收；仅 `zhuli_api36` 一个 AVD，三 AVD 全矩阵未跑；CI 新增步骤仅本地验证通过，远端结果以最终提交后运行记录为准（上一提交 `cbbe3b6` CI Run `51953561742` success，最终提交后以新 CI 为准）。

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
core/data/          Room v8、SQLCipher、DAO、仓储、迁移、instrumented 测试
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

- **Release 首批已做、P9 仍 PARTIAL**：R8+资源收缩构建、未签名 Release APK、lintVitalRelease、16KB 门禁、mapping.txt、备份导出恢复 E2E 均已通过（见 `docs/evidence/P9-Release与备份验证记录.md`）；**仍未做**：无真实发布 keystore/签名凭据（产物 unsigned，真实市场发布需用户提供密钥）、未生成 AAB、未上架、无 GitHub Release；未在目标真机验收；仅 `zhuli_api36` 一个 AVD，三 AVD 全矩阵未跑。
- **真机专项未做**：NX733J 只验证了最小闭环；厂商后台保活、耗电、覆盖升级全套、16KB page-size 真机、长期运行未验。
- **Embedding 向量索引**：当前 Provider（`xing4.1-preview`）不支持 Embedding，检索走关键词降级兜底；语义检索需支持 Embedding 的 Provider（外部凭据）。
- **后台可靠性（P1-A，已提交 `3b8f5c6` + CI `51916467495` success，代码完成+自动化验证通过）**：R-01~R-05 已落地（772 JVM / NX733J instrumented / lint 0 error，见 `docs/evidence/P1-A-验证记录.md`）；**仍未做**：真实 WorkManager 周期触发、系统杀进程恢复、预算耗尽、撤权真机手工矩阵；BACKUP 仍未实现（若入队保持 PAUSED/HANDLER_NOT_REGISTERED）；MEMORY_MAINTENANCE 已由 P4 第五批实现每日残留向量清理；分享 sourceKey 幂等（E-8）已由 P3 CaptureKeyFactory 内容哈希修复（JVM+单测），撤权后停止采集真机未验。
- **P1-B（隐私与数据生命周期专项，已随统一提交交付，代码完成 + 自动化验证通过）**：R-06 Chat 记忆策略 fail-closed、R-09 PublicDns 连接层公网绑定+逐跳校验、来源删除级联（墓碑→embedding 同步删、候选 REJECTED/SOURCE_GONE）、审批取消 Mutex 串行化（791 JVM / core:data 55 + app UI 1 instrumented NX733J / lint 0 error / 16KB gate PASS / APK 46,016,194 字节，见 `docs/evidence/P1-B-验证记录.md`）；**仍未做**：撤权/删除级联真机手工矩阵、WebSearchService 手动逐跳无 MockWebServer 覆盖（引擎 URL 硬编码）、WebSearchSettingsCard 自测未接审计回调、取消后工具调用=0 无确定性测试（有 Mutex+代码路径+repository 并发测试佐证）、删除级联 repository 内异常仍返回部分计数、UNKNOWN 语义/consume 返回值/只读 FAILED 重领/resolveUnknown UI 未改。
- **P2–P7 与 P9 首批增量（随最终统一提交交付，代码完成 + 自动化验证通过）**：P2 Chat 写操作审批桥（requestDirectToolCall→PolicyEngine→ApprovalBinder→持久化审批；R2 生成 chat_write_preview/approve/deny 预览卡，批准只对当次参数生效）+ 工具调用可见卡片 + 多轮预算重查与重复调用上限（TOOL_CALL_LOOP_STOPPED）+ riskLevelOf 单一风险源 + **更新日历与自然时间解析首批**（update_calendar_event R2/READ+WRITE_CALENDAR、CalendarUpdatePolicy 纯函数策略、NaturalTimeParser 中文自然时间、三处时间参数 natural-first、descriptor 时间属性 integer→string）；P3 CaptureKeyFactory 内容哈希幂等键（分享/短信/通知）+ MemoryExtractionAccessPolicy 来源 enabled 检查 + **信息箱真实化首批**（InboxCanonicalKey calendar:event/parcel/pickup/reminder/raw fallback、InboxProjection 真实处理状态与证据计数、搜索/筛选/忽略/恢复/重新处理/逐来源删除，数据库 v8 inboxState）；P4 MemoryInjectionPolicy 默认 5 条/1200 字符限额+敏感二次过滤 + **记忆检索空间与评测首批**（EmbeddingSpaceSelection 空间选择纯函数、MemoryRetrievalService 查询 embedding 模型对齐与 ACTIVE 向量统计、MemoryRetrievalQualityEvalTest 合成评测集、**记忆删除安全第二批**：MemoryDeletionPolicy 仅 DELETED 墓碑可彻底删除 + deletionImpact 计数 + 确认对话框 + 数据层拒绝直接物理删除 ACTIVE 事实）；**P5 经验学习与复用首批**（ExperienceCandidateProducer/Service 从 COMPLETED 任务历史生成 CANDIDATE 候选、稳定 id、SecretScanner 过滤、写工具逐次审批标注；ExperienceLifecycle 版本链 approve/disable/edit/rollback/delete；ExperienceMatcher 仅 ACTIVE 匹配+数字归一+Dice；ExperiencePromptBuilder SYSTEM 约束"仅建议不绕过审批"；Chat matchedExperiences 注入+ChatExperienceMatchesCard；LearningSection 候选生成/批准/停用/启用/回滚/编辑/删除 UI）+ P5 工作流分支（WorkflowExecutor branchOnTrue/branchOnFalse 分支跳转汇聚 + WorkflowValidator 拒绝未知/向后/自指分支）；P6 PROACTIVE_SCAN handler+ProactiveNotificationGate 门控（总开关→去重→每日上限+间隔→免打扰，紧急白名单突破）+ AndroidProactiveNotifier 独立渠道「稍后 15 分钟/忽略」+ ProactiveActionReceiver 反馈 + 启动立即触发；P7 工具卡/审批卡有效期与过期禁用、ZhuliDesign.Success、SettingsMessage 分色、Today bootBlocked（900 JVM / core:data 57 + app UI 15 on `zhuli_api36` / lint 0 error(16 warning+3 hint) / 16KB PASS / Debug APK 49,723,036 字节 SHA-256 `8CC5FB6D…32B9B6` / 未签名 Release 12,216,791 字节 SHA-256 `3A475C93…AA7E77` / mapping 51,379,881，见 `docs/evidence/P4-记忆检索空间与评测-验证记录.md`）；**仍未做**：**P2 剩余**：统一 ToolCallingOrchestrator、真实 Provider 工具调用/聊天手动审批 E2E；**P3 剩余**：OTP/银行/联系人等未定义业务域 canonicalKey、整 canonical 一键删除、分页/多选/批量、最近同步原因 UI、真机授权同步矩阵；**P4 剩余**：真实 Embedding Provider 调用 E2E、模型切换自动重建队列/自动清理旧空间向量、真实用户数据离线召回评测与阈值调优、自动保存规则版本与理由、备份等；**P5 剩余**：候选仅来自 COMPLETED 任务历史（不学 Chat 自由对话/不记参数模式）、Chat 复用仅提示注入（非自动执行，真实 Provider E2E 未验）、统计未关联单步结果或用户评分、LearningSection Compose UI 仪器未覆盖、技能 Mock/分支验证未做（见 P5 证据 §边界）；**P6 剩余**：其他主动建议类型、自定义稍后时长、逐条紧急引导、真机矩阵（见 P6 证据 §边界）；P8 OAuth/Health/真实轨迹未做。
- **P9 Release 链路与备份 E2E 首批（随最终统一提交交付，代码完成 + 自动化验证通过，P9 仍 PARTIAL）**：R8+资源收缩构建、keystore.properties 可选签名（存在则校验四项并签名，缺文件只产出 unsigned）、proguard 规则、CI Release 门禁与产物上传、BackupRoundTripInstrumentedTest 真实加密库 E2E（未确认/错口令拒绝、confirmed restore RequiresRestart 且主题回切）（assembleRelease/lintVitalRelease BUILD SUCCESSFUL；unsigned APK **12,216,791 字节** SHA-256 `3A475C93…AA7E77`；mapping.txt **51,379,881 字节**；最终冒烟签名 apksigner v2 通过 signed 12,224,983 字节 SHA-256 `ED69323A…DE24B2`；App instrumented **15/15** on `zhuli_api36`，见 `docs/evidence/P9-Release与备份验证记录.md`、`docs/release/发布候选说明.md`）；**仍未做**：无真实发布 keystore/签名凭据、未 AAB/上架、无 GitHub Release、未在 NX733J 验收、三 AVD 未全跑、CI 远端结果以最终提交后为准。
- **备份恢复端到端（部分）**：加密容器/导出/预览/恢复代码存在；**首批 E2E 已通过**（真实加密库：未确认 restore 拒绝、错口令拒绝、confirmed restore RequiresRestart 且 appearance.theme LIGHT→DARK）；**仍未实测**：损坏文件、旧版本备份、恢复中断回滚、恢复后重建任务与提醒。
- **非空来源同步**：日历/联系人/通话等读取器已接入 SourceSyncService，但未在设备插入真实数据做非空同步验收；特殊权限逐项开启后采集未验。
- **DuckDuckGo/Lite、Yahoo、Brave、Mojeek、SearXNG** 在开发网络不可用（超时/403）；解析器有 fixture 测试但未真实可用验证。
- **通知采集白名单**已实测 19 个应用（API36），但撤权后停止采集的验证未做。
- 没有 Robolectric；模拟器自动化矩阵未纳入 CI（CI 只跑 JVM/lint/构建）。

## 相关文档

- 总方案：`docs/plans/zhuli_个人助理_成熟产品标准_总体建设方案_V2.0.md`
- 任务追踪：`docs/implementation/目标态任务追踪.md`
- 验收指标：`docs/implementation/验收指标对照_A1-A43.md`
- B0 差距快照：`docs/implementation/当前实现差距清单.md`（历史基线 5b499ae，当前状态以追踪表为准）
- 验证证据：`docs/evidence/P4-记忆检索空间与评测-验证记录.md`（P4 记忆检索空间与评测/删除安全/批量操作四批，最终统一提交交付）、`docs/evidence/P7-无障碍语义-验证记录.md`（P7 无障碍语义首批，最终统一提交交付）、`docs/evidence/P4维护第六批与P6去重修复-验证记录.md`（P4 第六批维护离线化/旧空间清理 + P6 去重修复，统一提交交付）、`docs/evidence/P7字体缩放与P6主动提醒增强-验证记录.md`（P7 200% 字体批量操作 + P6 稍后 60 分钟/去重摘要修复）、`docs/evidence/P3信息箱分页与无障碍播报-验证记录.md`（P3 信息箱显示更多分页 + 信息箱消息 Polite liveRegion）、`docs/evidence/P3信息箱批量忽略恢复-验证记录.md`（P3 信息箱多选批量忽略/恢复，统一提交交付）、`docs/evidence/P2真实CalendarProvider更新E2E-验证记录.md`（P2 真实 CalendarProvider 创建/更新/回读/删除 E2E + pickCalendarId 修复，统一提交交付）、`docs/evidence/P2-更新日历与自然时间解析-验证记录.md`（P2 更新日历与自然时间解析首批，最终统一提交交付）、`docs/evidence/P5-经验学习与复用首批-验证记录.md`（P5 经验首批，最终统一提交交付）、`docs/evidence/P3-信息箱真实化首批-验证记录.md`（P3 信息箱首批，最终统一提交交付）、`docs/evidence/P6-主动服务与通知反馈-验证记录.md`（P6 首批，最终统一提交交付）、`docs/evidence/P9-Release与备份验证记录.md`（P9 Release/备份首批，最终统一提交交付）、`docs/release/发布候选说明.md`（发布候选说明）、`docs/evidence/P2-P5-首批增量-验证记录.md`（P2–P5/P7 历史批次快照）、`P1-B-验证记录.md`、`P1-A-验证记录.md`、`真机验收-验证记录.md`、`A02-模拟器实测-验证记录.md`、`B1..B8-验证记录.md`、`A04/A08/A15/A18/A20/A28/A33/A35/A36/A38/A39/A40/A41/A42-验证记录.md`
- 历史：`docs/evidence/1.0-验证记录.md`、`1.1-验证记录.md`、`docs/plans/编写进度.md`（编写阶段日志）、`docs/adr/ADR-001..004`
