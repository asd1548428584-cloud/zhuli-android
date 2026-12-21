package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.RiskLevel
import org.junit.Test
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SkillValidatorTest {
    private val registry = ToolRegistry().apply {
        register(descriptor("calendar.read", RiskLevel.R0))
        register(descriptor("calendar.write", RiskLevel.R2))
        register(descriptor("todo.create", RiskLevel.R1))
    }

    private fun descriptor(
        toolId: String,
        risk: RiskLevel,
    ) = ToolDescriptor(
        toolId = toolId,
        version = "1.0.0",
        name = "Tool $toolId",
        description = "测试工具",
        inputJsonSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("title", buildJsonObject { put("type", "string") })
            })
        },
        riskLevel = risk,
        sideEffectClass = SideEffectClass.READ_ONLY,
        idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
        timeoutMillis = 5_000L,
    )

    private fun rawSkill(
        steps: Map<String, kotlinx.serialization.json.JsonElement> = linkedMapOf(),
        extraTopLevel: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
        requiredTools: List<String> = listOf("calendar.read"),
    ) = linkedMapOf<String, kotlinx.serialization.json.JsonElement>().apply {
        put("skillId", JsonPrimitive("demo.skill"))
        put("name", JsonPrimitive("示例技能"))
        put("description", JsonPrimitive("用于测试的技能"))
        put("version", JsonPrimitive("1.0.0"))
        put("scope", JsonPrimitive("personal"))
        put("requiredTools", buildJsonArray { requiredTools.forEach { add(JsonPrimitive(it)) } })
        put("inputSchema", buildJsonObject { put("type", "object") })
        put("steps", buildJsonArray { steps.values.forEach { add(it) } })
        put("limits", buildJsonObject { put("maxSteps", JsonPrimitive(10)) })
        put("riskPolicy", buildJsonObject { put("maxRisk", JsonPrimitive("R1")) })
        put("testCases", buildJsonArray { })
        put("createdBy", JsonPrimitive("user-1"))
        put("source", JsonPrimitive("experience"))
        put("createdAt", JsonPrimitive("1000"))
        put("updatedAt", JsonPrimitive("1000"))
        extraTopLevel.forEach { (k, v) -> put(k, v) }
    }

    private fun step(
        id: String,
        type: String,
        fields: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
    ) = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("type", JsonPrimitive(type))
        fields.forEach { (k, v) -> put(k, v) }
    }

    private fun validated(raw: Map<String, kotlinx.serialization.json.JsonElement>): SkillDsl =
        (SkillDslParser.parse(raw) as SkillParseResult.Parsed).skill

    @Test
    fun validSkillPasses() {
        val skill = validated(
            rawSkill(steps = linkedMapOf(
                "s1" to step("s1", "TOOL_CALL", linkedMapOf("toolId" to JsonPrimitive("calendar.read"))),
            )),
        )
        val result = SkillValidator(registry).validate(skill)
        assertThat(result).isInstanceOf(SkillValidation.Valid::class.java)
    }

    @Test
    fun unknownStepTypeIsRejected() {
        val parse = SkillDslParser.parse(
            rawSkill(steps = linkedMapOf("s1" to step("s1", "DYNAMIC_SCRIPT"))),
        )
        assertThat(parse).isInstanceOf(SkillParseResult.Rejected::class.java)
        assertThat((parse as SkillParseResult.Rejected).errors).contains("UNKNOWN_STEP_TYPE:DYNAMIC_SCRIPT")
    }

    @Test
    fun unknownFieldsAreRejected() {
        val withUnknownStepField = rawSkill(steps = linkedMapOf(
            "s1" to buildJsonObject {
                put("id", JsonPrimitive("s1"))
                put("type", JsonPrimitive("TOOL_CALL"))
                put("toolId", JsonPrimitive("calendar.read"))
                put("script", JsonPrimitive("eval(1)"))
            },
        ))
        val parse = SkillDslParser.parse(withUnknownStepField)
        assertThat(parse).isInstanceOf(SkillParseResult.Rejected::class.java)
        assertThat((parse as SkillParseResult.Rejected).errors).contains("UNKNOWN_STEP_FIELD:script")

        val withUnknownTop = rawSkill(extraTopLevel = mapOf("permissions" to buildJsonArray { }))
        val parse2 = SkillDslParser.parse(withUnknownTop)
        assertThat((parse2 as SkillParseResult.Rejected).errors).contains("UNKNOWN_TOP_LEVEL_FIELD:permissions")
    }

    @Test
    fun scriptHttpFileAndShellConstructsAreRejected() {
        // 未注册工具（含 shell/eval/HTTP 风格命名）直接被拒
        val shellSkill = validated(
            rawSkill(
                steps = linkedMapOf("s1" to step("s1", "TOOL_CALL", linkedMapOf("toolId" to JsonPrimitive("shell.exec")))),
                requiredTools = listOf("shell.exec"),
            ),
        )
        val shellResult = SkillValidator(registry).validate(shellSkill)
        assertThat((shellResult as SkillValidation.Rejected).errors.any { it.startsWith("TOOL_NOT_REGISTERED:") }).isTrue()

        // 条件中的动态脚本/反射构造被拒
        val evalCondition = validated(
            rawSkill(steps = linkedMapOf("s1" to step("s1", "CONDITION", linkedMapOf(
                "condition" to JsonPrimitive("eval('payload')"),
            )))),
        )
        val evalResult = SkillValidator(registry).validate(evalCondition)
        assertThat((evalResult as SkillValidation.Rejected).errors).contains("FORBIDDEN_CONDITION_CONSTRUCT")

        // 模板注入非白名单变量被拒
        val shellTemplate = validated(
            rawSkill(steps = linkedMapOf("s1" to step("s1", "TEXT_TEMPLATE", linkedMapOf(
                "template" to JsonPrimitive("{{system.secret}}"),
            )))),
        )
        val templateResult = SkillValidator(registry).validate(shellTemplate)
        assertThat((templateResult as SkillValidation.Rejected).errors).contains("TEMPLATE_VARIABLE_NOT_ALLOWED:system.secret")
    }

    @Test
    fun unregisteredToolIsRejected() {
        val skill = validated(
            rawSkill(
                steps = linkedMapOf("s1" to step("s1", "TOOL_CALL", linkedMapOf("toolId" to JsonPrimitive("shell.exec")))),
                requiredTools = listOf("shell.exec"),
            ),
        )
        val result = SkillValidator(registry).validate(skill)
        assertThat((result as SkillValidation.Rejected).errors.any { it.startsWith("TOOL_NOT_REGISTERED:") }).isTrue()
    }

    @Test
    fun allowlistExcludesUnlistedTools() {
        val skill = validated(
            rawSkill(
                requiredTools = listOf("todo.create"),
                steps = linkedMapOf(
                    "s1" to step("s1", "TOOL_CALL", linkedMapOf("toolId" to JsonPrimitive("todo.create"))),
                ),
            ),
        )
        val unrestricted = SkillValidator(registry).validate(skill)
        assertThat(unrestricted).isInstanceOf(SkillValidation.Valid::class.java)
        val restricted = SkillValidator(registry).validate(skill, allowlist = setOf("calendar.read"))
        assertThat((restricted as SkillValidation.Rejected).errors).contains("TOOL_NOT_IN_ALLOWLIST:todo.create")
    }

    @Test
    fun templateVariablesAreWhitelisted() {
        val ok = validated(
            rawSkill(steps = linkedMapOf("s1" to step("s1", "TEXT_TEMPLATE", linkedMapOf(
                "template" to JsonPrimitive("你好，{{input.name}}，上一步：{{steps.s1.output}}"),
            )))),
        )
        assertThat(SkillValidator(registry).validate(ok)).isInstanceOf(SkillValidation.Valid::class.java)
        val bad = validated(
            rawSkill(steps = linkedMapOf("s1" to step("s1", "TEXT_TEMPLATE", linkedMapOf(
                "template" to JsonPrimitive("{{env.HOME}}/{{secret.token}}"),
            )))),
        )
        val result = SkillValidator(registry).validate(bad)
        assertThat((result as SkillValidation.Rejected).errors.any { it.startsWith("TEMPLATE_VARIABLE_NOT_ALLOWED:") }).isTrue()
    }

    @Test
    fun riskPolicyCannotDowngradeToolRisk() {
        val skill = validated(
            rawSkill(
                requiredTools = listOf("calendar.write"),
                steps = linkedMapOf("s1" to step("s1", "TOOL_CALL", linkedMapOf("toolId" to JsonPrimitive("calendar.write")))),
            ),
        )
        val downgrade = skill.copy(riskPolicy = SkillRiskPolicy(maxRisk = RiskLevel.R0))
        val result = SkillValidator(registry).validate(downgrade)
        assertThat((result as SkillValidation.Rejected).errors).contains("RISK_POLICY_DOWNGRADES_TOOL")
    }

    @Test
    fun autoApproveIsOnlyAllowedForLowRisk() {
        val skill = validated(rawSkill())
        val highAuto = skill.copy(riskPolicy = SkillRiskPolicy(autoApproveBelow = RiskLevel.R2))
        val result = SkillValidator(registry).validate(highAuto)
        assertThat((result as SkillValidation.Rejected).errors).contains("AUTO_APPROVE_NOT_ALLOWED_FOR_HIGH_RISK")
    }

    @Test
    fun budgetEscalationIsRejected() {
        val skill = validated(rawSkill())
        val tooManySteps = skill.copy(
            steps = (1..11).map {
                SkillStep(id = "s$it", type = SkillStepType.TOOL_CALL, toolId = "calendar.read")
            },
            limits = skill.limits.copy(maxSteps = 10),
        )
        val result = SkillValidator(registry).validate(tooManySteps)
        assertThat((result as SkillValidation.Rejected).errors).contains("SKILL_TOO_MANY_STEPS")
    }
}
