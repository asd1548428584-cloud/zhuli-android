package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryDeletionPolicyTest {
    @Test
    fun onlyTombstonedFactsCanBePhysicallyDeleted() {
        assertThat(MemoryDeletionPolicy.canPurge(MemoryStatus.DELETED)).isTrue()
        assertThat(MemoryDeletionPolicy.canPurge(MemoryStatus.ACTIVE)).isFalse()
        assertThat(MemoryDeletionPolicy.canPurge(MemoryStatus.CANDIDATE)).isFalse()
        assertThat(MemoryDeletionPolicy.canPurge(MemoryStatus.SUPERSEDED)).isFalse()
        assertThat(MemoryDeletionPolicy.canPurge(MemoryStatus.REJECTED)).isFalse()
        assertThat(MemoryDeletionPolicy.canPurge(MemoryStatus.EXPIRED)).isFalse()
    }

    @Test
    fun impactCountsLinkedEvidenceRevisionsAndEmbeddings() {
        val impact = MemoryDeletionImpact(evidenceCount = 2, revisionCount = 3, embeddingCount = 1)
        assertThat(impact.totalLinkedRows).isEqualTo(6)
        assertThat(MemoryDeletionImpact.EMPTY.totalLinkedRows).isEqualTo(0)
    }

    @Test
    fun batchSoftDeleteOnlyAcceptsActiveFacts() {
        assertThat(MemoryDeletionPolicy.canSoftDelete(MemoryStatus.ACTIVE)).isTrue()
        assertThat(MemoryDeletionPolicy.canSoftDelete(MemoryStatus.DELETED)).isFalse()
        assertThat(MemoryDeletionPolicy.canSoftDelete(MemoryStatus.CANDIDATE)).isFalse()
        assertThat(MemoryDeletionPolicy.canSoftDelete(MemoryStatus.SUPERSEDED)).isFalse()
        assertThat(MemoryDeletionPolicy.canSoftDelete(MemoryStatus.REJECTED)).isFalse()
        assertThat(MemoryDeletionPolicy.canSoftDelete(MemoryStatus.EXPIRED)).isFalse()
    }

    @Test
    fun impactAggregatesForBatchPurge() {
        val total = MemoryDeletionImpact(1, 2, 3) + MemoryDeletionImpact(4, 0, 2)
        assertThat(total).isEqualTo(MemoryDeletionImpact(5, 2, 5))
        assertThat(total.totalLinkedRows).isEqualTo(12)
    }
}
