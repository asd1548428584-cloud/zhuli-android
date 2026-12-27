package com.zhuli.assistant.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zhuli.assistant.core.ai.EmbeddingClient
import com.zhuli.assistant.core.ai.OpenAiCompatibleEmbeddingClient
import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.core.data.db.MemoryCandidateEntity
import com.zhuli.assistant.core.data.db.SourceRecordEntity
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.memory.MemoryAction
import com.zhuli.assistant.core.memory.MemoryCandidate
import com.zhuli.assistant.core.memory.MemoryCandidateValidator
import com.zhuli.assistant.core.memory.MemoryChangeKind
import com.zhuli.assistant.core.memory.MemoryConflictResolver
import com.zhuli.assistant.core.memory.MemoryDeletionImpact
import com.zhuli.assistant.core.memory.MemoryDeletionPolicy
import com.zhuli.assistant.core.memory.MemoryEvidenceRef
import com.zhuli.assistant.core.memory.MemoryEvidenceRole
import com.zhuli.assistant.core.memory.MemoryFact
import com.zhuli.assistant.core.memory.MemoryReducer
import com.zhuli.assistant.core.memory.MemoryRevisionPlanner
import com.zhuli.assistant.core.memory.MemoryScope
import com.zhuli.assistant.core.memory.MemoryStatus
import com.zhuli.assistant.core.memory.MemoryType
import com.zhuli.assistant.core.memory.SensitiveMemoryPolicy
import com.zhuli.assistant.core.memory.SourceTrust
import com.zhuli.assistant.core.memory.ValidationContext
import com.zhuli.assistant.core.memory.ValidationResult
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticTokens
import com.zhuli.assistant.core.privacy.egress.EgressGateway
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.memory.EmbeddingIndexService
import com.zhuli.assistant.memory.MemoryExtractionParser
import com.zhuli.assistant.memory.MemoryExtractionService
import com.zhuli.assistant.memory.MemoryMessages
import com.zhuli.assistant.memory.MemoryRetrievalService
import com.zhuli.assistant.memory.MemoryApiAccessPolicy
import com.zhuli.assistant.memory.MemoryTombstoneRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 事实卡片（UI 投影；不含密钥）。 */
data class MemoryFactUi(
    val id: String,
    val memoryType: String,
    val subjectName: String?,
    val predicate: String,
    val value: String,
    val qualifier: String?,
    val scope: String,
    val confidence: Double,
    val status: String,
    val basis: String,
    val evidenceCount: Int,
    val revisionCount: Int,
    val updatedAt: Long,
)

/** 彻底删除前的影响预览（只含计数，不包含证据原文）。 */
data class MemoryPurgePreviewUi(
    val factId: String,
    val evidenceCount: Int,
    val revisionCount: Int,
    val embeddingCount: Int,
)

/** 批量彻底清理前的影响预览（只含计数，不包含证据原文）；仅在确认后执行。 */
data class MemoryBatchPurgePreviewUi(
    val factIds: Set<String>,
    val evidenceCount: Int,
    val revisionCount: Int,
    val embeddingCount: Int,
)

/** 候选卡片（UI 投影）。 */
data class MemoryCandidateUi(
    val id: String,
    val action: String,
    val memoryType: String,
    val subjectName: String?,
    val predicate: String,
    val value: String,
    val confidence: Double,
    val status: String,
    val rejectReason: String?,
    val evidenceCount: Int,
)

/** 检索结果卡片（UI 投影）。 */
data class MemorySearchResultUi(
    val memoryId: String,
    val subjectName: String?,
    val predicate: String,
    val value: String,
    val memoryType: String,
    val confidence: Double,
    val status: String,
    val score: Double,
    val evidenceCount: Int,
    val evidenceExcerpts: List<String>,
)

data class MemoryUiState(
    val loading: Boolean = true,
    val unavailableReason: String? = null,
    val facts: List<MemoryFactUi> = emptyList(),
    val candidates: List<MemoryCandidateUi> = emptyList(),
    val sources: List<SourceRecordEntity> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<MemorySearchResultUi> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
    /** 非空时显示彻底删除确认对话框；确认前不执行任何不可逆删除。 */
    val pendingPurge: MemoryPurgePreviewUi? = null,
    /** 非空时显示批量彻底清理确认对话框；确认前不删除任何数据。 */
    val pendingBatchPurge: MemoryBatchPurgePreviewUi? = null,
    val providerConfigured: Boolean = false,
    val providerLabel: String = "",
    val embeddingSummary: String = "",
)

/**
 * 记忆管理 ViewModel（A4/A5）：驱动抽取、索引、检索与候选/事实管理。
 * 全部写操作本地完成；网络只发生在抽取/索引/语义检索，且经 EgressGateway。
 */
class MemoryViewModel(private val container: AppContainer) : ViewModel() {
    private val _uiState = MutableStateFlow(MemoryUiState())
    val uiState: StateFlow<MemoryUiState> = _uiState.asStateFlow()

    private var handle: AppContainer.Bootstrapped? = null
    private var memoryRepository: MemoryRepository? = null
    private var extractionService: MemoryExtractionService? = null
    private var embeddingService: EmbeddingIndexService? = null
    private var retrievalService: MemoryRetrievalService? = null
    private var embeddingClient: EmbeddingClient? = null

    init {
        viewModelScope.launch {
            when (val outcome = withContext(Dispatchers.IO) { container.bootstrap() }) {
                is AppContainer.BootOutcome.Blocked -> _uiState.update {
                    it.copy(loading = false, unavailableReason = outcome.code)
                }

                is AppContainer.BootOutcome.Ready -> {
                    val ready = outcome.handle
                    handle = ready
                    memoryRepository = MemoryRepository(
                        candidateDao = ready.database.memoryCandidateDao(),
                        factDao = ready.database.memoryFactDao(),
                        evidenceDao = ready.database.memoryEvidenceDao(),
                        relationDao = ready.database.memoryRelationDao(),
                        entityDao = ready.database.memoryEntityDao(),
                        revisionDao = ready.database.memoryRevisionDao(),
                        embeddingDao = ready.database.memoryEmbeddingDao(),
                    )
                    embeddingClient = OpenAiCompatibleEmbeddingClient(
                        gateway = EgressGateway(),
                        auditHandler = { summary ->
                            viewModelScope.launch { ready.outboundAudit.recordSummary(summary) }
                        },
                    )
                    val repo = memoryRepository!!
                    val apiAccessPolicy = MemoryApiAccessPolicy(
                        memoryRepository = repo,
                        sourceRepository = ready.sources,
                        dataSourceConfig = ready.dataSourceConfig,
                    )
                    extractionService = MemoryExtractionService(
                        chatClient = container.chatClient,
                        memoryRepository = repo,
                        sourceRepository = ready.sources,
                        providerRepository = ready.providers,
                        diagnostics = ready.diagnostics,
                        usage = ready.usage,
                        settings = ready.settings,
                        dataSourceConfig = ready.dataSourceConfig,
                    )
                    embeddingService = EmbeddingIndexService(
                        embeddingClient = embeddingClient!!,
                        memoryRepository = repo,
                        providerRepository = ready.providers,
                        usage = ready.usage,
                        diagnostics = ready.diagnostics,
                        apiAccessPolicy = apiAccessPolicy,
                    )
                    retrievalService = MemoryRetrievalService(
                        memoryRepository = repo,
                        embeddingClient = embeddingClient,
                        providerRepository = ready.providers,
                        diagnostics = ready.diagnostics,
                        settings = ready.settings,
                    )
                    refreshAll(ready)
                    _uiState.update { it.copy(loading = false) }
                }
            }
        }
        viewModelScope.launch {
            container.revision.collect {
                val ready = handle ?: return@collect
                if (_uiState.value.busy) return@collect
                refreshAll(ready)
            }
        }
    }

    fun updateQuery(text: String) {
        _uiState.update { it.copy(searchQuery = text) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun search() {
        val ready = handle ?: return
        val query = _uiState.value.searchQuery.trim()
        if (query.isEmpty()) {
            _uiState.update { it.copy(searchResults = emptyList(), message = "请输入检索内容") }
            return
        }
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val results = withContext(Dispatchers.IO) {
                retrievalService?.retrieve(query, limit = 8).orEmpty().map { item ->
                    MemorySearchResultUi(
                        memoryId = item.memoryId,
                        subjectName = item.subjectName,
                        predicate = item.predicate,
                        value = item.value,
                        memoryType = item.memoryType,
                        confidence = item.confidence,
                        status = item.status,
                        score = item.score,
                        evidenceCount = item.evidenceCount,
                        evidenceExcerpts = item.evidenceExcerpts,
                    )
                }
            }
            _uiState.update { it.copy(busy = false, searchResults = results) }
        }
    }

    fun extractLatest() {
        val ready = handle ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val outcomes = withContext(Dispatchers.IO) {
                extractionService?.extractLatest(limit = 3, autoSave = false).orEmpty()
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    message = summarizeExtraction(outcomes),
                )
            }
            refreshAll(ready)
        }
    }

    fun extractFromSource(sourceId: String) {
        val ready = handle ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                extractionService?.extractFromSource(sourceId, autoSave = false)
            }
            _uiState.update {
                it.copy(busy = false, message = outcome?.let { MemoryMessages.extractionCode(it.code) })
            }
            refreshAll(ready)
        }
    }

    fun rebuildEmbeddings() {
        val ready = handle ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val embeddingModelId = withContext(Dispatchers.IO) {
                ready.settings.read(AiCapabilityProvider.EMBEDDING_MODEL_ID)?.trim()?.takeIf { it.isNotEmpty() }
            }
            val outcome = withContext(Dispatchers.IO) {
                embeddingService?.rebuildIndex(embeddingModelId = embeddingModelId)
            }
            _uiState.update {
                it.copy(busy = false, message = outcome?.let { MemoryMessages.indexCode(it.code) })
            }
            refreshAll(ready)
        }
    }

    /** 用户接受候选：校验 → 冲突裁决 → 落库（旧值 SUPERSEDED 保留 revision 链）。 */
    fun acceptCandidate(candidateId: String) {
        val ready = handle ?: return
        val repo = memoryRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { acceptCandidateLocally(ready, repo, candidateId) }
            _uiState.update { it.copy(busy = false, message = outcome) }
            container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    fun rejectCandidate(candidateId: String) {
        val ready = handle ?: return
        val repo = memoryRepository ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repo.updateCandidateStatus(candidateId, "CANDIDATE", "REJECTED", System.currentTimeMillis(), "用户拒绝")
            }
            container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    /** 用户纠正事实：敏感值拒绝；产生修订，旧值 SUPERSEDED。 */
    fun correctFact(factId: String, newValue: String) {
        val ready = handle ?: return
        val repo = memoryRepository ?: return
        val clean = newValue.trim()
        if (clean.isEmpty()) {
            _uiState.update { it.copy(message = "纠正内容不能为空") }
            return
        }
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val fact = withContext(Dispatchers.IO) { repo.getFact(factId) }
            if (fact == null) {
                _uiState.update { it.copy(busy = false, message = "事实不存在或已被删除") }
                return@launch
            }
            if (SensitiveMemoryPolicy.isSensitive(clean) || SensitiveMemoryPolicy.isSensitive(fact.predicate)) {
                _uiState.update { it.copy(busy = false, message = "包含敏感值（密码/验证码/证件号等），已拒绝保存") }
                return@launch
            }
            val message = withContext(Dispatchers.IO) { correctFactLocally(ready, repo, fact, clean) }
            _uiState.update { it.copy(busy = false, message = message) }
            container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    /** 删除事实：墓碑 + 修订；不清证据/修订历史。 */
    fun deleteFact(factId: String) {
        val ready = handle ?: return
        val repo = memoryRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null, pendingPurge = null, pendingBatchPurge = null) }
        viewModelScope.launch {
            val fact = withContext(Dispatchers.IO) { repo.getFact(factId) }
            if (fact == null) {
                _uiState.update { it.copy(busy = false, message = "事实不存在或已被删除") }
                return@launch
            }
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                repo.tombstone(fact.id, "用户删除")
                repo.addRevision(
                    MemoryRevisionPlanner.planRevision(
                        memoryId = fact.id,
                        revisionNo = (fact.revision + 1).coerceAtLeast(1),
                        changeKind = MemoryChangeKind.DELETE,
                        beforeFact = fact,
                        afterFact = null,
                        reason = "用户删除",
                        actor = SourceTrust.USER_EXPLICIT,
                        sourceId = null,
                        now = now,
                    ),
                )
            }
            _uiState.update { it.copy(busy = false, message = "已删除（墓碑保留修订历史）") }
            container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    /**
     * 批量软删除：仅处理仍为 ACTIVE 的事实，逐条写墓碑与 DELETE 修订（保留证据/修订历史），
     * 不执行任何物理删除。重复/失效 id 会被跳过；无匹配时给出提示。
     */
    fun deleteFacts(factIds: Set<String>) {
        val ready = handle ?: return
        val repo = memoryRepository ?: return
        if (_uiState.value.busy || factIds.isEmpty()) return
        _uiState.update { it.copy(busy = true, message = null, pendingPurge = null, pendingBatchPurge = null) }
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                var count = 0
                val now = System.currentTimeMillis()
                for (id in factIds) {
                    val fact = repo.getFact(id) ?: continue
                    if (!MemoryDeletionPolicy.canSoftDelete(fact.status)) continue
                    if (!repo.tombstone(fact.id, "用户批量删除")) continue
                    repo.addRevision(
                        MemoryRevisionPlanner.planRevision(
                            memoryId = fact.id,
                            revisionNo = (fact.revision + 1).coerceAtLeast(1),
                            changeKind = MemoryChangeKind.DELETE,
                            beforeFact = fact,
                            afterFact = null,
                            reason = "用户批量删除",
                            actor = SourceTrust.USER_EXPLICIT,
                            sourceId = null,
                            now = now,
                        ),
                    )
                    count++
                }
                count
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    message = if (deleted > 0) {
                        "已批量删除 $deleted 条事实（墓碑保留证据与修订历史）"
                    } else {
                        "未删除：所选记忆不存在或已不是有效状态"
                    },
                )
            }
            if (deleted > 0) container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    /**
     * 请求彻底删除：只允许 DELETED 墓碑，先加载影响预览，等待 UI 二次确认后才真正执行。
     * 此函数本身不删除任何数据。
     */
    fun requestPurgeFact(factId: String) {
        val repo = memoryRepository ?: return
        if (_uiState.value.busy) return
        viewModelScope.launch {
            val preview = try {
                withContext(Dispatchers.IO) {
                    val fact = repo.getFact(factId)
                    if (fact == null || !MemoryDeletionPolicy.canPurge(fact.status)) {
                        null
                    } else {
                        val impact = repo.deletionImpact(factId)
                        MemoryPurgePreviewUi(
                            factId = factId,
                            evidenceCount = impact.evidenceCount,
                            revisionCount = impact.revisionCount,
                            embeddingCount = impact.embeddingCount,
                        )
                    }
                }
            } catch (_: Exception) {
                null
            }
            if (preview == null) {
                _uiState.update {
                    it.copy(message = "仅已删除（墓碑）的记忆可彻底删除；记录不存在、状态已变化或读取失败")
                }
            } else {
                _uiState.update { it.copy(pendingPurge = preview, message = null) }
            }
        }
    }

    /** 取消彻底删除：仅关闭确认对话框，不动任何数据。 */
    fun cancelPurgeFact() {
        _uiState.update { it.copy(pendingPurge = null) }
    }

    /** 二次确认后执行不可逆清理：事实 + 证据 + 修订 + 全部空间的向量索引。 */
    fun confirmPurgeFact() {
        val ready = handle ?: return
        val repo = memoryRepository ?: return
        val pending = _uiState.value.pendingPurge ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val purged = try {
                withContext(Dispatchers.IO) {
                    val fact = repo.getFact(pending.factId)
                    fact != null &&
                        MemoryDeletionPolicy.canPurge(fact.status) &&
                        repo.deleteFactPhysically(pending.factId)
                }
            } catch (_: Exception) {
                false
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    pendingPurge = null,
                    message = if (purged) {
                        "已彻底删除事实，并清理证据、修订与向量索引"
                    } else {
                        "彻底删除未执行：记录不存在、状态已变化或存储异常"
                    },
                )
            }
            if (purged) container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    /**
     * 请求批量彻底清理：只接受 DELETED 墓碑，先加载聚合影响预览；此函数不删除任何数据。
     * 仅保留仍为 DELETED 的所选 id，其余静默跳过；无有效项时给出提示。
     */
    fun requestBatchPurge(factIds: Set<String>) {
        val repo = memoryRepository ?: return
        if (_uiState.value.busy || factIds.isEmpty()) return
        viewModelScope.launch {
            val preview = try {
                withContext(Dispatchers.IO) {
                    val eligible = factIds.filter { id ->
                        val fact = repo.getFact(id)
                        fact != null && MemoryDeletionPolicy.canPurge(fact.status)
                    }
                    if (eligible.isEmpty()) {
                        null
                    } else {
                        var impact = MemoryDeletionImpact(0, 0, 0)
                        for (id in eligible) {
                            impact += repo.deletionImpact(id)
                        }
                        MemoryBatchPurgePreviewUi(
                            factIds = eligible.toSet(),
                            evidenceCount = impact.evidenceCount,
                            revisionCount = impact.revisionCount,
                            embeddingCount = impact.embeddingCount,
                        )
                    }
                }
            } catch (_: Exception) {
                null
            }
            if (preview == null) {
                _uiState.update {
                    it.copy(message = "仅已删除（墓碑）的记忆可彻底清理；记录不存在、状态已变化或读取失败")
                }
            } else {
                _uiState.update { it.copy(pendingBatchPurge = preview, pendingPurge = null, message = null) }
            }
        }
    }

    /** 取消批量彻底清理：仅关闭确认对话框，不动任何数据。 */
    fun cancelBatchPurge() {
        _uiState.update { it.copy(pendingBatchPurge = null) }
    }

    /**
     * 二次确认后逐条彻底清理：每条重新校验 DELETED 并走 deleteFactPhysically 的数据层守卫，
     * 成功条数与未执行条数分别统计；非跨行事务，部分成功也会刷新并如实提示。
     */
    fun confirmBatchPurge() {
        val ready = handle ?: return
        val repo = memoryRepository ?: return
        val pending = _uiState.value.pendingBatchPurge ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val (purged, skipped) = try {
                withContext(Dispatchers.IO) {
                    var ok = 0
                    var failed = 0
                    for (id in pending.factIds) {
                        val fact = repo.getFact(id)
                        if (fact == null || !MemoryDeletionPolicy.canPurge(fact.status)) {
                            failed++
                            continue
                        }
                        if (repo.deleteFactPhysically(id)) ok++ else failed++
                    }
                    ok to failed
                }
            } catch (_: Exception) {
                0 to pending.factIds.size
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    pendingBatchPurge = null,
                    message = when {
                        purged > 0 && skipped == 0 -> "已彻底清理 $purged 条已删除记忆，证据、修订与向量索引已移除"
                        purged > 0 -> "已彻底清理 $purged 条，$skipped 条未执行（状态已变化或存储异常）"
                        else -> "彻底清理未执行：记录不存在、状态已变化或存储异常"
                    },
                )
            }
            if (purged > 0) container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    private suspend fun acceptCandidateLocally(
        ready: AppContainer.Bootstrapped,
        repo: MemoryRepository,
        candidateId: String,
    ): String {
        val entity = repo.listCandidates(200).firstOrNull { it.id == candidateId }
            ?: return "候选不存在"
        val candidate = entity.toDomain()
        val now = System.currentTimeMillis()
        val factsAll = repo.getFacts(includeInactive = true, limit = 500)
        val tombstones = MemoryTombstoneRule.tombstonesFrom(factsAll)
        val validation = MemoryCandidateValidator.validate(
            candidate,
            ValidationContext(
                originalText = null,
                sourceTrust = candidate.proposedBy,
                traceableSourceIds = candidate.rawSourceId?.let { setOf(it) }.orEmpty(),
                tombstones = tombstones,
                existingFacts = factsAll,
                now = now,
            ),
        )
        if (validation is ValidationResult.Rejected) {
            repo.updateCandidateStatus(candidateId, "CANDIDATE", "REJECTED", now, validation.reason.name)
            return "候选未通过校验：${validation.reason.name}"
        }
        val normalized = (validation as ValidationResult.Accepted).normalizedCandidate
        val resolution = MemoryReducer.reduce(
            MemoryConflictResolver.Input(
                existing = factsAll.filter { it.status == MemoryStatus.ACTIVE },
                candidate = normalized,
                tombstones = tombstones,
                userDecision = MemoryConflictResolver.UserDecision.ACCEPT_NEW,
                now = now,
            ),
        )
        when (resolution) {
            is MemoryConflictResolver.Resolution.AddNew -> {
                repo.upsertFact(resolution.fact, sourceId = normalized.rawSourceId)
                repo.addEvidenceAll(resolution.fact.id, normalized.evidenceRefs)
            }

            is MemoryConflictResolver.Resolution.UpdateExisting -> {
                repo.upsertFact(resolution.superseded)
                repo.upsertFact(resolution.newFact, sourceId = normalized.rawSourceId, revision = resolution.revision)
                repo.addEvidenceAll(resolution.newFact.id, normalized.evidenceRefs)
            }

            is MemoryConflictResolver.Resolution.Delete -> {
                repo.tombstone(resolution.fact.id, "用户确认删除")
                repo.addRevision(
                    MemoryRevisionPlanner.planRevision(
                        memoryId = resolution.fact.id,
                        revisionNo = (resolution.fact.revision + 1).coerceAtLeast(1),
                        changeKind = MemoryChangeKind.DELETE,
                        beforeFact = resolution.fact,
                        afterFact = null,
                        reason = "用户确认删除",
                        actor = resolution.tombstone.actor,
                        sourceId = normalized.rawSourceId,
                        now = now,
                    ),
                )
            }

            is MemoryConflictResolver.Resolution.ConflictPending -> {
                repo.insertCandidate(normalized)
                return "与既有事实冲突，已保留候选等待裁决"
            }

            is MemoryConflictResolver.Resolution.Noop -> return "无需变更（事实已存在）"
        }
        repo.updateCandidateStatus(candidateId, "CANDIDATE", "ACCEPTED", now, null)
        ready.diagnostics.record(
            severity = DiagnosticSeverity.INFO,
            category = DiagnosticTokens.Category.AI,
            code = "MEMORY_CANDIDATE_ACCEPTED",
            attributes = mapOf("action" to normalized.action.name),
        )
        return "已接受"
    }

    private suspend fun correctFactLocally(
        ready: AppContainer.Bootstrapped,
        repo: MemoryRepository,
        fact: MemoryFact,
        newValue: String,
    ): String {
        val now = System.currentTimeMillis()
        val existingRefs = repo.evidenceFor(fact.id)
        val rawSourceId = fact.id
        val correctionRef = MemoryEvidenceRef(
            sourceId = rawSourceId,
            role = MemoryEvidenceRole.USER_CORRECTION,
            excerpt = null,
        )
        val candidate = MemoryCandidate(
            candidateId = fact.id,
            action = MemoryAction.UPDATE,
            memoryType = fact.memoryType,
            subjectEntityId = fact.subjectEntityId,
            subjectName = fact.subjectName,
            predicate = fact.predicate,
            value = newValue,
            qualifier = fact.qualifier,
            scope = fact.scope,
            scopeRef = fact.scopeRef,
            confidence = fact.confidence.coerceIn(0.0, 1.0),
            evidenceRefs = (existingRefs + correctionRef).distinctBy { it.sourceId },
            proposedBy = SourceTrust.USER_EXPLICIT,
            rawSourceId = rawSourceId,
            createdAt = now,
        )
        val resolution = MemoryReducer.reduce(
            MemoryConflictResolver.Input(
                existing = listOf(fact),
                candidate = candidate,
                userDecision = MemoryConflictResolver.UserDecision.ACCEPT_NEW,
                now = now,
            ),
        )
        return when (resolution) {
            is MemoryConflictResolver.Resolution.UpdateExisting -> {
                repo.upsertFact(resolution.superseded)
                repo.upsertFact(resolution.newFact, sourceId = rawSourceId, revision = resolution.revision)
                repo.addEvidenceAll(resolution.newFact.id, candidate.evidenceRefs)
                "已纠正：旧值保留为 SUPERSEDED，修订历史已记录"
            }

            is MemoryConflictResolver.Resolution.AddNew -> {
                repo.upsertFact(resolution.fact, sourceId = rawSourceId)
                repo.addEvidenceAll(resolution.fact.id, candidate.evidenceRefs)
                "已保存纠正后的值"
            }

            is MemoryConflictResolver.Resolution.ConflictPending ->
                "与既有事实冲突，保留旧值（可手动删除后再纠正）"

            else -> "无需变更"
        }
    }

    private suspend fun refreshAll(ready: AppContainer.Bootstrapped) {
        val repo = memoryRepository ?: return
        val snapshot = withContext(Dispatchers.IO) {
            val facts = repo.getFacts(includeInactive = true, limit = 200)
            val factUi = facts.map { fact ->
                MemoryFactUi(
                    id = fact.id,
                    memoryType = fact.memoryType.name,
                    subjectName = fact.subjectName,
                    predicate = fact.predicate,
                    value = fact.value,
                    qualifier = fact.qualifier,
                    scope = fact.scope.scopeKey,
                    confidence = fact.confidence,
                    status = fact.status.name,
                    basis = fact.basis.name,
                    evidenceCount = repo.evidenceFor(fact.id).size,
                    revisionCount = repo.revisionsFor(fact.id).size,
                    updatedAt = fact.updatedAt,
                )
            }
            val candidates = repo.listCandidates(50).map { it.toUi() }
            val sources = ready.sources.recent(20).filter { it.deletedAt == null }
            val config = ready.providers.active()
            val hasKey = if (config == null) {
                false
            } else {
                when (val key = ready.providers.apiKey(config.id)) {
                    is com.zhuli.assistant.core.model.secret.SecretStoreOutcome.Ok -> !key.value.isNullOrBlank()
                    is com.zhuli.assistant.core.model.secret.SecretStoreOutcome.Failed -> false
                }
            }
            val providerCode = when {
                config == null -> "PROVIDER_NOT_CONFIGURED"
                !hasKey -> "API_KEY_MISSING"
                else -> null
            }
            val embedding = embeddingSummary(repo, config)
            Snapshot(
                facts = factUi,
                candidates = candidates,
                sources = sources,
                providerConfigured = config != null && hasKey,
                providerCode = providerCode,
                providerLabel = config?.let { "${it.displayName} · ${it.modelId}" }.orEmpty(),
                embeddingSummary = embedding,
            )
        }
        _uiState.update {
            it.copy(
                facts = snapshot.facts,
                candidates = snapshot.candidates,
                sources = snapshot.sources,
                providerConfigured = snapshot.providerConfigured,
                providerLabel = snapshot.providerLabel,
                embeddingSummary = snapshot.embeddingSummary,
                unavailableReason = snapshot.providerCode ?: it.unavailableReason?.takeIf { code ->
                    code != "PROVIDER_NOT_CONFIGURED" && code != "API_KEY_MISSING"
                },
            )
        }
    }

    private suspend fun embeddingSummary(repo: MemoryRepository, config: com.zhuli.assistant.core.ai.ProviderConfig?): String {
        if (config == null) return "Embedding 未配置 Provider"
        val facts = repo.getFacts(false, limit = 200)
        if (facts.isEmpty()) return "尚无 ACTIVE 事实可索引"
        val firstWithVector = facts.firstNotNullOfOrNull { repo.getEmbeddingsFor(it.id).firstOrNull() }
        return firstWithVector?.let { "向量空间：${it.space}（${it.dimension} 维）" } ?: "尚无向量索引（点「重建 Embedding 索引」）"
    }

    private fun summarizeExtraction(outcomes: List<MemoryExtractionService.ExtractionOutcome>): String {
        if (outcomes.isEmpty()) return "没有可处理的新来源"
        val failed = outcomes.filter { it.code != "OK" }
        if (failed.isNotEmpty() && failed.size == outcomes.size) return MemoryMessages.extractionCode(failed.first().code)
        val accepted = outcomes.sumOf { it.acceptedCount }
        val candidates = outcomes.sumOf { it.candidateCount }
        val rejected = outcomes.sumOf { it.rejectedCount }
        return "抽取完成：接受 $accepted · 候选 $candidates · 校验拒绝 $rejected"
    }

    private data class Snapshot(
        val facts: List<MemoryFactUi>,
        val candidates: List<MemoryCandidateUi>,
        val sources: List<SourceRecordEntity>,
        val providerConfigured: Boolean,
        val providerCode: String?,
        val providerLabel: String,
        val embeddingSummary: String,
    )

    private fun MemoryCandidateEntity.toUi(): MemoryCandidateUi = MemoryCandidateUi(
        id = id,
        action = action,
        memoryType = memoryType,
        subjectName = subjectName,
        predicate = predicate,
        value = value,
        confidence = confidence,
        status = status,
        rejectReason = rejectReason,
        evidenceCount = MemoryExtractionParser.parseEvidenceRefs(evidenceRefsJson).size,
    )
}

/** MemoryCandidateEntity → 领域候选（app 内映射；core:data 的映射是私有的）。 */
private fun MemoryCandidateEntity.toDomain(): MemoryCandidate {
    return MemoryCandidate(
        candidateId = id,
        action = runCatching { MemoryAction.valueOf(action) }.getOrDefault(MemoryAction.REJECT),
        memoryType = runCatching { MemoryType.valueOf(memoryType) }.getOrDefault(MemoryType.FACT),
        subjectEntityId = subjectEntityId,
        subjectName = subjectName,
        predicate = predicate,
        value = value,
        qualifier = qualifier,
        scope = runCatching { MemoryScope.valueOf(scope) }.getOrDefault(MemoryScope.GLOBAL),
        scopeRef = scopeRef,
        confidence = confidence,
        evidenceRefs = MemoryExtractionParser.parseEvidenceRefs(evidenceRefsJson),
        proposedBy = runCatching { SourceTrust.valueOf(proposedBy ?: "") }.getOrDefault(SourceTrust.MODEL_INFERENCE),
        rawSourceId = rawSourceId,
        createdAt = createdAt,
    )
}
