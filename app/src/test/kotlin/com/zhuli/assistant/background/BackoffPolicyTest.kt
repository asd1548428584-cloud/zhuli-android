package com.zhuli.assistant.background

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BackoffPolicyTest {
    @Test
    fun firstAttemptWaitsAroundBase() {
        val delay = BackoffPolicy.nextDelayMillis(attempt = 1, random = { 0.5 })
        assertThat(delay).isIn(15_000L..30_000L)
    }

    @Test
    fun secondAttemptDoublesBase() {
        val delay = BackoffPolicy.nextDelayMillis(attempt = 2, random = { 0.5 })
        assertThat(delay).isIn(30_000L..60_000L)
    }

    @Test
    fun exponentialGrowthFollowsDoubling() {
        val base = 10_000L
        for (attempt in 1..5) {
            val expected = base * (1L shl (attempt - 1)) * 0.75
            val delay = BackoffPolicy.nextDelayMillis(attempt, baseMillis = base, random = { 0.5 })
            assertThat(delay.toDouble()).isWithin(0.001).of(expected)
        }
    }

    @Test
    fun capsAtMaxMillis() {
        val delay = BackoffPolicy.nextDelayMillis(
            attempt = 20,
            baseMillis = 30_000L,
            maxMillis = 60_000L,
            random = { 0.99 },
        )
        assertThat(delay).isAtMost(60_000L)
        assertThat(delay).isAtLeast(30_000L)
    }

    @Test
    fun staysAtMaxForVeryLargeAttempts() {
        val first = BackoffPolicy.nextDelayMillis(attempt = 50, maxMillis = 60_000L, random = { 0.5 })
        val second = BackoffPolicy.nextDelayMillis(attempt = 51, maxMillis = 60_000L, random = { 0.5 })
        assertThat(first).isEqualTo(second)
    }

    @Test
    fun nonPositiveAttemptTreatedAsFirst() {
        assertThat(BackoffPolicy.nextDelayMillis(attempt = 0, random = { 0.5 }))
            .isEqualTo(BackoffPolicy.nextDelayMillis(attempt = 1, random = { 0.5 }))
        assertThat(BackoffPolicy.nextDelayMillis(attempt = -3, random = { 0.5 }))
            .isEqualTo(BackoffPolicy.nextDelayMillis(attempt = 1, random = { 0.5 }))
    }

    @Test
    fun overflowSafeWithExtremeValues() {
        val delay = BackoffPolicy.nextDelayMillis(
            attempt = 100,
            baseMillis = 1_000_000_000_000L,
            maxMillis = Long.MAX_VALUE,
            random = { 0.5 },
        )
        assertThat(delay).isAtMost(Long.MAX_VALUE)
        assertThat(delay).isGreaterThan(0L)
    }

    @Test
    fun customBaseAndCapAreRespected() {
        val delay = BackoffPolicy.nextDelayMillis(
            attempt = 3,
            baseMillis = 1_000L,
            maxMillis = 5_000L,
            random = { 0.0 },
        )
        // 1_000 -> 2_000 -> 4_000，抖动 0.5x。
        assertThat(delay).isEqualTo(2_000L)
    }

    @Test
    fun jitterStaysWithinHalfAndFull() {
        val capped = BackoffPolicy.nextDelayMillis(attempt = 1, baseMillis = 40_000L, maxMillis = 40_000L, random = { 0.0 })
        val full = BackoffPolicy.nextDelayMillis(attempt = 1, baseMillis = 40_000L, maxMillis = 40_000L, random = { 1.0 })
        assertThat(capped).isEqualTo(20_000L)
        assertThat(full).isEqualTo(40_000L)
    }

    @Test
    fun minimumDelayIsOneMillisecond() {
        val delay = BackoffPolicy.nextDelayMillis(attempt = 1, baseMillis = 1L, maxMillis = 1L, random = { 0.0 })
        assertThat(delay).isEqualTo(1L)
    }

    @Test
    fun nextNotBeforeIsNowPlusDelay() {
        val now = 1_700_000_000_000L
        val notBefore = BackoffPolicy.nextNotBeforeMillis(now, attempt = 1, random = { 0.5 })
        assertThat(notBefore).isGreaterThan(now)
        assertThat(notBefore - now).isIn(15_000L..30_000L)
    }
}
