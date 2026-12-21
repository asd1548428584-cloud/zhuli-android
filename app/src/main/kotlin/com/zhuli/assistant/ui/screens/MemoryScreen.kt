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
import com.zhuli.assistant.ui.components.InfoCardText

@Composable
fun MemoryScreen() {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("screen_memory"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("记忆", style = MaterialTheme.typography.headlineSmall) }
        item {
            InfoCardText(
                title = "A0 · 还没有记忆数据",
                text = "当前构建只建立本地运行基座，不进行数据采集，也不调用模型抽取。这里暂时是信息架构占位。",
            )
        }
        item {
            InfoCardText(
                title = "A4–A5 将接入",
                text = "来源与证据、候选、事实、主体归属、纠错修订、删除墓碑；云端 Embedding、关键词/语义检索与记忆维护。每条事实都要能回答“谁的事实、来自哪里、何时有效、置信度多少”。",
            )
        }
        item {
            InfoCardText(
                title = "自动经验学习（A9–A10）",
                text = "事实记忆、使用经验、可复用指令、技能/工作流分开管理；学习结果必须可查看、可纠正、可删除、可回滚，并且始终先排除秘密值。",
            )
        }
    }
}
