package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryRankerTest {

    private fun fact(
        id: String,
        predicate: String,
        value: String,
        status: MemoryStatus = MemoryStatus.ACTIVE,
        scope: MemoryScope = MemoryScope.GLOBAL,
        updatedAt: Long = 1_000L,
        subjectName: String? = MEMORY_USER_SUBJECT,
        confidence: Double = 0.8,
    ): MemoryFact = MemoryFact(
        id = id,
        memoryType = MemoryType.FACT,
        subjectEntityId = null,
        subjectName = subjectName,
        predicate = predicate,
        value = value,
        scope = scope,
        status = status,
        confidence = confidence,
        basis = MemoryBasis.USER_EXPLICIT,
        observedAt = 1_000L,
        updatedAt = updatedAt,
    )

    @Test
    fun returnsEmptyWhenNoRelevanceSignal() {
        val facts = listOf(fact("f-1", "职业", "工程师"), fact("f-2", "偏好", "美式咖啡"))
        val result = MemoryRanker.rank(facts, MemoryRanker.Query(text = "量子力学"))
        assertThat(result).isEmpty()
    }

    @Test
    fun ranksLiteralMatchFirst() {
        val facts = listOf(
            fact("f-1", "偏好", "美式咖啡", updatedAt = 1_000L),
            fact("f-2", "偏好", "拿铁咖啡", updatedAt = 2_000L),
        )
        val result = MemoryRanker.rank(facts, MemoryRanker.Query(text = "美式咖啡"))
        assertThat(result).hasSize(2)
        assertThat(result.first().fact.id).isEqualTo("f-1")
        assertThat(result.first().matchedTerms).contains("咖啡")
    }

    @Test
    fun excludesNonActiveAndTombstonedMemories() {
        val facts = listOf(
            fact("f-1", "偏好", "美式咖啡", status = MemoryStatus.SUPERSEDED),
            fact("f-2", "偏好", "美式咖啡", status = MemoryStatus.DELETED),
            fact("f-3", "偏好", "美式咖啡"),
        )
        val result = MemoryRanker.rank(
            facts,
            MemoryRanker.Query(text = "美式咖啡", tombstonedSlotKeys = setOf(MemoryDeduplicator.slotKey(facts[2]))),
        )
        assertThat(result).isEmpty()
    }

    @Test
    fun filtersByScope() {
        val facts = listOf(
            fact("f-1", "项目", "Apollo", scope = MemoryScope.PROJECT, subjectName = "Apollo"),
            fact("f-2", "项目", "Atlas", scope = MemoryScope.GLOBAL, subjectName = "Atlas"),
        )
        val result = MemoryRanker.rank(
            facts,
            MemoryRanker.Query(text = "项目 Apollo", scope = MemoryScope.PROJECT),
        )
        assertThat(result.map { it.fact.id }).containsExactly("f-1")
    }

    @Test
    fun injectedSimilarityScoresIrrelevantText() {
        val facts = listOf(fact("f-1", "物理", "量子纠缠"))
        val result = MemoryRanker.rank(
            facts,
            MemoryRanker.Query(text = "天气", similarityScore = { 0.9 }),
        )
        assertThat(result).hasSize(1)
        assertThat(result.first().fact.id).isEqualTo("f-1")
    }

    @Test
    fun intentAndSubjectBoostRanking() {
        val facts = listOf(
            fact("f-1", "偏好", "美式咖啡", confidence = 0.5),
            fact("f-2", "偏好", "美式咖啡", confidence = 0.9),
        )
        val withIntent = MemoryRanker.rank(
            facts,
            MemoryRanker.Query(text = "美式", intent = MemoryType.PREFERENCE),
        )
        assertThat(withIntent.first().fact.id).isEqualTo("f-2")

        val withSubject = MemoryRanker.rank(
            facts,
            MemoryRanker.Query(text = "美式", subjectEntityId = "entity-1"),
        )
        // subjectEntityId 为 null 的事实不加分，但字面匹配仍返回
        assertThat(withSubject).hasSize(2)
    }

    @Test
    fun candidateFactsAreExcludedByDefault() {
        val facts = listOf(fact("f-1", "偏好", "美式咖啡", status = MemoryStatus.CANDIDATE))
        assertThat(MemoryRanker.rank(facts, MemoryRanker.Query(text = "美式咖啡"))).isEmpty()
        assertThat(MemoryRanker.rank(facts, MemoryRanker.Query(text = "美式咖啡"), includeCandidates = true)).isNotEmpty()
    }
}
