package com.zhuli.assistant.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AgentArgSummaryTest {
    @Test
    fun safeArgumentsAreShownVerbatim() {
        val summary = safeArgSummary(mapOf("title" to "周五复盘", "atEpochMillis" to "1767000000000"))
        assertThat(summary).contains("title=周五复盘")
        assertThat(summary).contains("atEpochMillis=1767000000000")
    }

    @Test
    fun unsafeArgumentsAreMasked() {
        val summary = safeArgSummary(mapOf("apiKey" to "sk-secret-value", "query" to "复盘"))
        assertThat(summary).contains("apiKey=已绑定参数")
        assertThat(summary).doesNotContain("sk-secret-value")
        assertThat(summary).contains("query=复盘")
    }

    @Test
    fun longSafeValuesAreTruncated() {
        val summary = safeArgSummary(mapOf("title" to "x".repeat(200)))
        assertThat(summary).contains("…")
        assertThat(summary).doesNotContain("x".repeat(200))
    }

    @Test
    fun emptyArgsShowsPlaceholder() {
        assertThat(safeArgSummary(emptyMap())).isEqualTo("（无参数）")
    }

    @Test
    fun reminderArgsSummarizeTitleAndTimeOnly() {
        val summary = safeArgSummary(mapOf("title" to "提醒", "atEpochMillis" to "1", "body" to "正文", "note" to "secret"))
        assertThat(summary).contains("title=提醒")
        assertThat(summary).contains("atEpochMillis=1")
        assertThat(summary).contains("body=正文")
        assertThat(summary).contains("note=已绑定参数")
    }
}
