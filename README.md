# zhuli · 独立原生 Android 工程（V1.4 / 1.0.0 基线）

按《zhuli 产品技术开发总规格 V1.4（需求校准 + 模块化能力 + 自动经验学习版）》建立的**新独立原生 Android 工程**，
不是旧 LastChat/RikkaHub 壳的延续。A2–A11 模块及对应测试源码已全部写入，并完成统一编译、JVM 测试、lint、
16 KB 静态门禁与 API 36 / API 37 / API 36-16 KB 三套模拟器的 instrumented 测试。

**1.0.0 是自动化门禁通过的工程基线，不是可直接发布的产品验收结论**；未验证边界见下文和
`docs/evidence/1.0-验证记录.md`。

GitHub：<https://github.com/asd1548428584-cloud/zhuli-android>（Public，`main`）。

| 项 | 当前值 |
|---|---|
| applicationId / namespace | `com.zhuli.assistant` |
| 构建 | AGP 9.5.3 · Gradle 9.6.1 · Kotlin 2.3.20（Compose 插件带入）· JDK 17 |
| SDK | compileSdk / targetSdk 37 · minSdk 28 · build-tools 37.0.0 |
| 数据库 | Room 2.8.5 + SQLCipher for Android 4.22.0 · `zhuli.db` · schema **v5**（`5.json` 已导出） |
| 版本 | `1.0.0`（versionCode 3，`BUILD_STAGE=1.0`） |
| 新工程依赖 | 不依赖旧仓库代码；没有 `local-llm`、`workspace`、`web-ui`、终端或 React 壳 |

## 已实现模块

- **A0 基座**：独立 Gradle 工程、单 Activity Compose + Material3 四入口（聊天 / 工作台 / 记忆 / 设置）、
  Capability/Settings/诊断/SecretStore 契约、SQLCipher + Keystore 加密数据库、Room 迁移、系统备份关闭、16 KB 静态门禁。
- **A1 聊天基座**：OpenAI-compatible Chat（complete/stream/testConnection）、SSE 取消与恢复、Provider 密钥
  Keystore 单存、API 用量与本地日/月/单任务预算硬门、流式消息持久化与 `STREAMING→INTERRUPTED` 恢复。
- **A2 出网隐私门**：`EgressGateway` + 严格 payload 白名单校验；用途/授权显式绑定；硬红线整轮阻断；
  D2 脱敏；二进制上传单独许可；无正文/密钥审计摘要并落库。Chat、Embedding、Memory 抽取、Planner、检索均由同一门禁出网；
  聊天页、工作台审计卡可见处理结果。聊天启用记忆检索背景时仍显式携带 CHAT 出网授权与 D2 等级。
- **A3 采集与数据源**：`platform:capture` 通知监听、短信、分享/链接、日历、提醒、联系人、通话、AppUsage、位置读取器；
  `CaptureRuntime` 安装与 fail-closed 开关；默认通知白名单；来源幂等入库、保留期清理、软删除；
  设置页可逐来源授权启用、允许 API 处理、选择保留天数并维护通知白名单。
- **A4/A5 记忆与检索**：候选校验、主体归属、敏感值不记忆、去重、冲突裁决、墓碑与修订链、排序；
  `MemoryRepository`（Room v5：候选/事实/证据/关系/实体/修订/向量）；经 EgressGateway 的抽取、Embedding 批量索引与
  关键词+cosine 混合检索；Embedding 失败自动降级关键词；记忆页支持搜索、抽取、重建索引、候选接受/拒绝、纠正与删除。
- **A6 后台任务**：数据库事实源 + WorkManager 2.12 触发（60 分钟周期，唯一任务 KEEP）；租约回收、原子领取、心跳、
  进度/分块让出、失败/重试/暂停/取消；`RETENTION_SWEEP`、按来源入队的 `BATCH_ANALYZE`、`EMBEDDING_REBUILD` 已注册；
  未注册 handler 不伪造成功（`Paused(HANDLER_NOT_REGISTERED)`）。未设置充电/电量硬约束。
- **A7/A8 Agent 与审批**：纯逻辑 `core:agent`（任务状态机、计划校验/循环上限、PolicyEngine、一次性审批绑定、
  工具注册/幂等/UNKNOWN 恢复、SecurityKernel、Skill DSL/工作流骨架）；app 内 Planner（PLAN 用途出网）、
  6 个真实工具（内存检索、提醒读取、日历读取、创建提醒、创建/删除日历事件；R2 逐次审批，R3 不提供）、
  Agent/审批/工具执行 Room 仓储、工作台任务与审批卡。审批只绑定一次具体参数与工具版本。
- **A9/A10 学习与技能**：`core:brief` 简报/勿扰/主动发送限频/建议阈值纯逻辑；本地统计今日简报；经验/常用指令新增/停用；
  技能 JSON 导入校验、草稿、用户启用、版本保留/回滚；进化提案记录与列表。**未接入 WorkManager 简报通知与完整自动经验管线。**
- **A11 备份与恢复**：`core:backup` ZLB1 口令容器（PBKDF2-HMAC-SHA256 210k + AES-256-GCM + 随机盐/IV/AAD）；
  app 层按业务表白名单导出逻辑 JSON 快照、加密、原子写入与清单记录；导入先解密预览（表/行数/结构匹配），
  用户确认后事务内按外键顺序恢复；恢复前自动恢复点；恢复完成后要求重启 App。不导出 Keystore 密钥或 API Key。
- **完整设置/工作台/记忆页**：工作台显示数据库/探针/用量/审计/来源/任务审批；设置页包含 Provider、预算、Embedding 模型、
  数据源、简报/经验/技能、备份恢复与通用设置。

## 验证结果（2026-12-21，本机）

| 门禁 | 结果 |
|---|---|
| 统一构建 | `BUILD SUCCESSFUL`；Debug APK、app androidTest APK、core:data androidTest APK 均构建成功 |
| JVM 单元测试 | **524 / 524 通过**：core:model 11、privacy 30、ai 53、memory 64、agent 82、brief 7、backup 7、platform:capture 86、app 184 |
| Android lint | **0 errors, 10 warnings**（7 个依赖新版本、1 个 obsolete 资源目录、2 个 ViewModel 持有 Context 警告） |
| API 36（4096） | core:data **39/39**，app **1/1**（`MainNavigationTest`） |
| API 37（4096） | core:data **39/39**，app **1/1** |
| API 36 · 16 KB（16384） | core:data **39/39**，app **1/1** |
| 16 KB 静态门禁 | `RESULT: PASS (8 native entries, all 16 KB aligned)`；`zipalign -c -P 16 -v 4` 成功 |
| Debug APK | `1.0.0` (versionCode 3)，44,850,014 字节，SHA-256 `EDEDB0D4D86016A928DAA0A99FE95E6ABF6AD0BADCA077518DD124026505FA73` |

完整命令、原始数字、首次失败与修复、AVD/API/page-size、以及未验证边界见
`docs/evidence/1.0-验证记录.md`。CI 工作流已加入新模块 JVM 测试（含 platform:capture）与 androidTest 编译；
GitHub Actions run `50829200115`（commit `be0391e`）已 **success**。

## 模块结构

```text
zhuli-android/
├── app/                     # 单 Activity、Compose UI、ViewModel、AppContainer、后台/记忆/Agent/备份接线
├── core/model/              # Capability、Settings、Diagnostic、SecretStore、DataClass/RiskLevel
├── core/privacy/            # SecretScanner、诊断属性策略、EgressGateway 与 payload 校验
├── core/ai/                 # Chat/Embedding 客户端、预算/费用、向量数学、Provider 配置
├── core/data/               # Room v5、SQLCipher、DAO、20+ 仓储、迁移与 instrumented 测试
├── core/memory/             # 记忆纯逻辑（校验/去重/冲突/修订/排序/经验策略）
├── core/agent/              # 任务/计划/策略/审批/工具/幂等/技能 DSL/工作流/安全内核
├── core/brief/              # 简报、勿扰、主动服务阈值纯逻辑
├── core/backup/             # ZLB1 口令加密容器
├── platform/capture/        # Android 采集适配器、权限/提醒/分享/通知
├── docs/adr/                # ADR-001..004
├── docs/evidence/           # A0、A1、1.0 验证记录
├── docs/plans/              # 全模块蓝图与编写进度
└── scripts/                 # check-16kb.py、dev-env.ps1
```

## 本地构建

```powershell
cd D:\dshgongzuoqu\zhuli\zhuli-android
. .\scripts\dev-env.ps1                          # JDK 17 + Android SDK（D:\Android\Sdk）

.\gradlew.bat --no-daemon :core:model:test :core:privacy:test :core:ai:test :core:memory:test `
  :core:agent:test :core:brief:test :core:backup:test :platform:capture:testDebugUnitTest :app:testDebugUnitTest `
  :app:lintDebug :app:assembleDebug :core:data:assembleDebugAndroidTest :app:assembleDebugAndroidTest

$env:ANDROID_SERIAL = "emulator-5554"
.\gradlew.bat --no-daemon :core:data:connectedDebugAndroidTest :app:connectedDebugAndroidTest
```

首次克隆后启用本地钩子（检查空白、禁止入库数据库/密钥/截图、拦截真实形态秘密）：

```powershell
git config core.hooksPath .githooks
```

本机 AVD：`zhuli_api36`（API 36 / 4096）、`zhuli_api37`（API 37 / 4096）、
`zhuli_api36_16k`（API 36 / 16384，`google_apis_ps16k`）。Gradle wrapper 走腾讯镜像；CI 需要可访问
`mirrors.cloud.tencent.com`、Google Maven 与 Maven Central。

## 明确未验证 / 未做的边界

- 自动化测试未调用真实第三方模型 API（Chat/Embedding 用 MockWebServer 验证协议与隐私门）；
  Planner 真实模型端到端、Memory 抽取/索引端到端、实时聊天记忆注入效果未做真实 Key 验收。
- Agent Runtime 的 Room + CalendarContract + AlarmManager 真实副作用路径、审批跨进程恢复未做 instrumented 测试；
  审批参数原文仅进程内缓存，进程被杀后待审批无法执行（固定 `APPROVAL_ARGS_UNAVAILABLE`）。
- 备份恢复的事务恢复流程只有纯 JVM 编解码测试，未做 instrumented 端到端恢复验证；恢复后必须重启 App。
- WorkManager 真实调度、杀进程恢复、约束/暂停设置未在三台 AVD 上以等待周期方式验证；Android 后台调度不保证准点。
  后台周期/网络策略设置项尚未注册，仍用常量默认。
- Health Connect 仍为接口/权限 stub，未接真实健康数据 SDK；通知/日历等运行时权限申请引导未完整覆盖，
  Agent 工具缺权限时返回固定错误码（不会崩溃）。
- 新增页面仅由 `MainNavigationTest` 的四入口烟测覆盖（工作台/记忆/设置进入），Agent/记忆/备份/技能的交互没有 Compose 自动化。
- 16 KB 结论来自三套 AVD 的测试运行与 APK 静态门禁；未连接目标真机（努比亚 Z70 Ultra / 星云 OS）验证。
- CI 只运行 JVM 单测、lint、APK 与 androidTest 编译；三台模拟器的 instrumented 测试是本地执行，CI 未包含模拟器任务。

## 相关文档

- `docs/evidence/1.0-验证记录.md`（本轮最终证据与边界）
- `docs/evidence/A0-验证记录.md`、`docs/evidence/A1-验证记录.md`
- `docs/plans/1.0-全模块实施蓝图.md`、`docs/plans/编写进度.md`
- `docs/adr/ADR-001-新App身份与仓库位置.md`
- `docs/adr/ADR-002-构建与SDK基线.md`
- `docs/adr/ADR-003-API-Provider与预算口径.md`
- `docs/adr/ADR-004-数据库加密与A0备份口径.md`
- `docs/legacy-inventory.md`
