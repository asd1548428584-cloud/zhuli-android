package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryEvidenceCascadePolicyTest {

    @Test
    fun evidencePresent_keepsForAnyBasis() {
        MemoryBasis.entries.forEach { basis ->
            assertThat(MemoryEvidenceCascadePolicy.decide(basis, allEvidenceSourcesGone = false))
                .isEqualTo(EvidenceCascadeAction.KEEP)
        }
    }

    @Test
    fun evidenceGone_userOwnedBases_keep() {
        assertThat(
            MemoryEvidenceCascadePolicy.decide(MemoryBasis.USER_EXPLICIT, allEvidenceSourcesGone = true),
        ).isEqualTo(EvidenceCascadeAction.KEEP)
        assertThat(
            MemoryEvidenceCascadePolicy.decide(MemoryBasis.USER_CONFIRMED, allEvidenceSourcesGone = true),
        ).isEqualTo(EvidenceCascadeAction.KEEP)
        assertThat(
            MemoryEvidenceCascadePolicy.decide(MemoryBasis.USER_CORRECTION, allEvidenceSourcesGone = true),
        ).isEqualTo(EvidenceCascadeAction.KEEP)
    }

    @Test
    fun evidenceGone_nonUserOwnedBases_tombstone() {
        assertThat(
            MemoryEvidenceCascadePolicy.decide(MemoryBasis.EXTERNAL_SOURCE, allEvidenceSourcesGone = true),
        ).isEqualTo(EvidenceCascadeAction.TOMBSTONE)
        assertThat(
            MemoryEvidenceCascadePolicy.decide(MemoryBasis.MODEL_INFERENCE, allEvidenceSourcesGone = true),
        ).isEqualTo(EvidenceCascadeAction.TOMBSTONE)
        assertThat(
            MemoryEvidenceCascadePolicy.decide(MemoryBasis.RULE_EXTRACTION, allEvidenceSourcesGone = true),
        ).isEqualTo(EvidenceCascadeAction.TOMBSTONE)
    }

    @Test
    fun rationale_isNonEmptyChinese() {
        EvidenceCascadeAction.entries.forEach { action ->
            val text = MemoryEvidenceCascadePolicy.rationale(action)
            assertThat(text).isNotEmpty()
            assertThat(text.any { it in '\u4e00'..'\u9fff' }).isTrue()
        }
    }

    @Test
    fun selectFactsToTombstone_goneEvidence_externalTombstonedUserKept() {
        val facts = listOf(
            FactEvidence("factA", MemoryBasis.EXTERNAL_SOURCE, setOf("s1")),
            FactEvidence("factB", MemoryBasis.USER_EXPLICIT, setOf("s1")),
        )
        val result = MemoryEvidenceCascadePolicy.selectFactsToTombstone(facts, goneSourceIds = setOf("s1"))
        assertThat(result).containsExactly("factA").inOrder()
    }

    @Test
    fun selectFactsToTombstone_sourceNotGone_notSelected() {
        val facts = listOf(
            FactEvidence("factC", MemoryBasis.EXTERNAL_SOURCE, setOf("s2")),
        )
        val result = MemoryEvidenceCascadePolicy.selectFactsToTombstone(facts, goneSourceIds = setOf("s1"))
        assertThat(result).isEmpty()
    }

    @Test
    fun selectFactsToTombstone_emptyEvidence_notSelected() {
        val facts = listOf(
            FactEvidence("factD", MemoryBasis.EXTERNAL_SOURCE, emptySet()),
        )
        val result = MemoryEvidenceCascadePolicy.selectFactsToTombstone(facts, goneSourceIds = setOf("s1"))
        assertThat(result).isEmpty()
    }
}