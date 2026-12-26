package com.zhuli.assistant.core.agent

import kotlinx.serialization.json.JsonElement

/**
 * V1.4 §9.3 / A10 E3 Workflow DSL：复用受限步骤模型，静态校验 + 纯函数执行骨架。
 * 不产生真实 Android 副作用；工具调用通过 [ToolInvoker] 接口，测试用 fake 记录调用顺序。
 */
data class WorkflowDsl(
    val workflowId: String,
    val name: String,
    val version: String,
    val steps: List<SkillStep>,
    val inputSchema: JsonElement,
    val limits: SkillLimits = SkillLimits(),
    val riskPolicy: SkillRiskPolicy = SkillRiskPolicy(),
    val createdBy: String,
    val createdAt: Long,
)

sealed interface WorkflowValidation {
    data class Valid(val workflow: WorkflowDsl) : WorkflowValidation

    data class Rejected(val errors: List<String>) : WorkflowValidation
}

class WorkflowValidator(private val registry: ToolRegistry) {
    fun validate(workflow: WorkflowDsl, allowlist: Set<String> = emptySet()): WorkflowValidation {
        val errors = mutableListOf<String>()
        if (workflow.workflowId.isBlank()) errors += "EMPTY_WORKFLOW_ID"
        if (!workflow.version.matches(SkillGrammar.VERSION)) errors += "INVALID_WORKFLOW_VERSION"
        if (workflow.steps.isEmpty()) errors += "EMPTY_WORKFLOW_STEPS"
        if (workflow.steps.size > workflow.limits.maxSteps) errors += "WORKFLOW_TOO_MANY_STEPS"
        val toolCalls = workflow.steps.count { it.type == SkillStepType.TOOL_CALL }
        if (toolCalls > workflow.limits.maxToolCalls) errors += "WORKFLOW_TOO_MANY_TOOL_CALLS"
        workflow.steps.forEachIndexed { index, step ->
            when (step.type) {
                SkillStepType.TOOL_CALL -> {
                    val toolId = step.toolId ?: return@forEachIndexed
                    val resolved = registry.resolve(toolId, step.toolVersion)
                    if (resolved == null) errors += "STEP_TOOL_NOT_REGISTERED:$toolId"
                    else if (allowlist.isNotEmpty() && toolId !in allowlist) errors += "TOOL_NOT_IN_ALLOWLIST:$toolId"
                }
                SkillStepType.CONDITION -> step.condition?.let { SkillChecks.validateCondition(it, errors) }
                SkillStepType.TEXT_TEMPLATE -> step.template?.let {
                    SkillChecks.validateTemplate(it, workflow.limits.maxTemplateChars, errors)
                }
                else -> {}
            }
            // 分支目标必须是已存在的步骤 id，且只能向前跳：向后或自指会引入循环，
            // 破坏 maxSteps 等静态边界，故在静态校验阶段直接拒绝。
            arrayOf(step.branchOnTrue, step.branchOnFalse).forEach { target ->
                if (target != null) {
                    val targetIndex = workflow.steps.indexOfFirst { it.id == target }
                    if (targetIndex < 0) errors += "UNKNOWN_BRANCH_TARGET:$target"
                    else if (targetIndex <= index) errors += "BRANCH_TARGET_NOT_FORWARD:$index->$target"
                }
            }
        }
        return if (errors.isEmpty()) WorkflowValidation.Valid(workflow) else WorkflowValidation.Rejected(errors)
    }
}

data class ToolInvocationResult(
    val ok: Boolean,
    val output: Map<String, String> = emptyMap(),
    val error: String? = null,
)

interface ToolInvoker {
    fun invoke(step: SkillStep, input: Map<String, String>): ToolInvocationResult
}

data class WorkflowExecution(
    val workflowId: String,
    val executedSteps: List<String> = emptyList(),
    val outputs: Map<String, Map<String, String>> = emptyMap(),
    val pendingApprovalStep: String? = null,
    val failure: String? = null,
) {
    val finishedWithoutApproval: Boolean get() = failure == null && pendingApprovalStep == null
}

class WorkflowExecutor(
    private val invoker: ToolInvoker,
    private val validator: WorkflowValidator,
    private val registry: ToolRegistry,
) {
    fun execute(
        workflow: WorkflowDsl,
        input: Map<String, String>,
        allowlist: Set<String> = emptySet(),
    ): WorkflowExecution {
        val validation = validator.validate(workflow, allowlist)
        if (validation is WorkflowValidation.Rejected) {
            return WorkflowExecution(
                workflowId = workflow.workflowId,
                failure = "INVALID_WORKFLOW:${validation.errors.joinToString(",")}",
            )
        }
        val outputs = HashMap<String, Map<String, String>>()
        val executed = mutableListOf<String>()
        // 条件分支汇聚点：执行完被选中的分支步骤后，跳过未选中的分支步骤。
        val branchResumeIndex = HashMap<Int, Int>()
        fun nextIndexAfter(stepIndex: Int): Int = branchResumeIndex.remove(stepIndex) ?: (stepIndex + 1)
        var index = 0
        while (index < workflow.steps.size) {
            val step = workflow.steps[index]
            when (step.type) {
                SkillStepType.TOOL_CALL -> {
                    val result = invoker.invoke(step, input)
                    if (!result.ok) {
                        return WorkflowExecution(
                            workflowId = workflow.workflowId,
                            executedSteps = executed,
                            outputs = outputs,
                            failure = "TOOL_FAILED:${step.id}:${result.error}",
                        )
                    }
                    outputs[step.id] = result.output
                    executed += step.id
                    index = nextIndexAfter(index)
                }
                SkillStepType.CONDITION -> {
                    // 条件分支：求值后按布尔结果跳转——真走 branchOnTrue，假走 branchOnFalse；
                    // 对应侧未声明分支时顺序继续（线性语义）。条件步骤本身记入已执行列表。
                    executed += step.id
                    val takenBranch =
                        if (SkillChecks.evaluateCondition(step.condition, input, outputs)) step.branchOnTrue
                        else step.branchOnFalse
                    if (takenBranch == null) {
                        index++
                    } else {
                        val targetIndex = workflow.steps.indexOfFirst { it.id == takenBranch }
                        // 防御兜底：静态校验应已拒绝非法目标，这里确保不崩溃、不死循环
                        if (targetIndex <= index) {
                            return WorkflowExecution(
                                workflowId = workflow.workflowId,
                                executedSteps = executed,
                                outputs = outputs,
                                failure = "BRANCH_TARGET_INVALID:${step.id}->$takenBranch",
                            )
                        }
                        val otherIndex = workflow.steps.indexOfFirst {
                            it.id == if (takenBranch == step.branchOnTrue) step.branchOnFalse else step.branchOnTrue
                        }
                        branchResumeIndex[targetIndex] = maxOf(targetIndex, otherIndex) + 1
                        index = targetIndex
                    }
                }
                SkillStepType.TEXT_TEMPLATE -> {
                    executed += step.id
                    index = nextIndexAfter(index)
                }
                SkillStepType.WAIT_STATE -> {
                    executed += step.id
                    index = nextIndexAfter(index)
                }
                SkillStepType.CREATE_INTERNAL_TASK -> {
                    executed += step.id
                    index = nextIndexAfter(index)
                }
                SkillStepType.REQUEST_APPROVAL -> {
                    return WorkflowExecution(
                        workflowId = workflow.workflowId,
                        executedSteps = executed,
                        outputs = outputs,
                        pendingApprovalStep = step.id,
                    )
                }
            }
        }
        return WorkflowExecution(workflowId = workflow.workflowId, executedSteps = executed, outputs = outputs)
    }
}
