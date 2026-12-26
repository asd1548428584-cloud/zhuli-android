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
    /** P6：主动扫描已到时但未被闹钟送达的提醒，并在用户门控允许时补发通知。 */
    const val PROACTIVE_SCAN = "PROACTIVE_SCAN"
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
 * 后台任务租约句柄（R-01 fencing token）：[claim] 成功后返回。
 *
 * Worker 的 heartbeat/complete/retryWait/fail 必须携带本句柄；DAO 按
 * status=RUNNING + leaseOwner + attemptCount 三条件匹配后才生效。租约过期被回收、
 * 任务被新 Worker 重新领取后 attemptCount 已递增，旧 Worker 的迟到写回必然失败。
 *
 * @param jobId 任务 id
 * @param owner 领取时的租约持有者（workerId）
 * @param attempt claim 后递增完成的 attemptCount（fencing token）
 */
data class JobLease(
    val jobId: String,
    val owner: String,
    val attempt: Int,
)

/**
 * 后台任务持久化（§10.2）。数据库记录是任务事实源；领取/心跳/完成都是原子条件更新，
 * 防止并发 Worker 重复处理。dedupeKey 幂等（重复入队返回 null）。
 *
 * R-01：租约内写回（heartbeat/complete/retryWait/fail）一律按 [JobLease] 的
 * owner+attemptCount 条件更新，旧 Worker 迟到写回失败；pause/cancel 为管理员式按 id 操作。
 */
class BackgroundJobRepository(
    private val dao: BackgroundJobDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun enqueue(input: BackgroundJobInput): String? = try {
        val dedupeKey = input.dedupeKey
        if (dedupeKey != null) {
            val existing = dao.getByDedupeKey(dedupeKey)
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

    /** P3/P6：按任务类型取最近若干条（信息箱派生真实处理状态用；有上限）。 */
    suspend fun recentByJobType(jobType: String, limit: Int = 500): List<BackgroundJobEntity> = try {
        dao.recentByJobType(jobType, limit.coerceIn(1, 1000))
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * 原子领取：仅当 PENDING/RETRY_WAIT 且租约过期（或无租约）时成功。
     * 成功返回 [JobLease]（attempt 为 claim 后递增完成的 attemptCount）；失败返回 null。
     */
    suspend fun claim(id: String, owner: String, leaseTtlMillis: Long = 60_000L, now: Long = clock()): JobLease? = try {
        if (dao.claim(id, owner, now + leaseTtlMillis, now) == 0) {
            null
        } else {
            val claimed = dao.get(id)
            if (claimed == null) {
                null
            } else {
                JobLease(jobId = id, owner = owner, attempt = claimed.attemptCount)
            }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * 心跳（Fencing）：写进度/游标并把租期延长到 now+leaseTtlMillis。
     * 仅当任务仍 RUNNING 且 leaseOwner+attemptCount 与 [lease] 匹配时生效，否则返回 false。
     */
    suspend fun heartbeat(
        lease: JobLease,
        current: Int,
        total: Int,
        cursor: String? = null,
        leaseTtlMillis: Long = 60_000L,
        now: Long = clock(),
    ): Boolean = try {
        dao.heartbeat(lease.jobId, lease.owner, lease.attempt, current, total, cursor, now + leaseTtlMillis) > 0
    } catch (_: Exception) {
        false
    }

    /** 完成（Fencing）：仅当本代租约仍持有任务时置 SUCCEEDED。 */
    suspend fun complete(lease: JobLease, now: Long = clock()): Boolean = try {
        dao.complete(lease.jobId, lease.owner, lease.attempt, now) > 0
    } catch (_: Exception) {
        false
    }

    /** 重试等待（Fencing）：仅当本代租约仍持有任务时置 RETRY_WAIT。 */
    suspend fun retryWait(lease: JobLease, code: String?, now: Long = clock()): Boolean = try {
        dao.retryWait(lease.jobId, lease.owner, lease.attempt, code, now) > 0
    } catch (_: Exception) {
        false
    }

    /**
     * 失败（Fencing）：仅当本代租约仍持有任务且 attemptCount >= maxAttempts 时置 FAILED；
     * 未达上限返回 false（调用方应改走 retryWait，等下一轮 claim 消耗尝试次数）。
     */
    suspend fun fail(lease: JobLease, code: String?, now: Long = clock()): Boolean = try {
        dao.fail(lease.jobId, lease.owner, lease.attempt, code, now) > 0
    } catch (_: Exception) {
        false
    }

    /**
     * 暂停（Fencing）：仅当本代租约仍持有 RUNNING 任务时置 PAUSED 并清空租约。
     * 旧 Worker 失去租约后的迟到 pause 返回 false；无租约的管理员式暂停见 [pause]。
     */
    suspend fun pause(lease: JobLease, reason: String?): Boolean = try {
        dao.pause(lease.jobId, lease.owner, lease.attempt, reason) > 0
    } catch (_: Exception) {
        false
    }

    /** 管理员式按 id 暂停（无需租约；供测试/人工操作使用，不校验 lease）。 */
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
