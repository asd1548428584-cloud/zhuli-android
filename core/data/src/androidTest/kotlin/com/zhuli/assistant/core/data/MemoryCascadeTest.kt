package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.memory.MemoryAction
import com.zhuli.assistant.core.memory.MemoryBasis
import com.zhuli.assistant.core.memory.MemoryCandidate
import com.zhuli.assistant.core.memory.MemoryEvidenceRef
import com.zhuli.assistant.core.memory.MemoryEvidenceRole
import com.zhuli.assistant.core.memory.MemoryFact
import com.zhuli.assistant.core.memory.MemoryScope
import com.zhuli.assistant.core.memory.MemoryStatus
import com.zhuli.assistant.core.memory.MemoryType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryCascadeTest {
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
    fun tombstonesExternalFactButKeepsUserFactWhenAllEvidenceGone() = runBlocking {
        // 外部来源依据的事实，证据仅来自已失效的 s2。
        repo.upsertFact(
            MemoryFact(
                id = "fact-external",
                memoryType = MemoryType.FACT,
                predicate = "works",
                value = "remote",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.7,
                basis = MemoryBasis.EXTERNAL_SOURCE,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        repo.addEvidence("fact-external", MemoryEvidenceRef("s2", role = MemoryEvidenceRole.USER_STATEMENT))
        repo.putEmbedding("fact-external", "space-a", floatArrayOf(0.1f, 0.2f))

        // 用户本人依据的事实，证据同样仅来自已失效的 s2，应保留。
        repo.upsertFact(
            MemoryFact(
                id = "fact-user",
                memoryType = MemoryType.PREFERENCE,
                predicate = "prefers",
                value = "dark-mode",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.9,
                basis = MemoryBasis.USER_EXPLICIT,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        repo.addEvidence("fact-user", MemoryEvidenceRef("s2", role = MemoryEvidenceRole.USER_STATEMENT))
        repo.putEmbedding("fact-user", "space-a", floatArrayOf(0.3f, 0.4f))

        val tombstoned = repo.tombstoneFactsWithGoneEvidence(setOf("s2"))

        assertThat(tombstoned).isEqualTo(1)
        assertThat(repo.getFact("fact-external")!!.status).isEqualTo(MemoryStatus.DELETED)
        assertThat(repo.getFact("fact-user")!!.status).isEqualTo(MemoryStatus.ACTIVE)
        // 墓碑事实的 Embedding 必须同步删除，不能留下可检索向量；用户事实的 Embedding 保留。
        assertThat(repo.getEmbeddingsFor("fact-external")).isEmpty()
        assertThat(repo.getEmbeddingsFor("fact-user")).hasSize(1)
    }

    @Test
    fun returnsZeroWhenGoneSourceIdsEmpty() = runBlocking {
        assertThat(repo.tombstoneFactsWithGoneEvidence(emptySet())).isEqualTo(0)
    }

    @Test
    fun tombstoneCascadeIsIdempotent() = runBlocking {
        repo.upsertFact(
            MemoryFact(
                id = "fact-external",
                memoryType = MemoryType.FACT,
                predicate = "works",
                value = "remote",
                scope = MemoryScope.GLOBAL,
                status = MemoryStatus.ACTIVE,
                confidence = 0.7,
                basis = MemoryBasis.EXTERNAL_SOURCE,
                observedAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        repo.addEvidence("fact-external", MemoryEvidenceRef("s2", role = MemoryEvidenceRole.USER_STATEMENT))
        repo.putEmbedding("fact-external", "space-a", floatArrayOf(0.1f, 0.2f))

        assertThat(repo.tombstoneFactsWithGoneEvidence(setOf("s2"))).isEqualTo(1)
        // 重复调用：事实已是 DELETED，不再墓碑，也不重复删向量。
        assertThat(repo.tombstoneFactsWithGoneEvidence(setOf("s2"))).isEqualTo(0)
        assertThat(repo.getFact("fact-external")!!.status).isEqualTo(MemoryStatus.DELETED)
        assertThat(repo.getEmbeddingsFor("fact-external")).isEmpty()
    }

    @Test
    fun rejectsCandidatesFromGoneSourceWithoutTouchingOtherSources() = runBlocking {
        val goneCandidateId = repo.insertCandidate(
            MemoryCandidate(
                candidateId = "cand-gone",
                action = MemoryAction.ADD,
                memoryType = MemoryType.FACT,
                predicate = "works",
                value = "remote",
                confidence = 0.7,
                rawSourceId = "s2",
                createdAt = 1_000L,
            ),
        )
        val otherCandidateId = repo.insertCandidate(
            MemoryCandidate(
                candidateId = "cand-other",
                action = MemoryAction.ADD,
                memoryType = MemoryType.FACT,
                predicate = "lives",
                value = "here",
                confidence = 0.7,
                rawSourceId = "s3",
                createdAt = 1_000L,
            ),
        )
        assertThat(goneCandidateId).isNotNull()
        assertThat(otherCandidateId).isNotNull()

        val rejected = repo.rejectCandidatesFromSource("s2")
        assertThat(rejected).isEqualTo(1)

        val goneRow = db.memoryCandidateDao().get(goneCandidateId!!)!!
        assertThat(goneRow.status).isEqualTo("REJECTED")
        assertThat(goneRow.rejectReason).isEqualTo("SOURCE_GONE")
        assertThat(goneRow.decidedAt).isNotNull()

        // 其他来源的候选不受影响。
        val otherRow = db.memoryCandidateDao().get(otherCandidateId!!)!!
        assertThat(otherRow.status).isEqualTo("CANDIDATE")

        // 幂等：已 REJECTED 的候选不再被覆盖，重复调用返回 0，且不波及其他来源。
        assertThat(repo.rejectCandidatesFromSource("s2")).isEqualTo(0)
        assertThat(db.memoryCandidateDao().get(goneCandidateId)!!.status).isEqualTo("REJECTED")
        assertThat(db.memoryCandidateDao().get(otherCandidateId)!!.status).isEqualTo("CANDIDATE")
    }
}