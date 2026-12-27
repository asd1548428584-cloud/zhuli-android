package com.zhuli.assistant.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

/**
 * P7：自定义可点击元素的统一无障碍入口。
 *
 * - 默认 `Role.Button`，让 TalkBack 将入口读作按钮；
 * - [onClickLabel] 说明操作用途（例如「打开来源链接」）；
 * - `minimumInteractiveComponentSize` 在视觉尺寸不变的前提下保证至少 48dp 触控目标。
 */
fun Modifier.accessibleClickable(
    onClickLabel: String? = null,
    role: Role = Role.Button,
    onClick: () -> Unit,
): Modifier = this
    .clickable(role = role, onClickLabel = onClickLabel, onClick = onClick)
    .minimumInteractiveComponentSize()
