package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryDeduplicatorTest {

    private fun candidate(
        value: String = "咖啡",
        predicate: String = "偏好",
        sourceId: String = "src-1",
        confidence: Double = 0.6,
    ): MemoryCandidate = MemoryCandidate(
        candidateId = "c-$value-$sourceId",
        action = MemoryAction.ADD,
        memoryType = MemoryType.PREFERENCE,
        subjectName = MEMORY_USER_SUBJECT,
        predicate = predicate,
        value = value,
        confidence = confidence,
        evidenceRefs = listOf(MemoryEvidenceRef(sourceId = sourceId, role = MemoryEvidenceRole.EXTERNAL_SOURCE)),
        proposedBy = SourceTrust.EXTERNAL_DATA,
    )

    @Test
    fun slotKeyIsConsistentBetweenCandidateAndFact() {
        val c = candidate()
        val fact = MemoryFact(
            id = "f-1",
            memoryType = MemoryType.PREFERENCE,
            subjectEntityId = null,
            subjectName = MEMORY_USER_SUBJECT,
            predicate = "偏好",
            value = "咖啡",
            scope = MemoryScope.GLOBAL,
            status = MemoryStatus.ACTIVE,
            confidence = 0.6,
            basis = MemoryBasis.EXTERNAL_SOURCE,
            observedAt = 1L,
            updatedAt = 1L,
        )
        assertThat(MemoryDeduplicator.slotKey(c)).isEqualTo(MemoryDeduplicator.slotKey(fact))
    }

    @Test
    fun slotKeySeparatesScopeAndQualifier() {
        val global = MemoryDeduplicator.slotKey("用户", "偏好", null, MemoryScope.GLOBAL, null)
        val project = MemoryDeduplicator.slotKey("用户", "偏好", null, MemoryScope.PROJECT, "p-1")
        assertThat(global).isNotEqualTo(project)
        assertThat(global).isEqualTo("用户|偏好||global:")
        assertThat(project).isEqualTo("用户|偏好||project:p-1")
    }

    @Test
    fun sameSourceRepeatedDoesNotCountAsIndependentEvidence() {
        val refs = listOf(
            MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.EXTERNAL_SOURCE, excerpt = "a"),
            MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.EXTERNAL_SOURCE, excerpt = "b"),
            MemoryEvidenceRef(sourceId = "src-2", role = MemoryEvidenceRole.EXTERNAL_SOURCE),
        )
        assertThat(MemoryDeduplicator.independentEvidenceCount(refs)).isEqualTo(2)
        assertThat(MemoryDeduplicator.evidenceIndependentKeys(refs)).containsExactly("src-1", "src-2")
    }

    @Test
    fun mergeEvidenceDeduplicatesBySourceKey() {
        val merged = MemoryDeduplicator.mergeEvidence(
            existing = listOf(MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.USER_STATEMENT)),
            incoming = listOf(
                MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.USER_CONFIRMATION),
                MemoryEvidenceRef(sourceId = "src-2", role = MemoryEvidenceRole.EXTERNAL_SOURCE),
            ),
        )
        assertThat(merged).hasSize(2)
        assertThat(merged.map { it.sourceId }).containsExactly("src-1", "src-2")
    }

    @Test
    fun mergeCandidatesCollapsesSameSlotIntoOne() {
        val merged = MemoryDeduplicator.mergeCandidates(
            listOf(
                candidate(sourceId = "src-1", confidence = 0.6),
                candidate(sourceId = "src-2", confidence = 0.7),
            ),
        )
        assertThat(merged).hasSize(1)
        val m = merged.single()
        assertThat(m.evidenceRefs).hasSize(2)
        assertThat(m.confidence).isEqualTo(0.7)
    }

    @Test
    fun reinforceRaisesConfidenceAndRevisionCappedAtOne() {
        val fact = MemoryFact(
            id = "f-1",
            memoryType = MemoryType.PREFERENCE,
            subjectEntityId = null,
            subjectName = MEMORY_USER_SUBJECT,
            predicate = "偏好",
            value = "咖啡",
            scope = MemoryScope.GLOBAL,
            status = MemoryStatus.ACTIVE,
            confidence = 0.95,
            basis = MemoryBasis.USER_EXPLICIT,
            observedAt = 1L,
            updatedAt = 1L,
            revision = 3,
        )
        val reinforced = MemoryDeduplicator.reinforce(fact, addedIndependentCount = 3, now = 10L)
        assertThat(reinforced.confidence).isEqualTo(1.0)
        assertThat(reinforced.revision).isEqualTo(4)
        assertThat(reinforced.updatedAt).isEqualTo(10L)
        assertThat(MemoryDeduplicator.reinforce(fact, addedIndependentCount = 0, now = 10L)).isSameInstanceAs(fact)
    }
}
