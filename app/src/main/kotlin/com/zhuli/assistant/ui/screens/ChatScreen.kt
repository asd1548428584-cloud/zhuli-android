package com.zhuli.assistant.ui.screens

import com.zhuli.assistant.ui.components.accessibleClickable

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.core.data.repository.StoredMessageStatus
import com.zhuli.assistant.core.data.repository.StoredRole
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.AppViewModel
import com.zhuli.assistant.ui.ChatMessageUi
import com.zhuli.assistant.ui.ChatPendingWriteUi
import com.zhuli.assistant.ui.ChatMatchedExperienceUi
import com.zhuli.assistant.ui.ChatToolCallUi
import com.zhuli.assistant.ui.ChatUiState
import com.zhuli.assistant.ui.ChatWebPageUi
import com.zhuli.assistant.ui.ChatWebSourceUi
import com.zhuli.assistant.ui.components.InfoCardText

@Composable
fun ChatScreen(
    appState: AppUiState,
    chatState: ChatUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onWebSearchToggle: (Boolean) -> Unit,
    onDismissWebPage: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onApprovePendingWrite: () -> Unit = {},
    onDenyPendingWrite: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize().imePadding().testTag("screen_chat")) {
        if (!chatState.loading && appState.bootBlockedCode == null) {
            ChatStatusHeader(chatState, onNewConversation, onSelectConversation)
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                chatState.loading -> {
                    com.zhuli.assistant.ui.components.ScreenLoading(
                        message = "正在载入会话与预算…",
                        modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter),
                    )
                }

                appState.bootBlockedCode != null -> {
                    LazyColumn(contentPadding = PaddingValues(16.dp)) {
                        item {
                            InfoCardText(
                                title = "本地数据库未就绪",
                                text = "已按 fail-closed 停止打开数据库：${appState.bootBlockedCode}。聊天不会发起任何网络请求。",
                            )
                        }
                    }
                }

                else -> ChatMessageList(chatState, onDismissWebPage, onApprovePendingWrite, onDenyPendingWrite)
            }
        }
        if (!chatState.loading && appState.bootBlockedCode == null) {
            ChatComposer(chatState, onDraftChange, onSend, onCancel, onWebSearchToggle)
        }
    }
}

@Composable
private fun ChatStatusHeader(
    state: ChatUiState,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            if (state.providerReady) "模型：${state.providerLabel}" else "AI 尚未配置",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            budgetLine(state),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("chat_budget"),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            OutlinedButton(
                onClick = onNewConversation,
                enabled = !state.streaming && !state.loading,
                modifier = Modifier.testTag("chat_new_conversation"),
            ) { Text("新对话") }
            if (state.conversations.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .horizontalScroll(rememberScrollState()),
                ) {
                    state.conversations.take(10).forEach { conversation ->
                        val label = if (conversation.title.length > 10) {
                            conversation.title.take(10) + "…"
                        } else {
                            conversation.title
                        }
                        FilterChip(
                            selected = conversation.id == state.currentConversationId,
                            onClick = { onSelectConversation(conversation.id) },
                            label = { Text(label) },
                            enabled = !state.streaming,
                            modifier = Modifier.testTag("chat_conversation_${conversation.id}"),
                        )
                    }
                }
            }
        }
    }
}

private fun budgetLine(state: ChatUiState): String {
    val todayLimit = if (state.dailyLimitMicros > 0) {
        AppViewModel.microsToYuanDisplay(state.dailyLimitMicros)
    } else {
        "不限"
    }
    val monthLimit = if (state.monthlyLimitMicros > 0) {
        AppViewModel.microsToYuanDisplay(state.monthlyLimitMicros)
    } else {
        "不限"
    }
    return "今日 ${AppViewModel.microsToYuanDisplay(state.todayCostMicros)} / $todayLimit · " +
        "本月 ${AppViewModel.microsToYuanDisplay(state.monthCostMicros)} / $monthLimit · " +
        "今日 ${state.requestsToday} 次请求"
}

@Composable
private fun ChatMessageList(
    state: ChatUiState,
    onDismissWebPage: () -> Unit,
    onApprovePendingWrite: () -> Unit,
    onDenyPendingWrite: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("chat_messages"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!state.providerReady) {
            item {
                InfoCardText(
                    title = "先配置一个云端 API Provider",
                    text = "本应用不内置任何 API Key，也不会使用未配置的模型。请到「设置 → AI 与模型」填写 Base URL、模型 ID 与 API Key；预算可在同一页设置（0 表示不限）。",
                )
            }
        }
        state.webPage?.let { page ->
            item { ChatWebPagePreview(page, onDismissWebPage) }
        }
        if (state.webNotice != null || state.webError != null || state.webSources.isNotEmpty()) {
            item { ChatWebSourcesCard(state) }
        }
        if (state.matchedExperiences.isNotEmpty()) {
            item(key = "experience-matches") { ChatExperienceMatchesCard(state.matchedExperiences) }
        }
        if (state.messages.isEmpty()) {
            item {
                InfoCardText(
                    title = "开始一段对话",
                    text = "消息只保存在本机加密数据库；每次请求前会先检查你的每日/每月预算。流式回复过程中可以随时点「停止」，已生成的部分会保留。",
                )
            }
        }
        items(state.messages, key = { it.id }) { message ->
            MessageBubble(message)
        }
        items(state.toolCalls, key = { "tool-${it.id}" }) { tool ->
            ChatToolCallCard(tool)
        }
        state.pendingWrite?.let { pending ->
            item(key = "pending-write-${pending.approvalId}") {
                ChatPendingWriteCard(pending, onApprovePendingWrite, onDenyPendingWrite)
            }
        }
    }
}

@Composable
private fun ChatExperienceMatchesCard(matches: List<ChatMatchedExperienceUi>) {
    Card(modifier = Modifier.fillMaxWidth().testTag("chat_experience_matches")) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("参考已批准经验（仅建议，不绕过审批）", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            matches.forEach { match ->
                Text(
                    "${if (match.kind == "INSTRUCTION") "常用指令" else "经验"} · ${match.title} · 匹配 ${(match.score * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("chat_experience_match_${match.id}"),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "只作为流程/模板参考；不会复用旧参数或审批令牌，R2 写操作每次仍需你批准。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ChatToolCallCard(tool: ChatToolCallUi) {
    val statusText = when (tool.status) {
        "SUCCEEDED", "COMPLETED" -> "已完成"
        "WAITING_APPROVAL" -> "等待批准"
        "REJECTED" -> "已拒绝"
        "FAILED" -> "失败"
        else -> tool.status
    }
    Card(modifier = Modifier.fillMaxWidth().testTag("chat_tool_call_${tool.id}")) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("工具调用 · ${tool.toolName} · $statusText", style = MaterialTheme.typography.titleSmall)
            if (tool.summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    tool.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChatPendingWriteCard(
    pending: ChatPendingWriteUi,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val expired = pending.expiresAt > 0L && pending.expiresAt <= System.currentTimeMillis()
    val expiry = if (pending.expiresAt > 0L) {
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date(pending.expiresAt))
    } else {
        "—"
    }
    Card(modifier = Modifier.fillMaxWidth().testTag("chat_write_preview")) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("写操作待批准 · ${pending.toolName}", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                "参数摘要：${pending.argSummary}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "风险：${pending.riskLevel} · 批准仅对这一次参数生效 · 有效期至 $expiry",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (expired) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "审批已过期，不会执行。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onApprove,
                    enabled = !expired,
                    modifier = Modifier.testTag("chat_write_approve"),
                ) { Text("批准并执行") }
                OutlinedButton(
                    onClick = onDeny,
                    modifier = Modifier.testTag("chat_write_deny"),
                ) { Text("拒绝") }
            }
        }
    }
}

@Composable
private fun ChatWebPagePreview(page: ChatWebPageUi, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth().testTag("chat_web_page")) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("网页阅读预览", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(page.title, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${page.siteName ?: page.finalUrl} · ${page.charCount} 字 · 只读取文字",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                page.text.take(1_200) + if (page.text.length > 1_200) "…" else "",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { openExternalUrl(context, page.finalUrl) }) { Text("打开原网页") }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("chat_web_page_dismiss")) { Text("移除预览") }
            }
        }
    }
}

@Composable
private fun ChatWebSourcesCard(state: ChatUiState) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth().testTag("chat_web_sources")) {
        Column(modifier = Modifier.padding(12.dp)) {
            state.webNotice?.let { notice ->
                Text(notice, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("chat_web_notice"))
            }
            state.webError?.let { error ->
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("chat_web_error"))
            }
            state.webSources.take(6).forEachIndexed { index, source ->
                ChatWebSourceRow(index + 1, source, context)
            }
            if (state.webSources.size > 6) {
                Text("另有 ${state.webSources.size - 6} 条来源未展示", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ChatWebSourceRow(index: Int, source: ChatWebSourceUi, context: Context) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).accessibleClickable(onClickLabel = "打开来源链接") {
            openExternalUrl(context, source.url)
        },
    ) {
        Text(
            "[$index] ${source.title}" + (source.engine?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (source.snippet.isNotBlank()) {
            Text(source.snippet.take(160), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

@Composable
private fun MessageBubble(message: ChatMessageUi) {
    val isUser = message.role == StoredRole.USER
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
        Surface(
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(0.9f).testTag("chat_message_${message.id}"),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (message.content.isNotEmpty()) {
                    Text(message.content, style = MaterialTheme.typography.bodyMedium)
                } else if (message.status == StoredMessageStatus.STREAMING) {
                    Text("正在思考…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!isUser) {
                    val note = assistantNote(message)
                    if (note != null) {
                        if (message.content.isNotEmpty()) Spacer(Modifier.height(4.dp))
                        Text(
                            note,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (message.status == StoredMessageStatus.FAILED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun assistantNote(message: ChatMessageUi): String? = when (message.status) {
    StoredMessageStatus.STREAMING -> if (message.content.isEmpty()) null else "正在生成…"
    StoredMessageStatus.FAILED -> "未完成：${friendlyError(message.errorCode)}"
    StoredMessageStatus.CANCELLED -> "已停止生成（保留已收到的内容）"
    StoredMessageStatus.INTERRUPTED -> "上次生成被中断（PROCESS_RESTARTED），已保留已有内容"
    else -> null
}

@Composable
private fun ChatComposer(
    state: ChatUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onWebSearchToggle: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        if (!state.providerReady) {
            val reason = friendlyError(state.unavailableReason ?: "PROVIDER_NOT_CONFIGURED")
            Text(
                reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 4.dp).testTag("chat_unavailable"),
            )
        }
        if (state.errorCode != null) {
            Text(
                friendlyError(state.errorCode),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 4.dp).testTag("chat_error"),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = state.webSearchEnabled,
                onClick = { onWebSearchToggle(!state.webSearchEnabled) },
                label = { Text(if (state.webSearchEnabled) "联网搜索：开" else "联网搜索：关") },
                enabled = !state.streaming,
                modifier = Modifier.testTag("chat_web_search_toggle"),
            )
            if (state.webBusy) {
                Text(
                    "正在搜索/读取网页…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp).testTag("chat_web_busy"),
                )
            } else if (state.webError != null) {
                Text(
                    "联网搜索/阅读有提示",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = state.draft,
                onValueChange = onDraftChange,
                enabled = state.providerReady && !state.streaming,
                singleLine = false,
                maxLines = 4,
                placeholder = { Text(if (state.providerReady) "输入消息…" else "配置 Provider 后可输入") },
                modifier = Modifier.weight(1f).testTag("chat_input"),
            )
            Spacer(Modifier.width(8.dp))
            if (state.streaming) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.testTag("chat_cancel")) {
                    Text("停止")
                }
            } else {
                Button(
                    onClick = onSend,
                    enabled = state.providerReady && state.draft.isNotBlank(),
                    modifier = Modifier.testTag("chat_send"),
                ) {
                    Text("发送")
                }
            }
        }
    }
}

fun friendlyError(code: String?): String = when (code) {
    null, "" -> "未知错误"
    "AUTH" -> "鉴权失败：请检查 API Key"
    "BAD_REQUEST" -> "请求被拒绝：请检查 Base URL、模型 ID 与参数"
    "RATE_LIMITED" -> "提供方限流（429），请稍后重试"
    "SERVER" -> "提供方服务异常（5xx），请稍后重试"
    "TIMEOUT" -> "请求超时，请检查网络后重试"
    "NETWORK" -> "网络不可用或连接中断，恢复后可重新发送"
    "INVALID_RESPONSE" -> "提供方响应格式异常（JSON/SSE 不合法）"
    "PRIVACY_BLOCKED" -> "本地隐私门已阻断该请求：请移除密码、验证码、API Key 等硬红线内容后再试"
    "PROVIDER_NOT_CONFIGURED" -> "尚未配置 AI Provider，请到「设置」填写"
    "API_KEY_MISSING" -> "尚未保存 API Key，请到「设置」填写"
    "DAILY_LIMIT_REACHED" -> "已达每日 API 预算上限，本地已暂停新的请求"
    "MONTHLY_LIMIT_REACHED" -> "已达每月 API 预算上限，本地已暂停新的请求"
    "PER_TASK_LIMIT_REACHED" -> "已达单任务模型调用上限"
    "TOOL_CALL_LOOP_STOPPED" -> "检测到重复工具调用，已停止以避免循环"
    "CANCELLED" -> "已取消"
    else -> "请求失败：$code"
}
