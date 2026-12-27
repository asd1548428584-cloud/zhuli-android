package com.zhuli.assistant.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zhuli.assistant.BuildConfig
import com.zhuli.assistant.background.AppJobHandlers
import com.zhuli.assistant.background.BackgroundScheduler
import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.capability.AppearanceCapabilityProvider
import com.zhuli.assistant.core.ai.ConnectionTestResult
import com.zhuli.assistant.core.ai.ProviderConfig
import com.zhuli.assistant.core.data.repository.ApprovalRepository
import com.zhuli.assistant.core.data.repository.BackgroundJobInput
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.JobStatus
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ParcelRepository
import com.zhuli.assistant.core.data.repository.SourceSyncStatusRepository
import com.zhuli.assistant.core.data.repository.ProviderSaveResult
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.data.repository.ReminderStatus
import com.zhuli.assistant.core.data.repository.SettingEntry
import com.zhuli.assistant.core.data.repository.SettingWriteResult
import com.zhuli.assistant.core.data.repository.SourceSummary
import com.zhuli.assistant.core.data.repository.UsageSummary
import com.zhuli.assistant.core.data.db.DataSourceConfigEntity
import com.zhuli.assistant.core.data.db.NotificationSourceRuleEntity
import com.zhuli.assistant.core.data.db.OutboundAuditEntity
import com.zhuli.assistant.core.model.capability.CapabilityRecord
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticTokens
import com.zhuli.assistant.core.model.inbox.InboxSourceState
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.inbox.InboxItemView
import com.zhuli.assistant.inbox.InboxProjection
import com.zhuli.assistant.inbox.InboxSourceSnapshot
import com.zhuli.assistant.platform.capture.DefaultPackageAllowlist

import com.zhuli.assistant.platform.capture.HealthConnectCapabilityProbe
import com.zhuli.assistant.source.InstalledAppInfo
import com.zhuli.assistant.source.SourceAccessManager
import com.zhuli.assistant.source.SourceAccessPolicy
import com.zhuli.assistant.source.SourceSyncService
import com.zhuli.assistant.ui.screens.sourceLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

sealed interface ProbeState {
    data object Idle : ProbeState
    data object Running : ProbeState
    data class Succeeded(val sequence: Long) : ProbeState
    data class Failed(val code: String) : ProbeState
}

data class ProviderUi(
    val configured: Boolean = false,
    val id: String = ProviderConfig.DEFAULT_ID,
    val displayName: String = "",
    val baseUrl: String = "",
    val modelId: String = "",
    val hasApiKey: Boolean = false,
    val inputPriceYuanPerMillion: String = "0",
    val outputPriceYuanPerMillion: String = "0",
)

data class ProviderForm(
    val displayName: String,
    val baseUrl: String,
    val modelId: String,
    val apiKey: String,
    val inputPriceYuanPerMillion: String,
    val outputPriceYuanPerMillion: String,
)

data class UsageUi(
    val todayCostMicros: Long = 0L,
    val monthCostMicros: Long = 0L,
    val todayRequests: Int = 0,
    val monthRequests: Int = 0,
    val totalRequests: Int = 0,
    val lastRequestAt: Long? = null,
    val lastRequestSuccess: Boolean? = null,
    val dailyLimitMicros: Long = 0L,
    val monthlyLimitMicros: Long = 0L,
)

data class TodayReminderUi(
    val title: String,
    val triggerAtMillis: Long,
    val status: String,
)

data class ParcelUi(
    val trackingNumber: String,
    val carrier: String,
    val latestStatus: String,
    val eventCount: Int,
    val updatedAtMillis: Long,
)

data class WorkbenchStatsUi(
    val jobPending: Int = 0,
    val jobRunning: Int = 0,
    val jobPaused: Int = 0,
    val jobRetryWait: Int = 0,
    val jobSucceeded: Int = 0,
    val jobFailed: Int = 0,
    val memoryActiveFacts: Int = 0,
    val pendingApprovals: Int = 0,
    val blockedOutbound: Int = 0,
) {
    val queueTotal: Int get() = jobPending + jobRunning + jobPaused + jobRetryWait
}

data class AppUiState(
    val booting: Boolean = true,
    val bootBlockedCode: String? = null,
    val schemaVersion: Int = 0,
    val settings: List<SettingEntry> = emptyList(),
    val capabilities: List<CapabilityRecord> = emptyList(),
    val diagnosticCount: Int = 0,
    val recentDiagnostics: List<DiagnosticEvent> = emptyList(),
    val probe: ProbeState = ProbeState.Idle,
    val actionMessage: String = "",
    val provider: ProviderUi = ProviderUi(),
    val providerMessage: String? = null,
    val providerBusy: Boolean = false,
    val providerSavedTick: Int = 0,
    val usage: UsageUi = UsageUi(),
    val chatRevision: Long = 0L,
    val sourceSummary: SourceSummary = SourceSummary(0, emptyMap(), null),
    val sourceConfigs: List<DataSourceConfigEntity> = emptyList(),
    val notificationRules: List<NotificationSourceRuleEntity> = emptyList(),
    val recentAudits: List<OutboundAuditEntity> = emptyList(),
    val blockedAuditCount: Int = 0,
    /** A19：工作台真实状态（队列/记忆/审批/出网阻断计数）。 */
    val workbench: WorkbenchStatsUi = WorkbenchStatsUi(),
    /** 来源授权状态（权限中心展示；key=SourceTypes.*，不含 Drawable/Context）。 */
    val sourceAccess: Map<String, SourceAccessPolicy.SourceAccessInfo> = emptyMap(),
    /** 是否有来源同步进行中（防重入）。 */
    val sourceSyncBusy: Boolean = false,
    /** 最近一次同步/授权操作的中文提示（固定文案，无正文）。 */
    val sourceSyncMessage: String? = null,
    /** P3：每个来源最近一次同步尝试/最近成功同步（持久化，重启后可恢复；只含码/计数/时间）。 */
    val sourceSyncStatuses: Map<String, com.zhuli.assistant.core.model.source.SourceSyncStatus> = emptyMap(),
    /** P3：基于真实采集来源、业务域 canonicalKey 与真实抽取任务状态组装的信息箱条目。 */
    val inboxItems: List<InboxItemView> = emptyList(),
    /** P3：最近一次信息箱操作的用户提示（固定中文短句，无正文）。 */
    val inboxMessage: String? = null,
    /** 今日提醒（真实提醒数据）。 */
    val todayReminders: List<TodayReminderUi> = emptyList(),
    /** 快递数据（真实采集归并结果）。 */
    val parcels: List<ParcelUi> = emptyList(),
    /** A37：Health Connect 能力状态（仅能力探测，中文短句；未接入/探测失败为空）。 */
    val healthAvailability: String = "",
) {
    val themeValue: String
        get() = settings.firstOrNull { it.definition.id == AppearanceCapabilityProvider.THEME_ID }?.value
            ?: "SYSTEM"
}

class AppViewModel(private val container: AppContainer) : ViewModel() {
    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private val probeSequence = AtomicLong(0L)
    private val sourceSyncInFlight = AtomicBoolean(false)
    private var bootEventRecorded: Boolean = false

    init {
        bootstrap()
        viewModelScope.launch {
            container.revision.collect { revision ->
                if (revision > 0) {
                    readyHandle()?.let { handle ->
                        refreshSnapshot(handle)
                        _uiState.update { it.copy(chatRevision = revision) }
                    }
                }
            }
        }
    }

    fun bootstrap() {
        viewModelScope.launch {
            _uiState.update { it.copy(booting = true, bootBlockedCode = null) }
            when (val outcome = withContext(Dispatchers.IO) { container.bootstrap() }) {
                is AppContainer.BootOutcome.Blocked -> {
                    _uiState.update { it.copy(booting = false, bootBlockedCode = outcome.code) }
                }

                is AppContainer.BootOutcome.Ready -> {
                    val handle = outcome.handle
                    withContext(Dispatchers.IO) {
                        if (!bootEventRecorded) {
                            handle.diagnostics.record(
                                severity = DiagnosticSeverity.INFO,
                                category = DiagnosticTokens.Category.APP,
                                code = DiagnosticTokens.Code.APP_STARTED,
                                attributes = mapOf(
                                    "build" to BuildConfig.VERSION_CODE.toString(),
                                    "schema" to handle.schemaVersion.toString(),
                                ),
                            )
                            bootEventRecorded = true
                        }
                        handle.dataSourceConfig.ensureDefaults()
                    }
                    refreshSnapshot(handle)
                    _uiState.update { it.copy(booting = false) }
                }
            }
        }
    }

    fun writeProbe() {
        val handle = readyHandle() ?: return
        if (_uiState.value.probe is ProbeState.Running) return
        viewModelScope.launch {
            _uiState.update { it.copy(probe = ProbeState.Running) }
            val sequence = probeSequence.incrementAndGet()
            val result = withContext(Dispatchers.IO) {
                val id = handle.diagnostics.record(
                    severity = DiagnosticSeverity.INFO,
                    category = DiagnosticTokens.Category.DEV,
                    code = DiagnosticTokens.Code.LOCAL_PROBE,
                    attributes = mapOf(
                        "probe" to sequence.toString(),
                        "build" to BuildConfig.VERSION_CODE.toString(),
                    ),
                )
                if (id == null) {
                    ProbeState.Failed("WRITE_FAILED")
                } else {
                    val latest = handle.diagnostics.recent(1).firstOrNull()
                    if (latest != null && latest.code == DiagnosticTokens.Code.LOCAL_PROBE &&
                        latest.attributes["probe"] == sequence.toString()
                    ) {
                        ProbeState.Succeeded(sequence)
                    } else {
                        ProbeState.Failed("READBACK_MISMATCH")
                    }
                }
            }
            _uiState.update { it.copy(probe = result) }
            refreshSnapshot(handle)
        }
    }

    fun setSetting(id: String, value: String) {
        val handle = readyHandle() ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val write = handle.settings.write(id, value, updatedBy = "USER")
                if (write is SettingWriteResult.Accepted) {
                    handle.diagnostics.record(
                        severity = DiagnosticSeverity.INFO,
                        category = DiagnosticTokens.Category.SETTINGS,
                        code = DiagnosticTokens.Code.SETTING_CHANGED,
                        attributes = mapOf("setting" to id),
                    )
                }
                write
            }
            val message = when (result) {
                is SettingWriteResult.Accepted -> ""
                is SettingWriteResult.Rejected -> "设置保存失败：${result.code}"
            }
            _uiState.update { it.copy(actionMessage = message) }
            refreshSnapshot(handle)
            if (result is SettingWriteResult.Accepted) {
                // P4：Embedding 模型变化后，旧空间向量不会再被当前检索使用；幂等入队重建。
                if (id == AppJobHandlers.EMBEDDING_MODEL_ID) {
                    withContext(Dispatchers.IO) { enqueueEmbeddingRebuild(handle, reason = "model-change") }
                }
                container.notifyDataChanged()
            }
        }
    }

    fun resetSetting(id: String) {
        val handle = readyHandle() ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val reset = handle.settings.reset(id)
                if (reset is SettingWriteResult.Accepted) {
                    handle.diagnostics.record(
                        severity = DiagnosticSeverity.INFO,
                        category = DiagnosticTokens.Category.SETTINGS,
                        code = DiagnosticTokens.Code.SETTING_RESET,
                        attributes = mapOf("setting" to id),
                    )
                }
                reset
            }
            val message = when (result) {
                is SettingWriteResult.Accepted -> ""
                is SettingWriteResult.Rejected -> "设置重置失败：${result.code}"
            }
            _uiState.update { it.copy(actionMessage = message) }
            refreshSnapshot(handle)
            if (result is SettingWriteResult.Accepted) container.notifyDataChanged()
        }
    }

    fun updateSourceConfig(sourceType: String, enabled: Boolean? = null, allowApi: Boolean? = null, retentionDays: Int? = null) {
        val handle = readyHandle() ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                enabled?.let { handle.dataSourceConfig.setEnabled(sourceType, it) }
                allowApi?.let { handle.dataSourceConfig.setApiAllowed(sourceType, it) }
                retentionDays?.let { handle.dataSourceConfig.setRetentionDays(sourceType, it) }
                handle.diagnostics.record(
                    severity = DiagnosticSeverity.INFO,
                    category = DiagnosticTokens.Category.SETTINGS,
                    code = DiagnosticTokens.Code.SETTING_CHANGED,
                    attributes = mapOf("setting" to "source.$sourceType"),
                )
            }
            refreshSnapshot(handle)
            container.notifyDataChanged()
        }
    }

    fun setNotificationPackageAllowed(packageName: String, appLabel: String?, enabled: Boolean) {
        val handle = readyHandle() ?: return
        val clean = packageName.trim()
        if (!PACKAGE_NAME.matches(clean)) {
            _uiState.update { it.copy(actionMessage = "包名格式无效") }
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                handle.notificationSources.setAllowed(clean, appLabel?.trim()?.takeIf { it.isNotEmpty() }, enabled)
            }
            refreshSnapshot(handle)
            container.notifyDataChanged()
        }
    }

    fun deleteSourceRecord(sourceId: String) {
        val handle = readyHandle() ?: return
        viewModelScope.launch {
            // softDelete 失败时不得误报成功，也不得做记忆级联。
            val deleted = withContext(Dispatchers.IO) { handle.sources.softDelete(sourceId) }
            if (!deleted) {
                _uiState.update { it.copy(inboxMessage = "删除失败：来源不存在或已删除。") }
                return@launch
            }
            // 来源删除成功后立即级联记忆（不等 30 天保留清理）：
            // 1) 该来源派生且证据全部失效的外部事实打墓碑，并同步删除其 Embedding；
            //    用户本人依据的事实按规则保留。
            // 2) 该来源派生的待审候选标为 REJECTED（rejectReason=SOURCE_GONE）。
            withContext(Dispatchers.IO) {
                val memoryRepo = MemoryRepository(
                    candidateDao = handle.database.memoryCandidateDao(),
                    factDao = handle.database.memoryFactDao(),
                    evidenceDao = handle.database.memoryEvidenceDao(),
                    relationDao = handle.database.memoryRelationDao(),
                    entityDao = handle.database.memoryEntityDao(),
                    revisionDao = handle.database.memoryRevisionDao(),
                    embeddingDao = handle.database.memoryEmbeddingDao(),
                )
                memoryRepo.tombstoneFactsWithGoneEvidence(setOf(sourceId))
                memoryRepo.rejectCandidatesFromSource(sourceId)
            }
            refreshSnapshot(handle)
            container.notifyDataChanged()
            _uiState.update {
                it.copy(inboxMessage = "已删除来源：正文已清空并保留墓碑，相关记忆证据已级联失效。")
            }
        }
    }

    /**
     * P3-C3：删除整条信息箱事件（该 canonicalKey 下的全部证据来源）。
     *
     * 每个来源走与 [deleteSourceRecord] 相同的路径：软删除（清正文、留墓碑）+ 记忆证据级联失效
     * + 来源派生的待审候选标 REJECTED。逐条独立，某条失败不误报整体成功；不做物理删除。
     */
    fun deleteInboxCanonical(canonicalKey: String) {
        val handle = readyHandle() ?: return
        val key = canonicalKey.trim()
        if (key.isEmpty()) return
        val ids = _uiState.value.inboxItems
            .firstOrNull { it.canonicalKey == key }
            ?.evidenceSourceIds
            .orEmpty()
            .filter { it.isNotBlank() }
            .distinct()
        if (ids.isEmpty()) {
            _uiState.update { it.copy(inboxMessage = "删除失败：未找到该信息箱条目的来源记录。") }
            return
        }
        viewModelScope.launch {
            val (deletedCount, failedCount) = withContext(Dispatchers.IO) {
                val memoryRepo = MemoryRepository(
                    candidateDao = handle.database.memoryCandidateDao(),
                    factDao = handle.database.memoryFactDao(),
                    evidenceDao = handle.database.memoryEvidenceDao(),
                    relationDao = handle.database.memoryRelationDao(),
                    entityDao = handle.database.memoryEntityDao(),
                    revisionDao = handle.database.memoryRevisionDao(),
                    embeddingDao = handle.database.memoryEmbeddingDao(),
                )
                var deleted = 0
                var failed = 0
                for (sourceId in ids) {
                    val ok = handle.sources.softDelete(sourceId)
                    if (!ok) {
                        failed++
                        continue
                    }
                    memoryRepo.tombstoneFactsWithGoneEvidence(setOf(sourceId))
                    memoryRepo.rejectCandidatesFromSource(sourceId)
                    deleted++
                }
                deleted to failed
            }
            refreshSnapshot(handle)
            container.notifyDataChanged()
            _uiState.update {
                it.copy(
                    inboxMessage = when {
                        deletedCount > 0 && failedCount == 0 ->
                            "已删除整条事件（$deletedCount 个来源）：正文已清空并保留墓碑，相关记忆证据已级联失效。"
                        deletedCount > 0 ->
                            "已删除整条事件中的 $deletedCount 个来源，另有 $failedCount 个来源删除失败。"
                        else -> "删除失败：来源不存在或已删除。"
                    },
                )
            }
        }
    }

    fun clearInboxMessage() {
        _uiState.update { it.copy(inboxMessage = null) }
    }

    /** P3：忽略信息箱条目（只改展示状态；保留原始来源、正文与记忆证据，可在“已忽略”中恢复）。 */
    fun ignoreInboxSources(ids: List<String>) {
        val handle = readyHandle() ?: return
        val clean = ids.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                handle.sources.setInboxState(clean, InboxSourceState.IGNORED)
            }
            refreshSnapshot(handle)
            _uiState.update {
                it.copy(
                    inboxMessage = if (updated > 0) {
                        "已忽略 $updated 个来源；原始数据与记忆证据保留，可在“已忽略”筛选里恢复显示。"
                    } else {
                        "忽略失败：来源不存在或已删除。"
                    },
                )
            }
        }
    }

    /** P3：恢复被忽略的信息箱来源展示（不自动重新调用模型；需要时再点“重新处理”）。 */
    fun restoreInboxSources(ids: List<String>) {
        val handle = readyHandle() ?: return
        val clean = ids.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                handle.sources.setInboxState(clean, InboxSourceState.ACTIVE)
            }
            refreshSnapshot(handle)
            _uiState.update {
                it.copy(
                    inboxMessage = if (updated > 0) {
                        "已恢复显示 $updated 个来源。"
                    } else {
                        "恢复失败：来源不存在或已删除。"
                    },
                )
            }
        }
    }

    /**
     * P3：重新处理信息箱来源。
     *
     * - 只允许：CHAT（用户主动输入）或来源已启用且明确允许云端处理；
     * - 先恢复信息箱 ACTIVE，再为每个来源入队新的 BATCH_ANALYZE（dedupeKey 带一次性后缀，不复用旧任务）；
     * - 真正是否出网仍由 MemoryExtractionAccessPolicy 在抽取前逐次校验；
     * - 支持 [context] 只为立即 kick WorkManager；不保存到 ViewModel 状态。
     */
    fun reprocessInboxSources(ids: List<String>, context: Context) {
        val handle = readyHandle() ?: return
        val clean = ids.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val (enqueued, eligible) = withContext(Dispatchers.IO) {
                val rows = clean.mapNotNull { handle.sources.get(it) }.filter { it.deletedAt == null }
                val allowed = rows.filter { row ->
                    row.sourceType.equals("CHAT", ignoreCase = true) || runCatching {
                        val config = handle.dataSourceConfig.get(row.sourceType)
                        config != null && config.enabled && config.allowApiProcessing
                    }.getOrDefault(false)
                }
                if (allowed.isEmpty()) return@withContext 0 to 0
                handle.sources.setInboxState(allowed.map { it.id }, InboxSourceState.ACTIVE)
                val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
                var count = 0
                for (row in allowed) {
                    val jobId = jobs.enqueue(
                        BackgroundJobInput(
                            jobType = JobType.BATCH_ANALYZE,
                            notBefore = System.currentTimeMillis(),
                            priority = 1,
                            dedupeKey = "extract:${row.id}:reprocess:${UUID.randomUUID()}",
                            payloadJson = row.id,
                        ),
                    )
                    if (jobId != null) count++
                }
                count to allowed.size
            }
            if (enqueued > 0) {
                refreshSnapshot(handle)
                container.notifyDataChanged()
                BackgroundScheduler.scheduleImmediate(context)
            }
            val skipped = clean.size - enqueued
            _uiState.update {
                it.copy(
                    inboxMessage = if (enqueued > 0) {
                        buildString {
                            append("已重新入队 $enqueued 条来源处理任务")
                            if (eligible > enqueued) append("；另有 ${eligible - enqueued} 条入队失败")
                            if (skipped > eligible) {
                                append("；${skipped - eligible} 条来源未启用/未允许云端处理或已删除，已跳过")
                            }
                            append("。处理完成后状态会自动更新；是否出网仍由抽取前权限校验决定。")
                        }
                    } else {
                        "无法重新处理：来源不存在、未启用或未允许云端处理。请先在「数据与权限」开启来源与云端处理。"
                    },
                )
            }
        }
    }

    /**
     * 刷新所有来源的授权状态（权限中心数据）。由 UI 在进入页面/返回前台/手动刷新时调用；
     * 内部走 IO，不保存 Context/Drawable。
     */
    fun refreshSourceAccess(context: Context) {
        val handle = readyHandle() ?: return
        viewModelScope.launch {
            val infos = withContext(Dispatchers.IO) { SourceAccessManager.hubInfos(context) }
            _uiState.update { it.copy(sourceAccess = infos.associate { info -> info.sourceType to info }) }
        }
    }

    /**
     * 立即同步单个来源。固定结果码→中文短句；完成后 refreshSnapshot + notifyDataChanged。
     * sourceSyncBusy 防重入（同步全部时逐个调用，不走这里的防重入）。
     */
    fun syncSource(context: Context, sourceType: String) {
        val handle = readyHandle() ?: return
        if (_uiState.value.sourceSyncBusy) return
        if (!sourceSyncInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            _uiState.update { it.copy(sourceSyncBusy = true, sourceSyncMessage = null) }
            val outcome = withContext(Dispatchers.IO) {
                val result = SourceSyncService(context, handle).sync(sourceType)
                SourceSyncStatusRepository(handle.database.settingsDao()).record(
                    sourceType = sourceType,
                    code = result.code,
                    created = result.created,
                    success = com.zhuli.assistant.core.model.source.SourceSyncStatusCodec.isSuccessCode(result.code),
                )
                result
            }
            _uiState.update {
                it.copy(
                    sourceSyncBusy = false,
                    sourceSyncMessage = outcome.label ?: SourceAccessPolicy.outcomeMessage(outcome.code, outcome.created),
                )
            }
            sourceSyncInFlight.set(false)
            refreshSnapshot(handle)
            container.notifyDataChanged()
        }
    }

    /**
     * 同步全部已开启且 READY 的来源（仅批量可同步类型）。结果合并为一条中文提示。
     */
    fun syncAllEnabledSources(context: Context) {
        val handle = readyHandle() ?: return
        if (_uiState.value.sourceSyncBusy) return
        if (!sourceSyncInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            _uiState.update { it.copy(sourceSyncBusy = true, sourceSyncMessage = null) }
            val targets = _uiState.value.sourceConfigs
                .filter { it.enabled }
                .map { it.sourceType }
                .filter { SourceAccessPolicy.isBatchSyncable(it) }
                .filter { (_uiState.value.sourceAccess[it]?.state == SourceAccessPolicy.SourceAccessState.READY) }
            val service = SourceSyncService(context, handle)
            val statusRepository = SourceSyncStatusRepository(handle.database.settingsDao())
            var created = 0
            val skippedTypes = mutableListOf<String>()
            for (type in targets) {
                val outcome = service.sync(type)
                statusRepository.record(
                    sourceType = type,
                    code = outcome.code,
                    created = outcome.created,
                    success = com.zhuli.assistant.core.model.source.SourceSyncStatusCodec.isSuccessCode(outcome.code),
                )
                created += outcome.created
                if (outcome.code != SourceAccessPolicy.SyncCodes.SYNC_OK && outcome.code != SourceAccessPolicy.SyncCodes.SYNC_EMPTY) {
                    skippedTypes += sourceLabel(type)
                }
            }
            val message = buildString {
                append("已同步 ${targets.size} 个来源")
                if (targets.isEmpty()) append("（没有已开启的可同步来源）") else append("：入库 $created 条")
                if (skippedTypes.isNotEmpty()) append("；未就绪：${skippedTypes.joinToString("、")}")
            }
            _uiState.update { it.copy(sourceSyncBusy = false, sourceSyncMessage = message) }
            sourceSyncInFlight.set(false)
            refreshSnapshot(handle)
            container.notifyDataChanged()
        }
    }

    /**
     * 通知白名单 seed：已安装应用列表由 UI（InstalledAppsProvider）加载后传入。
     * - 规则表为空：为默认白名单（DefaultPackageAllowlist.DEFAULT_PACKAGES）命中的应用写 enabled=true 规则；
     * - 已有规则：只补写缺失的新安装应用（enabled=false，默认保守）。
     * 完成后 refreshSnapshot + notifyDataChanged（容器刷新 CaptureRuntime 白名单）。
     */
    fun seedNotificationRules(apps: List<InstalledAppInfo>) {
        val handle = readyHandle() ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val existing = handle.notificationSources.all()
                val existingPackages = existing.map { it.packageName }.toSet()
                for (app in apps) {
                    if (app.packageName in existingPackages) continue
                    val enabled = DefaultPackageAllowlist.isAllowed(app.packageName)
                    handle.notificationSources.setAllowed(app.packageName, app.label, enabled)
                }
            }
            refreshSnapshot(handle)
            container.notifyDataChanged()
        }
    }

    fun saveProvider(form: ProviderForm) {
        val handle = readyHandle() ?: return
        if (_uiState.value.providerBusy) return
        val inputPrice = parseYuanPerMillionToMicros(form.inputPriceYuanPerMillion)
        val outputPrice = parseYuanPerMillionToMicros(form.outputPriceYuanPerMillion)
        if (inputPrice == null || outputPrice == null) {
            _uiState.update { it.copy(providerMessage = "价格格式无效：请输入非负的「元 / 百万 token」数字") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(providerBusy = true, providerMessage = null) }
            val config = ProviderConfig(
                id = ProviderConfig.DEFAULT_ID,
                displayName = form.displayName,
                baseUrl = form.baseUrl,
                modelId = form.modelId,
                enabled = true,
                inputPriceMicrosPerMillionTokens = inputPrice,
                outputPriceMicrosPerMillionTokens = outputPrice,
            )
            val result = withContext(Dispatchers.IO) {
                val saved = handle.providers.save(config, form.apiKey)
                if (saved is ProviderSaveResult.Accepted) {
                    handle.diagnostics.record(
                        severity = DiagnosticSeverity.INFO,
                        category = DiagnosticTokens.Category.AI,
                        code = DiagnosticTokens.Code.PROVIDER_SAVED,
                        attributes = mapOf("provider" to saved.config.id),
                    )
                    // P4：Provider/模型变化可能改变 Embedding 空间；入队重建，已有当前空间向量时由维护任务去重。
                    enqueueEmbeddingRebuild(handle, reason = "provider-saved")
                }
                saved
            }
            val message = when (result) {
                is ProviderSaveResult.Accepted -> "已保存：API Key 已加密存入 SecretStore，配置表不含密钥"
                is ProviderSaveResult.Rejected -> "保存失败：${result.code}"
            }
            _uiState.update {
                it.copy(
                    providerBusy = false,
                    providerMessage = message,
                    providerSavedTick = if (result is ProviderSaveResult.Accepted) it.providerSavedTick + 1 else it.providerSavedTick,
                )
            }
            refreshSnapshot(handle)
            if (result is ProviderSaveResult.Accepted) container.notifyDataChanged()
        }
    }

    /**
     * P4：Embedding 空间可能变化时（Provider 保存 / embedding.model_id 设置变化），
     * 幂等入队一次重建任务并立即触发后台处理。10 分钟时间桶内重复触发只保留一条；
     * 不传密钥/正文，handler 自己按当前设置与 Provider 重建当前空间向量。
     */
    private suspend fun enqueueEmbeddingRebuild(handle: AppContainer.Bootstrapped, reason: String) {
        runCatching {
            val embeddingModel = handle.settings.read(AppJobHandlers.EMBEDDING_MODEL_ID)?.trim().orEmpty()
            val activeModel = runCatching { handle.providers.active()?.modelId }.getOrNull().orEmpty()
            val space = embeddingModel.ifEmpty { activeModel }.ifEmpty { "default" }
            val bucket = System.currentTimeMillis() / EMBEDDING_REBUILD_BUCKET_MILLIS
            BackgroundJobRepository(handle.database.backgroundJobDao()).enqueue(
                BackgroundJobInput(
                    jobType = JobType.EMBEDDING_REBUILD,
                    notBefore = System.currentTimeMillis(),
                    priority = 8,
                    dedupeKey = "embedding-rebuild:$reason:$space:$bucket",
                ),
            )
            runCatching { BackgroundScheduler.scheduleImmediate(container.appContext()) }
        }
    }

    fun testProvider() {
        val handle = readyHandle() ?: return
        if (_uiState.value.providerBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(providerBusy = true, providerMessage = "正在测试已保存的配置…") }
            val message = withContext(Dispatchers.IO) {
                val config = handle.providers.active()
                    ?: return@withContext "连接失败：PROVIDER_NOT_CONFIGURED"
                val key = when (val outcome = handle.providers.apiKey(config.id)) {
                    is SecretStoreOutcome.Ok -> outcome.value
                    is SecretStoreOutcome.Failed -> null
                }
                if (key.isNullOrBlank()) return@withContext "连接失败：API_KEY_MISSING"
                when (val result = container.chatClient.testConnection(config, key)) {
                    is ConnectionTestResult.Success -> {
                        handle.diagnostics.record(
                            severity = DiagnosticSeverity.INFO,
                            category = DiagnosticTokens.Category.AI,
                            code = DiagnosticTokens.Code.PROVIDER_TEST_OK,
                            attributes = mapOf("provider" to config.id),
                        )
                        if (result.modelCount != null) "连接成功：/models 返回 ${result.modelCount} 个模型" else "连接成功"
                    }

                    is ConnectionTestResult.Failure -> {
                        handle.diagnostics.record(
                            severity = DiagnosticSeverity.WARN,
                            category = DiagnosticTokens.Category.AI,
                            code = DiagnosticTokens.Code.PROVIDER_TEST_FAILED,
                            attributes = mapOf("provider" to config.id, "error" to result.error.kind.name),
                        )
                        "连接失败：${result.error.kind.name}${result.error.httpStatus?.let { " (HTTP $it)" } ?: ""}"
                    }
                }
            }
            _uiState.update { it.copy(providerBusy = false, providerMessage = message) }
            refreshSnapshot(handle)
            container.notifyDataChanged()
        }
    }

    /** ChatViewModel 完成一次请求后调用，让工作台的用量数字刷新。 */
    fun noteChatFinished() {
        readyHandle()?.let { handle ->
            viewModelScope.launch { refreshSnapshot(handle) }
        }
    }

    private fun readyHandle(): AppContainer.Bootstrapped? =
        (container.current() as? AppContainer.BootOutcome.Ready)?.handle

    private suspend fun refreshSnapshot(handle: AppContainer.Bootstrapped) {
        val snapshot = withContext(Dispatchers.IO) {
            val entries = handle.settings.entries()
            val active = handle.providers.active() ?: handle.providers.all().firstOrNull()
            val hasKey = if (active == null) {
                false
            } else {
                when (val key = handle.providers.apiKey(active.id)) {
                    is SecretStoreOutcome.Ok -> !key.value.isNullOrEmpty()
                    is SecretStoreOutcome.Failed -> false
                }
            }
            val summary = handle.usage.summary()
            val lastUsage = handle.usage.recent(1).firstOrNull()
            val sourceSummary = handle.sources.summary()
            val inboxItems = try {
                val rows = handle.sources.recent(INBOX_LOAD_LIMIT)
                val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
                    .recentByJobType(JobType.BATCH_ANALYZE, INBOX_JOB_LOOKBACK)
                val latestStatusBySource = jobs
                    .filter { !it.payloadJson.isNullOrBlank() }
                    .groupBy { it.payloadJson!! }
                    .mapValues { (_, perSource) -> perSource.maxByOrNull { it.createdAt }?.status }
                InboxProjection.build(
                    rows.map { row ->
                        InboxSourceSnapshot(
                            sourceId = row.id,
                            sourceType = row.sourceType,
                            sourceRef = row.sourceRef,
                            sourceKey = row.sourceKey,
                            capturedAt = row.capturedAt,
                            contentText = row.contentText,
                            title = row.title,
                            originPackage = row.originPackage,
                            metadataJson = row.metadataJson,
                            inboxState = row.inboxState,
                            latestExtractionJobStatus = latestStatusBySource[row.id],
                        )
                    },
                )
            } catch (_: Exception) {
                emptyList()
            }
            val todayReminders = try {
                val repo = ReminderRepository(handle.database.reminderDao())
                val calendar = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, 0)
                    set(java.util.Calendar.MINUTE, 0)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }
                val todayStart = calendar.timeInMillis
                val todayEnd = todayStart + 24L * 60L * 60L * 1000L
                val pending = repo.list(ReminderStatus.PENDING)
                val firedToday = repo.list(ReminderStatus.FIRED)
                    .filter { it.triggerAt in todayStart until todayEnd }
                val inToday = (pending + firedToday)
                    .filter { it.triggerAt in todayStart until todayEnd }
                val source = if (inToday.isNotEmpty()) inToday else pending
                source
                    .sortedBy { it.triggerAt }
                    .take(20)
                    .map { TodayReminderUi(title = it.title, triggerAtMillis = it.triggerAt, status = it.status) }
            } catch (_: Exception) {
                emptyList()
            }
            val parcels = try {
                ParcelRepository(handle.database.parcelDao()).recent(20).map { row ->
                    ParcelUi(
                        trackingNumber = row.trackingNumber,
                        carrier = row.carrier,
                        latestStatus = row.latestStatus,
                        eventCount = row.eventCount,
                        updatedAtMillis = row.updatedAt,
                    )
                }
            } catch (_: Exception) {
                emptyList()
            }
            val sourceConfigs = handle.dataSourceConfig.all()
            val sourceSyncStatuses = SourceSyncStatusRepository(handle.database.settingsDao())
                .all(sourceConfigs.map { it.sourceType })
            val notificationRules = handle.notificationSources.all()
            val recentAudits = handle.outboundAudit.recent(8)
            val blockedAudits = handle.outboundAudit.blockedCount()
            val healthAvailability = try {
                HealthConnectCapabilityProbe.statusText(
                    HealthConnectCapabilityProbe.probeFromContext(container.appContext()),
                )
            } catch (_: Exception) {
                ""
            }
            val jobCounts = BackgroundJobRepository(handle.database.backgroundJobDao()).countsByStatus()
            val memoryActiveFacts = MemoryRepository(
                candidateDao = handle.database.memoryCandidateDao(),
                factDao = handle.database.memoryFactDao(),
                evidenceDao = handle.database.memoryEvidenceDao(),
                relationDao = handle.database.memoryRelationDao(),
                entityDao = handle.database.memoryEntityDao(),
                revisionDao = handle.database.memoryRevisionDao(),
                embeddingDao = handle.database.memoryEmbeddingDao(),
            ).getFacts(includeInactive = false, limit = 1000).size
            val pendingApprovals = ApprovalRepository(handle.database.approvalDao()).listPending().size
            val workbench = WorkbenchStatsUi(
                jobPending = jobCounts[JobStatus.PENDING] ?: 0,
                jobRunning = jobCounts[JobStatus.RUNNING] ?: 0,
                jobPaused = jobCounts[JobStatus.PAUSED] ?: 0,
                jobRetryWait = jobCounts[JobStatus.RETRY_WAIT] ?: 0,
                jobSucceeded = jobCounts[JobStatus.SUCCEEDED] ?: 0,
                jobFailed = jobCounts[JobStatus.FAILED] ?: 0,
                memoryActiveFacts = memoryActiveFacts,
                pendingApprovals = pendingApprovals,
                blockedOutbound = blockedAudits,
            )
            val provider = if (active == null) {
                ProviderUi()
            } else {
                ProviderUi(
                    configured = true,
                    id = active.id,
                    displayName = active.displayName,
                    baseUrl = active.baseUrl,
                    modelId = active.modelId,
                    hasApiKey = hasKey,
                    inputPriceYuanPerMillion = microsToYuanText(active.inputPriceMicrosPerMillionTokens),
                    outputPriceYuanPerMillion = microsToYuanText(active.outputPriceMicrosPerMillionTokens),
                )
            }
            Snapshot(
                settings = entries,
                capabilities = container.capabilityRegistry.snapshot(),
                diagnosticCount = handle.diagnostics.count(),
                recentDiagnostics = handle.diagnostics.recent(8),
                provider = provider,
                usage = UsageUi(
                    todayCostMicros = summary.todayCostMicros,
                    monthCostMicros = summary.monthCostMicros,
                    todayRequests = summary.todayRequests,
                    monthRequests = summary.monthRequests,
                    totalRequests = summary.totalRequests,
                    lastRequestAt = lastUsage?.requestedAt,
                    lastRequestSuccess = lastUsage?.success,
                    dailyLimitMicros = entries.firstOrNull { it.definition.id == AiCapabilityProvider.DAILY_LIMIT_ID }
                        ?.value?.toLongOrNull() ?: 0L,
                    monthlyLimitMicros = entries.firstOrNull { it.definition.id == AiCapabilityProvider.MONTHLY_LIMIT_ID }
                        ?.value?.toLongOrNull() ?: 0L,
                ),
                sourceSummary = sourceSummary,
                inboxItems = inboxItems,
                todayReminders = todayReminders,
                parcels = parcels,
                sourceConfigs = sourceConfigs,
                sourceSyncStatuses = sourceSyncStatuses,
                notificationRules = notificationRules,
                recentAudits = recentAudits,
                blockedAuditCount = blockedAudits,
                workbench = workbench,
                healthAvailability = healthAvailability,
            )
        }
        _uiState.update {
            it.copy(
                schemaVersion = handle.schemaVersion,
                settings = snapshot.settings,
                capabilities = snapshot.capabilities,
                diagnosticCount = snapshot.diagnosticCount,
                recentDiagnostics = snapshot.recentDiagnostics,
                provider = snapshot.provider,
                usage = snapshot.usage,
                sourceSummary = snapshot.sourceSummary,
                inboxItems = snapshot.inboxItems,
                todayReminders = snapshot.todayReminders,
                parcels = snapshot.parcels,
                sourceConfigs = snapshot.sourceConfigs,
                sourceSyncStatuses = snapshot.sourceSyncStatuses,
                notificationRules = snapshot.notificationRules,
                recentAudits = snapshot.recentAudits,
                blockedAuditCount = snapshot.blockedAuditCount,
                workbench = snapshot.workbench,
                healthAvailability = snapshot.healthAvailability,
            )
        }
    }

    private data class Snapshot(
        val settings: List<SettingEntry>,
        val capabilities: List<CapabilityRecord>,
        val diagnosticCount: Int,
        val recentDiagnostics: List<DiagnosticEvent>,
        val provider: ProviderUi,
        val usage: UsageUi,
        val sourceSummary: SourceSummary,
        val inboxItems: List<InboxItemView>,
        val todayReminders: List<TodayReminderUi>,
        val parcels: List<ParcelUi>,
        val sourceConfigs: List<DataSourceConfigEntity>,
        val sourceSyncStatuses: Map<String, com.zhuli.assistant.core.model.source.SourceSyncStatus>,
        val notificationRules: List<NotificationSourceRuleEntity>,
        val recentAudits: List<OutboundAuditEntity>,
        val blockedAuditCount: Int,
        val workbench: WorkbenchStatsUi,
        val healthAvailability: String,
    )

    companion object {
        private const val INBOX_LOAD_LIMIT: Int = 200
        private const val INBOX_JOB_LOOKBACK: Int = 500
        private const val MICROS_PER_YUAN: Long = 1_000_000L
        /** P4：Embedding 重建入队的幂等时间桶（同一空间 10 分钟内只入队一次）。 */
        private const val EMBEDDING_REBUILD_BUCKET_MILLIS: Long = 10 * 60_000L
        private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        /** "元 / 百万 token" → "微元 / 百万 token"。null 表示格式非法。 */
        fun parseYuanPerMillionToMicros(text: String): Long? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            return try {
                val yuan = BigDecimal(trimmed)
                if (yuan.signum() < 0 || yuan > BigDecimal("1000000")) return null
                yuan.multiply(BigDecimal.valueOf(MICROS_PER_YUAN)).setScale(0, RoundingMode.HALF_UP).toLong()
            } catch (_: Exception) {
                null
            }
        }

        fun microsToYuanText(micros: Long): String {
            if (micros == 0L) return "0"
            return BigDecimal.valueOf(micros).divide(BigDecimal.valueOf(MICROS_PER_YUAN))
                .stripTrailingZeros().toPlainString()
        }

        fun microsToYuanDisplay(micros: Long): String =
            String.format(Locale.US, "¥%.4f", micros.toDouble() / MICROS_PER_YUAN)
    }
}
