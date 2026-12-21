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
import com.zhuli.assistant.ui.ExperienceUi
import com.zhuli.assistant.ui.LearningUiState
import com.zhuli.assistant.ui.LearningViewModel
import com.zhuli.assistant.ui.ProposalUi
import com.zhuli.assistant.ui.SkillUi

/**
 * A9/A10 学习接入区（自包含容器获取；供设置页插入）。
 * 简报、经验/常用指令、技能草稿/版本/回滚、进化提案；不自动批准高风险技能。
 */
@Composable
fun LearningSection() {
    val context = LocalContext.current
    val app = context.applicationContext as ZhuliApplication
    val vm: LearningViewModel = viewModel { LearningViewModel(app.container) }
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
    Text("今日简报", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    Text(
        "全部来自本地统计，不调用模型；空数据不会编造。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = vm::generateBrief,
        enabled = !state.briefBusy && !state.busy,
        modifier = Modifier.testTag("learning_brief_button"),
    ) {
        Text(if (state.briefBusy) "生成中…" else "生成今日简报")
    }
    Spacer(Modifier.height(8.dp))
    Text(
        state.briefText ?: "尚未生成简报。",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag("learning_brief_text"),
    )
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun ExperienceCard(vm: LearningViewModel, state: LearningUiState) {
    Text("经验与常用指令", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    if (state.experiences.isEmpty()) {
        Text("暂无经验或常用指令。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(Modifier.testTag("learning_experience_list")) {
        state.experiences.forEach { experience ->
        Card(modifier = Modifier.fillMaxWidth().testTag("learning_experience_${experience.id}")) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(experience.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        "${experience.kind} · ${experience.status}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(experience.content, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "使用 ${experience.useCount} · 成功 ${experience.successCount} · 失败 ${experience.failureCount} · 置信度 ${experience.confidence}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (experience.status == "ACTIVE") {
                    TextButton(onClick = { vm.disableExperience(experience.id) }) {
                        Text("停用")
                    }
                }
            }
        }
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
