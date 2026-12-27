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
import com.zhuli.assistant.learning.BriefService
import com.zhuli.assistant.learning.BriefHistoryEntry
import com.zhuli.assistant.learning.BriefHistoryStore
import com.zhuli.assistant.learning.BriefHistoryCrypto
import com.zhuli.assistant.learning.BriefSource
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.memory.EmbeddingIndexService
import com.zhuli.assistant.memory.MemoryApiAccessPolicy
import com.zhuli.assistant.memory.MemoryExtractionService
import com.zhuli.assistant.proactive.AndroidProactiveNotifier
import com.zhuli.assistant.proactive.ProactiveScanService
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
            val isChatSource = handle.sources.get(sourceId)?.sourceType?.equals("CHAT", ignoreCase = true) == true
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
            // 本地模板生成（不调用模型、不编造数字）；AI 润色在用户手动触发路径。
            // 生成/落盘/完成三段分离交给 [runBriefJob]：只有 append 真正成功才返回 Success。
            return runBriefJob(
                weekly = weekly,
                compose = { service.composeLocal(kind, service.collect(kind, handle)) },
                appendHistory = defaultBriefHistoryAppend(container),
                reporter = reporter,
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
                ProactiveScanService().scan(handle, AndroidProactiveNotifier(container.appContext()))
                reporter.report(1, 1, null)
                BackgroundRuntime.JobResult.Success
            } catch (_: Exception) {
                BackgroundRuntime.JobResult.Fail("PROACTIVE_SCAN_FAILED")
            }
        }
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
    ): BackgroundRuntime.JobResult {
        reporter.report(0, 1, null)

        // 阶段 1：生成本地文本；失败返回固定码，不进入落盘阶段。
        val text = runCatching { compose() }.getOrNull()
            ?: return BackgroundRuntime.JobResult.RetryWait(BRIEF_GENERATE_FAILED)

        // 阶段 2：加密历史落盘（append/加密/写盘任何异常都视为失败，不吞掉）。
        val entry = BriefHistoryEntry(
            kind = if (weekly) "WEEKLY" else "DAILY",
            text = text,
            source = BriefSource.LOCAL_FALLBACK.name,
            label = "定时生成（本地模板）",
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
