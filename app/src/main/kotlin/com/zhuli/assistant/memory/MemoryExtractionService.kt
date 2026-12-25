package com.zhuli.assistant.memory

import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.core.ai.BudgetDecision
import com.zhuli.assistant.core.ai.BudgetLimits
import com.zhuli.assistant.core.ai.BudgetPeriods
import com.zhuli.assistant.core.ai.BudgetPolicy
import com.zhuli.assistant.core.ai.ChatMessage
import com.zhuli.assistant.core.ai.ChatRequest
import com.zhuli.assistant.core.ai.ChatRole
import com.zhuli.assistant.core.ai.ChatUsage
import com.zhuli.assistant.core.ai.ChatModelClient
import com.zhuli.assistant.core.ai.CostEstimator
import com.zhuli.assistant.core.ai.ProviderConfig
import com.zhuli.assistant.core.ai.ProviderErrorKind
import com.zhuli.assistant.core.ai.ProviderException
import com.zhuli.assistant.core.ai.TokenEstimator
import com.zhuli.assistant.core.data.db.SourceRecordEntity
import com.zhuli.assistant.core.data.repository.DiagnosticRepository
import com.zhuli.assistant.core.data.repository.DataSourceConfigRepository
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ProviderRepository
import com.zhuli.assistant.core.data.repository.SettingsRepository
import com.zhuli.assistant.core.data.repository.SourceRepository
import com.zhuli.assistant.core.data.repository.UsageRepository
import com.zhuli.assistant.core.memory.MemoryCandidate
import com.zhuli.assistant.core.memory.MemoryCandidateValidator
import com.zhuli.assistant.core.memory.MemoryChangeKind
import com.zhuli.assistant.core.memory.MemoryConflictResolver
import com.zhuli.assistant.core.memory.MemoryDeduplicator
import com.zhuli.assistant.core.memory.MemoryEvidenceRole
import com.zhuli.assistant.core.memory.MemoryFact
import com.zhuli.assistant.core.memory.MemoryReducer
import com.zhuli.assistant.core.memory.MemoryRevision
import com.zhuli.assistant.core.memory.MemoryRevisionPlanner
import com.zhuli.assistant.core.memory.MemoryStatus
import com.zhuli.assistant.core.memory.MemoryTombstone
import com.zhuli.assistant.core.memory.SourceTrust
import com.zhuli.assistant.core.memory.ValidationContext
import com.zhuli.assistant.core.memory.ValidationResult
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticTokens
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import com.zhuli.assistant.core.privacy.egress.EgressConsent
import com.zhuli.assistant.core.privacy.egress.EgressPurpose
import com.zhuli.assistant.core.privacy.egress.EgressRequestOptions
import java.time.ZoneId
import java.util.UUID

/**
 * A4 记忆抽取服务（app 层编排）。
 *
 * 链路：来源 → active Provider/API Key → 本地预算门 → 经 EgressGateway 出网
 * （MEMORY_EXTRACT 用途、D2 敏感个人数据、显式来源授权）→ 结构化 JSON 输出 →
 * 容错解析 → core:memory 校验/去重/冲突裁决 → 候选或事实落库。
 *
 * 失败一律返回固定错误码；解析失败绝不改库；提示词不含 API Key。
 */
class MemoryExtractionService(
    private val chatClient: ChatModelClient,
    private val memoryRepository: MemoryRepository,
    private val sourceRepository: SourceRepository,
    private val providerRepository: ProviderRepository,
    private val diagnostics: DiagnosticRepository,
    private val usage: UsageRepository,
    private val settings: SettingsRepository,
    private val dataSourceConfig: DataSourceConfigRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 抽取结果：只含固定 code 与计数，不含正文/密钥。 */
    data class ExtractionOutcome(
        val code: String,
        val sourceId: String? = null,
        val acceptedCount: Int = 0,
        val candidateCount: Int = 0,
        val rejectedCount: Int = 0,
        val conflictCount: Int = 0,
        val errorCode: String? = null,
    )

    /** B1：来源云端处理授权的唯一判定点，所有抽取入口共享。 */
    private val accessPolicy = MemoryExtractionAccessPolicy(dataSourceConfig)

    suspend fun extractFromSource(sourceId: String, autoSave: Boolean = false): ExtractionOutcome {
        val source = sourceRepository.get(sourceId) ?: return ExtractionOutcome(CODE_SOURCE_NOT_FOUND, sourceId)
        if (source.deletedAt != null) {
            return ExtractionOutcome(CODE_SOURCE_NOT_FOUND, sourceId)
        }
        // 云端处理授权必须逐次、在当前时刻校验；不能只在采集时或 UI 里检查。
        if (!accessPolicy.canProcess(source)) {
            return rejectedByPolicy(sourceId)
        }
        return extractSource(source, autoSave)
    }

    suspend fun extractLatest(limit: Int = 3, autoSave: Boolean = false): List<ExtractionOutcome> {
        val outcomes = ArrayList<ExtractionOutcome>()
        for (source in sourceRepository.recent(limit.coerceIn(1, 50))) {
            if (source.deletedAt != null) continue
            outcomes += if (accessPolicy.canProcess(source)) {
                extractSource(source, autoSave)
            } else {
                rejectedByPolicy(source.id)
            }
        }
        return outcomes
    }

    /** 来源未授权云端处理时的统一返回（记录诊断、不含正文）。 */
    private suspend fun rejectedByPolicy(sourceId: String): ExtractionOutcome {
        diagnostics.record(
            severity = DiagnosticSeverity.INFO,
            category = DiagnosticTokens.Category.AI,
            code = CODES.EXTRACT_FAILED,
            attributes = mapOf("action" to "MEMORY_EXTRACT", "reason" to CODE_API_PROCESSING_NOT_ALLOWED),
        )
        return ExtractionOutcome(
            code = CODE_API_PROCESSING_NOT_ALLOWED,
            sourceId = sourceId,
            errorCode = CODE_API_PROCESSING_NOT_ALLOWED,
        )
    }

    private suspend fun extractSource(source: SourceRecordEntity, autoSave: Boolean): ExtractionOutcome {
        val startedAt = clock()
        val config = providerRepository.active()
            ?: run {
                diagnostics.record(
                    severity = DiagnosticSeverity.WARN,
                    category = DiagnosticTokens.Category.AI,
                    code = CODES.PROVIDER_MISSING,
                    attributes = mapOf("action" to "MEMORY_EXTRACT"),
                )
                return ExtractionOutcome(CODE_PROVIDER_NOT_CONFIGURED, sourceId = source.id)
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
            return ExtractionOutcome(CODE_API_KEY_MISSING, sourceId = source.id)
        }

        val budgetCode = budgetGate()
        if (budgetCode != null) {
            diagnostics.record(
                severity = DiagnosticSeverity.WARN,
                category = DiagnosticTokens.Category.BUDGET,
                code = DiagnosticTokens.Code.BUDGET_BLOCKED,
                attributes = mapOf("period" to budgetCode),
            )
            return ExtractionOutcome(budgetCode, sourceId = source.id)
        }

        // B1 纵深防御：真正发出模型请求前，以当前时刻再次确认来源仍允许云端处理，
        // 覆盖 extractLatest 等所有可能绕开 extractFromSource 前置检查的入口。
        if (!accessPolicy.canProcess(source)) {
            return rejectedByPolicy(source.id)
        }

        val sourceTrust = MemoryPromptBuilder.sourceTrustForSourceType(source.sourceType)
        val request = ChatRequest(
            requestId = UUID.randomUUID().toString(),
            providerId = config.id,
            modelId = config.modelId,
            baseUrl = config.baseUrl,
            messages = listOf(
                ChatMessage(ChatRole.SYSTEM, MemoryPromptBuilder.buildSystemMessage()),
                ChatMessage(
                    ChatRole.USER,
                    MemoryPromptBuilder.buildUserMessage(
                        MemoryPromptBuilder.SourcePayload(
                            sourceId = source.id,
                            sourceType = source.sourceType,
                            title = source.title,
                            text = MemoryPromptBuilder.truncate(source.contentText),
                        ),
                    ),
                ),
            ),
            temperature = 0.2,
            maxOutputTokens = 2048,
            timeoutMillis = 90_000,
            purpose = PURPOSE_MEMORY_EXTRACT,
            egress = EgressRequestOptions(
                purpose = EgressPurpose.MEMORY_EXTRACT,
                consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.MEMORY_EXTRACT)),
                sourceIds = setOf(source.id),
                dataClass = DataClass.D2_SENSITIVE_PERSONAL,
            ),
        )

        val response = try {
            chatClient.complete(request, apiKey)
        } catch (e: ProviderException) {
        recordUsage(request, config, null, success = false, errorCode = e.kind.name, startedAt = startedAt)
            diagnostics.record(
                severity = DiagnosticSeverity.WARN,
                category = DiagnosticTokens.Category.AI,
                code = CODES.EXTRACT_FAILED,
                attributes = mapOf("provider" to config.id, "error" to e.kind.name),
            )
            return ExtractionOutcome(mapErrorKind(e.kind), sourceId = source.id, errorCode = e.kind.name)
        } catch (_: Exception) {
        recordUsage(
            request, config, null, success = false,
            errorCode = ProviderErrorKind.INVALID_RESPONSE.name, startedAt = startedAt,
        )
            diagnostics.record(
                severity = DiagnosticSeverity.WARN,
                category = DiagnosticTokens.Category.AI,
                code = CODES.EXTRACT_FAILED,
                attributes = mapOf("provider" to config.id, "error" to ProviderErrorKind.INVALID_RESPONSE.name),
            )
            return ExtractionOutcome(
                MemoryExtractionParser.CODE_INVALID_MODEL_OUTPUT,
                sourceId = source.id,
                errorCode = ProviderErrorKind.INVALID_RESPONSE.name,
            )
        }

        recordUsage(request, config, response.usage, success = true, errorCode = null, startedAt = startedAt)

        val parsed = MemoryExtractionParser.parse(response.content)
        if (parsed is MemoryExtractionParser.ParseResult.Failed) {
            diagnostics.record(
                severity = DiagnosticSeverity.WARN,
                category = DiagnosticTokens.Category.AI,
                code = CODES.INVALID_OUTPUT,
                attributes = mapOf("provider" to config.id),
            )
            return ExtractionOutcome(
                MemoryExtractionParser.CODE_INVALID_MODEL_OUTPUT,
                sourceId = source.id,
                errorCode = MemoryExtractionParser.CODE_INVALID_MODEL_OUTPUT,
            )
        }

        val now = clock()
        val factsAll = memoryRepository.getFacts(includeInactive = true, limit = 500)
        val tombstones = MemoryTombstoneRule.tombstonesFrom(factsAll)
        val existingActive = factsAll.filter { it.status == MemoryStatus.ACTIVE }
        val context = ValidationContext(
            originalText = source.contentText,
            sourceTrust = sourceTrust,
            traceableSourceIds = setOf(source.id),
            tombstones = tombstones,
            existingFacts = factsAll,
            allowUserRestatement = false,
            allowTemporaryAsPreference = false,
            now = now,
        )

        var accepted = 0
        var candidates = 0
        var rejected = 0
        var conflicts = 0
        for (raw in (parsed as MemoryExtractionParser.ParseResult.Ok).candidates) {
            val candidate = MemoryCandidateMapper.toCandidate(raw, source.id, sourceTrust, now)
            when (val validation = MemoryCandidateValidator.validate(candidate, context)) {
                is ValidationResult.Rejected -> {
                    rejected++
                    diagnostics.record(
                        severity = DiagnosticSeverity.INFO,
                        category = DiagnosticTokens.Category.AI,
                        code = CODES.CANDIDATE_REJECTED,
                        attributes = mapOf(
                            "action" to candidate.action.name,
                            "reason" to validation.reason.name,
                        ),
                    )
                }

                is ValidationResult.Accepted -> {
                    val normalized = validation.normalizedCandidate
                    val resolution = MemoryReducer.reduce(
                        MemoryConflictResolver.Input(
                            existing = existingActive,
                            candidate = normalized,
                            tombstones = tombstones,
                            now = now,
                        ),
                    )
                    when (resolution) {
                        is MemoryConflictResolver.Resolution.AddNew -> {
                            if (autoSave && isUserStated(normalized, sourceTrust)) {
                                applyAdd(normalized, resolution.fact, now)
                                accepted++
                            } else {
                                memoryRepository.insertCandidate(normalized)
                                candidates++
                            }
                        }

                        is MemoryConflictResolver.Resolution.UpdateExisting -> {
                            if (autoSave && isUserStated(normalized, sourceTrust)) {
                                applyUpdate(normalized, resolution, now)
                                accepted++
                            } else {
                                memoryRepository.insertCandidate(normalized)
                                candidates++
                            }
                        }

                        is MemoryConflictResolver.Resolution.ConflictPending -> {
                            memoryRepository.insertCandidate(normalized)
                            candidates++
                            conflicts++
                        }

                        is MemoryConflictResolver.Resolution.Delete -> {
                            applyDelete(normalized, resolution, now)
                            accepted++
                        }

                        is MemoryConflictResolver.Resolution.Noop -> Unit
                    }
                }
            }
        }

        diagnostics.record(
            severity = DiagnosticSeverity.INFO,
            category = DiagnosticTokens.Category.AI,
            code = CODES.EXTRACT_DONE,
            attributes = mapOf(
                "accepted" to accepted.toString(),
                "candidates" to candidates.toString(),
                "rejected" to rejected.toString(),
                "conflicts" to conflicts.toString(),
            ),
        )
        return ExtractionOutcome(
            code = CODE_OK,
            sourceId = source.id,
            acceptedCount = accepted,
            candidateCount = candidates,
            rejectedCount = rejected,
            conflictCount = conflicts,
        )
    }

    private suspend fun applyAdd(candidate: MemoryCandidate, fact: MemoryFact, now: Long) {
        memoryRepository.upsertFact(fact, sourceId = candidate.rawSourceId)
        memoryRepository.addEvidenceAll(fact.id, candidate.evidenceRefs)
    }

    private suspend fun applyUpdate(
        candidate: MemoryCandidate,
        resolution: MemoryConflictResolver.Resolution.UpdateExisting,
        now: Long,
    ) {
        memoryRepository.upsertFact(resolution.superseded)
        memoryRepository.upsertFact(resolution.newFact, sourceId = candidate.rawSourceId, revision = resolution.revision)
        memoryRepository.addEvidenceAll(resolution.newFact.id, candidate.evidenceRefs)
    }

    private suspend fun applyDelete(
        candidate: MemoryCandidate,
        resolution: MemoryConflictResolver.Resolution.Delete,
        now: Long,
    ) {
        memoryRepository.tombstone(resolution.fact.id, "用户删除")
        memoryRepository.addRevision(
            MemoryRevisionPlanner.planRevision(
                memoryId = resolution.fact.id,
                revisionNo = (resolution.fact.revision + 1).coerceAtLeast(1),
                changeKind = MemoryChangeKind.DELETE,
                beforeFact = resolution.fact,
                afterFact = null,
                reason = "用户删除",
                actor = resolution.tombstone.actor,
                sourceId = candidate.rawSourceId,
                now = now,
            ),
        )
    }

    /** 本地预算门（每日/每月/单任务；0 表示不限额）。 */
    private suspend fun budgetGate(): String? {
        val daily = settings.read(AiCapabilityProvider.DAILY_LIMIT_ID)?.toLongOrNull() ?: 0L
        val monthly = settings.read(AiCapabilityProvider.MONTHLY_LIMIT_ID)?.toLongOrNull() ?: 0L
        val perTask = settings.read(AiCapabilityProvider.PER_TASK_MAX_CALLS_ID)?.toIntOrNull()
            ?: AiCapabilityProvider.DEFAULT_PER_TASK_MAX_CALLS
        val limits = BudgetLimits(daily, monthly, perTask)
        val now = clock()
        val zone = ZoneId.systemDefault()
        val dayStart = BudgetPeriods.startOfDayMillis(now, zone)
        val dayEnd = BudgetPeriods.startOfNextDayMillis(now, zone)
        val monthStart = BudgetPeriods.startOfMonthMillis(now, zone)
        val monthEnd = BudgetPeriods.startOfNextMonthMillis(now, zone)
        return when (
            BudgetPolicy.evaluate(
                spentTodayMicros = usage.spentBetween(dayStart, dayEnd),
                spentThisMonthMicros = usage.spentBetween(monthStart, monthEnd),
                callsInTask = 0,
                limits = limits,
            )
        ) {
            BudgetDecision.ALLOW -> null
            BudgetDecision.DAILY_LIMIT_REACHED -> CODE_DAILY_LIMIT_REACHED
            BudgetDecision.MONTHLY_LIMIT_REACHED -> CODE_MONTHLY_LIMIT_REACHED
            BudgetDecision.PER_TASK_LIMIT_REACHED -> CODE_PER_TASK_LIMIT_REACHED
        }
    }

    private suspend fun recordUsage(
        request: ChatRequest,
        config: ProviderConfig,
        reported: ChatUsage?,
        success: Boolean,
        errorCode: String?,
        startedAt: Long,
    ) {
        val inputTokens = reported?.inputTokens ?: TokenEstimator.estimateMessages(request.messages)
        val outputTokens = reported?.outputTokens ?: 0L
        val totalTokens = reported?.totalTokens ?: (inputTokens + outputTokens)
        val cost = CostEstimator.estimate(
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            inputPriceMicrosPerMillionTokens = config.inputPriceMicrosPerMillionTokens,
            outputPriceMicrosPerMillionTokens = config.outputPriceMicrosPerMillionTokens,
        )
        usage.record(
            requestId = request.requestId,
            providerId = config.id,
            modelId = config.modelId,
            purpose = PURPOSE_MEMORY_EXTRACT,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            totalTokens = totalTokens,
            estimatedCostMicros = cost,
            usageEstimated = reported == null,
            success = success,
            retryCount = 0,
            latencyMs = (clock() - startedAt).coerceAtLeast(0),
            errorCode = errorCode,
            requestedAt = startedAt,
        )
    }

    private fun isUserStated(candidate: MemoryCandidate, sourceTrust: SourceTrust): Boolean =
        sourceTrust == SourceTrust.USER_EXPLICIT &&
            candidate.evidenceRefs.any { it.role == MemoryEvidenceRole.USER_STATEMENT }

    private fun mapErrorKind(kind: ProviderErrorKind): String = when (kind) {
        ProviderErrorKind.PRIVACY_BLOCKED -> CODE_PRIVACY_BLOCKED
        else -> kind.name
    }

    companion object {
        const val CODE_OK: String = "OK"
        const val CODE_PROVIDER_NOT_CONFIGURED: String = "PROVIDER_NOT_CONFIGURED"
        const val CODE_API_KEY_MISSING: String = "API_KEY_MISSING"
        const val CODE_SOURCE_NOT_FOUND: String = "SOURCE_NOT_FOUND"
        const val CODE_DAILY_LIMIT_REACHED: String = "DAILY_LIMIT_REACHED"
        const val CODE_MONTHLY_LIMIT_REACHED: String = "MONTHLY_LIMIT_REACHED"
        const val CODE_PER_TASK_LIMIT_REACHED: String = "PER_TASK_LIMIT_REACHED"
        const val CODE_PRIVACY_BLOCKED: String = "PRIVACY_BLOCKED"
        const val CODE_API_PROCESSING_NOT_ALLOWED: String = "API_PROCESSING_NOT_ALLOWED"
        const val PURPOSE_MEMORY_EXTRACT: String = "MEMORY_EXTRACT"

        private object CODES {
            const val EXTRACT_DONE = "MEMORY_EXTRACT_DONE"
            const val EXTRACT_FAILED = "MEMORY_EXTRACT_FAILED"
            const val INVALID_OUTPUT = "MEMORY_EXTRACT_INVALID_OUTPUT"
            const val CANDIDATE_REJECTED = "MEMORY_CANDIDATE_REJECTED"
            const val PROVIDER_MISSING = "MEMORY_PROVIDER_MISSING"
            const val API_KEY_MISSING = "MEMORY_API_KEY_MISSING"
        }
    }
}

/**
 * 墓碑推导（纯函数）：从含非 ACTIVE 的事实行构造墓碑槽位键。
 * MemoryRepository 没有独立墓碑表；DELETED/REJECTED 事实即墓碑事实。
 */
object MemoryTombstoneRule {

    fun tombstonesFrom(facts: List<MemoryFact>): List<MemoryTombstone> = facts
        .filter { it.status == MemoryStatus.DELETED || it.status == MemoryStatus.REJECTED }
        .map { fact ->
            MemoryTombstone(
                slotKey = MemoryDeduplicator.slotKey(fact),
                kind = if (fact.status == MemoryStatus.DELETED) MemoryChangeKind.DELETE else MemoryChangeKind.REJECT,
                reason = "历史删除/拒绝",
                actor = SourceTrust.USER_EXPLICIT,
                createdAt = fact.updatedAt,
            )
        }

    fun tombstonedSlotKeys(facts: List<MemoryFact>): Set<String> =
        tombstonesFrom(facts).map { it.slotKey }.toSet()
}
