package com.zhuli.assistant.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * zhuli Design System 设计令牌（BUX 基线）。
 *
 * 目标：所有页面共享同一套颜色/间距/圆角/触控尺寸语义，避免各屏散落 magic number。
 * 无障碍基线：触控目标 ≥ [Sizes.touchTargetMin]，正文对比度 ≥ [MIN_CONTRAST]。
 * 说明：本文件是设计令牌事实源；后续可据此生成 Material3 主题并逐屏替换。
 */
object ZhuliDesign {

    /** 间距梯度（dp）。 */
    object Spacing {
        val xs = 4.dp
        val sm = 8.dp
        val md = 12.dp
        val lg = 16.dp
        val xl = 24.dp
        val xxl = 32.dp
    }

    /** 圆角梯度（dp）。 */
    object Radius {
        val sm = 8.dp
        val md = 12.dp
        val lg = 16.dp
    }

    /** 尺寸约束。 */
    object Sizes {
        /** 最小触控目标（无障碍，≥48dp）。 */
        val touchTargetMin = 48.dp
        /** 列表卡片最小高度。 */
        val cardMinHeight = 64.dp
    }

    /** 语义色（浅色基线；深色主题后续按同一语义映射）。 */
    val Primary = Color(0xFF3D6CF0)
    val OnPrimary = Color(0xFFFFFFFF)
    val PrimaryContainer = Color(0xFFDDE3FF)
    val Surface = Color(0xFFFAFAFC)
    val SurfaceVariant = Color(0xFFEEF0F6)
    val OnSurface = Color(0xFF1B1B1F)
    val OnSurfaceVariant = Color(0xFF5A5F6A)
    val Outline = Color(0xFFC4C7D0)
    val Error = Color(0xFFB3261E)
    val Success = Color(0xFF2E7D32)
    val Warning = Color(0xFFB26A00)

    /** 小字对比度门槛（WCAG AA）。 */
    const val MIN_CONTRAST = 4.5
}