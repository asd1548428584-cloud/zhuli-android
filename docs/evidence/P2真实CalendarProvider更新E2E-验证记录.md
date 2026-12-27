# P2 真实 CalendarProvider 创建/更新/回读/删除端到端 · 验证记录（2026-12-27）

> 本文件记录同一阶段批次：P2 真实 Android CalendarProvider 端到端仪器验证与由此发现并修复的 `CreateCalendarEventTool.pickCalendarId()` 生产 bug。代码完成 + 自动化验证通过，随最终统一提交交付（最终统一提交不写新 commit SHA / CI Run，尚未产生）。

## 1. 改动清单

- 新增 `app/src/androidTest/.../agent/tools/CalendarToolInstrumentedTest.kt`：
  - 在清空数据的 `zhuli_api36` AVD 上（CalendarProvider 无默认账户），授予 `READ_CALENDAR`/`WRITE_CALENDAR`，用 `ContentResolver` + `CALLER_IS_SYNCADAPTER=true` 创建本地测试日历；
  - 调用 `CreateCalendarEventTool` 创建事件，工具外直接 `ContentResolver.query` 校验 TITLE/DESCRIPTION/DTSTART/DTEND；
  - 调用 `UpdateCalendarEventTool` 同时更新标题、描述、开始/结束时间（新时间在 24 小时后、45 分钟时长），工具外直接查询逐列校验；
  - 调用 `DeleteCalendarEventTool` 删除事件并直接查询确认已不存在；
  - finally 中兜底删除事件与测试日历。
- 修复 `CalendarTools.kt` 的 `CreateCalendarEventTool.pickCalendarId()`：
  - 原实现 `context.contentResolver.query(...)?.use { ... return@use id }` 后仍执行到 `null`，导致函数**永远返回 null**，真实设备上创建事件必然返回 `NO_CALENDAR_ACCOUNT`；
  - 改为 `use { if (cursor.moveToFirst()) cursor.getLong(0) else null }` 作为返回值。
- 无 schema 变更；JVM 总数保持 900。

## 2. 验证结果（本阶段单次合并门禁，增量构建未另做 clean）

| 门禁 | 结果 |
|---|---|
| 全模块 JVM | **900 / 900 通过** |
| core:data instrumented | **57 / 57 通过** |
| App instrumented | **15 / 15 通过**（新增 `CalendarToolInstrumentedTest` 1 例，冷/暖模拟器实测通过；既有 14 例全量复跑通过） |
| lintDebug | **0 error**（16 warning + 3 hint） |
| lintVitalRelease | BUILD SUCCESSFUL |
| 16 KB 门禁 | Debug 与未签名 Release 均 PASS（8 native entries） |
| Debug APK | **49,723,036 字节**，SHA-256 `8CC5FB6DC352B8ADD087EED47007B700F56677BFA5C01CFD21B10C3ECD32B9B6` |
| 未签名 Release APK | **12,216,791 字节**，SHA-256 `3A475C930DC71BACAD566C10C12F5DED67203538C5DD5CFDF1C1830623AA7E77` |
| mapping.txt | **51,379,881 字节** |
| R8 冒烟（一次性密钥，测试后删除） | signed APK **12,224,983 字节** SHA-256 `ED69323AEFDF2A2C8D82B7A83BA27765DC924438F2329F52A41C69FCDBDE24B2`，apksigner v2 通过；`zhuli_api36` 安装冷启动 MainActivity **1418ms**，五页签点击后进程存活，logcat 致命异常 0 条；删除临时密钥并重建后未签名指纹复现 `3A475C93…AA7E77` |

## 3. 边界与未覆盖（P2 仍 PARTIAL）

- 仅在 `zhuli_api36` 模拟器/API36 的 CalendarProvider 验证；未在目标真机 NX733J 或 API37/16KB AVD 跑；测试使用 epoch 毫秒参数，未覆盖自然语言更新（NaturalTimeParser 另有纯函数/提醒仪器测试，但未在本 E2E 中走自然语言 update）。
- 未覆盖重复事件、全天事件改时间（纯策略已有拒绝测试，真实 provider 未做）、参与人/提醒/日历账户迁移、权限拒绝/撤销后的工具拒绝（纯权限检查未在 E2E 逐一断言）；本地测试日历只选第一个日历，未验证多日历选择策略。
- 统一 ToolCallingOrchestrator、真实 Provider 工具调用/聊天手动审批 E2E 仍未做；P2 其余边界不变；无 schema 变更。
