package com.zhuli.assistant.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zhuli.assistant.BuildConfig
import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.capability.AppearanceCapabilityProvider
import com.zhuli.assistant.core.ai.ConnectionTestResult
import com.zhuli.assistant.core.ai.ProviderConfig
import com.zhuli.assistant.core.data.repository.ProviderSaveResult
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
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import com.zhuli.assistant.di.AppContainer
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
) {
    val themeValue: String
        get() = settings.firstOrNull { it.definition.id == AppearanceCapabilityProvider.THEME_ID }?.value
            ?: "SYSTEM"
}

class AppViewModel(private val container: AppContainer) : ViewModel() {
    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private val probeSequence = AtomicLong(0L)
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
            if (result is SettingWriteResult.Accepted) container.notifyDataChanged()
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
            withContext(Dispatchers.IO) { handle.sources.softDelete(sourceId) }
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
            val sourceConfigs = handle.dataSourceConfig.all()
            val notificationRules = handle.notificationSources.all()
            val recentAudits = handle.outboundAudit.recent(8)
            val blockedAudits = handle.outboundAudit.blockedCount()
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
                sourceConfigs = sourceConfigs,
                notificationRules = notificationRules,
                recentAudits = recentAudits,
                blockedAuditCount = blockedAudits,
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
                sourceConfigs = snapshot.sourceConfigs,
                notificationRules = snapshot.notificationRules,
                recentAudits = snapshot.recentAudits,
                blockedAuditCount = snapshot.blockedAuditCount,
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
        val sourceConfigs: List<DataSourceConfigEntity>,
        val notificationRules: List<NotificationSourceRuleEntity>,
        val recentAudits: List<OutboundAuditEntity>,
        val blockedAuditCount: Int,
    )

    companion object {
        private const val MICROS_PER_YUAN: Long = 1_000_000L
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
