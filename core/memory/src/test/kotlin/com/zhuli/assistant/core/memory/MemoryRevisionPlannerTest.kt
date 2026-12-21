package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryRevisionPlannerTest {

    private val fakeApiKey = "sk-" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4"

    @Test
    fun revisionSummariesNeverKeepSecretOriginalValue() {
        val revision = MemoryRevisionPlanner.planRevision(
            memoryId = "f-1",
            revisionNo = 2,
            changeKind = MemoryChangeKind.SUPERSEDE,
            beforeFact = null,
            afterFact = null,
            reason = "更新配置",
            actor = SourceTrust.USER_EXPLICIT,
            sourceId = "src-1",
            now = 10L,
        )
        // 空事实摘要不含秘密
        assertThat(revision.beforeSummary).isEqualTo("(无)")
        assertThat(revision.afterSummary).isEqualTo("(无)")
    }

    @Test
    fun factSummaryIsRedactedAndTruncated() {
        val longSecretValue = "$fakeApiKey " + "x".repeat(200)
        val fact = MemoryFact(
            id = "f-1",
            memoryType = MemoryType.FACT,
            subjectEntityId = null,
            subjectName = MEMORY_USER_SUBJECT,
            predicate = "配置",
            value = longSecretValue,
            scope = MemoryScope.GLOBAL,
            status = MemoryStatus.ACTIVE,
            confidence = 0.5,
            basis = MemoryBasis.USER_EXPLICIT,
            observedAt = 1L,
            updatedAt = 1L,
        )
        val summary = MemoryRevisionPlanner.summarize(fact)
        assertThat(summary).doesNotContain(fakeApiKey)
        assertThat(summary.length).isAtMost(MemoryRevisionPlanner.SUMMARY_MAX_CHARS)
        assertThat(summary).contains("value=")
    }

    @Test
    fun planRevisionIncrementsRevisionNumber() {
        assertThat(MemoryRevisionPlanner.nextRevisionNo(1)).isEqualTo(2)
        assertThat(MemoryRevisionPlanner.nextRevisionNo(7)).isEqualTo(8)
        val revision = MemoryRevisionPlanner.planRevision(
            memoryId = "f-1",
            revisionNo = 2,
            changeKind = MemoryChangeKind.UPDATE,
            beforeFact = null,
            afterFact = null,
            reason = "用户纠错",
            actor = SourceTrust.USER_EXPLICIT,
            sourceId = null,
            now = 5L,
        )
        assertThat(revision.revisionNo).isEqualTo(2)
        assertThat(revision.changeKind).isEqualTo(MemoryChangeKind.UPDATE)
        assertThat(revision.actor).isEqualTo(SourceTrust.USER_EXPLICIT)
    }

    @Test
    fun invalidRevisionNumberIsRejected() {
        try {
            MemoryRevisionPlanner.planRevision(
                memoryId = "f-1",
                revisionNo = 0,
                changeKind = MemoryChangeKind.ADD,
                beforeFact = null,
                afterFact = null,
                reason = "x",
                actor = SourceTrust.USER_EXPLICIT,
                sourceId = null,
                now = 1L,
            )
            throw AssertionError("expected requirement failure")
        } catch (e: IllegalArgumentException) {
            assertThat(e.message).contains("revisionNo")
        }
    }
}
