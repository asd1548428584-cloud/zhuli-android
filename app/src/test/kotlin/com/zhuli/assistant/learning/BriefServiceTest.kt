package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.SourceSummary
import com.zhuli.assistant.core.data.repository.UsageSummary
import org.junit.Test

class BriefServiceTest {
    private fun data(
        source: SourceSummary = SourceSummary(0, emptyMap(), null),
        pending: Int = 0,
        due: Int = 0,
        facts: Int = 0,
        samples: List<String> = emptyList(),
        usage: UsageSummary = UsageSummary(),
        now: Long = 1_700_000_000_000L,
    ) = BriefData(
        source = source,
        pendingReminders = pending,
        dueReminders = due,
        memoryFactCount = facts,
        memoryFactSamples = samples,
        usage = usage,
        nowMillis = now,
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
}
