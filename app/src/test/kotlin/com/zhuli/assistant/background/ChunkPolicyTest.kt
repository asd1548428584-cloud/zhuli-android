package com.zhuli.assistant.background

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ChunkPolicyTest {
    @Test
    fun continuesWhileBothLimitsUnreached() {
        assertThat(
            ChunkPolicy.shouldYield(processed = 10, maxItems = 25, elapsedMillis = 1_000L, maxRunMillis = 25_000L),
        ).isFalse()
    }

    @Test
    fun yieldsWhenItemLimitReached() {
        assertThat(
            ChunkPolicy.shouldYield(processed = 25, maxItems = 25, elapsedMillis = 1_000L, maxRunMillis = 25_000L),
        ).isTrue()
    }

    @Test
    fun yieldsWhenTimeBudgetReached() {
        assertThat(
            ChunkPolicy.shouldYield(processed = 1, maxItems = 25, elapsedMillis = 25_000L, maxRunMillis = 25_000L),
        ).isTrue()
    }

    @Test
    fun eitherLimitAloneIsEnoughToYield() {
        assertThat(ChunkPolicy.shouldYield(processed = 25, maxItems = 25, elapsedMillis = 0L)).isTrue()
        assertThat(ChunkPolicy.shouldYield(processed = 0, maxItems = 25, elapsedMillis = 25_000L)).isTrue()
    }

    @Test
    fun zeroMaxItemsDisablesItemLimit() {
        assertThat(
            ChunkPolicy.shouldYield(processed = 10_000, maxItems = 0, elapsedMillis = 1L, maxRunMillis = 25_000L),
        ).isFalse()
    }

    @Test
    fun zeroMaxRunMillisDisablesTimeLimit() {
        assertThat(
            ChunkPolicy.shouldYield(processed = 1, maxItems = 25, elapsedMillis = 9_999_999L, maxRunMillis = 0L),
        ).isFalse()
    }

    @Test
    fun negativeElapsedNeverYieldsByTime() {
        assertThat(
            ChunkPolicy.shouldYield(processed = 0, maxItems = 25, elapsedMillis = -1L, maxRunMillis = 25_000L),
        ).isFalse()
    }

    @Test
    fun defaultsArePositiveSaneValues() {
        assertThat(ChunkPolicy.DEFAULT_MAX_ITEMS).isGreaterThan(0)
        assertThat(ChunkPolicy.DEFAULT_MAX_RUN_MILLIS).isGreaterThan(0L)
    }

    @Test
    fun exactlyAtBothLimitsYields() {
        assertThat(
            ChunkPolicy.shouldYield(processed = 25, maxItems = 25, elapsedMillis = 25_000L, maxRunMillis = 25_000L),
        ).isTrue()
    }

    @Test
    fun processedBelowLimitAndTimeBelowBudgetContinues() {
        assertThat(
            ChunkPolicy.shouldYield(processed = 24, maxItems = 25, elapsedMillis = 24_999L, maxRunMillis = 25_000L),
        ).isFalse()
    }
}
