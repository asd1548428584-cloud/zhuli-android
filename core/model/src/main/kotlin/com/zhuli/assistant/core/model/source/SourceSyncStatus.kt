package com.zhuli.assistant.core.model.source

import java.util.Locale

/**
 * P3：每个数据来源最近一次同步尝试与最近一次成功同步的最小记录。
 * 只包含固定结果码、计数与时间戳；不含来源正文、标题、正文摘要或任何秘密。
 */
data class SourceSyncStatus(
    val lastAttemptAt: Long,
    val lastCode: String,
    val lastCreated: Int,
    val lastSuccessAt: Long? = null,
    val lastSuccessCreated: Int = 0,
)

/** 同步状态在设置表内的安全编码（无 schema 变更；不进入 SettingsRegistry 的用户可配置项）。 */
object SourceSyncStatusCodec {
    private const val PREFIX = "diagnostic.source_sync."
    private const val UNKNOWN = "UNKNOWN"

    fun settingId(sourceType: String): String = PREFIX + sourceType.lowercase(Locale.ROOT)

    fun encode(status: SourceSyncStatus): String = listOf(
        status.lastAttemptAt.coerceAtLeast(0L).toString(),
        sanitizeCode(status.lastCode),
        status.lastCreated.coerceAtLeast(0).toString(),
        (status.lastSuccessAt ?: -1L).toString(),
        status.lastSuccessCreated.coerceAtLeast(0).toString(),
    ).joinToString("|")

    fun decode(raw: String?): SourceSyncStatus? {
        val parts = raw?.split('|') ?: return null
        if (parts.size != 5) return null
        val attemptAt = parts[0].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        val code = parts[1].takeIf(::isSafeCode) ?: return null
        val created = parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val successAt = parts[3].toLongOrNull() ?: return null
        val successCreated = parts[4].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        return SourceSyncStatus(
            lastAttemptAt = attemptAt,
            lastCode = code,
            lastCreated = created,
            lastSuccessAt = successAt.takeIf { it >= 0L },
            lastSuccessCreated = successCreated,
        )
    }

    /** 只有 OK 与 EMPTY 代表本轮同步正常结束；其他都是需要展示原因的失败/未同步状态。 */
    fun isSuccessCode(code: String): Boolean = code == "SYNC_OK" || code == "SYNC_EMPTY"

    private fun sanitizeCode(code: String): String {
        val normalized = code.uppercase(Locale.ROOT)
            .map { ch -> if (ch in 'A'..'Z' || ch == '_' || ch in '0'..'9') ch else '_' }
            .joinToString("")
            .take(64)
        return normalized.ifEmpty { UNKNOWN }
    }

    private fun isSafeCode(code: String): Boolean =
        code.isNotEmpty() && code.length <= 64 &&
            code.all { ch -> ch in 'A'..'Z' || ch == '_' || ch in '0'..'9' }
}
