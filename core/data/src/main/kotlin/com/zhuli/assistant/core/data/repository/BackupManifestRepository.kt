package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.BackupManifestDao
import com.zhuli.assistant.core.data.db.BackupManifestEntity

/** 备份清单类型（§12.3）。 */
object BackupKind {
    const val LOCAL_RECOVERY = "LOCAL_RECOVERY"
    const val USER_EXPORT = "USER_EXPORT"
}

/** 备份清单状态。 */
object BackupStatus {
    const val CREATED = "CREATED"
    const val VERIFIED = "VERIFIED"
    const val RESTORED = "RESTORED"
    const val CORRUPT = "CORRUPT"
}

data class BackupManifestRecord(
    val id: Long,
    val fileName: String?,
    val kind: String,
    val createdAt: Long,
    val schemaVersion: Int,
    val sizeBytes: Long,
    val sha256: String,
    val formatVersion: String,
    val status: String,
    val notes: String?,
)

/** 备份清单持久化（§12.3）。只存文件名（不存绝对路径）与完整性哈希。 */
class BackupManifestRepository(
    private val dao: BackupManifestDao,
) {
    suspend fun record(record: BackupManifestRecord): Long = try {
        dao.insert(record.toEntity())
    } catch (_: Exception) {
        -1L
    }

    suspend fun recent(limit: Int = 20): List<BackupManifestRecord> = try {
        dao.recent(limit.coerceIn(1, 200)).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun BackupManifestRecord.toEntity() = BackupManifestEntity(
    id = 0L,
    fileName = fileName,
    kind = kind,
    createdAt = createdAt,
    schemaVersion = schemaVersion,
    sizeBytes = sizeBytes,
    sha256 = sha256,
    formatVersion = formatVersion,
    status = status,
    notes = notes,
)

private fun BackupManifestEntity.toDomain() = BackupManifestRecord(
    id = id,
    fileName = fileName,
    kind = kind,
    createdAt = createdAt,
    schemaVersion = schemaVersion,
    sizeBytes = sizeBytes,
    sha256 = sha256,
    formatVersion = formatVersion,
    status = status,
    notes = notes,
)
