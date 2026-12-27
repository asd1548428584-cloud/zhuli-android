package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.capability.ProactiveCapabilityProvider
import com.zhuli.assistant.ui.AppUiState

/**
 * 主动提醒与免打扰设置卡（通用与外观页）：
 * - 免打扰起止时间用 24 小时制时钟选择器，不再让用户手填“从 00:00 起的分钟数”；
 * - 最小间隔 / 每日上限给常用档位快选；
 * - 其余布尔项用开关。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ProactiveSettingsCard(
    state: AppUiState,
    onSettingChanged: (String, String) -> Unit,
) {
    fun valueOf(id: String): String? = state.settings.firstOrNull { it.definition.id == id }?.value
    val enabled = valueOf(ProactiveCapabilityProvider.ENABLED_ID)?.toBooleanStrictOrNull() ?: true
    val dndEnabled = valueOf(ProactiveCapabilityProvider.DND_ENABLED_ID)?.toBooleanStrictOrNull() ?: true
    val quietStart = valueOf(ProactiveCapabilityProvider.QUIET_START_ID)?.toIntOrNull()?.coerceIn(0, 1439) ?: 1320
    val quietEnd = valueOf(ProactiveCapabilityProvider.QUIET_END_ID)?.toIntOrNull()?.coerceIn(0, 1439) ?: 420
    val minInterval = valueOf(ProactiveCapabilityProvider.MIN_INTERVAL_ID)?.toIntOrNull() ?: 30
    val dailyLimit = valueOf(ProactiveCapabilityProvider.DAILY_LIMIT_ID)?.toIntOrNull() ?: 8
    val emergencyOverride = valueOf(ProactiveCapabilityProvider.EMERGENCY_OVERRIDE_ID)?.toBooleanStrictOrNull() ?: false

    var picking by remember { mutableStateOf<String?>(null) }

    Card(modifier = Modifier.fillMaxWidth().testTag("proactive_settings_card")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("主动提醒与免打扰", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "到点但未被系统闹钟送达的提醒可补发通知；免打扰时段内默认不发（紧急白名单除外）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            SwitchRow("启用主动提醒", enabled, "proactive_enabled_switch") {
                onSettingChanged(ProactiveCapabilityProvider.ENABLED_ID, it.toString())
            }
            SwitchRow("启用免打扰时段", dndEnabled, "proactive_dnd_switch") {
                onSettingChanged(ProactiveCapabilityProvider.DND_ENABLED_ID, it.toString())
            }
            Spacer(Modifier.height(6.dp))
            Text("免打扰时间", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { picking = ProactiveCapabilityProvider.QUIET_START_ID },
                    enabled = dndEnabled,
                    modifier = Modifier.weight(1f).testTag("proactive_quiet_start"),
                ) { Text("开始：${formatMinuteOfDay(quietStart)}") }
                OutlinedButton(
                    onClick = { picking = ProactiveCapabilityProvider.QUIET_END_ID },
                    enabled = dndEnabled,
                    modifier = Modifier.weight(1f).testTag("proactive_quiet_end"),
                ) { Text("结束：${formatMinuteOfDay(quietEnd)}") }
            }
            Text(
                "支持跨午夜（如 22:00 – 07:00）；开始与结束相同则不生效。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            ChipRow(
                label = "最小间隔",
                options = listOf("15" to "15 分钟", "30" to "30 分钟", "60" to "1 小时", "120" to "2 小时"),
                selected = minInterval.toString(),
                tagPrefix = "proactive_interval",
            ) { onSettingChanged(ProactiveCapabilityProvider.MIN_INTERVAL_ID, it) }
            Spacer(Modifier.height(6.dp))
            ChipRow(
                label = "每日上限",
                options = listOf("4" to "4 条", "8" to "8 条", "12" to "12 条", "0" to "不限"),
                selected = dailyLimit.toString(),
                tagPrefix = "proactive_daily_limit",
            ) { onSettingChanged(ProactiveCapabilityProvider.DAILY_LIMIT_ID, it) }
            Spacer(Modifier.height(6.dp))
            SwitchRow(
                "允许紧急白名单突破免打扰",
                emergencyOverride,
                "proactive_emergency_switch",
            ) { onSettingChanged(ProactiveCapabilityProvider.EMERGENCY_OVERRIDE_ID, it.toString()) }
            Text(
                "紧急提醒仅按你手动维护的提醒 ID 生效（在下方高级项中编辑）；默认关闭。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val currentPick = picking
    if (currentPick != null) {
        val initial = if (currentPick == ProactiveCapabilityProvider.QUIET_START_ID) quietStart else quietEnd
        val timeState = rememberTimePickerState(
            initialHour = initial / 60,
            initialMinute = initial % 60,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { picking = null },
            title = {
                Text(
                    if (currentPick == ProactiveCapabilityProvider.QUIET_START_ID) "选择免打扰开始时间" else "选择免打扰结束时间",
                )
            },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSettingChanged(currentPick, (timeState.hour * 60 + timeState.minute).toString())
                        picking = null
                    },
                    modifier = Modifier.testTag("proactive_time_confirm"),
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { picking = null }, modifier = Modifier.testTag("proactive_time_cancel")) {
                    Text("取消")
                }
            },
        )
    }
}

private fun formatMinuteOfDay(minuteOfDay: Int): String {
    val m = minuteOfDay.coerceIn(0, 1439)
    return "%02d:%02d".format(m / 60, m % 60)
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    tagPrefix: String,
    onSelect: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(2.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, display) ->
                FilterChip(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    label = { Text(display) },
                    modifier = Modifier.testTag("${tagPrefix}_$value"),
                )
            }
        }
    }
}
