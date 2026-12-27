package com.zhuli.assistant.background

import com.zhuli.assistant.core.data.db.BackgroundJobEntity
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.BackgroundJobInput
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.DataSourceConfigRepository
import com.zhuli.assistant.core.data.repository.DiagnosticRepository
import com.zhuli.assistant.core.data.repository.JobLease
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

    /** 租约已被回收/抢占，旧 Worker 的终态或进度写回被 fencing 拒绝。 */
    const val CODE_LEASE_LOST: String = "LEASE_LOST"

    /** 保留清理已完成物理删除，但来源失效后的记忆级联墓碑落库失败，需要重试。 */
    const val CODE_RETENTION_CASCADE_FAILED: String = "RETENTION_CASCADE_FAILED"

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
     * 资格按 jobType 判断：只有 ALLOW 的任务会被领取；PAUSED_* 与 WAIT_NETWORK
     * 都完全不动 job、不消耗重试，只记录诊断。预算/离线不阻止本地维护任务。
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

        val runnable = jobs.nextRunnable(now)
        if (runnable.isEmpty()) return RunOutcome.NothingToDo

        // P1-A：资格按 jobType 判断。预算耗尽/离线只阻止需要云端 AI 的任务，
        // 本地保留清理等任务仍可继续；全部被阻断时不动任何 job、不消耗重试。
        val allowed = ArrayList<BackgroundJobEntity>(runnable.size)
        for (job in runnable) {
            // 来源批处理按真实来源类型判定权限：CHAT 来源是用户主动输入，不受外部来源云端授权门控；
            // 外部来源仍由 DataSourceConfig + handler 内的 MemoryExtractionAccessPolicy 双重校验。
            val sourceType = if (job.jobType.equals(JobType.BATCH_ANALYZE, ignoreCase = true)) {
                job.payloadJson?.takeIf { it.isNotBlank() }?.let { sourceId ->
                    runCatching { context.sources.get(sourceId)?.sourceType }.getOrNull()
                }
            } else {
                null
            }
            if (eligibility.decideFor(job.jobType, sourceType) == EligibilityDecision.ALLOW) {
                allowed += job
            }
        }
        if (allowed.isEmpty()) {
            val first = runnable.first()
            val firstSourceType = if (first.jobType.equals(JobType.BATCH_ANALYZE, ignoreCase = true)) {
                first.payloadJson?.takeIf { it.isNotBlank() }?.let { sourceId ->
                    runCatching { context.sources.get(sourceId)?.sourceType }.getOrNull()
                }
            } else {
                null
            }
            val blocked = eligibility.decideFor(first.jobType, firstSourceType)
            record(
                context,
                DiagnosticSeverity.WARN,
                "ELIGIBILITY_PAUSED",
                mapOf("decision" to blocked.name, "jobType" to first.jobType),
            )
            return RunOutcome.Skipped(blocked)
        }

        val startedAt = System.currentTimeMillis()
        var processed = 0
        var remaining = runnable.size
        for (job in allowed) {
            if (shouldStop(processed, startedAt)) {
                remaining = runnable.size - processed
                break
            }
            // 每次领取都从当前时刻计算租期，避免一轮内后续任务的租期被开始时间提前消耗。
            val lease = jobs.claim(job.id, workerId, LEASE_TTL_MILLIS)
            if (lease == null) {
                // 别的 worker 持有租约：跳过，不算处理。
                continue
            }
            processed++
            finishJob(job, lease, context)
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
    private suspend fun finishJob(job: BackgroundJobEntity, lease: JobLease, context: JobContext) {
        val reporter = object : JobProgressReporter {
            override suspend fun report(current: Int, total: Int, cursor: String?) {
                // heartbeat 同时续租并校验 owner/attempt；失去租约时返回 false。
                context.jobs.heartbeat(lease, current, total, cursor)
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

        val attributes = baseAttributes(job, lease)
        when (result) {
            is JobResult.Success -> {
                if (context.jobs.complete(lease)) {
                    record(context, DiagnosticSeverity.INFO, "SUCCESS", attributes)
                } else {
                    record(context, DiagnosticSeverity.WARN, CODE_LEASE_LOST, attributes)
                }
            }
            is JobResult.RetryWait -> {
                if (context.jobs.retryWait(lease, result.code)) {
                    record(context, DiagnosticSeverity.WARN, CODE_RETRY_WAIT, attributes + ("code" to result.code))
                } else {
                    record(context, DiagnosticSeverity.WARN, CODE_LEASE_LOST, attributes)
                }
            }
            is JobResult.Fail -> {
                // fail 只在 attemptCount >= maxAttempts 时生效；未达上限先挂起重试，
                // 达到上限后的下一次 fail 会把 job 真正置为 FAILED。
                val failed = context.jobs.fail(lease, result.code)
                if (failed) {
                    record(context, DiagnosticSeverity.ERROR, "FAILED", attributes + ("code" to result.code))
                } else if (context.jobs.retryWait(lease, result.code)) {
                    record(context, DiagnosticSeverity.WARN, CODE_RETRY_WAIT, attributes + ("code" to result.code))
                } else {
                    record(context, DiagnosticSeverity.WARN, CODE_LEASE_LOST, attributes)
                }
            }
            is JobResult.Paused -> {
                if (context.jobs.pause(lease, result.reason)) {
                    record(context, DiagnosticSeverity.WARN, "PAUSED", attributes + ("reason" to result.reason))
                } else {
                    record(context, DiagnosticSeverity.WARN, CODE_LEASE_LOST, attributes)
                }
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
        JobType.PROACTIVE_SCAN,
    )

    private fun baseAttributes(job: BackgroundJobEntity, lease: JobLease): Map<String, String> = mapOf(
        "job" to job.jobType,
        "attempt" to lease.attempt.toString(),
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

    /**
     * P6：按 15 分钟时间桶幂等入队主动扫描（同桶重复调用不会重复入队）。
     * 仅本地读提醒/诊断并受用户门控发通知，不需要网络、不消耗模型预算。
     */
    suspend fun ensureProactiveScanScheduled(handle: AppContainer.Bootstrapped): String? {
        val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
        val now = System.currentTimeMillis()
        val bucket = now / PROACTIVE_SCAN_BUCKET_MILLIS
        return runCatching {
            jobs.enqueue(
                BackgroundJobInput(
                    jobType = JobType.PROACTIVE_SCAN,
                    notBefore = now,
                    priority = 7,
                    dedupeKey = "proactive-scan:$bucket",
                ),
            )
        }.getOrNull()
    }

    /** P4：每天幂等入队记忆维护（清理非 ACTIVE/孤儿向量，并可选清理当前空间之外的 ACTIVE 旧空间向量）；由周期 Worker 触发。 */
    suspend fun ensureMemoryMaintenanceScheduled(handle: AppContainer.Bootstrapped): String? {
        val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
        val now = System.currentTimeMillis()
        val dayKey = now / 86_400_000L
        return runCatching {
            jobs.enqueue(
                BackgroundJobInput(
                    jobType = JobType.MEMORY_MAINTENANCE,
                    notBefore = now,
                    priority = 9,
                    dedupeKey = "memory-maintenance:$dayKey",
                ),
            )
        }.getOrNull()
    }

    /**
     * P9：每天幂等入队一次本地自动恢复点（[JobType.BACKUP]）。
     * 纯本地加密导出，不需要网络、不消耗模型预算；同一天重复调用不会重复入队。
     */
    suspend fun ensureBackupScheduled(handle: AppContainer.Bootstrapped): String? {
        val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
        val now = System.currentTimeMillis()
        val dayKey = now / 86_400_000L
        return runCatching {
            jobs.enqueue(
                BackgroundJobInput(
                    jobType = JobType.BACKUP,
                    notBefore = now,
                    priority = 11,
                    dedupeKey = "backup-local:$dayKey",
                ),
            )
        }.getOrNull()
    }

    private const val PROACTIVE_SCAN_BUCKET_MILLIS: Long = 15 * 60_000L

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
            // 级联也是保留清理的业务结果，失败不能返回 Success，否则会留下可检索旧事实。
            val cascadeOk = try {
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
                true
            } catch (_: Exception) {
                false
            }
            if (!cascadeOk) {
                reporter.report(2, 2, null)
                return JobResult.RetryWait(CODE_RETENTION_CASCADE_FAILED)
            }
        reporter.report(2, 2, null)
            return JobResult.Success
        }
    }
}
