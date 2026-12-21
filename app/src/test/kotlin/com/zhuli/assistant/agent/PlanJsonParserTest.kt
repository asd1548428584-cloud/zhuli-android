package com.zhuli.assistant.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.agent.AgentLimits
import com.zhuli.assistant.core.agent.PlanStep
import com.zhuli.assistant.core.agent.ToolDescriptor
import com.zhuli.assistant.core.agent.ToolRegistry
import com.zhuli.assistant.core.agent.SideEffectClass
import com.zhuli.assistant.core.agent.IdempotencyStrategy
import com.zhuli.assistant.core.model.policy.RiskLevel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class PlanJsonParserTest {
    private val validPlan = """
            {
              "summary": "先查记忆再建提醒",
              "steps": [
                {"toolId": "search_memory", "args": {"query": "复盘"}, "reason": "先看历史复盘"},
                {"toolId": "create_reminder", "args": {"title": "复盘", "atEpochMillis": "1767000000000"}, "reason": "建提醒"}
              ]
            }
        """.trimIndent()

    private fun registry() = ToolRegistry().apply {
        register(descriptor("search_memory", RiskLevel.R0, listOf("query")))
        register(descriptor("create_reminder", RiskLevel.R2, listOf("title", "atEpochMillis")))
    }

    private fun descriptor(toolId: String, risk: RiskLevel, required: List<String>) = ToolDescriptor(
        toolId = toolId,
        version = "1.0.0",
        name = toolId,
        description = "test",
        inputJsonSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("query", buildJsonObject { put("type", "string") })
                put("title", buildJsonObject { put("type", "string") })
                put("atEpochMillis", buildJsonObject { put("type", "integer") })
            })
            put("required", kotlinx.serialization.json.buildJsonArray {
                required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            })
        },
        riskLevel = risk,
        sideEffectClass = SideEffectClass.READ_ONLY,
        idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
        timeoutMillis = 5_000L,
    )

    @Test
    fun validPlanParsesWithGeneratedStepIds() {
        val result = PlanJsonParser.parse(validPlan, registry())
        assertThat(result).isInstanceOf(PlanParseResult.Parsed::class.java)
        val parsed = result as PlanParseResult.Parsed
        assertThat(parsed.summary).isEqualTo("先查记忆再建提醒")
        assertThat(parsed.steps).hasSize(2)
        assertThat(parsed.steps[0].stepId).isEqualTo("s1")
        assertThat(parsed.steps[1].stepId).isEqualTo("s2")
        assertThat(parsed.steps[1].args["atEpochMillis"]).isEqualTo("1767000000000")
    }

    @Test
    fun markdownCodeFenceIsTolerated() {
        val fenced = "```json\n" + validPlan + "\n```"
        val result = PlanJsonParser.parse(fenced, registry())
        assertThat(result).isInstanceOf(PlanParseResult.Parsed::class.java)
    }

    @Test
    fun plainCodeFenceIsTolerated() {
        val fenced = "```\n" + validPlan + "\n```"
        assertThat(PlanJsonParser.parse(fenced, registry())).isInstanceOf(PlanParseResult.Parsed::class.java)
    }

    @Test
    fun missingSummaryIsRejected() {
        val raw = """{"steps":[]}"""
        val result = PlanJsonParser.parse(raw, registry())
        assertThat(result).isInstanceOf(PlanParseResult.Rejected::class.java)
        assertThat((result as PlanParseResult.Rejected).code).isEqualTo("MISSING_FIELD:summary")
    }

    @Test
    fun missingStepsIsRejected() {
        val raw = """{"summary":"只有概要"}"""
        val result = PlanJsonParser.parse(raw, registry())
        assertThat((result as PlanParseResult.Rejected).code).isEqualTo("MISSING_FIELD:steps")
    }

    @Test
    fun unknownToolIsRejectedByValidator() {
        val raw = """{"summary":"x","steps":[{"toolId":"payment","args":{}}]}"""
        val result = PlanJsonParser.parse(raw, registry())
        assertThat(result).isInstanceOf(PlanParseResult.Rejected::class.java)
        assertThat((result as PlanParseResult.Rejected).code).isEqualTo("PLAN_REJECTED")
        assertThat((result as PlanParseResult.Rejected).detail).contains("TOOL_NOT_REGISTERED:payment")
    }

    @Test
    fun tooManyStepsIsRejected() {
        val stepJson = "{\"toolId\":\"search_memory\",\"args\":{\"query\":\"x\"}}"
        val raw = """{"summary":"太多步","steps":[${(1..9).joinToString(",") { stepJson }}]}"""
        val result = PlanJsonParser.parse(raw, registry(), AgentLimits(maxSteps = 8))
        assertThat((result as PlanParseResult.Rejected).code).isEqualTo("PLAN_TOO_MANY_STEPS")
    }

    @Test
    fun invalidArgumentTypeIsRejected() {
        val raw = """
            {"summary":"x","steps":[{"toolId":"create_reminder","args":{"title":"复盘","atEpochMillis":1767000000000}}]}
        """.trimIndent()
        val result = PlanJsonParser.parse(raw, registry())
        assertThat((result as PlanParseResult.Rejected).code).isEqualTo("INVALID_ARGUMENT_TYPE")
    }

    @Test
    fun malformedJsonIsRejectedWithFixedCode() {
        val result = PlanJsonParser.parse("这不是 JSON", registry())
        assertThat((result as PlanParseResult.Rejected).code).isEqualTo("INVALID_PLAN_JSON")
    }

    @Test
    fun emptyStepsIsRejected() {
        val raw = """{"summary":"x","steps":[]}"""
        val result = PlanJsonParser.parse(raw, registry())
        assertThat((result as PlanParseResult.Rejected).code).isEqualTo("PLAN_EMPTY")
    }

    @Test
    fun structuralParseStillAppliesValidatorWhenRegistryGiven() {
        val raw = """{"summary":"x","steps":[{"toolId":"payment","args":{}}]}"""
        val result = PlanJsonParser.parse(raw, registry())
        assertThat(result).isInstanceOf(PlanParseResult.Rejected::class.java)
    }

    @Test
    fun stripCodeFenceLeavesPlainTextUnchanged() {
        assertThat(PlanJsonParser.stripCodeFence("{\"summary\":\"x\"}")).isEqualTo("{\"summary\":\"x\"}")
    }

    @Test
    fun stepWithoutArgsDefaultsToEmptyMap() {
        val raw = """{"summary":"x","steps":[{"toolId":"search_memory"}]}"""
        val result = PlanJsonParser.parse(raw) as PlanParseResult.Parsed
        assertThat(result.steps.single().args).isEmpty()
    }
}
