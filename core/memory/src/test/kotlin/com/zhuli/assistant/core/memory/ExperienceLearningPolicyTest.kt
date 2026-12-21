package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExperienceLearningPolicyTest {

    private fun signal(
        occurrenceCount: Int = 3,
        successCount: Int = 3,
        failureCount: Int = 0,
        userCorrectionCount: Int = 0,
        lastUsedAt: Long? = 10_000_000L,
        now: Long = 10_000_000L,
        sourceTrust: SourceTrust = SourceTrust.USER_EXPLICIT,
        containsSecret: Boolean = false,
        userExplicitInstruction: Boolean = false,
        conflictsWithUserPreference: Boolean = false,
    ): ExperienceLearningPolicy.Signal = ExperienceLearningPolicy.Signal(
        occurrenceCount = occurrenceCount,
        successCount = successCount,
        failureCount = failureCount,
        userCorrectionCount = userCorrectionCount,
        lastUsedAt = lastUsedAt,
        now = now,
        sourceTrust = sourceTrust,
        containsSecret = containsSecret,
        userExplicitInstruction = userExplicitInstruction,
        conflictsWithUserPreference = conflictsWithUserPreference,
    )

    @Test
    fun secretContentIsNeverPromoted() {
        val (decision, reason) = ExperienceLearningPolicy.explain(signal(containsSecret = true))
        assertThat(decision).isEqualTo(ExperienceDecision.IGNORE)
        assertThat(reason).contains("秘密")
    }

    @Test
    fun untrustedThirdPartyContentCannotBecomeUserInstruction() {
        for (trust in listOf(
            SourceTrust.ASSISTANT_OUTPUT,
            SourceTrust.SYSTEM_PROMPT,
            SourceTrust.TOOL_OUTPUT,
            SourceTrust.EXTERNAL_DATA,
        )) {
            val (decision, _) = ExperienceLearningPolicy.explain(signal(sourceTrust = trust))
            assertThat(decision).isEqualTo(ExperienceDecision.IGNORE)
        }
    }

    @Test
    fun userExplicitInstructionPromotesImmediately() {
        val (decision, reason) = ExperienceLearningPolicy.explain(
            signal(userExplicitInstruction = true, occurrenceCount = 1),
        )
        assertThat(decision).isEqualTo(ExperienceDecision.PROMOTE)
        assertThat(reason).contains("以后都这样")
    }

    @Test
    fun singleOccurrenceNeverPromotes() {
        val (decision, reason) = ExperienceLearningPolicy.explain(signal(occurrenceCount = 1))
        assertThat(decision).isEqualTo(ExperienceDecision.KEEP_CANDIDATE)
        assertThat(reason).contains("继续观察")
    }

    @Test
    fun conflictWithUserPreferenceNeedsReview() {
        val (decision, reason) = ExperienceLearningPolicy.explain(
            signal(conflictsWithUserPreference = true, userExplicitInstruction = true),
        )
        // 与明确偏好冲突优先于强指令：需要用户裁决
        assertThat(decision).isEqualTo(ExperienceDecision.NEEDS_REVIEW)
        assertThat(reason).contains("冲突")
    }

    @Test
    fun userCorrectionDemandsRevisionBeforePromotion() {
        val (decision, reason) = ExperienceLearningPolicy.explain(signal(userCorrectionCount = 2))
        assertThat(decision).isEqualTo(ExperienceDecision.NEEDS_REVIEW)
        assertThat(reason).contains("纠正")
    }

    @Test
    fun repeatedSuccessfulPatternPromotes() {
        val (decision, reason) = ExperienceLearningPolicy.explain(signal(occurrenceCount = 5, successCount = 5))
        assertThat(decision).isEqualTo(ExperienceDecision.PROMOTE)
        assertThat(reason).contains("阈值")
    }

    @Test
    fun lowSuccessRateStaysNeedsReview() {
        val (decision, reason) = ExperienceLearningPolicy.explain(
            signal(occurrenceCount = 5, successCount = 2, failureCount = 3),
        )
        assertThat(decision).isEqualTo(ExperienceDecision.NEEDS_REVIEW)
        assertThat(reason).contains("成功率")
    }

    @Test
    fun stalePatternStaysCandidate() {
        val (decision, reason) = ExperienceLearningPolicy.explain(
            signal(occurrenceCount = 5, successCount = 5, lastUsedAt = 1_000L, now = 100_000_000_000L),
        )
        assertThat(decision).isEqualTo(ExperienceDecision.KEEP_CANDIDATE)
        assertThat(reason).contains("观察窗口")
    }

    @Test
    fun zeroOccurrenceIsIgnored() {
        val (decision, _) = ExperienceLearningPolicy.explain(signal(occurrenceCount = 0))
        assertThat(decision).isEqualTo(ExperienceDecision.IGNORE)
    }
}
