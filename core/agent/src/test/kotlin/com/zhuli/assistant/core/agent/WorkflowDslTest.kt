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

    @Test
    fun conditionTrueTakesBranchOnTrueAndSkipsOtherBranch() {
        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(
                SkillStep("c", SkillStepType.CONDITION, condition = "input.status == 'done'",
                    branchOnTrue = "then", branchOnFalse = "else"),
                SkillStep("else", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
                SkillStep("then", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
            )),
            input = mapOf("status" to "done"),
        )
        assertThat(result.failure).isNull()
        assertThat(result.executedSteps).containsExactly("c", "then").inOrder()
        assertThat(invoker.calls).containsExactly("then")
    }

    @Test
    fun conditionFalseTakesBranchOnFalseAndSkipsOtherBranch() {
        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(
                SkillStep("c", SkillStepType.CONDITION, condition = "input.status == 'done'",
                    branchOnTrue = "then", branchOnFalse = "else"),
                SkillStep("else", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
                SkillStep("then", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
            )),
            input = mapOf("status" to "pending"),
        )
        assertThat(result.failure).isNull()
        assertThat(result.executedSteps).containsExactly("c", "else").inOrder()
        assertThat(invoker.calls).containsExactly("else")
    }

    @Test
    fun conditionWithoutBranchesContinuesLinearly() {
        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val steps = listOf(
            SkillStep("c", SkillStepType.CONDITION, condition = "input.status == 'done'"),
            SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
        )
        // 两侧均无分支：条件为真、条件为假都顺序继续
        val trueResult = executor.execute(workflow(steps), input = mapOf("status" to "done"))
        assertThat(trueResult.failure).isNull()
        assertThat(trueResult.executedSteps).containsExactly("c", "s1").inOrder()
        val falseResult = executor.execute(workflow(steps), input = mapOf("status" to "pending"))
        assertThat(falseResult.failure).isNull()
        assertThat(falseResult.executedSteps).containsExactly("c", "s1").inOrder()
        assertThat(invoker.calls).containsExactly("s1", "s1").inOrder()
    }

    @Test
    fun conditionCanBranchOnEarlierToolOutput() {
        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(
                SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
                SkillStep("c", SkillStepType.CONDITION, condition = "steps.s1.output == 'done:s1'",
                    branchOnTrue = "a", branchOnFalse = "b"),
                SkillStep("a", SkillStepType.TEXT_TEMPLATE, template = "ok"),
                SkillStep("b", SkillStepType.TEXT_TEMPLATE, template = "no"),
            )),
            input = emptyMap(),
        )
        assertThat(result.failure).isNull()
        assertThat(result.executedSteps).containsExactly("s1", "c", "a").inOrder()
        assertThat(invoker.calls).containsExactly("s1")
    }

    @Test
    fun unknownBranchTargetIsRejectedBeforeExecution() {
        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(
                SkillStep("c", SkillStepType.CONDITION, condition = "input.status == 'done'",
                    branchOnTrue = "missing"),
                SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
            )),
            input = mapOf("status" to "done"),
        )
        assertThat(result.failure).startsWith("INVALID_WORKFLOW:")
        assertThat(result.failure).contains("UNKNOWN_BRANCH_TARGET:missing")
        assertThat(invoker.calls).isEmpty()

        val validation = WorkflowValidator(registry).validate(
            workflow(listOf(
                SkillStep("c", SkillStepType.CONDITION, condition = "input.status == 'done'",
                    branchOnFalse = "also-missing"),
            )),
        )
        assertThat(validation).isEqualTo(
            WorkflowValidation.Rejected(listOf("UNKNOWN_BRANCH_TARGET:also-missing")),
        )
    }

    @Test
    fun backwardOrSelfBranchTargetIsRejected() {
        val selfReference = WorkflowValidator(registry).validate(
            workflow(listOf(
                SkillStep("c", SkillStepType.CONDITION, condition = "input.status == 'done'",
                    branchOnTrue = "c"),
                SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
            )),
        )
        assertThat(selfReference).isEqualTo(
            WorkflowValidation.Rejected(listOf("BRANCH_TARGET_NOT_FORWARD:0->c")),
        )

        val backward = WorkflowValidator(registry).validate(
            workflow(listOf(
                SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
                SkillStep("c", SkillStepType.CONDITION, condition = "input.status == 'done'",
                    branchOnFalse = "s1"),
            )),
        )
        assertThat(backward).isEqualTo(
            WorkflowValidation.Rejected(listOf("BRANCH_TARGET_NOT_FORWARD:1->s1")),
        )

        val invoker = RecordingInvoker()
        val executor = WorkflowExecutor(invoker, WorkflowValidator(registry), registry)
        val result = executor.execute(
            workflow(listOf(
                SkillStep("c", SkillStepType.CONDITION, condition = "input.status == 'done'",
                    branchOnTrue = "c"),
                SkillStep("s1", SkillStepType.TOOL_CALL, toolId = "calendar.read"),
            )),
            input = mapOf("status" to "done"),
        )
        assertThat(result.failure).startsWith("INVALID_WORKFLOW:")
        assertThat(result.failure).contains("BRANCH_TARGET_NOT_FORWARD")
        assertThat(invoker.calls).isEmpty()
    }
}
