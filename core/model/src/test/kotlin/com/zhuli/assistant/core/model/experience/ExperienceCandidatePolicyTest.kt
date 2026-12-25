package com.zhuli.assistant.core.model.experience

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExperienceCandidatePolicyTest {

    private fun fp(intent: String, tools: List<String>, write: Boolean = false) =
        InstructionFingerprint(intent, tools, write)

    @Test
    fun belowThresholdNoCandidate() {
        val current = fp("create_reminder", listOf("create_reminder"))
        val history = listOf(
            fp("create_reminder", listOf("create_reminder")),
            fp("create_reminder", listOf("create_reminder")),
        )
        assertThat(ExperienceCandidatePolicy.evaluate(current, history)).isNull()
    }

    @Test
    fun atThresholdFormsCandidate() {
        val current = fp("query_calendar", listOf("list_calendar"))
        val history = listOf(
            fp("query_calendar", listOf("list_calendar")),
            fp("query_calendar", listOf("list_calendar")),
            fp("query_calendar", listOf("list_calendar")),
        )
        val candidate = ExperienceCandidatePolicy.evaluate(current, history)
        assertThat(candidate).isNotNull()
        assertThat(candidate!!.intentKey).isEqualTo("query_calendar")
        assertThat(candidate.occurrences).isEqualTo(3)
        assertThat(candidate.confidence).isWithin(1e-9).of(0.6)
        assertThat(candidate.requiresPerStepApproval).isFalse()
    }

    @Test
    fun writeToolsRequirePerStepApproval() {
        val current = fp("create_reminder", listOf("create_reminder"), write = true)
        val history = List(3) { fp("create_reminder", listOf("create_reminder"), write = true) }
        val candidate = ExperienceCandidatePolicy.evaluate(current, history)
        assertThat(candidate).isNotNull()
        assertThat(candidate!!.requiresPerStepApproval).isTrue()
    }

    @Test
    fun differentIntentOrToolsNoCandidate() {
        val current = fp("query_calendar", listOf("list_calendar"))
        val history = listOf(
            fp("query_calendar", listOf("list_reminders")),
            fp("create_reminder", listOf("list_calendar")),
            fp("query_calendar", listOf("list_calendar")),
        )
        // 同一 (intent, tools) 仅 1 次 < 3
        assertThat(ExperienceCandidatePolicy.evaluate(current, history)).isNull()
    }

    @Test
    fun confidenceRisesAndCaps() {
        val current = fp("x", listOf("list_calendar"))
        val history = List(20) { fp("x", listOf("list_calendar")) }
        val candidate = ExperienceCandidatePolicy.evaluate(current, history)
        assertThat(candidate).isNotNull()
        assertThat(candidate!!.confidence).isWithin(1e-9).of(0.9)
    }

    @Test
    fun blankIntentRejected() {
        assertThat(ExperienceCandidatePolicy.evaluate(fp("", emptyList()), emptyList())).isNull()
    }
}