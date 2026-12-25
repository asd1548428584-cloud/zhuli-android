package com.zhuli.assistant.learning

import com.zhuli.assistant.agent.AgentToolIds

/**
 * 技能 DSL JSON 导入校验（A10 / §9.3）。
 *
 * 说明：core:agent 的 SkillDslParser/SkillValidator 依赖 kotlinx.serialization.json，
 * 而 :app 当前未声明该依赖（也不允许在本批改动 build.gradle.kts）。为保证本批可编译，
 * 这里实现一份与 SkillGrammar 对齐的纯 JVM 校验：同样的字段白名单、同样的步骤类型、
 * 同样的条件/模板/风险规则；校验通过后把原始 JSON 文本作为 dslJson 持久化。
 * lead 在给 :app 加上 kotlinx.serialization.json 与 :core:brief 依赖后，可无缝切换到
 * SkillDslParser.parse + SkillValidator.validate（本文件的错误码已对齐）。
 */
object SkillImportParser {
    const val CODE_MALFORMED_JSON: String = "MALFORMED_JSON"

    private val TOP_LEVEL_KEYS = linkedSetOf(
        "skillId", "name", "description", "version", "scope", "requiredTools",
        "inputSchema", "steps", "limits", "riskPolicy", "testCases",
        "createdBy", "source", "createdAt", "updatedAt",
    )
    private val STEP_KEYS = linkedSetOf(
        "id", "type", "toolId", "toolVersion", "args", "condition",
        "template", "waitState", "branchOnTrue", "branchOnFalse", "description",
    )
    private val STEP_TYPE_NAMES = setOf(
        "TOOL_CALL", "CONDITION", "TEXT_TEMPLATE", "WAIT_STATE", "CREATE_INTERNAL_TASK", "REQUEST_APPROVAL",
    )
    private val RISK_LEVELS = setOf("R0", "R1", "R2", "R3")

    private val SKILL_ID = Regex("^[a-z][a-z0-9_.-]{1,63}$")
    private val VERSION = Regex("^\\d+\\.\\d+\\.\\d+([-.+][0-9A-Za-z.-]+)?$")
    private val CONDITION = Regex(
        "^((?:input|steps)\\.[A-Za-z0-9_.]+)\\s*(==|!=|>|>=|<|<=)\\s*('[^']*'|\"[^\"]*\"|-?\\d+(\\.\\d+)?)$",
    )
    private val VARIABLE = Regex("\\{\\{\\s*([A-Za-z0-9_.]+)\\s*\\}\\}")
    private val FORBIDDEN = listOf(
        "eval", "exec", "function(", "require(", "import ", "runtime", "reflect", "process",
        ";", "&&", "||", "\${", "`", "new ", "class ",
    )

    /** 与 Agent 实际注册工具（AgentToolIds）保持单一事实来源；未列出的工具 fail-closed 拒绝。 */
    val KNOWN_TOOLS: Set<String> = setOf(
        AgentToolIds.SEARCH_MEMORY,
        AgentToolIds.LIST_REMINDERS,
        AgentToolIds.LIST_CALENDAR,
        AgentToolIds.CREATE_REMINDER,
        AgentToolIds.CREATE_CALENDAR_EVENT,
        AgentToolIds.DELETE_CALENDAR_EVENT,
    )

    sealed interface Result {
        data class Parsed(
            val skillId: String,
            val name: String,
            val description: String,
            val version: String,
            val scope: String,
            val createdBy: String,
            val source: String,
            val dslJson: String,
            val warnings: List<String>,
        ) : Result

        data class Rejected(val errors: List<String>) : Result
    }

    fun parse(rawJson: String): Result {
        val errors = mutableListOf<String>()
        val root = runCatching { JsonParser(rawJson).parseValue() }.getOrNull()
            ?: return Result.Rejected(listOf(CODE_MALFORMED_JSON))
        if (root !is Map<*, *>) return Result.Rejected(listOf("ROOT_NOT_OBJECT"))
        @Suppress("UNCHECKED_CAST")
        val raw = root as Map<String, Any?>

        raw.keys.filter { it !in TOP_LEVEL_KEYS }.sorted().forEach { errors += "UNKNOWN_TOP_LEVEL_FIELD:$it" }

        val skillId = string(raw["skillId"], "skillId", errors) ?: return Result.Rejected(errors)
        val name = string(raw["name"], "name", errors) ?: return Result.Rejected(errors)
        val description = string(raw["description"], "description", errors) ?: return Result.Rejected(errors)
        val version = string(raw["version"], "version", errors) ?: return Result.Rejected(errors)
        val scope = string(raw["scope"], "scope", errors) ?: return Result.Rejected(errors)
        val createdBy = string(raw["createdBy"], "createdBy", errors) ?: return Result.Rejected(errors)
        val source = string(raw["source"], "source", errors) ?: return Result.Rejected(errors)
        if (!SKILL_ID.matches(skillId)) errors += "INVALID_SKILL_ID"
        if (!VERSION.matches(version)) errors += "INVALID_SKILL_VERSION"
        if (name.isBlank()) errors += "EMPTY_SKILL_NAME"
        if (description.isBlank()) errors += "EMPTY_SKILL_DESCRIPTION"
        if (scope.isBlank()) errors += "EMPTY_SKILL_SCOPE"
        if (createdBy.isBlank()) errors += "EMPTY_CREATED_BY"

        val requiredTools = stringList(raw["requiredTools"], "requiredTools", errors)
        requiredTools.forEach { toolId ->
            if (toolId !in KNOWN_TOOLS) errors += "TOOL_NOT_REGISTERED:$toolId"
        }

        val steps = parseSteps(raw["steps"], errors)
        if (steps.isEmpty()) errors += "EMPTY_SKILL_STEPS"
        if (steps.size > 10) errors += "SKILL_TOO_MANY_STEPS"
        val toolCalls = steps.count { it.type == "TOOL_CALL" }
        if (toolCalls > 20) errors += "SKILL_TOO_MANY_TOOL_CALLS"

        parseLimits(raw["limits"], errors)
        parseRisk(raw["riskPolicy"], errors)

        if (errors.isNotEmpty()) return Result.Rejected(errors)
        return Result.Parsed(
            skillId = skillId,
            name = name,
            description = description,
            version = version,
            scope = scope,
            createdBy = createdBy,
            source = source,
            dslJson = rawJson.trim(),
            warnings = emptyList(),
        )
    }

    private data class ParsedStep(val id: String, val type: String)

    private fun parseSteps(element: Any?, errors: MutableList<String>): List<ParsedStep> {
        if (element == null) {
            errors += "MISSING_FIELD:steps"
            return emptyList()
        }
        if (element !is List<*>) {
            errors += "FIELD_NOT_ARRAY:steps"
            return emptyList()
        }
        return element.mapIndexedNotNull { index, raw ->
            if (raw !is Map<*, *>) {
                errors += "STEP_NOT_OBJECT:$index"
                return@mapIndexedNotNull null
            }
            @Suppress("UNCHECKED_CAST")
            val step = raw as Map<String, Any?>
            step.keys.filter { it !in STEP_KEYS }.sorted().forEach { errors += "UNKNOWN_STEP_FIELD:$it" }
            val id = string(step["id"], "steps[$index].id", errors) ?: return@mapIndexedNotNull null
            val typeName = string(step["type"], "steps[$index].type", errors)
            val type = typeName?.takeIf { it in STEP_TYPE_NAMES }
            if (type == null) {
                errors += if (typeName == null) "MISSING_FIELD:steps[$index].type" else "UNKNOWN_STEP_TYPE:$typeName"
                return@mapIndexedNotNull null
            }
            when (type) {
                "TOOL_CALL" -> {
                    val toolId = string(step["toolId"], "steps[$index].toolId", errors)
                    if (toolId == null) errors += "MISSING_TOOL_ID:$id"
                    else if (toolId !in KNOWN_TOOLS) errors += "TOOL_NOT_REGISTERED:$toolId"
                }
                "CONDITION" -> {
                    val condition = string(step["condition"], "steps[$index].condition", errors)
                    if (condition == null) errors += "MISSING_CONDITION:$id"
                    else validateCondition(condition, errors)
                }
                "TEXT_TEMPLATE" -> {
                    val template = string(step["template"], "steps[$index].template", errors)
                    if (template == null) errors += "MISSING_TEMPLATE:$id"
                    else validateTemplate(template, errors)
                }
                "WAIT_STATE" -> {
                    val waitState = string(step["waitState"], "steps[$index].waitState", errors)
                    if (waitState == null) errors += "MISSING_WAIT_STATE:$id"
                }
                "CREATE_INTERNAL_TASK", "REQUEST_APPROVAL" -> {}
            }
            ParsedStep(id, type)
        }
    }

    private fun validateCondition(condition: String, errors: MutableList<String>) {
        if (FORBIDDEN.any { condition.contains(it, ignoreCase = true) }) {
            errors += "FORBIDDEN_CONDITION_CONSTRUCT"
            return
        }
        if (!CONDITION.matches(condition)) errors += "INVALID_CONDITION_GRAMMAR"
    }

    private fun validateTemplate(template: String, errors: MutableList<String>) {
        if (template.length > 2_000) errors += "TEMPLATE_TOO_LONG"
        VARIABLE.findAll(template).forEach { match ->
            val variable = match.groups[1]!!.value
            if (!variable.startsWith("input.") && !variable.startsWith("steps.")) {
                errors += "TEMPLATE_VARIABLE_NOT_ALLOWED:$variable"
            }
        }
    }

    private fun parseLimits(element: Any?, errors: MutableList<String>) {
        if (element == null) return
        if (element !is Map<*, *>) {
            errors += "FIELD_NOT_OBJECT:limits"
            return
        }
        @Suppress("UNCHECKED_CAST")
        val limits = element as Map<String, Any?>
        val allowed = setOf("maxSteps", "maxToolCalls", "maxTotalMillis", "maxTemplateChars")
        limits.keys.filter { it !in allowed }.sorted().forEach { errors += "UNKNOWN_LIMITS_FIELD:$it" }
    }

    private fun parseRisk(element: Any?, errors: MutableList<String>) {
        if (element == null) return
        if (element !is Map<*, *>) {
            errors += "FIELD_NOT_OBJECT:riskPolicy"
            return
        }
        @Suppress("UNCHECKED_CAST")
        val risk = element as Map<String, Any?>
        val allowed = setOf("maxRisk", "autoApproveBelow")
        risk.keys.filter { it !in allowed }.sorted().forEach { errors += "UNKNOWN_RISK_FIELD:$it" }
        risk["maxRisk"]?.let { level -> if (level.toString() !in RISK_LEVELS) errors += "INVALID_RISK_LEVEL:maxRisk:${level}" }
        risk["autoApproveBelow"]?.let {
            if (it.toString() !in RISK_LEVELS) errors += "INVALID_RISK_LEVEL:autoApproveBelow:${it}"
        }
    }

    private fun string(element: Any?, name: String, errors: MutableList<String>): String? {
        if (element == null) {
            errors += "MISSING_FIELD:$name"
            return null
        }
        if (element !is String || element.isBlank()) {
            errors += "FIELD_NOT_STRING:$name"
            return null
        }
        return element
    }

    private fun stringList(element: Any?, name: String, errors: MutableList<String>): List<String> {
        if (element == null) return emptyList()
        if (element !is List<*>) {
            errors += "FIELD_NOT_ARRAY:$name"
            return emptyList()
        }
        return element.mapNotNull { item ->
            if (item !is String) {
                errors += "FIELD_NOT_STRING:$name"
                null
            } else {
                item
            }
        }
    }

    /** 极简 JSON 解析器（纯 JVM）：产出 Map/List/String/Number(Boolean)/null。 */
    private class JsonParser(val text: String) {
        private var position = 0

        fun parseValue(): Any? {
            skipWhitespace()
            return when (peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expectWord("true"); true }
                'f' -> { expectWord("false"); false }
                'n' -> { expectWord("null"); null }
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                read()
                return result
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                result[key] = parseValue()
                skipWhitespace()
                when (read()) {
                    ',' -> continue
                    '}' -> return result
                    else -> error("MALFORMED_JSON")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                read()
                return result
            }
            while (true) {
                skipWhitespace()
                result += parseValue()
                skipWhitespace()
                when (read()) {
                    ',' -> continue
                    ']' -> return result
                    else -> error("MALFORMED_JSON")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                val ch = read()
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        val escaped = read()
                        when (escaped) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = text.substring(position, position + 4)
                                position += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> sb.append(escaped)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
        }

        private fun parseNumber(): String {
            val start = position
            while (position < text.length && text[position] !in ",]} \t\r\n") position++
            return text.substring(start, position)
        }

        private fun expectWord(word: String) {
            if (!text.startsWith(word, position)) error("MALFORMED_JSON")
            position += word.length
        }

        private fun peek(): Char = if (position >= text.length) '\u0000' else text[position]

        private fun read(): Char {
            if (position >= text.length) error("UNEXPECTED_END")
            return text[position++]
        }

        private fun skipWhitespace() {
            while (position < text.length && text[position].isWhitespace()) position++
        }

        private fun expect(expected: Char) {
            if (read() != expected) error("EXPECTED_$expected")
        }
    }
}
