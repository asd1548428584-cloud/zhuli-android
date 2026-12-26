package com.zhuli.assistant.learning

import com.zhuli.assistant.core.agent.TaskStatus
import com.zhuli.assistant.core.data.db.AgentStepDao
import com.zhuli.assistant.core.data.db.AgentTaskDao
import com.zhuli.assistant.core.data.repository.ExperienceKind
import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.core.data.repository.LearnedExperienceRecord
import com.zhuli.assistant.core.data.repository.LearnedExperienceRepository

data class CandidateGenerationResult(
    val created: Int,
    val refreshed: Int,
    val matched: Int,
)

/**
 * P5：把 Agent 已完成任务的真实历史转换成经验候选并落库。
 *
 * 候选是 learned_experience 中 status=CANDIDATE 的行；未批准前不参与 Chat 匹配。
 * 已存在且被用户批准/编辑/停用的稳定 ID 不会被自动覆盖（避免把用户裁决改回候选）。
 */
class ExperienceCandidateService(
    private val taskDao: AgentTaskDao,
    private val stepDao: AgentStepDao,
    private val experienceRepository: LearnedExperienceRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun generateFromTaskHistory(limit: Int = 200): CandidateGenerationResult {
        val tasks = taskDao.list(limit.coerceIn(1, 500))
            .filter { it.status == TaskStatus.COMPLETED.name }
        val history = tasks.map { task ->
            ExperienceHistoryTask(
                taskId = task.id,
                goal = task.goal,
                updatedAt = task.updatedAt,
                toolIds = stepDao.forTask(task.id).mapNotNull { it.toolId }
                    .map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            )
        }
        val now = clock()
        val drafts = ExperienceCandidateProducer.build(history, now)
        var created = 0
        var refreshed = 0
        for (draft in drafts) {
            val existing = experienceRepository.get(draft.id)
            val evidence = ExperienceEvidence(
                occurrences = draft.occurrences,
                toolIds = draft.toolIds,
                requiresPerStepApproval = draft.requiresPerStepApproval,
                taskIds = draft.taskIds,
                lastSeenAt = draft.lastSeenAt,
            )
            if (existing == null) {
                experienceRepository.save(draft.toRecord(now, evidence))
                created++
                continue
            }
            if (existing.status != ExperienceStatus.CANDIDATE) continue
            val oldEvidence = ExperienceEvidenceCodec.decode(existing.sourceEvidenceJson)
            if (oldEvidence != null && oldEvidence.occurrences >= draft.occurrences &&
                oldEvidence.lastSeenAt >= draft.lastSeenAt
            ) {
                continue
            }
            experienceRepository.save(
                existing.copy(
                    title = draft.title,
                    content = draft.content,
                    aliasesJson = ExperienceAliasCodec.encode(draft.aliases),
                    confidence = maxOf(existing.confidence, draft.confidence),
                    sourceEvidenceJson = ExperienceEvidenceCodec.encode(evidence),
                    updatedAt = maxOf(existing.updatedAt, draft.lastSeenAt, now),
                ),
            )
            refreshed++
        }
        return CandidateGenerationResult(created = created, refreshed = refreshed, matched = drafts.size)
    }

    private fun ExperienceCandidateDraft.toRecord(
        now: Long,
        evidence: ExperienceEvidence,
    ): LearnedExperienceRecord = LearnedExperienceRecord(
        id = id,
        kind = ExperienceKind.EXPERIENCE,
        title = title.take(LearningInputValidator.MAX_TITLE_LENGTH),
        content = content.take(LearningInputValidator.MAX_CONTENT_LENGTH),
        aliasesJson = ExperienceAliasCodec.encode(aliases),
        scope = "GLOBAL",
        confidence = confidence,
        status = ExperienceStatus.CANDIDATE,
        sourceEvidenceJson = ExperienceEvidenceCodec.encode(evidence),
        useCount = 0,
        successCount = 0,
        failureCount = 0,
        lastUsedAt = null,
        pinned = false,
        createdAt = now,
        updatedAt = now,
        version = 1,
        previousVersionId = null,
    )
}
