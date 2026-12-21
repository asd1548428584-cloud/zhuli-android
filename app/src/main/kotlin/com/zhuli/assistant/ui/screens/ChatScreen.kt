package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.core.data.repository.StoredMessageStatus
import com.zhuli.assistant.core.data.repository.StoredRole
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.AppViewModel
import com.zhuli.assistant.ui.ChatMessageUi
import com.zhuli.assistant.ui.ChatUiState
import com.zhuli.assistant.ui.components.InfoCardText

@Composable
fun ChatScreen(
    appState: AppUiState,
    chatState: ChatUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().testTag("screen_chat")) {
        if (!chatState.loading && appState.bootBlockedCode == null) {
            ChatStatusHeader(chatState)
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                chatState.loading -> {
                    Text(
                        "正在载入会话与预算…",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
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

                else -> ChatMessageList(chatState)
            }
        }
        if (!chatState.loading && appState.bootBlockedCode == null) {
            ChatComposer(chatState, onDraftChange, onSend, onCancel)
        }
    }
}

@Composable
private fun ChatStatusHeader(state: ChatUiState) {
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
private fun ChatMessageList(state: ChatUiState) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("chat_messages"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!state.providerReady) {
            item {
                InfoCardText(
                    title = "先配置一个云端 API Provider",
                    text = "A1 不内置任何 API Key，也不会使用未配置的模型。请到「设置 → AI Provider」填写 Base URL、模型 ID 与 API Key；预算可在同一页设置（0 表示不限）。",
                )
            }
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
    "CANCELLED" -> "已取消"
    else -> "请求失败：$code"
}
