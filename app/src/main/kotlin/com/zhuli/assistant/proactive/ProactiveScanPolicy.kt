package com.zhuli.assistant.proactive

import com.zhuli.assistant.core.brief.ProactiveGateConfig
import com.zhuli.assistant.core.brief.ProactiveGateDecision
import com.zhuli.assistant.core.brief.ProactiveGateInput
import com.zhuli.assistant.core.brief.ProactiveNotificationGate
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import java.security.MessageDigest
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
    const val COMPLETED_CODE: String = "PROACTIVE_COMPLETED"
    /** 展示被系统拒绝/失败（POST_NOTIFICATIONS 未授权等）：不记为已送达。 */
    const val REJECTED_CODE: String = "PROACTIVE_SHOW_REJECTED"
    const val SCAN_SUMMARY_CODE: String = "PROACTIVE_SCAN_COMPLETED"
    const val SHOW_FAILED_CODE: String = "PROACTIVE_SHOW_FAILED"

    /** P6-C1：非提醒类主动建议（待确认候选/即将到期审批）的送达与失败诊断码。 */
    const val SUGGESTION_DELIVERED_CODE: String = "PROACTIVE_SUGGESTION_DELIVERED"
    const val SUGGESTION_SHOW_FAILED_CODE: String = "PROACTIVE_SUGGESTION_SHOW_FAILED"

    /** 建议诊断属性：去重键与类型（均为固定/A–Z0–9 安全字符）。 */
    const val SIGNAL_KEY_ATTR: String = "signalKey"
    const val SIGNAL_KIND_ATTR: String = "kind"

    fun decide(
        reminderId: String,
        triggerAtMillis: Long,
        config: ProactiveGateConfig,
        deliveredEvents: List<DiagnosticEvent>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ProactiveGateDecision {
        // 诊断是“已发生”的事实；刚写入的送达事件可能因系统校时/回拨比下一次扫描的墙钟略晚。
        // 不能因此把它当成未来事件忽略，否则同一条提醒会被再次送达；全部已记录送达事件都参与去重/计数。
        val deliveredAtOrBeforeNow = deliveredEvents
        val expectedDigest = triggerDigest(triggerAtMillis)
        val alreadyDelivered = deliveredAtOrBeforeNow.any { event ->
            event.attributes["reminderId"] == reminderId &&
                (
                    event.attributes["triggerDigest"] == expectedDigest ||
                        // 兼容旧诊断：未升级事件没有 triggerDigest，仍用原始 triggerAt 比对。
                        event.attributes["triggerAt"] == triggerAtMillis.toString()
                    )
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

    /**
     * P6-C1：非提醒类主动建议的门控判定（纯函数）。
     * 去重看「同一 signalKey 是否已送达」；每日上限/最小间隔/免打扰复用同一套门控；
     * 非提醒建议不在用户的紧急提醒白名单里，因此不会绕过免打扰。
     */
    fun decideForSignal(
        dedupeKey: String,
        config: ProactiveGateConfig,
        deliveredEvents: List<DiagnosticEvent>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ProactiveGateDecision {
        val alreadyDelivered = deliveredEvents.any { event ->
            event.attributes[SIGNAL_KEY_ATTR] == dedupeKey
        }
        val zonedNow = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val startOfDayMillis = zonedNow.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val sentToday = deliveredEvents.count { it.occurredAt >= startOfDayMillis }
        val lastSentAt = deliveredEvents.maxOfOrNull { it.occurredAt }
        return ProactiveNotificationGate.decide(
            config = config,
            input = ProactiveGateInput(
                reminderId = dedupeKey,
                triggerAtMillis = 0L,
                nowMillis = nowMillis,
                minuteOfDay = zonedNow.hour * 60 + zonedNow.minute,
                lastSentAtMillis = lastSentAt,
                sentToday = sentToday,
                alreadyDeliveredForTrigger = alreadyDelivered,
            ),
        )
    }

    /**
     * triggerAt 是 13 位 epoch 毫秒，可能被 SecretScanner 误判为银行卡而让诊断属性被净化丢弃。
     * 改用不可逆摘要作为去重 token（仅 24 位十六进制，白名单安全，不泄露可读时间戳）。
     */
    fun triggerDigest(triggerAtMillis: Long): String =
        MessageDigest.getInstance("SHA-256")
            .digest("proactive-trigger:$triggerAtMillis".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
}
