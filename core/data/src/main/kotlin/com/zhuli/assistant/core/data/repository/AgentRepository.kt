package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.agent.Approval
import com.zhuli.assistant.core.agent.ApprovalStatus
import com.zhuli.assistant.core.agent.AgentTask
import com.zhuli.assistant.core.agent.ExecutionStatus
import com.zhuli.assistant.core.agent.SideEffectState
import com.zhuli.assistant.core.agent.TaskStateMachine
import com.zhuli.assistant.core.agent.TaskStatus
import com.zhuli.assistant.core.agent.ToolExecution
import com.zhuli.assistant.core.agent.TransitionResult
import com.zhuli.assistant.core.data.db.AgentStepDao
import com.zhuli.assistant.core.data.db.AgentStepEntity
import com.zhuli.assistant.core.data.db.AgentTaskDao
import com.zhuli.assistant.core.data.db.AgentTaskEntity
import com.zhuli.assistant.core.data.db.ApprovalDao
import com.zhuli.assistant.core.data.db.ApprovalEntity
import com.zhuli.assistant.core.data.db.PlanDao
import com.zhuli.assistant.core.data.db.PlanEntity
import com.zhuli.assistant.core.data.db.ToolExecutionDao
import com.zhuli.assistant.core.data.db.ToolExecutionEntity
import java.security.MessageDigest

/** 任务持久化（A6）。状态迁移先经 core:agent.TaskStateMachine 校验。 */
class AgentTaskRepository(
    private val taskDao: AgentTaskDao,
    private val stepDao: AgentStepDao,
    private val planDao: PlanDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun createTask(task: AgentTask): AgentTask {
        taskDao.upsert(task.toEntity(clock()))
        return task
    }

    suspend fun getTask(id: String): AgentTask? = try {
        taskDao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun listTasks(limit: Int = 50): List<AgentTask> = try {
        taskDao.list(limit.coerceIn(1, 500)).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * 合法状态迁移；非法迁移返回 false 且不落库。
     * 乐观并发重试（task-10 修复“丢失的取消”）：读当前状态 → 状态机校验 → 条件 update；
     * 条件更新匹配 0 行（状态在读取后被并发修改）时重读重试，最多 MAX_TRANSITION_ATTEMPTS 次；
     * 仍非法则立即返回 false，重试耗尽返回 false。
     */
    suspend fun transition(id: String, target: TaskStatus, now: Long = clock()): Boolean {
        repeat(MAX_TRANSITION_ATTEMPTS) {
            val current = taskDao.get(id) ?: return false
            val result = TaskStateMachine.transition(current.toDomain(), target, now)
            if (result is TransitionResult.Rejected) return false
            if (
                taskDao.transition(
                    id = id,
                    expectedStatus = current.status,
                    status = target.name,
                    updatedAt = now,
                    errorCode = null,
                    finishedAt = if (TaskStateMachine.TERMINAL.contains(target)) now else null,
                ) > 0
            ) {
                return true
            }
            // 条件更新落空：状态被并发修改，重读后重试。
        }
        return false
    }

    private companion object {
        const val MAX_TRANSITION_ATTEMPTS = 3
    }

    suspend fun recordModelCall(id: String) {
        taskDao.recordModelCall(id, clock())
    }

    suspend fun recordToolCall(id: String) {
        taskDao.recordToolCall(id, clock())
    }

    suspend fun addStep(step: AgentStepEntity) {
        stepDao.upsert(step)
    }

    suspend fun listSteps(taskId: String): List<AgentStepEntity> = try {
        stepDao.forTask(taskId)
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun savePlan(plan: StoredPlan) {
        planDao.upsert(plan.toEntity())
    }

    suspend fun listPlans(taskId: String): List<StoredPlan> = try {
        planDao.forTask(taskId).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    data class StoredPlan(
        val id: String,
        val taskId: String,
        val version: Int,
        val status: String,
        val planJson: String,
        val createdAt: Long,
        val updatedAt: Long,
    )
}

/** 审批持久化（A8）。一次性消费用条件 UPDATE 保证原子。 */
class ApprovalRepository(
    private val dao: ApprovalDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun insert(approval: Approval, argsJson: String): Boolean = try {
        dao.insert(approval.toEntity(argsJson)) != -1L
    } catch (_: Exception) {
        false
    }

    /** 读取审批时持久化的参数 JSON（恢复待审批动作用）；不存在返回 null。 */
    suspend fun rawArgs(approvalId: String): String? = try {
        dao.get(approvalId)?.argsJson
    } catch (_: Exception) {
        null
    }

    /** 取消任务时把该任务所有 PENDING 审批置为 CANCELLED（取消后旧审批不可再执行）。 */
    suspend fun cancelPendingForTask(taskId: String): Boolean = try {
        dao.cancelPendingForTask(taskId, clock()) >= 0
    } catch (_: Exception) {
        false
    }

    suspend fun get(approvalId: String): Approval? = try {
        dao.get(approvalId)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun listPending(): List<Approval> = try {
        dao.pending().map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun sweepExpired(): Int = try {
        dao.sweepExpired(clock())
    } catch (_: Exception) {
        0
    }

    suspend fun decide(approvalId: String, status: ApprovalStatus, decidedBy: String?): Boolean = try {
        dao.decide(approvalId, status.name, decidedBy, clock(), clock()) > 0
    } catch (_: Exception) {
        false
    }

    /** 一次性消费：仅当 APPROVED 且未消费时成功。 */
    suspend fun consume(approvalId: String): Boolean = try {
        dao.consume(approvalId, clock()) > 0
    } catch (_: Exception) {
        false
    }
}

/** 工具执行持久化（A8）。idempotencyKey 唯一；lease 原子领取。 */
class ToolExecutionRepository(
    private val dao: ToolExecutionDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun insertOrGet(
        execution: ToolExecution,
        argsSha256: String?,
        toolCallId: String = execution.executionId,
    ): ToolExecutionEntity? = try {
        val entity = execution.toEntity(argsSha256, toolCallId, clock())
        val rowId = dao.insert(entity)
        if (rowId == -1L) dao.byIdempotencyKey(execution.idempotencyKey) else entity
    } catch (_: Exception) {
        null
    }

    suspend fun get(executionId: String): ToolExecution? = try {
        dao.get(executionId)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun byIdempotencyKey(key: String): ToolExecution? = try {
        dao.byIdempotencyKey(key)?.toDomain()
    } catch (_: Exception) {
        null
    }

    /** 原子领取：仅当 NOT_STARTED 且租约过期/无租约时成功。 */
    suspend fun claim(executionId: String, owner: String, leaseTtlMillis: Long = 60_000L): Boolean = try {
        val now = clock()
        dao.claim(executionId, owner, now, now + leaseTtlMillis, now) > 0
    } catch (_: Exception) {
        false
    }

    suspend fun markSucceeded(executionId: String, summary: String?, code: String?) {
        dao.markTerminal(executionId, ExecutionStatus.SUCCEEDED.name, clock(), summary, code, null, clock())
    }

    suspend fun markUnknown(executionId: String, error: String?) {
        dao.markTerminal(executionId, ExecutionStatus.UNKNOWN.name, clock(), null, null, error, clock())
    }

    suspend fun markFailed(executionId: String, error: String?) {
        dao.markTerminal(executionId, ExecutionStatus.FAILED.name, clock(), null, null, error, clock())
    }

    suspend fun incrementAttempt(executionId: String) {
        dao.incrementAttempt(executionId, clock())
    }

    companion object {
        fun sha256Hex(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}

private fun AgentTask.toEntity(now: Long) = AgentTaskEntity(
    id = id,
    goal = goal,
    status = status.name,
    providerId = providerId,
    modelId = modelId,
    planVersion = planVersion,
    modelCallCount = modelCallCount,
    toolCallCount = toolCallCount,
    maxModelCalls = budgetMaxModelCalls.takeIf { it > 0 },
    maxToolCalls = budgetMaxToolCalls.takeIf { it > 0 },
    lastErrorCode = lastErrorCode,
    parentTaskId = null,
    createdAt = createdAt.takeIf { it > 0 } ?: now,
    updatedAt = updatedAt.takeIf { it > 0 } ?: now,
    finishedAt = null,
)

private fun AgentTaskEntity.toDomain() = AgentTask(
    id = id,
    goal = goal,
    status = runCatching { TaskStatus.valueOf(status) }.getOrDefault(TaskStatus.CREATED),
    providerId = providerId,
    modelId = modelId,
    planVersion = planVersion,
    budgetMaxModelCalls = maxModelCalls ?: 30,
    budgetMaxToolCalls = maxToolCalls ?: 50,
    modelCallCount = modelCallCount,
    toolCallCount = toolCallCount,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastErrorCode = lastErrorCode,
)

private fun Approval.toEntity(argsJson: String) = ApprovalEntity(
    approvalId = approvalId,
    taskId = taskId,
    stepId = stepId,
    toolCallId = toolCallId,
    toolId = toolId,
    toolVersion = toolVersion,
    canonicalArgsSha256 = canonicalArgsSha256,
    argsJson = argsJson,
    riskLevel = riskLevel.name,
    policyVersion = policyVersion,
    createdAt = createdAt,
    expiresAt = expiresAt,
    status = status.name,
    decidedBy = decidedBy,
    decidedAt = decidedAt,
    consumedAt = null,
)

private fun ApprovalEntity.toDomain() = Approval(
    approvalId = approvalId,
    taskId = taskId,
    stepId = stepId,
    toolCallId = toolCallId,
    toolId = toolId,
    toolVersion = toolVersion,
    canonicalArgsSha256 = canonicalArgsSha256,
    riskLevel = runCatching { com.zhuli.assistant.core.model.policy.RiskLevel.valueOf(riskLevel) }
        .getOrDefault(com.zhuli.assistant.core.model.policy.RiskLevel.R0),
    policyVersion = policyVersion,
    createdAt = createdAt,
    expiresAt = expiresAt,
    status = runCatching { ApprovalStatus.valueOf(status) }.getOrDefault(ApprovalStatus.PENDING),
    decidedBy = decidedBy,
    decidedAt = decidedAt,
    consumed = consumedAt != null,
)

private fun ToolExecution.toEntity(argsSha256: String?, toolCallId: String, now: Long) = ToolExecutionEntity(
    executionId = executionId,
    taskId = taskId,
    stepId = stepId,
    toolCallId = toolCallId,
    toolId = toolId,
    toolVersion = toolVersion,
    idempotencyKey = idempotencyKey,
    argsSha256 = argsSha256,
    status = status.name,
    sideEffectState = sideEffectState.name,
    externalReference = null,
    resultSummary = null,
    resultCode = null,
    attemptCount = attemptCount,
    maxRetries = null,
    errorCode = null,
    startedAt = null,
    finishedAt = null,
    leaseOwner = null,
    leaseExpiresAt = null,
    createdAt = now,
    updatedAt = now,
)

private fun ToolExecutionEntity.toDomain() = ToolExecution(
    executionId = executionId,
    taskId = taskId,
    stepId = stepId,
    toolId = toolId,
    toolVersion = toolVersion,
    args = emptyMap(),
    idempotencyKey = idempotencyKey,
    status = runCatching { ExecutionStatus.valueOf(status) }.getOrDefault(ExecutionStatus.NOT_STARTED),
    sideEffectState = runCatching { SideEffectState.valueOf(sideEffectState) }
        .getOrDefault(SideEffectState.NONE),
    externalReference = externalReference,
    startedAt = startedAt,
    finishedAt = finishedAt,
    attemptCount = attemptCount,
)

private fun AgentTaskRepository.StoredPlan.toEntity() = PlanEntity(
    id = id,
    taskId = taskId,
    version = version,
    status = status,
    planJson = planJson,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun PlanEntity.toDomain() = AgentTaskRepository.StoredPlan(
    id = id,
    taskId = taskId,
    version = version,
    status = status,
    planJson = planJson,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
