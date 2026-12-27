package com.zhuli.assistant.ui.screens

import com.zhuli.assistant.ui.components.accessibleClickable

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.agent.AgentMessages
import com.zhuli.assistant.ui.AgentStepView
import com.zhuli.assistant.ui.AgentTaskView
import com.zhuli.assistant.ui.ApprovalView
import com.zhuli.assistant.ui.AgentUiState
import com.zhuli.assistant.ui.components.EmptyState
import com.zhuli.assistant.ui.theme.ZhuliDesign

/**
 * A7/A8 工作台 Agent 区域：任务与审批。
 * - 输入目标 → 制定计划（PLAN 用途出网）→ 执行（R0 直接 / R2 审批）；
 * - 审批卡明确提示：批准只对这一次具体参数生效，参数/工具版本变化会失效；
 * - 展示内容不含密钥；参数仅显示安全摘要。
 */
@Composable
fun AgentWorkbenchSection(
    state: AgentUiState,
    onGoalChange: (String) -> Unit,
    onPlan: () -> Unit,
    onExecute: (String) -> Unit,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRefresh: () -> Unit,
    onClearMessage: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Card(modifier = Modifier.fillMaxWidth().testTag("agent_section")) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("任务与审批（Agent）", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "输入目标后制定计划；只读步骤自动执行，写日历/提醒类步骤需你逐次批准。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                TextField(
                    value = state.goalInput,
                    onValueChange = onGoalChange,
                    modifier = Modifier.fillMaxWidth().testTag("agent_goal_input"),
                    label = { Text("例如：提醒我周五下午三点复盘，并把复盘加到日历") },
                    enabled = !state.busy,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = onPlan,
                        enabled = !state.busy && state.providerReady,
                        modifier = Modifier.testTag("agent_plan_button"),
                    ) {
                        Text(if (state.busy) "处理中…" else "制定计划")
                    }
                    Spacer(Modifier.width(8.dp))
                    if (state.busy) {
                        CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onRefresh, modifier = Modifier.testTag("agent_refresh_button")) {
                        Text("刷新")
                    }
                }
                if (!state.providerReady && !state.loading) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "尚未配置模型 Provider，请先到「设置」添加配置后再制定计划。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("agent_provider_hint"),
                    )
                }
                if (state.unavailableReason != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Agent 不可用：${state.unavailableReason}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                state.planPreview?.let { preview ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "计划概要：${preview.summary}（${preview.stepCount} 步）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("agent_plan_preview"),
                    )
                }
                state.message?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (message.startsWith("已拒绝") || message.contains("失败") || message.contains("无法") || message.contains("无效")) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier
                            .testTag("agent_message")
                            .padding(top = 4.dp)
                            .accessibleClickable(onClick = onClearMessage, onClickLabel = "清除消息"),
                    )
                }
            }
        }

        state.tasks.take(MAX_TASK_CARDS).forEach { task ->
            TaskCard(
                task = task,
                pendingApprovalId = task.pendingApprovalId,
                onExecute = onExecute,
                onCancel = onCancel,
            )
        }

        state.pendingApprovals.take(MAX_APPROVAL_CARDS).forEach { approval ->
            ApprovalCard(
                approval = approval,
                onApprove = onApprove,
                onDeny = onDeny,
            )
        }

        if (state.tasks.isEmpty() && state.pendingApprovals.isEmpty() && state.loading.not()) {
            Spacer(Modifier.height(8.dp))
            EmptyState(message = "暂无任务与待审批操作；输入目标后点「制定计划」开始。")
        }
    }
}

@Composable
private fun TaskCard(
    task: AgentTaskView,
    pendingApprovalId: String?,
    onExecute: (String) -> Unit,
    onCancel: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().testTag("agent_task_${task.id}")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    task.goal,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    AgentMessages.taskStatus(task.status),
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor(task.status),
                )
            }
            task.lastErrorCode?.let { code ->
                Spacer(Modifier.height(4.dp))
                Text(
                    "错误：$code",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("步骤：", style = MaterialTheme.typography.labelMedium)
            // 计划步骤数有硬上限（≤8），用普通 Column 避免嵌套滚动容器。
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                task.steps.forEach { step ->
                    StepLine(step = step, isPendingApproval = step.stepId == pendingApprovalId)
                }
            }
            Spacer(Modifier.height(8.dp))
            val executable = task.status == "READY"
            Row {
                Button(
                    onClick = { onExecute(task.id) },
                    enabled = executable && task.pendingApprovalId == null,
                    modifier = Modifier.testTag("agent_execute_${task.id}"),
                ) {
                    Text("执行")
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onCancel(task.id) }, modifier = Modifier.testTag("agent_cancel_${task.id}")) {
                    Text("取消任务")
                }
            }
        }
    }
}

@Composable
private fun StepLine(step: AgentStepView, isPendingApproval: Boolean) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${step.title}",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${AgentMessages.stepStatus(step.status)}${if (step.status == "PENDING") "" else " · "}${AgentMessages.riskLevel(step.riskLevel)}",
                style = MaterialTheme.typography.labelSmall,
                color = statusColor(step.status),
            )
        }
        step.inputSummary?.let { summary ->
            Text(
                "参数：$summary",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        step.outputSummary?.let { summary ->
            Text(
                "结果：$summary",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        step.errorCode?.let { code ->
            Text(
                "错误：$code",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (isPendingApproval) {
            Text(
                "等待你批准（批准后仅对本次参数生效）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ApprovalCard(approval: ApprovalView, onApprove: (String) -> Unit, onDeny: (String) -> Unit) {
    val expired = approval.expiresAt > 0L && approval.expiresAt <= System.currentTimeMillis()
    val expiryText = if (approval.expiresAt > 0L) {
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date(approval.expiresAt))
    } else {
        "—"
    }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("agent_approval_${approval.approvalId}"),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("待审批操作", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                "${approval.toolName}（${AgentMessages.riskLevel(approval.riskLevel)}）",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "参数：${approval.argSummary}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "批准只对这一次具体参数生效，参数或工具版本变化会失效。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (expired) "审批已过期（$expiryText），不会执行。" else "有效期至 $expiryText",
                style = MaterialTheme.typography.labelSmall,
                color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row {
                Button(
                    onClick = { onApprove(approval.approvalId) },
                    enabled = !expired,
                    modifier = Modifier.testTag("agent_approve_${approval.approvalId}"),
                ) {
                    Text("批准")
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { onDeny(approval.approvalId) },
                    enabled = !expired,
                    modifier = Modifier.testTag("agent_deny_${approval.approvalId}"),
                ) {
                    Text("拒绝")
                }
            }
        }
    }
}

@Composable
private fun statusColor(status: String): androidx.compose.ui.graphics.Color = when (status) {
    "SUCCEEDED", "COMPLETED", "READY" -> ZhuliDesign.Success
    "FAILED", "DENIED", "UNKNOWN" -> MaterialTheme.colorScheme.error
    "WAITING_APPROVAL" -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private const val MAX_TASK_CARDS: Int = 12
private const val MAX_APPROVAL_CARDS: Int = 12
