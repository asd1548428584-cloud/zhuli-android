package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SkillImportParserTest {
    private fun validSkill(): String = """
            {
              "skillId": "demo.skill",
              "name": "示例技能",
              "description": "用于测试",
              "version": "1.0.0",
              "scope": "personal",
              "requiredTools": ["list_calendar"],
              "inputSchema": {"type": "object"},
              "steps": [{"id":"s1","type":"TOOL_CALL","toolId":"list_calendar"}],
              "limits": {"maxSteps": 10},
              "riskPolicy": {"maxRisk": "R1"},
              "testCases": [],
              "createdBy": "user-1",
              "source": "experience"
            }
        """.trimIndent()

    @Test
    fun validSkillParses() {
        val result = SkillImportParser.parse(validSkill())
        assertThat(result).isInstanceOf(SkillImportParser.Result.Parsed::class.java)
        val parsed = result as SkillImportParser.Result.Parsed
        assertThat(parsed.skillId).isEqualTo("demo.skill")
        assertThat(parsed.version).isEqualTo("1.0.0")
        assertThat(parsed.dslJson).contains("demo.skill")
    }

    @Test
    fun malformedJsonIsRejected() {
        val result = SkillImportParser.parse("{ not json")
        assertThat(result).isInstanceOf(SkillImportParser.Result.Rejected::class.java)
        assertThat((result as SkillImportParser.Result.Rejected).errors)
            .contains(SkillImportParser.CODE_MALFORMED_JSON)
    }

    @Test
    fun unknownTopLevelFieldIsRejected() {
        val json = validSkill().removeSuffix("}").trimEnd() + ",\"permissions\":[]}"
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors)
            .contains("UNKNOWN_TOP_LEVEL_FIELD:permissions")
    }

    @Test
    fun unknownStepTypeIsRejected() {
        val json = validSkill().replace("\"TOOL_CALL\"", "\"DYNAMIC_SCRIPT\"")
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors)
            .contains("UNKNOWN_STEP_TYPE:DYNAMIC_SCRIPT")
    }

    @Test
    fun unregisteredToolIsRejected() {
        val json = validSkill().replace("\"list_calendar\"", "\"shell.exec\"")
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors.any { it.startsWith("TOOL_NOT_REGISTERED:") }).isTrue()
    }

    @Test
    fun forbiddenConditionConstructIsRejected() {
        val json = validSkill().replace(
            "\"steps\": [{\"id\":\"s1\",\"type\":\"TOOL_CALL\",\"toolId\":\"list_calendar\"}],",
            "\"steps\": [{\"id\":\"s1\",\"type\":\"CONDITION\",\"condition\":\"eval('payload')\"}],",
        )
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors)
            .contains("FORBIDDEN_CONDITION_CONSTRUCT")
    }

    @Test
    fun templateBadVariableIsRejected() {
        val json = validSkill().replace(
            "\"steps\": [{\"id\":\"s1\",\"type\":\"TOOL_CALL\",\"toolId\":\"list_calendar\"}],",
            "\"steps\": [{\"id\":\"s1\",\"type\":\"TEXT_TEMPLATE\",\"template\":\"{{secret.token}}\"}],",
        )
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors.any { it.startsWith("TEMPLATE_VARIABLE_NOT_ALLOWED:") }).isTrue()
    }

    @Test
    fun missingRequiredFieldIsRejected() {
        val json = validSkill().replace("\"name\": \"示例技能\",", "")
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors).contains("MISSING_FIELD:name")
    }

    @Test
    fun invalidSkillIdIsRejected() {
        val json = validSkill().replace("\"demo.skill\"", "\"DemoSkill\"")
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors).contains("INVALID_SKILL_ID")
    }

    @Test
    fun missingStepsIsRejected() {
        val json = validSkill().replace(
            "\"steps\": [{\"id\":\"s1\",\"type\":\"TOOL_CALL\",\"toolId\":\"list_calendar\"}],",
            "",
        )
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors).contains("EMPTY_SKILL_STEPS")
    }

    @Test
    fun legacyDotStyleToolIdIsRejected() {
        // B6：点分旧式工具 ID（calendar.read）不再是合法工具，必须 fail-closed。
        val json = validSkill().replace("\"list_calendar\"", "\"calendar.read\"")
        val result = SkillImportParser.parse(json)
        assertThat((result as SkillImportParser.Result.Rejected).errors.any { it.startsWith("TOOL_NOT_REGISTERED:") }).isTrue()
    }
}
