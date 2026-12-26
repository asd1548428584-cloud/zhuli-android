package com.zhuli.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/**
 * 全局设计主题（A25 Design System 应用）。
 *
 * 语义色统一来自 [ZhuliDesign]，深浅两套仅做简单映射/反转，保证可读性。
 * typography 使用 Compose Material3 默认 [androidx.compose.material3.Typography]。
 */
private val ZhuliLightColorScheme = lightColorScheme(
    primary = ZhuliDesign.Primary,
    onPrimary = ZhuliDesign.OnPrimary,
    primaryContainer = ZhuliDesign.PrimaryContainer,
    onPrimaryContainer = ZhuliDesign.OnSurface,
    background = ZhuliDesign.Surface,
    onBackground = ZhuliDesign.OnSurface,
    surface = ZhuliDesign.Surface,
    onSurface = ZhuliDesign.OnSurface,
    surfaceVariant = ZhuliDesign.SurfaceVariant,
    onSurfaceVariant = ZhuliDesign.OnSurfaceVariant,
    outline = ZhuliDesign.Outline,
    error = ZhuliDesign.Error,
)

private val ZhuliDarkColorScheme = darkColorScheme(
    primary = ZhuliDesign.Primary,
    onPrimary = ZhuliDesign.OnPrimary,
    primaryContainer = ZhuliDesign.OnSurface,
    onPrimaryContainer = ZhuliDesign.PrimaryContainer,
    background = ZhuliDesign.OnSurface,
    onBackground = ZhuliDesign.Surface,
    surface = ZhuliDesign.OnSurface,
    onSurface = ZhuliDesign.Surface,
    surfaceVariant = ZhuliDesign.OnSurfaceVariant,
    onSurfaceVariant = ZhuliDesign.SurfaceVariant,
    outline = ZhuliDesign.Outline,
    error = ZhuliDesign.Error,
)

@Composable
fun ZhuliTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) ZhuliDarkColorScheme else ZhuliLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = androidx.compose.material3.Typography(),
        content = content
    )
}