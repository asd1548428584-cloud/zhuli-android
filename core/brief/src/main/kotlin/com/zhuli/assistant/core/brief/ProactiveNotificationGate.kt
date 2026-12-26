package com.zhuli.assistant.core.brief

/**
 * P6 主动提醒发通知前的统一门控配置（全部来自用户可修改的设置或由用户维护的提醒 ID）。
 *
 * 该门控只决定“要不要发出”，不负责实际调度/通知/回写；调用方传入已经计算好的
 * 当前分钟、最近一次送达时间、当日送达数与“同一提醒同一触发时刻是否已送达”。
 */
data class ProactiveGateConfig(
    val enabled: Boolean = true,
    val dndEnabled: Boolean = true,
    val quietStartMinute: Int = 22 * 60,
    val quietEndMinute: Int = 7 * 60,
    val minIntervalMinutes: Int = 30,
    val dailyLimit: Int = 8,
    val emergencyOverrideEnabled: Boolean = false,
    val emergencyReminderIds: Set<String> = emptySet(),
)

data class ProactiveGateInput(
    val reminderId: String,
    val triggerAtMillis: Long,
    val nowMillis: Long,
    val minuteOfDay: Int,
    val lastSentAtMillis: Long?,
    val sentToday: Int,
    val alreadyDeliveredForTrigger: Boolean,
)

enum class ProactiveGateDecision(val reason: String?) {
    ALLOW(null),
    DISABLED("DISABLED"),
    ALREADY_NOTIFIED("ALREADY_NOTIFIED"),
    RATE_LIMITED("RATE_LIMITED"),
    DO_NOT_DISTURB("DO_NOT_DISTURB"),
}

/**
 * P6 主动提醒门控（纯函数）。
 *
 * 优先级：总开关 → 同一触发时刻去重 → 每日上限/最小间隔 → 免打扰。
 * 只有“用户显式开启紧急覆盖、且该提醒 ID 在用户维护的紧急清单中”才能突破免打扰；
 * 紧急提醒仍然受去重、每日上限与最小间隔约束，模型不能自行把自己标记为紧急。
 */
object ProactiveNotificationGate {
    fun decide(config: ProactiveGateConfig, input: ProactiveGateInput): ProactiveGateDecision {
        if (!config.enabled) return ProactiveGateDecision.DISABLED
        if (input.alreadyDeliveredForTrigger) return ProactiveGateDecision.ALREADY_NOTIFIED

        if (config.dailyLimit > 0 && input.sentToday >= config.dailyLimit) {
            return ProactiveGateDecision.RATE_LIMITED
        }
        val intervalMillis = config.minIntervalMinutes.coerceAtLeast(0) * 60_000L
        if (intervalMillis > 0L && input.lastSentAtMillis != null &&
            input.nowMillis - input.lastSentAtMillis < intervalMillis
        ) {
            return ProactiveGateDecision.RATE_LIMITED
        }

        val emergency = config.emergencyOverrideEnabled &&
            input.reminderId in config.emergencyReminderIds
        val inQuietHours = QuietHoursPolicy.isQuietAt(
            minuteOfDay = input.minuteOfDay,
            quietStartMinute = config.quietStartMinute,
            quietEndMinute = config.quietEndMinute,
            enabled = config.dndEnabled,
        )
        if (inQuietHours && !emergency) return ProactiveGateDecision.DO_NOT_DISTURB
        return ProactiveGateDecision.ALLOW
    }
}
