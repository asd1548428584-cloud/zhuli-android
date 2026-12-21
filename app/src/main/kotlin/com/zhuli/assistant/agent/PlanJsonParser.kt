package com.zhuli.assistant.agent

import com.zhuli.assistant.core.agent.AgentLimits
import com.zhuli.assistant.core.agent.AgentPlan
import com.zhuli.assistant.core.agent.PlanStep
import com.zhuli.assistant.core.agent.PlanValidator
import com.zhuli.assistant.core.agent.PlanValidation
import com.zhuli.assistant.core.agent.ToolRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A7 计划解析：模型响应 → PlanStep 列表。
 *
 * - 容忍 markdown code fence（```json … ``` / ``` … ```），其余严格 JSON；
 * - 结构错误/缺字段/参数类型错误 → 固定 code，不猜、不降级执行；
 * - 传入 registry/limits 时把未知工具、超步数、参数 schema 校验全部交给
 *   core:agent 的 [PlanValidator]（模型不能注册新工具、不能改预算）。
 */
sealed interface PlanParseResult {
    data class Parsed(val summary: String, val steps: List<PlanStep>) : PlanParseResult

    data class Rejected(val code: String, val detail: String) : PlanParseResult
}

object PlanJsonParser {
    /** 计划步骤上限（与 Planner prompt 一致）；更严的 AgentLimits.maxSteps 由 PlanValidator 兜底。 */
    const val MAX_STEPS: Int = 8

    fun parse(raw: String, registry: ToolRegistry? = null, limits: AgentLimits? = null): PlanParseResult {
        val text = stripCodeFence(raw.trim())
        val element = try {
            Json.parseToJsonElement(text)
        } catch (_: Exception) {
            return PlanParseResult.Rejected("INVALID_PLAN_JSON", "模型响应不是合法 JSON")
        }
        if (element !is JsonObject) {
            return PlanParseResult.Rejected("PLAN_NOT_OBJECT", "计划必须是 JSON 对象")
        }

        val summary = element["summary"]?.let {
            if (it is JsonPrimitive && it.isString) it.content else null
        }
        if (summary == null) {
            return PlanParseResult.Rejected("MISSING_FIELD:summary", "缺少 summary 字段")
        }
        val stepsElement = element["steps"]
        if (stepsElement == null) {
            return PlanParseResult.Rejected("MISSING_FIELD:steps", "缺少 steps 字段")
        }
        if (stepsElement !is JsonArray) {
            return PlanParseResult.Rejected("FIELD_NOT_ARRAY:steps", "steps 必须是数组")
        }

        val steps = ArrayList<PlanStep>()
        stepsElement.forEachIndexed { index, rawStep ->
            if (rawStep !is JsonObject) {
                return PlanParseResult.Rejected("STEP_NOT_OBJECT", "第 ${index + 1} 步不是对象")
            }
            val toolId = rawStep["toolId"]?.let {
                if (it is JsonPrimitive && it.isString) it.content else null
            }
            if (toolId.isNullOrBlank()) {
                return PlanParseResult.Rejected("MISSING_FIELD:toolId", "第 ${index + 1} 步缺少 toolId")
            }
            val args = parseArgs(rawStep["args"], index)
            if (args.rejection != null) return args.rejection
            val reason = rawStep["reason"]?.let {
                if (it is JsonPrimitive && it.isString) it.content else null
            } ?: ""
            steps += PlanStep(
                stepId = "s${index + 1}",
                toolId = toolId,
                args = args.args,
                description = reason,
            )
        }

        if (steps.isEmpty()) {
            return PlanParseResult.Rejected("PLAN_EMPTY", "计划没有任何步骤")
        }
        if (limits != null && steps.size > limits.maxSteps) {
            return PlanParseResult.Rejected("PLAN_TOO_MANY_STEPS", "${steps.size} > ${limits.maxSteps}")
        }

        // 语义校验：未知工具 / 参数 schema / 循环依赖 / 总超时预算全部由 core:agent PlanValidator 决定。
        if (registry != null) {
            val plan = AgentPlan(
                planId = "plan-parse",
                taskId = "plan-parse",
                version = 1,
                steps = steps,
                createdAt = 0L,
            )
            return when (val validation = PlanValidator(registry, limits ?: AgentLimits()).validate(plan)) {
                is PlanValidation.Valid -> PlanParseResult.Parsed(summary, validation.plan.steps)
                is PlanValidation.Rejected -> PlanParseResult.Rejected(
                    "PLAN_REJECTED",
                    validation.errors.joinToString(";"),
                )
            }
        }
        return PlanParseResult.Parsed(summary, steps)
    }

    /** args 必须是扁平 Map<String,String>；任何非字符串值一律拒绝（模型不得输出数字/布尔参数）。 */
    private fun parseArgs(
        element: kotlinx.serialization.json.JsonElement?,
        stepIndex: Int,
    ): ArgsParse {
        if (element == null) return ArgsParse(emptyMap())
        if (element !is JsonObject) {
            return ArgsParse(emptyMap(), PlanParseResult.Rejected("FIELD_NOT_OBJECT:args", "第 ${stepIndex + 1} 步 args 必须是对象"))
        }
        val map = LinkedHashMap<String, String>()
        element.forEach { (key, value) ->
            if (key.isBlank()) {
                return ArgsParse(emptyMap(), PlanParseResult.Rejected("INVALID_ARG_KEY", "第 ${stepIndex + 1} 步参数名不能为空"))
            }
            if (value is JsonPrimitive && value.isString) {
                map[key] = value.content
            } else {
                return ArgsParse(
                    emptyMap(),
                    PlanParseResult.Rejected("INVALID_ARGUMENT_TYPE", "第 ${stepIndex + 1} 步参数 $key 的值必须是字符串"),
                )
            }
        }
        return ArgsParse(map)
    }

    private data class ArgsParse(val args: Map<String, String>, val rejection: PlanParseResult? = null)

    /** 去掉 markdown code fence；无 fence 时原样返回。 */
    fun stripCodeFence(text: String): String {
        val fenced = FENCE.find(text) ?: return text
        return fenced.groupValues[1].trim().ifBlank { text }
    }

    private val FENCE = Regex("(?s)```(?:json)?\\s*\\n?(.*?)\\n?```")
}
