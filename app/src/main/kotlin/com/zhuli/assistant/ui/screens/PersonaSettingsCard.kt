package com.zhuli.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.capability.PersonaCapabilityProvider
import com.zhuli.assistant.ui.AppUiState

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

    var tone by remember { mutableStateOf(toneValue) }
    var verbosity by remember { mutableStateOf(verbosityValue) }
    var humor by remember { mutableStateOf(humorValue) }
    var proactiveness by remember { mutableStateOf(proactivenessValue) }
    var localMessage by remember { mutableStateOf("") }

    LaunchedEffect(toneValue) { tone = toneValue }
    LaunchedEffect(verbosityValue) { verbosity = verbosityValue }
    LaunchedEffect(humorValue) { humor = humorValue }
    LaunchedEffect(proactivenessValue) { proactiveness = proactivenessValue }

    Card(modifier = Modifier.fillMaxWidth().testTag("persona_settings")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("助手人格", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "仅影响表达风格，不影响安全/审批/隐私策略。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = tone,
                onValueChange = { tone = it },
                label = { Text("语气（如 NEUTRAL / WARM / PROFESSIONAL）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("persona_tone_input"),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = verbosity,
                onValueChange = { verbosity = it },
                label = { Text("详细程度（如 CONCISE / BALANCED / DETAILED）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("persona_verbosity_input"),
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = humor,
                    onValueChange = { humor = it },
                    label = { Text("幽默程度（0–3）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("persona_humor_input"),
                )
                OutlinedTextField(
                    value = proactiveness,
                    onValueChange = { proactiveness = it },
                    label = { Text("主动程度（0–3）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("persona_proactiveness_input"),
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val humorInt = humor.trim().toIntOrNull()
                    val proInt = proactiveness.trim().toIntOrNull()
                    if (tone.trim().isEmpty()) {
                        localMessage = "语气不能为空"
                    } else if (verbosity.trim().isEmpty()) {
                        localMessage = "详细程度不能为空"
                    } else if (humorInt == null || humorInt !in 0..3) {
                        localMessage = "幽默程度需为 0–3 的整数"
                    } else if (proInt == null || proInt !in 0..3) {
                        localMessage = "主动程度需为 0–3 的整数"
                    } else {
                        localMessage = ""
                        onSettingChanged(PersonaCapabilityProvider.TONE_ID, tone.trim())
                        onSettingChanged(PersonaCapabilityProvider.VERBOSITY_ID, verbosity.trim())
                        onSettingChanged(PersonaCapabilityProvider.HUMOR_ID, humorInt.toString())
                        onSettingChanged(PersonaCapabilityProvider.PROACTIVENESS_ID, proInt.toString())
                    }
                },
                modifier = Modifier.testTag("persona_save"),
            ) {
                Text("保存人格")
            }
            if (localMessage.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(localMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}