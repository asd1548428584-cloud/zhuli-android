package com.zhuli.assistant.background

import com.zhuli.assistant.core.ai.OpenAiCompatibleEmbeddingClient
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import com.zhuli.assistant.core.privacy.egress.EgressGateway
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.memory.EmbeddingIndexService
import com.zhuli.assistant.memory.MemoryApiAccessPolicy
import com.zhuli.assistant.memory.MemoryExtractionService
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
            val outcome = service.extractFromSource(sourceId, autoSave = false)
            reporter.report(1, 1, sourceId)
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

    const val EMBEDDING_MODEL_ID: String = "embedding.model_id"
}
