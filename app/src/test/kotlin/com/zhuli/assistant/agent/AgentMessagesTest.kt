package com.zhuli.assistant.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AgentMessagesTest {
    @Test
    fun planErrorsMapToChinese() {
        assertThat(AgentMessages.planError("MISSING_GOAL")).contains("请先输入任务目标")
        assertThat(AgentMessages.planError("PROVIDER_NOT_CONFIGURED")).contains("设置")
        assertThat(AgentMessages.planError("API_KEY_MISSING")).contains("API Key")
        assertThat(AgentMessages.planError("DAILY_LIMIT_REACHED")).contains("今日预算")
        assertThat(AgentMessages.planError("INVALID_PLAN_JSON")).contains("无法解析")
    }

    @Test
    fun unknownCodeFallsBackToGenericMessage() {
        assertThat(AgentMessages.planError("SOMETHING_NEW_123")).isEqualTo("操作失败：SOMETHING_NEW_123")
    }

    @Test
    fun planRejectedIncludesValidatorDetail() {
        val message = AgentMessages.planError("PLAN_REJECTED:TOOL_NOT_REGISTERED:payment:latest")
        assertThat(message).contains("TOOL_NOT_REGISTERED")
    }

    @Test
    fun taskStatusesMapToChinese() {
        assertThat(AgentMessages.taskStatus("READY")).isEqualTo("待执行")
        assertThat(AgentMessages.taskStatus("WAITING_APPROVAL")).isEqualTo("等待审批")
        assertThat(AgentMessages.taskStatus("COMPLETED")).isEqualTo("已完成")
        assertThat(AgentMessages.taskStatus("FAILED")).isEqualTo("失败")
        assertThat(AgentMessages.taskStatus("UNKNOWN")).isEqualTo("结果未知")
    }

    @Test
    fun stepStatusesMapToChinese() {
        assertThat(AgentMessages.stepStatus("PENDING")).isEqualTo("待执行")
        assertThat(AgentMessages.stepStatus("WAITING_APPROVAL")).isEqualTo("待审批")
        assertThat(AgentMessages.stepStatus("DENIED")).isEqualTo("已拒绝")
        assertThat(AgentMessages.stepStatus("UNKNOWN")).isEqualTo("结果未知")
    }

    @Test
    fun riskLevelsMapToChinese() {
        assertThat(AgentMessages.riskLevel("R0")).contains("只读")
        assertThat(AgentMessages.riskLevel("R2")).contains("逐次审批")
        assertThat(AgentMessages.riskLevel("R3")).contains("默认拒绝")
    }
}
