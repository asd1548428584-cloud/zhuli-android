package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryConflictResolverTest {

    private fun fact(
        value: String = "北京",
        status: MemoryStatus = MemoryStatus.ACTIVE,
    ): MemoryFact = MemoryFact(
        id = "f-1",
        memoryType = MemoryType.FACT,
        subjectEntityId = null,
        subjectName = MEMORY_USER_SUBJECT,
        predicate = "住址",
        value = value,
        scope = MemoryScope.GLOBAL,
        status = status,
        confidence = 0.9,
        basis = MemoryBasis.USER_EXPLICIT,
        observedAt = 1L,
        updatedAt = 1L,
        revision = 1,
    )

    private fun candidate(
        action: MemoryAction = MemoryAction.UPDATE,
        value: String = "上海",
        evidence: List<MemoryEvidenceRef> = listOf(
            MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.USER_CORRECTION),
        ),
        proposedBy: SourceTrust = SourceTrust.USER_EXPLICIT,
    ): MemoryCandidate = MemoryCandidate(
        candidateId = "c-1",
        action = action,
        memoryType = MemoryType.FACT,
        subjectName = MEMORY_USER_SUBJECT,
        predicate = "住址",
        value = value,
        confidence = 0.95,
        evidenceRefs = evidence,
        proposedBy = proposedBy,
    )

    @Test
    fun addsNewFactWhenNoExistingActive() {
        val resolution = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(existing = emptyList(), candidate = candidate(action = MemoryAction.ADD)),
        )
        assertThat(resolution).isInstanceOf(MemoryConflictResolver.Resolution.AddNew::class.java)
        assertThat((resolution as MemoryConflictResolver.Resolution.AddNew).fact.status).isEqualTo(MemoryStatus.ACTIVE)
        assertThat((resolution as MemoryConflictResolver.Resolution.AddNew).fact.revision).isEqualTo(1)
    }

    @Test
    fun userCorrectionSupersedesOldValueAndKeepsRevisionChain() {
        val resolution = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(existing = listOf(fact()), candidate = candidate()),
        )
        assertThat(resolution).isInstanceOf(MemoryConflictResolver.Resolution.UpdateExisting::class.java)
        val update = resolution as MemoryConflictResolver.Resolution.UpdateExisting
        assertThat(update.superseded.status).isEqualTo(MemoryStatus.SUPERSEDED)
        assertThat(update.superseded.revision).isEqualTo(1)
        assertThat(update.newFact.status).isEqualTo(MemoryStatus.ACTIVE)
        assertThat(update.newFact.value).isEqualTo("上海")
        assertThat(update.newFact.revision).isEqualTo(2)
        assertThat(update.newFact.basis).isEqualTo(MemoryBasis.USER_CORRECTION)
        assertThat(update.revision.revisionNo).isEqualTo(2)
        assertThat(update.revision.changeKind).isEqualTo(MemoryChangeKind.SUPERSEDE)
    }

    @Test
    fun modelInferenceConflictingWithActiveFactDoesNotOverwrite() {
        val resolution = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(
                existing = listOf(fact()),
                candidate = candidate(
                    evidence = listOf(MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.MODEL_INFERENCE)),
                    proposedBy = SourceTrust.MODEL_INFERENCE,
                ),
            ),
        )
        assertThat(resolution).isInstanceOf(MemoryConflictResolver.Resolution.ConflictPending::class.java)
    }

    @Test
    fun userDecisionAcceptNewUpdatesOldFact() {
        val resolution = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(
                existing = listOf(fact()),
                candidate = candidate(
                    evidence = listOf(MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.MODEL_INFERENCE)),
                    proposedBy = SourceTrust.MODEL_INFERENCE,
                ),
                userDecision = MemoryConflictResolver.UserDecision.ACCEPT_NEW,
            ),
        )
        assertThat(resolution).isInstanceOf(MemoryConflictResolver.Resolution.UpdateExisting::class.java)
    }

    @Test
    fun userDecisionKeepOldDoesNothing() {
        val resolution = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(
                existing = listOf(fact()),
                candidate = candidate(),
                userDecision = MemoryConflictResolver.UserDecision.KEEP_OLD,
            ),
        )
        assertThat(resolution).isInstanceOf(MemoryConflictResolver.Resolution.Noop::class.java)
        assertThat((resolution as MemoryConflictResolver.Resolution.Noop).reason).contains("USER_KEEPS_OLD")
    }

    @Test
    fun deleteCreatesTombstoneAndSecondDeleteIsNoop() {
        val first = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(existing = listOf(fact()), candidate = candidate(action = MemoryAction.DELETE)),
        )
        assertThat(first).isInstanceOf(MemoryConflictResolver.Resolution.Delete::class.java)
        val tombstone = (first as MemoryConflictResolver.Resolution.Delete).tombstone
        assertThat(tombstone.kind).isEqualTo(MemoryChangeKind.DELETE)
        assertThat(tombstone.slotKey).isEqualTo(MemoryDeduplicator.slotKey(fact()))

        val second = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(
                existing = listOf(fact()),
                candidate = candidate(action = MemoryAction.DELETE),
                tombstones = listOf(tombstone),
            ),
        )
        assertThat(second).isInstanceOf(MemoryConflictResolver.Resolution.Noop::class.java)
        assertThat((second as MemoryConflictResolver.Resolution.Noop).reason).contains("ALREADY_TOMBSTONED")
    }

    @Test
    fun identicalValueIsDuplicateNoop() {
        val resolution = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(existing = listOf(fact()), candidate = candidate(value = "北京")),
        )
        assertThat(resolution).isInstanceOf(MemoryConflictResolver.Resolution.Noop::class.java)
        assertThat((resolution as MemoryConflictResolver.Resolution.Noop).reason).contains("DUPLICATE")
    }

    @Test
    fun candidateWithoutEvidenceNeverBecomesActive() {
        val resolution = MemoryConflictResolver.resolve(
            MemoryConflictResolver.Input(
                existing = emptyList(),
                candidate = candidate(action = MemoryAction.ADD).copy(evidenceRefs = emptyList()),
            ),
        )
        assertThat(resolution).isInstanceOf(MemoryConflictResolver.Resolution.Noop::class.java)
        assertThat((resolution as MemoryConflictResolver.Resolution.Noop).reason).contains("NO_EVIDENCE")
    }

    @Test
    fun reducerAliasResolvesSameAsResolver() {
        val resolution = MemoryReducer.reduce(
            MemoryConflictResolver.Input(existing = listOf(fact()), candidate = candidate()),
        )
        assertThat(resolution).isInstanceOf(MemoryConflictResolver.Resolution.UpdateExisting::class.java)
    }
}
