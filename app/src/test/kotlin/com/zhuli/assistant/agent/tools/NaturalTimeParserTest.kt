package com.zhuli.assistant.agent.tools

import com.google.common.truth.Truth.assertThat
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test

class NaturalTimeParserTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    // 2026-12-26 是星期六。
    private val now = at(2026, 12, 26, 10, 0)

    @Test
    fun tomorrowAfternoonAndTodayClockTime() {
        assertThat(NaturalTimeParser.parse("明天下午三点", now, zone)).isEqualTo(at(2026, 12, 27, 15, 0))
        assertThat(NaturalTimeParser.parse("今天15:30", now, zone)).isEqualTo(at(2026, 12, 26, 15, 30))
        assertThat(NaturalTimeParser.parse("后天上午9点", now, zone)).isEqualTo(at(2026, 12, 28, 9, 0))
    }

    @Test
    fun relativeDurations() {
        assertThat(NaturalTimeParser.parse("半小时后", now, zone)).isEqualTo(now + 30 * 60_000L)
        assertThat(NaturalTimeParser.parse("30分钟之后", now, zone)).isEqualTo(now + 30 * 60_000L)
        assertThat(NaturalTimeParser.parse("两个小时后", now, zone)).isEqualTo(now + 120 * 60_000L)
        assertThat(NaturalTimeParser.parse("一个半小时后", now, zone)).isEqualTo(now + 90 * 60_000L)
        assertThat(NaturalTimeParser.parse("2天后", now, zone)).isEqualTo(now + 2 * 24 * 60 * 60_000L)
    }

    @Test
    fun weekdaysAndNextWeek() {
        // 周六说“周五”→下一个周五 2027-01-01；下周一是 2026-12-28。
        assertThat(NaturalTimeParser.parse("周五下午3点", now, zone)).isEqualTo(at(2027, 1, 1, 15, 0))
        assertThat(NaturalTimeParser.parse("下周一10点", now, zone)).isEqualTo(at(2026, 12, 28, 10, 0))
        // 明确“本周五”是昨天，解析不悄悄改成下周，交给 AgentTimeGuard 拒绝。
        assertThat(NaturalTimeParser.parse("本周五下午3点", now, zone)).isEqualTo(at(2026, 12, 25, 15, 0))
    }

    @Test
    fun periodsAndChineseHours() {
        assertThat(NaturalTimeParser.parse("中午1点", now, zone)).isEqualTo(at(2026, 12, 26, 13, 0))
        assertThat(NaturalTimeParser.parse("晚上8点半", now, zone)).isEqualTo(at(2026, 12, 26, 20, 30))
        assertThat(NaturalTimeParser.parse("今晚8点", now, zone)).isEqualTo(at(2026, 12, 26, 20, 0))
        assertThat(NaturalTimeParser.parse("明早8点", now, zone)).isEqualTo(at(2026, 12, 27, 8, 0))
        assertThat(NaturalTimeParser.parse("十一点半", now, zone)).isEqualTo(at(2026, 12, 26, 11, 30))
        assertThat(NaturalTimeParser.parse("下午3点15分", now, zone)).isEqualTo(at(2026, 12, 26, 15, 15))
    }

    @Test
    fun explicitDatesAndMonthDayRollsToNextYearWhenNeeded() {
        assertThat(NaturalTimeParser.parse("2027年1月2日 9:15", now, zone)).isEqualTo(at(2027, 1, 2, 9, 15))
        assertThat(NaturalTimeParser.parse("2027-01-02 09:15", now, zone)).isEqualTo(at(2027, 1, 2, 9, 15))
        assertThat(NaturalTimeParser.parse("1月2号 9点", now, zone)).isEqualTo(at(2027, 1, 2, 9, 0))
    }

    @Test
    fun ambiguousOrUnsupportedInputReturnsNullInsteadOfGuessing() {
        assertThat(NaturalTimeParser.parse("明天", now, zone)).isNull()
        assertThat(NaturalTimeParser.parse("下午", now, zone)).isNull()
        assertThat(NaturalTimeParser.parse("下周", now, zone)).isNull()
        assertThat(NaturalTimeParser.parse("abc", now, zone)).isNull()
        assertThat(NaturalTimeParser.parse("25:00", now, zone)).isNull()
        assertThat(NaturalTimeParser.parse("", now, zone)).isNull()
    }

    @Test
    fun epochNumberIsPassedThroughForUpperValidation() {
        assertThat(NaturalTimeParser.parseMillis("1800000000000", now, zone)).isEqualTo(1_800_000_000_000L)
        assertThat(NaturalTimeParser.parseMillis("明天下午三点", now, zone)).isEqualTo(at(2026, 12, 27, 15, 0))
        assertThat(NaturalTimeParser.parseMillis("不可解析", now, zone)).isNull()
    }
}
