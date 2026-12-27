package com.zhuli.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.ui.theme.ZhuliDesign

/**
 * P7-C1：逐屏通用状态组件（加载 / 错误 / 离线提示），全部走 ZhuliDesign 间距与 MaterialTheme 语义色。
 *
 * 约定：
 * - 只展示固定文案与固定码，不拼异常信息；
 * - 加载/错误文本带 Polite liveRegion，读屏可在状态变化时播报；
 * - 文案保持简短，作为页面顶部/主体区的统一占位，不再各屏各写一套样式。
 */
@Composable
fun ScreenLoading(
    message: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("screen_loading")
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(ZhuliDesign.Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(ZhuliDesign.Spacing.md))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun ScreenError(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    retryLabel: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("screen_error")
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.padding(ZhuliDesign.Spacing.lg)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(ZhuliDesign.Spacing.xs))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (retryLabel != null && onRetry != null) {
                Spacer(Modifier.height(ZhuliDesign.Spacing.sm))
                Button(
                    onClick = onRetry,
                    modifier = Modifier.testTag("screen_error_retry"),
                ) { Text(retryLabel) }
            }
        }
    }
}

/** 顶部横幅：离线/权限不足/降级等非阻断提示（不阻挡页面主体，可由页面按需放顶部）。 */
@Composable
fun ScreenNoticeBanner(
    message: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    val container = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    val content = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("screen_notice_banner")
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = container,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = content,
            textAlign = TextAlign.Start,
            modifier = Modifier.padding(
                horizontal = ZhuliDesign.Spacing.lg,
                vertical = ZhuliDesign.Spacing.sm,
            ),
        )
    }
}
