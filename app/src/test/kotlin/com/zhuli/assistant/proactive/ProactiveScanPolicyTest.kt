package com.zhuli.assistant.proactive

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.brief.ProactiveGateConfig
import com.zhuli.assistant.core.brief.ProactiveGateDecision
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.privacy.DiagnosticAttributePolicy
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test

class ProactiveScanPolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val noon = ZonedDateTime.of(2026, 12, 26, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val lateNight = ZonedDateTime.of(2026, 12, 26, 23, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val trigger = noon - 5 * 60_000L

    private fun delivered(
        reminderId: String = "rem-1",
        triggerAtMillis: Long = trigger,
        occurredAt: Long = noon - 5 * 60_000L,
    ) = DiagnosticEvent(
        occurredAt = occurredAt,
        severity = DiagnosticSeverity.INFO,
        category = ProactiveScanPolicy.CATEGORY,
        code = ProactiveScanPolicy.DELIVERED_CODE,
        attributes = mapOf("reminderId" to reminderId, "triggerAt" to triggerAtMillis.toString()),
    )

    @Test
    fun firstDeliveryOutsideQuietHoursIsAllowed() {
        assertThat(
            ProactiveScanPolicy.decide(
                reminderId = "rem-1",
                triggerAtMillis = trigger,
                config = ProactiveGateConfig(),
                deliveredEvents = emptyList(),
                nowMillis = noon,
                zone = zone,
            ),
        ).isEqualTo(ProactiveGateDecision.ALLOW)
    }

    @Test
    fun sameReminderAndTriggerIsDedupedButRescheduledTriggerIsAllowed() {
        val config = ProactiveGateConfig()
        assertThat(
            ProactiveScanPolicy.decide("rem-1", trigger, config, listOf(delivered()), noon, zone),
        ).isEqualTo(ProactiveGateDecision.ALREADY_NOTIFIED)
        // 用户稍后提醒后 triggerAt 变成新的时间；两小时前的送达不再触发冷却。
        assertThat(
            ProactiveScanPolicy.decide(
                "rem-1",
                trigger + 15 * 60_000L,
                config,
                listOf(delivered(occurredAt = noon - 2 * 3_600_000L)),
                noon,
                zone,
            ),
        ).isEqualTo(ProactiveGateDecision.ALLOW)
    }

    @Test
    fun recentDeliveryWithinCooldownIsRateLimited() {
        assertThat(
            ProactiveScanPolicy.decide(
                "rem-2",
                trigger,
                ProactiveGateConfig(),
                listOf(delivered(reminderId = "rem-1", occurredAt = noon - 10 * 60_000L)),
                noon,
                zone,
            ),
        ).isEqualTo(ProactiveGateDecision.RATE_LIMITED)
    }

    @Test
    fun quietHoursSuppressButUserListedEmergencyBypassesOnlyWhenEnabled() {
        val quiet = lateNight - 5 * 60_000L
        val config = ProactiveGateConfig()
        assertThat(
            ProactiveScanPolicy.decide("rem-1", quiet, config, emptyList(), lateNight, zone),
        ).isEqualTo(ProactiveGateDecision.DO_NOT_DISTURB)

        val emergency = config.copy(
            emergencyOverrideEnabled = true,
            emergencyReminderIds = setOf("rem-urgent"),
        )
        assertThat(
            ProactiveScanPolicy.decide("rem-urgent", quiet, emergency, emptyList(), lateNight, zone),
        ).isEqualTo(ProactiveGateDecision.ALLOW)
        assertThat(
            ProactiveScanPolicy.decide("rem-normal", quiet, emergency, emptyList(), lateNight, zone),
        ).isEqualTo(ProactiveGateDecision.DO_NOT_DISTURB)
    }

    @Test
    fun dailyLimitCountsOnlyLocalCalendarDayDeliveries() {
        val config = ProactiveGateConfig(dailyLimit = 2, minIntervalMinutes = 0)
        val twoToday = listOf(
            delivered(reminderId = "rem-a", occurredAt = noon - 3 * 3_600_000L),
            delivered(reminderId = "rem-b", occurredAt = noon - 2 * 3_600_000L),
        )
        assertThat(
            ProactiveScanPolicy.decide("rem-c", trigger, config, twoToday, noon, zone),
        ).isEqualTo(ProactiveGateDecision.RATE_LIMITED)

        // 13 小时前是本地昨天 23:00，不计入今天。
        val yesterday = listOf(
            delivered(reminderId = "rem-a", occurredAt = noon - 13 * 3_600_000L),
            delivered(reminderId = "rem-b", occurredAt = noon - 14 * 3_600_000L),
        )
        assertThat(
            ProactiveScanPolicy.decide("rem-c", trigger, config, yesterday, noon, zone),
        ).isEqualTo(ProactiveGateDecision.ALLOW)
    }

    @Test
    fun settingsWhitelistParsingTrimsDropsBlanksAndRejectsControls() {
        assertThat(ProactiveSettings.parseIds(" rem-a, ,rem-b ,rem-c\u0001")).containsExactly("rem-a", "rem-b")
        assertThat(ProactiveSettings.parseIds("")).isEmpty()
    }

    @Test
    fun dedupeWorksWithDigestWhenRawTriggerAttributeIsDroppedBySanitizer() {
        val digest = ProactiveScanPolicy.triggerDigest(trigger)
        val event = DiagnosticEvent(
            occurredAt = noon - 5 * 60_000L,
            severity = DiagnosticSeverity.INFO,
            category = ProactiveScanPolicy.CATEGORY,
            code = ProactiveScanPolicy.DELIVERED_CODE,
            attributes = mapOf("reminderId" to "rem-1", "triggerDigest" to digest),
        )
        assertThat(
            DiagnosticAttributePolicy.sanitize(
                mapOf("reminderId" to "rem-1", "triggerDigest" to digest),
            ),
        ).hasSize(2)
        assertThat(
            ProactiveScanPolicy.decide(
                reminderId = "rem-1",
                triggerAtMillis = trigger,
                config = ProactiveGateConfig(),
                deliveredEvents = listOf(event),
                nowMillis = noon,
                zone = zone,
            ),
        ).isEqualTo(ProactiveGateDecision.ALREADY_NOTIFIED)
    }
}
