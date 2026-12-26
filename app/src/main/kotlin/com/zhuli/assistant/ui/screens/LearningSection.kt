package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.core.data.repository.ExperienceKind
import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.learning.BriefHistoryEntry
import com.zhuli.assistant.ui.ExperienceUi
import com.zhuli.assistant.ui.LearningUiState
import com.zhuli.assistant.ui.LearningViewModel
import com.zhuli.assistant.ui.ProposalUi
import com.zhuli.assistant.ui.SkillUi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A9/A10 学习接入区（自包含容器获取；供设置页插入）。
 * 简报（AI 生成/本地降级/历史）、经验/常用指令、技能草稿/版本/回滚、进化提案；不自动批准高风险技能。
 */
@Composable
fun LearningSection() {
    val context = LocalContext.current
    val app = context.applicationContext as ZhuliApplication
    val vm: LearningViewModel = viewModel { LearningViewModel(app.container, app.filesDir) }
    val state by vm.uiState.collectAsStateWithLifecycle()

    Card(modifier = Modifier.fillMaxWidth().testTag("learning_section")) {
        Column(
            modifier = Modifier.padding(16.dp),
        ) {
            Text("简报、经验与技能（A9/A10）", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            BriefCard(vm, state)
            ExperienceCard(vm, state)
            SkillCard(vm, state)
            ProposalCard(vm, state)
            state.message?.let { message ->
                Text(
                    message,
                    color = if (state.messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("learning_message").padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun BriefCard(vm: LearningViewModel, state: LearningUiState) {
    Text("今日 / 本周简报", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    Text(
        "优先调用 API 生成；未配置 API、离线、预算限制或出网阻断时自动使用本地模板，并标注原因。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = vm::generateDaily,
            enabled = !state.briefBusy && !state.busy,
            modifier = Modifier.weight(1f).testTag("learning_brief_daily_button"),
        ) {
            Text(if (state.briefBusy) "生成中…" else "AI 今日简报")
        }
        Button(
            onClick = vm::generateWeekly,
            enabled = !state.briefBusy && !state.busy,
            modifier = Modifier.weight(1f).testTag("learning_brief_weekly_button"),
        ) {
            Text(if (state.briefBusy) "生成中…" else "AI 本周简报")
        }
    }
    Spacer(Modifier.height(8.dp))
    state.briefSourceNote?.let { note ->
        Text(
            note,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("learning_brief_source").padding(bottom = 4.dp),
        )
    }
    Text(
        state.briefText ?: "尚未生成简报。",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .testTag("learning_brief_text")
            .height(240.dp)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 4.dp),
    )
    Spacer(Modifier.height(8.dp))
    Text("历史简报（最多 30 条）", style = MaterialTheme.typography.labelLarge)
    Column(Modifier.testTag("learning_brief_list")) {
        if (state.briefs.isEmpty()) {
            Text("暂无历史简报。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        state.briefs.take(30).forEach { entry: BriefHistoryEntry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("learning_brief_history_${entry.createdAt}")
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${entry.kindLabel} · ${entry.sourceLabel} · ${entry.preview}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    if (state.briefs.isNotEmpty()) {
        TextButton(
            onClick = vm::clearBriefHistory,
            enabled = !state.busy,
            modifier = Modifier.testTag("learning_brief_clear"),
        ) {
            Text("清空历史")
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun ExperienceCard(vm: LearningViewModel, state: LearningUiState) {
    Text("经验与常用指令", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    Text(
        "从已完成任务历史学习：同一意图+工具顺序至少出现 3 次才会形成候选；不记录工具参数原文、不学习含秘密的目标。候选未批准前不会用于 Chat。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(4.dp))
    Button(
        onClick = vm::generateExperienceCandidates,
        enabled = !state.busy,
        modifier = Modifier.testTag("learning_experience_generate"),
    ) {
        Text(if (state.busy) "处理中…" else "从任务历史生成经验候选")
    }
    Spacer(Modifier.height(6.dp))
    if (state.experiences.isEmpty()) {
        Text("暂无经验或常用指令。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(Modifier.testTag("learning_experience_list")) {
        state.experiences.forEach { experience ->
            ExperienceItemCard(vm, experience, state.busy)
        }
    }
    Spacer(Modifier.height(8.dp))
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(ExperienceKind.INSTRUCTION) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("标题") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("learning_experience_title_input"),
        )
        Spacer(Modifier.height(0.dp))
    }
    OutlinedTextField(
        value = content,
        onValueChange = { content = it },
        label = { Text("内容/指令") },
        modifier = Modifier.fillMaxWidth().testTag("learning_experience_content_input"),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = kind == ExperienceKind.INSTRUCTION,
            onClick = { kind = ExperienceKind.INSTRUCTION },
            label = { Text("常用指令") },
        )
        FilterChip(
            selected = kind == ExperienceKind.EXPERIENCE,
            onClick = { kind = ExperienceKind.EXPERIENCE },
            label = { Text("经验") },
        )
    }
    Spacer(Modifier.height(4.dp))
    Button(
        onClick = { vm.addExperience(title, content, kind) },
        enabled = !state.busy,
        modifier = Modifier.testTag("learning_experience_add"),
    ) {
        Text("新增")
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun ExperienceItemCard(vm: LearningViewModel, experience: ExperienceUi, busy: Boolean) {
    var editing by remember(experience.id, experience.version) { mutableStateOf(false) }
    var title by remember(experience.id, experience.version) { mutableStateOf(experience.title) }
    var content by remember(experience.id, experience.version) { mutableStateOf(experience.content) }
    var confirmDelete by remember(experience.id, experience.version) { mutableStateOf(false) }
    val timeFormatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    val resultTotal = experience.successCount + experience.failureCount
    val successRate = if (resultTotal == 0) {
        "暂无结果样本"
    } else {
        String.format(Locale.US, "%d/%d (%.0f%%)", experience.successCount, resultTotal, 100.0 * experience.successCount / resultTotal)
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .testTag("learning_experience_${experience.id}"),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(experience.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(
                    "${experienceKindLabel(experience.kind)} · ${experienceStatusLabel(experience.status)} · v${experience.version}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (editing) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("learning_experience_edit_title_${experience.id}"),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("内容/指令") },
                    modifier = Modifier.fillMaxWidth().testTag("learning_experience_edit_content_${experience.id}"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            vm.editExperience(experience.id, title, content)
                            editing = false
                        },
                        enabled = !busy,
                        modifier = Modifier.testTag("learning_experience_edit_save_${experience.id}"),
                    ) { Text("保存新版本") }
                    TextButton(onClick = { editing = false }) { Text("取消") }
                }
            } else {
                Text(experience.content, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    "样本 ${experience.occurrences} · 使用 ${experience.useCount} · 成功率 $successRate · 置信度 " +
                        String.format(Locale.US, "%.2f", experience.confidence),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "范围 ${experience.scope} · 最近使用 ${experience.lastUsedAt?.let { timeFormatter.format(Date(it)) } ?: "—"} · " +
                        "版本 v${experience.version} / 上一版 ${experience.previousVersionId?.take(8) ?: "—"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "触发：${experience.aliases.joinToString(" / ").ifEmpty { experience.title }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "工具模板：${experience.toolIds.joinToString(" → ").ifEmpty { "（未记录）" }} · 风险：" +
                        if (experience.requiresPerStepApproval) "含写工具，逐次审批" else "只读/未记录写工具",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (experience.requiresPerStepApproval) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (confirmDelete) {
                    Text(
                        "确认删除该经验及其历史版本？删除后若历史重复模式仍存在，未来可重新生成候选。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                vm.deleteExperience(experience.id)
                                confirmDelete = false
                            },
                            modifier = Modifier.testTag("learning_experience_delete_confirm_${experience.id}"),
                        ) { Text("确认删除") }
                        TextButton(onClick = { confirmDelete = false }) { Text("取消") }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        when (experience.status) {
                            ExperienceStatus.CANDIDATE -> Button(
                                onClick = { vm.approveExperience(experience.id) },
                                modifier = Modifier.testTag("learning_experience_approve_${experience.id}"),
                            ) { Text("批准启用") }

                            ExperienceStatus.ACTIVE -> TextButton(
                                onClick = { vm.disableExperience(experience.id) },
                                modifier = Modifier.testTag("learning_experience_disable_${experience.id}"),
                            ) { Text("停用") }

                            ExperienceStatus.DISABLED -> TextButton(
                                onClick = { vm.enableExperience(experience.id) },
                                modifier = Modifier.testTag("learning_experience_enable_${experience.id}"),
                            ) { Text("启用") }
                        }
                        if (experience.previousVersionId != null &&
                            (experience.status == ExperienceStatus.ACTIVE || experience.status == ExperienceStatus.DISABLED)
                        ) {
                            TextButton(
                                onClick = { vm.rollbackExperience(experience.id) },
                                modifier = Modifier.testTag("learning_experience_rollback_${experience.id}"),
                            ) { Text("回滚上一版") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                title = experience.title
                                content = experience.content
                                editing = true
                            },
                            modifier = Modifier.testTag("learning_experience_edit_${experience.id}"),
                        ) { Text("编辑") }
                        TextButton(
                            onClick = { confirmDelete = true },
                            modifier = Modifier.testTag("learning_experience_delete_${experience.id}"),
                        ) { Text("删除") }
                    }
                }
            }
        }
    }
}

private fun experienceKindLabel(kind: String): String = when (kind) {
    ExperienceKind.INSTRUCTION -> "常用指令"
    ExperienceKind.EXPERIENCE -> "经验"
    else -> kind
}

private fun experienceStatusLabel(status: String): String = when (status) {
    ExperienceStatus.CANDIDATE -> "候选"
    ExperienceStatus.ACTIVE -> "已启用"
    ExperienceStatus.DISABLED -> "已停用"
    ExperienceStatus.ARCHIVED -> "已归档"
    else -> status
}

@Composable
private fun SkillCard(vm: LearningViewModel, state: LearningUiState) {
    Text("技能草稿与版本", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    if (state.skills.isEmpty()) {
        Text("暂无技能。导入 JSON 后保存为 DRAFT，再手动启用。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(Modifier.testTag("learning_skill_list")) {
        state.skills.forEach { skill ->
        Card(modifier = Modifier.fillMaxWidth().testTag("learning_skill_${skill.id}")) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(skill.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        "${skill.state} · v${skill.currentVersion} · ${skill.riskLevel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(skill.description, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "版本数 ${skill.revisionCount} · 最近 ${skill.latestVersion ?: "无"} · 来源 ${skill.source ?: "—"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { vm.enableSkill(skill.id) },
                        enabled = skill.state != "ACTIVE" && !state.busy,
                        modifier = Modifier.testTag("learning_skill_enable_${skill.id}"),
                    ) {
                        Text("启用/批准")
                    }
                    TextButton(
                        onClick = { vm.rollbackSkill(skill.id) },
                        enabled = !state.busy,
                        modifier = Modifier.testTag("learning_skill_rollback_${skill.id}"),
                    ) {
                        Text("回滚到上一版本")
                    }
                }
            }
        }
    }
    }
    Spacer(Modifier.height(8.dp))
    var json by remember { mutableStateOf("") }
    OutlinedTextField(
        value = json,
        onValueChange = { json = it },
        label = { Text("技能 JSON DSL") },
        modifier = Modifier.fillMaxWidth().testTag("learning_skill_json_input"),
    )
    Spacer(Modifier.height(4.dp))
    Button(
        onClick = { vm.importSkill(json) },
        enabled = !state.busy,
        modifier = Modifier.testTag("learning_skill_save"),
    ) {
        Text("导入并保存技能草稿")
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun ProposalCard(vm: LearningViewModel, state: LearningUiState) {
    Text("进化提案", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    if (state.proposals.isEmpty()) {
        Text("暂无进化提案。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    state.proposals.forEach { proposal ->
        Card(modifier = Modifier.fillMaxWidth().testTag("learning_proposal_${proposal.id}")) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(proposal.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(proposal.status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!proposal.goal.isNullOrBlank()) Text("目标：${proposal.goal}", style = MaterialTheme.typography.bodySmall)
                if (!proposal.problem.isNullOrBlank()) Text("问题：${proposal.problem}", style = MaterialTheme.typography.bodySmall)
                if (!proposal.scope.isNullOrBlank()) Text("范围：${proposal.scope}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    var title by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf("") }
    OutlinedTextField(
        value = title,
        onValueChange = { title = it },
        label = { Text("提案标题") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("learning_proposal_title_input"),
    )
    OutlinedTextField(
        value = goal,
        onValueChange = { goal = it },
        label = { Text("目标") },
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = problem,
        onValueChange = { problem = it },
        label = { Text("当前问题") },
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = scope,
        onValueChange = { scope = it },
        label = { Text("变更范围") },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(4.dp))
    Button(
        onClick = { vm.createProposal(title, goal, problem, scope) },
        enabled = !state.busy,
        modifier = Modifier.testTag("learning_proposal_add"),
    ) {
        Text("新建提案")
    }
    Spacer(Modifier.height(12.dp))
}
