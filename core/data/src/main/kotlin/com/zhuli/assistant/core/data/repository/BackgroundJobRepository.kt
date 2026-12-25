package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.BackgroundJobDao
import com.zhuli.assistant.core.data.db.BackgroundJobEntity
import java.util.UUID

/** 后台任务类型（§10.2 / §10.3）。 */
object JobType {
    const val BATCH_ANALYZE = "BATCH_ANALYZE"
    const val MEMORY_MAINTENANCE = "MEMORY_MAINTENANCE"
    const val EMBEDDING_REBUILD = "EMBEDDING_REBUILD"
    const val RETENTION_SWEEP = "RETENTION_SWEEP"
    const val BACKUP = "BACKUP"
    const val DAILY_BRIEF = "DAILY_BRIEF"
    const val WEEKLY_REPORT = "WEEKLY_REPORT"
}

/** 后台任务状态（§10.2）。 */
object JobStatus {
    const val PENDING = "PENDING"
    const val RUNNING = "RUNNING"
    const val PAUSED = "PAUSED"
    const val RETRY_WAIT = "RETRY_WAIT"
    const val SUCCEEDED = "SUCCEEDED"
    const val FAILED = "FAILED"
    const val CANCELLED = "CANCELLED"
}

/** 后台任务输入（仅安全索引参数，payload 不含正文）。 */
data class BackgroundJobInput(
    val jobType: String,
    val scopeId: String? = null,
    val sourceRange: String? = null,
    val notBefore: Long,
    val priority: Int = 0,
    val maxAttempts: Int = 5,
    val progressTotal: Int = 0,
    val estimatedTokens: Long? = null,
    val estimatedCostMicros: Long? = null,
    val budgetPeriod: String? = null,
    val dedupeKey: String? = null,
    val payloadJson: String? = null,
)

/**
 * 后台任务持久化（§10.2）。数据库记录是任务事实源；领取/心跳/完成都是原子条件更新，
 * 防止并发 Worker 重复处理。dedupeKey 幂等（重复入队返回 null）。
 */
class BackgroundJobRepository(
    private val dao: BackgroundJobDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun enqueue(input: BackgroundJobInput): String? = try {
        if (input.dedupeKey != null) {
            val existing = dao.getByDedupeKey(input.dedupeKey!!)
            if (existing != null) return null
        }
        val now = clock()
        val entity = BackgroundJobEntity(
            id = UUID.randomUUID().toString(),
            jobType = input.jobType,
            scopeId = input.scopeId,
            sourceRange = input.sourceRange,
            status = JobStatus.PENDING,
            priority = input.priority,
            createdAt = now,
            notBefore = input.notBefore,
            lastAttemptAt = null,
            attemptCount = 0,
            maxAttempts = input.maxAttempts,
            leaseOwner = null,
            leaseExpiresAt = null,
            progressCurrent = 0,
            progressTotal = input.progressTotal,
            nextCursor = null,
            lastErrorCode = null,
            lastErrorAt = null,
            finishedAt = null,
            estimatedTokens = input.estimatedTokens,
            estimatedCostMicros = input.estimatedCostMicros,
            budgetPeriod = input.budgetPeriod,
            dedupeKey = input.dedupeKey,
            payloadJson = input.payloadJson,
            pausedReason = null,
        )
        val rowId = dao.insert(entity)
        if (rowId == -1L) null else entity.id
    } catch (_: Exception) {
        null
    }

    suspend fun get(id: String): BackgroundJobEntity? = try {
        dao.get(id)
    } catch (_: Exception) {
        null
    }

    suspend fun nextRunnable(now: Long = clock()): List<BackgroundJobEntity> = try {
        dao.runnable(now)
    } catch (_: Exception) {
        emptyList()
    }

    /** 原子领取：仅当 PENDING/RETRY_WAIT 且租约过期（或无租约）时成功。 */
    suspend fun claim(id: String, owner: String, leaseTtlMillis: Long = 60_000L, now: Long = clock()): Boolean = try {
        dao.claim(id, owner, now + leaseTtlMillis, now) > 0
    } catch (_: Exception) {
        false
    }

    suspend fun heartbeat(id: String, current: Int, total: Int, cursor: String? = null): Boolean = try {
        dao.heartbeat(id, current, total, cursor) > 0
    } catch (_: Exception) {
        false
    }

    suspend fun complete(id: String): Boolean = try {
        dao.complete(id, clock()) > 0
    } catch (_: Exception) {
        false
    }

    suspend fun retryWait(id: String, code: String?): Boolean = try {
        dao.retryWait(id, code, clock()) > 0
    } catch (_: Exception) {
        false
    }

    /** 失败：仅当 RUNNING/RETRY_WAIT 且已达最大尝试次数时置 FAILED。 */
    suspend fun fail(id: String, code: String?): Boolean = try {
        dao.fail(id, code, clock()) > 0
    } catch (_: Exception) {
        false
    }

    suspend fun pause(id: String, reason: String?): Boolean = try {
        dao.pause(id, reason) > 0
    } catch (_: Exception) {
        false
    }

    suspend fun resume(id: String): Boolean = try {
        dao.resume(id) > 0
    } catch (_: Exception) {
        false
    }

    suspend fun cancel(id: String): Boolean = try {
        dao.cancel(id, clock()) > 0
    } catch (_: Exception) {
        false
    }

    /** 回收过期租约：把 RUNNING 且租约过期的任务重新置为 RETRY_WAIT。 */
    suspend fun reclaimExpiredLeases(now: Long = clock()): Int = try {
        dao.reclaimExpiredLeases(now)
    } catch (_: Exception) {
        0
    }

    suspend fun countsByStatus(): Map<String, Int> = try {
        listOf(
            JobStatus.PENDING,
            JobStatus.RUNNING,
            JobStatus.PAUSED,
            JobStatus.RETRY_WAIT,
            JobStatus.SUCCEEDED,
            JobStatus.FAILED,
            JobStatus.CANCELLED,
        ).associateWith { status -> dao.countByStatus(status) }
    } catch (_: Exception) {
        emptyMap()
    }
}
