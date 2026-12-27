package com.zhuli.assistant.ui.screens

import com.zhuli.assistant.ui.components.accessibleClickable

import android.content.Context
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.BuildConfig
import com.zhuli.assistant.core.model.capability.CapabilityRecord
import com.zhuli.assistant.core.model.capability.CapabilityState
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.inbox.InboxChannel
import com.zhuli.assistant.core.model.inbox.InboxPagingPolicy
import com.zhuli.assistant.core.model.inbox.InboxProcessingStatus
import com.zhuli.assistant.inbox.InboxItemView
import com.zhuli.assistant.inbox.InboxSourceView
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
    onInboxIgnore: (List<String>) -> Unit = {},
    onInboxRestore: (List<String>) -> Unit = {},
    onInboxReprocess: (List<String>, Context) -> Unit = { _, _ -> },
    onInboxDelete: (String) -> Unit = {},
    onInboxDeleteCanonical: (String) -> Unit = {},
    onInboxClearMessage: () -> Unit = {},
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("screen_workbench"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "计划",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.testTag("workbench_title").semantics { heading() },
            )
        }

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
                item { ProbeCard(state, onWriteProbe) }
                item { UsageCard(state.usage) }
                item { QueueStatusCard(state.workbench) }
                item { HealthStatusCard(state) }
                item {
                    InboxOverviewCard(
                        state = state,
                        onIgnore = onInboxIgnore,
                        onRestore = onInboxRestore,
                        onReprocess = onInboxReprocess,
                        onDelete = onInboxDelete,
                        onDeleteCanonical = onInboxDeleteCanonical,
                        onClearMessage = onInboxClearMessage,
                    )
                }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InboxOverviewCard(
    state: AppUiState,
    onIgnore: (List<String>) -> Unit,
    onRestore: (List<String>) -> Unit,
    onReprocess: (List<String>, Context) -> Unit,
    onDelete: (String) -> Unit,
    onDeleteCanonical: (String) -> Unit,
    onClearMessage: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var channelFilter by rememberSaveable { mutableStateOf("ALL") }
    var statusFilter by rememberSaveable { mutableStateOf("ALL") }
    var visibleLimit by rememberSaveable { mutableStateOf(InboxPagingPolicy.PAGE_SIZE) }
    var batchMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDeleteCanonicalKey by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val items = state.inboxItems
    val channelCounts = items.groupingBy { it.channel }.eachCount()
    val channelOptions = listOf("ALL") + InboxChannel.entries
        .filter { (channelCounts[it] ?: 0) > 0 }
        .map { it.name }
    val statusOptions = listOf("ALL") + InboxProcessingStatus.entries.map { it.name }
    val needle = query.trim().lowercase(Locale.getDefault())
    val filtered = items.filter { item ->
        val channelOk = channelFilter == "ALL" || item.channel.name == channelFilter
        val statusOk = statusFilter == "ALL" || item.status.name == statusFilter
        val queryOk = needle.isEmpty() ||
            item.title.lowercase(Locale.getDefault()).contains(needle) ||
            item.preview.lowercase(Locale.getDefault()).contains(needle) ||
            item.canonicalKey.lowercase(Locale.getDefault()).contains(needle) ||
            item.sources.any {
                it.title.lowercase(Locale.getDefault()).contains(needle) ||
                    it.excerpt.lowercase(Locale.getDefault()).contains(needle)
            }
        channelOk && statusOk && queryOk
    }
    val selectedItems = filtered.filter { it.id in selectedIds }
    val selectedSourceIds = selectedItems.flatMap { it.evidenceSourceIds }.distinct()

    InfoCard(title = "信息箱", modifier = Modifier.testTag("inbox_overview")) {
        state.inboxMessage?.let { message ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("inbox_message")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                TextButton(onClick = onClearMessage) { Text("知道了") }
            }
            Spacer(Modifier.height(4.dp))
        }
        if (items.isEmpty()) {
            EmptyState(message = "暂无采集来源；开启来源并同步后可在这里查看、筛选和处理。")
        } else {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    visibleLimit = InboxPagingPolicy.PAGE_SIZE
                    selectedIds = emptySet()
                },
                label = { Text("搜索标题、正文或 canonicalKey") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("inbox_search"),
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("inbox_channel_filters"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                channelOptions.forEach { value ->
                    val channel = value.takeIf { it != "ALL" }?.let { InboxChannel.valueOf(it) }
                    FilterChip(
                        selected = channelFilter == value,
                        onClick = {
                            channelFilter = value
                            visibleLimit = InboxPagingPolicy.PAGE_SIZE
                            selectedIds = emptySet()
                        },
                        label = {
                            Text(
                                if (channel == null) "全部 ${items.size}"
                                else "${inboxChannelLabel(channel)} ${channelCounts[channel] ?: 0}",
                            )
                        },
                        modifier = Modifier.testTag("inbox_filter_channel_$value"),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("inbox_status_filters"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                statusOptions.forEach { value ->
                    val status = value.takeIf { it != "ALL" }?.let { InboxProcessingStatus.valueOf(it) }
                    FilterChip(
                        selected = statusFilter == value,
                        onClick = {
                            statusFilter = value
                            visibleLimit = InboxPagingPolicy.PAGE_SIZE
                            selectedIds = emptySet()
                        },
                        label = { Text(if (status == null) "全部状态" else inboxStatusLabel(status)) },
                        modifier = Modifier.testTag("inbox_filter_status_$value"),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "显示 ${filtered.size.coerceAtMost(visibleLimit)} / 符合 ${filtered.size} / 共 ${items.size} 项" +
                    " · 来源最多加载最近 $MAX_INBOX_SOURCES 条、任务最近 $MAX_INBOX_JOBS 条",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("inbox_count"),
            )
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = {
                        batchMode = !batchMode
                        selectedIds = emptySet()
                    },
                    modifier = Modifier.testTag("inbox_batch_toggle"),
                ) {
                    Text(if (batchMode) "退出批量" else "批量选择")
                }
                if (batchMode) {
                    Text(
                        "已选 ${selectedItems.size} 项",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.testTag("inbox_batch_count"),
                    )
                    TextButton(
                        onClick = { selectedIds = filtered.map { it.id }.toSet() },
                        enabled = filtered.isNotEmpty(),
                        modifier = Modifier.testTag("inbox_batch_select_all"),
                    ) {
                        Text("全选当前")
                    }
                    OutlinedButton(
                        onClick = {
                            onIgnore(selectedSourceIds)
                            selectedIds = emptySet()
                            batchMode = false
                        },
                        enabled = selectedSourceIds.isNotEmpty(),
                        modifier = Modifier.testTag("inbox_batch_ignore"),
                    ) {
                        Text("忽略所选")
                    }
                    OutlinedButton(
                        onClick = {
                            onRestore(selectedSourceIds)
                            selectedIds = emptySet()
                            batchMode = false
                        },
                        enabled = selectedSourceIds.isNotEmpty(),
                        modifier = Modifier.testTag("inbox_batch_restore"),
                    ) {
                        Text("恢复所选")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            if (filtered.isEmpty()) {
                Text(
                    "没有符合当前搜索/筛选条件的信息。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                filtered.take(visibleLimit).forEach { item ->
                    InboxItemRow(
                        item = item,
                        expanded = expandedId == item.id,
                        confirmDeleteId = confirmDeleteId,
                        showSelect = batchMode,
                        selected = item.id in selectedIds,
                        onToggleSelect = {
                            selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                        },
                        onToggle = {
                            expandedId = if (expandedId == item.id) null else item.id
                            confirmDeleteId = null
                            confirmDeleteCanonicalKey = null
                        },
                        onIgnore = { onIgnore(item.evidenceSourceIds) },
                        onRestore = { onRestore(item.evidenceSourceIds) },
                        onReprocess = { onReprocess(item.evidenceSourceIds, context) },
                        onRequestDelete = { confirmDeleteId = it },
                        onConfirmDelete = {
                            onDelete(it)
                            confirmDeleteId = null
                        },
                        onCancelDelete = { confirmDeleteId = null },
                        confirmDeleteCanonical = confirmDeleteCanonicalKey == item.canonicalKey,
                        onRequestDeleteCanonical = { confirmDeleteCanonicalKey = it },
                        onConfirmDeleteCanonical = {
                            onDeleteCanonical(it)
                            confirmDeleteCanonicalKey = null
                        },
                        onCancelDeleteCanonical = { confirmDeleteCanonicalKey = null },
                    )
                }
                if (filtered.size > visibleLimit) {
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { visibleLimit = InboxPagingPolicy.nextLimit(visibleLimit, filtered.size) },
                        modifier = Modifier.fillMaxWidth().testTag("inbox_load_more"),
                    ) {
                        Text("显示更多（剩余 ${filtered.size - visibleLimit} 项）")
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxItemRow(
    item: InboxItemView,
    expanded: Boolean,
    confirmDeleteId: String?,
    showSelect: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onToggle: () -> Unit,
    onIgnore: () -> Unit,
    onRestore: () -> Unit,
    onReprocess: () -> Unit,
    onRequestDelete: (String) -> Unit,
    onConfirmDelete: (String) -> Unit,
    onCancelDelete: () -> Unit,
    confirmDeleteCanonical: Boolean = false,
    onRequestDeleteCanonical: (String) -> Unit = {},
    onConfirmDeleteCanonical: (String) -> Unit = {},
    onCancelDeleteCanonical: () -> Unit = {},
) {
    val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        // 只让条目摘要区域可点击，展开的证据与操作不放在 clickable 语义合并容器内。
        Row(verticalAlignment = Alignment.Top) {
            if (showSelect) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onToggleSelect() },
                    modifier = Modifier.testTag("inbox_item_${item.id}_select"),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .accessibleClickable(onClickLabel = "展开或收起信息箱条目") { onToggle() }
                    .testTag("inbox_item_${item.id}"),
            ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    inboxStatusLabel(item.status),
                    style = MaterialTheme.typography.labelSmall,
                    color = inboxStatusColor(item.status),
                    modifier = Modifier.testTag("inbox_status_${item.id}"),
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                "${inboxChannelLabel(item.channel)} · ${formatter.format(Date(item.occurredAt))} · " +
                    "${item.sourceCount} 个来源 / 共 ${item.evidenceCount} 次",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                item.canonicalKey,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.preview.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    item.preview,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                )
            }
            Text(
                if (expanded) "点击收起详情" else "点击展开详情与操作",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            }
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            Text("证据来源", style = MaterialTheme.typography.labelLarge)
            item.sources.forEach { source ->
                InboxSourceEvidence(
                    source = source,
                    confirmDelete = confirmDeleteId == source.sourceId,
                    onRequestDelete = { onRequestDelete(source.sourceId) },
                    onConfirmDelete = { onConfirmDelete(source.sourceId) },
                    onCancelDelete = onCancelDelete,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.userIgnored) {
                    OutlinedButton(
                        onClick = onRestore,
                        modifier = Modifier.testTag("inbox_restore_${item.id}"),
                    ) { Text("恢复显示") }
                } else {
                    OutlinedButton(
                        onClick = onIgnore,
                        modifier = Modifier.testTag("inbox_ignore_${item.id}"),
                    ) { Text("忽略") }
                }
                Button(
                    onClick = onReprocess,
                    modifier = Modifier.testTag("inbox_reprocess_${item.id}"),
                ) { Text("重新处理") }
            }
            if (confirmDeleteCanonical) {
                Text(
                    "将删除整条事件的全部 ${item.sourceCount} 个来源（清空正文并保留墓碑、记忆证据级联失效），不可恢复展示。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onConfirmDeleteCanonical(item.canonicalKey) },
                        modifier = Modifier.testTag("inbox_delete_canonical_confirm_${item.id}"),
                    ) { Text("确认删除整条") }
                    TextButton(
                        onClick = onCancelDeleteCanonical,
                        modifier = Modifier.testTag("inbox_delete_canonical_cancel_${item.id}"),
                    ) { Text("取消") }
                }
            } else {
                TextButton(
                    onClick = { onRequestDeleteCanonical(item.canonicalKey) },
                    modifier = Modifier.testTag("inbox_delete_canonical_${item.id}"),
                ) { Text("删除整条事件") }
            }
            if (item.userIgnored) {
                Text(
                    "已忽略：原始来源、正文与记忆证据仍保留；恢复显示不会自动调用模型。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun InboxSourceEvidence(
    source: InboxSourceView,
    confirmDelete: Boolean,
    onRequestDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
) {
    val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp)
            .testTag("inbox_source_${source.sourceId}"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${source.title} · ${inboxStatusLabel(source.status)}",
                style = MaterialTheme.typography.bodySmall,
                color = inboxStatusColor(source.status),
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "${inboxChannelLabel(source.channel)} · ${source.sourceType} · ${formatter.format(Date(source.occurredAt))}" +
                (source.originPackage?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (source.excerpt.isNotBlank()) {
            Text(
                source.excerpt,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("inbox_source_excerpt_${source.sourceId}"),
            )
        }
        if (confirmDelete) {
            Text(
                "确认删除该来源？正文将被清空并保留墓碑，相关记忆证据会立即级联失效；不可撤销恢复正文。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onConfirmDelete,
                    modifier = Modifier.testTag("inbox_delete_confirm_${source.sourceId}"),
                ) { Text("确认删除") }
                TextButton(onClick = onCancelDelete) { Text("取消") }
            }
        } else {
            TextButton(
                onClick = onRequestDelete,
                modifier = Modifier.testTag("inbox_delete_request_${source.sourceId}"),
            ) { Text("删除来源") }
        }
    }
}

private fun inboxStatusLabel(status: InboxProcessingStatus): String = when (status) {
    InboxProcessingStatus.PENDING -> "待处理"
    InboxProcessingStatus.PROCESSED -> "已处理"
    InboxProcessingStatus.FAILED -> "处理失败"
    InboxProcessingStatus.IGNORED -> "已忽略"
}

@Composable
private fun inboxStatusColor(status: InboxProcessingStatus): Color = when (status) {
    InboxProcessingStatus.PENDING -> MaterialTheme.colorScheme.primary
    InboxProcessingStatus.PROCESSED -> ZhuliDesign.Success
    InboxProcessingStatus.FAILED -> MaterialTheme.colorScheme.error
    InboxProcessingStatus.IGNORED -> MaterialTheme.colorScheme.onSurfaceVariant
}

private const val MAX_INBOX_SOURCES: Int = 200
private const val MAX_INBOX_JOBS: Int = 500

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
