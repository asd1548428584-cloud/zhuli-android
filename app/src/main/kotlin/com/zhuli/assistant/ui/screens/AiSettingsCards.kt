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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.ui.AppUiState
import com.zhuli.assistant.ui.AppViewModel
import com.zhuli.assistant.ui.ProviderForm

@Composable
fun ProviderSettingsCard(
    state: AppUiState,
    onSaveProvider: (ProviderForm) -> Unit,
    onTestProvider: () -> Unit,
) {
    val provider = state.provider
    var displayName by rememberSaveable { mutableStateOf(provider.displayName.ifEmpty { "默认 Provider" }) }
    var baseUrl by rememberSaveable { mutableStateOf(provider.baseUrl) }
    var modelId by rememberSaveable { mutableStateOf(provider.modelId) }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var inputPrice by rememberSaveable { mutableStateOf(provider.inputPriceYuanPerMillion) }
    var outputPrice by rememberSaveable { mutableStateOf(provider.outputPriceYuanPerMillion) }

    LaunchedEffect(state.providerSavedTick) {
        if (state.providerSavedTick > 0) apiKey = ""
    }

    Card(modifier = Modifier.fillMaxWidth().testTag("provider_settings")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("AI Provider", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "OpenAI-compatible Chat Completions。A1 只支持一个用户配置的 Provider，不静默切换模型或供应商。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("显示名称") },
                singleLine = true,
                enabled = !state.providerBusy,
                modifier = Modifier.fillMaxWidth().testTag("provider_name"),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("Base URL（https；例：https://api.example.com/v1）") },
                singleLine = true,
                enabled = !state.providerBusy,
                modifier = Modifier.fillMaxWidth().testTag("provider_base_url"),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = modelId,
                onValueChange = { modelId = it },
                label = { Text("模型 ID") },
                singleLine = true,
                enabled = !state.providerBusy,
                modifier = Modifier.fillMaxWidth().testTag("provider_model"),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text(if (provider.hasApiKey) "API Key（已保存；留空保持不变）" else "API Key（仅加密保存）") },
                singleLine = true,
                enabled = !state.providerBusy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().testTag("provider_api_key"),
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = inputPrice,
                    onValueChange = { inputPrice = it },
                    label = { Text("输入价格 元/百万token") },
                    singleLine = true,
                    enabled = !state.providerBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f).testTag("provider_input_price"),
                )
                OutlinedTextField(
                    value = outputPrice,
                    onValueChange = { outputPrice = it },
                    label = { Text("输出价格 元/百万token") },
                    singleLine = true,
                    enabled = !state.providerBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f).testTag("provider_output_price"),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onSaveProvider(
                            ProviderForm(
                                displayName = displayName,
                                baseUrl = baseUrl,
                                modelId = modelId,
                                apiKey = apiKey,
                                inputPriceYuanPerMillion = inputPrice,
                                outputPriceYuanPerMillion = outputPrice,
                            ),
                        )
                    },
                    enabled = !state.providerBusy,
                    modifier = Modifier.testTag("provider_save"),
                ) {
                    Text(if (state.providerBusy) "处理中…" else "保存配置")
                }
                OutlinedButton(
                    onClick = onTestProvider,
                    enabled = !state.providerBusy && provider.configured && provider.hasApiKey,
                    modifier = Modifier.testTag("provider_test"),
                ) {
                    Text("测试已保存配置")
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "配置表不含 API Key；密钥只经 Android Keystore 包装后保存。价格留 0 表示未知/免费；预算估算会按 0 计费，但仍统计 token。保存成功后再测试连接。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (provider.configured) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "当前已保存：${provider.displayName} · ${provider.modelId} · 密钥${if (provider.hasApiKey) "已保存" else "未保存"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            state.providerMessage?.let { message ->
                Spacer(Modifier.height(6.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("provider_message"),
                )
            }
        }
    }
}

@Composable
fun BudgetSettingsCard(
    state: AppUiState,
    onSettingChanged: (String, String) -> Unit,
) {
    val perTaskValue = state.settings.firstOrNull { it.definition.id == AiCapabilityProvider.PER_TASK_MAX_CALLS_ID }
        ?.value ?: AiCapabilityProvider.DEFAULT_PER_TASK_MAX_CALLS.toString()
    val embeddingValue = state.settings.firstOrNull { it.definition.id == AiCapabilityProvider.EMBEDDING_MODEL_ID }
        ?.value ?: ""
    val maxOutValue = state.settings.firstOrNull { it.definition.id == AiCapabilityProvider.MAX_OUTPUT_TOKENS_ID }
        ?.value ?: AiCapabilityProvider.DEFAULT_MAX_OUTPUT_TOKENS.toString()
    var dailyYuan by remember { mutableStateOf(AppViewModel.microsToYuanText(state.usage.dailyLimitMicros)) }
    var monthlyYuan by remember { mutableStateOf(AppViewModel.microsToYuanText(state.usage.monthlyLimitMicros)) }
    var perTask by remember { mutableStateOf(perTaskValue) }
    var embeddingModel by remember { mutableStateOf(embeddingValue) }
    var maxOut by remember { mutableStateOf(maxOutValue) }
    var localMessage by remember { mutableStateOf("") }

    LaunchedEffect(state.usage.dailyLimitMicros) {
        dailyYuan = AppViewModel.microsToYuanText(state.usage.dailyLimitMicros)
    }
    LaunchedEffect(state.usage.monthlyLimitMicros) {
        monthlyYuan = AppViewModel.microsToYuanText(state.usage.monthlyLimitMicros)
    }
    LaunchedEffect(perTaskValue) { perTask = perTaskValue }
    LaunchedEffect(embeddingValue) { embeddingModel = embeddingValue }
    LaunchedEffect(maxOutValue) { maxOut = maxOutValue }

    Card(modifier = Modifier.fillMaxWidth().testTag("budget_settings")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("API 预算（本地硬约束）", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "金额单位：元；0 表示不限额。每次发请求前先检查，达到限额后不会发起新的网络请求，数据保留。今日已用 ${AppViewModel.microsToYuanDisplay(state.usage.todayCostMicros)} · 本月已用 ${AppViewModel.microsToYuanDisplay(state.usage.monthCostMicros)}。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = dailyYuan,
                    onValueChange = { dailyYuan = it },
                    label = { Text("每日预算（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f).testTag("budget_daily_input"),
                )
                OutlinedTextField(
                    value = monthlyYuan,
                    onValueChange = { monthlyYuan = it },
                    label = { Text("每月预算（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f).testTag("budget_monthly_input"),
                )
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = perTask,
                onValueChange = { perTask = it },
                label = { Text("单任务最大模型调用数（1–50）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().testTag("budget_per_task_input"),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = maxOut,
                onValueChange = { maxOut = it },
                label = { Text("最大回复输出 Token（256–32768）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().testTag("max_output_tokens_input"),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = embeddingModel,
                onValueChange = { embeddingModel = it },
                label = { Text("Embedding 模型 ID（留空使用当前 Provider 模型）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("embedding_model_input"),
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val daily = AppViewModel.parseYuanPerMillionToMicros(dailyYuan)
                    val monthly = AppViewModel.parseYuanPerMillionToMicros(monthlyYuan)
                    val calls = perTask.trim().toIntOrNull()
                    val maxOutInt = maxOut.trim().toIntOrNull()
                    if (daily == null || monthly == null) {
                        localMessage = "金额格式无效：请输入非负数字（元）"
                    } else if (calls == null || calls !in 1..50) {
                        localMessage = "单任务调用数需为 1–50 的整数"
                    } else if (maxOutInt == null || maxOutInt !in 256..32768) {
                        localMessage = "最大输出 Token 需为 256–32768 的整数"
                    } else {
                        localMessage = ""
                        onSettingChanged(AiCapabilityProvider.DAILY_LIMIT_ID, daily.toString())
                        onSettingChanged(AiCapabilityProvider.MONTHLY_LIMIT_ID, monthly.toString())
                        onSettingChanged(AiCapabilityProvider.PER_TASK_MAX_CALLS_ID, calls.toString())
                        onSettingChanged(AiCapabilityProvider.MAX_OUTPUT_TOKENS_ID, maxOutInt.toString())
                        onSettingChanged(AiCapabilityProvider.EMBEDDING_MODEL_ID, embeddingModel.trim())
                    }
                },
                modifier = Modifier.testTag("budget_save"),
            ) {
                Text("保存预算")
            }
            if (localMessage.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(localMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (state.actionMessage.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(state.actionMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
