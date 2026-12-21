package com.zhuli.assistant.core.agent

/**
 * V1.4 §8.5 执行幂等与 UNKNOWN：纯 JVM 契约。
 *
 * - 未开始：可安全调度；
 * - 执行中：只允许同一执行器继续；
 * - 成功：重复调用返回原结果，不重复产生副作用；
 * - 明确失败且确认没有副作用：按策略重试；
 * - 超时或异常但无法确认外部是否已成功：标记 UNKNOWN，先查询外部/人工，不得自动重放。
 */
enum class ExecutionStatus {
    NOT_STARTED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    UNKNOWN,
}

enum class SideEffectState {
    NONE,
    PENDING,
    CONFIRMED,
    UNKNOWN,
}

data class TaskStep(
    val stepId: String,
    val toolId: String,
    val toolVersion: String? = null,
    val args: Map<String, String> = emptyMap(),
    val dependsOn: List<String> = emptyList(),
)

data class ToolExecution(
    val executionId: String,
    val taskId: String,
    val stepId: String,
    val toolId: String,
    val toolVersion: String,
    val args: Map<String, String>,
    val idempotencyKey: String,
    val status: ExecutionStatus = ExecutionStatus.NOT_STARTED,
    val sideEffectState: SideEffectState = SideEffectState.NONE,
    val externalReference: String? = null,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val attemptCount: Int = 0,
) {
    init {
        require(executionId.isNotBlank()) { "MISSING_EXECUTION_ID" }
        require(taskId.isNotBlank()) { "MISSING_TASK_ID" }
        require(stepId.isNotBlank()) { "MISSING_STEP_ID" }
        require(idempotencyKey.isNotBlank()) { "MISSING_IDEMPOTENCY_KEY" }
        require(attemptCount >= 0) { "INVALID_ATTEMPT_COUNT" }
    }
}

enum class RecoveryAction {
    RETURN_CACHED,
    RETRY,
    ENTER_UNKNOWN,
    FAIL,
}

data class RecoveryDecision(
    val action: RecoveryAction,
    val nextStatus: ExecutionStatus,
    val reason: String,
)

object ExecutionRecoveryPolicy {
    /**
     * 上一次执行失败后的恢复决策。
     *
     * @param previous 上一次执行记录
     * @param hasSideEffect 执行是否可能已产生外部副作用
     * @param definitelyNotExecuted 是否明确确认“未执行”
     * @param timedOut 是否超时（无法确认外部状态）
     */
    fun onExecutionFailure(
        previous: ToolExecution,
        hasSideEffect: Boolean,
        definitelyNotExecuted: Boolean,
        timedOut: Boolean,
    ): RecoveryDecision = decide(previous, hasSideEffect, definitelyNotExecuted, timedOut, maxRetries = Int.MAX_VALUE)

    fun onExecutionFailure(
        previous: ToolExecution,
        hasSideEffect: Boolean,
        definitelyNotExecuted: Boolean,
        timedOut: Boolean,
        maxRetries: Int,
    ): RecoveryDecision {
        // 成功：重复调用返回原结果，不重复产生副作用
        if (previous.status == ExecutionStatus.SUCCEEDED) {
            return RecoveryDecision(RecoveryAction.RETURN_CACHED, ExecutionStatus.SUCCEEDED, "SUCCESS_IS_IDEMPOTENT")
        }
        // 明确失败且确认无副作用：可重试
        if (definitelyNotExecuted) {
            return if (previous.attemptCount >= maxRetries) {
                RecoveryDecision(RecoveryAction.FAIL, ExecutionStatus.FAILED, "RETRY_BUDGET_EXHAUSTED")
            } else {
                RecoveryDecision(RecoveryAction.RETRY, ExecutionStatus.NOT_STARTED, "CONFIRMED_NO_SIDE_EFFECT")
            }
        }
        // 超时或可能有副作用：无法确认外部状态 → UNKNOWN，先查询/人工，禁止自动重放
        if (timedOut || hasSideEffect) {
            return RecoveryDecision(RecoveryAction.ENTER_UNKNOWN, ExecutionStatus.UNKNOWN, "EXTERNAL_STATE_UNCONFIRMED")
        }
        // 其余情况按明确失败处理，不自动重试
        return RecoveryDecision(RecoveryAction.FAIL, ExecutionStatus.FAILED, "EXECUTION_FAILED_WITHOUT_SIDE_EFFECT_EVIDENCE")
    }

    private fun decide(
        previous: ToolExecution,
        hasSideEffect: Boolean,
        definitelyNotExecuted: Boolean,
        timedOut: Boolean,
        maxRetries: Int,
    ): RecoveryDecision = onExecutionFailure(previous, hasSideEffect, definitelyNotExecuted, timedOut, maxRetries)
}
