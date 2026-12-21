package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.RiskLevel
import org.junit.Test
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class PlanValidatorTest {
    private fun descriptor(
        toolId: String,
        risk: RiskLevel,
        schema: kotlinx.serialization.json.JsonElement,
        timeoutMillis: Long = 5_000L,
    ) = ToolDescriptor(
        toolId = toolId,
        version = "1.0.0",
        name = "Tool $toolId",
        description = "测试工具",
        inputJsonSchema = schema,
        riskLevel = risk,
        sideEffectClass = SideEffectClass.READ_ONLY,
        idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
        timeoutMillis = timeoutMillis,
    )

    private fun objectSchema(
        required: List<String>,
        props: Map<String, String> = mapOf("title" to "string"),
        additional: Boolean? = null,
    ) = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            props.forEach { (k, t) -> put(k, buildJsonObject { put("type", t) }) }
        })
        if (required.isNotEmpty()) {
            put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
        }
        if (additional != null) put("additionalProperties", JsonPrimitive(additional))
    }

    private fun plan(steps: List<PlanStep>) = AgentPlan(
        planId = "plan-1",
        taskId = "task-1",
        version = 1,
        steps = steps,
        createdAt = 1_000L,
    )

    private fun registry() = ToolRegistry().apply {
        register(descriptor("calendar.read", RiskLevel.R0, objectSchema(required = emptyList(), props = mapOf("q" to "string"))))
        register(
            descriptor(
                "calendar.write",
                RiskLevel.R2,
                objectSchema(required = listOf("title"), props = mapOf("title" to "string", "attendees" to "integer"), additional = false),
            ),
        )
    }

    @Test
    fun validPlanPasses() {
        val result = PlanValidator(registry()).validate(
            plan(listOf(PlanStep("s1", "calendar.read", args = mapOf("q" to "今天")))),
        )
        assertThat(result).isInstanceOf(PlanValidation.Valid::class.java)
    }

    @Test
    fun tooManyStepsIsRejected() {
        val steps = (1..21).map { PlanStep("s$it", "calendar.read") }
        val result = PlanValidator(registry(), AgentLimits(maxSteps = 20)).validate(plan(steps))
        assertThat((result as PlanValidation.Rejected).errors).contains("TOO_MANY_STEPS:21>20")
    }

    @Test
    fun unregisteredToolIsRejected() {
        val result = PlanValidator(registry()).validate(plan(listOf(PlanStep("s1", "shell.exec"))))
        assertThat((result as PlanValidation.Rejected).errors).contains("TOOL_NOT_REGISTERED:shell.exec:latest")
    }

    @Test
    fun argumentSchemaIsValidated() {
        val validator = PlanValidator(registry())
        val missingRequired = validator.validate(
            plan(listOf(PlanStep("s1", "calendar.write", args = mapOf("start" to "09:00")))),
        )
        assertThat((missingRequired as PlanValidation.Rejected).errors).contains("MISSING_REQUIRED_ARGUMENT:title")
        val wrongType = validator.validate(
            plan(listOf(PlanStep("s1", "calendar.write", args = mapOf("title" to "站会", "attendees" to "abc")))),
        )
        assertThat((wrongType as PlanValidation.Rejected).errors).contains("ARGUMENT_TYPE_MISMATCH:attendees:integer")
        val unknownArg = validator.validate(
            plan(listOf(PlanStep("s1", "calendar.write", args = mapOf("title" to "站会", "evil" to "1")))),
        )
        assertThat((unknownArg as PlanValidation.Rejected).errors).contains("UNKNOWN_ARGUMENT:evil")
    }

    @Test
    fun cycleAndSelfDependencyAreRejected() {
        val validator = PlanValidator(registry())
        val cycle = validator.validate(
            plan(listOf(
                PlanStep("s1", "calendar.read", dependsOn = listOf("s2")),
                PlanStep("s2", "calendar.read", dependsOn = listOf("s1")),
            )),
        )
        assertThat((cycle as PlanValidation.Rejected).errors.any { it.startsWith("CYCLE_DETECTED") }).isTrue()
        val self = validator.validate(plan(listOf(PlanStep("s1", "calendar.read", dependsOn = listOf("s1")))))
        assertThat((self as PlanValidation.Rejected).errors).contains("SELF_DEPENDENCY:s1")
    }

    @Test
    fun totalTimeoutBudgetIsEnforced() {
        val slow = ToolRegistry().apply {
            register(
                descriptor(
                    "slow.tool",
                    RiskLevel.R0,
                    objectSchema(required = emptyList()),
                    timeoutMillis = 700_000L,
                ),
            )
        }
        val result = PlanValidator(slow, AgentLimits(maxTotalMillis = 600_000L)).validate(
            plan(listOf(PlanStep("s1", "slow.tool"))),
        )
        assertThat((result as PlanValidation.Rejected).errors).contains("TOTAL_TIMEOUT_EXCEEDED:700000>600000")
    }
}
