package com.zhuli.assistant.backup

import android.content.Context
import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import com.zhuli.assistant.core.backup.BackupDecryptionException
import com.zhuli.assistant.core.backup.EncryptedBackupCipher
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.BackupKind
import com.zhuli.assistant.core.data.repository.BackupManifestRepository
import com.zhuli.assistant.core.data.repository.BackupManifestRecord
import com.zhuli.assistant.core.data.repository.BackupStatus
import com.zhuli.assistant.di.AppContainer
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface BackupExportResult {
    data class Success(val file: File, val sizeBytes: Long, val sha256: String) : BackupExportResult
    data class Failed(val code: String) : BackupExportResult
}

sealed interface BackupPreviewResult {
    data class Success(val preview: BackupPreview) : BackupPreviewResult
    data class Failed(val code: String) : BackupPreviewResult
}

sealed interface BackupRestoreResult {
    data object RequiresRestart : BackupRestoreResult
    data class Failed(val code: String) : BackupRestoreResult
}

/**
 * 应用层加密备份服务（A11）：导出 / 预览 / 确认恢复。
 *
 * 安全口径：
 * - 备份内容是数据库逻辑快照（允许表清单），不含 Keystore 密钥、不含 API Key（provider_config 无密钥列，
 *   且编解码层对疑似密钥列 fail-closed）。
 * - 导出文件用用户口令经 PBKDF2(210k) 派生密钥 AES-256-GCM 加密（ZLB1 容器）。
 * - 恢复仅在 confirmed=true 时执行；单事务内反向删除 + 正向插入，失败回滚；恢复后需重启以刷新 Room 缓存。
 */
class BackupService(
    private val context: Context,
    private val cipher: EncryptedBackupCipher = EncryptedBackupCipher(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun exportSnapshot(
        handle: AppContainer.Bootstrapped,
        password: CharArray,
        targetFile: File,
        includeDiagnostics: Boolean = true,
    ): BackupExportResult = withContext(Dispatchers.IO) {
        val weak = validatePassword(password)
        if (weak != null) return@withContext BackupExportResult.Failed(weak)

        val snapshot = try {
            readSnapshot(handle.database.openHelper.writableDatabase, includeDiagnostics)
        } catch (_: Exception) {
            return@withContext BackupExportResult.Failed("BACKUP_READ_FAILED")
        }
        val json = try {
            BackupSnapshotCodec.encode(snapshot)
        } catch (_: BackupFormatException) {
            return@withContext BackupExportResult.Failed("BACKUP_FORMAT_INVALID")
        } catch (_: Exception) {
            return@withContext BackupExportResult.Failed("BACKUP_FORMAT_INVALID")
        }
        val container = try {
            cipher.encrypt(json, password)
        } catch (_: Exception) {
            return@withContext BackupExportResult.Failed("BACKUP_ENCRYPT_FAILED")
        }
        val sha = BackupFormat.sha256Hex(container)
        val written = try {
            writeAtomic(targetFile, container)
        } catch (_: Exception) {
            return@withContext BackupExportResult.Failed("BACKUP_EXPORT_IO_FAILED")
        }
        recordManifest(
            handle = handle,
            fileName = written.name,
            kind = BackupKind.USER_EXPORT,
            createdAt = written.lastModified(),
            sizeBytes = written.length(),
            sha256 = sha,
            status = BackupStatus.VERIFIED,
            notes = "user export; schema=${snapshot.schemaVersion}",
        )
        BackupExportResult.Success(written, written.length(), sha)
    }

    suspend fun previewImport(
        handle: AppContainer.Bootstrapped,
        containerBytes: ByteArray,
        password: CharArray,
    ): BackupPreviewResult = withContext(Dispatchers.IO) {
        val plaintext = try {
            cipher.decrypt(containerBytes, password)
        } catch (_: BackupDecryptionException) {
            return@withContext BackupPreviewResult.Failed("BACKUP_DECRYPT_FAILED")
        } catch (_: Exception) {
            return@withContext BackupPreviewResult.Failed("BACKUP_DECRYPT_FAILED")
        }
        val preview = try {
            BackupSnapshotCodec.preview(plaintext, ZhuliDatabase.VERSION)
        } catch (_: BackupFormatException) {
            return@withContext BackupPreviewResult.Failed("BACKUP_FORMAT_INVALID")
        } catch (_: Exception) {
            return@withContext BackupPreviewResult.Failed("BACKUP_FORMAT_INVALID")
        }
        BackupPreviewResult.Success(preview)
    }

    suspend fun restoreSnapshot(
        handle: AppContainer.Bootstrapped,
        containerBytes: ByteArray,
        password: CharArray,
        confirmed: Boolean,
    ): BackupRestoreResult = withContext(Dispatchers.IO) {
        if (!confirmed) return@withContext BackupRestoreResult.Failed("BACKUP_RESTORE_NOT_CONFIRMED")
        val weak = validatePassword(password)
        if (weak != null) return@withContext BackupRestoreResult.Failed(weak)

        val plaintext = try {
            cipher.decrypt(containerBytes, password)
        } catch (_: BackupDecryptionException) {
            return@withContext BackupRestoreResult.Failed("BACKUP_DECRYPT_FAILED")
        } catch (_: Exception) {
            return@withContext BackupRestoreResult.Failed("BACKUP_DECRYPT_FAILED")
        }
        val snapshot = try {
            BackupSnapshotCodec.decode(plaintext)
        } catch (_: BackupFormatException) {
            return@withContext BackupRestoreResult.Failed("BACKUP_FORMAT_INVALID")
        } catch (_: Exception) {
            return@withContext BackupRestoreResult.Failed("BACKUP_FORMAT_INVALID")
        }
        try {
            BackupSnapshotCodec.validateSchema(snapshot, ZhuliDatabase.VERSION)
        } catch (_: BackupFormatException) {
            return@withContext BackupRestoreResult.Failed("BACKUP_SCHEMA_MISMATCH")
        }

        // 恢复前写自动恢复点（best-effort；事务本身已提供回滚）。
        writeAutoRecoveryPoint(handle, password, snapshot)

        val db = handle.database.openHelper.writableDatabase
        try {
            db.execSQL("PRAGMA defer_foreign_keys=ON")
            db.beginTransaction()
            try {
                snapshot.tables
                    .sortedBy { BackupTableOrder.index(it.name) }
                    .asReversed()
                    .forEach { table -> db.execSQL("DELETE FROM `${table.name}`") }
                snapshot.tables
                    .sortedBy { BackupTableOrder.index(it.name) }
                    .forEach { table ->
                        val cols = table.columns.joinToString(",") { "`$it`" }
                        val placeholders = table.columns.joinToString(",") { "?" }
                        val sql = "INSERT INTO `${table.name}` ($cols) VALUES ($placeholders)"
                        table.rows.forEach { row ->
                            db.execSQL(sql, row.map { bindArg(it) }.toTypedArray())
                        }
                    }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (_: Exception) {
            return@withContext BackupRestoreResult.Failed("BACKUP_RESTORE_FAILED")
        }

        recordManifest(
            handle = handle,
            fileName = "restore-${BackupFormat.formatStamp(clock())}",
            kind = BackupKind.USER_EXPORT,
            createdAt = clock(),
            sizeBytes = plaintext.size.toLong(),
            sha256 = BackupFormat.sha256Hex(plaintext),
            status = BackupStatus.RESTORED,
            notes = "user restore; schema=${snapshot.schemaVersion}",
        )
        BackupRestoreResult.RequiresRestart
    }

    // ---- helpers ----

    private fun validatePassword(password: CharArray): String? {
        if (password.isEmpty()) return "EMPTY_BACKUP_PASSWORD"
        val text = String(password)
        if (text.isBlank() || text.length < 8) return "WEAK_BACKUP_PASSWORD"
        return null
    }

    private fun readSnapshot(db: SupportSQLiteDatabase, includeDiagnostics: Boolean): BackupSnapshot {
        val tables = mutableListOf<SnapshotTable>()
        for (name in BackupTableOrder.INSERT_ORDER) {
            if (!includeDiagnostics && name == "diagnostic_event") continue
            if (!tableExists(db, name)) continue
            val columns = readColumns(db, name)
            val rows = readRows(db, name, columns)
            tables.add(SnapshotTable(name = name, columns = columns, rows = rows))
        }
        return BackupSnapshot(
            createdAt = clock(),
            schemaVersion = ZhuliDatabase.VERSION,
            tables = tables,
        )
    }

    private fun tableExists(db: SupportSQLiteDatabase, name: String): Boolean {
        val cursor = db.query("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf<Any?>(name))
        return try {
            cursor.use {
                it.moveToFirst() && it.count > 0
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun readColumns(db: SupportSQLiteDatabase, name: String): List<String> {
        val cursor = db.query("PRAGMA table_info($name)")
        val columns = mutableListOf<String>()
        cursor.use {
            while (it.moveToNext()) {
                columns.add(it.getString(it.getColumnIndexOrThrow("name")))
            }
        }
        return columns
    }

    private fun readRows(db: SupportSQLiteDatabase, name: String, columns: List<String>): List<List<SnapshotValue>> {
        val cursor = db.query("SELECT * FROM $name")
        val rows = mutableListOf<List<SnapshotValue>>()
        cursor.use {
            while (it.moveToNext()) {
                val row = ArrayList<SnapshotValue>(columns.size)
                for (index in 0 until columns.size) {
                    row.add(readCell(it, index))
                }
                rows.add(row)
            }
        }
        return rows
    }

    private fun readCell(cursor: Cursor, index: Int): SnapshotValue = when (cursor.getType(index)) {
        Cursor.FIELD_TYPE_NULL -> SnapshotValue.Null
        Cursor.FIELD_TYPE_INTEGER -> SnapshotValue.IntValue(cursor.getLong(index))
        Cursor.FIELD_TYPE_FLOAT -> SnapshotValue.RealValue(cursor.getDouble(index))
        Cursor.FIELD_TYPE_STRING -> {
            val s = cursor.getString(index) ?: ""
            if (s.length > BackupFormat.MAX_STRING_LENGTH) {
                throw BackupFormatException("BACKUP_TOO_LARGE")
            }
            SnapshotValue.TextValue(s)
        }
        Cursor.FIELD_TYPE_BLOB -> {
            val bytes = cursor.getBlob(index) ?: ByteArray(0)
            if (bytes.size > BackupFormat.MAX_BLOB_BYTES) {
                throw BackupFormatException("BACKUP_TOO_LARGE")
            }
            SnapshotValue.BlobValue(Base64.getEncoder().encodeToString(bytes))
        }
        else -> SnapshotValue.Null
    }

    private fun bindArg(value: SnapshotValue): Any? = when (value) {
        SnapshotValue.Null -> null
        is SnapshotValue.IntValue -> value.value
        is SnapshotValue.RealValue -> value.value
        is SnapshotValue.TextValue -> value.value
        is SnapshotValue.BlobValue -> Base64.getDecoder().decode(value.base64)
    }

    private fun writeAtomic(target: File, bytes: ByteArray): File {
        val dir = target.parentFile?.takeIf { it.exists() || it.mkdirs() } ?: target.parentFile
            ?: throw IllegalStateException("BACKUP_EXPORT_IO_FAILED")
        val tmp = File(dir, target.name + ".tmp")
        FileOutputStream(tmp).use { out -> out.write(bytes) }
        val final = uniqueTarget(dir, target.name)
        if (!tmp.renameTo(final)) {
            Files.move(tmp.toPath(), final.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return final
    }

    private fun uniqueTarget(dir: File, baseName: String): File {
        var file = File(dir, baseName)
        var counter = 1
        while (file.exists()) {
            val dot = baseName.lastIndexOf('.')
            val stem = if (dot > 0) baseName.substring(0, dot) else baseName
            val ext = if (dot > 0) baseName.substring(dot) else ""
            file = File(dir, "$stem-$counter$ext")
            counter++
        }
        return file
    }

    private suspend fun writeAutoRecoveryPoint(handle: AppContainer.Bootstrapped, password: CharArray, snapshot: BackupSnapshot) {
        runCatching {
            val dir = File(context.filesDir, BACKUP_DIR).apply { mkdirs() }
            val file = File(dir, "pre_restore_auto_${BackupFormat.formatStamp(clock())}.zlb")
            val json = BackupSnapshotCodec.encode(snapshot)
            val container = cipher.encrypt(json, password)
            FileOutputStream(file).use { out -> out.write(container) }
            recordManifest(
                handle = handle,
                fileName = file.name,
                kind = BackupKind.LOCAL_RECOVERY,
                createdAt = file.lastModified(),
                sizeBytes = file.length(),
                sha256 = BackupFormat.sha256Hex(container),
                status = BackupStatus.CREATED,
                notes = "auto recovery point before restore",
            )
        }
    }

    private suspend fun recordManifest(
        handle: AppContainer.Bootstrapped,
        fileName: String,
        kind: String,
        createdAt: Long,
        sizeBytes: Long,
        sha256: String,
        status: String,
        notes: String?,
    ) {
        val repo = BackupManifestRepository(handle.database.backupManifestDao())
        repo.record(
            BackupManifestRecord(
                id = 0L,
                fileName = fileName,
                kind = kind,
                createdAt = createdAt,
                schemaVersion = ZhuliDatabase.VERSION,
                sizeBytes = sizeBytes,
                sha256 = sha256,
                formatVersion = BackupFormat.FORMAT_VERSION.toString(),
                status = status,
                notes = notes,
            ),
        )
    }

    fun backupsDir(): File = File(context.filesDir, BACKUP_DIR).apply { mkdirs() }

    companion object {
        private const val BACKUP_DIR = "backups"
    }
}
