package com.zhuli.assistant.background

import com.zhuli.assistant.core.ai.EmbeddingSpaceSelection
import com.zhuli.assistant.core.ai.OpenAiCompatibleEmbeddingClient
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ParcelRepository
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import com.zhuli.assistant.core.privacy.egress.EgressGateway
import com.zhuli.assistant.core.brief.BriefKind
import com.zhuli.assistant.learning.BriefAiService
import com.zhuli.assistant.learning.BriefService
import com.zhuli.assistant.learning.BriefSource
import com.zhuli.assistant.learning.BriefHistoryEntry
import com.zhuli.assistant.learning.BriefHistoryStore
import com.zhuli.assistant.learning.BriefHistoryCrypto
import com.zhuli.assistant.backup.BackupExportResult
import com.zhuli.assistant.backup.BackupService
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.memory.EmbeddingIndexService
import com.zhuli.assistant.memory.LocalPreferenceFilter
import com.zhuli.assistant.memory.MemoryApiAccessPolicy
import com.zhuli.assistant.memory.MemoryExtractionService
import com.zhuli.assistant.proactive.AndroidProactiveNotifier
import com.zhuli.assistant.proactive.ProactiveScanService
import com.zhuli.assistant.proactive.ProactiveSuggestionPolicy
import com.zhuli.assistant.platform.capture.CalendarReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 把后台队列中的 A4/A5 任务接到 app 层服务：
 * - BATCH_ANALYZE: payloadJson = sourceId（由 CaptureSink 入队，dedupeKey=extract:<sourceId>）
 * - EMBEDDING_REBUILD: 使用 `embedding.model_id` 设置（空则退回 active provider.modelId）
 *
 * 业务数据/密钥不进入 payloadJson；handler 没配置 Provider/Key/预算时返回 Paused，不消耗重试。
 */
object AppJobHandlers {
    private val auditScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun install(container: AppContainer) {
        BackgroundRuntime.Handlers.register(JobType.BATCH_ANALYZE, ExtractHandler(container))
        BackgroundRuntime.Handlers.register(JobType.EMBEDDING_REBUILD, EmbeddingHandler(container))
        BackgroundRuntime.Handlers.register(JobType.MEMORY_MAINTENANCE, MemoryMaintenanceHandler(container))
        BackgroundRuntime.Handlers.register(JobType.DAILY_BRIEF, BriefHandler(container, weekly = false))
        BackgroundRuntime.Handlers.register(JobType.WEEKLY_REPORT, BriefHandler(container, weekly = true))
        BackgroundRuntime.Handlers.register(JobType.PROACTIVE_SCAN, ProactiveScanHandler(container))
        BackgroundRuntime.Handlers.register(JobType.BACKUP, BackupHandler(container))
    }

    private fun memoryRepository(handle: AppContainer.Bootstrapped) = MemoryRepository(
        candidateDao = handle.database.memoryCandidateDao(),
        factDao = handle.database.memoryFactDao(),
        evidenceDao = handle.database.memoryEvidenceDao(),
        relationDao = handle.database.memoryRelationDao(),
        entityDao = handle.database.memoryEntityDao(),
        revisionDao = handle.database.memoryRevisionDao(),
        embeddingDao = handle.database.memoryEmbeddingDao(),
    )

    private class ExtractHandler(private val container: AppContainer) : BackgroundRuntime.JobHandler {
        override suspend fun handle(
            job: com.zhuli.assistant.core.data.db.BackgroundJobEntity,
            context: BackgroundRuntime.JobContext,
            reporter: BackgroundRuntime.JobProgressReporter,
        ): BackgroundRuntime.JobResult {
            val sourceId = job.payloadJson?.takeIf { it.isNotBlank() }
                ?: return BackgroundRuntime.JobResult.Fail("MISSING_SOURCE_ID")
            val handle = (container.bootstrap() as? AppContainer.BootOutcome.Ready)?.handle
                ?: return BackgroundRuntime.JobResult.RetryWait("BOOTSTRAP_NOT_READY")
            // P4-C3：本地低风险预筛。仅对 CHAT 来源生效：寒暄/致谢/纯标点/过短无数字的文本直接跳过抽取，
            // 不调用模型、不消耗预算；非 CHAT 来源（外部采集）不做本地跳过。
            val isChatSource = handle.sources.get(sourceId)?.sourceType?.equals("CHAT", ignoreCase = true) == true
            if (isChatSource) {
                val chatText = handle.sources.get(sourceId)?.contentText.orEmpty()
                val skipReason = LocalPreferenceFilter.skipReason(chatText)
                if (skipReason != null) {
                    runCatching {
                        handle.diagnostics.record(
                            DiagnosticSeverity.INFO,
                            "MEMORY_EXTRACT",
                            "EXTRACT_SKIPPED_LOCAL",
                            mapOf("reason" to skipReason),
                        )
                    }
                    reporter.report(1, 1, sourceId)
                    return BackgroundRuntime.JobResult.Success
                }
            }
            val service = MemoryExtractionService(
                chatClient = container.chatClient,
                memoryRepository = memoryRepository(handle),
                sourceRepository = handle.sources,
                providerRepository = handle.providers,
                diagnostics = handle.diagnostics,
                usage = handle.usage,
                settings = handle.settings,
                dataSourceConfig = handle.dataSourceConfig,
            )
            reporter.report(0, 1, sourceId)
            // A08：仅对“对话来源(CHAT)”走保守自动保存（用户本人明确陈述的低风险事实）；
            // 外部采集来源仍只生成候选，需人工确认。
            val outcome = service.extractFromSource(sourceId, autoSave = isChatSource)
            reporter.report(1, 1, sourceId)
            // A38：追加快递运单采集（从该来源文本解析并 upsert），失败不影响既有抽取结果。
            try {
                val sourceText = handle.sources.get(sourceId)?.contentText
                if (!sourceText.isNullOrBlank()) {
                    ParcelRepository(handle.database.parcelDao()).upsertFromText(sourceId, sourceText)
                }
            } catch (_: Exception) {
                // 快递解析失败不影响记忆抽取结果。
            }
            return when (outcome.code) {
                MemoryExtractionService.CODE_OK -> BackgroundRuntime.JobResult.Success
                MemoryExtractionService.CODE_PROVIDER_NOT_CONFIGURED,
                MemoryExtractionService.CODE_API_KEY_MISSING,
                MemoryExtractionService.CODE_DAILY_LIMIT_REACHED,
                MemoryExtractionService.CODE_MONTHLY_LIMIT_REACHED,
                MemoryExtractionService.CODE_PER_TASK_LIMIT_REACHED,
                MemoryExtractionService.CODE_API_PROCESSING_NOT_ALLOWED,
                -> BackgroundRuntime.JobResult.Paused(outcome.code)

                MemoryExtractionService.CODE_SOURCE_NOT_FOUND,
                MemoryExtractionService.CODE_PRIVACY_BLOCKED,
                -> BackgroundRuntime.JobResult.Fail(outcome.code)

                else -> BackgroundRuntime.JobResult.RetryWait(outcome.code)
            }
        }
    }

    private class EmbeddingHandler(private val container: AppContainer) : BackgroundRuntime.JobHandler {
        override suspend fun handle(
            job: com.zhuli.assistant.core.data.db.BackgroundJobEntity,
            context: BackgroundRuntime.JobContext,
            reporter: BackgroundRuntime.JobProgressReporter,
        ): BackgroundRuntime.JobResult {
            val handle = (container.bootstrap() as? AppContainer.BootOutcome.Ready)?.handle
                ?: return BackgroundRuntime.JobResult.RetryWait("BOOTSTRAP_NOT_READY")
            val client = OpenAiCompatibleEmbeddingClient(
                gateway = EgressGateway(),
                auditHandler = { summary ->
                    auditScope.launch { handle.outboundAudit.recordSummary(summary) }
                },
            )
            val service = EmbeddingIndexService(
                embeddingClient = client,
                memoryRepository = memoryRepository(handle),
                providerRepository = handle.providers,
                usage = handle.usage,
                diagnostics = handle.diagnostics,
                apiAccessPolicy = MemoryApiAccessPolicy(
                    memoryRepository = memoryRepository(handle),
                    sourceRepository = handle.sources,
                    dataSourceConfig = handle.dataSourceConfig,
                ),
            )
            val embeddingModel = handle.settings.read(EMBEDDING_MODEL_ID)?.trim()?.takeIf { it.isNotEmpty() }
            reporter.report(0, 1, null)
            val outcome = service.rebuildIndex(limit = 64, embeddingModelId = embeddingModel)
            reporter.report(1, 1, null)
            return when (outcome.code) {
                EmbeddingIndexService.CODE_OK, EmbeddingIndexService.CODE_NO_FACTS -> BackgroundRuntime.JobResult.Success
                EmbeddingIndexService.CODE_PROVIDER_NOT_CONFIGURED,
                EmbeddingIndexService.CODE_API_KEY_MISSING,
                -> BackgroundRuntime.JobResult.Paused(outcome.code)

                else -> BackgroundRuntime.JobResult.RetryWait(outcome.code)
            }
        }
    }

    /**
     * P4：记忆维护。清理非 ACTIVE / 已不存在事实的残留向量；当能按当前 active Provider + embedding 模型
     * 确定性选出当前空间时，再清理 ACTIVE 事实在其他空间的旧模型向量。不删除墓碑、证据、修订或当前空间
     * ACTIVE 向量；不调用 Provider/Key、不消耗模型预算、不需要网络。由周期 Worker 每日幂等入队。
     */
    private class MemoryMaintenanceHandler(private val container: AppContainer) : BackgroundRuntime.JobHandler {
        override suspend fun handle(
            job: com.zhuli.assistant.core.data.db.BackgroundJobEntity,
            context: BackgroundRuntime.JobContext,
            reporter: BackgroundRuntime.JobProgressReporter,
        ): BackgroundRuntime.JobResult {
            val handle = (container.bootstrap() as? AppContainer.BootOutcome.Ready)?.handle
                ?: return BackgroundRuntime.JobResult.RetryWait("BOOTSTRAP_NOT_READY")
            val repo = memoryRepository(handle)
            reporter.report(0, 4, null)
            val before = try {
                repo.staleEmbeddingCount()
            } catch (_: Exception) {
                return BackgroundRuntime.JobResult.RetryWait("MEMORY_MAINTENANCE_FAILED")
            }
            reporter.report(1, 4, null)
            val removed = try {
                repo.purgeStaleEmbeddings()
            } catch (_: Exception) {
                return BackgroundRuntime.JobResult.RetryWait("MEMORY_MAINTENANCE_FAILED")
            }
            reporter.report(2, 4, null)
            var removedOldSpaces = 0
            val currentConfig = handle.providers.active()
            if (currentConfig != null) {
                val embeddingModel = handle.settings.read(EMBEDDING_MODEL_ID)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: currentConfig.modelId
                val counts = try {
                    repo.activeVectorCountBySpace()
                } catch (_: Exception) {
                    return BackgroundRuntime.JobResult.RetryWait("MEMORY_MAINTENANCE_FAILED")
                }
                val keepSpace = EmbeddingSpaceSelection.select(counts, currentConfig.id, embeddingModel)
                if (keepSpace != null) {
                    removedOldSpaces = try {
                        repo.purgeActiveEmbeddingsOutsideSpace(keepSpace)
                    } catch (_: Exception) {
                        return BackgroundRuntime.JobResult.RetryWait("MEMORY_MAINTENANCE_FAILED")
                    }
                }
            }
            reporter.report(3, 4, null)
            runCatching {
                handle.diagnostics.record(
                    DiagnosticSeverity.INFO,
                    "MEMORY_MAINTENANCE",
                    "MEMORY_MAINTENANCE_COMPLETED",
                    mapOf(
                        "stale" to before.toString(),
                        "removed" to removed.toString(),
                        "removedOldSpaces" to removedOldSpaces.toString(),
                    ),
                )
            }
            reporter.report(4, 4, null)
            return BackgroundRuntime.JobResult.Success
        }
    }

    private class BriefHandler(
        private val container: AppContainer,
        private val weekly: Boolean,
    ) : BackgroundRuntime.JobHandler {
        override suspend fun handle(
            job: com.zhuli.assistant.core.data.db.BackgroundJobEntity,
            context: BackgroundRuntime.JobContext,
            reporter: BackgroundRuntime.JobProgressReporter,
        ): BackgroundRuntime.JobResult {
            val handle = (container.bootstrap() as? AppContainer.BootOutcome.Ready)?.handle
                ?: return BackgroundRuntime.JobResult.RetryWait("BOOTSTRAP_NOT_READY")
            val service = BriefService()
            val kind = if (weekly) BriefKind.WEEKLY else BriefKind.DAILY
            // P6-C3：分层生成 —— 有 Provider/Key 且预算允许时用 AI 总结；无 Provider/无 Key/预算/隐私阻断时
            // BriefAiService 自身回退本地模板并标注原因；这里再兜底一次本地模板，保证任务不因模型失败而失败。
            val aiService = BriefAiService(
                chatClient = container.chatClient,
                providerRepository = handle.providers,
                usage = handle.usage,
                settings = handle.settings,
                diagnostics = handle.diagnostics,
                briefService = service,
                memoryApiAccess = MemoryApiAccessPolicy(
                    memoryRepository = memoryRepository(handle),
                    sourceRepository = handle.sources,
                    dataSourceConfig = handle.dataSourceConfig,
                ),
            )
            val generated = runCatching { aiService.generate(kind, handle) }.getOrNull()
            val text = generated?.text ?: service.composeLocal(kind, service.collect(kind, handle))
            val source = generated?.source ?: BriefSource.LOCAL_FALLBACK
            val label = generated?.label ?: "定时生成（本地模板）"
            // 生成/落盘/完成三段分离交给 [runBriefJob]：只有 append 真正成功才返回 Success。
            return runBriefJob(
                weekly = weekly,
                compose = { text },
                appendHistory = defaultBriefHistoryAppend(container),
                reporter = reporter,
                source = source,
                label = label,
            )
        }
    }

    /**
     * P6：主动扫描 handler。只做本地提醒/诊断读写与通知；没有网络调用。
     * 通知权限未授予/系统拒绝展示时不算任务失败（避免无效重试），由下一轮扫描再试。
     */
    private class ProactiveScanHandler(private val container: AppContainer) : BackgroundRuntime.JobHandler {
        override suspend fun handle(
            job: com.zhuli.assistant.core.data.db.BackgroundJobEntity,
            context: BackgroundRuntime.JobContext,
            reporter: BackgroundRuntime.JobProgressReporter,
        ): BackgroundRuntime.JobResult {
            val handle = (container.bootstrap() as? AppContainer.BootOutcome.Ready)?.handle
                ?: return BackgroundRuntime.JobResult.RetryWait("BOOTSTRAP_NOT_READY")
            reporter.report(0, 1, null)
            return try {
                ProactiveScanService(
                    calendarEventsProvider = {
                        CalendarReader(container.appContext())
                            .readUpcoming(daysAhead = 1, limit = 50)
                            .map { event ->
                                ProactiveSuggestionPolicy.CalendarWindowEvent(
                                    id = event.id,
                                    title = event.title?.takeIf { it.isNotBlank() } ?: "（无标题）",
                                    startMillis = event.startMillis,
                                    endMillis = event.endMillis,
                                )
                            }
                    },
                ).scan(handle, AndroidProactiveNotifier(container.appContext()))
                reporter.report(1, 1, null)
                BackgroundRuntime.JobResult.Success
            } catch (_: Exception) {
                BackgroundRuntime.JobResult.Fail("PROACTIVE_SCAN_FAILED")
            }
        }
    }

    /**
     * P9：本地定时恢复点（[JobType.BACKUP]）。
     *
     * 使用设备内随机口令（存入 SecretStore 的 `backup.local.passphrase`，32 字节随机）
     * 加密一份当前数据库逻辑快照，写 `filesDir/backups/local_zhuli_<时间戳>.zlb`，清单记为 LOCAL_RECOVERY。
     * 只用于同设备内恢复/排障，不能让用户在其他设备解密（用户跨设备迁移仍走「备份导出」自己设口令）。
     * 只保留最近 [MAX_LOCAL_RECOVERY_POINTS] 份，旧的本地恢复点删除；不调用网络、不消耗模型预算。
     * 口令不可用/导出失败一律返回固定码（Paused / RetryWait），绝不假成功。
     */
    private class BackupHandler(private val container: AppContainer) : BackgroundRuntime.JobHandler {
        override suspend fun handle(
            job: com.zhuli.assistant.core.data.db.BackgroundJobEntity,
            context: BackgroundRuntime.JobContext,
            reporter: BackgroundRuntime.JobProgressReporter,
        ): BackgroundRuntime.JobResult {
            val handle = (container.bootstrap() as? AppContainer.BootOutcome.Ready)?.handle
                ?: return BackgroundRuntime.JobResult.RetryWait("BOOTSTRAP_NOT_READY")
            reporter.report(0, 3, null)
            val passphrase = runCatching { loadOrCreateBackupPassphrase(container) }.getOrNull()
                ?: return BackgroundRuntime.JobResult.Paused(CODE_BACKUP_KEY_UNAVAILABLE)
            reporter.report(1, 3, null)
            val outcome = runCatching {
                BackupService(container.appContext()).exportLocalRecovery(handle, passphrase)
            }.getOrNull()
            reporter.report(2, 3, null)
            return when (outcome) {
                is BackupExportResult.Success -> {
                    runCatching { pruneLocalRecoveryPoints(container, keep = MAX_LOCAL_RECOVERY_POINTS) }
                    runCatching {
                        handle.diagnostics.record(
                            DiagnosticSeverity.INFO,
                            CODE_BACKUP_CATEGORY,
                            CODE_BACKUP_COMPLETED,
                            mapOf("bytes" to outcome.sizeBytes.toString()),
                        )
                    }
                    reporter.report(3, 3, null)
                    BackgroundRuntime.JobResult.Success
                }

                is BackupExportResult.Failed -> BackgroundRuntime.JobResult.RetryWait(outcome.code)
                null -> BackgroundRuntime.JobResult.RetryWait(CODE_BACKUP_EXPORT_FAILED)
            }
        }
    }

    const val CODE_BACKUP_CATEGORY: String = "BACKUP"
    const val CODE_BACKUP_KEY_UNAVAILABLE: String = "BACKUP_KEY_UNAVAILABLE"
    const val CODE_BACKUP_EXPORT_FAILED: String = "BACKUP_LOCAL_EXPORT_FAILED"
    const val CODE_BACKUP_COMPLETED: String = "BACKUP_LOCAL_COMPLETED"

    /** 本地自动恢复点最多保留的份数（更早的每日恢复点自动清理）。 */
    const val MAX_LOCAL_RECOVERY_POINTS: Int = 3

    private const val BACKUP_PASSPHRASE_ALIAS: String = "backup.local.passphrase"
    private const val LOCAL_RECOVERY_PREFIX: String = "local_zhuli_"

    /**
     * 读取或创建设备本地备份口令（32 字节随机，Base64 URL 无换行）。
     * SecretStore 读失败/写失败都返回 null，调用方按「密钥不可用」暂停，不生成弱口令。
     */
    internal fun loadOrCreateBackupPassphrase(container: AppContainer): CharArray? {
        when (val existing = container.secretStore.get(BACKUP_PASSPHRASE_ALIAS)) {
            is SecretStoreOutcome.Ok -> existing.value?.takeIf { it.isNotBlank() }?.let { return it.toCharArray() }
            is SecretStoreOutcome.Failed -> return null
        }
        val bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val value = android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE,
        )
        return when (container.secretStore.put(BACKUP_PASSPHRASE_ALIAS, value)) {
            is SecretStoreOutcome.Ok -> value.toCharArray()
            is SecretStoreOutcome.Failed -> null
        }
    }

    /** 只保留最近 [keep] 份本地自动恢复点（按文件名时间戳倒序）；绝不碰用户导出文件。 */
    internal fun pruneLocalRecoveryPoints(container: AppContainer, keep: Int): Int {
        val dir = java.io.File(container.appContext().filesDir, "backups")
        val files = dir.listFiles { file ->
            file.isFile && file.name.startsWith(LOCAL_RECOVERY_PREFIX) && file.name.endsWith(".zlb")
        } ?: return 0
        val sorted = files.sortedByDescending { it.name }
        var removed = 0
        sorted.drop(keep.coerceAtLeast(0)).forEach { stale ->
            if (stale.delete()) removed++
        }
        return removed
    }

    const val EMBEDDING_MODEL_ID: String = "embedding.model_id"

    /** 定时简报固定错误码：本地生成失败（不含正文/路径/异常 message）。 */
    const val BRIEF_GENERATE_FAILED: String = "BRIEF_GENERATE_FAILED"

    /** 定时简报固定错误码：加密历史落盘失败（append/加密/写盘任何异常都映射到这里，不得假成功）。 */
    const val BRIEF_HISTORY_WRITE_FAILED: String = "BRIEF_HISTORY_WRITE_FAILED"

    /**
     * 生产默认落盘：filesDir()/brief-history.json + BriefHistoryCrypto 设备密钥（AES-GCM）。
     * 生产路径与密钥逻辑不因注入而改变；单测可传入自己的 append 函数覆盖。
     */
    internal fun defaultBriefHistoryAppend(
        container: AppContainer,
    ): suspend (BriefHistoryEntry) -> Unit = { entry ->
        BriefHistoryStore(
            java.io.File(container.filesDir(), "brief-history.json"),
            BriefHistoryCrypto.loadOrCreateKey(container.secretStore),
        ).append(entry)
    }

    /**
     * 定时简报 job 执行体（三段分离，便于 JVM 单测注入）：
     * 1) 生成：本地模板文本（不调用模型、不编造数字）；
     * 2) 加密历史落盘：只有 append 真正成功才允许 Success；
     * 3) 完成：写终态（Success / 固定错误码）。
     *
     * 生成或落盘任何异常都映射为固定错误码，绝不吞掉后假成功；
     * 错误码不含正文、路径或异常 message，可安全诊断。
     */
    internal suspend fun runBriefJob(
        weekly: Boolean,
        compose: suspend () -> String,
        appendHistory: suspend (BriefHistoryEntry) -> Unit,
        reporter: BackgroundRuntime.JobProgressReporter,
        source: BriefSource = BriefSource.LOCAL_FALLBACK,
        label: String = "定时生成（本地模板）",
    ): BackgroundRuntime.JobResult {
        reporter.report(0, 1, null)

        // 阶段 1：生成本地文本；失败返回固定码，不进入落盘阶段。
        val text = runCatching { compose() }.getOrNull()
            ?: return BackgroundRuntime.JobResult.RetryWait(BRIEF_GENERATE_FAILED)

        // 阶段 2：加密历史落盘（append/加密/写盘任何异常都视为失败，不吞掉）。
        val entry = BriefHistoryEntry(
            kind = if (weekly) "WEEKLY" else "DAILY",
            text = text,
            source = source.name,
            label = label,
            createdAt = System.currentTimeMillis(),
        )
        val appended = try {
            appendHistory(entry)
            true
        } catch (_: Exception) {
            false
        }

        reporter.report(1, 1, null)

        // 阶段 3：只有 append 真正成功才 Success；否则固定错误码（不带正文/路径/异常信息）。
        return if (appended) {
            BackgroundRuntime.JobResult.Success
        } else {
            BackgroundRuntime.JobResult.RetryWait(BRIEF_HISTORY_WRITE_FAILED)
        }
    }
}
