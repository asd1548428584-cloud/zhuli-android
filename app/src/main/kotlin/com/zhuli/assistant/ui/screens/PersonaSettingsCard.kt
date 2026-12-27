package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.capability.PersonaCapabilityProvider
import com.zhuli.assistant.ui.AppUiState

/**
 * 助手人格设置卡（无文本输入）：
 * - 语气：NEUTRAL / WARM / PROFESSIONAL 三选一；
 * - 详细程度：CONCISE / BALANCED / DETAILED 三选一；
 * - 幽默程度、主动程度：0–3 四档选择。
 * 点选即保存对应设置项，不再让用户手填英文/数字。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonaSettingsCard(
    state: AppUiState,
    onSettingChanged: (String, String) -> Unit,
) {
    val toneValue = state.settings.firstOrNull { it.definition.id == PersonaCapabilityProvider.TONE_ID }?.value
        ?: "NEUTRAL"
    val verbosityValue = state.settings.firstOrNull { it.definition.id == PersonaCapabilityProvider.VERBOSITY_ID }?.value
        ?: "BALANCED"
    val humorValue = state.settings.firstOrNull { it.definition.id == PersonaCapabilityProvider.HUMOR_ID }?.value
        ?: "0"
    val proactivenessValue = state.settings.firstOrNull { it.definition.id == PersonaCapabilityProvider.PROACTIVENESS_ID }?.value
        ?: "1"

    var tone by remember(toneValue) { mutableStateOf(toneValue) }
    var verbosity by remember(verbosityValue) { mutableStateOf(verbosityValue) }
    var humor by remember(humorValue) { mutableStateOf(humorValue) }
    var proactiveness by remember(proactivenessValue) { mutableStateOf(proactivenessValue) }

    Card(modifier = Modifier.fillMaxWidth().testTag("persona_settings")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("助手人格", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "仅影响表达风格，点选即保存；不影响安全/审批/隐私策略。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            OptionRow(
                label = "语气",
                options = listOf("NEUTRAL" to "中性", "WARM" to "温和", "PROFESSIONAL" to "专业"),
                selected = tone,
                tagPrefix = "persona_tone",
                onSelect = { value ->
                    tone = value
                    onSettingChanged(PersonaCapabilityProvider.TONE_ID, value)
                },
            )
            Spacer(Modifier.height(6.dp))
            OptionRow(
                label = "详细程度",
                options = listOf("CONCISE" to "简洁", "BALANCED" to "均衡", "DETAILED" to "详细"),
                selected = verbosity,
                tagPrefix = "persona_verbosity",
                onSelect = { value ->
                    verbosity = value
                    onSettingChanged(PersonaCapabilityProvider.VERBOSITY_ID, value)
                },
            )
            Spacer(Modifier.height(6.dp))
            OptionRow(
                label = "幽默程度",
                options = listOf("0" to "0 严肃", "1" to "1", "2" to "2", "3" to "3 幽默"),
                selected = humor,
                tagPrefix = "persona_humor",
                onSelect = { value ->
                    humor = value
                    onSettingChanged(PersonaCapabilityProvider.HUMOR_ID, value)
                },
            )
            Spacer(Modifier.height(6.dp))
            OptionRow(
                label = "主动程度",
                options = listOf("0" to "0 被动", "1" to "1", "2" to "2", "3" to "3 主动"),
                selected = proactiveness,
                tagPrefix = "persona_proactiveness",
                onSelect = { value ->
                    proactiveness = value
                    onSettingChanged(PersonaCapabilityProvider.PROACTIVENESS_ID, value)
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptionRow(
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
