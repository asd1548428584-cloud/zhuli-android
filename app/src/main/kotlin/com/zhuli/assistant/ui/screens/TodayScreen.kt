package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.core.model.inbox.InboxChannel
import com.zhuli.assistant.core.model.inbox.InboxProcessingStatus
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.AppViewModel
import com.zhuli.assistant.ui.ParcelUi
import com.zhuli.assistant.ui.components.EmptyState
import com.zhuli.assistant.ui.components.InfoCard
import com.zhuli.assistant.ui.components.ScreenLoading
import com.zhuli.assistant.ui.components.SectionHeader
import com.zhuli.assistant.ui.components.StatTile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TodayScreen(state: AppUiState, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("today_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.bootBlockedCode != null) {
            item {
                InfoCard(title = "今日暂不可用", modifier = Modifier.testTag("today_error")) {
                    Text(
                        "数据库未就绪，已按 fail-closed 停止加载：${state.bootBlockedCode}",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        } else if (state.booting) {
            item { ScreenLoading(message = "加载中…") }
        } else {
            item { SectionHeader(title = "今日概览") }
            item { TodayUsageCard(state) }
            item { TodayHealthCard(state) }
            item { TodayRemindersCard(state) }
            item { TodayInboxCard(state) }
            item { TodayParcelsCard(state) }
            item { TodayQueueCard(state) }
        }
    }
}

@Composable
private fun TodayUsageCard(state: AppUiState) {
    InfoCard(title = "今日用量与预算", modifier = Modifier.testTag("today_usage")) {
        val usage = state.usage
        Text(
            "今日请求次数：${usage.todayRequests} 次",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "今日花费：${AppViewModel.microsToYuanDisplay(usage.todayCostMicros)}",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (usage.dailyLimitMicros > 0) {
            Spacer(Modifier.height(4.dp))
            Text(
                "今日预算上限：${AppViewModel.microsToYuanDisplay(usage.dailyLimitMicros)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TodayHealthCard(state: AppUiState) {
    InfoCard(title = "健康数据", modifier = Modifier.testTag("today_health")) {
        if (state.healthAvailability.isNotBlank()) {
            Text(state.healthAvailability, style = MaterialTheme.typography.bodyMedium)
        } else {
            EmptyState(message = "健康数据未接入")
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "：仅能力状态，未授权不读取真实数据",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TodayRemindersCard(state: AppUiState) {
    InfoCard(title = "今日提醒", modifier = Modifier.testTag("today_reminders")) {
        val reminders = state.todayReminders
        if (reminders.isEmpty()) {
            EmptyState(message = "今日暂无提醒")
        } else {
            val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
            reminders.take(10).forEach { reminder ->
                Text(
                    "${reminder.title} · ${formatter.format(Date(reminder.triggerAtMillis))} · ${reminder.status}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun TodayInboxCard(state: AppUiState) {
    InfoCard(title = "信息箱", modifier = Modifier.testTag("today_inbox")) {
        val timeline = state.inboxItems.sortedByDescending { it.occurredAt }.take(5)
        if (timeline.isEmpty()) {
            EmptyState(message = "暂无采集来源")
        } else {
            val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            timeline.forEach { item ->
                Column {
                    Text(
                        "${todayChannelLabel(item.channel)} · ${item.title}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "${formatter.format(Date(item.occurredAt))} · ${item.sourceCount} 个来源 / 共 ${item.evidenceCount} 次 · ${todayInboxStatusLabel(item.status)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun todayInboxStatusLabel(status: InboxProcessingStatus): String = when (status) {
    InboxProcessingStatus.PENDING -> "待处理"
    InboxProcessingStatus.PROCESSED -> "已处理"
    InboxProcessingStatus.FAILED -> "处理失败"
    InboxProcessingStatus.IGNORED -> "已忽略"
}

@Composable
private fun TodayParcelsCard(state: AppUiState) {
    InfoCard(title = "快递", modifier = Modifier.testTag("today_parcels")) {
        val parcels = state.parcels
        Text(
            "仅识别运单号并按本地来源归并，未接入官方物流轨迹。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            com.zhuli.assistant.parcel.ParcelTrackingRouter.boundaryText(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("today_parcels_boundary"),
        )
        Spacer(Modifier.height(4.dp))
        if (parcels.isEmpty()) {
            EmptyState(message = "暂无快递")
        } else {
            val formatter = SimpleDateFormat("MM-dd", Locale.getDefault())
            parcels.take(10).forEach { parcel ->
                Column {
                    Text(
                        "${parcel.carrier} · ${parcel.trackingNumber}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "${parcel.latestStatus} · 共${parcel.eventCount}次 · ${formatter.format(Date(parcel.updatedAtMillis))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun TodayQueueCard(state: AppUiState) {
    InfoCard(title = "后台队列", modifier = Modifier.testTag("today_queue")) {
        val stats = state.workbench
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            StatTile(label = "待处理", value = "${stats.jobPending}")
            StatTile(label = "运行中", value = "${stats.jobRunning}")
            StatTile(label = "重试等待", value = "${stats.jobRetryWait}")
            StatTile(label = "累计成功", value = "${stats.jobSucceeded}")
        }
    }
}

private fun todayChannelLabel(channel: InboxChannel): String = when (channel) {
    InboxChannel.SMS -> "短信"
    InboxChannel.EMAIL -> "邮件"
    InboxChannel.SHARE -> "分享"
    InboxChannel.NOTIFICATION -> "通知"
    InboxChannel.API -> "接口"
    InboxChannel.SYSTEM -> "系统"
}
