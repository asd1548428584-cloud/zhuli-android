package com.zhuli.assistant.memory

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.memory.MemoryBasis
import com.zhuli.assistant.core.memory.MemoryChangeKind
import com.zhuli.assistant.core.memory.MemoryDeduplicator
import com.zhuli.assistant.core.memory.MemoryEvidenceRef
import com.zhuli.assistant.core.memory.MemoryEvidenceRole
import com.zhuli.assistant.core.memory.MemoryFact
import com.zhuli.assistant.core.memory.MemoryRanker
import com.zhuli.assistant.core.memory.MemoryScope
import com.zhuli.assistant.core.memory.MemoryStatus
import com.zhuli.assistant.core.memory.MemoryType
import org.junit.Test

class MemoryTombstoneAndRetrievalRulesTest {

    private fun fact(
        id: String,
        predicate: String,
        value: String,
        status: MemoryStatus = MemoryStatus.ACTIVE,
    ) = MemoryFact(
        id = id,
        memoryType = MemoryType.FACT,
        subjectEntityId = null,
        subjectName = "用户",
        predicate = predicate,
        qualifier = null,
        value = value,
        scope = MemoryScope.GLOBAL,
        scopeRef = null,
        status = status,
        confidence = 0.9,
        basis = MemoryBasis.USER_EXPLICIT,
        observedAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_000_000L,
    )

    @Test
    fun tombstoneSlotKeysOnlyFromDeletedOrRejectedFacts() {
        val facts = listOf(
            fact("f1", "常去的咖啡店", "巷角咖啡"),
            fact("f2", "口味", "微辣", MemoryStatus.DELETED),
            fact("f3", "通勤方式", "地铁", MemoryStatus.REJECTED),
            fact("f4", "项目", "zhuli", MemoryStatus.SUPERSEDED),
        )
        val keys = MemoryTombstoneRule.tombstonedSlotKeys(facts)
        assertThat(keys).hasSize(2)
        assertThat(keys).doesNotContain(
            MemoryDeduplicator.slotKey("用户", "常去的咖啡店", null, MemoryScope.GLOBAL, null),
        )
    }

    @Test
    fun tombstonesCarryDeleteOrRejectKind() {
        val tombstones = MemoryTombstoneRule.tombstonesFrom(
            listOf(fact("f2", "口味", "微辣", MemoryStatus.DELETED)),
        )
        assertThat(tombstones).hasSize(1)
        assertThat(tombstones.first().kind).isEqualTo(MemoryChangeKind.DELETE)
    }

    @Test
    fun rankerReturnsEmptyForBlankQueryWithoutSignals() {
        val ranked = MemoryRanker.rank(
            facts = listOf(fact("f1", "咖啡", "巷角咖啡")),
            query = MemoryRanker.Query(text = "   "),
        )
        assertThat(ranked).isEmpty()
    }

    @Test
    fun rankerMatchesKeywordAndOrdersByScore() {
        val ranked = MemoryRanker.rank(
            facts = listOf(
                fact("f1", "咖啡店", "巷角咖啡"),
                fact("f2", "通勤", "地铁"),
            ),
            query = MemoryRanker.Query(text = "咖啡"),
        )
        assertThat(ranked).hasSize(1)
        assertThat(ranked.first().fact.id).isEqualTo("f1")
        assertThat(ranked.first().matchedTerms).contains("咖啡")
    }

    @Test
    fun rankerFiltersTombstonedSlots() {
        val facts = listOf(
            fact("f1", "口味", "微辣"),
            fact("f2", "口味", "重辣", MemoryStatus.DELETED),
        )
        val tombstoned = MemoryTombstoneRule.tombstonedSlotKeys(facts)
        val ranked = MemoryRanker.rank(
            facts = facts,
            query = MemoryRanker.Query(text = "口味", tombstonedSlotKeys = tombstoned),
        )
        // 同一槽位已被墓碑化时，即使存在同槽位的 ACTIVE 行也不得再召回（保守隐藏）。
        assertThat(ranked.map { it.fact.id }).isEmpty()
    }

    @Test
    fun retrievalEvidenceExcerptsTruncateAndDropBlanks() {
        val excerpts = MemoryRetrievalRules.evidenceExcerpts(
            listOf(
                MemoryEvidenceRef("src-1", null, MemoryEvidenceRole.USER_STATEMENT, "短摘录"),
                MemoryEvidenceRef("src-2", null, MemoryEvidenceRole.EXTERNAL_SOURCE, null),
                MemoryEvidenceRef("src-3", null, MemoryEvidenceRole.RULE_EXTRACTION, "x".repeat(200)),
            ),
        )
        assertThat(excerpts).hasSize(2)
        assertThat(excerpts.first()).isEqualTo("短摘录")
        assertThat(excerpts.last().length).isAtMost(MemoryPromptBuilder.EXCERPT_MAX_CHARS + 1)
        assertThat(excerpts.last()).endsWith("…")
    }

    @Test
    fun friendlyCodesMapToChineseMessages() {
        assertThat(MemoryMessages.extractionCode("PROVIDER_NOT_CONFIGURED")).contains("设置")
        assertThat(MemoryMessages.extractionCode("INVALID_MODEL_OUTPUT")).contains("JSON")
        assertThat(MemoryMessages.indexCode("EMBEDDING_FAILED")).contains("保留")
        assertThat(MemoryMessages.extractionCode("OK")).isEqualTo("抽取完成")
    }
}
