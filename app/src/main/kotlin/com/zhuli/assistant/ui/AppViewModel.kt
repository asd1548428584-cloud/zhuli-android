package com.zhuli.assistant.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zhuli.assistant.BuildConfig
import com.zhuli.assistant.capability.AppearanceCapabilityProvider
import com.zhuli.assistant.core.data.repository.SettingEntry
import com.zhuli.assistant.core.data.repository.SettingWriteResult
import com.zhuli.assistant.core.model.capability.CapabilityRecord
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticTokens
import com.zhuli.assistant.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ProbeState {
    data object Idle : ProbeState
    data object Running : ProbeState
    data class Succeeded(val sequence: Long) : ProbeState
    data class Failed(val code: String) : ProbeState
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
) {
    val themeValue: String
        get() = settings.firstOrNull { it.definition.id == AppearanceCapabilityProvider.THEME_ID }?.value
            ?: "SYSTEM"
}

class AppViewModel(private val container: AppContainer) : ViewModel() {
    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private var probeSequence: Long = 0L
    private var bootEventRecorded: Boolean = false

    init {
        bootstrap()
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
            val sequence = ++probeSequence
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
        }
    }

    private fun readyHandle(): AppContainer.Bootstrapped? =
        (container.current() as? AppContainer.BootOutcome.Ready)?.handle

    private suspend fun refreshSnapshot(handle: AppContainer.Bootstrapped) {
        val snapshot = withContext(Dispatchers.IO) {
            Snapshot(
                settings = handle.settings.entries(),
                capabilities = container.capabilityRegistry.snapshot(),
                diagnosticCount = handle.diagnostics.count(),
                recentDiagnostics = handle.diagnostics.recent(8),
            )
        }
        _uiState.update {
            it.copy(
                schemaVersion = handle.schemaVersion,
                settings = snapshot.settings,
                capabilities = snapshot.capabilities,
                diagnosticCount = snapshot.diagnosticCount,
                recentDiagnostics = snapshot.recentDiagnostics,
            )
        }
    }

    private data class Snapshot(
        val settings: List<SettingEntry>,
        val capabilities: List<CapabilityRecord>,
        val diagnosticCount: Int,
        val recentDiagnostics: List<DiagnosticEvent>,
    )
}
