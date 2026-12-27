package com.zhuli.assistant.core.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * v5（A4/A5）记忆持久化实体。字段与 core:memory 领域模型一一映射；
 * 所有枚举以 String 存储，时间为 epoch millis，置信度为 Double。
 * 用户原文只存在于 source_record/message；记忆摘要与证据摘录不得含秘密值。
 */

/** 记忆候选（§7.2 MemoryCandidate）。抽取结果落地前的可审查单元。 */
@Entity(
    tableName = "memory_candidate",
    indices = [Index(value = ["status"]), Index(value = ["createdAt"])],
)
data class MemoryCandidateEntity(
    @PrimaryKey val id: String,
    val candidateType: String,
    val action: String,
    val memoryType: String,
    val subjectEntityId: String?,
    val subjectName: String?,
    val predicate: String,
    val value: String,
    val qualifier: String?,
    val scope: String,
    val scopeRef: String?,
    val confidence: Double,
    val evidenceRefsJson: String?,
    val proposedBy: String?,
    val rawSourceId: String?,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val decidedAt: Long?,
    val rejectReason: String?,
)

/** 长期事实（§7.2 MemoryFact）。 */
@Entity(
    tableName = "memory_fact",
    indices = [
        Index(value = ["status"]),
        Index(value = ["memoryType"]),
        Index(value = ["subjectEntityId"]),
        Index(value = ["scope", "scopeRef"]),
    ],
)
data class MemoryFactEntity(
    @PrimaryKey val id: String,
    val memoryType: String,
    val subjectEntityId: String?,
    val subjectName: String?,
    val predicate: String,
    val qualifier: String?,
    val value: String,
    val scope: String,
    val scopeRef: String?,
    val status: String,
    val confidence: Double,
    val basis: String,
    val validFrom: Long?,
    val validUntil: Long?,
    val observedAt: Long,
    val updatedAt: Long,
    val revision: Int,
    val sourceId: String?,
    val tombstoneAt: Long?,
    val tombstoneReason: String?,
    /** P4-C2：规则版本与可信理由（均不含正文；旧数据迁移后为 NULL）。 */
    val ruleVersion: String? = null,
    val ruleReason: String? = null,
)

/** 证据（§7.2 MemoryEvidence）。memoryId 为逻辑引用，不设物理外键以简化迁移。 */
@Entity(
    tableName = "memory_evidence",
    indices = [Index(value = ["memoryId"]), Index(value = ["sourceId"])],
)
data class MemoryEvidenceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val memoryId: String,
    val sourceId: String,
    val sourceSegmentId: String?,
    val role: String,
    val excerpt: String?,
    val independentKey: String?,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val seenCount: Int,
)

/** 关系（§7.2 MemoryRelation 最小投影）。 */
@Entity(
    tableName = "memory_relation",
    indices = [Index(value = ["fromEntityId"]), Index(value = ["toEntityId"])],
)
data class MemoryRelationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val fromEntityId: String,
    val toEntityId: String,
    val relationType: String,
    val evidenceRefsJson: String?,
    val confidence: Double,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** 实体（§7.2 Entity）。person/project/event 可映射到本表（entityType 区分）。 */
@Entity(tableName = "memory_entity")
data class MemoryEntityEntity(
    @PrimaryKey val id: String,
    val entityType: String,
    val canonicalName: String,
    val aliasesJson: String?,
    val scope: String?,
    val sensitivity: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** 修订记录（§7.2 MemoryRevision）。只保存摘要，不保存整行原文。 */
@Entity(
    tableName = "memory_revision",
    indices = [Index(value = ["memoryId"])],
)
data class MemoryRevisionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val memoryId: String,
    val revisionNo: Int,
    val changeKind: String,
    val beforeSummary: String?,
    val afterSummary: String?,
    val reason: String?,
    val actor: String?,
    val sourceId: String?,
    val createdAt: Long,
)

/** 向量（§7.5）。space = providerId|modelId|version|dimension，禁止跨空间混合计算。 */
@Entity(
    tableName = "memory_embedding",
    indices = [
        Index(value = ["space"]),
        Index(value = ["memoryId"]),
        Index(value = ["memoryId", "space"], unique = true),
    ],
)
data class MemoryEmbeddingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val memoryId: String,
    val space: String,
    val vector: ByteArray,
    val dimension: Int,
    val createdAt: Long,
    val updatedAt: Long,
)
