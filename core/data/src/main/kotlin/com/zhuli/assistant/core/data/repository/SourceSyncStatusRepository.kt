package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.SettingValueEntity
import com.zhuli.assistant.core.data.db.SettingsDao
import com.zhuli.assistant.core.model.source.SourceSyncStatus
import com.zhuli.assistant.core.model.source.SourceSyncStatusCodec
import java.util.Locale

/**
 * P3：把每个来源的“最近同步尝试/最近成功同步”持久化到既有 settings 表。
 *
 * 使用固定的 `diagnostic.source_sync.<sourceType>` 内部设置键（不注册为 SettingsRegistry
 * 用户可配置项，不出现在设置 UI 的通用条目中）；只保存固定结果码、计数、时间戳，无正文/秘密，
 * 不新增 schema。
 */
class SourceSyncStatusRepository(
    private val dao: SettingsDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun read(sourceType: String): SourceSyncStatus? = try {
        SourceSyncStatusCodec.decode(dao.get(SourceSyncStatusCodec.settingId(sourceType))?.value)
    } catch (_: Exception) {
        null
    }

    suspend fun all(sourceTypes: List<String>): Map<String, SourceSyncStatus> =
        sourceTypes.mapNotNull { type -> read(type)?.let { status -> type to status } }.toMap()

    /**
     * 记录一次同步尝试。成功时同时推进最近成功时间；失败时保留此前最近成功记录，
     * 让 UI 能同时显示“上次成功”和“这次失败原因”。
     */
    suspend fun record(
        sourceType: String,
        code: String,
        created: Int,
        success: Boolean,
    ): SourceSyncStatus? = try {
        val previous = read(sourceType)
        val now = clock()
        val safeCode = code.uppercase(Locale.ROOT)
            .map { ch -> if (ch in 'A'..'Z' || ch == '_' || ch in '0'..'9') ch else '_' }
            .joinToString("")
            .take(64)
            .ifEmpty { "UNKNOWN" }
        val safeCreated = created.coerceAtLeast(0)
        val status = SourceSyncStatus(
            lastAttemptAt = now,
            lastCode = safeCode,
            lastCreated = safeCreated,
            lastSuccessAt = if (success) now else previous?.lastSuccessAt,
            lastSuccessCreated = if (success) safeCreated else previous?.lastSuccessCreated ?: 0,
        )
        dao.upsert(
            SettingValueEntity(
                settingId = SourceSyncStatusCodec.settingId(sourceType),
                value = SourceSyncStatusCodec.encode(status),
                updatedAt = now,
                updatedBy = "SYSTEM",
            ),
        )
        status
    } catch (_: Exception) {
        null
    }
}
