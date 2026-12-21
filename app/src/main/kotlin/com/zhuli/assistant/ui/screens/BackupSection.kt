package com.zhuli.assistant.ui.screens

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.backup.BackupFormat
import com.zhuli.assistant.backup.BackupPreview
import com.zhuli.assistant.core.data.repository.BackupManifestRecord
import com.zhuli.assistant.ui.BackupUiState
import com.zhuli.assistant.ui.BackupViewModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 备份设置区（A11）：加密导出 / 导入预览 / 确认恢复 / 备份清单。
 * 自包含：直接取 ZhuliApplication.container 并创建 BackupViewModel；供设置页后续插入 `item { BackupSection() }`。
 */
@Composable
fun BackupSection() {
    val context = LocalContext.current
    val container = (context.applicationContext as ZhuliApplication).container
    val viewModel: BackupViewModel = viewModel { BackupViewModel(container, context.applicationContext) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val password = remember { mutableStateOf("") }
    val confirmPassword = remember { mutableStateOf("") }
    val selectedUri = remember { mutableStateOf<android.net.Uri?>(null) }
    val confirmRestoreVisible = remember { mutableStateOf(false) }
    val confirmText = remember { mutableStateOf("") }

    LaunchedEffect(state.exportFileName) {
        if (state.exportFileName != null) {
            password.value = ""
            confirmPassword.value = ""
        }
    }

    Column(modifier = Modifier.fillMaxWidth().testTag("backup_section")) {
        ExportCard(
            state = state,
            password = password,
            confirmPassword = confirmPassword,
            onExport = {
                val chars = password.value.toCharArray()
                viewModel.export(chars)
            },
            onSaveAs = { uri ->
                val file = viewModel.lastExportFile()
                if (file != null && uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(file.readBytes())
                    }
                }
            },
        )

        ImportCard(
            state = state,
            password = password,
            selectedUri = selectedUri,
            onPickFile = { uri ->
                selectedUri.value = uri
                viewModel.previewFile(uri, password.value.toCharArray())
            },
            onPreview = {
                selectedUri.value?.let { uri ->
                    viewModel.previewFile(uri, password.value.toCharArray())
                }
            },
            onRequestRestore = { confirmRestoreVisible.value = true },
        )

        ManifestList(state = state)
    }

    val onCancelRestore = {
        confirmRestoreVisible.value = false
        confirmText.value = ""
    }
    val onConfirmRestore = {
        viewModel.confirmRestore(password.value.toCharArray())
        confirmRestoreVisible.value = false
        confirmText.value = ""
    }

    if (confirmRestoreVisible.value) {
        AlertDialog(
            onDismissRequest = {
                confirmRestoreVisible.value = false
                confirmText.value = ""
            },
            title = { Text("确认恢复") },
            text = {
                Column {
                    Text("恢复将覆盖当前数据库的允许表内容。请输入「恢复」以确认。")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirmText.value,
                        onValueChange = { confirmText.value = it },
                        label = { Text("输入“恢复”确认") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("backup_confirm_text"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = onConfirmRestore,
                    enabled = confirmText.value == "恢复",
                    modifier = Modifier.testTag("backup_confirm_restore"),
                ) {
                    Text("确认恢复")
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelRestore) { Text("取消") }
            },
        )
    }
}

@Composable
private fun ExportCard(
    state: BackupUiState,
    password: androidx.compose.runtime.MutableState<String>,
    confirmPassword: androidx.compose.runtime.MutableState<String>,
    onExport: () -> Unit,
    onSaveAs: (android.net.Uri?) -> Unit,
) {
    val createDocument = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> onSaveAs(uri) }

    Card(modifier = Modifier.fillMaxWidth().testTag("backup_export_card")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("导出加密备份", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "生成用户口令加密的数据库快照，写入应用私有目录；不包含 API Key 与 Keystore 密钥。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = password.value,
                onValueChange = { password.value = it },
                label = { Text("备份口令（至少 8 位）") },
                singleLine = true,
                enabled = !state.busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().testTag("backup_password"),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = confirmPassword.value,
                onValueChange = { confirmPassword.value = it },
                label = { Text("确认口令") },
                singleLine = true,
                enabled = !state.busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().testTag("backup_password_confirm"),
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onExport,
                    enabled = !state.busy && password.value.length >= 8 && password.value == confirmPassword.value,
                    modifier = Modifier.weight(1f).testTag("backup_export_button"),
                ) {
                    Text(if (state.busy) "导出中…" else "导出到文件")
                }
                OutlinedButton(
                    onClick = {
                        val name = state.exportFileName ?: BackupFormat.defaultFileName()
                        createDocument.launch(name)
                    },
                    enabled = !state.busy && state.exportFileName != null,
                    modifier = Modifier.testTag("backup_export_saveas_button"),
                ) {
                    Text("另存到…")
                }
            }
            state.exportFileName?.let { fileName ->
                Spacer(Modifier.height(6.dp))
                Text(
                    "已保存：$fileName（${state.exportSizeBytes?.let { BackupViewModel.formatSize(it) } ?: ""}）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            state.message?.let { message ->
                Spacer(Modifier.height(4.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (message.startsWith("已导出") || message.startsWith("恢复完成")) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.testTag("backup_message"),
                )
            }
        }
    }
}

@Composable
private fun ImportCard(
    state: BackupUiState,
    password: androidx.compose.runtime.MutableState<String>,
    selectedUri: androidx.compose.runtime.MutableState<android.net.Uri?>,
    onPickFile: (android.net.Uri) -> Unit,
    onPreview: () -> Unit,
    onRequestRestore: () -> Unit,
) {
    val openDocument = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(onPickFile) }

    Card(modifier = Modifier.fillMaxWidth().testTag("backup_import_card")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("导入与恢复", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "选择 .zlb 加密备份 → 输入口令预览 → 确认后恢复。恢复后需重启 App。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        openDocument.launch(arrayOf("*/*"))
                    },
                    enabled = !state.busy,
                    modifier = Modifier.weight(1f).testTag("backup_import_button"),
                ) {
                    Text(if (state.pendingFileName != null) "重新选择文件" else "选择备份文件")
                }
                OutlinedButton(
                    onClick = onPreview,
                    enabled = !state.busy && selectedUri.value != null && password.value.isNotEmpty(),
                    modifier = Modifier.weight(1f).testTag("backup_preview_button"),
                ) {
                    Text("预览备份")
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = password.value,
                onValueChange = { password.value = it },
                label = { Text("备份口令") },
                singleLine = true,
                enabled = !state.busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().testTag("backup_import_password"),
            )
            state.pendingFileName?.let { name ->
                Spacer(Modifier.height(4.dp))
                Text("已选择：$name", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            state.preview?.let { preview ->
                Spacer(Modifier.height(8.dp))
                PreviewCard(preview = preview)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onRequestRestore,
                    enabled = !state.busy && preview.schemaMatches,
                    modifier = Modifier.fillMaxWidth().testTag("backup_restore_button"),
                ) {
                    Text(if (state.busy) "恢复中…" else "确认恢复")
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(preview: BackupPreview) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("备份预览", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                buildString {
                    append("创建时间：${formatTime(preview.createdAt)}\n")
                    append("结构版本：${preview.schemaVersion}\n")
                    append("表数：${preview.tableCount} · 行数：${preview.rowCount}\n")
                    append("表：${preview.tableNames.joinToString(", ")}")
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (preview.schemaMatches) {
                Text("结构匹配：可导入", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            } else {
                Text("结构不匹配：恢复将被拒绝", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            preview.warnings.forEach { warning ->
                Text("· $warning", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ManifestList(state: BackupUiState) {
    Text("备份清单", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth().testTag("backup_manifest_title"))
    Spacer(Modifier.height(4.dp))
    if (state.recentManifests.isEmpty()) {
        Text(
            "还没有备份记录。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("backup_manifest_list"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        state.recentManifests.forEach { record ->
            ManifestRow(record)
        }
    }
}

@Composable
private fun ManifestRow(record: BackupManifestRecord) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.fileName ?: "(未命名)",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(statusLabel(record.status), style = MaterialTheme.typography.labelSmall)
            }
            Text(
                buildString {
                    append(formatTime(record.createdAt))
                    append(" · ")
                    append(BackupViewModel.formatSize(record.sizeBytes))
                    append(" · ")
                    append(kindLabel(record.kind))
                    append(" · 结构 v${record.schemaVersion}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))

private fun statusLabel(status: String): String = when (status) {
    "CREATED" -> "已创建"
    "VERIFIED" -> "已校验"
    "RESTORED" -> "已恢复"
    "CORRUPT" -> "已损坏"
    else -> status
}

private fun kindLabel(kind: String): String = when (kind) {
    "LOCAL_RECOVERY" -> "自动恢复点"
    "USER_EXPORT" -> "用户导出"
    else -> kind
}
