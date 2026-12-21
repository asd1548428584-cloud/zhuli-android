package com.zhuli.assistant.core.agent

import com.zhuli.assistant.core.model.policy.RiskLevel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * V1.4 §9.3 Skill DSL 最低要求 + §9.4 生命周期 + 版本/回滚。
 *
 * 允许的步骤类型只有六种：调用白名单工具、条件判断、文本模板、等待状态、
 * 创建内部任务、请求审批。拒绝动态脚本/eval/任意 HTTP/任意文件读写/反射/
 * 动态类加载/shell/未注册工具/扩大权限；技能不能更改安全内核。
 */
enum class SkillStepType {
    TOOL_CALL,
    CONDITION,
    TEXT_TEMPLATE,
    WAIT_STATE,
    CREATE_INTERNAL_TASK,
    REQUEST_APPROVAL,
}

data class SkillStep(
    val id: String,
    val type: SkillStepType,
    val toolId: String? = null,
    val toolVersion: String? = null,
    val args: Map<String, String> = emptyMap(),
    val condition: String? = null,
    val template: String? = null,
    val waitState: String? = null,
    val branchOnTrue: String? = null,
    val branchOnFalse: String? = null,
    val description: String = "",
)

data class SkillLimits(
    val maxSteps: Int = 10,
    val maxToolCalls: Int = 20,
    val maxTotalMillis: Long = 120_000L,
    val maxTemplateChars: Int = 2_000,
)

data class SkillRiskPolicy(
    val maxRisk: RiskLevel = RiskLevel.R1,
    val autoApproveBelow: RiskLevel = RiskLevel.R0,
)

data class SkillTestCase(
    val name: String,
    val input: Map<String, String> = emptyMap(),
    val expectSteps: List<String> = emptyList(),
)

data class SkillDsl(
    val skillId: String,
    val name: String,
    val description: String,
    val version: String,
    val scope: String,
    val requiredTools: List<String>,
    val inputSchema: JsonElement,
    val steps: List<SkillStep>,
    val limits: SkillLimits = SkillLimits(),
    val riskPolicy: SkillRiskPolicy = SkillRiskPolicy(),
    val testCases: List<SkillTestCase> = emptyList(),
    val createdBy: String,
    val source: String,
    val createdAt: Long,
    val updatedAt: Long,
)

internal object SkillGrammar {
    val SKILL_ID = Regex("^[a-z][a-z0-9_.-]{1,63}$")
    val VERSION = Regex("^\\d+\\.\\d+\\.\\d+([-.+][0-9A-Za-z.-]+)?$")
    val CONDITION = Regex(
        "^((?:input|steps)\\.[A-Za-z0-9_.]+)\\s*(==|!=|>|>=|<|<=)\\s*('[^']*'|\"[^\"]*\"|-?\\d+(\\.\\d+)?)$",
    )
    val VARIABLE = Regex("\\{\\{\\s*([A-Za-z0-9_.]+)\\s*\\}\\}")
    val FORBIDDEN = listOf(
        "eval", "exec", "function(", "require(", "import ", "runtime", "reflect", "process",
        ";", "&&", "||", "\u0024{", "`", "new ", "class ",
    )
}

internal object SkillChecks {
    fun validateCondition(condition: String, errors: MutableList<String>) {
        if (SkillGrammar.FORBIDDEN.any { condition.contains(it, ignoreCase = true) }) {
            errors += "FORBIDDEN_CONDITION_CONSTRUCT"
            return
        }
        if (!SkillGrammar.CONDITION.matches(condition)) errors += "INVALID_CONDITION_GRAMMAR"
    }

    fun validateTemplate(template: String, maxChars: Int, errors: MutableList<String>) {
        if (template.length > maxChars) errors += "TEMPLATE_TOO_LONG"
        SkillGrammar.VARIABLE.findAll(template).forEach { match ->
            val variable = match.groups[1]!!.value
            if (!variable.startsWith("input.") && !variable.startsWith("steps.")) {
                errors += "TEMPLATE_VARIABLE_NOT_ALLOWED:$variable"
            }
        }
    }

    /** 条件求值骨架：仅支持 input.* 或 steps.* 的相等/不等比较，其余保守为假。 */
    fun evaluateCondition(
        condition: String?,
        input: Map<String, String>,
        outputs: Map<String, Map<String, String>>,
    ): Boolean {
        if (condition == null) return true
        val match = SkillGrammar.CONDITION.find(condition) ?: return false
        val subject = match.groups[1]!!.value
        val operator = match.groups[2]!!.value
        val expected = match.groups[3]!!.value.trim('\'').trim('"')
        val actual = when {
            subject.startsWith("input.") -> input[subject.substringAfter("input.")]
            subject.startsWith("steps.") -> {
                val parts = subject.substringAfter("steps.").split('.')
                if (parts.size == 2) outputs[parts[0]]?.get(parts[1]) else null
            }
            else -> null
        }
        return when (operator) {
            "==" -> actual == expected
            "!=" -> actual != expected
            else -> false
        }
    }
}

sealed interface SkillParseResult {
    data class Parsed(val skill: SkillDsl) : SkillParseResult

    data class Rejected(val errors: List<String>) : SkillParseResult
}

object SkillDslParser {
    private val TOP_LEVEL_KEYS = linkedSetOf(
        "skillId", "name", "description", "version", "scope", "requiredTools",
        "inputSchema", "steps", "limits", "riskPolicy", "testCases",
        "createdBy", "source", "createdAt", "updatedAt",
    )
    private val STEP_KEYS = linkedSetOf(
        "id", "type", "toolId", "toolVersion", "args", "condition",
        "template", "waitState", "branchOnTrue", "branchOnFalse", "description",
    )
    private val LIMITS_KEYS = linkedSetOf("maxSteps", "maxToolCalls", "maxTotalMillis", "maxTemplateChars")
    private val RISK_KEYS = linkedSetOf("maxRisk", "autoApproveBelow")
    private val STEP_TYPE_NAMES = SkillStepType.entries.associateBy { it.name }

    fun parse(raw: Map<String, JsonElement>): SkillParseResult {
        val errors = mutableListOf<String>()
        raw.keys.filter { it !in TOP_LEVEL_KEYS }.sorted().forEach { errors += "UNKNOWN_TOP_LEVEL_FIELD:$it" }

        val skillId = string(req(raw, "skillId"), "skillId", errors)
        val name = string(req(raw, "name"), "name", errors)
        val description = string(req(raw, "description"), "description", errors)
        val version = string(req(raw, "version"), "version", errors)
        val scope = string(req(raw, "scope"), "scope", errors)
        val createdBy = string(req(raw, "createdBy"), "createdBy", errors)
        val source = string(req(raw, "source"), "source", errors)
        if (listOf(skillId, name, description, version, scope, createdBy, source).any { it == null }) {
            return SkillParseResult.Rejected(errors)
        }

        val requiredTools = stringList(req(raw, "requiredTools"), "requiredTools", errors)
        val steps = parseSteps(req(raw, "steps"), errors)
        val limits = parseLimits(req(raw, "limits"), errors)
        val risk = parseRisk(req(raw, "riskPolicy"), errors)
        val testCases = parseTestCases(req(raw, "testCases"), errors)
        val createdAt = long(req(raw, "createdAt"), "createdAt", errors)
        val updatedAt = long(req(raw, "updatedAt"), "updatedAt", errors)
        if (errors.isNotEmpty()) return SkillParseResult.Rejected(errors)

        return SkillParseResult.Parsed(
            SkillDsl(
                skillId = skillId!!,
                name = name!!,
                description = description!!,
                version = version!!,
                scope = scope!!,
                requiredTools = requiredTools,
                inputSchema = req(raw, "inputSchema") ?: JsonNull,
                steps = steps,
                limits = limits,
                riskPolicy = risk,
                testCases = testCases,
                createdBy = createdBy!!,
                source = source!!,
                createdAt = createdAt,
                updatedAt = updatedAt,
            ),
        )
    }

    private fun req(raw: Map<String, JsonElement>, key: String): JsonElement? = raw[key]

    private fun string(element: JsonElement?, name: String, errors: MutableList<String>): String? {
        if (element == null || element is JsonNull) {
            errors += "MISSING_FIELD:$name"
            return null
        }
        if (element !is JsonPrimitive || !element.isString) {
            errors += "FIELD_NOT_STRING:$name"
            return null
        }
        val value = element.content
        if (value.isBlank()) {
            errors += "EMPTY_FIELD:$name"
            return null
        }
        return value
    }

    private fun optionalString(element: JsonElement?, name: String, errors: MutableList<String>): String? {
        if (element == null || element is JsonNull) return null
        if (element !is JsonPrimitive || !element.isString) {
            errors += "FIELD_NOT_STRING:$name"
            return null
        }
        return element.content
    }

    private fun stringList(element: JsonElement?, name: String, errors: MutableList<String>): List<String> {
        if (element == null || element is JsonNull) return emptyList()
        if (element !is JsonArray) {
            errors += "FIELD_NOT_ARRAY:$name"
            return emptyList()
        }
        return element.mapNotNull { item ->
            if (item !is JsonPrimitive || !item.isString) {
                errors += "FIELD_NOT_STRING:$name"
                null
            } else {
                item.content
            }
        }
    }

    private fun long(element: JsonElement?, name: String, errors: MutableList<String>): Long {
        if (element == null || element is JsonNull || element !is JsonPrimitive ||
            element.content.toLongOrNull() == null
        ) {
            errors += if (element == null || element is JsonNull) "MISSING_FIELD:$name" else "FIELD_NOT_LONG:$name"
            return 0L
        }
        return element.content.toLongOrNull()!!
    }

    private fun parseSteps(element: JsonElement?, errors: MutableList<String>): List<SkillStep> {
        if (element == null || element is JsonNull) {
            errors += "MISSING_FIELD:steps"
            return emptyList()
        }
        if (element !is JsonArray) {
            errors += "FIELD_NOT_ARRAY:steps"
            return emptyList()
        }
        return element.mapIndexedNotNull { index, raw ->
            if (raw !is JsonObject) {
                errors += "STEP_NOT_OBJECT:$index"
                return@mapIndexedNotNull null
            }
            raw.keys.filter { it !in STEP_KEYS }.sorted().forEach { errors += "UNKNOWN_STEP_FIELD:$it" }
            val id = string(raw["id"], "steps[$index].id", errors) ?: return@mapIndexedNotNull null
            val typeName = string(raw["type"], "steps[$index].type", errors)
            val type = typeName?.let { STEP_TYPE_NAMES[it] }
            if (type == null) {
                errors += if (typeName == null) "MISSING_FIELD:steps[$index].type" else "UNKNOWN_STEP_TYPE:$typeName"
                return@mapIndexedNotNull null
            }
            val toolId = optionalString(raw["toolId"], "steps[$index].toolId", errors)
            val toolVersion = optionalString(raw["toolVersion"], "steps[$index].toolVersion", errors)
            val condition = optionalString(raw["condition"], "steps[$index].condition", errors)
            val template = optionalString(raw["template"], "steps[$index].template", errors)
            val waitState = optionalString(raw["waitState"], "steps[$index].waitState", errors)
            val args = parseArgs(raw["args"], "steps[$index].args", errors)
            when (type) {
                SkillStepType.TOOL_CALL -> if (toolId == null) errors += "MISSING_TOOL_ID:$id"
                SkillStepType.CONDITION -> if (condition == null) errors += "MISSING_CONDITION:$id"
                SkillStepType.TEXT_TEMPLATE -> if (template == null) errors += "MISSING_TEMPLATE:$id"
                SkillStepType.WAIT_STATE -> if (waitState == null) errors += "MISSING_WAIT_STATE:$id"
                SkillStepType.CREATE_INTERNAL_TASK, SkillStepType.REQUEST_APPROVAL -> {}
            }
            SkillStep(
                id = id,
                type = type,
                toolId = toolId,
                toolVersion = toolVersion,
                args = args,
                condition = condition,
                template = template,
                waitState = waitState,
                branchOnTrue = optionalString(raw["branchOnTrue"], "steps[$index].branchOnTrue", errors),
                branchOnFalse = optionalString(raw["branchOnFalse"], "steps[$index].branchOnFalse", errors),
                description = optionalString(raw["description"], "steps[$index].description", errors) ?: "",
            )
        }
    }

    private fun parseArgs(element: JsonElement?, name: String, errors: MutableList<String>): Map<String, String> {
        if (element == null || element is JsonNull) return emptyMap()
        if (element !is JsonObject) {
            errors += "FIELD_NOT_OBJECT:$name"
            return emptyMap()
        }
        val result = linkedMapOf<String, String>()
        element.forEach { (key, value) ->
            if (value is JsonPrimitive && value.isString) {
                result[key] = value.content
            } else {
                errors += "ARG_NOT_STRING:$name:$key"
            }
        }
        return result
    }

    private fun parseLimits(element: JsonElement?, errors: MutableList<String>): SkillLimits {
        if (element == null || element is JsonNull) return SkillLimits()
        if (element !is JsonObject) {
            errors += "FIELD_NOT_OBJECT:limits"
            return SkillLimits()
        }
        element.keys.filter { it !in LIMITS_KEYS }.sorted().forEach { errors += "UNKNOWN_LIMITS_FIELD:$it" }
        return SkillLimits(
            maxSteps = intOr(element["maxSteps"], 10, "limits.maxSteps", errors),
            maxToolCalls = intOr(element["maxToolCalls"], 20, "limits.maxToolCalls", errors),
            maxTotalMillis = longOr(element["maxTotalMillis"], 120_000L, "limits.maxTotalMillis", errors),
            maxTemplateChars = intOr(element["maxTemplateChars"], 2_000, "limits.maxTemplateChars", errors),
        )
    }

    private fun parseRisk(element: JsonElement?, errors: MutableList<String>): SkillRiskPolicy {
        if (element == null || element is JsonNull) return SkillRiskPolicy()
        if (element !is JsonObject) {
            errors += "FIELD_NOT_OBJECT:riskPolicy"
            return SkillRiskPolicy()
        }
        element.keys.filter { it !in RISK_KEYS }.sorted().forEach { errors += "UNKNOWN_RISK_FIELD:$it" }
        val maxRisk = levelOr(element["maxRisk"], "riskPolicy.maxRisk", errors) ?: RiskLevel.R1
        val autoApproveBelow = levelOr(element["autoApproveBelow"], "riskPolicy.autoApproveBelow", errors) ?: RiskLevel.R0
        return SkillRiskPolicy(maxRisk = maxRisk, autoApproveBelow = autoApproveBelow)
    }

    private fun parseTestCases(element: JsonElement?, errors: MutableList<String>): List<SkillTestCase> {
        if (element == null || element is JsonNull) return emptyList()
        if (element !is JsonArray) {
            errors += "FIELD_NOT_ARRAY:testCases"
            return emptyList()
        }
        return element.mapNotNull { raw ->
            if (raw !is JsonObject) {
                errors += "TESTCASE_NOT_OBJECT"
                return@mapNotNull null
            }
            val name = string(raw["name"], "testCases.name", errors) ?: return@mapNotNull null
            SkillTestCase(
                name = name,
                input = parseArgs(raw["input"], "testCases.input", errors),
                expectSteps = stringList(raw["expectSteps"], "testCases.expectSteps", errors),
            )
        }
    }

    private fun intOr(element: JsonElement?, default: Int, name: String, errors: MutableList<String>): Int {
        if (element == null || element is JsonNull) return default
        if (element is JsonPrimitive && element.content.toIntOrNull() != null) {
            return element.content.toInt()
        }
        errors += "FIELD_NOT_INT:$name"
        return default
    }

    private fun longOr(element: JsonElement?, default: Long, name: String, errors: MutableList<String>): Long {
        if (element == null || element is JsonNull) return default
        if (element is JsonPrimitive && element.content.toLongOrNull() != null) {
            return element.content.toLong()
        }
        errors += "FIELD_NOT_LONG:$name"
        return default
    }

    private fun levelOr(element: JsonElement?, name: String, errors: MutableList<String>): RiskLevel? {
        if (element == null || element is JsonNull) return null
        if (element !is JsonPrimitive || !element.isString) {
            errors += "FIELD_NOT_RISK_LEVEL:$name"
            return null
        }
        val found = RiskLevel.entries.find { it.name == element.content }
        if (found == null) errors += "INVALID_RISK_LEVEL:$name:${element.content}"
        return found
    }
}

sealed interface SkillValidation {
    data class Valid(val skill: ValidatedSkill) : SkillValidation

    data class Rejected(val errors: List<String>) : SkillValidation
}

data class ValidatedSkill(
    val skill: SkillDsl,
    val validatedAt: Long,
    val validatorVersion: String = "skill-validator-1",
)

class SkillValidator(private val registry: ToolRegistry) {
    fun validate(skill: SkillDsl, allowlist: Set<String> = emptySet()): SkillValidation {
        val errors = mutableListOf<String>()
        if (!skill.skillId.matches(SkillGrammar.SKILL_ID)) errors += "INVALID_SKILL_ID"
        if (!skill.version.matches(SkillGrammar.VERSION)) errors += "INVALID_SKILL_VERSION"
        if (skill.name.isBlank()) errors += "EMPTY_SKILL_NAME"
        if (skill.description.isBlank()) errors += "EMPTY_SKILL_DESCRIPTION"
        if (skill.scope.isBlank()) errors += "EMPTY_SKILL_SCOPE"
        if (skill.createdBy.isBlank()) errors += "EMPTY_CREATED_BY"
        if (skill.steps.isEmpty()) errors += "EMPTY_SKILL_STEPS"
        if (skill.steps.size > skill.limits.maxSteps) errors += "SKILL_TOO_MANY_STEPS"
        val toolCalls = skill.steps.count { it.type == SkillStepType.TOOL_CALL }
        if (toolCalls > skill.limits.maxToolCalls) errors += "SKILL_TOO_MANY_TOOL_CALLS"

        skill.requiredTools.forEach { toolId ->
            val resolved = registry.resolve(toolId)
            if (resolved == null) errors += "TOOL_NOT_REGISTERED:$toolId"
            else if (allowlist.isNotEmpty() && toolId !in allowlist) errors += "TOOL_NOT_IN_ALLOWLIST:$toolId"
        }

        var highestToolRisk: RiskLevel? = null
        skill.steps.forEach { step ->
            if (step.type == SkillStepType.TOOL_CALL) {
                val toolId = step.toolId ?: return@forEach
                val resolved = registry.resolve(toolId, step.toolVersion)
                if (resolved == null) {
                    errors += "STEP_TOOL_NOT_REGISTERED:$toolId"
                } else {
                    highestToolRisk = maxOf(highestToolRisk ?: RiskLevel.R0, resolved.riskLevel)
                    validateArgs(step, resolved, errors)
                }
            }
            if (step.condition != null) SkillChecks.validateCondition(step.condition, errors)
            if (step.template != null) SkillChecks.validateTemplate(step.template, skill.limits.maxTemplateChars, errors)
        }

        // 风险策略不能降级工具风险；自动启用只允许低风险
        highestToolRisk?.let { toolRisk ->
            if (skill.riskPolicy.maxRisk.ordinal < toolRisk.ordinal) errors += "RISK_POLICY_DOWNGRADES_TOOL"
        }
        if (skill.riskPolicy.autoApproveBelow.ordinal > RiskLevel.R1.ordinal) {
            errors += "AUTO_APPROVE_NOT_ALLOWED_FOR_HIGH_RISK"
        }
        return if (errors.isEmpty()) SkillValidation.Valid(ValidatedSkill(skill, 0L)) else SkillValidation.Rejected(errors)
    }

    private fun validateArgs(step: SkillStep, descriptor: ToolDescriptor, errors: MutableList<String>) {
        val schema = descriptor.inputJsonSchema
        if (schema !is JsonObject) {
            errors += "SCHEMA_NOT_OBJECT:${step.toolId}"
            return
        }
        val schemaType = JsonSchema.stringOf(schema["type"])
        if (schemaType == null) {
            errors += "SCHEMA_TYPE_UNKNOWN:${step.toolId}"
            return
        }
        if (schemaType != "object") {
            errors += "SCHEMA_TYPE_NOT_OBJECT:${step.toolId}"
            return
        }
        val properties = JsonSchema.objectOf(schema["properties"]) ?: emptyMap()
        val additional = JsonSchema.stringOf(schema["additionalProperties"])
        step.args.forEach { (key, value) ->
            val property = properties[key]
            if (property == null) {
                if (additional == "false") errors += "UNKNOWN_ARGUMENT:$key"
            } else {
                val propertyType = JsonSchema.stringOf((property as? JsonObject)?.get("type"))
                if (propertyType != null && !JsonSchema.matchesType(propertyType, value)) {
                    errors += "ARGUMENT_TYPE_MISMATCH:$key:$propertyType"
                }
            }
        }
        val required = (schema["required"] as? JsonArray)?.map { JsonSchema.stringOf(it) } ?: emptyList()
        required.forEach { key ->
            if (key !in step.args) errors += "MISSING_REQUIRED_ARGUMENT:$key"
        }
    }
}

/** V1.4 §9.4 技能生命周期。 */
enum class SkillState {
    DRAFT,
    VALIDATED,
    DRY_RUN_PASSED,
    APPROVED,
    ACTIVE,
    REJECTED,
    ARCHIVED,
}

sealed interface SkillTransition {
    data class Accepted(val from: SkillState, val to: SkillState) : SkillTransition

    data class Rejected(val code: String) : SkillTransition
}

object SkillLifecycle {
    private val TRANSITIONS: Map<SkillState, Set<SkillState>> = mapOf(
        SkillState.DRAFT to setOf(SkillState.VALIDATED, SkillState.REJECTED),
        SkillState.VALIDATED to setOf(SkillState.DRY_RUN_PASSED, SkillState.REJECTED, SkillState.DRAFT),
        SkillState.DRY_RUN_PASSED to setOf(SkillState.APPROVED, SkillState.REJECTED),
        SkillState.APPROVED to setOf(SkillState.ACTIVE, SkillState.REJECTED),
        SkillState.ACTIVE to setOf(SkillState.ARCHIVED, SkillState.REJECTED),
        SkillState.REJECTED to setOf(SkillState.DRAFT, SkillState.ARCHIVED),
        SkillState.ARCHIVED to emptySet(),
    )

    fun transition(from: SkillState, to: SkillState): SkillTransition {
        if (from == to) return SkillTransition.Rejected("NO_OP_TRANSITION")
        if (to !in (TRANSITIONS[from] ?: emptySet())) return SkillTransition.Rejected("ILLEGAL_SKILL_TRANSITION:$from->$to")
        return SkillTransition.Accepted(from, to)
    }
}

/** V1.4 §9.4 版本快照：不可变、保留上限、回滚需目标存在且用户批准。 */
data class SkillSnapshot(
    val skill: SkillDsl,
    val approvedBy: String?,
    val approvedAt: Long?,
    val testSummary: String?,
)

sealed interface VersionStoreResult {
    data class Saved(val snapshot: SkillSnapshot, val pruned: List<String>) : VersionStoreResult

    data class Rejected(val code: String) : VersionStoreResult
}

sealed interface RollbackResult {
    data class Accepted(val snapshot: SkillSnapshot) : RollbackResult

    data class Rejected(val code: String) : RollbackResult
}

class SkillVersionStore(private val retentionLimit: Int = 10) {
    private val bySkill = LinkedHashMap<String, LinkedHashMap<String, SkillSnapshot>>()

    fun save(skill: ValidatedSkill, approvedBy: String?, approvedAt: Long, testSummary: String?): VersionStoreResult {
        val versions = bySkill.getOrPut(skill.skill.skillId) { linkedMapOf() }
        if (versions.containsKey(skill.skill.version)) return VersionStoreResult.Rejected("DUPLICATE_SKILL_VERSION")
        val snapshot = SkillSnapshot(skill.skill, approvedBy, approvedAt, testSummary)
        versions[skill.skill.version] = snapshot
        val pruned = ArrayList<String>()
        while (versions.size > retentionLimit) {
            val oldest = versions.keys.first()
            versions.remove(oldest)
            pruned += oldest
        }
        return VersionStoreResult.Saved(snapshot, pruned)
    }

    fun versions(skillId: String): List<SkillSnapshot> =
        (bySkill[skillId] ?: emptyMap()).values.toList()

    fun canRollback(skillId: String, targetVersion: String): Boolean =
        (bySkill[skillId]?.containsKey(targetVersion) ?: false)

    fun rollback(skillId: String, targetVersion: String, approvedBy: String): RollbackResult {
        if (approvedBy.isBlank()) return RollbackResult.Rejected("ROLLBACK_REQUIRES_APPROVAL")
        val versions = bySkill[skillId] ?: return RollbackResult.Rejected("SKILL_NOT_FOUND")
        val target = versions[targetVersion]
            ?: return RollbackResult.Rejected("ROLLBACK_TARGET_PRUNED_OR_MISSING")
        return RollbackResult.Accepted(target)
    }
}
