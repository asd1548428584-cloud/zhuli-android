package com.zhuli.assistant.core.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * V1.4 §8.7 计划校验与循环上限：纯 JVM，不发起真实调用。
 * 模型不能修改 [AgentLimits]（guard 只读持有传入实例，无任何改写 API）。
 */
data class PlanStep(
    val stepId: String,
    val toolId: String,
    val toolVersion: String? = null,
    val args: Map<String, String> = emptyMap(),
    val dependsOn: List<String> = emptyList(),
    val description: String = "",
)

data class AgentPlan(
    val planId: String,
    val taskId: String,
    val version: Int,
    val steps: List<PlanStep>,
    val createdAt: Long,
)

data class AgentLimits(
    val maxSteps: Int = 20,
    val maxModelCalls: Int = 30,
    val maxToolCalls: Int = 50,
    val maxRetriesPerTool: Int = 3,
    val maxTotalMillis: Long = 600_000L,
    val maxTokens: Int = 20_000,
    val maxCostUnits: Int = 100,
)

data class LimitCheck(val allowed: Boolean, val code: String? = null)

data class LoopSnapshot(val modelCalls: Int, val toolCalls: Int, val retriesPerTool: Map<String, Int>)

class AgentLoopGuard(val limits: AgentLimits = AgentLimits()) {
    private var modelCalls = 0
    private var toolCalls = 0
    private val retriesPerTool = HashMap<String, Int>()

    fun reset() {
        modelCalls = 0
        toolCalls = 0
        retriesPerTool.clear()
    }

    fun recordModelCall(): LimitCheck {
        modelCalls++
        return if (modelCalls > limits.maxModelCalls) {
            LimitCheck(false, "MODEL_CALL_BUDGET_EXCEEDED")
        } else {
            LimitCheck(true)
        }
    }

    fun recordToolCall(toolId: String): LimitCheck {
        toolCalls++
        return if (toolCalls > limits.maxToolCalls) {
            LimitCheck(false, "TOOL_CALL_BUDGET_EXCEEDED")
        } else {
            LimitCheck(true)
        }
    }

    fun recordRetry(toolId: String): LimitCheck {
        val next = (retriesPerTool[toolId] ?: 0) + 1
        retriesPerTool[toolId] = next
        return if (next > limits.maxRetriesPerTool) {
            LimitCheck(false, "RETRY_BUDGET_EXCEEDED:$toolId")
        } else {
            LimitCheck(true)
        }
    }

    fun snapshot(): LoopSnapshot = LoopSnapshot(modelCalls, toolCalls, retriesPerTool.toMap())
}

sealed interface PlanValidation {
    data class Valid(val plan: AgentPlan) : PlanValidation

    data class Rejected(val errors: List<String>) : PlanValidation
}

class PlanValidator(
    private val registry: ToolRegistry,
    private val limits: AgentLimits = AgentLimits(),
) {
    fun validate(plan: AgentPlan): PlanValidation {
        val errors = mutableListOf<String>()
        if (plan.steps.isEmpty()) errors += "EMPTY_PLAN"
        if (plan.steps.size > limits.maxSteps) errors += "TOO_MANY_STEPS:${plan.steps.size}>${limits.maxSteps}"
        val stepIds = plan.steps.map { it.stepId }
        if (stepIds.size != stepIds.toSet().size) errors += "DUPLICATE_STEP_ID"
        detectCycles(plan.steps, errors)

        var totalTimeout = 0L
        var toolCallCount = 0
        plan.steps.forEach { step ->
            val resolved = registry.resolve(step.toolId, step.toolVersion)
            if (resolved == null) {
                errors += "TOOL_NOT_REGISTERED:${step.toolId}:${step.toolVersion ?: "latest"}"
            } else {
                toolCallCount++
                totalTimeout += resolved.timeoutMillis
                validateArgsAgainstSchema(step, resolved, errors)
            }
        }
        if (toolCallCount > limits.maxToolCalls) errors += "TOOL_CALL_BUDGET_EXCEEDED"
        if (totalTimeout > limits.maxTotalMillis) errors += "TOTAL_TIMEOUT_EXCEEDED:$totalTimeout>${limits.maxTotalMillis}"
        return if (errors.isEmpty()) PlanValidation.Valid(plan) else PlanValidation.Rejected(errors)
    }

    private fun detectCycles(steps: List<PlanStep>, errors: MutableList<String>) {
        val byId = steps.associateBy { it.stepId }
        val color = HashMap<String, Int>()
        fun dfs(id: String, path: MutableList<String>) {
            color[id] = 1
            path.add(id)
            val step = byId[id]
            step?.dependsOn?.forEach { dep ->
                when {
                    dep == id -> errors += "SELF_DEPENDENCY:$id"
                    dep !in byId -> errors += "UNKNOWN_DEPENDENCY:$id->$dep"
                    color[dep] == 1 -> errors += "CYCLE_DETECTED:${path.joinToString("->")}->$dep"
                    color[dep] == null -> dfs(dep, path)
                }
            }
            path.removeAt(path.lastIndex)
            color[id] = 2
        }
        steps.forEach { dfs(it.stepId, mutableListOf()) }
    }

    private fun validateArgsAgainstSchema(
        step: PlanStep,
        descriptor: ToolDescriptor,
        errors: MutableList<String>,
    ) {
        val schema = descriptor.inputJsonSchema
        if (schema !is JsonObject) {
            errors += "SCHEMA_NOT_OBJECT:${step.toolId}"
            return
        }
        val schemaType = JsonSchema.stringOf(schema["type"])
        // 保守拒绝无法识别的 schema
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

internal object JsonSchema {
    fun stringOf(element: JsonElement?): String? {
        if (element == null) return null
        if (element is JsonPrimitive) return element.content
        return null
    }

    fun objectOf(element: JsonElement?): JsonObject? = element as? JsonObject

    fun matchesType(type: String, value: String): Boolean = when (type) {
        "string" -> true
        "number" -> value.toDoubleOrNull() != null
        "integer" -> value.toLongOrNull() != null
        "boolean" -> value == "true" || value == "false"
        // 计划步骤的 args 是扁平 Map；嵌套对象/数组保守拒绝
        "object", "array" -> false
        else -> false
    }
}
