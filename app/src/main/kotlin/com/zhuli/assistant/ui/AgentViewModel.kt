package com.zhuli.assistant.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zhuli.assistant.agent.AgentMessages
import com.zhuli.assistant.agent.AgentOutcome
import com.zhuli.assistant.agent.AgentRuntime
import com.zhuli.assistant.agent.safeArgSummary
import com.zhuli.assistant.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 任务视图（不含密钥；参数仅展示安全摘要）。 */
data class AgentTaskView(
    val id: String,
    val goal: String,
    val status: String,
    val steps: List<AgentStepView>,
    val lastErrorCode: String?,
    val pendingApprovalId: String?,
)

data class AgentStepView(
    val stepId: String,
    val title: String,
    val toolId: String,
    val status: String,
    val riskLevel: String,
    val inputSummary: String?,
    val outputSummary: String?,
    val errorCode: String?,
)

/** 待审批视图：工具名 + 安全参数摘要 + 风险等级；不显示密钥/敏感参数原文。 */
data class ApprovalView(
    val approvalId: String,
    val taskId: String,
    val stepId: String,
    val toolId: String,
    val toolName: String,
    val riskLevel: String,
    val argSummary: String,
    val expiresAt: Long,
)

data class AgentPlanPreview(
    val summary: String,
    val stepCount: Int,
)

data class AgentUiState(
    val loading: Boolean = true,
    val unavailableReason: String? = null,
    val goalInput: String = "",
    val busy: Boolean = false,
    val message: String? = null,
    val tasks: List<AgentTaskView> = emptyList(),
    val pendingApprovals: List<ApprovalView> = emptyList(),
    val planPreview: AgentPlanPreview? = null,
    val providerReady: Boolean = false,
)

/**
 * A7/A8 Agent 工作台 ViewModel：计划/执行/审批编排。
 * - 全部失败映射为固定码 + 中文文案，不把异常抛到 UI；
 * - 数据变更（container.revision）时自动刷新（非 busy）；
 * - 展示内容不含密钥；审批参数只显示安全摘要。
 */
class AgentViewModel(
    private val container: AppContainer,
    private val context: android.content.Context,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    private var runtime: AgentRuntime? = null

    init {
        viewModelScope.launch {
            when (val outcome = withContext(Dispatchers.IO) { container.bootstrap() }) {
                is AppContainer.BootOutcome.Blocked -> _uiState.update {
                    it.copy(loading = false, unavailableReason = outcome.code)
                }

                is AppContainer.BootOutcome.Ready -> {
                    runtime = AgentRuntime(container, outcome.handle, context)
                    refresh()
                    _uiState.update {
                        it.copy(
                            loading = false,
                            providerReady = providerReady(outcome.handle),
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            container.revision.collect {
                val rt = runtime ?: return@collect
                if (!_uiState.value.busy) refresh(rt)
            }
        }
    }

    fun updateGoal(text: String) {
        _uiState.update { it.copy(goalInput = text) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    /** 制定计划：模型调用 PLAN 用途 → 校验 → 落库；失败固定码。 */
    fun plan() {
        val rt = runtime ?: return
        val goal = _uiState.value.goalInput.trim()
        if (goal.isEmpty()) {
            _uiState.update { it.copy(message = AgentMessages.planError("MISSING_GOAL")) }
            return
        }
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { rt.planTask(goal) }
            _uiState.update { state ->
                state.copy(
                    busy = false,
                    message = when (outcome) {
                        is AgentOutcome.Planned -> "计划已生成（${outcome.stepCount} 步）：${outcome.summary}"
                        is AgentOutcome.WaitingApproval -> "计划已生成，等待执行"
                        is AgentOutcome.Completed -> "任务已完成"
                        is AgentOutcome.Rejected -> AgentMessages.planError(outcome.code)
                    },
                    planPreview = (outcome as? AgentOutcome.Planned)?.let {
                        AgentPlanPreview(summary = it.summary, stepCount = it.stepCount)
                    },
                )
            }
            refresh(rt)
        }
    }

    /** 执行任务：R0 直接执行；R2 暂停并生成审批。 */
    fun execute(taskId: String) {
        val rt = runtime ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { rt.executeTask(taskId) }
            _uiState.update { state ->
                state.copy(
                    busy = false,
                    message = when (outcome) {
                        is AgentOutcome.Planned -> AgentMessages.planError("TASK_NOT_EXECUTABLE")
                        is AgentOutcome.WaitingApproval -> "需要批准：${outcome.toolName}（批准后继续）"
                        is AgentOutcome.Completed -> "任务已完成"
                        is AgentOutcome.Rejected -> AgentMessages.planError(outcome.code)
                    },
                )
            }
            refresh(rt)
        }
    }

    /** 批准并继续：精确绑定校验通过后执行该步并继续剩余步骤。 */
    fun approve(approvalId: String) {
        val rt = runtime ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                rt.snapshot().pendingApprovals.firstOrNull { it.approvalId == approvalId }?.taskId?.let { taskId ->
                    rt.approveAndContinue(taskId, approvalId)
                } ?: AgentOutcome.Rejected("APPROVAL_NOT_FOUND")
            }
            _uiState.update { state ->
                state.copy(
                    busy = false,
                    message = when (outcome) {
                        is AgentOutcome.Planned -> AgentMessages.planError("TASK_NOT_EXECUTABLE")
                        is AgentOutcome.WaitingApproval -> "下一步仍需批准：${outcome.toolName}"
                        is AgentOutcome.Completed -> "任务已完成"
                        is AgentOutcome.Rejected -> AgentMessages.planError(outcome.code)
                    },
                )
            }
            refresh(rt)
        }
    }

    /** 拒绝审批：任务失败，不执行该步。 */
    fun deny(approvalId: String) {
        val rt = runtime ?: return
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                rt.snapshot().pendingApprovals.firstOrNull { it.approvalId == approvalId }?.taskId?.let { taskId ->
                    rt.denyApproval(taskId, approvalId)
                } ?: AgentOutcome.Rejected("APPROVAL_NOT_FOUND")
            }
            _uiState.update { state ->
                state.copy(
                    message = when {
                        outcome is AgentOutcome.Rejected && outcome.code == "DENIED" -> "已拒绝该操作，任务结束"
                        outcome is AgentOutcome.Rejected -> AgentMessages.planError(outcome.code)
                        else -> "已拒绝该操作，任务已更新"
                    },
                )
            }
            refresh(rt)
        }
    }

    fun cancel(taskId: String) {
        val rt = runtime ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { rt.cancelTask(taskId) }
            refresh(rt)
        }
    }

    fun refresh() {
        runtime?.let { refresh(it) }
    }

    private fun refresh(rt: AgentRuntime) {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) { rt.snapshot() }
            _uiState.update { state ->
                state.copy(
                    tasks = snapshot.tasks.map { task ->
                        AgentTaskView(
                            id = task.id,
                            goal = task.goal,
                            status = task.status.name,
                            steps = task.steps.map { step ->
                                AgentStepView(
                                    stepId = step.stepId,
                                    title = step.title ?: step.toolId ?: "步骤",
                                    toolId = step.toolId ?: "",
                                    status = step.status,
                                    riskLevel = stepRiskLevel(step.toolId),
                                    inputSummary = step.inputSummary,
                                    outputSummary = step.outputSummary,
                                    errorCode = step.errorCode,
                                )
                            },
                            lastErrorCode = task.lastErrorCode,
                            pendingApprovalId = snapshot.pendingApprovals
                                .firstOrNull { it.taskId == task.id }?.approvalId,
                        )
                    },
                    pendingApprovals = snapshot.pendingApprovals.map { approval ->
                        ApprovalView(
                            approvalId = approval.approvalId,
                            taskId = approval.taskId,
                            stepId = approval.stepId,
                            toolId = approval.toolId,
                            toolName = approval.toolName,
                            riskLevel = approval.riskLevel,
                            argSummary = approval.argSummary.ifBlank { safeArgSummary(emptyMap()) },
                            expiresAt = approval.expiresAt,
                        )
                    },
                )
            }
        }
    }

    private suspend fun providerReady(handle: AppContainer.Bootstrapped): Boolean {
        val config = handle.providers.active()
        val hasKey = if (config == null) {
            false
        } else {
            when (val key = handle.providers.apiKey(config.id)) {
                is com.zhuli.assistant.core.model.secret.SecretStoreOutcome.Ok -> !key.value.isNullOrBlank()
                is com.zhuli.assistant.core.model.secret.SecretStoreOutcome.Failed -> false
            }
        }
        return config != null && hasKey
    }
}

/** 步骤风险等级：注册表风险；未注册工具显示 R3（计划已校验，正常不会出现）。 */
fun stepRiskLevel(toolId: String?): String = when (toolId) {
    "search_memory", "list_reminders", "list_calendar" -> "R0"
    "create_reminder", "create_calendar_event", "delete_calendar_event" -> "R2"
    else -> "R3"
}
