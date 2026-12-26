package com.zhuli.assistant.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.BuildConfig
import com.zhuli.assistant.core.model.capability.CapabilityRecord
import com.zhuli.assistant.core.model.capability.CapabilityState
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.inbox.InboxAssembler
import com.zhuli.assistant.core.model.inbox.InboxChannel
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.AppViewModel
import com.zhuli.assistant.ui.ProbeState
import com.zhuli.assistant.ui.UsageUi
import com.zhuli.assistant.ui.WorkbenchStatsUi
import com.zhuli.assistant.ui.AgentUiState
import com.zhuli.assistant.ui.components.EmptyState
import com.zhuli.assistant.ui.components.InfoCard
import com.zhuli.assistant.ui.components.InfoCardText
import com.zhuli.assistant.ui.components.SectionHeader
import com.zhuli.assistant.ui.components.StatTile
import com.zhuli.assistant.ui.theme.ZhuliDesign
import com.zhuli.assistant.ui.screens.AgentWorkbenchSection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WorkbenchScreen(
    state: AppUiState,
    onWriteProbe: () -> Unit,
    agentState: AgentUiState = AgentUiState(),
    onGoalChange: (String) -> Unit = {},
    onPlan: () -> Unit = {},
    onExecute: (String) -> Unit = {},
    onApprove: (String) -> Unit = {},
    onDeny: (String) -> Unit = {},
    onCancel: (String) -> Unit = {},
    onRefresh: () -> Unit = {},
    onClearMessage: () -> Unit = {},
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("screen_workbench"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("工作台", style = MaterialTheme.typography.headlineSmall) }

        when {
            state.booting -> item {
                Card(modifier = Modifier.fillMaxWidth().testTag("workbench_booting")) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("正在打开加密数据库…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            state.bootBlockedCode != null -> item {
                InfoCard(
                    title = "数据库未就绪",
                    modifier = Modifier.testTag("workbench_blocked"),
                ) {
                    Text(
                        "已按 fail-closed 停止打开数据库，未回退到明文。错误码：${state.bootBlockedCode}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            else -> {
                item {
                    InfoCard(
                        title = "本地数据库",
                        modifier = Modifier.testTag("workbench_db_status"),
                    ) {
                        Text(
                            "SQLCipher 加密已生效（已校验文件头不是明文 SQLite）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "schema v${state.schemaVersion} · 随机口令由 Android Keystore 包装；密钥不可用时阻塞而非回退",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item {
                    AgentWorkbenchSection(
                        state = agentState,
                        onGoalChange = onGoalChange,
                        onPlan = onPlan,
                        onExecute = onExecute,
                        onApprove = onApprove,
                        onDeny = onDeny,
                        onCancel = onCancel,
                        onRefresh = onRefresh,
                        onClearMessage = onClearMessage,
                    )
                }
                item { ProbeCard(state, onWriteProbe) }
                item { UsageCard(state.usage) }
                item { QueueStatusCard(state.workbench) }
                item { HealthStatusCard(state) }
                item { InboxOverviewCard(state) }
                item { AuditAndSourcesCard(state) }
                item {
                    InfoCardText(
                        title = "运行构建",
                        text = "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.BUILD_STAGE}\n" +
                            "Android SDK ${Build.VERSION.SDK_INT} · ${Build.MODEL}",
                    )
                }
                item { DiagnosticsCard(state.diagnosticCount, state.recentDiagnostics) }
                item { CapabilitiesCard(state.capabilities, state) }
            }
        }
    }
}

@Composable
private fun UsageCard(usage: UsageUi) {
    InfoCard(
        title = "API 用量与预算",
        modifier = Modifier.testTag("workbench_usage"),
    ) {
        val daily = if (usage.dailyLimitMicros > 0) AppViewModel.microsToYuanDisplay(usage.dailyLimitMicros) else "不限"
        val monthly = if (usage.monthlyLimitMicros > 0) AppViewModel.microsToYuanDisplay(usage.monthlyLimitMicros) else "不限"
        Text(
            "今日 ${AppViewModel.microsToYuanDisplay(usage.todayCostMicros)} / $daily · ${usage.todayRequests} 次请求",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "本月 ${AppViewModel.microsToYuanDisplay(usage.monthCostMicros)} / $monthly · ${usage.monthRequests} 次请求 · 累计 ${usage.totalRequests} 次",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (usage.lastRequestAt != null) {
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(usage.lastRequestAt))
            Text(
                "最近一次 API 请求：$time · ${if (usage.lastRequestSuccess == true) "成功" else "未成功"}（费用为本地估算，usage 缺失时按 token 估算并标记）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text("尚无 API 请求记录", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QueueStatusCard(stats: WorkbenchStatsUi) {
    InfoCard(title = "后台队列与状态", modifier = Modifier.testTag("workbench_queue")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            StatTile(label = "待处理", value = "${stats.jobPending}")
            StatTile(label = "运行中", value = "${stats.jobRunning}")
            StatTile(label = "重试等待", value = "${stats.jobRetryWait}")
            StatTile(label = "暂停", value = "${stats.jobPaused}")
        }
        Spacer(Modifier.height(ZhuliDesign.Spacing.sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            StatTile(label = "记忆事实", value = "${stats.memoryActiveFacts}")
            StatTile(label = "待审批", value = "${stats.pendingApprovals}")
            StatTile(label = "出网阻断", value = "${stats.blockedOutbound}")
        }
        Spacer(Modifier.height(ZhuliDesign.Spacing.sm))
        Text(
            "累计成功 ${stats.jobSucceeded} · 失败 ${stats.jobFailed}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HealthStatusCard(state: AppUiState) {
    InfoCard(title = "健康数据", modifier = Modifier.testTag("health_status")) {
        if (state.healthAvailability.isBlank()) {
            EmptyState(message = "健康数据未接入")
        } else {
            Text(state.healthAvailability, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "仅能力状态，未读取真实数据（需在设备 Health Connect 授权后接入）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InboxOverviewCard(state: AppUiState) {
    InfoCard(title = "信息箱概览", modifier = Modifier.testTag("inbox_overview")) {
        val timeline = state.sourceTimeline
        if (timeline.isNotEmpty()) {
            val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            timeline.take(10).forEach { item ->
                val time = formatter.format(Date(item.occurredAt))
                Text(
                    "${inboxChannelLabel(item.channel)} · ${item.canonicalKey} · $time",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            val byChannel = state.sourceSummary.byType.entries
                .groupingBy { InboxAssembler.channelOf(it.key) }
                .fold(0) { acc, entry -> acc + entry.value }
            if (byChannel.isEmpty() || byChannel.values.all { it == 0 }) {
                EmptyState(message = "暂无采集来源")
            } else {
                InboxChannel.entries.forEach { channel ->
                    val count = byChannel[channel] ?: 0
                    Text(
                        "${inboxChannelLabel(channel)}：$count 条",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

private fun inboxChannelLabel(channel: InboxChannel): String = when (channel) {
    InboxChannel.SMS -> "短信"
    InboxChannel.EMAIL -> "邮件"
    InboxChannel.SHARE -> "分享"
    InboxChannel.NOTIFICATION -> "通知"
    InboxChannel.API -> "接口"
    InboxChannel.SYSTEM -> "系统"
}

@Composable
private fun ProbeCard(state: AppUiState, onWriteProbe: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionHeader(title = "本地数据测试")
            Spacer(Modifier.height(8.dp))
            Text(
                "写入一条 LOCAL_PROBE 诊断事件并立即读回，用真实数据库验证“写得进、读得出”。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onWriteProbe,
                enabled = state.probe !is ProbeState.Running,
                modifier = Modifier.testTag("write_probe_button"),
            ) {
                Text(if (state.probe is ProbeState.Running) "写入并读回中…" else "写入并读回测试数据")
            }
            Spacer(Modifier.height(8.dp))
            val message = when (val probe = state.probe) {
                ProbeState.Idle -> "尚未运行。"
                ProbeState.Running -> "正在写入并读回…"
                is ProbeState.Succeeded -> "成功：LOCAL_PROBE #${probe.sequence} 已写入并读回。"
                is ProbeState.Failed -> "失败：${probe.code}"
            }
            Text(
                message,
                modifier = Modifier.testTag("probe_status"),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.probe is ProbeState.Failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
    }
}

@Composable
private fun DiagnosticsCard(count: Int, events: List<DiagnosticEvent>) {
    InfoCard(
        title = "诊断（仅元数据）",
        modifier = Modifier.testTag("workbench_diagnostics"),
    ) {
        Text(
            "共 $count 条 · 最近 ${events.size} 条；表结构没有正文/标题/消息列，属性经过白名单过滤。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (events.isEmpty()) {
            Text("暂无事件", style = MaterialTheme.typography.bodyMedium)
        } else {
            val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            events.forEach { event ->
                val attributes = if (event.attributes.isEmpty()) {
                    ""
                } else {
                    " · " + event.attributes.entries.joinToString(" ") { "${it.key}=${it.value}" }
                }
                Text(
                    "${formatter.format(Date(event.occurredAt))} · ${event.category}/${event.code} · ${event.severity}$attributes",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun CapabilitiesCard(capabilities: List<CapabilityRecord>, state: AppUiState) {
    InfoCard(title = "能力模块") {
        if (capabilities.isEmpty()) {
            Text("尚未注册任何能力模块", style = MaterialTheme.typography.bodyMedium)
        }
        capabilities.forEach { record ->
            val settingCount = state.settings.count { it.definition.ownerModuleId == record.manifest.id.value }
            val stateLabel = when (record.state) {
                CapabilityState.REGISTERED -> "已注册"
                CapabilityState.STARTED -> "已启动"
                CapabilityState.FAILED -> "启动失败（${record.failureCode ?: "UNKNOWN"}）"
                CapabilityState.STOPPED -> "已停止"
            }
            Text(
                "${record.manifest.displayName} · ${record.manifest.id.value}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "v${record.manifest.version} · $stateLabel · 设置 $settingCount 项",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}
