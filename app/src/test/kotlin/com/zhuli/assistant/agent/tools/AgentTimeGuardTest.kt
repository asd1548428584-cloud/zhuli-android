package com.zhuli.assistant.agent.tools

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.platform.capture.CalendarEvent
import org.junit.Test

class AgentTimeGuardTest {
    private val now = 10_000_000L

    private fun event(id: Long, start: Long, end: Long, title: String = "日程$id") = CalendarEvent(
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
    fun futureWindowWithPositiveDurationIsAllowed() {
        assertThat(AgentTimeGuard.validateEventWindow(now + 60_000L, now + 3_600_000L, now)).isNull()
    }

    @Test
    fun pastWindowIsRejectedWithFixedCode() {
        val rejection = AgentTimeGuard.validateEventWindow(now - 120_000L, now + 3_600_000L, now)
        assertThat(rejection?.code).isEqualTo("INVALID_PAST_TIME")
    }

    @Test
    fun zeroOrReversedRangeIsRejected() {
        assertThat(AgentTimeGuard.validateEventWindow(now + 60_000L, now + 60_000L, now)?.code)
            .isEqualTo("INVALID_EVENT_RANGE")
        assertThat(AgentTimeGuard.validateEventWindow(now + 120_000L, now + 60_000L, now)?.code)
            .isEqualTo("INVALID_EVENT_RANGE")
    }

    @Test
    fun overlapsAreDetectedButAdjacentEventsAreNotConflicts() {
        val existing = listOf(
            event(1, 11_000_000L, 12_000_000L, "已有会议"),
            event(2, 10_000_000L, 10_500_000L, "更早"),
        )
        val conflicts = AgentTimeGuard.conflicts(existing, 10_500_000L, 11_500_000L)
        assertThat(conflicts.map { it.title }).containsExactly("已有会议")
    }

    @Test
    fun conflictSummaryNamesExistingEvents() {
        val conflicts = listOf(
            event(1, 11_000_000L, 12_000_000L, "周会"),
            event(2, 120_000_000L, 124_000_000L, "评审"),
        )
        val summary = AgentTimeGuard.conflictSummary(conflicts)
        assertThat(summary).contains("周会")
        assertThat(summary).contains("评审")
    }
}
