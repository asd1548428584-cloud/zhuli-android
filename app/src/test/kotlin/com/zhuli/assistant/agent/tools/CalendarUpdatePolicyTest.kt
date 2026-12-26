package com.zhuli.assistant.agent.tools

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.platform.capture.CalendarEvent
import org.junit.Test

class CalendarUpdatePolicyTest {
    private val now = 10_000_000_000L
    private val existing = ExistingCalendarEvent(
        id = 5L,
        title = "周会",
        description = "带笔记本",
        beginMillis = now + 3_600_000L,
        endMillis = now + 7_200_000L,
        allDay = false,
    )

    private fun event(id: Long, start: Long, end: Long, title: String = "已有日程") = CalendarEvent(
        id = id,
        title = title,
        description = null,
        location = null,
        startMillis = start,
        endMillis = end,
        allDay = false,
        calendarId = 1L,
        timeZone = "Asia/Shanghai",
    )

    @Test
    fun titleAndDescriptionUpdateDoesNotRequireTimeFields() {
        val planned = CalendarUpdatePolicy.plan(
            existing = existing,
            titleArg = "  项目周会  ",
            descriptionArg = "   ",
            requestedBeginMillis = null,
            requestedEndMillis = null,
            nowMillis = now,
            otherEvents = emptyList(),
        ) as CalendarUpdateOutcome.Planned
        assertThat(planned.newTitle).isEqualTo("项目周会")
        assertThat(planned.titleChanged).isTrue()
        assertThat(planned.newDescription).isNull()
        assertThat(planned.descriptionChanged).isTrue()
        assertThat(planned.timeChanged).isFalse()
    }

    @Test
    fun emptyUpdateAndBlankTitleAreRejected() {
        assertThat(
            (CalendarUpdatePolicy.plan(existing, null, null, null, null, now, emptyList()) as CalendarUpdateOutcome.Rejected).code,
        ).isEqualTo("INVALID_UPDATE_ARGS")
        assertThat(
            (CalendarUpdatePolicy.plan(existing, "   ", null, null, null, now, emptyList()) as CalendarUpdateOutcome.Rejected).code,
        ).isEqualTo("INVALID_UPDATE_ARGS")
    }

    @Test
    fun futureTimeChangeWithNoConflictIsPlanned() {
        val newBegin = now + 9_000_000L
        val newEnd = newBegin + 3_600_000L
        val planned = CalendarUpdatePolicy.plan(
            existing = existing,
            titleArg = null,
            descriptionArg = null,
            requestedBeginMillis = newBegin,
            requestedEndMillis = newEnd,
            nowMillis = now,
            otherEvents = listOf(event(9L, now + 20_000_000L, now + 21_000_000L)),
        ) as CalendarUpdateOutcome.Planned
        assertThat(planned.timeChanged).isTrue()
        assertThat(planned.newBeginMillis).isEqualTo(newBegin)
        assertThat(planned.newEndMillis).isEqualTo(newEnd)
        assertThat(planned.titleChanged).isFalse()
    }

    @Test
    fun pastZeroAndReversedTimeChangesAreRejected() {
        assertThat(
            (CalendarUpdatePolicy.plan(existing, null, null, now - 120_000L, now + 3_600_000L, now, emptyList()) as CalendarUpdateOutcome.Rejected).code,
        ).isEqualTo("INVALID_PAST_TIME")
        assertThat(
            (CalendarUpdatePolicy.plan(existing, null, null, now + 3_600_000L, now + 3_600_000L, now, emptyList()) as CalendarUpdateOutcome.Rejected).code,
        ).isEqualTo("INVALID_EVENT_RANGE")
        assertThat(
            (CalendarUpdatePolicy.plan(existing, null, null, 0L, now + 3_600_000L, now, emptyList()) as CalendarUpdateOutcome.Rejected).code,
        ).isEqualTo("INVALID_EVENT_ARGS")
    }

    @Test
    fun conflictAgainstOtherEventIsRejectedButSelfIsExcluded() {
        val newBegin = existing.beginMillis
        val newEnd = existing.endMillis
        val self = event(5L, existing.beginMillis, existing.endMillis, "周会")
        val other = event(6L, now + 5_000_000L, now + 8_000_000L, "评审")
        val conflict = CalendarUpdatePolicy.plan(
            existing, null, null, newBegin, newEnd, now, listOf(self, other),
        ) as CalendarUpdateOutcome.Rejected
        assertThat(conflict.code).isEqualTo("CONFLICTED_WITH")
        assertThat(conflict.summary).contains("评审")
        assertThat(conflict.summary).doesNotContain("周会")

        val selfOnly = CalendarUpdatePolicy.plan(
            existing, null, null, newBegin, newEnd, now, listOf(self),
        )
        assertThat(selfOnly).isInstanceOf(CalendarUpdateOutcome.Planned::class.java)
        assertThat((selfOnly as CalendarUpdateOutcome.Planned).timeChanged).isFalse()
    }

    @Test
    fun allDayEventAllowsTitleButRejectsTimeChange() {
        val allDay = existing.copy(allDay = true)
        assertThat(
            (CalendarUpdatePolicy.plan(allDay, null, null, allDay.beginMillis + 86_400_000L, null, now, emptyList()) as CalendarUpdateOutcome.Rejected).code,
        ).isEqualTo("UNSUPPORTED_ALL_DAY_EVENT")
        val titleOnly = CalendarUpdatePolicy.plan(allDay, "全天活动", null, null, null, now, emptyList())
        assertThat(titleOnly).isInstanceOf(CalendarUpdateOutcome.Planned::class.java)
    }
}
