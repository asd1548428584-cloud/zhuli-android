package com.zhuli.assistant.core.agent

/**
 * V1.4 §8.6 任务状态机：纯 JVM 契约，不依赖 Android/Room/网络。
 *
 * 状态变化由本地 Task Engine 决定；UNKNOWN 的恢复只能通过外部状态查询
 * （[TaskStateMachine.resolveUnknown]）或人工裁决路径，禁止直接重试 RUNNING。
 */
enum class TaskStatus {
    CREATED,
    PLANNING,
    WAITING_APPROVAL,
    READY,
    RUNNING,
    PAUSED,
    VERIFYING,
    COMPLETED,
    FAILED,
    UNKNOWN,
    CANCELLED,
    EXPIRED,
}

data class AgentTask(
    val id: String,
    val goal: String,
    val status: TaskStatus = TaskStatus.CREATED,
    val providerId: String? = null,
    val modelId: String? = null,
    val planVersion: Int? = null,
    val budgetMaxModelCalls: Int = 30,
    val budgetMaxToolCalls: Int = 50,
    val modelCallCount: Int = 0,
    val toolCallCount: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val lastErrorCode: String? = null,
) {
    init {
        require(id.isNotBlank()) { "MISSING_TASK_ID" }
        require(goal.isNotBlank()) { "MISSING_TASK_GOAL" }
        require(budgetMaxModelCalls >= 0) { "INVALID_MODEL_BUDGET" }
        require(budgetMaxToolCalls >= 0) { "INVALID_TOOL_BUDGET" }
    }
}

sealed interface TransitionResult {
    data class Accepted(val task: AgentTask) : TransitionResult

    data class Rejected(val from: TaskStatus, val to: TaskStatus, val code: String) : TransitionResult
}

object TaskStateMachine {
    /** 终态：COMPLETED/FAILED/CANCELLED/EXPIRED，不可再回退。 */
    val TERMINAL: Set<TaskStatus> = setOf(
        TaskStatus.COMPLETED,
        TaskStatus.FAILED,
        TaskStatus.CANCELLED,
        TaskStatus.EXPIRED,
    )

    private val TRANSITIONS: Map<TaskStatus, Set<TaskStatus>> = mapOf(
        TaskStatus.CREATED to setOf(TaskStatus.PLANNING, TaskStatus.CANCELLED, TaskStatus.EXPIRED),
        TaskStatus.PLANNING to setOf(
            TaskStatus.WAITING_APPROVAL,
            TaskStatus.READY,
            TaskStatus.FAILED,
            TaskStatus.CANCELLED,
            TaskStatus.EXPIRED,
        ),
        TaskStatus.WAITING_APPROVAL to setOf(
            TaskStatus.READY,
            TaskStatus.RUNNING,
            TaskStatus.FAILED,
            TaskStatus.CANCELLED,
            TaskStatus.EXPIRED,
        ),
        TaskStatus.READY to setOf(TaskStatus.RUNNING, TaskStatus.CANCELLED, TaskStatus.EXPIRED),
        TaskStatus.RUNNING to setOf(
            TaskStatus.PAUSED,
            TaskStatus.VERIFYING,
            TaskStatus.FAILED,
            TaskStatus.UNKNOWN,
            TaskStatus.CANCELLED,
            TaskStatus.EXPIRED,
        ),
        TaskStatus.PAUSED to setOf(TaskStatus.RUNNING, TaskStatus.CANCELLED, TaskStatus.EXPIRED),
        TaskStatus.VERIFYING to setOf(
            TaskStatus.RUNNING,
            TaskStatus.COMPLETED,
            TaskStatus.FAILED,
            TaskStatus.UNKNOWN,
            TaskStatus.CANCELLED,
            TaskStatus.EXPIRED,
        ),
        // UNKNOWN 不允许直接回 RUNNING；只能经 resolveUnknown 或用户放弃
        TaskStatus.UNKNOWN to setOf(TaskStatus.CANCELLED, TaskStatus.EXPIRED),
        TaskStatus.COMPLETED to emptySet(),
        TaskStatus.FAILED to emptySet(),
        TaskStatus.CANCELLED to emptySet(),
        TaskStatus.EXPIRED to emptySet(),
    )

    fun canTransition(from: TaskStatus, to: TaskStatus): Boolean = rejectionCode(from, to) == null

    fun transition(task: AgentTask, target: TaskStatus, nowMillis: Long): TransitionResult {
        val code = rejectionCode(task.status, target)
        if (code != null) {
            return TransitionResult.Rejected(task.status, target, code)
        }
        return TransitionResult.Accepted(task.copy(status = target, updatedAt = nowMillis))
    }

    /**
     * UNKNOWN 的唯一恢复路径：外部状态查询或人工裁决。
     * 成功 → VERIFYING（继续验证后 COMPLETED）；失败 → FAILED；人工放弃 → CANCELLED。
     * 禁止通过 transition 直接回到 RUNNING。
     */
    enum class UnknownResolution {
        EXTERNAL_CONFIRMED_SUCCESS,
        EXTERNAL_CONFIRMED_FAILURE,
        HUMAN_ABORT,
    }

    fun resolveUnknown(task: AgentTask, resolution: UnknownResolution, nowMillis: Long): TransitionResult {
        if (task.status != TaskStatus.UNKNOWN) {
            return TransitionResult.Rejected(task.status, task.status, "NOT_IN_UNKNOWN_STATE")
        }
        val target = when (resolution) {
            UnknownResolution.EXTERNAL_CONFIRMED_SUCCESS -> TaskStatus.VERIFYING
            UnknownResolution.EXTERNAL_CONFIRMED_FAILURE -> TaskStatus.FAILED
            UnknownResolution.HUMAN_ABORT -> TaskStatus.CANCELLED
        }
        return TransitionResult.Accepted(task.copy(status = target, updatedAt = nowMillis))
    }

    internal fun rejectionCode(from: TaskStatus, to: TaskStatus): String? {
        if (from == to) return "NO_OP_TRANSITION"
        if (from in TERMINAL) return "TERMINAL_STATE:$from"
        if (from == TaskStatus.UNKNOWN && to != TaskStatus.CANCELLED && to != TaskStatus.EXPIRED) {
            return "UNKNOWN_REQUIRES_RESOLUTION"
        }
        val allowed = TRANSITIONS[from] ?: emptySet()
        return if (to in allowed) null else "ILLEGAL_TRANSITION:$from->$to"
    }
}
