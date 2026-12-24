package com.zhuli.assistant.memory

import com.zhuli.assistant.core.ai.EmbeddingClient
import com.zhuli.assistant.core.ai.EmbeddingRequest
import com.zhuli.assistant.core.ai.CostEstimator
import com.zhuli.assistant.core.ai.ProviderConfig
import com.zhuli.assistant.core.ai.ProviderErrorKind
import com.zhuli.assistant.core.ai.ProviderException
import com.zhuli.assistant.core.ai.TokenEstimator
import com.zhuli.assistant.core.ai.embeddingSpaceKey
import com.zhuli.assistant.core.data.repository.DiagnosticRepository
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ProviderRepository
import com.zhuli.assistant.core.data.repository.UsageRepository
import com.zhuli.assistant.core.memory.MemoryFact
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticTokens
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import com.zhuli.assistant.core.privacy.egress.EgressConsent
import com.zhuli.assistant.core.privacy.egress.EgressPurpose
import com.zhuli.assistant.core.privacy.egress.EgressRequestOptions
import java.util.UUID

/**
 * A5 Embedding 索引服务（app 层编排）。
 *
 * - 只向量化 ACTIVE 事实的脱敏摘要文本（主体|谓词|值）；记忆值已通过 core:memory
 *   校验排除秘密值；
 * - 向量空间 = providerId|modelId|v1|dimension，跨空间禁止混合计算；
 * - 只重建当前空间缺失/维度不匹配的事实；embedding 失败不删记忆/旧向量；
 * - 每次请求经 EgressGateway（EMBEDDING 用途、D2、显式授权），用量本地记账。
 *
 * 注意：A1 的 Provider 配置只有一个聊天 modelId；embeddingModelId 由调用方传入
 * （默认取 active 配置的 modelId 占位）。真实部署需在设置中提供独立 embedding 模型。
 */
class EmbeddingIndexService(
    private val embeddingClient: EmbeddingClient,
    private val memoryRepository: MemoryRepository,
    private val providerRepository: ProviderRepository,
    private val usage: UsageRepository,
    private val diagnostics: DiagnosticRepository,
    private val apiAccessPolicy: MemoryApiAccessPolicy? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 重建结果：固定 code + 计数，不含正文。 */
    data class IndexOutcome(
        val code: String,
        val indexedCount: Int = 0,
        val skippedCount: Int = 0,
        val dimension: Int = 0,
        val space: String? = null,
        val errorCode: String? = null,
    )

    /**
     * 重建索引。
     * @param embeddingModelId embedding 模型 ID；null 时使用 active Provider 的 modelId。
     */
    suspend fun rebuildIndex(limit: Int = 200, embeddingModelId: String? = null): IndexOutcome {
        val config = providerRepository.active()
            ?: run {
                diagnostics.record(
                    severity = DiagnosticSeverity.WARN,
                    category = DiagnosticTokens.Category.AI,
                    code = CODES.PROVIDER_MISSING,
                    attributes = mapOf("action" to "EMBEDDING"),
                )
                return IndexOutcome(CODE_PROVIDER_NOT_CONFIGURED)
            }
        val apiKey = when (val key = providerRepository.apiKey(config.id)) {
            is SecretStoreOutcome.Ok -> key.value
            is SecretStoreOutcome.Failed -> null
        }
        if (apiKey.isNullOrBlank()) {
            diagnostics.record(
                severity = DiagnosticSeverity.WARN,
                category = DiagnosticTokens.Category.AI,
                code = CODES.API_KEY_MISSING,
                attributes = mapOf("provider" to config.id),
            )
            return IndexOutcome(CODE_API_KEY_MISSING)
        }

        val rawFacts = memoryRepository.getFacts(includeInactive = false, limit = limit.coerceIn(1, 1000))
        val facts = if (apiAccessPolicy == null) rawFacts else rawFacts.filter { apiAccessPolicy.isMemoryAllowed(it.id) }
        if (facts.isEmpty()) {
            return IndexOutcome(CODE_NO_FACTS, skippedCount = rawFacts.size)
        }

        val modelId = embeddingModelId?.takeIf { it.isNotBlank() } ?: config.modelId
        var space: String? = null
        var dimension = 0
        var indexed = 0

        val pending = facts.toMutableList()
        var skipped = 0
        try {
            while (pending.isNotEmpty()) {
                val chunk = pending.take(MAX_BATCH)
                val inputs = chunk.map { factText(it) }
                val request = EmbeddingRequest(
                    requestId = UUID.randomUUID().toString(),
                    providerId = config.id,
                    modelId = modelId,
                    baseUrl = config.baseUrl,
                    inputs = inputs,
                    timeoutMillis = 90_000,
                    egress = EgressRequestOptions(
                        purpose = EgressPurpose.EMBEDDING,
                        consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.EMBEDDING)),
                        dataClass = DataClass.D2_SENSITIVE_PERSONAL,
                    ),
                )
                val response = embeddingClient.embed(request, apiKey)
                if (dimension == 0) {
                    dimension = response.vectors.firstOrNull()?.size ?: 0
                    if (dimension == 0) return IndexOutcome(CODE_EMBEDDING_FAILED, errorCode = ProviderErrorKind.INVALID_RESPONSE.name)
                    space = embeddingSpaceKey(config.id, modelId, null, dimension)
                    // 首次确定空间后，跳过已在该空间有向量的旧事实
                    val alreadyIndexed = facts.filter { memoryRepository.getEmbeddingsFor(it.id).any { embedding -> embedding.space == space } }
                    skipped = alreadyIndexed.size
                    pending.removeAll(alreadyIndexed)
                    if (pending.isEmpty()) {
                        recordUsage(request, config, response.usage?.promptTokens ?: TokenEstimator.estimate(inputs.joinToString(" ")), success = true, errorCode = null)
                        break
                    }
                    // 首轮探测批的向量同样写入（探测批本身就是要索引的事实）
                    indexed += writeVectors(chunk.zip(response.vectors), space!!)
                    recordUsage(request, config, response.usage?.promptTokens ?: TokenEstimator.estimate(inputs.joinToString(" ")), success = true, errorCode = null)
                    continue
                }
                indexed += writeVectors(chunk.zip(response.vectors), space!!)
                recordUsage(request, config, response.usage?.promptTokens ?: TokenEstimator.estimate(inputs.joinToString(" ")), success = true, errorCode = null)
            }
        } catch (e: ProviderException) {
            recordUsageOnFailure(config, modelId, e.kind)
            diagnostics.record(
                severity = DiagnosticSeverity.WARN,
                category = DiagnosticTokens.Category.AI,
                code = CODES.REBUILD_FAILED,
                attributes = mapOf("provider" to config.id, "error" to e.kind.name),
            )
            return IndexOutcome(CODE_EMBEDDING_FAILED, indexedCount = indexed, errorCode = e.kind.name)
        } catch (_: Exception) {
            diagnostics.record(
                severity = DiagnosticSeverity.WARN,
                category = DiagnosticTokens.Category.AI,
                code = CODES.REBUILD_FAILED,
                attributes = mapOf("provider" to config.id, "error" to ProviderErrorKind.INVALID_RESPONSE.name),
            )
            return IndexOutcome(
                CODE_EMBEDDING_FAILED,
                indexedCount = indexed,
                errorCode = ProviderErrorKind.INVALID_RESPONSE.name,
            )
        }

        diagnostics.record(
            severity = DiagnosticSeverity.INFO,
            category = DiagnosticTokens.Category.AI,
            code = CODES.REBUILD_DONE,
            attributes = mapOf(
                "indexed" to indexed.toString(),
                "skipped" to skipped.toString(),
                "dimension" to dimension.toString(),
            ),
        )
        return IndexOutcome(
            code = CODE_OK,
            indexedCount = indexed,
            skippedCount = skipped,
            dimension = dimension,
            space = space,
        )
    }

    /** 事实 → 待向量化文本（已脱敏的字段拼接；秘密值不会出现在这里）。 */
    private fun factText(fact: MemoryFact): String =
        listOf(fact.subjectName?.takeIf { it.isNotBlank() }, fact.predicate, fact.value, fact.qualifier)
            .filter { !it.isNullOrBlank() }
            .joinToString("：")

    /** 把一批向量写入指定空间；返回成功写入条数。 */
    private suspend fun writeVectors(pairs: List<Pair<MemoryFact, FloatArray>>, spaceKey: String): Int {
        var count = 0
        for ((fact, vector) in pairs) {
            if (vector.isEmpty()) continue
            memoryRepository.putEmbedding(fact.id, spaceKey, vector)
            count++
        }
        return count
    }

    private suspend fun recordUsage(
        request: EmbeddingRequest,
        config: ProviderConfig,
        inputTokens: Long,
        success: Boolean,
        errorCode: String?,
    ) {
        val cost = CostEstimator.estimate(
            inputTokens = inputTokens,
            outputTokens = 0L,
            inputPriceMicrosPerMillionTokens = config.inputPriceMicrosPerMillionTokens,
            outputPriceMicrosPerMillionTokens = 0L,
        )
        usage.record(
            requestId = request.requestId,
            providerId = config.id,
            modelId = request.modelId,
            purpose = PURPOSE_EMBEDDING,
            inputTokens = inputTokens,
            outputTokens = 0L,
            totalTokens = inputTokens,
            estimatedCostMicros = cost,
            usageEstimated = true,
            success = success,
            retryCount = 0,
            latencyMs = 0,
            errorCode = errorCode,
            requestedAt = clock(),
        )
    }

    private suspend fun recordUsageOnFailure(config: ProviderConfig, modelId: String, kind: ProviderErrorKind) {
        usage.record(
            requestId = UUID.randomUUID().toString(),
            providerId = config.id,
            modelId = modelId,
            purpose = PURPOSE_EMBEDDING,
            inputTokens = 0L,
            outputTokens = 0L,
            totalTokens = 0L,
            estimatedCostMicros = 0L,
            usageEstimated = true,
            success = false,
            retryCount = 0,
            latencyMs = 0,
            errorCode = kind.name,
            requestedAt = clock(),
        )
    }

    companion object {
        const val CODE_OK: String = "OK"
        const val CODE_NO_FACTS: String = "NO_FACTS"
        const val CODE_PROVIDER_NOT_CONFIGURED: String = "PROVIDER_NOT_CONFIGURED"
        const val CODE_API_KEY_MISSING: String = "API_KEY_MISSING"
        const val CODE_EMBEDDING_FAILED: String = "EMBEDDING_FAILED"
        const val PURPOSE_EMBEDDING: String = "EMBEDDING"
        const val MAX_BATCH: Int = 64

        private object CODES {
            const val REBUILD_DONE = "MEMORY_EMBEDDING_REBUILT"
            const val REBUILD_FAILED = "MEMORY_EMBEDDING_FAILED"
            const val PROVIDER_MISSING = "MEMORY_EMBEDDING_PROVIDER_MISSING"
            const val API_KEY_MISSING = "MEMORY_EMBEDDING_API_KEY_MISSING"
        }
    }
}
