package com.zhuli.assistant.proactive

import com.zhuli.assistant.core.brief.ProactiveGateConfig
import com.zhuli.assistant.core.data.repository.ReminderRecord
import com.zhuli.assistant.core.data.repository.ReminderStatus

/**
 * P6：主动提醒通知的用户反馈（稍后/忽略）如何改写本地提醒，纯函数便于测试。
 *
 * - 稍后：回到 PENDING，triggerAt = now + 15 或 60 分钟，清空 firedAt；调用方需重新注册闹钟。
 * - 忽略：DISMISSED，不再进入主动扫描；调用方取消仍在注册的闹钟并收起通知。
 */
object ProactiveNotificationFeedback {
    const val SNOOZE_MINUTES: Int = 15
    const val SNOOZE_MILLIS: Long = SNOOZE_MINUTES * 60_000L
    const val SNOOZE_LONG_MINUTES: Int = 60
    val ALLOWED_SNOOZE_MINUTES: Set<Int> = setOf(SNOOZE_MINUTES, SNOOZE_LONG_MINUTES)

    fun snoozed(
        record: ReminderRecord,
        nowMillis: Long,
        minutes: Int = SNOOZE_MINUTES,
    ): ReminderRecord {
        require(minutes in ALLOWED_SNOOZE_MINUTES) { "unsupported snooze minutes" }
        return record.copy(
        triggerAt = nowMillis + minutes * 60_000L,
        status = ReminderStatus.PENDING,
        updatedAt = nowMillis,
        firedAt = null,
        )
    }

    fun dismissed(record: ReminderRecord, nowMillis: Long): ReminderRecord = record.copy(
        status = ReminderStatus.DISMISSED,
        updatedAt = nowMillis,
    )

    /** P6-2：用户点「已完成」——提醒置为 FIRED 并记录完成时间，不再进入补发。 */
    fun completed(record: ReminderRecord, nowMillis: Long): ReminderRecord = record.copy(
        status = ReminderStatus.FIRED,
        firedAt = nowMillis,
        updatedAt = nowMillis,
    )
}

/**
 * P6-2：根据用户反馈自动降频（纯函数，不修改用户设置本身）。
 *
 * 规则：最近连续 [CONSECUTIVE_DISMISS_THRESHOLD] 次反馈都是「忽略」（中间没有稍后/完成）时，
 * 在**本次扫描**中把最小间隔翻倍（夹在 10–720 分钟）并把每日上限减 2（至少 1）；
 * 一旦出现稍后/完成，恢复用户原设置。只收紧不放宽，避免过度打扰。
 */
object ProactiveFeedbackPolicy {
    const val CONSECUTIVE_DISMISS_THRESHOLD: Int = 3

    fun adjust(config: ProactiveGateConfig, recentFeedbackKinds: List<String>): ProactiveGateConfig {
        val tail = recentFeedbackKinds.takeLast(CONSECUTIVE_DISMISS_THRESHOLD)
        if (tail.size < CONSECUTIVE_DISMISS_THRESHOLD || tail.any { it != "DISMISSED" }) return config
        val minInterval = (config.minIntervalMinutes.coerceAtLeast(10) * 2).coerceAtMost(720)
        val dailyLimit = if (config.dailyLimit > 0) (config.dailyLimit - 2).coerceAtLeast(1) else 0
        return config.copy(minIntervalMinutes = minInterval, dailyLimit = dailyLimit)
    }
}
