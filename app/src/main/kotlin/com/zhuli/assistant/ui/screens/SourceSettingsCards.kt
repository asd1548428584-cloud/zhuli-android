package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.core.data.repository.SourceTypes
import com.zhuli.assistant.ui.AppUiState

fun sourceLabel(type: String): String = when (type) {
    SourceTypes.NOTIFICATION -> "通知"
    SourceTypes.SMS -> "短信"
    SourceTypes.SHARE -> "分享/链接"
    SourceTypes.CALENDAR -> "日历"
    SourceTypes.LOCATION -> "位置"
    SourceTypes.HEALTH -> "健康数据"
    SourceTypes.CONTACTS -> "联系人"
    SourceTypes.CALL_LOG -> "通话记录元数据"
    SourceTypes.APP_USAGE -> "App 使用情况"
    SourceTypes.FILE -> "用户选择文件"
    else -> type
}

/**
 * 数据源开关/保留期/API 处理授权/通知白名单。所有来源默认关闭，用户逐项授权；
 * 撤销只停止后续采集，不清历史（清理由 SourceRepository.softDelete/保留期维护执行）。
 */
@Composable
fun SourceSettingsCard(
    state: AppUiState,
    onUpdateSource: (String, Boolean?, Boolean?, Int?) -> Unit,
    onSetNotificationAllowed: (String, String?, Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().testTag("source_settings")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("数据来源", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "当前本地有效来源 ${state.sourceSummary.totalActive} 条。各来源默认关闭，按需开启并授予 Android 权限；关闭后适配器立即停止采集，诊断日志不保存正文。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            state.sourceConfigs.forEach { config ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(sourceLabel(config.sourceType), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${config.sourceType} · 已存 ${state.sourceSummary.byType[config.sourceType] ?: 0} 条",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = config.enabled,
                            onCheckedChange = { onUpdateSource(config.sourceType, it, null, null) },
                            modifier = Modifier.testTag("source_enabled_${config.sourceType}"),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("允许云端 API 处理", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Switch(
                            checked = config.allowApiProcessing,
                            onCheckedChange = { onUpdateSource(config.sourceType, null, it, null) },
                            modifier = Modifier.testTag("source_api_${config.sourceType}"),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("保留", style = MaterialTheme.typography.bodySmall)
                        listOf(7, 30, 90).forEach { days ->
                            FilterChip(
                                selected = config.retentionDays == days,
                                onClick = { onUpdateSource(config.sourceType, null, null, days) },
                                label = { Text("${days}天") },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("通知来源白名单（默认保守：微信/QQ/系统短信/Telegram/WhatsApp）", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            if (state.notificationRules.isEmpty()) {
                Text(
                    "尚未保存自定义白名单，当前使用默认保守白名单。添加任一规则后以自定义规则表为准。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.notificationRules.forEach { rule ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rule.appLabel ?: rule.packageName, style = MaterialTheme.typography.bodyMedium)
                        Text(rule.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = rule.enabled,
                        onCheckedChange = { onSetNotificationAllowed(rule.packageName, rule.appLabel, it) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            var packageName by remember { mutableStateOf("") }
            var label by remember { mutableStateOf("") }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text("应用包名") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("notification_pkg_input"),
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("显示名") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    if (packageName.isNotBlank()) {
                        onSetNotificationAllowed(packageName, label, true)
                        packageName = ""
                        label = ""
                    }
                },
                enabled = packageName.isNotBlank(),
                modifier = Modifier.testTag("notification_pkg_add"),
            ) {
                Text("加入/启用此来源")
            }
        }
    }
}
