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
}