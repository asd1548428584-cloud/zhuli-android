package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.components.InfoCardText

@Composable
fun ChatScreen(state: AppUiState) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("screen_chat"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("聊天", style = MaterialTheme.typography.headlineSmall)
        }
        item {
            val status = if (state.bootBlockedCode == null) {
                "本地运行基座已就绪。云端对话、流式回复、计划确认与工具进度将在 A1 之后按批次接入。"
            } else {
                "聊天功能尚未接入。当前本地数据库未就绪：${state.bootBlockedCode}"
            }
            InfoCardText(title = "A0 · 基础设施阶段", text = status)
        }
        item {
            InfoCardText(
                title = "当前构建的范围",
                text = "只验证独立工程、四个主入口、Capability/Settings 契约、SQLCipher + Keystore 加密数据库与结构化诊断。本构建不申请任何 Android 权限，也不会发起网络请求。",
            )
        }
        item {
            InfoCardText(
                title = "AI 接入原则（规格约束）",
                text = "模型推理全部走用户配置的云端 API；所有出网必须经过 EgressGateway（A2）。没有配置 Provider 前，聊天不会假装已经连接模型。",
            )
        }
    }
}
