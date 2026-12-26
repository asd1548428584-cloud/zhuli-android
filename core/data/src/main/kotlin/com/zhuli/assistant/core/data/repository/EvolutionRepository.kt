package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.EvolutionProposalDao
import com.zhuli.assistant.core.data.db.EvolutionProposalEntity
import com.zhuli.assistant.core.data.db.LearnedExperienceDao
import com.zhuli.assistant.core.data.db.LearnedExperienceEntity
import java.util.UUID

/** 进化提案状态（§9.1）。 */
object ProposalStatus {
    const val DRAFT = "DRAFT"
    const val UNDER_REVIEW = "UNDER_REVIEW"
    const val APPROVED = "APPROVED"
    const val REJECTED = "REJECTED"
    const val ARCHIVED = "ARCHIVED"
}

/** 经验/常用指令类型（§7.7）。 */
object ExperienceKind {
    const val EXPERIENCE = "EXPERIENCE"
    const val INSTRUCTION = "INSTRUCTION"
}

/** 经验状态。 */
object ExperienceStatus {
    /** P5：由重复任务历史生成、等待用户批准的候选；未批准前不参与 Chat 复用。 */
    const val CANDIDATE = "CANDIDATE"
    const val ACTIVE = "ACTIVE"
    const val ARCHIVED = "ARCHIVED"
    const val DISABLED = "DISABLED"
}

data class EvolutionProposalRecord(
    val id: String,
    val title: String,
    val goal: String?,
    val problem: String? = null,
    val scope: String? = null,
    val affectedModulesJson: String? = null,
    val testRequirements: String? = null,
    val risks: String? = null,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val approvedAt: Long? = null,
    val decidedBy: String? = null,
    val resultSummary: String? = null,
)

data class LearnedExperienceRecord(
    val id: String,
    val kind: String,
    val title: String,
    val content: String,
    val aliasesJson: String? = null,
    val scope: String,
    val confidence: Double,
    val status: String,
    val sourceEvidenceJson: String? = null,
    val useCount: Int,
    val successCount: Int,
    val failureCount: Int,
    val lastUsedAt: Long? = null,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Int,
    val previousVersionId: String? = null,
)

/** 进化提案持久化（§9.1 E4）。 */
class EvolutionProposalRepository(
    private val dao: EvolutionProposalDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun create(record: EvolutionProposalRecord) {
        dao.insert(record.toEntity())
    }

    suspend fun get(id: String): EvolutionProposalRecord? = try {
        dao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun list(status: String? = null, limit: Int = 50): List<EvolutionProposalRecord> = try {
        val rows = if (status == null) dao.list(limit.coerceIn(1, 500)) else dao.byStatus(status)
        rows.map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun update(record: EvolutionProposalRecord) {
        dao.upsert(record.toEntity())
    }
}

/** 经验持久化（§7.7）。计数供 ExperienceLearningPolicy 决策。 */
class LearnedExperienceRepository(
    private val dao: LearnedExperienceDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun save(record: LearnedExperienceRecord) {
        dao.upsert(record.toEntity())
    }

    suspend fun get(id: String): LearnedExperienceRecord? = try {
        dao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun list(status: String? = null, limit: Int = 100): List<LearnedExperienceRecord> = try {
        val rows = if (status == null) dao.list(limit.coerceIn(1, 500)) else dao.byStatus(status)
        rows.map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun recordUse(id: String) {
        dao.recordUse(id, clock())
    }

    suspend fun recordSuccess(id: String) {
        dao.recordSuccess(id, clock())
    }

    suspend fun recordFailure(id: String) {
        dao.recordFailure(id, clock())
    }

    /** P5：删除经验/版本（仅删除数据库行；是否删除整条版本链由上层决定）。 */
    suspend fun delete(id: String): Boolean = try {
        dao.deleteById(id) > 0
    } catch (_: Exception) {
        false
    }
}

private fun EvolutionProposalRecord.toEntity() = EvolutionProposalEntity(
    id = id,
    title = title,
    goal = goal,
    problem = problem,
    scope = scope,
    affectedModulesJson = affectedModulesJson,
    testRequirements = testRequirements,
    risks = risks,
    status = status,
    createdAt = createdAt,
    updatedAt = updatedAt,
    approvedAt = approvedAt,
    decidedBy = decidedBy,
    resultSummary = resultSummary,
)

private fun EvolutionProposalEntity.toDomain() = EvolutionProposalRecord(
    id = id,
    title = title,
    goal = goal,
    problem = problem,
    scope = scope,
    affectedModulesJson = affectedModulesJson,
    testRequirements = testRequirements,
    risks = risks,
    status = status,
    createdAt = createdAt,
    updatedAt = updatedAt,
    approvedAt = approvedAt,
    decidedBy = decidedBy,
    resultSummary = resultSummary,
)

private fun LearnedExperienceRecord.toEntity() = LearnedExperienceEntity(
    id = id,
    kind = kind,
    title = title,
    content = content,
    aliasesJson = aliasesJson,
    scope = scope,
    confidence = confidence,
    status = status,
    sourceEvidenceJson = sourceEvidenceJson,
    useCount = useCount,
    successCount = successCount,
    failureCount = failureCount,
    lastUsedAt = lastUsedAt,
    pinned = pinned,
    createdAt = createdAt,
    updatedAt = updatedAt,
    version = version,
    previousVersionId = previousVersionId,
)

private fun LearnedExperienceEntity.toDomain() = LearnedExperienceRecord(
    id = id,
    kind = kind,
    title = title,
    content = content,
    aliasesJson = aliasesJson,
    scope = scope,
    confidence = confidence,
    status = status,
    sourceEvidenceJson = sourceEvidenceJson,
    useCount = useCount,
    successCount = successCount,
    failureCount = failureCount,
    lastUsedAt = lastUsedAt,
    pinned = pinned,
    createdAt = createdAt,
    updatedAt = updatedAt,
    version = version,
    previousVersionId = previousVersionId,
)

internal fun newExperienceId(): String = UUID.randomUUID().toString()
