package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.EvolutionProposalRepository
import com.zhuli.assistant.core.data.repository.EvolutionProposalRecord
import com.zhuli.assistant.core.data.repository.ExperienceKind
import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.core.data.repository.LearnedExperienceRepository
import com.zhuli.assistant.core.data.repository.LearnedExperienceRecord
import com.zhuli.assistant.core.data.repository.ProposalStatus
import com.zhuli.assistant.core.data.repository.SkillRepository
import com.zhuli.assistant.core.data.repository.SkillRevisionRecord
import com.zhuli.assistant.core.data.repository.WorkflowRecord
import com.zhuli.assistant.core.data.repository.WorkflowRevisionRecord
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SkillPersistenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ZhuliDatabase
    private lateinit var skills: SkillRepository
    private lateinit var proposals: EvolutionProposalRepository
    private lateinit var experiences: LearnedExperienceRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ZhuliDatabase::class.java).allowMainThreadQueries().build()
        skills = SkillRepository(
            db.skillDao(),
            db.skillRevisionDao(),
            db.workflowDao(),
            db.workflowRevisionDao(),
            clock = { 1_000L },
        )
        proposals = EvolutionProposalRepository(db.evolutionProposalDao(), clock = { 1_000L })
        experiences = LearnedExperienceRepository(db.learnedExperienceDao(), clock = { 1_000L })
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun skillAndRevisionRoundTrip() = runBlocking {
        skills.saveSkill(
            com.zhuli.assistant.core.data.repository.SkillRecord(
                id = "skill-1",
                name = "daily-brief",
                description = "生成每日简报",
                currentVersion = "1.0.0",
                scope = "GLOBAL",
                state = "DRAFT",
                enabled = false,
                riskLevel = "R1",
                source = "user",
                createdAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        assertThat(skills.getSkill("skill-1")?.name).isEqualTo("daily-brief")
        assertThat(skills.listSkills()).hasSize(1)

        skills.saveSkillRevision(
            SkillRevisionRecord(
                id = 1L,
                skillId = "skill-1",
                version = "1.0.0",
                dslJson = "{\"steps\":[]}",
                state = "DRAFT",
                createdBy = "user",
                createdAt = 1_000L,
            ),
        )
        assertThat(skills.listSkillRevisions("skill-1")).hasSize(1)
        assertThat(skills.getSkillRevision("skill-1", "1.0.0")?.dslJson).isEqualTo("{\"steps\":[]}")
    }

    @Test
    fun duplicateSkillVersionIsRejected() = runBlocking {
        skills.saveSkillRevision(
            SkillRevisionRecord(
                id = 1L,
                skillId = "skill-2",
                version = "1.0.0",
                dslJson = "{}",
                state = "DRAFT",
                createdAt = 1_000L,
            ),
        )
        val before = skills.listSkillRevisions("skill-2").size
        skills.saveSkillRevision(
            SkillRevisionRecord(
                id = 2L,
                skillId = "skill-2",
                version = "1.0.0",
                dslJson = "{}",
                state = "DRAFT",
                createdAt = 2_000L,
            ),
        )
        assertThat(skills.listSkillRevisions("skill-2").size).isEqualTo(before)
    }

    @Test
    fun workflowAndRevisionRoundTrip() = runBlocking {
        skills.saveWorkflow(
            WorkflowRecord(
                id = "wf-1",
                name = "schedule-flow",
                description = "排程流程",
                currentVersion = "1.0.0",
                scope = "GLOBAL",
                state = "DRAFT",
                enabled = false,
                riskLevel = "R2",
                source = "user",
                createdAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        assertThat(skills.getWorkflow("wf-1")?.name).isEqualTo("schedule-flow")

        skills.saveWorkflowRevision(
            WorkflowRevisionRecord(
                id = 1L,
                workflowId = "wf-1",
                version = "1.0.0",
                dslJson = "{\"steps\":[]}",
                state = "DRAFT",
                createdAt = 1_000L,
            ),
        )
        assertThat(skills.listWorkflowRevisions("wf-1")).hasSize(1)
    }

    @Test
    fun evolutionProposalLifecycle() = runBlocking {
        proposals.create(
            EvolutionProposalRecord(
                id = "prop-1",
                title = "新增日历能力",
                goal = "扩展 E4",
                status = ProposalStatus.DRAFT,
                createdAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        assertThat(proposals.get("prop-1")?.status).isEqualTo(ProposalStatus.DRAFT)
        assertThat(proposals.list()).hasSize(1)

        proposals.update(
            EvolutionProposalRecord(
                id = "prop-1",
                title = "新增日历能力",
                goal = "扩展 E4",
                status = ProposalStatus.APPROVED,
                createdAt = 1_000L,
                updatedAt = 2_000L,
                approvedAt = 2_000L,
                decidedBy = "user",
            ),
        )
        assertThat(proposals.get("prop-1")?.status).isEqualTo(ProposalStatus.APPROVED)
    }

    @Test
    fun learnedExperienceCountsTrackUseSuccessFailure() = runBlocking {
        experiences.save(
            LearnedExperienceRecord(
                id = "exp-1",
                kind = ExperienceKind.EXPERIENCE,
                title = "先查日历",
                content = "创建提醒前先查冲突",
                scope = "GLOBAL",
                confidence = 0.8,
                status = ExperienceStatus.ACTIVE,
                useCount = 0,
                successCount = 0,
                failureCount = 0,
                pinned = false,
                createdAt = 1_000L,
                updatedAt = 1_000L,
                version = 1,
            ),
        )
        experiences.recordUse("exp-1")
        experiences.recordSuccess("exp-1")
        experiences.recordFailure("exp-1")
        val record = experiences.get("exp-1")!!
        assertThat(record.useCount).isEqualTo(1)
        assertThat(record.successCount).isEqualTo(1)
        assertThat(record.failureCount).isEqualTo(1)
        assertThat(record.lastUsedAt).isEqualTo(1_000L)
    }
}
