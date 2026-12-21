package com.zhuli.assistant.core.brief

/** 勿扰时段。分钟数从 00:00 起；支持跨午夜（22:00–07:00 即 1320–420）。 */
object QuietHoursPolicy {
    fun isQuietAt(minuteOfDay: Int, quietStartMinute: Int, quietEndMinute: Int, enabled: Boolean): Boolean {
        if (!enabled) return false
        val now = Math.floorMod(minuteOfDay, 1440)
        val start = Math.floorMod(quietStartMinute, 1440)
        val end = Math.floorMod(quietEndMinute, 1440)
        if (start == end) return false
        return if (start < end) now in start until end else now >= start || now < end
    }

    /**
     * 只有用户明确指定为紧急级别的事项才能走紧急通知路径；默认所有建议都遵守勿扰。
     * 不默认绕过系统勿扰模式，也不因为模型自称"紧急"而放行。
     */
    fun canNotify(
        suggestion: ProactiveSuggestion,
        minuteOfDay: Int,
        quietEnabled: Boolean,
        quietStartMinute: Int,
        quietEndMinute: Int,
        userDefinedEmergencyIds: Set<String>,
    ): Boolean {
        if (!isQuietAt(minuteOfDay, quietStartMinute, quietEndMinute, quietEnabled)) return true
        return suggestion.id in userDefinedEmergencyIds &&
            suggestion.priority == SuggestionPriority.USER_DEFINED_EMERGENCY
    }
}

/**
 * 主动建议频率限制：每日最多 N 条，且两条之间至少间隔 minIntervalMillis。
 * 纯函数，调用方持久化 lastSentAt 与当日计数。不自动放宽用户设置。
 */
object ProactiveRateLimiter {
    fun canSend(
        nowMillis: Long,
        lastSentAtMillis: Long?,
        sentToday: Int,
        dailyLimit: Int,
        minIntervalMillis: Long,
    ): QuietHoursDecision {
        if (dailyLimit > 0 && sentToday >= dailyLimit) return QuietHoursDecision.SUPPRESSED_RATE_LIMITED
        if (lastSentAtMillis != null && minIntervalMillis > 0 &&
            nowMillis - lastSentAtMillis < minIntervalMillis
        ) {
            return QuietHoursDecision.SUPPRESSED_RATE_LIMITED
        }
        return QuietHoursDecision.ALLOWED
    }
}

/**
 * 主动发现的阈值策略（A9）：只把有证据、超过阈值的观察交给用户，不把偶然异常固化。
 */
object ProactiveSuggestionPolicy {
    data class Observation(
        val kind: SuggestionKind,
        val evidenceCount: Int,
        val independentSourceCount: Int,
        val confidence: Double,
        val repeatedAcrossDays: Int,
    )

    fun shouldSurface(observation: Observation): Boolean {
        if (observation.evidenceCount <= 0 || observation.independentSourceCount <= 0) return false
        if (observation.confidence < 0.5) return false
        return when (observation.kind) {
            SuggestionKind.TASK_DUE -> true
            SuggestionKind.SCHEDULE_CONFLICT -> observation.evidenceCount >= 2
            SuggestionKind.PROJECT_STALLED -> observation.repeatedAcrossDays >= 3 && observation.confidence >= 0.7
            SuggestionKind.HABIT_CHANGE -> observation.repeatedAcrossDays >= 5 && observation.independentSourceCount >= 2
            SuggestionKind.MEMORY_CONFLICT -> observation.evidenceCount >= 2
            SuggestionKind.OTHER -> observation.evidenceCount >= 2 && observation.confidence >= 0.7
        }
    }
}
