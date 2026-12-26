package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.ExperienceKind
import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.core.data.repository.LearnedExperienceRecord
import org.junit.Test

class ExperienceLifecycleTest {
    private val now = 1_800_000_000_000L
    private val base = LearnedExperienceRecord(
        id = "exp-1",
        kind = ExperienceKind.EXPERIENCE,
        title = "原经验",
        content = "原始内容",
        aliasesJson = "[\"原经验\"]",
        scope = "GLOBAL",
        confidence = 0.75,
        status = ExperienceStatus.CANDIDATE,
        sourceEvidenceJson = "{}",
        useCount = 5,
        successCount = 4,
        failureCount = 1,
        lastUsedAt = now - 10L,
        pinned = false,
        createdAt = 100L,
        updatedAt = 100L,
        version = 1,
        previousVersionId = null,
    )

    @Test
    fun approveCandidateAndDisableActive() {
        val approved = ExperienceLifecycle.approve(base, now)
        assertThat(approved.status).isEqualTo(ExperienceStatus.ACTIVE)
        assertThat(approved.updatedAt).isEqualTo(now)
        val disabled = ExperienceLifecycle.disable(approved, now + 1)
        assertThat(disabled.status).isEqualTo(ExperienceStatus.DISABLED)
        assertThat(ExperienceLifecycle.approve(disabled, now + 2).status).isEqualTo(ExperienceStatus.ACTIVE)
    }

    @Test
    fun editCreatesNextVersionArchivesOldAndKeepsCounts() {
        val active = base.copy(status = ExperienceStatus.ACTIVE)
        val (archived, next) = ExperienceLifecycle.edit(active, "exp-2", " 新标题 ", "新内容", now)
        assertThat(archived.id).isEqualTo("exp-1")
        assertThat(archived.status).isEqualTo(ExperienceStatus.ARCHIVED)
        assertThat(next.id).isEqualTo("exp-2")
        assertThat(next.title).isEqualTo("新标题")
        assertThat(next.content).isEqualTo("新内容")
        assertThat(next.status).isEqualTo(ExperienceStatus.ACTIVE)
        assertThat(next.version).isEqualTo(2)
        assertThat(next.previousVersionId).isEqualTo("exp-1")
        assertThat(next.useCount).isEqualTo(5)
        assertThat(next.successCount).isEqualTo(4)
        assertThat(next.failureCount).isEqualTo(1)
    }

    @Test
    fun editingCandidateKeepsItCandidateUntilApproved() {
        val (archived, next) = ExperienceLifecycle.edit(base, "exp-2", "改候选", "改内容", now)
        assertThat(archived.status).isEqualTo(ExperienceStatus.ARCHIVED)
        assertThat(next.status).isEqualTo(ExperienceStatus.CANDIDATE)
        assertThat(next.previousVersionId).isEqualTo("exp-1")
    }

    @Test
    fun rollbackRestoresPreviousContentAsNewVersionWithCurrentStats() {
        val previous = base.copy(
            id = "exp-1",
            status = ExperienceStatus.ARCHIVED,
            content = "旧内容",
            title = "旧标题",
            aliasesJson = "[\"旧别名\"]",
            confidence = 0.6,
            version = 1,
        )
        val current = base.copy(
            id = "exp-2",
            status = ExperienceStatus.ACTIVE,
            content = "新内容",
            title = "新标题",
            aliasesJson = "[\"新别名\"]",
            confidence = 0.8,
            version = 2,
            previousVersionId = "exp-1",
            useCount = 9,
            successCount = 7,
            failureCount = 2,
        )
        val (archived, next) = ExperienceLifecycle.rollback(current, previous, "exp-3", now)
        assertThat(archived.id).isEqualTo("exp-2")
        assertThat(archived.status).isEqualTo(ExperienceStatus.ARCHIVED)
        assertThat(next.id).isEqualTo("exp-3")
        assertThat(next.title).isEqualTo("旧标题")
        assertThat(next.content).isEqualTo("旧内容")
        assertThat(next.aliasesJson).isEqualTo("[\"旧别名\"]")
        assertThat(next.confidence).isWithin(0.0001).of(0.6)
        assertThat(next.status).isEqualTo(ExperienceStatus.ACTIVE)
        assertThat(next.version).isEqualTo(3)
        assertThat(next.previousVersionId).isEqualTo("exp-2")
        assertThat(next.useCount).isEqualTo(9)
        assertThat(next.successCount).isEqualTo(7)
        assertThat(next.failureCount).isEqualTo(2)
    }
}
