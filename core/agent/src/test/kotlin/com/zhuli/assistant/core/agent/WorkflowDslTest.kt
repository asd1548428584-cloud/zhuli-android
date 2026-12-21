package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.RiskLevel
import org.junit.Test
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class WorkflowDslTest {
    private val registry = ToolRegistry().apply {
        register(ToolDescriptor(
            toolId = "calendar.read",
            version = "1.0.0",
            name = "calendar.read",
            description = "读日历",
            inputJsonSchema = buildJsonObject { put("type", "object") },
            riskLevel = RiskLevel.R0,
            sideEffectClass = SideEffectClass.READ_ONLY,
            idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
            timeoutMillis = 5_000L,
        ))
    }

    private fun workflow(steps: List<SkillStep>) = WorkflowDsl(
        workflowId = "wf-1",
        name = "示例工作流",
        version = "1.0.0",
        steps = steps,
        inputSchema = buildJsonObject { put("type", "object") },
        createdBy = "user-1",
        createdAt = 1_000L,
    )

    private class RecordingInvoker(private val failures: Set<String> = emptySet()) : ToolInvoker {
        val calls = mutableListOf<String>()

        override fun invoke(step: SkillStep, input: Map<String, String>): ToolInvocationResult {
            calls += step.id
            if (step.id in failures) {
                return ToolInvocationResult(ok = false, error = "synthetic-failure")
            }
            return ToolInvocationResult(ok = true, output = mapOf("output" to "done:${step.id}"))
        }
    }

    @Test
    fun executesStepsInOrderAndRecordsCalls() {
        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(
                SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
                SkillStep("s2", SkillStepType.TEXT_TEMPLATE, template = "你好 {{input.name}}"),
            )),
            input = mapOf("name" to "小明"),
        )
        assertThat(result.failure).isNull()
        assertThat(invoker.calls).containsExactly("s1").inOrder()
        assertThat(result.executedSteps).containsExactly("s1", "s2").inOrder()
        assertThat(result.outputs["s1"]).containsEntry("output", "done:s1")
    }

    @Test
    fun stopsOnToolFailure() {
        val invoker = RecordingInvoker(failures = setOf("s1"))
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(
                SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
                SkillStep("s2", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
            )),
            input = emptyMap(),
        )
        assertThat(result.failure).isEqualTo("TOOL_FAILED:s1:synthetic-failure")
        assertThat(result.executedSteps).isEmpty()
    }

    @Test
    fun requestApprovalHaltsExecution() {
        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(
                SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
                SkillStep("s2", SkillStepType.REQUEST_APPROVAL),
            )),
            input = emptyMap(),
        )
        assertThat(result.pendingApprovalStep).isEqualTo("s2")
        assertThat(result.finishedWithoutApproval).isFalse()
        assertThat(invoker.calls).containsExactly("s1")
    }

    @Test
    fun invalidWorkflowIsRejectedBeforeExecution() {
        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "shell.exec"))),
            input = emptyMap(),
        )
        assertThat(result.failure).startsWith("INVALID_WORKFLOW:")
        assertThat(invoker.calls).isEmpty()
    }

    @Test
    fun conditionEvaluationUsesOnlyWhitelistedSubjects() {
        val input = mapOf("status" to "done")
        assertThat(SkillChecks.evaluateCondition("input.status == 'done'", input, emptyMap())).isTrue()
        assertThat(SkillChecks.evaluateCondition("input.status == 'pending'", input, emptyMap())).isFalse()
        assertThat(SkillChecks.evaluateCondition("system.secret == 'x'", input, emptyMap())).isFalse()
        assertThat(SkillChecks.evaluateCondition("eval('x')", input, emptyMap())).isFalse()
    }

    @Test
    fun workflowWithUnregisteredToolIsRejected() {
        val validation = WorkflowValidator(registry).validate(
            workflow(listOf(SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "unregistered.tool"))),
        )
        assertThat(validation).isEqualTo(WorkflowValidation.Rejected(listOf("STEP_TOOL_NOT_REGISTERED:unregistered.tool")))
    }
}
