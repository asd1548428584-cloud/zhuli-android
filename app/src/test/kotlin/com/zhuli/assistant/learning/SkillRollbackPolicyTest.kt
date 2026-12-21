package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.SkillRevisionRecord
import org.junit.Test

class SkillRollbackPolicyTest {
    private fun revision(version: String, state: String = "DRAFT") = SkillRevisionRecord(
        id = 0L,
        skillId = "demo.skill",
        version = version,
        dslJson = "{}",
        state = state,
        createdBy = "user-1",
        approvedBy = null,
        createdAt = 0L,
        approvedAt = null,
        testReportJson = null,
        changeReason = null,
    )

    @Test
    fun noHistoryIsRejected() {
        val decision = SkillRollbackPolicy.decide(emptyList(), "1.0.0")
        assertThat(decision).isInstanceOf(SkillRollbackPolicy.Decision.Rejected::class.java)
        assertThat((decision as SkillRollbackPolicy.Decision.Rejected).code)
            .isEqualTo(SkillRollbackPolicy.CODE_NO_HISTORY)
    }

    @Test
    fun onlyCurrentVersionIsRejected() {
        val decision = SkillRollbackPolicy.decide(listOf(revision("1.0.0")), "1.0.0")
        assertThat((decision as SkillRollbackPolicy.Decision.Rejected).code)
            .isEqualTo(SkillRollbackPolicy.CODE_NO_PREVIOUS_VERSION)
    }

    @Test
    fun previousVersionIsAccepted() {
        val revisions = listOf(revision("1.0.0"), revision("1.1.0"), revision("1.2.0"))
        val decision = SkillRollbackPolicy.decide(revisions, "1.2.0")
        assertThat(decision).isInstanceOf(SkillRollbackPolicy.Decision.Accepted::class.java)
        assertThat((decision as SkillRollbackPolicy.Decision.Accepted).target.version).isEqualTo("1.1.0")
    }

    @Test
    fun previousVersionQueryReturnsVersionOrNull() {
        assertThat(SkillRollbackPolicy.previousVersion(emptyList(), "1.0.0")).isNull()
        val revisions = listOf(revision("1.0.0"), revision("1.1.0"))
        assertThat(SkillRollbackPolicy.previousVersion(revisions, "1.1.0")).isEqualTo("1.0.0")
    }
}
