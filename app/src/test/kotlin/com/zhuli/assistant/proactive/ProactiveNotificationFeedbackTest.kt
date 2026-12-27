package com.zhuli.assistant.proactive

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.ReminderRecord
import com.zhuli.assistant.core.data.repository.ReminderStatus
import org.junit.Test

class ProactiveNotificationFeedbackTest {
    private val now = 1_800_000_000_000L
    private val record = ReminderRecord(
        id = "rem-1",
        title = "复盘",
        body = "整理今天的决定",
        triggerAt = now - 5 * 60_000L,
        status = ReminderStatus.PENDING,
        sourceId = null,
        createdAt = now - 60 * 60_000L,
        updatedAt = now - 60 * 60_000L,
        firedAt = null,
        repeatRule = null,
        externalRef = null,
    )

    @Test
    fun snoozeReturnsReminderToPendingFifteenMinutesLater() {
        val snoozed = ProactiveNotificationFeedback.snoozed(record, now)
        assertThat(snoozed.triggerAt).isEqualTo(now + 15 * 60_000L)
        assertThat(snoozed.status).isEqualTo(ReminderStatus.PENDING)
        assertThat(snoozed.updatedAt).isEqualTo(now)
        assertThat(snoozed.firedAt).isNull()
        assertThat(snoozed.id).isEqualTo("rem-1")
        assertThat(snoozed.title).isEqualTo("复盘")
    }

    @Test
    fun dismissMarksReminderDismissedWithoutMovingTrigger() {
        val dismissed = ProactiveNotificationFeedback.dismissed(record, now)
        assertThat(dismissed.status).isEqualTo(ReminderStatus.DISMISSED)
        assertThat(dismissed.triggerAt).isEqualTo(record.triggerAt)
        assertThat(dismissed.updatedAt).isEqualTo(now)
        assertThat(dismissed.id).isEqualTo("rem-1")
    }

    @Test
    fun snoozeSupportsSixtyMinuteOption() {
        val snoozed = ProactiveNotificationFeedback.snoozed(
            record,
            now,
            ProactiveNotificationFeedback.SNOOZE_LONG_MINUTES,
        )
        assertThat(snoozed.triggerAt).isEqualTo(now + 60 * 60_000L)
        assertThat(snoozed.status).isEqualTo(ReminderStatus.PENDING)
        assertThat(snoozed.updatedAt).isEqualTo(now)
        assertThat(snoozed.firedAt).isNull()
    }
}
