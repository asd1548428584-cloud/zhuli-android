# BUX 基线（Design System + 信息架构）· 验证记录（2026-12-25）

## 交付
- 设计文档（`docs/design/`）：
  - `INFORMATION_ARCHITECTURE.md`（四主入口 对话/今日/计划/记忆 + 设置中心 + 全局状态语义）
  - `DESIGN_TOKENS.md`（间距/圆角/尺寸/语义色/无障碍门槛）
  - `SCREEN_ACCEPTANCE.md`（逐屏验收清单：四态/触控≥48dp/对比度/TalkBack）
  - `USER_FLOWS.md`（首用/工具/审批/采集/自动记忆/取消重启/提醒/备份/GUI 流程）
- 代码事实源：
  - `app/ui/theme/ZhuliDesign.kt`：设计令牌（Spacing/Radius/Sizes/语义色/MIN_CONTRAST=4.5）。
  - `app/ui/components/StatTile.kt`：统一“数值+标签”组件。
  - `WorkbenchScreen.QueueStatusCard` 改用 `StatTile` + `ZhuliDesign.Spacing`（真实使用，非仅 Markdown）。

## 验证
- `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` → BUILD SUCCESSFUL；lint 0 errors / 17 warnings（既有）。

## 边界（BUX 仍 PARTIAL）
- 仅建立**设计系统基线 + 一个真实组件**并从工作台接入；全站 MaterialTheme 应用、四主入口信息架构重排、其余页面逐屏按令牌重做尚未完成（A25/A26 仍为部分）。