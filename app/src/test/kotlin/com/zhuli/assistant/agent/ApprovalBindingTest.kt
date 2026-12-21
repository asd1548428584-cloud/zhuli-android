package com.zhuli.assistant.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.agent.ApprovalBinder
import com.zhuli.assistant.core.agent.ApprovalRequest
import com.zhuli.assistant.core.agent.ApprovalValidator
import com.zhuli.assistant.core.agent.ApprovalValidation
import com.zhuli.assistant.core.agent.Approval
import com.zhuli.assistant.core.agent.ApprovalStatus
import org.junit.Test

/** 审批绑定：taskId/stepId/toolCallId/toolVersion/args hash/风险/策略版本任一变化即失效。 */
class ApprovalBindingTest {
    private val registry = buildCoreToolRegistry()
    private val descriptor = registry.resolve(AgentToolIds.CREATE_REMINDER)!!
    private val args = mapOf("title" to "复盘", "atEpochMillis" to "1767000000000")

    private fun approval(
        nowMillis: Long = 1_000_000L,
        stepId: String = "s1",
        toolVersion: String = descriptor.version,
        ttlMillis: Long = 300_000L,
        status: ApprovalStatus = ApprovalStatus.APPROVED,
        consumed: Boolean = false,
    ) = ApprovalBinder.create(
        taskId = "task-1",
        stepId = stepId,
        toolCallId = "tc-1",
        descriptor = descriptor,
        args = args,
        policyVersion = AgentRuntime.POLICY_VERSION,
        nowMillis = nowMillis,
        ttlMillis = ttlMillis,
    ).copy(status = status, consumed = consumed)

    private fun request(
        stepId: String = "s1",
        toolVersion: String = descriptor.version,
        args: Map<String, String> = this.args,
    ) = ApprovalRequest(
        taskId = "task-1",
        stepId = stepId,
        toolCallId = "tc-1",
        descriptor = if (toolVersion == descriptor.version) {
            registry.resolve(descriptor.toolId, toolVersion)!!
        } else {
            descriptor.copy(version = toolVersion)
        },
        args = args,
        policyVersion = AgentRuntime.POLICY_VERSION,
    )

    @Test
    fun sameBindingValidates() {
        val result = ApprovalValidator.validate(request(), approval(), nowMillis = 2_000L)
        assertThat(result).isInstanceOf(ApprovalValidation.Valid::class.java)
    }

    @Test
    fun changedArgumentsInvalidateApproval() {
        val result = ApprovalValidator.validate(request(args = args + ("body" to "记得带电脑")), approval(), nowMillis = 2_000L)
        assertThat((result as ApprovalValidation.Invalid).code).isEqualTo("ARGUMENTS_CHANGED")
    }

    @Test
    fun changedStepInvalidatesApproval() {
        val result = ApprovalValidator.validate(request(stepId = "s2"), approval(), nowMillis = 2_000L)
        assertThat((result as ApprovalValidation.Invalid).code).isEqualTo("BINDING_MISMATCH")
    }

    @Test
    fun changedToolVersionInvalidatesApproval() {
        val result = ApprovalValidator.validate(request(toolVersion = "0.9.9"), approval(), nowMillis = 2_000L)
        assertThat((result as ApprovalValidation.Invalid).code).isEqualTo("TOOL_VERSION_CHANGED")
    }

    @Test
    fun expiredApprovalIsRejected() {
        val result = ApprovalValidator.validate(request(), approval(nowMillis = 1_000_000L, ttlMillis = 1_000L), nowMillis = 2_000_000L)
        assertThat((result as ApprovalValidation.Invalid).code).isEqualTo("APPROVAL_EXPIRED")
    }

    @Test
    fun consumedApprovalIsRejected() {
        val result = ApprovalValidator.validate(request(), approval(consumed = true), nowMillis = 2_000L)
        assertThat((result as ApprovalValidation.Invalid).code).isEqualTo("APPROVAL_ALREADY_CONSUMED")
    }

    @Test
    fun pendingApprovalIsRejectedForExecution() {
        val result = ApprovalValidator.validate(request(), approval(status = ApprovalStatus.PENDING), nowMillis = 2_000L)
        assertThat((result as ApprovalValidation.Invalid).code).isEqualTo("NOT_APPROVED")
    }

    @Test
    fun approvalIdIsDeterministicPerBinding() {
        val first = ApprovalBinder.create(
            taskId = "task-1", stepId = "s1", toolCallId = "tc-1", descriptor = descriptor,
            args = args, policyVersion = AgentRuntime.POLICY_VERSION, nowMillis = 1_000L,
        )
        val second = ApprovalBinder.create(
            taskId = "task-1", stepId = "s1", toolCallId = "tc-1", descriptor = descriptor,
            args = args, policyVersion = AgentRuntime.POLICY_VERSION, nowMillis = 2_000L,
        )
        assertThat(first.approvalId).isEqualTo(second.approvalId)
        // 不同 step → 不同 approvalId（不得只按 taskId 复用）
        val otherStep = ApprovalBinder.create(
            taskId = "task-1", stepId = "s2", toolCallId = "tc-1", descriptor = descriptor,
            args = args, policyVersion = AgentRuntime.POLICY_VERSION, nowMillis = 1_000L,
        )
        assertThat(otherStep.approvalId).isNotEqualTo(first.approvalId)
    }
}
