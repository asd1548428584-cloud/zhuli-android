package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.ai.BudgetPeriods
import com.zhuli.assistant.core.data.db.ApiUsageDao
import com.zhuli.assistant.core.data.db.ApiUsageEntity
import java.time.ZoneId

data class UsageSummary(
    val todayCostMicros: Long = 0,
    val monthCostMicros: Long = 0,
    val todayRequests: Int = 0,
    val monthRequests: Int = 0,
    val totalRequests: Int = 0,
)

class UsageRepository(
    private val dao: ApiUsageDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun record(
        requestId: String,
        providerId: String,
        modelId: String,
        purpose: String,
        inputTokens: Long,
        outputTokens: Long,
        totalTokens: Long,
        estimatedCostMicros: Long,
        usageEstimated: Boolean,
        success: Boolean,
        retryCount: Int,
        latencyMs: Long,
        errorCode: String?,
        requestedAt: Long,
    ): Long? = try {
        dao.insert(
            ApiUsageEntity(
                requestId = requestId,
                providerId = providerId,
                modelId = modelId,
                purpose = purpose,
                requestedAt = requestedAt,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                totalTokens = totalTokens,
                estimatedCostMicros = estimatedCostMicros,
                usageEstimated = usageEstimated,
                success = success,
                retryCount = retryCount,
                latencyMs = latencyMs,
                errorCode = errorCode,
            ),
        )
    } catch (_: Exception) {
        null
    }

    suspend fun summary(
        nowMillis: Long = clock(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): UsageSummary {
        return try {
            val dayStart = BudgetPeriods.startOfDayMillis(nowMillis, zone)
            val dayEnd = BudgetPeriods.startOfNextDayMillis(nowMillis, zone)
            val monthStart = BudgetPeriods.startOfMonthMillis(nowMillis, zone)
            val monthEnd = BudgetPeriods.startOfNextMonthMillis(nowMillis, zone)
            UsageSummary(
                todayCostMicros = dao.sumCostBetween(dayStart, dayEnd),
                monthCostMicros = dao.sumCostBetween(monthStart, monthEnd),
                todayRequests = dao.countBetween(dayStart, dayEnd),
                monthRequests = dao.countBetween(monthStart, monthEnd),
                totalRequests = dao.countAll(),
            )
        } catch (_: Exception) {
            UsageSummary()
        }
    }

    suspend fun spentBetween(fromMillis: Long, toMillis: Long): Long = try {
        dao.sumCostBetween(fromMillis, toMillis)
    } catch (_: Exception) {
        0L
    }

    suspend fun recent(limit: Int = 10): List<ApiUsageEntity> = try {
        dao.recent(limit.coerceIn(1, 100))
    } catch (_: Exception) {
        emptyList()
    }
}
