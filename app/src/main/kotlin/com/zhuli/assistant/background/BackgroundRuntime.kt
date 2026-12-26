package com.zhuli.assistant.background

import com.zhuli.assistant.core.data.db.BackgroundJobEntity
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.BackgroundJobInput
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.DataSourceConfigRepository
import com.zhuli.assistant.core.data.repository.DiagnosticRepository
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.SourceRepository
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.di.AppContainer

/**
 * 数据库驱动的主循环（A6 / §10.2 / §10.3）。
 *
 * 事实源是 [BackgroundJobRepository]（Room），WorkManager 只负责触发：
 * - 先回收过期租约（崩溃/强杀/超时后任务回到 RETRY_WAIT，不丢、不重复）；
 * - 领取（原子条件 UPDATE）成功才执行，lease 防并发 Worker 重复处理；
 * - 每个 job 结束按 [JobResult] 写终态；诊断只记 jobType/outcome 等安全键值；
 * - 单次运行有分块预算（条数 + 时间），处理不完就交给下一个周期，靠已落库进度续跑。
 */
object BackgroundRuntime {
    /** 单次 Worker 运行最多处理的 job 数（保守默认，接入设置后可调）。 */
    const val MAX_JOBS_PER_RUN: Int = 5

    /** 单次 Worker 运行的时间预算（毫秒）。 */
    const val MAX_RUN_MILLIS: Long = 25_000L

    /** 单个 job 的租约时长（毫秒）；超时由 reclaimExpiredLeases 回收。 */
    const val LEASE_TTL_MILLIS: Long = 60_000L

    /** 墓碑（软删来源）的物理清理宽限期（天）：删除只清正文，先留墓碑。 */
    const val TOMBSTONE_GRACE_DAYS: Long = 30L

    const val DIAGNOSTIC_CATEGORY: String = "BACKGROUND_JOB"

    /** 已知但本轮未注册 handler 的 jobType：挂起（不消耗重试），等 handler 注册。 */
    const val CODE_HANDLER_NOT_REGISTERED: String = "HANDLER_NOT_REGISTERED"

    /** 完全未知的 jobType：固定失败，不丢 job。 */
    const val CODE_UNKNOWN_JOB_TYPE: String = "UNKNOWN_JOB_TYPE"

    /** handler 抛异常：固定失败码，不把异常 message 带出。 */
    const val CODE_HANDLER_CRASH: String = "HANDLER_CRASH"

    /** handler 主动要求稍后重试。 */
    const val CODE_RETRY_WAIT: String = "RETRY_WAIT"

    /** 运行摘要码（§10.6 用户可见后台状态的素材）。 */
    const val CODE_RUN_COMPLETED: String = "RUN_COMPLETED"

    /**
     * handler 的执行结果。
     * - [Success]：完成（complete）；
     * - [RetryWait]：稍后重试（retryWait，不消耗尝试次数语义由 DB 尝试计数控制）；
     * - [Fail]：失败（fail；未达 maxAttempts 时自动降级为 retryWait 挂起）；
     * - [Paused]：挂起（pause，如 handler 未注册/预算暂停，不消耗重试）。
     */
    sealed interface JobResult {
        data object Success : JobResult
        data class RetryWait(val code: String) : JobResult
        data class Fail(val code: String) : JobResult
        data class Paused(val reason: String) : JobResult
    }

    /** 进度上报：处理器每处理完一个分块就调用，写心跳（lease 续期 + 进度/游标）。 */
    fun interface JobProgressReporter {
        suspend fun report(current: Int, total: Int, cursor: String?)
    }

    /**
     * 任务处理器。lead 在后续批次注册 memory extraction / embedding / brief 等实现。
     *
     * @param job 领取到的任务（payload 只有安全索引参数，不含正文）
     * @param context 仓储上下文（只读访问来源/配置/诊断）
     * @param reporter 进度上报
     */
    interface JobHandler {
        suspend fun handle(
            job: BackgroundJobEntity,
            context: JobContext,
            reporter: JobProgressReporter,
        ): JobResult
    }

    /** 处理器可用的仓储上下文（单个 Worker 运行内构造一次）。 */
    class JobContext(
        val jobs: BackgroundJobRepository,
        val sources: SourceRepository,
        val dataSourceConfig: DataSourceConfigRepository,
        val diagnostics: DiagnosticRepository,
        val database: ZhuliDatabase,
        val clock: () -> Long,
    )

    /** jobType → handler 注册表（线程安全；init 已注册 [JobType.RETENTION_SWEEP]）。 */
    object Handlers {
        private val registry = LinkedHashMap<String, JobHandler>()

        fun register(jobType: String, handler: JobHandler) {
            synchronized(registry) { registry[jobType] = handler }
        }

        fun get(jobType: String): JobHandler? = synchronized(registry) { registry[jobType] }

        fun registeredTypes(): Set<String> = synchronized(registry) { registry.keys.toSet() }

        /** 仅供测试重置注册表。 */
        fun clearForTest() = synchronized(registry) { registry.clear() }

        init {
            register(JobType.RETENTION_SWEEP, RetentionSweepHandler)
        }
    }

    /** 一次 processDueJobs 的结果（供测试与未来“最近处理时间”UI 使用）。 */
    sealed interface RunOutcome {
        data class Completed(val processed: Int, val remaining: Int, val reclaimedLeases: Int) : RunOutcome
        data object NothingToDo : RunOutcome
        data class Skipped(val decision: EligibilityDecision) : RunOutcome
    }

    /**
     * 主循环：回收租约 → 资格判定 → 按预算领取并执行任务。
     *
     * 资格为 PAUSED_* 时完全不动 job（不消耗重试），只记录诊断；
     * WAIT_NETWORK/ALLOW 继续处理，handler 内部可自行再检查网络。
     * 处理不完时返回 [RunOutcome.Completed] 且 remaining > 0，依赖下一周期/立即调度续跑。
     */
    suspend fun processDueJobs(
        handle: AppContainer.Bootstrapped,
        workerId: String,
        eligibility: BackgroundEligibility = BackgroundEligibility.ALLOW_ALL,
    ): RunOutcome {
        val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
        val context = JobContext(
            jobs = jobs,
            sources = handle.sources,
            dataSourceConfig = handle.dataSourceConfig,
            diagnostics = handle.diagnostics,
            database = handle.database,
            clock = System::currentTimeMillis,
        )
        val now = System.currentTimeMillis()

        val reclaimed = jobs.reclaimExpiredLeases(now)
        if (reclaimed > 0) {
            record(context, DiagnosticSeverity.WARN, "LEASES_RECLAIMED", mapOf("reclaimed" to reclaimed.toString()))
        }

        val decision = eligibility.decide()
        if (decision != EligibilityDecision.ALLOW && decision != EligibilityDecision.WAIT_NETWORK) {
            record(context, DiagnosticSeverity.WARN, "ELIGIBILITY_PAUSED", mapOf("decision" to decision.name))
            return RunOutcome.Skipped(decision)
        }

        val runnable = jobs.nextRunnable(now)
        if (runnable.isEmpty()) return RunOutcome.NothingToDo

        val startedAt = System.currentTimeMillis()
        var processed = 0
        var remaining = runnable.size
        for (job in runnable) {
            if (shouldStop(processed, startedAt)) {
                remaining = runnable.size - processed
                break
            }
            if (!jobs.claim(job.id, workerId, LEASE_TTL_MILLIS, now)) {
                // 别的 worker 持有租约：跳过，不算处理。
                continue
            }
            processed++
            finishJob(job, context)
            if (shouldStop(processed, startedAt)) {
                remaining = runnable.size - processed
                break
            }
        }

        record(
            context,
            DiagnosticSeverity.INFO,
            CODE_RUN_COMPLETED,
            mapOf(
                "processed" to processed.toString(),
                "remaining" to remaining.toString(),
                "elapsedMs" to (System.currentTimeMillis() - startedAt).toString(),
            ),
        )
        return RunOutcome.Completed(processed = processed, remaining = remaining, reclaimedLeases = reclaimed)
    }

    private fun shouldStop(processed: Int, startedAt: Long): Boolean = ChunkPolicy.shouldYield(
        processed = processed,
        maxItems = MAX_JOBS_PER_RUN,
        elapsedMillis = System.currentTimeMillis() - startedAt,
        maxRunMillis = MAX_RUN_MILLIS,
    )

    /** 执行单个 job：按 jobType 分发、捕获异常、写终态与诊断。 */
    private suspend fun finishJob(job: BackgroundJobEntity, context: JobContext) {
        val reporter = object : JobProgressReporter {
            override suspend fun report(current: Int, total: Int, cursor: String?) {
                context.jobs.heartbeat(job.id, current, total, cursor)
            }
        }
        val result = runCatching {
            val handler = Handlers.get(job.jobType)
            when {
                handler != null -> handler.handle(job, context, reporter)
                isKnownJobType(job.jobType) -> JobResult.Paused(CODE_HANDLER_NOT_REGISTERED)
                else -> JobResult.Fail(CODE_UNKNOWN_JOB_TYPE)
            }
        }.getOrElse { JobResult.Fail(CODE_HANDLER_CRASH) }

        when (result) {
            is JobResult.Success -> {
                context.jobs.complete(job.id)
                record(context, DiagnosticSeverity.INFO, "SUCCESS", baseAttributes(job))
            }
            is JobResult.RetryWait -> {
                context.jobs.retryWait(job.id, result.code)
                record(context, DiagnosticSeverity.WARN, CODE_RETRY_WAIT, baseAttributes(job) + ("code" to result.code))
            }
            is JobResult.Fail -> {
                // fail 只在 attemptCount >= maxAttempts 时生效；未达上限先挂起重试，
                // 达到上限后的下一次 fail 会把 job 真正置为 FAILED。
                val failed = context.jobs.fail(job.id, result.code)
                if (!failed) context.jobs.retryWait(job.id, result.code)
                record(context, DiagnosticSeverity.ERROR, "FAILED", baseAttributes(job) + ("code" to result.code))
            }
            is JobResult.Paused -> {
                context.jobs.pause(job.id, result.reason)
                record(context, DiagnosticSeverity.WARN, "PAUSED", baseAttributes(job) + ("reason" to result.reason))
            }
        }
    }

    private fun isKnownJobType(jobType: String): Boolean = jobType.uppercase() in KNOWN_JOB_TYPES

    /** core:data 的 [JobType] 常量全集（本文件只读引用，不修改 core）。 */
    private val KNOWN_JOB_TYPES: Set<String> = setOf(
        JobType.BATCH_ANALYZE,
        JobType.MEMORY_MAINTENANCE,
        JobType.EMBEDDING_REBUILD,
        JobType.RETENTION_SWEEP,
        JobType.BACKUP,
        JobType.DAILY_BRIEF,
        JobType.WEEKLY_REPORT,
    )

    private fun baseAttributes(job: BackgroundJobEntity): Map<String, String> = mapOf(
        "job" to job.jobType,
        "attempt" to job.attemptCount.toString(),
    )

    /** 诊断写失败不影响任务终态（DiagnosticRepository 自身已吞异常，这里再兜底）。 */
    private suspend fun record(
        context: JobContext,
        severity: DiagnosticSeverity,
        code: String,
        attributes: Map<String, String>,
    ) {
        runCatching {
            context.diagnostics.record(severity, DIAGNOSTIC_CATEGORY, code, attributes)
        }
    }

    /**
     * 每天入队一次保留清理（[JobType.RETENTION_SWEEP]）。
     * dedupeKey 按天幂等：同一天重复调用不会重复入队；返回 null 表示已存在/失败。
     * lead 可在 bootstrap 完成后或每日周期里调用。
     */
    suspend fun enqueueRetentionSweep(handle: AppContainer.Bootstrapped): String? {
        val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
        val dayKey = "retention-sweep:${System.currentTimeMillis() / 86_400_000L}"
        return jobs.enqueue(
            BackgroundJobInput(
                jobType = JobType.RETENTION_SWEEP,
                notBefore = System.currentTimeMillis(),
                priority = 10,
                dedupeKey = dayKey,
            ),
        )
    }

    /** B7：按天/周幂等入队日报、周报任务（由周期 Worker 触发；无 Provider 时走本地模板）。 */
    suspend fun ensureBriefScheduled(handle: AppContainer.Bootstrapped) {
        val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
        val now = System.currentTimeMillis()
        val dayKey = now / 86_400_000L
        runCatching {
            jobs.enqueue(
                BackgroundJobInput(
                    jobType = JobType.DAILY_BRIEF,
                    notBefore = now,
                    priority = 5,
                    dedupeKey = "brief-daily:$dayKey",
                ),
            )
        }
        val weekKey = now / (7L * 86_400_000L)
        runCatching {
            jobs.enqueue(
                BackgroundJobInput(
                    jobType = JobType.WEEKLY_REPORT,
                    notBefore = now,
                    priority = 6,
                    dedupeKey = "brief-weekly:$weekKey",
                ),
            )
        }
    }

    private object RetentionSweepHandler : JobHandler {
        override suspend fun handle(
            job: BackgroundJobEntity,
            context: JobContext,
            reporter: JobProgressReporter,
        ): JobResult {
        reporter.report(0, 2, null)
            val retentionDays = context.dataSourceConfig.all()
                .associate { it.sourceType to it.retentionDays }
            val expired = context.sources.expireByRetention(retentionDays)
        reporter.report(1, 2, null)
            val purged = context.sources.purgeDeletedBefore(
                context.clock() - TOMBSTONE_GRACE_DAYS * 86_400_000L,
            )
            // A20：来源清理后，级联墓碑“证据来源全部失效”的非用户记忆事实；
            // 失败只吞异常，不影响保留清理结果。
            try {
                val gone = context.sources.deletedSourceIds()
                if (gone.isNotEmpty()) {
                    val memRepo = MemoryRepository(
                        candidateDao = context.database.memoryCandidateDao(),
                        factDao = context.database.memoryFactDao(),
                        evidenceDao = context.database.memoryEvidenceDao(),
                        relationDao = context.database.memoryRelationDao(),
                        entityDao = context.database.memoryEntityDao(),
                        revisionDao = context.database.memoryRevisionDao(),
                        embeddingDao = context.database.memoryEmbeddingDao(),
                    )
                    memRepo.tombstoneFactsWithGoneEvidence(gone)
                }
            } catch (_: Exception) {
                // 级联墓碑失败不影响保留清理结果。
            }
        reporter.report(2, 2, null)
            return JobResult.Success
        }
    }
}
