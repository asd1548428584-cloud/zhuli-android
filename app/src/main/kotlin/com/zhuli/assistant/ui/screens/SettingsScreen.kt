package com.zhuli.assistant.ui.screens

import com.zhuli.assistant.ui.components.accessibleClickable

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.capability.PersonaCapabilityProvider
import com.zhuli.assistant.capability.ProactiveCapabilityProvider
import com.zhuli.assistant.core.data.repository.SettingEntry
import com.zhuli.assistant.core.model.settings.SettingType
import com.zhuli.assistant.source.InstalledAppInfo
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.ProviderForm
import com.zhuli.assistant.ui.components.InfoCardText

private enum class SettingsPage(val title: String, val tag: String) {
    HOME("设置", "home"),
    AI("AI 与模型", "ai"),
    DATA("数据与权限", "data"),
    PRIVACY("隐私与 DLP", "privacy"),
    LEARNING("记忆、简报与技能", "learning"),
    WEB("网页与搜索", "web"),
    BACKUP("备份与恢复", "backup"),
    GENERAL("通用与外观", "general"),
}

@Composable
fun SettingsScreen(
    state: AppUiState,
    onSettingChanged: (String, String) -> Unit,
    onSettingReset: (String) -> Unit,
    onSaveProvider: (ProviderForm) -> Unit,
    onTestProvider: () -> Unit,
    onUpdateSource: (String, Boolean?, Boolean?, Int?) -> Unit,
    onSetNotificationAllowed: (String, String?, Boolean) -> Unit,
    onSyncSource: (Context, String) -> Unit = { _, _ -> },
    onSyncAll: (Context) -> Unit = {},
    onSeedNotificationRules: (List<InstalledAppInfo>) -> Unit = {},
    onRefreshSourceAccess: (Context) -> Unit = {},
) {
    var pageName by rememberSaveable { mutableStateOf(SettingsPage.HOME.name) }
    val page = SettingsPage.valueOf(pageName)
    val context = LocalContext.current

    BackHandler(enabled = page != SettingsPage.HOME) { pageName = SettingsPage.HOME.name }

    Column(modifier = Modifier.fillMaxSize().testTag("screen_settings")) {
        if (page != SettingsPage.HOME) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { pageName = SettingsPage.HOME.name },
                    modifier = Modifier.testTag("settings_back"),
                ) { Text("← 返回设置") }
                Text(page.title, style = MaterialTheme.typography.titleMedium)
            }
        }
        when {
            state.booting -> Text(
                "正在载入设置…",
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )

            state.bootBlockedCode != null -> LazyColumn(contentPadding = PaddingValues(16.dp)) {
                item {
                    InfoCardText(title = "设置暂不可用", text = "数据库未就绪：${state.bootBlockedCode}")
                }
            }

            page == SettingsPage.HOME -> SettingsHome(
                state = state,
                onOpen = { pageName = it.name },
            )

            page == SettingsPage.AI -> LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("settings_page_ai"),
            ) {
                item { SettingsMessage(state) }
                item { ProviderSettingsCard(state, onSaveProvider, onTestProvider) }
                item { BudgetSettingsCard(state, onSettingChanged) }
                item { PersonaSettingsCard(state, onSettingChanged) }
            }

            page == SettingsPage.DATA -> LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("settings_page_data"),
            ) {
                item {
                    SourceSettingsCard(
                        state = state,
                        onUpdateSource = onUpdateSource,
                        onSetNotificationAllowed = onSetNotificationAllowed,
                        onSyncSource = onSyncSource,
                        onSyncAll = onSyncAll,
                        onSeedNotificationRules = onSeedNotificationRules,
                        onRefreshAccess = { onRefreshSourceAccess(context) },
                    )
                }
            }

            page == SettingsPage.PRIVACY -> LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("settings_page_privacy"),
            ) {
                item { PrivacyCenterCard(state) }
            }

            page == SettingsPage.LEARNING -> LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("settings_page_learning"),
            ) {
                item { LearningSection() }
            }

            page == SettingsPage.WEB -> LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("settings_page_web"),
            ) {
                item { WebSearchSettingsCard() }
            }

            page == SettingsPage.BACKUP -> LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("settings_page_backup"),
            ) {
                item { BackupSection() }
            }

            page == SettingsPage.GENERAL -> GeneralSettingsPage(
                state = state,
                onSettingChanged = onSettingChanged,
                onSettingReset = onSettingReset,
                onOpenProvider = { pageName = SettingsPage.AI.name },
            )
        }
    }
}

@Composable
private fun SettingsHome(state: AppUiState, onOpen: (SettingsPage) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("settings_home"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "设置",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.testTag("settings_title").semantics { heading() },
            )
        }
        item { SettingsMessage(state) }
        item {
            SettingsHubCard(
                title = "AI 与模型",
                description = "Provider、Base URL、模型、API Key、预算与 Embedding 模型",
                tag = "settings_hub_ai",
                onClick = { onOpen(SettingsPage.AI) },
            )
        }
        item {
            SettingsHubCard(
                title = "数据与权限",
                description = "来源开关、运行时权限、一键开启、真实应用白名单与立即同步",
                tag = "settings_hub_data",
                onClick = { onOpen(SettingsPage.DATA) },
            )
        }
        item {
            SettingsHubCard(
                title = "隐私与 DLP",
                description = "哪些数据会发给 API、脱敏/阻断规则、当前出网审计摘要",
                tag = "settings_hub_privacy",
                onClick = { onOpen(SettingsPage.PRIVACY) },
            )
        }
        item {
            SettingsHubCard(
                title = "记忆、简报与技能",
                description = "AI 日报/周报、经验与常用指令、技能版本、进化提案",
                tag = "settings_hub_learning",
                onClick = { onOpen(SettingsPage.LEARNING) },
            )
        }
        item {
            SettingsHubCard(
                title = "网页与搜索",
                description = "内置免费多引擎搜索、网页文字阅读与联网搜索说明",
                tag = "settings_hub_web",
                onClick = { onOpen(SettingsPage.WEB) },
            )
        }
        item {
            SettingsHubCard(
                title = "备份与恢复",
                description = "口令加密备份、导入预览、确认恢复与备份清单",
                tag = "settings_hub_backup",
                onClick = { onOpen(SettingsPage.BACKUP) },
            )
        }
        item {
            SettingsHubCard(
                title = "通用与外观",
                description = "外观主题与其它开放设置项",
                tag = "settings_hub_general",
                onClick = { onOpen(SettingsPage.GENERAL) },
            )
        }
        item {
            Text(
                "高级与安全边界：硬红线规则不开放关闭；未授权的来源不会采集，未允许 API 处理的来源不会进入云端分析。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun SettingsMessage(state: AppUiState) {
    if (state.actionMessage.isNotBlank()) {
        val isError = listOf("失败", "错误", "不可", "未保存", "拒绝", "无法").any { it in state.actionMessage }
        Text(
            state.actionMessage,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .testTag("settings_message")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun SettingsHubCard(
    title: String,
    description: String,
    tag: String,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(tag).accessibleClickable(onClickLabel = "打开${title}") { onClick() },
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GeneralSettingsPage(
    state: AppUiState,
    onSettingChanged: (String, String) -> Unit,
    onSettingReset: (String) -> Unit,
    onOpenProvider: () -> Unit,
) {
    // 人格/主动提醒改用专用卡片（选择器/时间选择器），不再在通用列表里以原始文本数字展示。
    val entries = state.settings.filter {
        it.definition.ownerModuleId != AiCapabilityProvider.MODULE_ID &&
            it.definition.ownerModuleId != PersonaCapabilityProvider.MODULE_ID &&
            it.definition.ownerModuleId != ProactiveCapabilityProvider.MODULE_ID
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("settings_page_general"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SettingsMessage(state) }
        item { ProactiveSettingsCard(state, onSettingChanged) }
        items(entries, key = { it.definition.id }) { entry ->
            SettingCard(entry, onSettingChanged, onSettingReset)
        }
        item {
            InfoCardText(
                title = "开放设置契约",
                text = "以上设置项来自已启动 Capability 模块的统一注册：包含名称、说明、当前值、默认值、取值范围、修改影响和恢复默认入口。安全性硬规则不在此处开放关闭。",
            )
        }
        item {
            OutlinedButton(onClick = onOpenProvider) { Text("回到 AI 与模型设置") }
        }
    }
}

@Composable
private fun SettingCard(
    entry: SettingEntry,
    onSettingChanged: (String, String) -> Unit,
    onSettingReset: (String) -> Unit,
) {
    val definition = entry.definition
    Card(
        modifier = Modifier.fillMaxWidth().testTag("setting_${definition.id}"),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    definition.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (!entry.isDefault) {
                    Text(
                        "已修改",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                definition.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            when (definition.type) {
                SettingType.ENUM -> {
                    definition.options.chunked(3).forEach { rowOptions ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowOptions.forEach { option ->
                                FilterChip(
                                    selected = entry.value == option.value,
                                    onClick = {
                                        if (entry.value != option.value) {
                                            onSettingChanged(definition.id, option.value)
                                        }
                                    },
                                    label = { Text(option.label) },
                                    modifier = Modifier.testTag("setting_${definition.id}_${option.value}"),
                                )
                            }
                        }
                    }
                }

                SettingType.BOOLEAN -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (entry.value == "true") "已开启" else "已关闭",
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = entry.value == "true",
                            onCheckedChange = { onSettingChanged(definition.id, it.toString()) },
                            modifier = Modifier.testTag("setting_${definition.id}_switch"),
                        )
                    }
                }

                SettingType.INTEGER, SettingType.STRING -> TextSettingEditor(entry, onSettingChanged)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "影响：${definition.impact}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "当前值：${entry.value} · 默认值：${definition.defaultValue} · 模块：${definition.ownerModuleId ?: "宿主"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row {
                TextButton(
                    onClick = { onSettingReset(definition.id) },
                    enabled = !entry.isDefault,
                    modifier = Modifier.testTag("setting_reset_${definition.id}"),
                ) {
                    Text("恢复默认")
                }
            }
        }
    }
}

@Composable
private fun TextSettingEditor(entry: SettingEntry, onSettingChanged: (String, String) -> Unit) {
    var text by remember(entry.definition.id, entry.value) { mutableStateOf(entry.value) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            label = { Text("值") },
            modifier = Modifier.weight(1f).testTag("setting_input_${entry.definition.id}"),
        )
        Button(
            onClick = { onSettingChanged(entry.definition.id, text) },
            enabled = text != entry.value,
        ) {
            Text("保存")
        }
    }
}
