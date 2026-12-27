package com.zhuli.assistant.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zhuli.assistant.core.agent.SkillLifecycle
import com.zhuli.assistant.core.agent.SkillTransition
import com.zhuli.assistant.core.agent.SkillState
import com.zhuli.assistant.core.agent.SkillDslParser
import com.zhuli.assistant.core.agent.SkillParseResult
import com.zhuli.assistant.core.agent.SkillStepType
import com.zhuli.assistant.agent.buildCoreToolRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import com.zhuli.assistant.core.data.repository.EvolutionProposalRecord
import com.zhuli.assistant.core.data.repository.EvolutionProposalRepository
import com.zhuli.assistant.core.data.repository.ExperienceKind
import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.core.data.repository.LearnedExperienceRecord
import com.zhuli.assistant.core.data.repository.LearnedExperienceRepository
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ProposalStatus
import com.zhuli.assistant.core.data.repository.SkillRecord
import com.zhuli.assistant.core.data.repository.SkillRepository
import com.zhuli.assistant.core.data.repository.SkillRevisionRecord
import com.zhuli.assistant.core.data.repository.SkillStateValue
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.core.brief.BriefKind
import com.zhuli.assistant.learning.BriefAiPolicy
import com.zhuli.assistant.learning.BriefAiService
import com.zhuli.assistant.learning.BriefHistoryEntry
import com.zhuli.assistant.learning.BriefHistoryStore
import com.zhuli.assistant.learning.BriefService
import com.zhuli.assistant.learning.BriefSource
import com.zhuli.assistant.learning.ExperienceAliasCodec
import com.zhuli.assistant.learning.ExperienceCandidateService
import com.zhuli.assistant.learning.ExperienceEvidenceCodec
import com.zhuli.assistant.learning.ExperienceLifecycle
import com.zhuli.assistant.learning.LearningInputValidator
import com.zhuli.assistant.learning.SkillDryRun
import com.zhuli.assistant.learning.SkillImportParser
import com.zhuli.assistant.learning.SkillRollbackPolicy
import com.zhuli.assistant.memory.MemoryApiAccessPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 经验/常用指令卡片投影。 */
data class ExperienceUi(
    val id: String,
    val kind: String,
    val title: String,
    val content: String,
    val status: String,
    val useCount: Int,
    val successCount: Int,
    val failureCount: Int,
    val confidence: Double,
    val pinned: Boolean,
    val updatedAt: Long,
    val scope: String = "GLOBAL",
    val version: Int = 1,
    val previousVersionId: String? = null,
    val createdAt: Long = 0L,
    val lastUsedAt: Long? = null,
    val aliases: List<String> = emptyList(),
    val occurrences: Int = 0,
    val toolIds: List<String> = emptyList(),
    val requiresPerStepApproval: Boolean = false,
)

/** 技能卡片投影。 */
data class SkillUi(
    val id: String,
    val name: String,
    val description: String,
    val currentVersion: String,
    val state: String,
    val enabled: Boolean,
    val riskLevel: String,
    val source: String?,
    val revisionCount: Int,
    val latestVersion: String?,
)

/** 进化提案卡片投影。 */
data class ProposalUi(
    val id: String,
    val title: String,
    val goal: String?,
    val problem: String?,
    val scope: String?,
    val status: String,
    val createdAt: Long,
)

data class LearningUiState(
    val loading: Boolean = true,
    val unavailableReason: String? = null,
    val briefText: String? = null,
    val briefBusy: Boolean = false,
    val briefSourceNote: String? = null,
    val briefs: List<BriefHistoryEntry> = emptyList(),
    val experiences: List<ExperienceUi> = emptyList(),
    val skills: List<SkillUi> = emptyList(),
    val proposals: List<ProposalUi> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
)

/**
 * A9/A10 学习接入层 ViewModel：简报（AI 生成 + 本地降级 + 历史）、经验/常用指令、
 * 技能草稿/版本/回滚、进化提案。高风险技能不自动批准。
 */
class LearningViewModel(
    private val container: AppContainer,
    private val filesDir: File,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LearningUiState())
    val uiState: StateFlow<LearningUiState> = _uiState.asStateFlow()

    private var handle: AppContainer.Bootstrapped? = null
    private var skillRepository: SkillRepository? = null
    private var experienceRepository: LearnedExperienceRepository? = null
    private var proposalRepository: EvolutionProposalRepository? = null
    private val briefService = BriefService()
    private val briefHistoryStore = BriefHistoryStore(
        File(filesDir, BRIEF_HISTORY_FILE_NAME),
        key = com.zhuli.assistant.learning.BriefHistoryCrypto.loadOrCreateKey(container.secretStore),
    )

    init {
        viewModelScope.launch {
            when (val outcome = withContext(Dispatchers.IO) { container.bootstrap() }) {
                is AppContainer.BootOutcome.Blocked -> _uiState.update {
                    it.copy(loading = false, unavailableReason = outcome.code)
                }
                is AppContainer.BootOutcome.Ready -> {
                    val ready = outcome.handle
                    handle = ready
                    skillRepository = SkillRepository(
                        skillDao = ready.database.skillDao(),
                        skillRevisionDao = ready.database.skillRevisionDao(),
                        workflowDao = ready.database.workflowDao(),
                        workflowRevisionDao = ready.database.workflowRevisionDao(),
                    )
                    experienceRepository = LearnedExperienceRepository(ready.database.learnedExperienceDao())
                    proposalRepository = EvolutionProposalRepository(ready.database.evolutionProposalDao())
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
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { briefHistoryStore.load() }
            _uiState.update { it.copy(briefs = loaded) }
        }
    }

    // ---- 简报 ----

    /** 生成今日简报：优先 AI，无 Provider/Key/预算/API 错误/隐私阻断时降级本地模板。 */
    fun generateDaily() = generateBrief(BriefKind.DAILY)

    /** 生成本周简报：统计口径为本周一 0 点至今。 */
    fun generateWeekly() = generateBrief(BriefKind.WEEKLY)

    fun generateBrief(kind: BriefKind) {
        val ready = handle ?: return
        if (_uiState.value.briefBusy || _uiState.value.busy) return
        _uiState.update { it.copy(briefBusy = true, message = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                BriefAiService(
                    chatClient = container.chatClient,
                    providerRepository = ready.providers,
                    usage = ready.usage,
                    settings = ready.settings,
                    diagnostics = ready.diagnostics,
                    briefService = briefService,
                    memoryApiAccess = MemoryApiAccessPolicy(
                        memoryRepository = MemoryRepository(
                            candidateDao = ready.database.memoryCandidateDao(),
                            factDao = ready.database.memoryFactDao(),
                            evidenceDao = ready.database.memoryEvidenceDao(),
                            relationDao = ready.database.memoryRelationDao(),
                            entityDao = ready.database.memoryEntityDao(),
                            revisionDao = ready.database.memoryRevisionDao(),
                            embeddingDao = ready.database.memoryEmbeddingDao(),
                        ),
                        sourceRepository = ready.sources,
                        dataSourceConfig = ready.dataSourceConfig,
                    ),
                ).generate(kind, ready)
            }
            withContext(Dispatchers.IO) {
                briefHistoryStore.append(
                    BriefHistoryEntry(
                        kind = kind.name,
                        text = result.text,
                        source = result.source.name,
                        label = result.label,
                        createdAt = result.createdAt,
                    ),
                )
            }
            val briefs = withContext(Dispatchers.IO) { briefHistoryStore.load() }
            _uiState.update {
                it.copy(
                    briefBusy = false,
                    briefText = result.text,
                    briefSourceNote = result.label,
                    briefs = briefs,
                    message = if (result.source == BriefSource.AI) {
                        "简报已生成（AI）"
                    } else {
                        "简报已用本地模板生成（原因：${BriefAiPolicy.fallbackReason(result.errorCode ?: "")}）"
                    },
                )
            }
        }
    }

    fun clearBriefHistory() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { briefHistoryStore.clear() }
            _uiState.update { it.copy(briefs = emptyList(), message = "历史已清空") }
        }
    }

    // ---- 经验 / 常用指令 ----

    fun addExperience(title: String, content: String, kind: String) {
        val ready = handle ?: return
        val repo = experienceRepository ?: return
        if (_uiState.value.busy) return
        val error = LearningInputValidator.validate(title, content, kind)
        if (error != null) {
            _uiState.update { it.copy(message = "新增失败：$error", messageIsError = true) }
            return
        }
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val record = LearnedExperienceRecord(
                id = UUID.randomUUID().toString(),
                kind = kind,
                title = title.trim(),
                content = content.trim(),
                aliasesJson = null,
                scope = "GLOBAL",
                confidence = 1.0,
                status = ExperienceStatus.ACTIVE,
                sourceEvidenceJson = null,
                useCount = 0,
                successCount = 0,
                failureCount = 0,
                lastUsedAt = null,
                pinned = false,
                createdAt = now,
                updatedAt = now,
                version = 1,
                previousVersionId = null,
            )
            withContext(Dispatchers.IO) { repo.save(record) }
            container.notifyDataChanged()
            _uiState.update { it.copy(busy = false, message = "已新增${if (kind == ExperienceKind.INSTRUCTION) "常用指令" else "经验"}") }
            refreshAll(ready)
        }
    }

    /** P5：从已完成 Agent 任务历史生成经验候选（只生成 CANDIDATE，不自动启用）。 */
    fun generateExperienceCandidates() {
        val ready = handle ?: return
        val repo = experienceRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    ExperienceCandidateService(
                        taskDao = ready.database.agentTaskDao(),
                        stepDao = ready.database.agentStepDao(),
                        experienceRepository = repo,
                    ).generateFromTaskHistory()
                }
            }.getOrNull()
            if (result == null) {
                _uiState.update { it.copy(busy = false, message = "生成候选失败：无法读取任务历史", messageIsError = true) }
                return@launch
            }
            container.notifyDataChanged()
            refreshAll(ready)
            val message = when {
                result.matched == 0 -> "未发现重复模式：需要至少 3 个已完成、相同意图与工具顺序的任务。"
                result.created == 0 && result.refreshed == 0 -> "发现 ${result.matched} 个重复模式，但都已有用户裁决或已是最新候选，未覆盖。"
                else -> "已生成 ${result.created} 个新候选、刷新 ${result.refreshed} 个候选；需批准后才会用于 Chat 建议。"
            }
            _uiState.update { it.copy(busy = false, message = message, messageIsError = false) }
        }
    }

    fun approveExperience(id: String) {
        updateExperienceStatus(id, "已批准启用") { current, now -> ExperienceLifecycle.approve(current, now) }
    }

    fun enableExperience(id: String) {
        updateExperienceStatus(id, "已启用") { current, now -> ExperienceLifecycle.approve(current, now) }
    }

    fun disableExperience(id: String) {
        updateExperienceStatus(id, "已停用") { current, now -> ExperienceLifecycle.disable(current, now) }
    }

    private fun updateExperienceStatus(
        id: String,
        successMessage: String,
        transition: (LearnedExperienceRecord, Long) -> LearnedExperienceRecord,
    ) {
        val ready = handle ?: return
        val repo = experienceRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val current = withContext(Dispatchers.IO) { repo.get(id) }
            if (current == null) {
                _uiState.update { it.copy(busy = false, message = "经验不存在", messageIsError = true) }
                return@launch
            }
            withContext(Dispatchers.IO) {
                repo.save(transition(current, System.currentTimeMillis()))
            }
            container.notifyDataChanged()
            refreshAll(ready)
            _uiState.update { it.copy(busy = false, message = successMessage, messageIsError = false) }
        }
    }

    /** P5：编辑生成新版本；旧版本归档保留，候选编辑后仍为候选，不自动批准。 */
    fun editExperience(id: String, title: String, content: String) {
        val ready = handle ?: return
        val repo = experienceRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val current = withContext(Dispatchers.IO) { repo.get(id) }
            if (current == null) {
                _uiState.update { it.copy(busy = false, message = "编辑失败：经验不存在", messageIsError = true) }
                return@launch
            }
            val error = LearningInputValidator.validate(title, content, current.kind)
            if (error != null) {
                _uiState.update { it.copy(busy = false, message = "编辑失败：$error", messageIsError = true) }
                return@launch
            }
            val now = System.currentTimeMillis()
            val (archived, next) = ExperienceLifecycle.edit(current, UUID.randomUUID().toString(), title, content, now)
            withContext(Dispatchers.IO) {
                repo.save(archived)
                repo.save(next)
            }
            container.notifyDataChanged()
            refreshAll(ready)
            _uiState.update {
                it.copy(
                    busy = false,
                    message = "已保存为 v${next.version}；旧 v${current.version} 已归档，可用于回滚。",
                    messageIsError = false,
                )
            }
        }
    }

    /** P5：回滚到上一版本内容，生成新的 ACTIVE 版本；写入旧版本不会绕过编辑校验。 */
    fun rollbackExperience(id: String) {
        val ready = handle ?: return
        val repo = experienceRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val current = withContext(Dispatchers.IO) { repo.get(id) }
            if (current == null) {
                _uiState.update { it.copy(busy = false, message = "回滚失败：经验不存在", messageIsError = true) }
                return@launch
            }
            if (current.status == ExperienceStatus.ARCHIVED) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        message = "回滚失败：旧归档版本不可直接回滚，请对当前启用/停用版本操作。",
                        messageIsError = true,
                    )
                }
                return@launch
            }
            val previousId = current.previousVersionId
            if (previousId.isNullOrBlank()) {
                _uiState.update { it.copy(busy = false, message = "回滚失败：当前版本没有上一版本", messageIsError = true) }
                return@launch
            }
            val previous = withContext(Dispatchers.IO) { repo.get(previousId) }
            if (previous == null) {
                _uiState.update { it.copy(busy = false, message = "回滚失败：上一版本不存在", messageIsError = true) }
                return@launch
            }
            val error = LearningInputValidator.validate(previous.title, previous.content, previous.kind)
            if (error != null) {
                _uiState.update { it.copy(busy = false, message = "回滚失败：上一版本校验不通过（$error）", messageIsError = true) }
                return@launch
            }
            val now = System.currentTimeMillis()
            val (archived, next) = ExperienceLifecycle.rollback(current, previous, UUID.randomUUID().toString(), now)
            withContext(Dispatchers.IO) {
                repo.save(archived)
                repo.save(next)
            }
            container.notifyDataChanged()
            refreshAll(ready)
            _uiState.update {
                it.copy(
                    busy = false,
                    message = "已回滚到 v${previous.version} 的内容并生成 v${next.version}；回滚前版本保留可再次回滚。",
                    messageIsError = false,
                )
            }
        }
    }

    /** P5：删除当前经验及其 previousVersionId 历史链；重复模式仍存在时未来可重新生成候选。 */
    fun deleteExperience(id: String) {
        val ready = handle ?: return
        val repo = experienceRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            var cursor = withContext(Dispatchers.IO) { repo.get(id) }
            if (cursor == null) {
                _uiState.update { it.copy(busy = false, message = "删除失败：经验不存在", messageIsError = true) }
                return@launch
            }
            var deleted = 0
            val visited = HashSet<String>()
            while (cursor != null && visited.add(cursor.id)) {
                val current = cursor
                if (withContext(Dispatchers.IO) { repo.delete(current.id) }) deleted++
                cursor = current.previousVersionId?.takeIf { it.isNotBlank() }?.let { previousId ->
                    withContext(Dispatchers.IO) { repo.get(previousId) }
                }
            }
            container.notifyDataChanged()
            refreshAll(ready)
            _uiState.update {
                it.copy(
                    busy = false,
                    message = "已删除经验及 $deleted 个历史版本。",
                    messageIsError = false,
                )
            }
        }
    }

    // ---- 技能 ----

    fun importSkill(json: String) {
        val ready = handle ?: return
        val repo = skillRepository ?: return
        if (_uiState.value.busy) return
        val parsed = SkillImportParser.parse(json)
        if (parsed is SkillImportParser.Result.Rejected) {
            _uiState.update {
                it.copy(
                    message = "技能导入失败：${parsed.errors.joinToString("；").take(300)}",
                    messageIsError = true,
                )
            }
            return
        }
        val skill = parsed as SkillImportParser.Result.Parsed
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = withContext(Dispatchers.IO) { repo.getSkill(skill.skillId) }
            val record = SkillRecord(
                id = skill.skillId,
                name = skill.name,
                description = skill.description,
                currentVersion = skill.version,
                scope = skill.scope,
                state = existing?.state ?: SkillStateValue.DRAFT,
                enabled = existing?.enabled == true,
                riskLevel = "R1",
                source = skill.source,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
            val revision = SkillRevisionRecord(
                id = 0L,
                skillId = skill.skillId,
                version = skill.version,
                dslJson = skill.dslJson,
                state = SkillStateValue.DRAFT,
                createdBy = skill.createdBy,
                approvedBy = null,
                createdAt = now,
                approvedAt = null,
                testReportJson = null,
                changeReason = if (existing == null) "用户导入技能草稿" else "用户导入新版本",
            )
            withContext(Dispatchers.IO) {
                repo.saveSkill(record)
                repo.saveSkillRevision(revision)
            }
            container.notifyDataChanged()
            _uiState.update { it.copy(busy = false, message = "技能草稿已保存（状态 DRAFT，需手动启用）") }
            refreshAll(ready)
        }
    }

    /** 用户批准/启用：走 SkillLifecycle 状态链到 ACTIVE；任一非法转移即失败。 */
    fun enableSkill(id: String) {
        val ready = handle ?: return
        val repo = skillRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { enableSkillLocally(repo, id) }
            _uiState.update {
                it.copy(
                    busy = false,
                    message = outcome,
                    messageIsError = outcome.startsWith("ENABLE_FAILED"),
                )
            }
            if (!outcome.startsWith("ENABLE_FAILED")) container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    private suspend fun enableSkillLocally(repo: SkillRepository, id: String): String {
        val current = repo.getSkill(id) ?: return "ENABLE_FAILED:SKILL_NOT_FOUND"
        val dslJson = repo.getSkillRevision(id, current.currentVersion)?.dslJson?.takeIf { it.isNotBlank() }
            ?: return "ENABLE_FAILED:NO_DSL"
        // 1) 真实静态结构校验（字段白名单 / 步骤类型 / 白名单工具 ID，与 AgentToolIds 单一来源）。
        val parsed = SkillImportParser.parse(dslJson)
        if (parsed is SkillImportParser.Result.Rejected) {
            return "ENABLE_FAILED:STATIC_VALIDATION:" + parsed.errors.joinToString(",")
        }
        // 2) 核心 DSL 解析 + 工具可解析性 dry-run：只解析/校验，不调用任何真实副作用工具。
        val root = runCatching { Json.parseToJsonElement(dslJson).jsonObject }.getOrNull()
            ?: return "ENABLE_FAILED:DRY_RUN_PARSE"
        val skill = when (val r = SkillDslParser.parse(root)) {
            is SkillParseResult.Parsed -> r.skill
            is SkillParseResult.Rejected -> return "ENABLE_FAILED:DRY_RUN_PARSE:" + r.errors.joinToString(",")
        }
        val registry = buildCoreToolRegistry()
        val toolSteps = skill.steps.filter { it.type == SkillStepType.TOOL_CALL }
        toolSteps.forEach { step ->
            val toolId = step.toolId ?: return "ENABLE_FAILED:DRY_RUN_TOOL:missing"
            if (registry.resolve(toolId, step.toolVersion) == null) {
                return "ENABLE_FAILED:DRY_RUN_TOOL:$toolId"
            }
        }
        // 2.5) P5-C1：Mock 工具结果干跑 + 失败路径验证（不调用任何真实工具/副作用）。
        val dryRun = runCatching { SkillDryRun.run(skill, registry) }.getOrNull()
            ?: return "ENABLE_FAILED:DRY_RUN_CRASH"
        if (!dryRun.passed) {
            return "ENABLE_FAILED:DRY_RUN_FAILED:" + (dryRun.failure ?: "UNKNOWN")
        }
        // 3) 仅在静态校验与 dry-run 通过后，才推进生命周期到 ACTIVE。
        val from = runCatching { SkillState.valueOf(current.state) }.getOrDefault(SkillState.DRAFT)
        var state = from
        for (target in listOf(SkillState.VALIDATED, SkillState.DRY_RUN_PASSED, SkillState.APPROVED, SkillState.ACTIVE)) {
            when (SkillLifecycle.transition(state, target)) {
                is SkillTransition.Accepted -> state = target
                is SkillTransition.Rejected -> return "ENABLE_FAILED:ILLEGAL_${state.name}->${target.name}"
            }
        }
        val now = System.currentTimeMillis()
        val testReport =
            "{\"staticValidated\":true,\"dryRun\":{\"toolSteps\":${dryRun.toolSteps},\"toolsResolved\":true," +
                "\"branchSteps\":${dryRun.branchSteps},\"executedSteps\":${dryRun.executedStepCount}," +
                "\"approvalStopped\":${dryRun.approvalStopped},\"failurePathVerified\":${dryRun.failurePathVerified}}," +
                "\"at\":$now}"
        repo.saveSkill(current.copy(state = SkillStateValue.ACTIVE, enabled = true, updatedAt = now))
        repo.saveSkillRevision(
            SkillRevisionRecord(
                id = 0L,
                skillId = id,
                version = current.currentVersion,
                dslJson = dslJson,
                state = SkillStateValue.ACTIVE,
                createdBy = "user-enable",
                approvedBy = "user",
                createdAt = now,
                approvedAt = now,
                testReportJson = testReport,
                changeReason = "用户启用（静态校验+Mock 干跑+失败路径验证通过）",
            ),
        )
        return "已启用为 ACTIVE（静态校验 + Mock 工具干跑 + 失败路径验证通过）"
    }

    /** 回滚到上一版本：无历史明确失败，不假装成功。 */
    fun rollbackSkill(id: String) {
        val ready = handle ?: return
        val repo = skillRepository ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { rollbackSkillLocally(repo, id) }
            _uiState.update {
                it.copy(
                    busy = false,
                    message = outcome,
                    messageIsError = outcome.startsWith("ROLLBACK_FAILED"),
                )
            }
            if (!outcome.startsWith("ROLLBACK_FAILED")) container.notifyDataChanged()
            refreshAll(ready)
        }
    }

    private suspend fun rollbackSkillLocally(repo: SkillRepository, id: String): String {
        val current = repo.getSkill(id) ?: return "ROLLBACK_FAILED:SKILL_NOT_FOUND"
        val revisions = repo.listSkillRevisions(id)
        val decision = SkillRollbackPolicy.decide(revisions, current.currentVersion)
        return when (decision) {
            is SkillRollbackPolicy.Decision.Rejected -> "ROLLBACK_FAILED:${decision.code}"
            is SkillRollbackPolicy.Decision.Accepted -> {
                val target = decision.target
                val now = System.currentTimeMillis()
                repo.saveSkill(
                    current.copy(
                        currentVersion = target.version,
                        state = target.state.ifBlank { current.state },
                        updatedAt = now,
                    ),
                )
                repo.saveSkillRevision(
                    SkillRevisionRecord(
                        id = 0L,
                        skillId = id,
                        version = "${target.version}+rollback@$now",
                        dslJson = target.dslJson,
                        state = target.state,
                        createdBy = "user-rollback",
                        approvedBy = "user",
                        createdAt = now,
                        approvedAt = now,
                        testReportJson = null,
                        changeReason = "回滚到 ${target.version}",
                    ),
                )
                "已回滚到 ${target.version}"
            }
        }
    }

    // ---- 进化提案 ----

    fun createProposal(title: String, goal: String, problem: String, scope: String) {
        val ready = handle ?: return
        val repo = proposalRepository ?: return
        if (_uiState.value.busy) return
        if (title.isBlank()) {
            _uiState.update { it.copy(message = "提案标题不能为空", messageIsError = true) }
            return
        }
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val record = EvolutionProposalRecord(
                id = UUID.randomUUID().toString(),
                title = title.trim(),
                goal = goal.trim().takeIf { it.isNotBlank() },
                problem = problem.trim().takeIf { it.isNotBlank() },
                scope = scope.trim().takeIf { it.isNotBlank() },
                affectedModulesJson = null,
                testRequirements = null,
                risks = null,
                status = ProposalStatus.DRAFT,
                createdAt = now,
                updatedAt = now,
                approvedAt = null,
                decidedBy = null,
                resultSummary = null,
            )
            withContext(Dispatchers.IO) { repo.create(record) }
            container.notifyDataChanged()
            _uiState.update { it.copy(busy = false, message = "进化提案已创建（DRAFT）") }
            refreshAll(ready)
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null, messageIsError = false) }
    }

    private suspend fun refreshAll(ready: AppContainer.Bootstrapped) {
        val skillsRepo = skillRepository ?: return
        val experiencesRepo = experienceRepository ?: return
        val proposalsRepo = proposalRepository ?: return
        val snapshot = withContext(Dispatchers.IO) {
            val experiences = experiencesRepo.list(limit = 100).map { experienceUi(it) }
            val skills = skillsRepo.listSkills().map { skillUi(skillsRepo, it) }
            val proposals = proposalsRepo.list(limit = 50).map { proposalUi(it) }
            Snapshot(experiences, skills, proposals)
        }
        _uiState.update {
            it.copy(experiences = snapshot.experiences, skills = snapshot.skills, proposals = snapshot.proposals)
        }
    }

    private suspend fun skillUi(repo: SkillRepository, record: SkillRecord): SkillUi {
        val revisions = repo.listSkillRevisions(record.id)
        return SkillUi(
            id = record.id,
            name = record.name,
            description = record.description,
            currentVersion = record.currentVersion,
            state = record.state,
            enabled = record.enabled,
            riskLevel = record.riskLevel,
            source = record.source,
            revisionCount = revisions.size,
            latestVersion = revisions.lastOrNull()?.version,
        )
    }

    private fun experienceUi(record: LearnedExperienceRecord): ExperienceUi {
        val evidence = ExperienceEvidenceCodec.decode(record.sourceEvidenceJson)
        return ExperienceUi(
            id = record.id,
            kind = record.kind,
            title = record.title,
            content = record.content,
            status = record.status,
            useCount = record.useCount,
            successCount = record.successCount,
            failureCount = record.failureCount,
            confidence = record.confidence,
            pinned = record.pinned,
            updatedAt = record.updatedAt,
            scope = record.scope,
            version = record.version,
            previousVersionId = record.previousVersionId,
            createdAt = record.createdAt,
            lastUsedAt = record.lastUsedAt,
            aliases = ExperienceAliasCodec.decode(record.aliasesJson),
            occurrences = evidence?.occurrences ?: 0,
            toolIds = evidence?.toolIds.orEmpty(),
            requiresPerStepApproval = evidence?.requiresPerStepApproval ?: false,
        )
    }

    private fun proposalUi(record: EvolutionProposalRecord): ProposalUi = ProposalUi(
        id = record.id,
        title = record.title,
        goal = record.goal,
        problem = record.problem,
        scope = record.scope,
        status = record.status,
        createdAt = record.createdAt,
    )

    private data class Snapshot(
        val experiences: List<ExperienceUi>,
        val skills: List<SkillUi>,
        val proposals: List<ProposalUi>,
    )

    companion object {
        private const val BRIEF_HISTORY_FILE_NAME: String = "brief-history.json"
    }
}
