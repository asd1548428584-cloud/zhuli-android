package com.zhuli.assistant.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** 后台任务 DAO（§10.2）。原子领取用条件 UPDATE。 */
@Dao
interface BackgroundJobDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: BackgroundJobEntity): Long

    @Upsert
    suspend fun upsert(entity: BackgroundJobEntity)

    @Query("SELECT * FROM background_job WHERE id = :id")
    suspend fun get(id: String): BackgroundJobEntity?

    @Query("SELECT * FROM background_job WHERE dedupeKey = :key")
    suspend fun getByDedupeKey(key: String): BackgroundJobEntity?

    @Query("SELECT * FROM background_job WHERE status = :status ORDER BY priority DESC, createdAt ASC")
    suspend fun byStatus(status: String): List<BackgroundJobEntity>

    /** 待运行且已到期的任务：按优先级、notBefore 排序。 */
    @Query(
        "SELECT * FROM background_job WHERE status IN ('PENDING','RETRY_WAIT') " +
            "AND notBefore <= :now ORDER BY priority DESC, createdAt ASC",
    )
    suspend fun runnable(now: Long): List<BackgroundJobEntity>

    /** 原子领取：仅当状态为 PENDING/RETRY_WAIT 且租约过期（或无租约）时置 RUNNING。 */
    @Query(
        "UPDATE background_job SET status = 'RUNNING', leaseOwner = :owner, " +
            "leaseExpiresAt = :leaseExpiresAt, lastAttemptAt = :now, attemptCount = attemptCount + 1 " +
            "WHERE id = :id AND status IN ('PENDING','RETRY_WAIT') AND " +
            "(leaseOwner IS NULL OR leaseExpiresAt IS NULL OR leaseExpiresAt < :now)",
    )
    suspend fun claim(id: String, owner: String, leaseExpiresAt: Long, now: Long): Int

    /** 过期租约回收：把 RUNNING 且租约过期的任务重新置为 RETRY_WAIT（或 PENDING）。 */
    @Query(
        "UPDATE background_job SET status = 'RETRY_WAIT', leaseOwner = NULL, leaseExpiresAt = NULL " +
            "WHERE status = 'RUNNING' AND leaseExpiresAt IS NOT NULL AND leaseExpiresAt < :now",
    )
    suspend fun reclaimExpiredLeases(now: Long): Int

    /**
     * 心跳：同时写进度/游标并把租期延长到 :leaseExpiresAt。
     * Fencing：仅当 id + status=RUNNING + leaseOwner + attemptCount 全部匹配（本代 Worker）才生效；
     * 租约被回收并被新 Worker 重新领取后，attemptCount 已变化，旧 Worker 的迟到写回影响 0 行。
     */
    @Query(
        "UPDATE background_job SET progressCurrent = :current, progressTotal = :total, nextCursor = :cursor, " +
            "leaseExpiresAt = :leaseExpiresAt WHERE id = :jobId AND status = 'RUNNING' " +
            "AND leaseOwner = :owner AND attemptCount = :attempt",
    )
    suspend fun heartbeat(jobId: String, owner: String, attempt: Int, current: Int, total: Int, cursor: String?, leaseExpiresAt: Long): Int

    /** 完成（Fencing）：仅当本代租约仍持有任务时置 SUCCEEDED 并清空租约。 */
    @Query(
        "UPDATE background_job SET status = 'SUCCEEDED', finishedAt = :now, leaseOwner = NULL, leaseExpiresAt = NULL " +
            "WHERE id = :jobId AND status = 'RUNNING' AND leaseOwner = :owner AND attemptCount = :attempt",
    )
    suspend fun complete(jobId: String, owner: String, attempt: Int, now: Long): Int

    /** 重试等待（Fencing）：仅当本代租约仍持有任务时置 RETRY_WAIT、清空租约并记录错误码。 */
    @Query(
        "UPDATE background_job SET status = 'RETRY_WAIT', lastErrorCode = :code, lastErrorAt = :now, " +
            "leaseOwner = NULL, leaseExpiresAt = NULL WHERE id = :jobId AND status = 'RUNNING' " +
            "AND leaseOwner = :owner AND attemptCount = :attempt",
    )
    suspend fun retryWait(jobId: String, owner: String, attempt: Int, code: String?, now: Long): Int

    /**
     * 失败（Fencing）：仅当本代租约仍持有任务且已达最大尝试次数时置 FAILED；
     * 未达上限返回 0（调用方应改走 retryWait）。RETRY_WAIT 无租约，不再允许无租约直转 FAILED。
     */
    @Query(
        "UPDATE background_job SET status = 'FAILED', lastErrorCode = :code, lastErrorAt = :now, finishedAt = :now, " +
            "leaseOwner = NULL, leaseExpiresAt = NULL WHERE id = :jobId AND status = 'RUNNING' " +
            "AND leaseOwner = :owner AND attemptCount = :attempt AND attemptCount >= maxAttempts",
    )
    suspend fun fail(jobId: String, owner: String, attempt: Int, code: String?, now: Long): Int

    @Query("UPDATE background_job SET status = 'PAUSED', pausedReason = :reason, leaseOwner = NULL, leaseExpiresAt = NULL WHERE id = :id AND status IN ('PENDING','RETRY_WAIT','RUNNING')")
    suspend fun pause(id: String, reason: String?): Int

    /**
     * 暂停（Fencing）：仅当本代租约仍持有 RUNNING 任务时置 PAUSED 并清空租约。
     * 旧 Worker 失去租约（回收后被新 Worker 领取）后的迟到 pause 影响 0 行；
     * 无租约场景请走管理员式按 id 的 [pause]。
     */
    @Query(
        "UPDATE background_job SET status = 'PAUSED', pausedReason = :reason, leaseOwner = NULL, leaseExpiresAt = NULL " +
            "WHERE id = :jobId AND status = 'RUNNING' AND leaseOwner = :owner AND attemptCount = :attempt",
    )
    suspend fun pause(jobId: String, owner: String, attempt: Int, reason: String?): Int

    @Query("UPDATE background_job SET status = 'PENDING', pausedReason = NULL WHERE id = :id AND status = 'PAUSED'")
    suspend fun resume(id: String): Int

    @Query("UPDATE background_job SET status = 'CANCELLED', finishedAt = :now, leaseOwner = NULL, leaseExpiresAt = NULL WHERE id = :id AND status != 'CANCELLED' AND status != 'SUCCEEDED' AND status != 'FAILED'")
    suspend fun cancel(id: String, now: Long): Int

    @Query("SELECT COUNT(*) FROM background_job WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    @Query("SELECT * FROM background_job WHERE jobType = :jobType ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun recentByJobType(jobType: String, limit: Int): List<BackgroundJobEntity>
}

/** 提醒 DAO（§11.2）。 */
@Dao
interface ReminderDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ReminderEntity): Long

    @Query("SELECT * FROM reminder WHERE id = :id")
    suspend fun get(id: String): ReminderEntity?

    @Query("SELECT * FROM reminder ORDER BY triggerAt ASC")
    suspend fun all(): List<ReminderEntity>

    @Query("SELECT * FROM reminder WHERE status = :status ORDER BY triggerAt ASC")
    suspend fun byStatus(status: String): List<ReminderEntity>

    @Query("SELECT * FROM reminder WHERE triggerAt <= :now AND status = 'PENDING' ORDER BY triggerAt ASC")
    suspend fun due(now: Long): List<ReminderEntity>

    @Query("UPDATE reminder SET status = 'FIRED', firedAt = :now, updatedAt = :now WHERE id = :id AND status = 'PENDING'")
    suspend fun markFired(id: String, now: Long): Int
}
