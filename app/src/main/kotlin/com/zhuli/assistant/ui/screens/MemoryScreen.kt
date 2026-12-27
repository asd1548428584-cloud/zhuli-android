package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.ui.MemoryCandidateUi
import com.zhuli.assistant.ui.MemoryFactUi
import com.zhuli.assistant.ui.MemorySearchResultUi
import com.zhuli.assistant.ui.MemoryUiState
import com.zhuli.assistant.ui.components.EmptyState
import com.zhuli.assistant.ui.components.SectionHeader

/**
 * 记忆管理页（A4/A5）：状态摘要、检索、候选接受/拒绝、事实纠正/删除。
 * 全部文本中文；不显示 API Key；证据只显示已存的安全摘要。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryScreen(
    state: MemoryUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onExtractLatest: () -> Unit,
    onRebuildEmbeddings: () -> Unit,
    onAcceptCandidate: (String) -> Unit,
    onRejectCandidate: (String) -> Unit,
    onCorrectFact: (String, String) -> Unit,
    onDeleteFact: (String) -> Unit,
    onDeleteFacts: (Set<String>) -> Unit,
    onRequestBatchPurge: (Set<String>) -> Unit,
    onConfirmBatchPurge: () -> Unit,
    onCancelBatchPurge: () -> Unit,
    onPurgeFact: (String) -> Unit,
    onConfirmPurge: () -> Unit,
    onCancelPurge: () -> Unit,
    onClearMessage: () -> Unit,
) {
    val editing = remember { mutableStateMapOf<String, String>() }
    // 0=未选择，1=批量软删除（仅 ACTIVE），2=批量彻底清理（仅 DELETED）。
    val batchMode = remember { mutableStateOf(0) }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val confirmBatch = remember { mutableStateOf(false) }
    val visibleFacts = state.facts.take(50)
    val activeFacts = visibleFacts.filter { it.status == "ACTIVE" }
    val deletedFacts = visibleFacts.filter { it.status == "DELETED" }
    val selectedActiveIds = activeFacts.filter { selected[it.id] == true }.map { it.id }.toSet()
    val selectedDeletedIds = deletedFacts.filter { selected[it.id] == true }.map { it.id }.toSet()
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("screen_memory"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        item { MemoryHeader(state) }

        item { MemorySearchBar(state, onQueryChange, onSearch) }

        if (state.message != null) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.message!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("memory_message")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    TextButton(onClick = onClearMessage) {
                        Text("清除")
                    }
                }
            }
        }

        item { MemoryActionsRow(state, onExtractLatest, onRebuildEmbeddings) }

        if (state.searchResults.isNotEmpty()) {
            item { SectionHeader(title = "检索结果", subtitle = "共 ${state.searchResults.size} 条") }
            items(state.searchResults, key = { "search_${it.memoryId}" }) { result ->
                SearchResultCard(result)
            }
        }

        if (state.candidates.isNotEmpty()) {
            item { SectionHeader(title = "待确认候选", subtitle = "共 ${state.candidates.size} 条") }
            items(state.candidates, key = { "candidate_${it.id}" }) { candidate ->
                CandidateCard(
                    candidate = candidate,
                    busy = state.busy,
                    onAccept = { onAcceptCandidate(candidate.id) },
                    onReject = { onRejectCandidate(candidate.id) },
                )
            }
        }

        item { SectionHeader(title = "事实管理", subtitle = "共 ${state.facts.size} 条，最多展示 50 条") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        onClick = {
                            batchMode.value = if (batchMode.value == 1) 0 else 1
                            selected.clear()
                            confirmBatch.value = false
                        },
                        enabled = !state.busy,
                        modifier = Modifier.testTag("memory_batch_toggle"),
                    ) {
                        Text(if (batchMode.value == 1) "退出批量" else "批量选择")
                    }
                    if (deletedFacts.isNotEmpty() || batchMode.value == 2) {
                        TextButton(
                            onClick = {
                                batchMode.value = if (batchMode.value == 2) 0 else 2
                                selected.clear()
                                confirmBatch.value = false
                            },
                            enabled = !state.busy,
                            modifier = Modifier.testTag("memory_batch_purge_toggle"),
                        ) {
                            Text(if (batchMode.value == 2) "退出清理" else "清理已删除")
                        }
                    }
                }
                if (batchMode.value == 1) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "已选 ${selectedActiveIds.size} 条",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.testTag("memory_batch_count"),
                        )
                        TextButton(
                            onClick = { activeFacts.forEach { selected[it.id] = true } },
                            enabled = !state.busy && activeFacts.isNotEmpty(),
                            modifier = Modifier.testTag("memory_batch_select_all"),
                        ) {
                            Text("全选")
                        }
                        OutlinedButton(
                            onClick = { confirmBatch.value = true },
                            enabled = !state.busy && selectedActiveIds.isNotEmpty(),
                            modifier = Modifier.testTag("memory_batch_delete"),
                        ) {
                            Text("删除所选")
                        }
                    }
                }
                if (batchMode.value == 2) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "已选 ${selectedDeletedIds.size} 条",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.testTag("memory_batch_purge_count"),
                        )
                        TextButton(
                            onClick = { deletedFacts.forEach { selected[it.id] = true } },
                            enabled = !state.busy && deletedFacts.isNotEmpty(),
                            modifier = Modifier.testTag("memory_batch_purge_select_all"),
                        ) {
                            Text("全选")
                        }
                        OutlinedButton(
                            onClick = {
                                if (selectedDeletedIds.isNotEmpty()) onRequestBatchPurge(selectedDeletedIds)
                            },
                            enabled = !state.busy && selectedDeletedIds.isNotEmpty(),
                            modifier = Modifier.testTag("memory_batch_purge_request"),
                        ) {
                            Text("彻底清理所选")
                        }
                    }
                }
            }
        }
        if (state.facts.isEmpty()) {
            item {
                EmptyState(
                    message = "还没有记忆事实。可点「从最新来源抽取」生成候选，或等待来源采集后抽取。",
                )
            }
        }
        items(state.facts.take(50), key = { "fact_${it.id}" }) { fact ->
            FactCard(
                fact = fact,
                editingValue = editing[fact.id].orEmpty(),
                onEditChange = { editing[fact.id] = it },
                onSaveCorrection = {
                    onCorrectFact(fact.id, editing[fact.id].orEmpty())
                    editing.remove(fact.id)
                },
                isEditing = editing.containsKey(fact.id),
                onCancelCorrection = { editing.remove(fact.id) },
                onDelete = { onDeleteFact(fact.id) },
                showSelect = (batchMode.value == 1 && fact.status == "ACTIVE") ||
                    (batchMode.value == 2 && fact.status == "DELETED"),
                selected = selected[fact.id] == true,
                onToggleSelect = { selected[fact.id] = !(selected[fact.id] ?: false) },
                onPurge = { onPurgeFact(fact.id) },
                busy = state.busy,
            )
        }
        }

        state.pendingPurge?.let { pending ->
            AlertDialog(
                onDismissRequest = onCancelPurge,
                title = { Text("彻底删除这条记忆？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "此操作不可恢复。将永久删除该事实，以及关联的 " +
                                "${pending.evidenceCount} 条证据、${pending.revisionCount} 条修订和 " +
                                "${pending.embeddingCount} 条向量索引。",
                        )
                        Text(
                            "仅已软删除（墓碑）的记忆可执行；点「取消」不会改动任何数据。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = onConfirmPurge,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("memory_purge_confirm"),
                    ) {
                        Text("确认彻底删除")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = onCancelPurge,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("memory_purge_cancel"),
                    ) {
                        Text("取消")
                    }
                },
            )
        }

        state.pendingBatchPurge?.let { pending ->
            AlertDialog(
                onDismissRequest = onCancelBatchPurge,
                title = { Text("彻底清理所选记忆？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "此操作不可恢复。将永久删除 ${pending.factIds.size} 条已删除记忆，以及关联的 " +
                                "${pending.evidenceCount} 条证据、${pending.revisionCount} 条修订和 " +
                                "${pending.embeddingCount} 条向量索引。",
                        )
                        Text(
                            "仅已软删除（墓碑）的记忆会执行；点「取消」不会改动任何数据。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            batchMode.value = 0
                            selected.clear()
                            onConfirmBatchPurge()
                        },
                        enabled = !state.busy,
                        modifier = Modifier.testTag("memory_batch_purge_confirm"),
                    ) {
                        Text("确认彻底清理")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = onCancelBatchPurge,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("memory_batch_purge_cancel"),
                    ) {
                        Text("取消")
                    }
                },
            )
        }

        if (confirmBatch.value) {
            AlertDialog(
                onDismissRequest = { confirmBatch.value = false },
                title = { Text("批量删除所选记忆？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "将把 ${selectedActiveIds.size} 条有效记忆标记为已删除（墓碑），" +
                                "并分别写入一条删除修订。",
                        )
                        Text(
                            "证据与修订历史会保留，不会执行彻底清理；请确认所选事实。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val ids = selectedActiveIds
                            confirmBatch.value = false
                            batchMode.value = 0
                            selected.clear()
                            if (ids.isNotEmpty()) onDeleteFacts(ids)
                        },
                        enabled = !state.busy && selectedActiveIds.isNotEmpty(),
                        modifier = Modifier.testTag("memory_batch_confirm"),
                    ) {
                        Text("确认批量删除")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { confirmBatch.value = false },
                        enabled = !state.busy,
                        modifier = Modifier.testTag("memory_batch_cancel"),
                    ) {
                        Text("取消")
                    }
                },
            )
        }
    }
}

@Composable
private fun MemoryHeader(state: MemoryUiState) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            "记忆",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.testTag("memory_title").semantics { heading() },
        )
        Text(
            buildString {
                append("事实 ${state.facts.count { it.status == "ACTIVE" }} · 候选 ${state.candidates.count { it.status == "CANDIDATE" }} · 来源 ${state.sources.size}")
                append('\n')
                append(state.embeddingSummary)
                if (state.providerConfigured) {
                    append(" · 模型：${state.providerLabel}")
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.unavailableReason != null) {
            Text(
                friendlyMemoryError(state.unavailableReason),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun MemorySearchBar(state: MemoryUiState, onQueryChange: (String) -> Unit, onSearch: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onQueryChange,
            enabled = !state.busy,
            singleLine = false,
            maxLines = 2,
            placeholder = { Text("输入关键词检索记忆…") },
            modifier = Modifier
                .weight(1f)
                .testTag("memory_search_input"),
        )
        Spacer(Modifier.padding(horizontal = 8.dp))
        OutlinedButton(
            onClick = onSearch,
            enabled = !state.busy,
            modifier = Modifier.testTag("memory_search_button"),
        ) {
            Text("检索")
        }
    }
}

@Composable
private fun MemoryActionsRow(
    state: MemoryUiState,
    onExtractLatest: () -> Unit,
    onRebuildEmbeddings: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onExtractLatest,
            enabled = state.providerConfigured && !state.busy,
            modifier = Modifier
                .weight(1f)
                .testTag("memory_extract_button"),
        ) {
            Text("从最新来源抽取")
        }
        OutlinedButton(
            onClick = onRebuildEmbeddings,
            enabled = state.providerConfigured && !state.busy,
            modifier = Modifier
                .weight(1f)
                .testTag("memory_rebuild_embedding_button"),
        ) {
            Text("重建 Embedding 索引")
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SearchResultCard(result: MemorySearchResultUi) {
    Card(modifier = Modifier.fillMaxWidth().testTag("memory_result_${result.memoryId}")) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "${result.subjectName ?: "用户"}｜${result.predicate}：${result.value}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "${result.memoryType} · 置信度 ${"%.2f".format(result.confidence)} · ${statusLabel(result.status)} · 相关度 ${"%.2f".format(result.score)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (result.evidenceCount > 0) {
                Text("证据 ${result.evidenceCount} 条", style = MaterialTheme.typography.labelSmall)
                result.evidenceExcerpts.forEach { excerpt ->
                    Text("· $excerpt", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CandidateCard(
    candidate: MemoryCandidateUi,
    busy: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().testTag("memory_candidate_${candidate.id}")) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "${actionLabel(candidate.action)} · ${candidate.memoryType}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                "${candidate.subjectName ?: "用户"}｜${candidate.predicate}：${candidate.value}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "置信度 ${"%.2f".format(candidate.confidence)} · ${statusLabel(candidate.status)}" +
                    (candidate.rejectReason?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onAccept,
                    enabled = !busy && candidate.status == "CANDIDATE",
                    modifier = Modifier.testTag("memory_candidate_${candidate.id}_accept"),
                ) {
                    Text("接受")
                }
                OutlinedButton(
                    onClick = onReject,
                    enabled = !busy && candidate.status == "CANDIDATE",
                    modifier = Modifier.testTag("memory_candidate_${candidate.id}_reject"),
                ) {
                    Text("拒绝")
                }
            }
        }
    }
}

@Composable
private fun FactCard(
    fact: MemoryFactUi,
    editingValue: String,
    onEditChange: (String) -> Unit,
    onSaveCorrection: () -> Unit,
    onCancelCorrection: () -> Unit,
    onDelete: () -> Unit,
    showSelect: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onPurge: () -> Unit,
    busy: Boolean,
    isEditing: Boolean,
) {
    Card(modifier = Modifier.fillMaxWidth().testTag("memory_fact_${fact.id}")) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showSelect) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { onToggleSelect() },
                        enabled = !busy,
                        modifier = Modifier.testTag("memory_fact_${fact.id}_select"),
                    )
                }
                Text(
                    "${fact.subjectName ?: "用户"}｜${fact.predicate}：${fact.value}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(statusLabel(fact.status), style = MaterialTheme.typography.labelSmall)
            }
            Text(
                "${fact.memoryType} · ${fact.scope} · 置信度 ${"%.2f".format(fact.confidence)} · 证据 ${fact.evidenceCount} · 修订 ${fact.revisionCount}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isEditing) {
                OutlinedTextField(
                    value = editingValue,
                    onValueChange = onEditChange,
                    label = { Text("纠正后的值") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onSaveCorrection, enabled = !busy) { Text("保存纠正") }
                    TextButton(onClick = onCancelCorrection) { Text("取消") }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onEditChange(fact.value) },
                        enabled = !busy,
                        modifier = Modifier.testTag("memory_fact_${fact.id}_correct"),
                    ) {
                        Text("纠正")
                    }
                    if (fact.status == "DELETED") {
                        OutlinedButton(
                            onClick = onPurge,
                            enabled = !busy,
                            modifier = Modifier.testTag("memory_fact_${fact.id}_purge"),
                        ) {
                            Text("彻底删除")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onDelete,
                            enabled = !busy && fact.status == "ACTIVE",
                            modifier = Modifier.testTag("memory_fact_${fact.id}_delete"),
                        ) {
                            Text("删除")
                        }
                    }
                }
            }
        }
    }
}

private fun statusLabel(status: String): String = when (status) {
    "ACTIVE" -> "有效"
    "CANDIDATE" -> "候选"
    "SUPERSEDED" -> "已被更新取代"
    "DELETED" -> "已删除"
    "REJECTED" -> "已拒绝"
    "EXPIRED" -> "已过期"
    else -> status
}

private fun actionLabel(action: String): String = when (action) {
    "ADD" -> "新增"
    "UPDATE" -> "更新"
    "MERGE" -> "合并"
    "CONFLICT" -> "冲突"
    "DELETE" -> "删除建议"
    "REJECT" -> "无价值"
    "NO_MEMORY" -> "不记忆"
    else -> action
}

fun friendlyMemoryError(code: String?): String = when (code) {
    null, "" -> ""
    "PROVIDER_NOT_CONFIGURED" -> "尚未配置 AI Provider：请到「设置」填写 Base URL、模型 ID 与 API Key"
    "API_KEY_MISSING" -> "尚未保存 API Key：请到「设置」填写"
    "SQLCIPHER_LIBRARY_UNAVAILABLE" -> "SQLCipher 库不可用，数据库已 fail-closed 停止打开"
    "DATABASE_OPEN_FAILED" -> "数据库打开失败，记忆功能不可用"
    "ENCRYPTION_NOT_ACTIVE" -> "数据库未加密，已 fail-closed 停止"
    "BOOTSTRAP_FAILED" -> "容器初始化失败，记忆功能不可用"
    else -> "不可用：$code"
}
