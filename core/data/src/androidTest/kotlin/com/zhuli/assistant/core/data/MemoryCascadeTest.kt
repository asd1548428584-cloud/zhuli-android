package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.memory.MemoryBasis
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

        val tombstoned = repo.tombstoneFactsWithGoneEvidence(setOf("s2"))

        assertThat(tombstoned).isEqualTo(1)
        assertThat(repo.getFact("fact-external")!!.status).isEqualTo(MemoryStatus.DELETED)
        assertThat(repo.getFact("fact-user")!!.status).isEqualTo(MemoryStatus.ACTIVE)
    }

    @Test
    fun returnsZeroWhenGoneSourceIdsEmpty() = runBlocking {
        assertThat(repo.tombstoneFactsWithGoneEvidence(emptySet())).isEqualTo(0)
    }
}