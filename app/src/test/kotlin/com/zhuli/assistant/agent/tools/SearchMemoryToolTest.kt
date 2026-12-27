package com.zhuli.assistant.agent.tools

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.MemoryCandidateDao
import com.zhuli.assistant.core.data.db.MemoryCandidateEntity
import com.zhuli.assistant.core.data.db.MemoryEmbeddingDao
import com.zhuli.assistant.core.data.db.MemoryEmbeddingEntity
import com.zhuli.assistant.core.data.db.MemoryEntityDao
import com.zhuli.assistant.core.data.db.MemoryEntityEntity
import com.zhuli.assistant.core.data.db.MemoryEvidenceDao
import com.zhuli.assistant.core.data.db.MemoryEvidenceEntity
import com.zhuli.assistant.core.data.db.MemoryFactDao
import com.zhuli.assistant.core.data.db.MemoryFactEntity
import com.zhuli.assistant.core.data.db.MemoryRelationDao
import com.zhuli.assistant.core.data.db.MemoryRelationEntity
import com.zhuli.assistant.core.data.db.MemoryRevisionDao
import com.zhuli.assistant.core.data.db.MemoryRevisionEntity
import com.zhuli.assistant.core.data.repository.MemoryRepository
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * SearchMemoryTool 纯 JVM 测试：用假 DAO 桥接真实 MemoryRepository + MemoryRanker，
 * 验证只读检索、摘要截断与空结果（不编造）。
 */
class SearchMemoryToolTest {
    private fun fact(
        id: String,
        predicate: String,
        value: String,
        subjectName: String? = "小李",
    ) = MemoryFactEntity(
        id = id, memoryType = "FACT", subjectEntityId = null, subjectName = subjectName,
        predicate = predicate, qualifier = null, value = value,
        scope = "GLOBAL", scopeRef = null, status = "ACTIVE", confidence = 0.9, basis = "RULE_EXTRACTION",
        validFrom = null, validUntil = null, observedAt = 1_000L, updatedAt = 2_000L, revision = 1,
        sourceId = null, tombstoneAt = null, tombstoneReason = null,
    )

    private val defaultFacts = listOf(
        fact("f1", "喜欢", "每周五下午复盘项目进度并记录行动项"),
        fact("f2", "过敏", "花生"),
    )

    private fun repository(facts: List<MemoryFactEntity> = defaultFacts) = MemoryRepository(
        candidateDao = NoopCandidateDao,
        factDao = CountingFactDao(facts),
        evidenceDao = NoopEvidenceDao,
        relationDao = NoopRelationDao,
        entityDao = NoopEntityDao,
        revisionDao = NoopRevisionDao,
        embeddingDao = NoopEmbeddingDao,
    )

    private val tool = SearchMemoryTool(repository())

    @Test
    fun relevantQueryReturnsRankedFacts() = runBlocking {
        val result = tool.execute(mapOf("query" to "周五复盘"))
        assertThat(result.ok).isTrue()
        assertThat(result.summary).contains("复盘")
        assertThat(result.summary).contains("小李")
    }

    @Test
    fun unrelatedQueryReturnsEmptyWithoutFabricating() = runBlocking {
        val result = tool.execute(mapOf("query" to "完全不相关的词"))
        assertThat(result.ok).isTrue()
        assertThat(result.summary).contains("没有找到")
    }

    @Test
    fun blankQueryIsRejected() = runBlocking {
        val result = tool.execute(emptyMap())
        assertThat(result.ok).isFalse()
        assertThat(result.code).isEqualTo("MISSING_QUERY")
    }

    @Test
    fun longValuesAreTruncated() = runBlocking {
        val longValue = "很长的备注内容".repeat(50)
        val result = SearchMemoryTool(repository(facts = listOf(fact("f3", "备注", longValue))))
            .execute(mapOf("query" to "很长的备注内容"))
        assertThat(result.ok).isTrue()
        assertThat(result.summary).doesNotContain(longValue)
        assertThat(result.summary).contains("…")
    }

    @Test
    fun atMostFiveItemsAreReturned() = runBlocking {
        val many = (1..8).map { fact("f$it", "爱好", "爱好$it") }
        val result = SearchMemoryTool(repository(facts = many)).execute(mapOf("query" to "爱好"))
        assertThat(result.ok).isTrue()
        assertThat(result.summary).contains("显示前 5 条")
    }
}

private object NoopCandidateDao : MemoryCandidateDao {
    override suspend fun insert(entity: MemoryCandidateEntity) = 1L
    override suspend fun upsert(entity: MemoryCandidateEntity) {}
    override suspend fun get(id: String) = null
    override suspend fun listByStatus(status: String, limit: Int) = emptyList<Nothing>()
    override suspend fun list(limit: Int) = emptyList<Nothing>()
    override suspend fun countByStatus(status: String) = 0
    override suspend fun updateStatus(
        id: String, expectedStatus: String, status: String, updatedAt: Long,
        decidedAt: Long?, rejectReason: String?,
    ) = 0
    override suspend fun rejectCandidatesFromSource(rawSourceId: String, now: Long, decidedAt: Long) = 0
}

private class CountingFactDao(private val facts: List<MemoryFactEntity>) : MemoryFactDao {
    override suspend fun upsert(entity: MemoryFactEntity) {}
    override suspend fun get(id: String) = null
    override suspend fun listByStatus(status: String, limit: Int) = facts
    override suspend fun list(limit: Int) = emptyList<Nothing>()
    override suspend fun findActiveBySlot(
        subjectEntityId: String?, subjectName: String?, predicate: String,
        qualifier: String?, scope: String?, scopeRef: String?,
    ) = emptyList<Nothing>()
    override suspend fun tombstone(id: String, tombstoneAt: Long, reason: String, now: Long) = 0
    override suspend fun countByStatus(status: String) = 0
    override suspend fun delete(id: String) = 0
}

private object NoopEvidenceDao : MemoryEvidenceDao {
    override suspend fun upsert(entity: MemoryEvidenceEntity) = 1L
    override suspend fun forMemory(memoryId: String) = emptyList<Nothing>()
    override suspend fun countFor(memoryId: String) = 0
    override suspend fun deleteForMemory(memoryId: String) = 0
}

private object NoopRelationDao : MemoryRelationDao {
    override suspend fun upsert(entity: MemoryRelationEntity) {}
    override suspend fun outgoing(entityId: String) = emptyList<Nothing>()
    override suspend fun incoming(entityId: String) = emptyList<Nothing>()
    override suspend fun list(status: String, limit: Int) = emptyList<Nothing>()
}

private object NoopEntityDao : MemoryEntityDao {
    override suspend fun upsert(entity: MemoryEntityEntity) {}
    override suspend fun get(id: String) = null
    override suspend fun all() = emptyList<Nothing>()
    override suspend fun byType(type: String) = emptyList<Nothing>()
}

private object NoopRevisionDao : MemoryRevisionDao {
    override suspend fun insert(entity: MemoryRevisionEntity) = 1L
    override suspend fun forMemory(memoryId: String) = emptyList<Nothing>()
    override suspend fun latestRevisionNo(memoryId: String) = null
    override suspend fun deleteForMemory(memoryId: String) = 0
}

private object NoopEmbeddingDao : MemoryEmbeddingDao {
    override suspend fun put(entity: MemoryEmbeddingEntity) = 1L
    override suspend fun bySpace(space: String) = emptyList<Nothing>()
    override suspend fun forMemory(memoryId: String) = emptyList<Nothing>()
    override suspend fun deleteForMemory(memoryId: String) = 0
    override suspend fun deleteBySpace(space: String) = 0
    override suspend fun distinctSpaces() = emptyList<String>()
    override suspend fun countEmbeddingsForNonActiveFacts() = 0
    override suspend fun deleteEmbeddingsForNonActiveFacts() = 0
    override suspend fun activeEmbeddingSpaces() = emptyList<String>()
    override suspend fun deleteActiveEmbeddingsOutsideSpace(keepSpace: String) = 0
}
