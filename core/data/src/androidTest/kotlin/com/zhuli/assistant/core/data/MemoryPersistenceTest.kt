package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.memory.MemoryCandidate
import com.zhuli.assistant.core.memory.MemoryDeletionImpact
import com.zhuli.assistant.core.memory.MemoryEntity
import com.zhuli.assistant.core.memory.MemoryEvidenceRef
import com.zhuli.assistant.core.memory.MemoryEvidenceRole
import com.zhuli.assistant.core.memory.MemoryFact
import com.zhuli.assistant.core.memory.MemoryRelation
import com.zhuli.assistant.core.memory.MemoryRevision
import com.zhuli.assistant.core.memory.MemoryChangeKind
import com.zhuli.assistant.core.memory.MemoryScope
import com.zhuli.assistant.core.memory.MemoryStatus
import com.zhuli.assistant.core.memory.MemoryType
import com.zhuli.assistant.core.memory.SourceTrust
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryPersistenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ZhuliDatabase
    private lateinit var repo: MemoryRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ZhuliDatabase::class.java).allowMainThreadQueries().build()
        repo = MemoryRepository(
            candidateDao = db.memoryCandidateDao(),
            factDao = db.memoryFactDao(),
            evidenceDao = db.memoryEvidenceDao(),
            relationDao = db.memoryRelationDao(),
            entityDao = db.memoryEntityDao(),
            revisionDao = db.memoryRevisionDao(),
            embeddingDao = db.memoryEmbeddingDao(),
            clock = { 1_000L },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun insertsCandidateAndListsIt() = runBlocking {
        val id = repo.insertCandidate(
            MemoryCandidate(
                candidateId = "cand-1",
                action = com.zhuli.assistant.core.memory.MemoryAction.ADD,
                memoryType = MemoryType.PREFERENCE,
                predicate = "prefers",
                value = "dark-mode",
                confidence = 0.9,
                evidenceRefs = listOf(
                    MemoryEvidenceRef("src-1", role = MemoryEvidenceRole.USER_STATEMENT),
                ),
                proposedBy = SourceTrust.USER_EXPLICIT,
                createdAt = 1_000L,
            ),
        )
        assertThat(id).isEqualTo("cand-1")
        val candidates = repo.listCandidates()
        assertThat(candidates).hasSize(1)
        assertThat(candidates.first().action).isEqualTo("ADD")
        assertThat(candidates.first().evidenceRefsJson).contains("src-1")
    }

    @Test
    fun updateCandidateStatusOnlyWhenExpectedStatusMatches() = runBlocking {
        repo.insertCandidate(
            MemoryCandidate(
                candidateId = "cand-2",
                action = com.zhuli.assistant.core.memory.MemoryAction.ADD,
                memoryType = MemoryType.FACT,
                predicate = "likes",
                value = "tea",
                confidence = 0.5,
                createdAt = 1_000L,
            ),
        )
        assertThat(repo.updateCandidateStatus("cand-2", "CANDIDATE", "ACTIVE", 2_000L, null)).isTrue()
        assertThat(repo.updateCandidateStatus("cand-2", "CANDIDATE", "REJECTED", 3_000L, "no value")).isFalse()
        val candidate = repo.listCandidates().first()
        assertThat(candidate.status).isEqualTo("ACTIVE")
    }

    @Test
    fun upsertsFactAndFindsActiveBySlot() = runBlocking {
        repo.upsertFact(
            MemoryFact(
                id = "fact-1",
                memoryType = MemoryType.PREFERENCE,
                predicate = "prefers",
                value = "dark-mode",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.9,
                basis = com.zhuli.assistant.core.memory.MemoryBasis.USER_EXPLICIT,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        val found = repo.findActiveBySlot(subjectEntityId = null, subjectName = null, predicate = "prefers")
        assertThat(found).hasSize(1)
        assertThat(found.first().value).isEqualTo("dark-mode")
    }

    @Test
    fun tombstoneMarksDeletedAndKeepsRevisionChain() = runBlocking {
        repo.upsertFact(
            MemoryFact(
                id = "fact-2",
                memoryType = MemoryType.FACT,
                predicate = "works",
                value = "remote",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.7,
                basis = com.zhuli.assistant.core.memory.MemoryBasis.USER_EXPLICIT,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        assertThat(repo.tombstone("fact-2", "user deleted")).isTrue()
        val fact = repo.getFact("fact-2")!!
        assertThat(fact.status).isEqualTo(MemoryStatus.DELETED)
        assertThat(repo.findActiveBySlot(null, null, "works")).isEmpty()
    }

    @Test
    fun evidenceAndRevisionArePersistedPerFact() = runBlocking {
        repo.upsertFact(
            MemoryFact(
                id = "fact-3",
                memoryType = MemoryType.FACT,
                predicate = "lives",
                value = "shanghai",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.8,
                basis = com.zhuli.assistant.core.memory.MemoryBasis.USER_EXPLICIT,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        repo.addEvidenceAll(
            "fact-3",
            listOf(
                MemoryEvidenceRef("src-a", role = MemoryEvidenceRole.USER_STATEMENT),
                MemoryEvidenceRef("src-b", role = MemoryEvidenceRole.USER_CONFIRMATION),
            ),
        )
        val evidence = repo.evidenceFor("fact-3")
        assertThat(evidence).hasSize(2)
        assertThat(evidence.map { it.sourceId }).containsExactly("src-a", "src-b")

        repo.addRevision(
            MemoryRevision(
                memoryId = "fact-3",
                revisionNo = 1,
                changeKind = MemoryChangeKind.ADD,
                beforeSummary = "(无)",
                afterSummary = "value=shanghai",
                reason = "initial",
                actor = SourceTrust.USER_EXPLICIT,
                createdAt = 1_000L,
            ),
        )
        assertThat(repo.revisionsFor("fact-3")).hasSize(1)
    }

    @Test
    fun deleteFactPhysicallyRequiresTombstoneAndCascadesEvidenceAndRevision() = runBlocking {
        repo.upsertFact(
            MemoryFact(
                id = "fact-4",
                memoryType = MemoryType.FACT,
                predicate = "works",
                value = "office",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.6,
                basis = com.zhuli.assistant.core.memory.MemoryBasis.USER_EXPLICIT,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        repo.addEvidenceAll("fact-4", listOf(MemoryEvidenceRef("src-x", role = MemoryEvidenceRole.USER_STATEMENT)))
        repo.addRevision(
            MemoryRevision(
                memoryId = "fact-4",
                revisionNo = 1,
                changeKind = MemoryChangeKind.ADD,
                beforeSummary = "",
                afterSummary = "",
                reason = "",
                actor = SourceTrust.USER_EXPLICIT,
                createdAt = 1_000L,
            ),
        )
        repo.putEmbedding("fact-4", "space-1", floatArrayOf(0.1f, 0.2f))
        assertThat(repo.deletionImpact("fact-4"))
            .isEqualTo(MemoryDeletionImpact(evidenceCount = 1, revisionCount = 1, embeddingCount = 1))
        // 数据层同样拒绝直接物理删除 ACTIVE 事实，且不改动任何关联行。
        assertThat(repo.deleteFactPhysically("fact-4")).isFalse()
        assertThat(repo.getFact("fact-4")).isNotNull()
        assertThat(repo.evidenceFor("fact-4")).hasSize(1)
        assertThat(repo.revisionsFor("fact-4")).hasSize(1)
        assertThat(repo.getEmbeddingsFor("fact-4")).hasSize(1)
        // 先软删除（墓碑），二次确认后的彻底删除才会清理关联数据。
        assertThat(repo.tombstone("fact-4", "用户确认彻底删除")).isTrue()
        assertThat(repo.deleteFactPhysically("fact-4")).isTrue()
        assertThat(repo.getFact("fact-4")).isNull()
        assertThat(repo.evidenceFor("fact-4")).isEmpty()
        assertThat(repo.revisionsFor("fact-4")).isEmpty()
        // A20：物理删除必须级联清理向量索引，避免残留 Embedding 被检索复活。
        assertThat(repo.getEmbeddingsFor("fact-4")).isEmpty()
        assertThat(repo.deletionImpact("fact-4").totalLinkedRows).isEqualTo(0)
        // 已不存在的 id 幂等返回 false。
        assertThat(repo.deleteFactPhysically("fact-4")).isFalse()
    }

    @Test
    fun memoryMaintenanceRemovesOnlyEmbeddingsOfNonActiveOrMissingFacts() = runBlocking {
        repo.upsertFact(
            MemoryFact(
                id = "maint-active",
                memoryType = MemoryType.FACT,
                predicate = "prefers",
                value = "tea",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.8,
                basis = com.zhuli.assistant.core.memory.MemoryBasis.USER_EXPLICIT,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        repo.upsertFact(
            MemoryFact(
                id = "maint-deleted",
                memoryType = MemoryType.FACT,
                predicate = "prefers",
                value = "old",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.DELETED,
                confidence = 0.8,
                basis = com.zhuli.assistant.core.memory.MemoryBasis.USER_EXPLICIT,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        repo.putEmbedding("maint-active", "space-maint", floatArrayOf(0.1f, 0.2f))
        repo.putEmbedding("maint-deleted", "space-maint", floatArrayOf(0.3f, 0.4f))
        repo.putEmbedding("maint-orphan", "space-maint", floatArrayOf(0.5f, 0.6f))

        assertThat(repo.staleEmbeddingCount()).isEqualTo(2)
        assertThat(repo.purgeStaleEmbeddings()).isEqualTo(2)
        assertThat(repo.getEmbeddingsFor("maint-active")).hasSize(1)
        assertThat(repo.getEmbeddingsFor("maint-deleted")).isEmpty()
        assertThat(repo.getEmbeddingsFor("maint-orphan")).isEmpty()
        assertThat(repo.staleEmbeddingCount()).isEqualTo(0)
        assertThat(repo.purgeStaleEmbeddings()).isEqualTo(0)
        // 维护只清向量，墓碑事实本身保留。
        assertThat(repo.getFact("maint-deleted")).isNotNull()
    }

    @Test
    fun memoryMaintenancePurgesActiveEmbeddingsOutsideChosenSpace() = runBlocking {
        repo.upsertFact(
            MemoryFact(
                id = "space-active",
                memoryType = MemoryType.FACT,
                predicate = "prefers",
                value = "coffee",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.8,
                basis = com.zhuli.assistant.core.memory.MemoryBasis.USER_EXPLICIT,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        repo.putEmbedding("space-active", "keep-space", floatArrayOf(0.1f, 0.2f))
        repo.putEmbedding("space-active", "old-space", floatArrayOf(0.3f, 0.4f))
        repo.putEmbedding("space-active", "other-provider", floatArrayOf(0.5f, 0.6f))

        assertThat(repo.activeVectorCountBySpace()).containsExactly(
            "keep-space", 1,
            "old-space", 1,
            "other-provider", 1,
        )
        assertThat(repo.purgeActiveEmbeddingsOutsideSpace("keep-space")).isEqualTo(2)
        assertThat(repo.getEmbeddingsFor("space-active").map { it.space }).containsExactly("keep-space")
        assertThat(repo.activeVectorCountBySpace()).containsExactly("keep-space", 1)
        // 再次清理无残留且幂等。
        assertThat(repo.purgeActiveEmbeddingsOutsideSpace("keep-space")).isEqualTo(0)
    }

    @Test
    fun entitiesAndRelationsRoundTrip() = runBlocking {
        repo.upsertEntity(
            MemoryEntity(
                id = "ent-1",
                entityType = "PERSON",
                canonicalName = "Alice",
                aliases = listOf("Ally"),
                createdAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        assertThat(repo.getEntity("ent-1")?.canonicalName).isEqualTo("Alice")
        assertThat(repo.findEntities("PERSON")).hasSize(1)

        repo.upsertRelation(
            MemoryRelation(
                id = "rel-1",
                fromEntityId = "ent-1",
                toEntityId = "ent-2",
                relationType = "KNOWS",
                confidence = 0.5,
                inferred = true,
                createdAt = 1_000L,
            ),
        )
        assertThat(repo.relationsFrom("ent-1")).hasSize(1)
        assertThat(repo.relationsFrom("ent-1").first().relationType).isEqualTo("KNOWS")
    }

    @Test
    fun embeddingsAreStoredPerSpaceAndCheckedForDimension() = runBlocking {
        repo.putEmbedding("fact-1", "provider-a|model-x|v1|3", floatArrayOf(0.1f, 0.2f, 0.3f))
        val embeddings = repo.getEmbeddings("provider-a|model-x|v1|3")
        assertThat(embeddings).hasSize(1)
        assertThat(embeddings.first().dimension).isEqualTo(3)
        assertThat(embeddings.first().vector.toList()).containsExactly(0.1f, 0.2f, 0.3f)

        // 不同空间不混合。
        assertThat(repo.getEmbeddings("provider-b|model-y|v1|3")).isEmpty()

        repo.deleteEmbeddings("fact-1")
        assertThat(repo.getEmbeddingsFor("fact-1")).isEmpty()
    }

    @Test
    fun embeddingDimensionMismatchIsRejected() = runBlocking {
        var threw = false
        try {
            MemoryRepository.decodeFloats(byteArrayOf(0, 0, 0), 2)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertThat(threw).isTrue()
    }
}
