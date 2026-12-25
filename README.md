# zhuli · 独立原生 Android 工程（V1.4 / 1.1.0 可用版完善）

按《zhuli 产品技术开发总规格 V1.4》建立的**新独立原生 Android 工程**，不是旧 LastChat/RikkaHub 壳的延续。
在 1.0.0 基线上，本轮按用户反馈完成了“可用版完善”：来源权限一键开启、真实应用白名单、来源同步、
DLP/云端处理授权真正生效、设置拆分为设置中心、免费多引擎搜索与网页文字阅读、分享网址阅读、API 日报/周报、
新建对话/历史选择。

**1.1.0 是开发/模拟器验证版本，不是最终真机验收版本**：真机验收由用户进行；未验证边界见下。

GitHub：<https://github.com/asd1548428584-cloud/zhuli-android>（Public，`main`）。

> **目标态改造（进行中，2026-12-25 起）**：按《zhuli Android 目标态改造实施总方案 V1.2》推进，
> 基线 `main`@`5b499ae`。已完成 **B0 现状锁定** 与 **B1 安全与来源可信度修复**（记忆出网授权统一、
> 模型不自授信、SHARE 降为外部来源、SSRF/DNS 校验、国际号码脱敏、简报历史 AES-GCM 加密）。
> B1 已通过全模块 JVM 测试 + lint(0 error) + Debug 构建；Debug APK 46,204,178 字节，
> SHA-256 `6f258f24…b17b`。未做模拟器/真机手工验收。后续按 B2→…→B9 逐批推进，每批回写验证证据。
> 任务追踪见 `docs/implementation/目标态任务追踪.md`，差距见 `docs/implementation/当前实现差距清单.md`，
> B1 证据见 `docs/evidence/B1-验证记录.md`。

| 项 | 当前值 |
|---|---|
| applicationId / namespace | `com.zhuli.assistant` |
| 构建 | AGP 9.5.3 · Gradle 9.6.1 · Kotlin 2.3.20 · JDK 17 |
| SDK | compileSdk / targetSdk 37 · minSdk 28 · build-tools 37.0.0 |
| 数据库 | Room 2.8.5 + SQLCipher 4.22.0 · `zhuli.db` · schema v5 |
| 版本 | `1.1.0`（versionCode 4，`BUILD_STAGE=1.1`） |
| 新增依赖 | Jsoup 1.18.3（网页文字提取；App 单元测试用 okhttp mockwebserver） |

## 1.1 本轮新增/修复

- **授权、DLP 真正生效**：
  - 采集入队后台抽取前检查数据源 `allowApiProcessing`，记忆抽取服务出网前再次强校验；
  - Embedding 重建、聊天记忆注入只使用来源允许云端处理的 ACTIVE 记忆；无采集来源的用户直建记忆可用；
  - 搜索查询：硬红线命中即阻断（不发请求），手机号/邮箱/地址形态脱敏后搜索；
  - 新增 `BRIEF`、`WEB_SEARCH`、`PAGE_READ` 出网用途；网页/搜索上下文经 Chat 客户端统一走 EgressGateway；
  - 设置→「隐私与 DLP」页说明规则并展示审计统计（不含正文）。
- **权限与来源真实化**：
  - 运行时权限实际弹窗申请；通知监听、App 使用情况特殊权限跳系统设置页并显示状态；
  - 「一键申请运行时权限」后在已授权来源中开启可批量入口；未授权时点击来源开关只申请权限，不代开；
  - 为通知白名单读取真实已安装应用（`queryIntentActivities` + `<queries>`，API36 实测 19 个应用），展示名称、包名、图标、搜索与开关并持久化；首次自动初始化规则；
  - 日历/联系人/通话/AppUsage/位置读取器接入 `SourceSyncService`（每来源最多 40 条、幂等 sourceKey、入库后仅允许 API 时入队抽取）；保留健康数据 stub 提示。
- **设置重做**：单页堆叠改为「设置中心」+ 7 个子页：AI 与模型 / 数据与权限 / 隐私与 DLP / 记忆、简报与技能 / 网页与搜索 / 备份与恢复 / 通用与外观；返回键与返回按钮可用。
- **免费多引擎搜索 + 网页文字阅读**：
  - 无需额外 Key 的 9 个适配器：Bing、百度、360 搜索（Tier1，优先并发）；DuckDuckGo HTML/Lite、Yahoo、Mojeek、Brave、SearXNG（失败回退）；
  - 7 秒单引擎超时、两档并发、URL 去重（Bing/DDG/360 跳转尽量解码）、失败记录不抛到 UI；
  - Jsoup 提取正文（移除脚本/样式/导航等，html/meta 标题描述），上限 12,000 字；仅 http/https、拒绝本机/私网/IPv6 回环、2MB 上限、最多 3 次手动跳转；
  - 设置页「网页与搜索」提供“试搜/读取网页”自测入口（不耗模型额度）。
- **聊天网页能力**：
  - 聊天输入栏「联网搜索」开关（默认关）；开启后搜索并把结果摘要/前 2 个网页正文作为不可信背景，附来源标题/URL；请求改用 WEB_SEARCH/PAGE_READ 用途；
  - 分享网址/文字给本应用会打开聊天页并实际读取网页：显示标题、字数、正文预览、来源；预填问题；「打开原网页」可跳系统浏览器；
  - 聊天页新增「新对话」与会话切换（最近 20 条，标题取首条用户消息，不删除历史）；修复主线程搜索网络调用（服务内部 `Dispatchers.IO`）。
- **API 日报/周报**：「AI 今日简报」「AI 本周简报」：本地统计（来源、提醒、记忆、用量、周费用/请求）→ BRIEF 用途、D2 出网、Prompt 禁止编造数字并附来源 → 成功显示 AI 文本；无数据/无 Provider/无 Key/预算/隐私阻断/错误时退回本地模板并标注原因；历史保存在应用私有 `brief-history.json`（最多 30 条，可清空）；周报请求数仅按最近 500 条 API 记录可算范围统计。
- **对话历史**：新增 `ConversationDao.recent` / `ConversationRepository.recent/get/startNew`；ChatViewModel 支持新对话、切换会话并加载消息。

## 1.0 已有基础（仍保留）

A0/A1 基座（Room/SQLCipher/Keystore/Capability/设置/诊断/SecretStore；OpenAI-compatible 流式 Chat、用量与预算硬门）、
A2 EgressGateway（结构化白名单、硬红线阻断、文本脱敏、二进制授权、无正文审计）、A3 采集适配、
A4/A5 记忆/Embedding、A6 后台 WorkManager、A7/A8 Agent 工具与审批、A9/A10 学习技能、A11 口令加密备份。

## 验证（2026-12-24，本机）

| 门禁 | 结果 |
|---|---|
| 统一构建 | `BUILD SUCCESSFUL`；Debug APK、androidTest APK 均成功 |
| JVM 单元测试 | **636 / 636 通过**：model 11、privacy 30、ai 53、memory 64、agent 82、brief 7、backup 7、platform:capture 86、app 296 |
| Android lint | **0 errors, 16 warnings, 1 hint**（依赖新版本、Context 持有提示、UseKtx、exact alarm API 提示等） |
| 三套 AVD instrumented | API36：core:data 39/39 + app 1/1；API37：39/39 + 1/1（单独重跑通过）；API36-16KB（page=16384）：39/39 + 1/1 |
| 16 KB 静态门禁 / zipalign | PASS（8 native）/ Verification successful |
| Debug APK | `1.1.0` (versionCode 4)，45,741,802 字节，SHA-256 `67AC9021F4D5E3D2FA391C4C21976D6868A62D98C6B986EA940372EBB4312425` |

详细记录、模拟器手工验收和未验证边界见 `docs/evidence/1.1-验证记录.md`；模拟器手工验收仅在 API36 上执行，最终代码的自动化矩阵三台都通过。
GitHub Actions CI run **`51601953796`**（commit `61d3eb3`）已 **success**。

## 模块结构

```text
app/                单 Activity Compose UI、ViewModel、AppContainer、后台/记忆/Agent/备份/搜索接线
core/model/         Capability、Settings、Diagnostic、SecretStore、DataClass/RiskLevel
core/privacy/       SecretScanner、诊断属性策略、EgressGateway、payload 校验
core/ai/            Chat/Embedding 客户端、预算/费用、向量数学、Provider 配置
core/data/          Room v5、SQLCipher、DAO、仓储、迁移、instrumented 测试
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

## 明确未验证 / 未做（真机验收请重点看）

- 未使用真实模型 API 验收本轮 API 简报、聊天联网搜索；API 简报的成功路径、Prompt/降级有 JVM 测试，模拟器只验证了本地降级。
- 模拟器外部网络在开发环境受限；搜索/网页实测借助临时本地 HTTP 代理（宿主机联网）完成：API36 实测搜索 6 条结果（Bing/百度/360）与 example.com 156 字阅读；宿主机 JVM 也实测 Bing 返回 DeepSeek 结果（5 条）。未改产品网络实现（只修复搜索在 Android 主线程同步请求的问题）。
- DuckDuckGo/Lite、Yahoo、Brave、Mojeek、SearXNG 在当前网络不可用（超时/403）；解析器有 fixture 测试但未真实可用验证，可能随网站改版漂移。
- 来源同步有数据路径只做了编译与空日历「没有新数据」验证；未在模拟器插入联系人/通话/日历数据做非空同步验收。App 使用情况/通知监听特殊权限未逐项在系统页开启后验证采集。
- 图片/录音/视频理解、语音输入未做（本轮用户明确取消）。
- 数据源「允许云端处理」开关与后台/聊天注入已强校验；但真实后台 WorkManager 周期执行仍可能受系统调度影响，未等待周期验证。
- 真实备份恢复、Agent 日历/闹钟副作用、审批跨进程恢复、健康 Connect 仍为既有边界/ stub。
- 没有 Robolectric；未在真机（努比亚 Z70 Ultra / 星云 OS）验证。CI 只跑 JVM/lint/构建，不包含模拟器测试。

## 相关文档

- `docs/evidence/1.1-验证记录.md`（本轮）
- `docs/evidence/1.0-验证记录.md`、`A0-验证记录.md`、`A1-验证记录.md`
- `docs/plans/编写进度.md`、`docs/plans/1.0-全模块实施蓝图.md`
- `docs/adr/ADR-001..004`
