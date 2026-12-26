package com.zhuli.assistant.learning

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.core.agent.TaskStatus
import com.zhuli.assistant.core.data.db.AgentStepEntity
import com.zhuli.assistant.core.data.db.AgentTaskEntity
import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.core.data.repository.LearnedExperienceRepository
import com.zhuli.assistant.di.AppContainer
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P5：真实加密库上的任务历史 → 候选 → 批准 → 匹配 → 效果统计 → 编辑/回滚/停用/删除闭环。
 */
@RunWith(AndroidJUnit4::class)
class ExperienceFlowInstrumentedTest {
    @Test
    fun completedTaskHistoryFormsCandidateAndLifecycleUpdatesMatch() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ZhuliApplication>()
        val handle = when (val outcome = app.container.current() ?: app.container.bootstrap()) {
            is AppContainer.BootOutcome.Ready -> outcome.handle
            is AppContainer.BootOutcome.Blocked -> {
                fail("bootstrap blocked: ${outcome.code}")
                throw AssertionError("unreachable")
            }
        }
        val nonce = UUID.randomUUID().toString().replace("-", "").take(8)
        val goal = "经验测试$nonce 下午3点提醒我复盘"
        val tools = listOf("list_calendar", "create_reminder")
        val now = System.currentTimeMillis()
        repeat(3) { index ->
            val taskId = "exp-task-$nonce-$index"
            handle.database.agentTaskDao().upsert(
                AgentTaskEntity(
                    id = taskId,
                    goal = goal,
                    status = TaskStatus.COMPLETED.name,
                    providerId = null,
                    modelId = null,
                    planVersion = 1,
                    modelCallCount = 1,
                    toolCallCount = tools.size,
                    maxModelCalls = null,
                    maxToolCalls = null,
                    lastErrorCode = null,
                    parentTaskId = null,
                    createdAt = now + index,
                    updatedAt = now + index,
                    finishedAt = now + index,
                ),
            )
            tools.forEachIndexed { stepIndex, toolId ->
                handle.database.agentStepDao().upsert(
                    AgentStepEntity(
                        id = "$taskId-step-$stepIndex",
                        taskId = taskId,
                        stepId = "s${stepIndex + 1}",
                        stepIndex = stepIndex,
                        toolId = toolId,
                        status = "SUCCEEDED",
                        title = null,
                        inputSummary = null,
                        outputSummary = null,
                        errorCode = null,
                        startedAt = now,
                        finishedAt = now + index,
                        createdAt = now + index,
                    ),
                )
            }
        }
        val repo = LearnedExperienceRepository(handle.database.learnedExperienceDao())
        val expectedId = ExperienceCandidateProducer.stableId(
            ExperienceCandidateProducer.normalizeIntent(goal),
            tools,
        )
        try {
            val service = ExperienceCandidateService(
                taskDao = handle.database.agentTaskDao(),
                stepDao = handle.database.agentStepDao(),
                experienceRepository = repo,
            )
            val result = service.generateFromTaskHistory()
            assertTrue("expected at least one matched pattern: $result", result.matched >= 1)
            val candidate = repo.get(expectedId)
            assertNotNull("candidate not persisted", candidate)
            assertEquals(ExperienceStatus.CANDIDATE, candidate!!.status)
            assertEquals(3, ExperienceEvidenceCodec.decode(candidate.sourceEvidenceJson)?.occurrences)
            assertTrue(ExperienceAliasCodec.decode(candidate.aliasesJson).contains(goal))
            assertTrue(candidate.content.contains("逐次审批"))
            assertTrue(candidate.content.contains("list_calendar → create_reminder"))
            // 再次生成不会把候选覆盖成新行，也不会重复创建（稳定 ID）。
            service.generateFromTaskHistory()
            assertEquals(ExperienceStatus.CANDIDATE, repo.get(expectedId)?.status)

            // 候选未批准前不可用于 Chat。
            val activeBefore = repo.list(ExperienceStatus.ACTIVE, 100)
            assertTrue(ExperienceMatcher.match("经验测试$nonce 下午4点提醒我复盘", activeBefore).none { it.id == expectedId })

            // 批准后匹配（数字归一化：下午4点 vs 下午3点）。
            val approved = ExperienceLifecycle.approve(candidate, now + 10)
            repo.save(approved)
            val matches = ExperienceMatcher.match(
                "经验测试$nonce 下午4点提醒我复盘",
                repo.list(ExperienceStatus.ACTIVE, 100),
            )
            val match = matches.firstOrNull { it.id == expectedId }
            assertNotNull("approved experience should match", match)
            assertTrue(match!!.requiresPerStepApproval)
            assertTrue(match.score >= ExperienceMatcher.MIN_SCORE)

            // 效果统计：命中记一次使用；成功/失败分别计入，取消不在本测试范围。
            repo.recordUse(expectedId)
            repo.recordSuccess(expectedId)
            val used = repo.get(expectedId)!!
            assertEquals(1, used.useCount)
            assertEquals(1, used.successCount)
            assertEquals(0, used.failureCount)
            assertNotNull(used.lastUsedAt)

            // 编辑生成 v2 并归档 v1；新内容在旧内容仍保留，可回滚。
            val (archivedV1, editedV2) = ExperienceLifecycle.edit(
                used,
                "exp-edit-$nonce",
                "经验测试$nonce 编辑后标题",
                "编辑后内容：$goal；写操作每次审批。",
                now + 20,
            )
            repo.save(archivedV1)
            repo.save(editedV2)
            assertEquals(ExperienceStatus.ARCHIVED, repo.get(expectedId)?.status)
            assertEquals(2, repo.get("exp-edit-$nonce")?.version)
            assertEquals(expectedId, repo.get("exp-edit-$nonce")?.previousVersionId)
            // 新标题与用户输入相近（含同一 nonce）可以匹配。
            assertTrue(
                ExperienceMatcher.match(
                    "经验测试$nonce 编辑后标题",
                    repo.list(ExperienceStatus.ACTIVE, 100),
                ).any { it.id == "exp-edit-$nonce" },
            )

            // 回滚为 v3：内容取 v1、统计沿用 v2；当前 v2 归档。
            val (archivedV2, rolledV3) = ExperienceLifecycle.rollback(
                repo.get("exp-edit-$nonce")!!,
                repo.get("exp-edit-$nonce")!!.previousVersionId!!.let { repo.get(it)!! },
                "exp-rollback-$nonce",
                now + 30,
            )
            repo.save(archivedV2)
            repo.save(rolledV3)
            val rolled = repo.get("exp-rollback-$nonce")!!
            assertEquals(3, rolled.version)
            assertEquals(goal, rolled.title.removePrefix("常用流程："))
            assertTrue(rolled.content.contains("逐次审批"))
            assertEquals(1, rolled.useCount)
            assertEquals(1, rolled.successCount)
            assertEquals("exp-edit-$nonce", rolled.previousVersionId)

            // 停用后立即不再匹配。
            repo.save(ExperienceLifecycle.disable(rolled, now + 40))
            assertTrue(
                ExperienceMatcher.match(
                    "经验测试$nonce 下午4点提醒我复盘",
                    repo.list(ExperienceStatus.ACTIVE, 100),
                ).none { it.id == "exp-rollback-$nonce" },
            )
        } finally {
            // 删除本测试创建的经验版本链（task/steps 为加密测试库中的隔离数据，用唯一 nonce 避免影响生成）。
            for (id in listOf(expectedId, "exp-edit-$nonce", "exp-rollback-$nonce")) {
                runCatching { repo.delete(id) }
            }
        }
    }
}
