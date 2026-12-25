# zhuli 设计令牌（BUX）

代码事实源：`app/src/main/kotlin/com/zhuli/assistant/ui/theme/ZhuliDesign.kt`。

## 间距（dp）
xs=4 · sm=8 · md=12 · lg=16 · xl=24 · xxl=32

## 圆角（dp）
sm=8 · md=12 · lg=16

## 尺寸
- 触控目标最小 `48dp`（无障碍，A26）
- 列表卡片最小高 `64dp`

## 语义色（浅色基线）
| 语义 | 值 |
|---|---|
| Primary | `#3D6CF0` |
| OnPrimary | `#FFFFFF` |
| PrimaryContainer | `#DDE3FF` |
| Surface | `#FAFAFC` |
| SurfaceVariant | `#EEF0F6` |
| OnSurface | `#1B1B1F` |
| OnSurfaceVariant | `#5A5F6A` |
| Outline | `#C4C7D0` |
| Error | `#B3261E` |
| Success | `#2E7D32` |
| Warning | `#B26A00` |

## 无障碍门槛
- 小字对比度 ≥ 4.5:1（WCAG AA）。
- 字体缩放不截断核心操作；TalkBack 关键流程可用。

## 排版
沿用 Material3 `typography`（headlineSmall/titleLarge/titleMedium/bodyMedium/bodySmall），组件层不得自定义字号，除非在令牌层新增并评审。