package com.zhuli.assistant.proactive

import com.zhuli.assistant.core.data.repository.ReminderRecord
import com.zhuli.assistant.core.data.repository.ReminderStatus

/**
 * P6：主动提醒通知的用户反馈（稍后/忽略）如何改写本地提醒，纯函数便于测试。
 *
 * - 稍后：回到 PENDING，triggerAt = now + 15 分钟，清空 firedAt；调用方需重新注册闹钟。
 * - 忽略：DISMISSED，不再进入主动扫描；调用方取消仍在注册的闹钟并收起通知。
 */
object ProactiveNotificationFeedback {
    const val SNOOZE_MINUTES: Int = 15
    const val SNOOZE_MILLIS: Long = SNOOZE_MINUTES * 60_000L

    fun snoozed(record: ReminderRecord, nowMillis: Long): ReminderRecord = record.copy(
        triggerAt = nowMillis + SNOOZE_MILLIS,
        status = ReminderStatus.PENDING,
        updatedAt = nowMillis,
        firedAt = null,
    )

    fun dismissed(record: ReminderRecord, nowMillis: Long): ReminderRecord = record.copy(
        status = ReminderStatus.DISMISSED,
        updatedAt = nowMillis,
    )
}
