package com.zhuli.assistant.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** 任务 DAO（A6）。 */
@Dao
interface AgentTaskDao {
    @Upsert
    suspend fun upsert(entity: AgentTaskEntity)

    @Query("SELECT * FROM agent_task WHERE id = :id")
    suspend fun get(id: String): AgentTaskEntity?

    @Query("SELECT * FROM agent_task WHERE status = :status ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun listByStatus(status: String, limit: Int): List<AgentTaskEntity>

    @Query("SELECT * FROM agent_task ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun list(limit: Int): List<AgentTaskEntity>

    /** 原子状态迁移：仅当当前状态匹配时才写入，返回影响行数。 */
    @Query(
        "UPDATE agent_task SET status = :status, updatedAt = :updatedAt, " +
            "lastErrorCode = :errorCode, finishedAt = :finishedAt " +
            "WHERE id = :id AND status = :expectedStatus",
    )
    suspend fun transition(
        id: String,
        expectedStatus: String,
        status: String,
        updatedAt: Long,
        errorCode: String?,
        finishedAt: Long?,
    ): Int

    @Query("UPDATE agent_task SET modelCallCount = modelCallCount + 1, updatedAt = :now WHERE id = :id")
    suspend fun recordModelCall(id: String, now: Long): Int

    @Query("UPDATE agent_task SET toolCallCount = toolCallCount + 1, updatedAt = :now WHERE id = :id")
    suspend fun recordToolCall(id: String, now: Long): Int
}

/** 步骤 DAO（A6）。 */
@Dao
interface AgentStepDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AgentStepEntity): Long

    @Query("SELECT * FROM agent_step WHERE taskId = :taskId ORDER BY stepIndex ASC")
    suspend fun forTask(taskId: String): List<AgentStepEntity>

    @Query("SELECT * FROM agent_step WHERE id = :id")
    suspend fun get(id: String): AgentStepEntity?
}

/** 计划 DAO（A7）。 */
@Dao
interface PlanDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PlanEntity): Long

    @Query("SELECT * FROM plan WHERE taskId = :taskId ORDER BY version DESC")
    suspend fun forTask(taskId: String): List<PlanEntity>

    @Query("SELECT * FROM plan WHERE id = :id")
    suspend fun get(id: String): PlanEntity?
}

/** 审批 DAO（A8）。一次性消费用条件 UPDATE 保证原子。 */
@Dao
interface ApprovalDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: ApprovalEntity): Long

    @Query("SELECT * FROM approval WHERE approvalId = :approvalId")
    suspend fun get(approvalId: String): ApprovalEntity?

    @Query("SELECT * FROM approval WHERE taskId = :taskId ORDER BY createdAt DESC")
    suspend fun forTask(taskId: String): List<ApprovalEntity>

    @Query("SELECT * FROM approval WHERE status = 'PENDING' ORDER BY expiresAt ASC")
    suspend fun pending(): List<ApprovalEntity>

    /** 决策：仅当仍为 PENDING 且未过期时生效。 */
    @Query(
        "UPDATE approval SET status = :status, decidedBy = :decidedBy, decidedAt = :decidedAt " +
            "WHERE approvalId = :approvalId AND status = 'PENDING' AND expiresAt >= :now",
    )
    suspend fun decide(
        approvalId: String,
        status: String,
        decidedBy: String?,
        decidedAt: Long,
        now: Long,
    ): Int

    /** 过期清扫：把未决策且已过期的 PENDING 标为 EXPIRED。返回处理条数。 */
    @Query("UPDATE approval SET status = 'EXPIRED' WHERE status = 'PENDING' AND expiresAt < :now")
    suspend fun sweepExpired(now: Long): Int

    /** 取消任务时把该任务所有 PENDING 审批标为 CANCELLED（取消后旧审批不可再执行）。 */
    @Query("UPDATE approval SET status = 'CANCELLED', decidedAt = :now WHERE taskId = :taskId AND status = 'PENDING'")
    suspend fun cancelPendingForTask(taskId: String, now: Long): Int

    /** 一次性消费：仅当状态为 APPROVED 且未消费时置 consumedAt，返回影响行数。 */
    @Query(
        "UPDATE approval SET consumedAt = :consumedAt " +
            "WHERE approvalId = :approvalId AND status = 'APPROVED' AND consumedAt IS NULL",
    )
    suspend fun consume(approvalId: String, consumedAt: Long): Int
}

/** 工具执行 DAO（A8）。idempotencyKey 唯一；lease 原子领取。 */
@Dao
interface ToolExecutionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: ToolExecutionEntity): Long

    @Upsert
    suspend fun upsert(entity: ToolExecutionEntity)

    @Query("SELECT * FROM tool_execution WHERE executionId = :executionId")
    suspend fun get(executionId: String): ToolExecutionEntity?

    @Query("SELECT * FROM tool_execution WHERE idempotencyKey = :key")
    suspend fun byIdempotencyKey(key: String): ToolExecutionEntity?

    @Query("SELECT * FROM tool_execution WHERE taskId = :taskId ORDER BY createdAt ASC")
    suspend fun forTask(taskId: String): List<ToolExecutionEntity>

    /** 原子领取：NOT_STARTED，或租约已过期的 RUNNING（崩溃残留）可重新领取。 */
    @Query(
        "UPDATE tool_execution SET status = 'RUNNING', startedAt = :startedAt, " +
            "leaseOwner = :owner, leaseExpiresAt = :leaseExpiresAt, updatedAt = :now " +
            "WHERE executionId = :executionId AND status IN ('NOT_STARTED','RUNNING') AND " +
            "(leaseExpiresAt IS NULL OR leaseExpiresAt < :now)",
    )
    suspend fun claim(
        executionId: String,
        owner: String,
        startedAt: Long,
        leaseExpiresAt: Long,
        now: Long,
    ): Int

    @Query("UPDATE tool_execution SET status = :status, finishedAt = :finishedAt, resultSummary = :summary, resultCode = :code, errorCode = :error, updatedAt = :now WHERE executionId = :executionId AND status = 'RUNNING'")
    suspend fun markTerminal(
        executionId: String,
        status: String,
        finishedAt: Long,
        summary: String?,
        code: String?,
        error: String?,
        now: Long,
    ): Int

    @Query("UPDATE tool_execution SET attemptCount = attemptCount + 1, updatedAt = :now WHERE executionId = :executionId")
    suspend fun incrementAttempt(executionId: String, now: Long): Int
}
