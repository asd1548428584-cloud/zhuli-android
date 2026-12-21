package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.components.InfoCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 工作台：来源汇总 + EgressGateway 审计摘要。只展示无正文字段。 */
@Composable
fun AuditAndSourcesCard(state: AppUiState) {
    InfoCard(
        title = "采集与出网审计",
        modifier = Modifier.testTag("workbench_audit"),
    ) {
        val byType = state.sourceSummary.byType.entries.joinToString(" · ") { "${sourceLabel(it.key)} ${it.value}" }
        Text(
            "本地有效来源 ${state.sourceSummary.totalActive} 条" + if (byType.isEmpty()) "" else "（$byType）",
            style = MaterialTheme.typography.bodyMedium,
        )
        val lastSource = state.sourceSummary.latestAt
        if (lastSource != null) {
            Text(
                "最近一次采集：${SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(lastSource))}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "出网审计：累计阻断 ${state.blockedAuditCount} 次 · 最近记录 ${state.recentAudits.size} 条；审计只含用途/结构/计数/固定原因码，不含正文/密钥。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.recentAudits.isEmpty()) {
            Text("尚无经 EgressGateway 的请求审计记录", style = MaterialTheme.typography.bodySmall)
        } else {
            val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            state.recentAudits.forEach { audit ->
                val verdict = if (audit.allowed) "ALLOWED" else "BLOCKED:${audit.blockedReason ?: "UNKNOWN"}"
                Text(
                    "${formatter.format(Date(audit.recordedAt))} · ${audit.purpose} · ${audit.providerId}/${audit.modelId} · $verdict · " +
                        "scanned=${audit.scannedStringFields} redacted=${audit.redactedStringFields} bytes=${audit.scannedBytes}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
