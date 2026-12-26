package com.zhuli.assistant.proactive

import com.zhuli.assistant.core.brief.ProactiveGateConfig
import com.zhuli.assistant.core.brief.ProactiveGateDecision
import com.zhuli.assistant.core.brief.ProactiveGateInput
import com.zhuli.assistant.core.brief.ProactiveNotificationGate
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import java.time.Instant
import java.time.ZoneId

/**
 * P6：把数据库里的“已送达”诊断事件换算成门控输入（纯函数）。
 *
 * 只用固定 category/code 的事件；属性只读取 reminderId/triggerAt（均为白名单后的安全元数据）。
 * “同一提醒同一 triggerAt 已送达”用于去重；用户稍后提醒会更新 triggerAt，因此可以再次送达。
 */
object ProactiveScanPolicy {
    const val CATEGORY: String = "PROACTIVE"
    const val DELIVERED_CODE: String = "PROACTIVE_DELIVERED"
    const val SNOOZED_CODE: String = "PROACTIVE_SNOOZED"
    const val DISMISSED_CODE: String = "PROACTIVE_DISMISSED"
    const val SCAN_SUMMARY_CODE: String = "PROACTIVE_SCAN_COMPLETED"
    const val SHOW_FAILED_CODE: String = "PROACTIVE_SHOW_FAILED"

    fun decide(
        reminderId: String,
        triggerAtMillis: Long,
        config: ProactiveGateConfig,
        deliveredEvents: List<DiagnosticEvent>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ProactiveGateDecision {
        val deliveredAtOrBeforeNow = deliveredEvents.filter { it.occurredAt <= nowMillis }
        val alreadyDelivered = deliveredAtOrBeforeNow.any { event ->
            event.attributes["reminderId"] == reminderId &&
                event.attributes["triggerAt"] == triggerAtMillis.toString()
        }
        val zonedNow = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val startOfDayMillis = zonedNow.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val sentToday = deliveredAtOrBeforeNow.count { it.occurredAt >= startOfDayMillis }
        val lastSentAt = deliveredAtOrBeforeNow.maxOfOrNull { it.occurredAt }
        return ProactiveNotificationGate.decide(
            config = config,
            input = ProactiveGateInput(
                reminderId = reminderId,
                triggerAtMillis = triggerAtMillis,
                nowMillis = nowMillis,
                minuteOfDay = zonedNow.hour * 60 + zonedNow.minute,
                lastSentAtMillis = lastSentAt,
                sentToday = sentToday,
                alreadyDeliveredForTrigger = alreadyDelivered,
            ),
        )
    }
}
