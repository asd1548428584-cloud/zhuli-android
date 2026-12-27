package com.zhuli.assistant.learning

import com.zhuli.assistant.core.agent.SkillDsl
import com.zhuli.assistant.core.agent.SkillStep
import com.zhuli.assistant.core.agent.SkillStepType
import com.zhuli.assistant.core.agent.ToolInvocationResult
import com.zhuli.assistant.core.agent.ToolInvoker
import com.zhuli.assistant.core.agent.ToolRegistry
import com.zhuli.assistant.core.agent.WorkflowDsl
import com.zhuli.assistant.core.agent.WorkflowExecutor
import com.zhuli.assistant.core.agent.WorkflowValidator
import kotlinx.serialization.json.JsonObject

/**
 * P5-C1：技能 dry-run（干跑）——不调用任何真实工具/系统副作用，用固定 Mock 工具结果驱动
 * [WorkflowExecutor]，验证：
 * 1) 步骤能按条件分支真实走通（Mock 输出固定，不依赖真实数据）；
 * 2) 遇到 REQUEST_APPROVAL 会在该步停下（不算失败，真实执行时需逐次审批）；
 * 3) 失败路径：让首个工具调用返回失败时，执行器必须以固定码 `TOOL_FAILED:<stepId>:...` 终止，
 *    不继续后续步骤、不崩溃。
 *
 * 纯内存、确定性；只返回固定字段报告，不包含技能正文或用户数据。
 */
data class SkillDryRunReport(
    val passed: Boolean,
    val toolSteps: Int,
    val branchSteps: Int,
    val executedStepCount: Int,
    val approvalStopped: Boolean,
    val failurePathVerified: Boolean,
    val failure: String?,
)

object SkillDryRun {
    /** Mock 工具执行器：返回固定输出；可配置“首个工具调用失败”用于验证失败路径。 */
    class MockToolInvoker(private val failFirstToolCall: Boolean = false) : ToolInvoker {
        var calls: Int = 0
            private set
        private var failedOnce = false

        override fun invoke(step: SkillStep, input: Map<String, String>): ToolInvocationResult {
            calls++
            if (failFirstToolCall && !failedOnce) {
                failedOnce = true
                return ToolInvocationResult(ok = false, error = "MOCK_TOOL_FAILURE")
            }
            return ToolInvocationResult(
                ok = true,
                output = mapOf("mock" to "true", "step" to step.id, "status" to "ok"),
            )
        }
    }

    /**
     * @param skill 已通过核心 DSL 解析的技能
     * @param registry core 工具注册表（提供 descriptor，不执行真实工具）
     * @param input 干跑输入；缺省时按 inputSchema 的属性名生成占位值（"0"）
     */
    fun run(
        skill: SkillDsl,
        registry: ToolRegistry,
        input: Map<String, String> = defaultInput(skill),
    ): SkillDryRunReport {
        val validator = WorkflowValidator(registry)
        val workflow = toWorkflow(skill)
        val toolSteps = skill.steps.count { it.type == SkillStepType.TOOL_CALL }
        val branchSteps = skill.steps.count { it.type == SkillStepType.CONDITION }

        val mock = MockToolInvoker()
        val execution = WorkflowExecutor(mock, validator, registry).execute(workflow, input)

        // 失败路径验证：让首个工具调用失败，必须是 TOOL_FAILED 固定码终止（无副作用步骤继续执行）。
        val failurePathVerified = if (toolSteps == 0) {
            true
        } else {
            val probe = WorkflowExecutor(MockToolInvoker(failFirstToolCall = true), validator, registry)
                .execute(workflow, input)
            probe.failure?.startsWith("TOOL_FAILED:") == true
        }
        // 通过条件：静态校验 + 干跑本身没有 failure（含条件分支非法目标）+ 失败路径符合预期。
        // REQUEST_APPROVAL 中途停下是正常语义，不算失败。
        val passed = execution.failure == null && failurePathVerified
        return SkillDryRunReport(
            passed = passed,
            toolSteps = toolSteps,
            branchSteps = branchSteps,
            executedStepCount = execution.executedSteps.size,
            approvalStopped = execution.pendingApprovalStep != null,
            failurePathVerified = failurePathVerified,
            failure = execution.failure,
        )
    }

    private fun toWorkflow(skill: SkillDsl): WorkflowDsl = WorkflowDsl(
        workflowId = skill.skillId,
        name = skill.name,
        version = skill.version,
        steps = skill.steps,
        inputSchema = skill.inputSchema,
        limits = skill.limits,
        riskPolicy = skill.riskPolicy,
        createdBy = skill.createdBy,
        createdAt = skill.createdAt,
    )

    /** 从 inputSchema.properties 的属性名生成占位输入；解析失败返回空 map（不阻止干跑）。 */
    private fun defaultInput(skill: SkillDsl): Map<String, String> {
        val schema = skill.inputSchema as? JsonObject ?: return emptyMap()
        val properties = schema["properties"] as? JsonObject ?: return emptyMap()
        return properties.keys.associateWith { "0" }
    }
}
