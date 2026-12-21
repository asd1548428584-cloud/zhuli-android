package com.zhuli.assistant.core.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * v5（A9/A10）技能、工作流、进化提案、经验与备份清单持久化实体。
 * DSL 以 JSON 文本存储（dslJson），不在此层解析；版本不可变，保留/回滚逻辑在纯模块。
 * 经验计数（useCount/successCount/failureCount）供 ExperienceLearningPolicy 决策。
 */

/** 技能目录项（§9.4）。currentVersion 指向 skill_revision 中的当前版本。 */
@Entity(tableName = "skill")
data class SkillEntity(
    @PrimaryKey val id: String,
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

/** 技能版本快照（§9.4）。不可变；唯一 (skillId, version)。 */
@Entity(
    tableName = "skill_revision",
    indices = [Index(value = ["skillId"]), Index(value = ["skillId", "version"], unique = true)],
)
data class SkillRevisionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val skillId: String,
    val version: String,
    val dslJson: String,
    val state: String,
    val createdBy: String?,
    val approvedBy: String?,
    val createdAt: Long,
    val approvedAt: Long?,
    val testReportJson: String?,
    val changeReason: String?,
)

/** 工作流目录项（§9.3）。 */
@Entity(tableName = "workflow")
data class WorkflowEntity(
    @PrimaryKey val id: String,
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

/** 工作流版本快照（§9.3）。不可变；唯一 (workflowId, version)。 */
@Entity(
    tableName = "workflow_revision",
    indices = [Index(value = ["workflowId"]), Index(value = ["workflowId", "version"], unique = true)],
)
data class WorkflowRevisionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val workflowId: String,
    val version: String,
    val dslJson: String,
    val state: String,
    val createdBy: String?,
    val approvedBy: String?,
    val createdAt: Long,
    val approvedAt: Long?,
    val testReportJson: String?,
    val changeReason: String?,
)

/** 进化提案（§9.1 E4 / 自进化）。 */
@Entity(tableName = "evolution_proposal")
data class EvolutionProposalEntity(
    @PrimaryKey val id: String,
    val title: String,
    val goal: String?,
    val problem: String?,
    val scope: String?,
    val affectedModulesJson: String?,
    val testRequirements: String?,
    val risks: String?,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val approvedAt: Long?,
    val decidedBy: String?,
    val resultSummary: String?,
)

/** 学习到的经验/常用指令（§7.7）。kind = EXPERIENCE / INSTRUCTION。 */
@Entity(
    tableName = "learned_experience",
    indices = [Index(value = ["kind"]), Index(value = ["status"])],
)
data class LearnedExperienceEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val title: String,
    val content: String,
    val aliasesJson: String?,
    val scope: String,
    val confidence: Double,
    val status: String,
    val sourceEvidenceJson: String?,
    val useCount: Int,
    val successCount: Int,
    val failureCount: Int,
    val lastUsedAt: Long?,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Int,
    val previousVersionId: String?,
)

/** 备份清单（§12.3）。只存文件名（不存绝对路径）与完整性哈希。 */
@Entity(tableName = "backup_manifest")
data class BackupManifestEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val fileName: String?,
    val kind: String,
    val createdAt: Long,
    val schemaVersion: Int,
    val sizeBytes: Long,
    val sha256: String,
    val formatVersion: String,
    val status: String,
    val notes: String?,
)
