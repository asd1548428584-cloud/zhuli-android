package com.zhuli.assistant.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId

class BudgetPolicyTest {
    private val limits = BudgetLimits(dailyLimitMicros = 5_000_000, monthlyLimitMicros = 50_000_000, perTaskMaxCalls = 8)

    @Test
    fun allowsWhenUnderAllLimitsAndZeroMeansUnlimited() {
        assertThat(BudgetPolicy.evaluate(4_999_999, 49_999_999, 7, limits)).isEqualTo(BudgetDecision.ALLOW)
        val unlimited = BudgetLimits(0, 0, 0)
        assertThat(BudgetPolicy.evaluate(Long.MAX_VALUE, Long.MAX_VALUE, Int.MAX_VALUE, unlimited))
            .isEqualTo(BudgetDecision.ALLOW)
    }

    @Test
    fun blocksAtDailyAndMonthlyLimit() {
        assertThat(BudgetPolicy.evaluate(5_000_000, 10_000_000, 0, limits))
            .isEqualTo(BudgetDecision.DAILY_LIMIT_REACHED)
        assertThat(BudgetPolicy.evaluate(0, 50_000_000, 0, limits))
            .isEqualTo(BudgetDecision.MONTHLY_LIMIT_REACHED)
        // Monthly check wins when both are reached; UI still shows both values.
        assertThat(BudgetPolicy.evaluate(5_000_000, 50_000_000, 0, limits))
            .isEqualTo(BudgetDecision.MONTHLY_LIMIT_REACHED)
    }

    @Test
    fun blocksPerTaskCallsIndependentlyFromCost() {
        assertThat(BudgetPolicy.evaluate(0, 0, 7, limits)).isEqualTo(BudgetDecision.ALLOW)
        assertThat(BudgetPolicy.evaluate(0, 0, 8, limits)).isEqualTo(BudgetDecision.PER_TASK_LIMIT_REACHED)
    }

    @Test
    fun costEstimatorRoundsUpPerTokenClassAndHandlesZeroPrice() {
        assertThat(CostEstimator.estimate(1_000_000, 1_000_000, 2_000_000, 8_000_000)).isEqualTo(10_000_000)
        assertThat(CostEstimator.estimate(1, 0, 1, 0)).isEqualTo(1)
        assertThat(CostEstimator.estimate(0, 0, 1, 1)).isEqualTo(0)
        assertThat(CostEstimator.estimate(123, 456, 0, 0)).isEqualTo(0)
        assertThat(CostEstimator.estimate(123, 456, 1_500_000, 0)).isEqualTo(185) // ceil(123*1.5)=185
    }

    @Test
    fun tokenEstimatorIsConservativeForChineseAndHandlesMixedText() {
        assertThat(TokenEstimator.estimate("")).isEqualTo(0)
        assertThat(TokenEstimator.estimate("hello world")).isAtLeast(2)
        assertThat(TokenEstimator.estimate("你好世界")).isEqualTo(4)
        assertThat(TokenEstimator.estimateMessages(listOf(ChatMessage(ChatRole.USER, "你好")))).isEqualTo(6)
    }

    @Test
    fun budgetPeriodsUseLocalCalendarBoundaries() {
        val zone = ZoneId.of("Asia/Shanghai")
        // 2026-12-21 10:30 +08:00 = 2026-12-21T02:30:00Z
        val now = 1_797_819_000_000L
        val dayStart = BudgetPeriods.startOfDayMillis(now, zone)
        val nextDay = BudgetPeriods.startOfNextDayMillis(now, zone)
        val monthStart = BudgetPeriods.startOfMonthMillis(now, zone)
        val nextMonth = BudgetPeriods.startOfNextMonthMillis(now, zone)
        assertThat(nextDay - dayStart).isEqualTo(24L * 60 * 60 * 1000)
        assertThat(now).isAtLeast(dayStart)
        assertThat(now).isLessThan(nextDay)
        assertThat(monthStart).isLessThan(now)
        assertThat(nextMonth).isGreaterThan(now)
        // monthStart is local 1st day 00:00
        assertThat(java.time.Instant.ofEpochMilli(monthStart).atZone(zone).dayOfMonth).isEqualTo(1)
        assertThat(java.time.Instant.ofEpochMilli(monthStart).atZone(zone).hour).isEqualTo(0)
    }
}
