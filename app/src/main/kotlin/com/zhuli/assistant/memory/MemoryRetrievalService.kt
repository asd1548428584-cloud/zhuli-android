package com.zhuli.assistant.memory

import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.core.ai.EmbeddingClient
import com.zhuli.assistant.core.ai.EmbeddingRequest
import com.zhuli.assistant.core.ai.EmbeddingSpaceSelection
import com.zhuli.assistant.core.ai.cosineSimilarity
import com.zhuli.assistant.core.data.repository.DiagnosticRepository
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ProviderRepository
import com.zhuli.assistant.core.data.repository.SettingsRepository
import com.zhuli.assistant.core.memory.MemoryDeduplicator
import com.zhuli.assistant.core.memory.MemoryFact
import com.zhuli.assistant.core.memory.MemoryRanker
import com.zhuli.assistant.core.memory.MemoryGovernancePolicy
import com.zhuli.assistant.core.memory.MemoryStatus
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticTokens
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import com.zhuli.assistant.core.privacy.egress.EgressConsent
import com.zhuli.assistant.core.privacy.egress.EgressPurpose
import com.zhuli.assistant.core.privacy.egress.EgressRequestOptions
import java.util.UUID

/**
 * A5 混合检索服务（关键词 + 语义融合；embedding 不可用时降级为纯字面匹配）。
 *
 * - 只返回 ACTIVE 且未墓碑化的记忆；无相关性信号返回空，不编造；
 * - 查询文本同样经 EgressGateway（EMBEDDING 用途、D2、显式授权）；
 * - 语义失败只记诊断元数据，不向用户报错，关键词结果照常返回。
 */
class MemoryRetrievalService(
    private val memoryRepository: MemoryRepository,
    private val embeddingClient: EmbeddingClient?,
    private val providerRepository: ProviderRepository,
    private val diagnostics: DiagnosticRepository,
    private val settings: SettingsRepository? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 一条检索结果（不含正文整段；证据只带截断摘要）。 */
    data class RetrievedMemory(
        val memoryId: String,
        val subjectName: String?,
        val predicate: String,
        val value: String,
        val memoryType: String,
        val confidence: Double,
        val status: String,
        val score: Double,
        val matchedTerms: List<String>,
        val evidenceCount: Int,
        val evidenceExcerpts: List<String>,
    )

    suspend fun retrieve(query: String, limit: Int = 8): List<RetrievedMemory> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        val now = clock()
        val factsAll = memoryRepository.getFacts(includeInactive = true, limit = 500)
        val tombstonedKeys = MemoryTombstoneRule.tombstonedSlotKeys(factsAll)
        // P4-C4：ACTIVE 且已过期（validUntil <= now）的事实不参与检索/注入，但不改写其状态。
        val active = factsAll.filter {
            it.status == MemoryStatus.ACTIVE && !MemoryGovernancePolicy.isExpired(it, now)
        }

        val similarity: ((MemoryFact) -> Double?)? = semanticSimilarity(text, active)
        val ranked = MemoryRanker.rank(
            facts = active,
            query = MemoryRanker.Query(
                text = text,
                now = now,
                tombstonedSlotKeys = tombstonedKeys,
                similarityScore = similarity,
            ),
            includeCandidates = false,
        )
        return ranked.take(limit.coerceIn(1, 50)).map { scored ->
            val evidence = memoryRepository.evidenceFor(scored.fact.id)
            RetrievedMemory(
                memoryId = scored.fact.id,
                subjectName = scored.fact.subjectName,
                predicate = scored.fact.predicate,
                value = scored.fact.value,
                memoryType = scored.fact.memoryType.name,
                confidence = scored.fact.confidence,
                status = scored.fact.status.name,
                score = scored.score,
                matchedTerms = scored.matchedTerms,
                evidenceCount = evidence.size,
                evidenceExcerpts = MemoryRetrievalRules.evidenceExcerpts(evidence),
            )
        }
    }

    /**
     * 查询向量 + 当前空间 → 相似度函数；任何一步失败返回 null（降级关键词检索）。
     * 当前空间从已有事实的向量反推（memoryRepository 无空间列表接口）。
     */
    private suspend fun semanticSimilarity(queryText: String, active: List<MemoryFact>): ((MemoryFact) -> Double?)? {
        val client = embeddingClient ?: return null
        val config = providerRepository.active() ?: return null
        val apiKey = when (val key = providerRepository.apiKey(config.id)) {
            is SecretStoreOutcome.Ok -> key.value
            is SecretStoreOutcome.Failed -> null
        }
        if (apiKey.isNullOrBlank()) return null

        // P4：语义查询必须使用配置中的 embedding 模型（未配置则退回 active 聊天模型），
        // 且只在同一 provider+model 的空间中比较；不再取“首个带向量事实的任意空间”。
        val embeddingModelId = settings?.read(AiCapabilityProvider.EMBEDDING_MODEL_ID)
            ?.trim()?.takeIf { it.isNotEmpty() } ?: config.modelId
        val space = selectCurrentSpace(active, config.id, embeddingModelId) ?: return null
        val embeddings = memoryRepository.getEmbeddings(space)
        if (embeddings.isEmpty()) return null
        val byMemoryId = embeddings.associateBy { it.memoryId }

        return try {
            val response = client.embed(
                EmbeddingRequest(
                    requestId = UUID.randomUUID().toString(),
                    providerId = config.id,
                    modelId = embeddingModelId,
                    baseUrl = config.baseUrl,
                    inputs = listOf(queryText),
                    timeoutMillis = 60_000,
                    egress = EgressRequestOptions(
                        purpose = EgressPurpose.EMBEDDING,
                        consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.EMBEDDING)),
                        dataClass = DataClass.D2_SENSITIVE_PERSONAL,
                    ),
                ),
                apiKey,
            )
            val queryVector = response.vectors.firstOrNull() ?: run {
                diagnostics.record(
                    severity = DiagnosticSeverity.INFO,
                    category = DiagnosticTokens.Category.AI,
                    code = CODES.RETRIEVE_KEYWORD_ONLY,
                    attributes = mapOf("provider" to config.id),
                )
                return null
            }
            val similarity: (MemoryFact) -> Double? = { fact ->
                byMemoryId[fact.id]?.vector?.let { cosineSimilarity(queryVector, it) }?.toDouble()
            }
            similarity
        } catch (_: Exception) {
            diagnostics.record(
                severity = DiagnosticSeverity.INFO,
                category = DiagnosticTokens.Category.AI,
                code = CODES.RETRIEVE_KEYWORD_ONLY,
                attributes = mapOf("provider" to config.id),
            )
            null
        }
    }

    /**
     * P4：确定性选择当前模型的向量空间。
     *
     * 先按 space 统计“属于 ACTIVE 事实的向量数”，再用纯函数按 providerId/modelId 过滤，
     * 只从当前模型空间选择；旧模型/旧 provider 的向量不会混算（结果为空则降级关键词检索）。
     */
    private suspend fun selectCurrentSpace(active: List<MemoryFact>, providerId: String, modelId: String): String? {
        val activeIds = active.mapTo(HashSet()) { it.id }
        val support = LinkedHashMap<String, Int>()
        for (space in memoryRepository.embeddingSpaces()) {
            val count = memoryRepository.getEmbeddings(space).count { it.memoryId in activeIds }
            if (count > 0) support[space] = count
        }
        return EmbeddingSpaceSelection.select(support, providerId, modelId)
    }

    companion object {
        private object CODES {
            const val RETRIEVE_KEYWORD_ONLY = "MEMORY_RETRIEVE_KEYWORD_ONLY"
        }
    }
}

/** 检索纯规则（不依赖 Android/网络，便于 JVM 测试）。 */
object MemoryRetrievalRules {

    /** 证据摘录：只保留非空摘录并截断；不复制整段正文。 */
    fun evidenceExcerpts(
        evidence: List<com.zhuli.assistant.core.memory.MemoryEvidenceRef>,
        maxChars: Int = MemoryPromptBuilder.EXCERPT_MAX_CHARS,
    ): List<String> = evidence.mapNotNull { it.excerpt?.takeIf { s -> s.isNotBlank() } }
        .map { if (it.length > maxChars) it.take(maxChars) + "…" else it }
        .distinct()

    /** 事实槽位键（检索过滤用；与 core:memory 的槽位键一致）。 */
    fun slotKey(fact: MemoryFact): String = MemoryDeduplicator.slotKey(fact)
}
