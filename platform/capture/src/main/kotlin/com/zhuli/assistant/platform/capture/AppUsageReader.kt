package com.zhuli.assistant.platform.capture

import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * App 使用情况（需要 PACKAGE_USAGE_STATS 特殊权限，未授权返回空）。
 *
 * 只读最近 [days] 天的前台时长与最后使用时间；不推断用户行为。
 */
data class UsageRecord(
    val packageName: String,
    val foregroundTimeMillis: Long,
    val lastUsedTimeMillis: Long?,
)

class AppUsageReader(private val context: Context) {

    suspend fun readRecent(days: Int = 1, limit: Int = DEFAULT_LIMIT): List<UsageRecord> =
        withContext(Dispatchers.IO) {
            runCatching { readRecentBlocking(days, limit) }.getOrDefault(emptyList())
        }

    private fun readRecentBlocking(days: Int, limit: Int): List<UsageRecord> {
        if (!isUsageStatsGranted()) return emptyList()
        val manager = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()

        val endTime = System.currentTimeMillis()
        val startTime = endTime - days.coerceAtLeast(1) * DAY_MILLIS
        val stats = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, startTime, endTime)
            ?: return emptyList()
        if (stats.isEmpty()) return emptyList()

        return stats
            .filter { it.packageName.isNotBlank() && it.totalTimeInForeground > 0 }
            .sortedByDescending { it.lastTimeUsed }
            .take(limit)
            .map { UsageRecord(it.packageName, it.totalTimeInForeground, it.lastTimeUsed) }
    }

    /**
     * PACKAGE_USAGE_STATS 是 AppOps 特殊权限：checkSelfPermission 通常为 DENIED，
     * 必须通过 AppOpsManager 检查实际授权状态。
     *
     * 公开给 app 层权限中心复用（SourceAccessManager），不引入 Android 依赖之外的逻辑。
     */
    fun isUsageStatsGranted(): Boolean {
        return try {
            val appOps = context.getSystemService(android.app.AppOpsManager::class.java)
            appOps != null &&
                appOps.checkOpNoThrow(
                    android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                ) == android.app.AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        const val DEFAULT_LIMIT = 100
        private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    }
}
