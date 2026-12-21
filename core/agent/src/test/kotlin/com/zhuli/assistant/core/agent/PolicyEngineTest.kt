package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.RiskLevel
import org.junit.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class PolicyEngineTest {
    private fun descriptor(
        toolId: String,
        risk: RiskLevel,
        permissions: List<String> = emptyList(),
    ) = ToolDescriptor(
        toolId = toolId,
        version = "1.0.0",
        name = "Tool $toolId",
        description = "测试工具",
        inputJsonSchema = buildJsonObject { put("type", "object") },
        riskLevel = risk,
        sideEffectClass = SideEffectClass.READ_ONLY,
        idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
        timeoutMillis = 5_000L,
        permissions = permissions,
    )

    private fun context(
        descriptor: ToolDescriptor,
        args: Map<String, String> = emptyMap(),
        granted: Set<String> = descriptor.permissions.toSet(),
        policy: TaskPolicy = TaskPolicy(allowInternalWrites = true, authorizedScopes = setOf("personal")),
        modelReported: RiskLevel? = null,
    ) = ToolCallContext(
        descriptor = descriptor,
        args = args,
        taskId = "task-1",
        stepId = "step-1",
        toolCallId = "call-1",
        permissionState = SetPermissionState(granted),
        taskPolicy = policy,
        nowMillis = 1_000L,
        modelReportedRiskLevel = modelReported,
    )

    @Test
    fun r0ReadOnlyIsAllowed() {
        val decision = PolicyEngine().evaluate(context(descriptor("memory.search", RiskLevel.R0)))
        assertThat(decision.kind).isEqualTo(PolicyDecisionKind.ALLOW)
        assertThat(decision.riskLevel).isEqualTo(RiskLevel.R0)
    }

    @Test
    fun r1InsidePolicyIsAllowedAndRecorded() {
        val decision = PolicyEngine().evaluate(context(descriptor("todo.create", RiskLevel.R1)))
        assertThat(decision.kind).isEqualTo(PolicyDecisionKind.ALLOW)
        assertThat(decision.reason).isEqualTo("RECORDED_REVERSIBLE")
    }

    @Test
    fun r1OutsidePolicyNeedsApproval() {
        val decision = PolicyEngine().evaluate(
            context(descriptor("todo.create", RiskLevel.R1), policy = TaskPolicy(allowInternalWrites = false)),
        )
        assertThat(decision.kind).isEqualTo(PolicyDecisionKind.NEEDS_APPROVAL)
        assertThat(decision.reason).isEqualTo("R1_OUTSIDE_TASK_POLICY")
    }

    @Test
    fun r2AlwaysNeedsPerCallApprovalEvenIfSameToolApprovedBefore() {
        val engine = PolicyEngine()
        val tool = descriptor("calendar.write", RiskLevel.R2, permissions = listOf("calendar.write"))
        val first = engine.evaluate(context(tool, granted = setOf("calendar.write")))
        val second = engine.evaluate(
            context(
                descriptor("calendar.write", RiskLevel.R2, permissions = listOf("calendar.write")),
                granted = setOf("calendar.write"),
            ),
        )
        assertThat(first.kind).isEqualTo(PolicyDecisionKind.NEEDS_APPROVAL)
        assertThat(second.kind).isEqualTo(PolicyDecisionKind.NEEDS_APPROVAL)
        assertThat(first.reason).isEqualTo("R2_REQUIRES_PER_CALL_APPROVAL")
    }

    @Test
    fun r3IsDeniedInV1() {
        val decision = PolicyEngine().evaluate(context(descriptor("payment.send", RiskLevel.R3)))
        assertThat(decision.kind).isEqualTo(PolicyDecisionKind.DENY)
        assertThat(decision.reason).isEqualTo("R3_NOT_EXECUTABLE_IN_V1")
    }

    @Test
    fun hardDeniedToolNamesAreDenied() {
        listOf("shell.exec", "rootFs", "dropTable", "evalCode").forEach { toolId ->
            val decision = PolicyEngine().evaluate(context(descriptor(toolId, RiskLevel.R0)))
            assertThat(decision.kind).isEqualTo(PolicyDecisionKind.DENY)
            assertThat(decision.reason).startsWith("HARD_DENIED_TOOL:")
        }
    }

    @Test
    fun hardDeniedArgumentsAreDenied() {
        val dangerous = listOf(
            mapOf("cmd" to "rm -rf /", "x" to "1"),
            mapOf("sql" to "DROP TABLE notes", "x" to "1"),
            mapOf("path" to "/etc/passwd", "x" to "1"),
            mapOf("apiKey" to "sk-synthetic-123", "x" to "1"),
            mapOf("password" to "synthetic-pass", "x" to "1"),
        )
        dangerous.forEach { args ->
            val decision = PolicyEngine().evaluate(context(descriptor("generic.tool", RiskLevel.R0), args = args))
            assertThat(decision.kind).isEqualTo(PolicyDecisionKind.DENY)
            assertThat(decision.reason).startsWith("HARD_DENIED_ARG:")
        }
    }

    @Test
    fun declaredPermissionsWithoutSystemGrantAreDenied() {
        val tool = descriptor("calendar.read", RiskLevel.R0, permissions = listOf("android.permission.READ_CALENDAR"))
        val ungranted = PolicyEngine().evaluate(context(tool, granted = emptySet()))
        assertThat(ungranted.kind).isEqualTo(PolicyDecisionKind.DENY)
        assertThat(ungranted.reason).isEqualTo("PERMISSION_NOT_GRANTED:android.permission.READ_CALENDAR")
        val granted = PolicyEngine().evaluate(context(tool, granted = setOf("android.permission.READ_CALENDAR")))
        assertThat(granted.kind).isEqualTo(PolicyDecisionKind.ALLOW)
    }

    @Test
    fun modelReportedRiskIsIgnored() {
        val tool = descriptor("calendar.write", RiskLevel.R2)
        val decision = PolicyEngine().evaluate(
            context(tool, modelReported = RiskLevel.R0),
        )
        assertThat(decision.kind).isEqualTo(PolicyDecisionKind.NEEDS_APPROVAL)
        assertThat(decision.riskLevel).isEqualTo(RiskLevel.R2)
    }

    @Test
    fun destructiveArgumentsEscalateRisk() {
        val tool = descriptor("todo.delete", RiskLevel.R1)
        val plain = PolicyEngine().evaluate(context(tool, args = mapOf("id" to "42")))
        val forced = PolicyEngine().evaluate(context(tool, args = mapOf("id" to "42", "force" to "true")))
        assertThat(plain.riskLevel).isEqualTo(RiskLevel.R1)
        assertThat(forced.riskLevel).isEqualTo(RiskLevel.R2)
    }
}
