package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.SourceSummary
import com.zhuli.assistant.core.data.repository.UsageSummary
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class BriefServiceTest {
    private fun data(
        source: SourceSummary = SourceSummary(0, emptyMap(), null),
        pending: Int = 0,
        due: Int = 0,
        facts: Int = 0,
        samples: List<String> = emptyList(),
        usage: UsageSummary = UsageSummary(),
        now: Long = 1_700_000_000_000L,
        weekCost: Long = 0,
        weekRequests: Int = 0,
        recentSources: Int = 0,
        recentTitles: List<String> = emptyList(),
        factIds: List<String> = emptyList(),
    ) = BriefData(
        source = source,
        pendingReminders = pending,
        dueReminders = due,
        memoryFactCount = facts,
        memoryFactSamples = samples,
        usage = usage,
        nowMillis = now,
        weekCostMicros = weekCost,
        weekRequests = weekRequests,
        recentSourceCount = recentSources,
        recentSourceTitles = recentTitles,
        memoryFactIds = factIds,
    )

    @Test
    fun emptyDataDoesNotFabricate() {
        val draft = BriefDraftBuilder.buildDaily(data())
        assertThat(draft.kind).isEqualTo("DAILY")
        val text = BriefTextComposer.compose(draft)
        assertThat(text).contains("zhuli 今日简报")
        assertThat(text).contains("暂无")
        assertThat(text).doesNotContain("条）\n")
    }

    @Test
    fun populatedDataIncludesCounts() {
        val draft = BriefDraftBuilder.buildDaily(
            data(
                source = SourceSummary(3, mapOf("NOTIFICATION" to 2, "SMS" to 1), null),
                pending = 2,
                due = 1,
                facts = 4,
                samples = listOf("小明 · 邮箱"),
                usage = UsageSummary(todayRequests = 5, todayCostMicros = 1_500_000, totalRequests = 12),
            ),
        )
        val text = BriefTextComposer.compose(draft)
        assertThat(text).contains("共 3 条")
        assertThat(text).contains("NOTIFICATION")
        assertThat(text).contains("2 条待处理")
        assertThat(text).contains("共 4 条")
        assertThat(text).contains("小明 · 邮箱")
        assertThat(text).contains("今日请求")
        assertThat(text).contains("1.5 元")
    }

    @Test
    fun defaultPeriodLabelIsTodayDate() {
        val now = 1_700_000_000_000L
        val draft = BriefDraftBuilder.buildDaily(data(now = now))
        val expected = java.time.LocalDate.ofInstant(
            java.time.Instant.ofEpochMilli(now),
            java.time.ZoneId.systemDefault(),
        ).toString()
        assertThat(draft.periodLabel).isEqualTo(expected)
    }

    @Test
    fun customPeriodLabelIsUsed() {
        val draft = BriefDraftBuilder.buildDaily(data(), periodLabel = "测试期")
        assertThat(draft.periodLabel).isEqualTo("测试期")
    }

    @Test
    fun composerReportsNoDataWhenAllSectionsEmpty() {
        val draft = BriefDraft(kind = "DAILY", periodLabel = "x", generatedAt = 0L, sections = emptyList())
        assertThat(BriefTextComposer.compose(draft)).contains("没有可汇总的数据")
    }

    @Test
    fun formatMicrosFormatsCorrectly() {
        assertThat(BriefDraftBuilder.formatMicros(0L)).isEqualTo("0")
        assertThat(BriefDraftBuilder.formatMicros(1_500_000L)).isEqualTo("1.5 元")
        assertThat(BriefDraftBuilder.formatMicros(2_300_000L)).isEqualTo("2.3 元")
    }

    @Test
    fun weeklyEmptyDataDoesNotFabricate() {
        val now = 1_700_000_000_000L
        val weekStart = startOfWeekMillis(now)
        val draft = BriefDraftBuilder.buildWeekly(data(now = now), weekStart, now)
        assertThat(draft.kind).isEqualTo("WEEKLY")
        val text = BriefTextComposer.compose(draft)
        assertThat(text).contains("zhuli 每周回顾")
        assertThat(text).contains("暂无")
        assertThat(text).contains("本周请求")
    }

    @Test
    fun weeklyIncludesWeekRequestsCostAndSourceTitles() {
        val now = 1_700_000_000_000L
        val weekStart = startOfWeekMillis(now)
        val draft = BriefDraftBuilder.buildWeekly(
            data(
                source = SourceSummary(5, mapOf("NOTIFICATION" to 3), null),
                pending = 1,
                due = 0,
                facts = 7,
                samples = listOf("小明 · 邮箱: a@b.com"),
                usage = UsageSummary(todayRequests = 2, todayCostMicros = 200_000, totalRequests = 30),
                weekCost = 3_400_000,
                weekRequests = 18,
                recentSources = 4,
                recentTitles = listOf("周会纪要", "体检报告"),
            ),
            weekStart,
            now,
        )
        val text = BriefTextComposer.compose(draft)
        assertThat(text).contains("本周请求")
        assertThat(text).contains("18 次")
        assertThat(text).contains("本周预估成本")
        assertThat(text).contains("3.4 元")
        assertThat(text).contains("本周新增来源")
        assertThat(text).contains("4 条")
        assertThat(text).contains("周会纪要")
        assertThat(text).contains("体检报告")
        assertThat(text).contains("累计")
    }

    @Test
    fun weeklyPeriodLabelCoversWeekRange() {
        val now = Instant.parse("2026-12-24T10:00:00+08:00").toEpochMilli()
        val weekStart = startOfWeekMillis(now)
        val draft = BriefDraftBuilder.buildWeekly(data(now = now), weekStart, now)
        val zone = ZoneId.systemDefault()
        val from = Instant.ofEpochMilli(weekStart).atZone(zone).toLocalDate().toString()
        val to = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        assertThat(draft.periodLabel).isEqualTo("$from ~ $to")
        assertThat(draft.generatedAt).isEqualTo(now)
    }

    @Test
    fun isEmptyDetectsNoLocalContent() {
        assertThat(data().isEmpty()).isTrue()
        assertThat(data(source = SourceSummary(1, emptyMap(), null)).isEmpty()).isFalse()
        assertThat(data(pending = 1).isEmpty()).isFalse()
        assertThat(data(facts = 1).isEmpty()).isFalse()
        assertThat(data(recentSources = 1).isEmpty()).isFalse()
    }

    @Test
    fun memoryFactSampleCarriesValueAndTruncatesLongValue() {
        val short = "小明 · 邮箱: a@example.com"
        val longValue = "x".repeat(200)
        val longSample = "小明 · 备注: $longValue"
        assertThat(short.length).isLessThan(41)
        assertThat(longSample.truncate(40)).hasLength(41) // 40 chars + ellipsis
        assertThat(longSample.truncate(40).endsWith("…")).isTrue()
    }
}
