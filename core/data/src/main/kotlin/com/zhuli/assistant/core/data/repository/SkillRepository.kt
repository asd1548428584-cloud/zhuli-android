package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.SkillDao
import com.zhuli.assistant.core.data.db.SkillEntity
import com.zhuli.assistant.core.data.db.SkillRevisionDao
import com.zhuli.assistant.core.data.db.SkillRevisionEntity
import com.zhuli.assistant.core.data.db.WorkflowDao
import com.zhuli.assistant.core.data.db.WorkflowEntity
import com.zhuli.assistant.core.data.db.WorkflowRevisionDao
import com.zhuli.assistant.core.data.db.WorkflowRevisionEntity
import java.util.UUID

/** 技能状态常量（§9.4，与 core:agent.SkillState 对齐）。 */
object SkillStateValue {
    const val DRAFT = "DRAFT"
    const val VALIDATED = "VALIDATED"
    const val DRY_RUN_PASSED = "DRY_RUN_PASSED"
    const val APPROVED = "APPROVED"
    const val ACTIVE = "ACTIVE"
    const val REJECTED = "REJECTED"
    const val ARCHIVED = "ARCHIVED"
}

/** 技能目录项（§9.4）。 */
data class SkillRecord(
    val id: String,
    val name: String,
    val description: String,
    val currentVersion: String,
    val scope: String,
    val state: String,
    val enabled: Boolean,
    val riskLevel: String,
    val source: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** 技能版本快照（§9.4）。不可变。 */
data class SkillRevisionRecord(
    val id: Long,
    val skillId: String,
    val version: String,
    val dslJson: String,
    val state: String,
    val createdBy: String? = null,
    val approvedBy: String? = null,
    val createdAt: Long,
    val approvedAt: Long? = null,
    val testReportJson: String? = null,
    val changeReason: String? = null,
)

/**
 * 技能/工作流持久化（§9.3/§9.4）。DSL 以 JSON 文本存储；版本不可变；
 * 保留/回滚逻辑在纯模块（SkillVersionStore），仓储只负责存取。
 */
class SkillRepository(
    private val skillDao: SkillDao,
    private val skillRevisionDao: SkillRevisionDao,
    private val workflowDao: WorkflowDao,
    private val workflowRevisionDao: WorkflowRevisionDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun saveSkill(record: SkillRecord) {
        skillDao.upsert(record.toEntity())
    }

    suspend fun getSkill(id: String): SkillRecord? = try {
        skillDao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun listSkills(): List<SkillRecord> = try {
        skillDao.all().map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun saveSkillRevision(revision: SkillRevisionRecord) {
        skillRevisionDao.insert(revision.toEntity())
    }

    suspend fun listSkillRevisions(skillId: String): List<SkillRevisionRecord> = try {
        skillRevisionDao.forSkill(skillId).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun getSkillRevision(skillId: String, version: String): SkillRevisionRecord? = try {
        skillRevisionDao.get(skillId, version)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun saveWorkflow(record: WorkflowRecord) {
        workflowDao.upsert(record.toEntity())
    }

    suspend fun getWorkflow(id: String): WorkflowRecord? = try {
        workflowDao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun listWorkflows(): List<WorkflowRecord> = try {
        workflowDao.all().map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun saveWorkflowRevision(revision: WorkflowRevisionRecord) {
        workflowRevisionDao.insert(revision.toEntity())
    }

    suspend fun listWorkflowRevisions(workflowId: String): List<WorkflowRevisionRecord> = try {
        workflowRevisionDao.forWorkflow(workflowId).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }
}

data class WorkflowRecord(
    val id: String,
    val name: String,
    val description: String,
    val currentVersion: String,
    val scope: String,
    val state: String,
    val enabled: Boolean,
    val riskLevel: String,
    val source: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

data class WorkflowRevisionRecord(
    val id: Long,
    val workflowId: String,
    val version: String,
    val dslJson: String,
    val state: String,
    val createdBy: String? = null,
    val approvedBy: String? = null,
    val createdAt: Long,
    val approvedAt: Long? = null,
    val testReportJson: String? = null,
    val changeReason: String? = null,
)

private fun SkillRecord.toEntity() = SkillEntity(
    id = id,
    name = name,
    description = description,
    currentVersion = currentVersion,
    scope = scope,
    state = state,
    enabled = enabled,
    riskLevel = riskLevel,
    source = source,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun SkillEntity.toDomain() = SkillRecord(
    id = id,
    name = name,
    description = description,
    currentVersion = currentVersion,
    scope = scope,
    state = state,
    enabled = enabled,
    riskLevel = riskLevel,
    source = source,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun SkillRevisionRecord.toEntity() = SkillRevisionEntity(
    id = 0L,
    skillId = skillId,
    version = version,
    dslJson = dslJson,
    state = state,
    createdBy = createdBy,
    approvedBy = approvedBy,
    createdAt = createdAt,
    approvedAt = approvedAt,
    testReportJson = testReportJson,
    changeReason = changeReason,
)

private fun SkillRevisionEntity.toDomain() = SkillRevisionRecord(
    id = id,
    skillId = skillId,
    version = version,
    dslJson = dslJson,
    state = state,
    createdBy = createdBy,
    approvedBy = approvedBy,
    createdAt = createdAt,
    approvedAt = approvedAt,
    testReportJson = testReportJson,
    changeReason = changeReason,
)

private fun WorkflowRecord.toEntity() = WorkflowEntity(
    id = id,
    name = name,
    description = description,
    currentVersion = currentVersion,
    scope = scope,
    state = state,
    enabled = enabled,
    riskLevel = riskLevel,
    source = source,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun WorkflowEntity.toDomain() = WorkflowRecord(
    id = id,
    name = name,
    description = description,
    currentVersion = currentVersion,
    scope = scope,
    state = state,
    enabled = enabled,
    riskLevel = riskLevel,
    source = source,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun WorkflowRevisionRecord.toEntity() = WorkflowRevisionEntity(
    id = 0L,
    workflowId = workflowId,
    version = version,
    dslJson = dslJson,
    state = state,
    createdBy = createdBy,
    approvedBy = approvedBy,
    createdAt = createdAt,
    approvedAt = approvedAt,
    testReportJson = testReportJson,
    changeReason = changeReason,
)

private fun WorkflowRevisionEntity.toDomain() = WorkflowRevisionRecord(
    id = id,
    workflowId = workflowId,
    version = version,
    dslJson = dslJson,
    state = state,
    createdBy = createdBy,
    approvedBy = approvedBy,
    createdAt = createdAt,
    approvedAt = approvedAt,
    testReportJson = testReportJson,
    changeReason = changeReason,
)

internal fun newSkillId(): String = UUID.randomUUID().toString()
