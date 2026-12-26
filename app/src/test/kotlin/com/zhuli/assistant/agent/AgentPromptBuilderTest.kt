package com.zhuli.assistant.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AgentPromptBuilderTest {
    @Test
    fun systemMessageListsOnlyRegisteredTools() {
        val message = AgentPromptBuilder.buildSystemMessage("- search_memory（只读）：检索记忆")
        assertThat(message).contains("search_memory")
        assertThat(message).contains("可用工具")
    }

    @Test
    fun systemMessageDefinesJsonShapeAndStringArgs() {
        val message = AgentPromptBuilder.buildSystemMessage("目录")
        assertThat(message).contains("\"summary\"")
        assertThat(message).contains("\"steps\"")
        assertThat(message).contains("\"toolId\"")
        assertThat(message).contains("args")
        assertThat(message).contains("所有值必须是字符串")
    }

    @Test
    fun systemMessageForbidsUnlistedToolsAndBudgetChanges() {
        val message = AgentPromptBuilder.buildSystemMessage("目录")
        assertThat(message).contains("不得编造其他工具")
        assertThat(message).contains("不得修改预算")
        assertThat(message).contains("payment")
        assertThat(message).contains("shell")
    }

    @Test
    fun systemMessageCapsStepsToMax() {
        val message = AgentPromptBuilder.buildSystemMessage("目录")
        assertThat(message).contains("最多 ${AgentPromptBuilder.MAX_STEPS} 步")
        assertThat(AgentPromptBuilder.MAX_STEPS).isEqualTo(PlanJsonParser.MAX_STEPS)
    }

    @Test
    fun systemMessageMentionsApprovalForWriteTools() {
        val message = AgentPromptBuilder.buildSystemMessage("目录")
        assertThat(message).contains("写日历/提醒类工具会触发用户审批")
    }

    @Test
    fun systemMessageRequiresPureJsonObject() {
        val message = AgentPromptBuilder.buildSystemMessage("目录")
        assertThat(message).contains("只输出一个 JSON 对象")
        assertThat(message).contains("不要输出任何解释文字")
    }

    @Test
    fun systemMessageInjectsCurrentTimeBasis() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val now = java.time.ZonedDateTime.of(2026, 12, 26, 13, 44, 0, 0, zone).toInstant().toEpochMilli()
        val message = AgentPromptBuilder.buildSystemMessage("目录", now, zone)
        assertThat(message).contains("当前时间基准")
        assertThat(message).contains("2026-12-26 13:44")
        assertThat(message).contains("Unix 秒=${now / 1000}")
        assertThat(message).contains("Asia/Shanghai")
        // 不得包含 13-19 位连续数字（会被 SecretScanner 误判银行卡而阻断出网）
        assertThat(message).doesNotContain(now.toString())
    }
}
