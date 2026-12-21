package com.zhuli.assistant.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zhuli.assistant.backup.BackupExportResult
import com.zhuli.assistant.backup.BackupPreviewResult
import com.zhuli.assistant.backup.BackupRestoreResult
import com.zhuli.assistant.backup.BackupService
import com.zhuli.assistant.backup.BackupFormat
import com.zhuli.assistant.core.data.repository.BackupManifestRecord
import com.zhuli.assistant.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class BackupUiState(
    val loading: Boolean = true,
    val bootBlockedCode: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val recentManifests: List<BackupManifestRecord> = emptyList(),
    val preview: com.zhuli.assistant.backup.BackupPreview? = null,
    val exportFileName: String? = null,
    val exportSizeBytes: Long? = null,
    val pendingBytes: ByteArray? = null,
    val pendingFileName: String? = null,
)

/**
 * 备份页 ViewModel（A11）：导出 / 预览 / 确认恢复 / 清单。
 * 所有 IO 与加解密在 Dispatchers.IO；异常一律映射为固定错误码，不展示原始异常。
 */
class BackupViewModel(
    private val container: AppContainer,
    private val context: Context,
) : ViewModel() {
    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    private var handle: AppContainer.Bootstrapped? = null
    private val service = BackupService(context)

    init {
        viewModelScope.launch {
            when (val outcome = withContext(Dispatchers.IO) { container.bootstrap() }) {
                is AppContainer.BootOutcome.Blocked -> _uiState.update {
                    it.copy(loading = false, bootBlockedCode = outcome.code)
                }

                is AppContainer.BootOutcome.Ready -> {
                    handle = outcome.handle
                    refresh()
                    _uiState.update { it.copy(loading = false) }
                }
            }
        }
    }

    fun refresh() {
        val h = handle ?: return
        viewModelScope.launch {
            val records = withContext(Dispatchers.IO) {
                com.zhuli.assistant.core.data.repository.BackupManifestRepository(
                    h.database.backupManifestDao(),
                ).recent(20)
            }
            _uiState.update { it.copy(recentManifests = records) }
        }
    }

    /** 导出到应用私有 backups 目录，并返回文件名/大小。 */
    fun export(password: CharArray) {
        val h = handle ?: return
        if (_uiState.value.busy) return
        _uiState.update {
            it.copy(busy = true, message = null, exportFileName = null, exportSizeBytes = null)
        }
        viewModelScope.launch {
            val dir = service.backupsDir()
            val target = File(dir, BackupFormat.defaultFileName())
            val result = withContext(Dispatchers.IO) { service.exportSnapshot(h, password, target) }
            val message = when (result) {
                is BackupExportResult.Success -> "已导出：${result.file.name}（${formatSize(result.sizeBytes)}）"
                is BackupExportResult.Failed -> friendlyBackupCode(result.code)
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    message = message,
                    exportFileName = (result as? BackupExportResult.Success)?.file?.name,
                    exportSizeBytes = (result as? BackupExportResult.Success)?.sizeBytes,
                )
            }
            password.fill('\u0000'.toChar())
            refresh()
        }
    }

    /** 选择文件后读取字节并预览。 */
    fun previewFile(uri: Uri, password: CharArray) {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            }
            _uiState.update { it.copy(pendingBytes = bytes, pendingFileName = uri.lastPathSegment, preview = null) }
            preview(password)
        }
    }

    /** 用已选文件字节预览。 */
    fun preview(password: CharArray) {
        val h = handle ?: return
        val bytes = _uiState.value.pendingBytes
        if (bytes == null) {
            _uiState.update { it.copy(busy = false, message = "请先选择备份文件") }
            return
        }
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null, preview = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { service.previewImport(h, bytes.copyOf(), password) }
            val message = when (result) {
                is BackupPreviewResult.Success -> null
                is BackupPreviewResult.Failed -> friendlyBackupCode(result.code)
            }
            _uiState.update {
                it.copy(busy = false, message = message, preview = (result as? BackupPreviewResult.Success)?.preview)
            }
            password.fill('\u0000'.toChar())
        }
    }

    /** 确认恢复（仅 confirmed）。 */
    fun confirmRestore(password: CharArray) {
        val h = handle ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val bytes = _uiState.value.pendingBytes ?: ByteArray(0)
            val result = withContext(Dispatchers.IO) {
                service.restoreSnapshot(h, bytes.copyOf(), password, confirmed = true)
            }
            val message = when (result) {
                BackupRestoreResult.RequiresRestart -> "恢复完成，请重启 App 以加载恢复后的数据"
                is BackupRestoreResult.Failed -> friendlyBackupCode(result.code)
            }
            _uiState.update { it.copy(busy = false, message = message, preview = null) }
            password.fill('\u0000'.toChar())
            refresh()
        }
    }

    fun cancelPreview() {
        _uiState.update {
            it.copy(preview = null, pendingBytes = null, pendingFileName = null, message = null)
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun lastExportFile(): File? {
        val name = _uiState.value.exportFileName ?: return null
        return File(service.backupsDir(), name)
    }

    companion object {
        fun formatSize(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
            else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        }

        fun friendlyBackupCode(code: String): String = when (code) {
            "EMPTY_BACKUP_PASSWORD" -> "备份口令不能为空"
            "WEAK_BACKUP_PASSWORD" -> "备份口令至少 8 个字符且不能全为空白"
            "BACKUP_DECRYPT_FAILED" -> "解密失败：口令错误或文件已损坏"
            "BACKUP_FORMAT_INVALID" -> "备份格式无效或已损坏"
            "BACKUP_UNSUPPORTED_FORMAT" -> "不支持的备份格式版本"
            "BACKUP_SCHEMA_MISMATCH" -> "备份与当前数据库结构不匹配，已拒绝恢复"
            "BACKUP_TABLE_NOT_ALLOWED" -> "备份包含不允许的表"
            "BACKUP_COLUMN_INVALID" -> "备份包含无效列"
            "BACKUP_ROW_MISMATCH" -> "备份行列数不匹配"
            "BACKUP_TOO_LARGE" -> "备份文件过大"
            "BACKUP_RESTORE_NOT_CONFIRMED" -> "未确认，已取消恢复"
            "BACKUP_RESTORE_FAILED" -> "恢复失败，已回滚"
            "BACKUP_EXPORT_IO_FAILED" -> "导出写入失败"
            "BACKUP_READ_FAILED" -> "读取数据库失败"
            "BACKUP_ENCRYPT_FAILED" -> "加密失败"
            else -> "操作失败：$code"
        }
    }
}
