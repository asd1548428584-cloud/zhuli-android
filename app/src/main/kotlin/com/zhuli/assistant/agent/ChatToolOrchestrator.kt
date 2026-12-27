package com.zhuli.assistant.agent

import com.zhuli.assistant.core.agent.ToolDescriptor
import com.zhuli.assistant.core.ai.ToolDefinition
import com.zhuli.assistant.core.model.policy.RiskLevel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * V2.0 P2：聊天侧工具调用编排的统一入口（纯逻辑，不依赖 Android / 网络 / 数据库）。
 *
 * 把原先内联在 ChatViewModel 里的四件事收敛到一处，保证「工具暴露 → 风险路由 → 循环保护 → 停止说明」
 * 只有一套规则，后续接入真实 Provider tool calling 或换用 Orchestrator 时不需要在多个调用点改口径：
 *
 * 1. 暴露给模型的工具：只暴露 R0（只读，可自主执行）与 R2（写入，必须逐次审批）；R1/R3 不暴露。
 * 2. 风险路由：未注册 → 拒绝；R0 → 直接执行；R2 → 交给 AgentRuntime 生成审批预览；其他 → 拒绝。
 * 3. 循环保护：同一「工具名+参数」重复超过阈值即停止；总轮数有上限。
 * 4. 停止原因：固定码映射成固定中文文案，只有固定码进入消息 errorCode。
 */
object ChatToolOrchestrator {
    /** 单次用户请求内最多发起多少轮模型调用（含首轮，与工具调用交错）。 */
    const val MAX_ROUNDS: Int = 4

    /** 同一个「工具名+参数」在一次请求内最多出现几次，超过即判定为工具循环。 */
    const val MAX_SAME_TOOL_CALLS: Int = 2

    const val STOP_REASON_TOOL_LOOP: String = "TOOL_CALL_LOOP_STOPPED"

    /** 模型可见的工具定义：只暴露 R0 与 R2。 */
    fun chatToolDescriptors(registry: AgentToolRegistry): List<ToolDescriptor> =
        registry.allDescriptors().filter { it.riskLevel == RiskLevel.R0 || it.riskLevel == RiskLevel.R2 }

    /** 转成 Provider 侧的 ToolDefinition（保持注册表顺序）。 */
    fun toolDefinitions(registry: AgentToolRegistry): List<ToolDefinition> =
        chatToolDescriptors(registry).map { descriptor ->
            ToolDefinition(
                name = descriptor.toolId,
                description = descriptor.description,
                parametersJsonSchema = descriptor.inputJsonSchema.toString(),
            )
        }

    /** 单次工具调用的路由结果。 */
    fun route(descriptor: ToolDescriptor?): ChatToolRoute = when {
        descriptor == null -> ChatToolRoute.REJECT_UNREGISTERED
        descriptor.riskLevel == RiskLevel.R0 -> ChatToolRoute.EXECUTE_READ_ONLY
        descriptor.riskLevel == RiskLevel.R2 -> ChatToolRoute.REQUEST_APPROVAL
        else -> ChatToolRoute.REJECT_RISK
    }

    /** 本次请求允许的模型轮数：没有任何工具定义时只允许首轮，不空转。 */
    fun roundLimit(hasTools: Boolean): Int = if (hasTools) MAX_ROUNDS else 1

    /** 固定停止码 → 固定中文说明（不拼接模型输出/异常信息）。 */
    fun stopReasonText(code: String): String = when (code) {
        STOP_REASON_TOOL_LOOP -> "检测到重复工具调用，已停止以避免循环。"
        "PER_TASK_LIMIT_REACHED" -> "已达单任务模型调用上限，已停止继续调用工具。"
        "DAILY_LIMIT_REACHED" -> "已达每日 API 预算上限，已停止继续调用工具。"
        "MONTHLY_LIMIT_REACHED" -> "已达每月 API 预算上限，已停止继续调用工具。"
        else -> "已停止继续调用工具：$code"
    }

    /** 仅在这个列表里的固定码视为「本地主动停止」，其余由 Provider 错误码解释。 */
    fun isLocalStopReason(code: String): Boolean = code in LOCAL_STOP_REASONS

    private val LOCAL_STOP_REASONS: Set<String> = setOf(
        STOP_REASON_TOOL_LOOP,
        "PER_TASK_LIMIT_REACHED",
        "DAILY_LIMIT_REACHED",
        "MONTHLY_LIMIT_REACHED",
    )

    /**
     * 工具循环保护器：记录每次模型返回的工具调用签名（`name|argumentsJson`），
     * 判定本轮是否已构成循环。只在内存中，随一次用户请求创建、销毁。
     */
    class LoopGuard(
        private val maxSameCalls: Int = MAX_SAME_TOOL_CALLS,
    ) {
        private val counts = HashMap<String, Int>()

        /** 本轮是否包含已达阈值（>= maxSameCalls）的调用。调用前判断，不修改计数。 */
        fun wouldRepeat(signatures: List<String>): Boolean =
            signatures.any { signature -> (counts[signature] ?: 0) >= maxSameCalls }

        /** 记录本轮已接受执行的调用签名。 */
        fun record(signatures: List<String>) {
            signatures.forEach { signature -> counts[signature] = (counts[signature] ?: 0) + 1 }
        }

        fun countOf(signature: String): Int = counts[signature] ?: 0
    }

    /** 签名规则：工具名 + 原始参数 JSON（参数逐字不同视为不同调用）。 */
    fun signatureOf(toolName: String, argumentsJson: String): String = "$toolName|$argumentsJson"

    /** 逐工具超时下限/上限（descriptor.timeoutMillis 会被夹到该区间，防止异常配置导致长时间卡住）。 */
    const val MIN_TOOL_TIMEOUT_MS: Long = 1_000L
    const val MAX_TOOL_TIMEOUT_MS: Long = 60_000L

    /**
     * P2-C7：按 ToolDescriptor 声明的 timeoutMillis 执行只读工具。
     * 超时返回 null（调用方按 TOOL_TIMEOUT 处理，无副作用）；工具内部异常由调用方兜底。
     */
    suspend fun executeReadOnly(
        registry: AgentToolRegistry,
        toolId: String,
        args: Map<String, String>,
        timeoutMillis: Long,
    ): AgentToolResult? = withTimeoutOrNull(
        timeoutMillis.coerceIn(MIN_TOOL_TIMEOUT_MS, MAX_TOOL_TIMEOUT_MS),
    ) {
        registry.execute(toolId, args)
    }
}

/** 单次工具调用的风险路由结果。 */
enum class ChatToolRoute {
    /** R0 只读，可自主执行。 */
    EXECUTE_READ_ONLY,

    /** R2 写操作，必须生成审批预览并由用户批准后由 AgentRuntime 执行。 */
    REQUEST_APPROVAL,

    /** 工具未注册，直接拒绝（无副作用）。 */
    REJECT_UNREGISTERED,

    /** 工具风险级别不在允许范围（R1/R3），拒绝（无副作用）。 */
    REJECT_RISK,
}
