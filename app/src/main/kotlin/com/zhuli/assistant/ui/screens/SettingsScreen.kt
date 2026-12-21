package com.zhuli.assistant.ui.screens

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.core.data.repository.SettingEntry
import com.zhuli.assistant.core.model.settings.SettingType
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.ProviderForm
import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.ui.components.InfoCardText

@Composable
fun SettingsScreen(
    state: AppUiState,
    onSettingChanged: (String, String) -> Unit,
    onSettingReset: (String) -> Unit,
    onSaveProvider: (ProviderForm) -> Unit,
    onTestProvider: () -> Unit,
    onUpdateSource: (String, Boolean?, Boolean?, Int?) -> Unit,
    onSetNotificationAllowed: (String, String?, Boolean) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("screen_settings"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("设置", style = MaterialTheme.typography.headlineSmall) }
        when {
            state.booting -> item { Text("正在载入设置…", style = MaterialTheme.typography.bodyMedium) }
            state.bootBlockedCode != null -> item {
                InfoCardText(title = "设置暂不可用", text = "数据库未就绪：${state.bootBlockedCode}")
            }

            else -> {
                if (state.actionMessage.isNotBlank()) {
                    item {
                        Text(
                            state.actionMessage,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("settings_message"),
                        )
                    }
                }
                item {
                    ProviderSettingsCard(state, onSaveProvider, onTestProvider)
                }
                item {
                    BudgetSettingsCard(state, onSettingChanged)
                }
                item {
                    SourceSettingsCard(state, onUpdateSource, onSetNotificationAllowed)
                }
                item {
                    LearningSection()
                }
                item {
                    BackupSection()
                }
                items(
                    state.settings.filter { it.definition.ownerModuleId != AiCapabilityProvider.MODULE_ID },
                    key = { it.definition.id },
                ) { entry ->
                    SettingCard(entry, onSettingChanged, onSettingReset)
                }
                item {
                    InfoCardText(
                        title = "开放设置契约",
                        text = "以上设置项来自已启动 Capability 模块的统一注册：包含名称、说明、当前值、默认值、取值范围、修改影响和恢复默认入口。安全性硬规则不在此处开放关闭。",
                    )
                }
            }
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
