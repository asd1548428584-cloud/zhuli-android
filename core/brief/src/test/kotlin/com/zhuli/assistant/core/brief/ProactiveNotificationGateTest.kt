package com.zhuli.assistant.core.brief

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProactiveNotificationGateTest {
    private val now = 1_700_000_000_000L

    private fun input(
        id: String = "rem-1",
        triggerAt: Long = now - 60_000L,
        minute: Int = 12 * 60,
        lastSentAt: Long? = null,
        sentToday: Int = 0,
        alreadyDelivered: Boolean = false,
    ) = ProactiveGateInput(
        reminderId = id,
        triggerAtMillis = triggerAt,
        nowMillis = now,
        minuteOfDay = minute,
        lastSentAtMillis = lastSentAt,
        sentToday = sentToday,
        alreadyDeliveredForTrigger = alreadyDelivered,
    )

    @Test
    fun disabledSwitchSuppressesEverything() {
        val decision = ProactiveNotificationGate.decide(
            ProactiveGateConfig(enabled = false),
            input(),
        )
        assertThat(decision).isEqualTo(ProactiveGateDecision.DISABLED)
    }

    @Test
    fun sameTriggerIsDedupedButNewTriggerCanBeDelivered() {
        val config = ProactiveGateConfig(dndEnabled = false)
        assertThat(ProactiveNotificationGate.decide(config, input(alreadyDelivered = true)))
            .isEqualTo(ProactiveGateDecision.ALREADY_NOTIFIED)
        assertThat(ProactiveNotificationGate.decide(config, input(alreadyDelivered = false)))
            .isEqualTo(ProactiveGateDecision.ALLOW)
    }

    @Test
    fun quietHoursSuppressAcrossMidnight() {
        val config = ProactiveGateConfig(
            dndEnabled = true,
            quietStartMinute = 22 * 60,
            quietEndMinute = 7 * 60,
        )
        assertThat(ProactiveNotificationGate.decide(config, input(minute = 23 * 60)))
            .isEqualTo(ProactiveGateDecision.DO_NOT_DISTURB)
        assertThat(ProactiveNotificationGate.decide(config, input(minute = 6 * 60 + 59)))
            .isEqualTo(ProactiveGateDecision.DO_NOT_DISTURB)
        assertThat(ProactiveNotificationGate.decide(config, input(minute = 7 * 60)))
            .isEqualTo(ProactiveGateDecision.ALLOW)
        assertThat(ProactiveNotificationGate.decide(config.copy(dndEnabled = false), input(minute = 23 * 60)))
            .isEqualTo(ProactiveGateDecision.ALLOW)
    }

    @Test
    fun onlyUserListedEmergencyCanBypassDndWhenOverrideEnabled() {
        val config = ProactiveGateConfig(
            dndEnabled = true,
            emergencyOverrideEnabled = true,
            emergencyReminderIds = setOf("rem-emergency"),
        )
        assertThat(ProactiveNotificationGate.decide(config, input(id = "rem-emergency", minute = 23 * 60)))
            .isEqualTo(ProactiveGateDecision.ALLOW)
        assertThat(ProactiveNotificationGate.decide(config, input(id = "rem-other", minute = 23 * 60)))
            .isEqualTo(ProactiveGateDecision.DO_NOT_DISTURB)
        assertThat(
            ProactiveNotificationGate.decide(
                config.copy(emergencyOverrideEnabled = false),
                input(id = "rem-emergency", minute = 23 * 60),
            ),
        ).isEqualTo(ProactiveGateDecision.DO_NOT_DISTURB)
    }

    @Test
    fun emergencyStillObeysDedupeDailyLimitAndMinInterval() {
        val config = ProactiveGateConfig(
            dndEnabled = true,
            dailyLimit = 2,
            minIntervalMinutes = 30,
            emergencyOverrideEnabled = true,
            emergencyReminderIds = setOf("rem-emergency"),
        )
        assertThat(
            ProactiveNotificationGate.decide(
                config,
                input(id = "rem-emergency", minute = 23 * 60, alreadyDelivered = true),
            ),
        ).isEqualTo(ProactiveGateDecision.ALREADY_NOTIFIED)
        assertThat(
            ProactiveNotificationGate.decide(
                config,
                input(id = "rem-emergency", minute = 23 * 60, sentToday = 2),
            ),
        ).isEqualTo(ProactiveGateDecision.RATE_LIMITED)
        assertThat(
            ProactiveNotificationGate.decide(
                config,
                input(id = "rem-emergency", minute = 23 * 60, lastSentAt = now - 29 * 60_000L),
            ),
        ).isEqualTo(ProactiveGateDecision.RATE_LIMITED)
        assertThat(
            ProactiveNotificationGate.decide(
                config,
                input(id = "rem-emergency", minute = 23 * 60, lastSentAt = now - 30 * 60_000L),
            ),
        ).isEqualTo(ProactiveGateDecision.ALLOW)
    }

    @Test
    fun dailyLimitZeroMeansUnlimitedAndCooldownZeroDisablesInterval() {
        val config = ProactiveGateConfig(
            dndEnabled = false,
            dailyLimit = 0,
            minIntervalMinutes = 0,
        )
        assertThat(
            ProactiveNotificationGate.decide(
                config,
                input(sentToday = 999, lastSentAt = now - 1L),
            ),
        ).isEqualTo(ProactiveGateDecision.ALLOW)
    }
}
