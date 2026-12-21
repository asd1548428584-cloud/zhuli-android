package com.zhuli.assistant.core.brief

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BriefTest {
    private fun draft(vararg sections: BriefSection) = BriefDraft(
        kind = BriefKind.DAILY,
        periodLabel = "2026-12-21",
        generatedAt = 1L,
        sections = sections.toList(),
    )

    @Test
    fun emptyDataProducesHonestEmptyBriefWithoutNumbers() {
        val text = BriefComposer.compose(draft())
        assertThat(text).contains("没有可汇总的数据")
        assertThat(text).doesNotContain("0 条")
        assertThat(text).doesNotContain("推测")
    }

    @Test
    fun composerIncludesCountsAndSourceRefsWithoutInventing() {
        val text = BriefComposer.compose(
            draft(
                BriefSection("待办", listOf(BriefItem("今天到期", "交材料", 2, listOf("task:1", "task:2")))),
                BriefSection("空分区", emptyList()),
            ),
        )
        assertThat(text).contains("zhuli 今日简报 · 2026-12-21")
        assertThat(text).contains("今天到期：交材料（2 条）")
        assertThat(text).contains("来源：task:1、task:2")
        assertThat(text).doesNotContain("空分区")
    }

    @Test
    fun composerClipsLongOutput() {
        val longItem = BriefItem("x", "y".repeat(10_000))
        val text = BriefComposer.compose(draft(BriefSection("s", listOf(longItem))))
        assertThat(text.length).isAtMost(BriefComposer.MAX_CHARS)
    }

    @Test
    fun quietHoursHandleWrapAroundAndDisabled() {
        assertThat(QuietHoursPolicy.isQuietAt(23 * 60, 22 * 60, 7 * 60, true)).isTrue()
        assertThat(QuietHoursPolicy.isQuietAt(6 * 60 + 59, 22 * 60, 7 * 60, true)).isTrue()
        assertThat(QuietHoursPolicy.isQuietAt(7 * 60, 22 * 60, 7 * 60, true)).isFalse()
        assertThat(QuietHoursPolicy.isQuietAt(15 * 60, 22 * 60, 7 * 60, true)).isFalse()
        assertThat(QuietHoursPolicy.isQuietAt(23 * 60, 22 * 60, 7 * 60, false)).isFalse()
        assertThat(QuietHoursPolicy.isQuietAt(10 * 60, 9 * 60, 17 * 60, true)).isTrue()
        assertThat(QuietHoursPolicy.isQuietAt(18 * 60, 9 * 60, 17 * 60, true)).isFalse()
    }

    @Test
    fun onlyUserDefinedEmergencyCanBypassQuietHours() {
        val emergency = ProactiveSuggestion("e1", SuggestionKind.TASK_DUE, "紧急", "", SuggestionPriority.USER_DEFINED_EMERGENCY, createdAt = 1L)
        val normalHigh = ProactiveSuggestion("h1", SuggestionKind.TASK_DUE, "高", "", SuggestionPriority.HIGH, createdAt = 1L)
        assertThat(QuietHoursPolicy.canNotify(emergency, 23 * 60, true, 22 * 60, 7 * 60, setOf("e1"))).isTrue()
        assertThat(QuietHoursPolicy.canNotify(emergency, 23 * 60, true, 22 * 60, 7 * 60, emptySet())).isFalse()
        assertThat(QuietHoursPolicy.canNotify(normalHigh, 23 * 60, true, 22 * 60, 7 * 60, setOf("h1"))).isFalse()
        assertThat(QuietHoursPolicy.canNotify(normalHigh, 15 * 60, true, 22 * 60, 7 * 60, emptySet())).isTrue()
    }

    @Test
    fun rateLimiterEnforcesDailyLimitAndMinimumInterval() {
        assertThat(ProactiveRateLimiter.canSend(nowMillis = 100, lastSentAtMillis = null, sentToday = 0, dailyLimit = 2, minIntervalMillis = 60_000))
            .isEqualTo(QuietHoursDecision.ALLOWED)
        assertThat(ProactiveRateLimiter.canSend(nowMillis = 100, lastSentAtMillis = 50, sentToday = 0, dailyLimit = 2, minIntervalMillis = 60_000))
            .isEqualTo(QuietHoursDecision.SUPPRESSED_RATE_LIMITED)
        assertThat(ProactiveRateLimiter.canSend(nowMillis = 100, lastSentAtMillis = 50, sentToday = 0, dailyLimit = 2, minIntervalMillis = 0))
            .isEqualTo(QuietHoursDecision.ALLOWED)
        assertThat(ProactiveRateLimiter.canSend(nowMillis = 1_000_000, lastSentAtMillis = 0, sentToday = 2, dailyLimit = 2, minIntervalMillis = 0))
            .isEqualTo(QuietHoursDecision.SUPPRESSED_RATE_LIMITED)
        assertThat(ProactiveRateLimiter.canSend(nowMillis = 100, lastSentAtMillis = 99, sentToday = 99, dailyLimit = 0, minIntervalMillis = 0))
            .isEqualTo(QuietHoursDecision.ALLOWED)
    }

    @Test
    fun proactiveSuggestionsRequireEvidenceAndRepeatedObservation() {
        fun obs(kind: SuggestionKind, evidence: Int = 2, sources: Int = 2, conf: Double = 0.8, days: Int = 5) =
            ProactiveSuggestionPolicy.Observation(kind, evidence, sources, conf, days)
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.TASK_DUE, evidence = 1, sources = 1))).isTrue()
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.TASK_DUE, evidence = 0))).isFalse()
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.TASK_DUE, conf = 0.49))).isFalse()
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.HABIT_CHANGE, days = 4))).isFalse()
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.HABIT_CHANGE, days = 5, sources = 2))).isTrue()
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.PROJECT_STALLED, days = 2))).isFalse()
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.PROJECT_STALLED, days = 3))).isTrue()
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.SCHEDULE_CONFLICT, evidence = 1))).isFalse()
        assertThat(ProactiveSuggestionPolicy.shouldSurface(obs(SuggestionKind.OTHER, evidence = 1))).isFalse()
    }
}
