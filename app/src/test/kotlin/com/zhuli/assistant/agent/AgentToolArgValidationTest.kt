package com.zhuli.assistant.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.agent.AgentLimits
import com.zhuli.assistant.core.agent.AgentPlan
import com.zhuli.assistant.core.agent.PlanStep
import com.zhuli.assistant.core.agent.PlanValidator
import com.zhuli.assistant.core.agent.PolicyDecisionKind
import com.zhuli.assistant.core.agent.PolicyEngine
import com.zhuli.assistant.core.agent.SetPermissionState
import com.zhuli.assistant.core.agent.TaskPolicy
import com.zhuli.assistant.core.agent.ToolCallContext
import org.junit.Test

/** 工具参数校验（core:agent PlanValidator/PolicyEngine 真实接口）+ 硬禁止词。 */
class AgentToolArgValidationTest {
    private val registry = buildCoreToolRegistry()

    private fun plan(steps: List<PlanStep>) = AgentPlan(
        planId = "plan-1",
        taskId = "task-1",
        version = 1,
        steps = steps,
        createdAt = 1_000L,
    )

    @Test
    fun missingRequiredArgumentIsRejected() {
        val result = PlanValidator(registry).validate(
            plan(listOf(PlanStep("s1", AgentToolIds.CREATE_REMINDER, args = mapOf("title" to "复盘")))),
        )
        assertThat(result is com.zhuli.assistant.core.agent.PlanValidation.Rejected).isTrue()
        assertThat((result as com.zhuli.assistant.core.agent.PlanValidation.Rejected).errors)
            .contains("MISSING_REQUIRED_ARGUMENT:atEpochMillis")
    }

    @Test
    fun wrongArgumentTypeIsRejected() {
        val result = PlanValidator(registry).validate(
            plan(listOf(PlanStep("s1", AgentToolIds.LIST_CALENDAR, args = mapOf("days" to "abc")))),
        )
        assertThat(
            (result as com.zhuli.assistant.core.agent.PlanValidation.Rejected).errors.any {
                it.startsWith("ARGUMENT_TYPE_MISMATCH:days")
            },
        ).isTrue()
    }

    @Test
    fun unknownArgumentIsRejected() {
        val result = PlanValidator(registry).validate(
            plan(listOf(PlanStep("s1", AgentToolIds.SEARCH_MEMORY, args = mapOf("query" to "复盘", "evil" to "1")))),
        )
        assertThat((result as com.zhuli.assistant.core.agent.PlanValidation.Rejected).errors)
            .contains("UNKNOWN_ARGUMENT:evil")
    }

    @Test
    fun validReadToolPlanPasses() {
        val result = PlanValidator(registry).validate(
            plan(listOf(PlanStep("s1", AgentToolIds.SEARCH_MEMORY, args = mapOf("query" to "复盘")))),
        )
        assertThat(result).isInstanceOf(com.zhuli.assistant.core.agent.PlanValidation.Valid::class.java)
    }

    @Test
    fun naturalTimeStringsAreAcceptedForReminderAndCalendarPlans() {
        val reminder = PlanValidator(registry).validate(
            plan(
                listOf(
                    PlanStep(
                        "s1",
                        AgentToolIds.CREATE_REMINDER,
                        args = mapOf("title" to "复盘", "atEpochMillis" to "明天下午三点"),
                    ),
                ),
            ),
        )
        assertThat(reminder).isInstanceOf(com.zhuli.assistant.core.agent.PlanValidation.Valid::class.java)
        val update = PlanValidator(registry).validate(
            plan(
                listOf(
                    PlanStep(
                        "s1",
                        AgentToolIds.UPDATE_CALENDAR_EVENT,
                        args = mapOf(
                            "eventId" to "42",
                            "beginEpochMillis" to "明天下午3点",
                            "endEpochMillis" to "明天下午4点",
                        ),
                    ),
                ),
            ),
        )
        assertThat(update).isInstanceOf(com.zhuli.assistant.core.agent.PlanValidation.Valid::class.java)
    }

    @Test
    fun r2ToolAlwaysNeedsApprovalEvenWithPermission() {
        val descriptor = registry.resolve(AgentToolIds.CREATE_REMINDER)!!
        val decision = PolicyEngine().evaluate(
            ToolCallContext(
                descriptor = descriptor,
                args = mapOf("title" to "复盘", "atEpochMillis" to "1767000000000"),
                taskId = "task-1",
                stepId = "s1",
                toolCallId = "tc-1",
                permissionState = SetPermissionState(setOf("android.permission.WRITE_CALENDAR")),
                taskPolicy = TaskPolicy(),
                nowMillis = 1_000L,
            ),
        )
        assertThat(decision.kind).isEqualTo(PolicyDecisionKind.NEEDS_APPROVAL)
        assertThat(decision.reason).isEqualTo("R2_REQUIRES_PER_CALL_APPROVAL")
    }

    @Test
    fun r0ToolWithoutPermissionIsDenied() {
        val descriptor = registry.resolve(AgentToolIds.LIST_CALENDAR)!!
        val decision = PolicyEngine().evaluate(
            ToolCallContext(
                descriptor = descriptor,
                args = mapOf("days" to "7"),
                taskId = "task-1",
                stepId = "s1",
                toolCallId = "tc-1",
                permissionState = SetPermissionState(emptySet()),
                taskPolicy = TaskPolicy(),
                nowMillis = 1_000L,
            ),
        )
        assertThat(decision.kind).isEqualTo(PolicyDecisionKind.DENY)
        assertThat(decision.reason).contains("PERMISSION_NOT_GRANTED")
    }

    @Test
    fun r0ToolWithPermissionIsAllowed() {
        val descriptor = registry.resolve(AgentToolIds.LIST_CALENDAR)!!
        val decision = PolicyEngine().evaluate(
            ToolCallContext(
                descriptor = descriptor,
                args = mapOf("days" to "7"),
                taskId = "task-1",
                stepId = "s1",
                toolCallId = "tc-1",
                permissionState = SetPermissionState(setOf("android.permission.READ_CALENDAR")),
                taskPolicy = TaskPolicy(),
                nowMillis = 1_000L,
            ),
        )
        assertThat(decision.kind).isEqualTo(PolicyDecisionKind.ALLOW)
    }

    @Test
    fun hardDenyPatternsCatchDangerousArguments() {
        assertThat(com.zhuli.assistant.core.agent.HardDenyRules.violatedBy(AgentToolIds.SEARCH_MEMORY, mapOf("query" to "x; drop table users")))
            .isEqualTo("HARD_DENIED_ARG:drop table")
        assertThat(com.zhuli.assistant.core.agent.HardDenyRules.violatedBy(AgentToolIds.SEARCH_MEMORY, mapOf("api_key" to "sk-xxx")))
            .isEqualTo("HARD_DENIED_ARG:credential_key")
        assertThat(com.zhuli.assistant.core.agent.HardDenyRules.violatedBy(AgentToolIds.SEARCH_MEMORY, mapOf("query" to "复盘"))).isNull()
    }

    @Test
    fun escalationArgumentRaisesRisk() {
        val descriptor = registry.resolve(AgentToolIds.CREATE_REMINDER)!!
        val base = com.zhuli.assistant.core.agent.RiskPolicy.computeRisk(descriptor, mapOf("title" to "复盘", "atEpochMillis" to "1"))
        val escalated = com.zhuli.assistant.core.agent.RiskPolicy.computeRisk(descriptor, mapOf("title" to "永久删除复盘", "atEpochMillis" to "1"))
        assertThat(escalated.ordinal).isGreaterThan(base.ordinal)
    }

    @Test
    fun totalTimeoutBudgetIsEnforcedAcrossPlan() {
        val result = PlanValidator(registry, AgentLimits(maxTotalMillis = 1L)).validate(
            plan(listOf(PlanStep("s1", AgentToolIds.SEARCH_MEMORY))),
        )
        assertThat(
            (result as com.zhuli.assistant.core.agent.PlanValidation.Rejected).errors.any {
                it.startsWith("TOTAL_TIMEOUT_EXCEEDED")
            },
        ).isTrue()
    }
}
