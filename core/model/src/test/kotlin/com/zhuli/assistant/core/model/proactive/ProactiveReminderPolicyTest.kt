package com.zhuli.assistant.core.model.proactive

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProactiveReminderPolicyTest {

    private val minute = 60_000L

    @Test
    fun emitsWhenNoDndAndNotNotified() {
        val d = ProactiveReminderPolicy.evaluate(
            nowMillis = 10 * minute,
            triggerAtMillis = 10 * minute,
            minuteOfDay = 8 * 60,
            lastNotifiedAtMillis = null,
            dnd = null,
            emergency = false,
        )
        assertThat(d.emit).isTrue()
    }

    @Test
    fun suppressesWhenAlreadyNotifiedForThisTrigger() {
        val d = ProactiveReminderPolicy.evaluate(
            nowMillis = 100 * minute,
            triggerAtMillis = 10 * minute,
            minuteOfDay = 600,
            lastNotifiedAtMillis = 10 * minute,
            dnd = null,
            emergency = true,
        )
        assertThat(d.emit).isFalse()
        assertThat(d.reason).isEqualTo(ProactiveSuppressReason.ALREADY_NOTIFIED)
    }

    @Test
    fun suppressesWithinCooldown() {
        val now = 100 * minute
        val d = ProactiveReminderPolicy.evaluate(
            nowMillis = now,
            triggerAtMillis = now + 10 * minute,
            minuteOfDay = 600,
            lastNotifiedAtMillis = now - 5 * minute, // 5 分钟前提醒过，处于冷却期
            dnd = null,
            emergency = false,
        )
        assertThat(d.emit).isFalse()
        assertThat(d.reason).isEqualTo(ProactiveSuppressReason.ALREADY_NOTIFIED)
    }

    @Test
    fun suppressesInsideDndWhenNotEmergency() {
        val d = ProactiveReminderPolicy.evaluate(
            nowMillis = 100 * minute,
            triggerAtMillis = 100 * minute,
            minuteOfDay = 23 * 60, // 23:00
            lastNotifiedAtMillis = null,
            dnd = DndWindow(startMinuteOfDay = 22 * 60, endMinuteOfDay = 7 * 60),
            emergency = false,
        )
        assertThat(d.emit).isFalse()
        assertThat(d.reason).isEqualTo(ProactiveSuppressReason.DO_NOT_DISTURB)
    }

    @Test
    fun emergencyBreaksThroughDndButStillDedupes() {
        val d = ProactiveReminderPolicy.evaluate(
            nowMillis = 100 * minute,
            triggerAtMillis = 100 * minute,
            minuteOfDay = 23 * 60,
            lastNotifiedAtMillis = null,
            dnd = DndWindow(startMinuteOfDay = 22 * 60, endMinuteOfDay = 7 * 60),
            emergency = true,
        )
        assertThat(d.emit).isTrue()
    }

    @Test
    fun dndWindowHandlesCrossMidnight() {
        val dnd = DndWindow(startMinuteOfDay = 22 * 60, endMinuteOfDay = 7 * 60)
        assertThat(dnd.contains(23 * 60)).isTrue()
        assertThat(dnd.contains(2 * 60)).isTrue()
        assertThat(dnd.contains(7 * 60)).isFalse() // 结束点不含
        assertThat(dnd.contains(12 * 60)).isFalse()
    }

    @Test
    fun dndWindowHandlesSameDayWindow() {
        val dnd = DndWindow(startMinuteOfDay = 9 * 60, endMinuteOfDay = 18 * 60)
        assertThat(dnd.contains(9 * 60)).isTrue()
        assertThat(dnd.contains(12 * 60)).isTrue()
        assertThat(dnd.contains(18 * 60)).isFalse()
        assertThat(dnd.contains(8 * 60)).isFalse()
    }
}