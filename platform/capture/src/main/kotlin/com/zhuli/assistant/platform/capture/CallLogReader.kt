package com.zhuli.assistant.platform.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 通话记录元数据（V1.4 §11.5：只读元数据，号码脱敏后返回，不返回完整号码给模型）。
 */
data class CallRecord(
    /** 脱敏后的号码（如 138****5678 / ****1234）；未知时 null。 */
    val numberMasked: String?,
    val callType: Int,
    val timestampMillis: Long,
    val durationSeconds: Long,
    val cachedName: String?,
)

/** 号码脱敏工具（纯函数，可单测）。 */
object CallLogMasker {

    /**
     * 保留结构但不泄露完整号码：
     * - 位数 <= 4：全部遮盖；
     * - 5-6 位：保留末 2 位；
     * - >= 7 位：保留前 3 位 + 末 4 位（常见手机号段）。
     */
    fun maskNumber(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        return when {
            digits.length <= 4 -> "****"
            digits.length <= 6 -> "***${digits.takeLast(2)}"
            else -> "${digits.take(3)}****${digits.takeLast(4)}"
        }
    }
}

class CallLogReader(private val context: Context) {

    suspend fun readRecent(limit: Int = DEFAULT_LIMIT): List<CallRecord> =
        withContext(Dispatchers.IO) {
            runCatching { readRecentBlocking(limit) }.getOrDefault(emptyList())
        }

    private fun readRecentBlocking(limit: Int): List<CallRecord> {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALL_LOG,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }

        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
        )
        val records = mutableListOf<CallRecord>()
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            projection,
            null,
            null,
            "${CallLog.Calls.DATE} DESC",
        )?.use { cursor ->
            val idxNumber = cursor.getColumnIndex(CallLog.Calls.NUMBER)
            val idxName = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
            val idxType = cursor.getColumnIndex(CallLog.Calls.TYPE)
            val idxDate = cursor.getColumnIndex(CallLog.Calls.DATE)
            val idxDuration = cursor.getColumnIndex(CallLog.Calls.DURATION)
            while (cursor.moveToNext() && records.size < limit) {
                records += CallRecord(
                    numberMasked = CallLogMasker.maskNumber(cursor.getStringSafe(idxNumber)),
                    callType = cursor.getIntSafe(idxType),
                    timestampMillis = cursor.getLongSafe(idxDate),
                    durationSeconds = cursor.getLongSafe(idxDuration),
                    cachedName = cursor.getStringSafe(idxName),
                )
            }
        }
        return records
    }

    companion object {
        const val DEFAULT_LIMIT = 100
    }
}
