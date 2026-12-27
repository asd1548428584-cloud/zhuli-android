package com.zhuli.assistant.core.memory

import com.zhuli.assistant.core.model.policy.DataClass

/**
 * 核心领域模型（§7.2 逻辑实体的领域投影）。
 *
 * 这些类只描述“记忆槽位”本身，不带 Room 注解；lead 接入 Room 时按字段一一映射。
 * 所有时间字段为 epoch millis；字符串字段入库前应已 trim。
 */

/** 用户主体的稳定名称。 */
const val MEMORY_USER_SUBJECT: String = "用户"

/** 证据引用（§7.2 MemoryEvidence 的领域投影）。[excerpt] 可为空，且不得含秘密值。 */
data class MemoryEvidenceRef(
    val sourceId: String,
    val sourceSegmentId: String? = null,
    val role: MemoryEvidenceRole,
    val excerpt: String? = null,
) {
    init {
        require(sourceId.isNotBlank()) { "evidence sourceId 不能为空" }
    }
}

/** 记忆候选（§7.2 MemoryCandidate）。抽取结果落地前的可审查单元。 */
data class MemoryCandidate(
    val candidateId: String,
    val action: MemoryAction,
    val memoryType: MemoryType,
    val subjectEntityId: String? = null,
    val subjectName: String? = null,
    val predicate: String,
    val value: String,
    val qualifier: String? = null,
    val scope: MemoryScope = MemoryScope.GLOBAL,
    val scopeRef: String? = null,
    val confidence: Double,
    val evidenceRefs: List<MemoryEvidenceRef> = emptyList(),
    val proposedBy: SourceTrust = SourceTrust.MODEL_INFERENCE,
    val rawSourceId: String? = null,
    val createdAt: Long = 0L,
)

/** 长期事实（§7.2 MemoryFact）。 */
data class MemoryFact(
    val id: String,
    val memoryType: MemoryType,
    val subjectEntityId: String? = null,
    val subjectName: String? = null,
    val predicate: String,
    val qualifier: String? = null,
    val value: String,
    val scope: MemoryScope,
    val scopeRef: String? = null,
    val status: MemoryStatus,
    val confidence: Double,
    val basis: MemoryBasis,
    val validFrom: Long? = null,
    val validUntil: Long? = null,
    val observedAt: Long,
    val updatedAt: Long,
    val revision: Int = 1,
    /** P4-C2：写入该事实时生效的抽取/治理规则版本（固定串，用于追溯与后续迁移）。 */
    val ruleVersion: String? = null,
    /** P4-C2：可信理由（固定中文短句，说明为何保存/为何更新，不含正文）。 */
    val ruleReason: String? = null,
)

/** 修订记录（§7.2 MemoryRevision）。只保存摘要，不保存整行原文。 */
data class MemoryRevision(
    val memoryId: String,
    val revisionNo: Int,
    val changeKind: MemoryChangeKind,
    val beforeSummary: String,
    val afterSummary: String,
    val reason: String,
    val actor: SourceTrust,
    val sourceId: String? = null,
    val createdAt: Long,
)

/** 关系（§7.2 MemoryRelation 最小投影）。[inferred] = true 时必须保持低置信/待确认。 */
data class MemoryRelation(
    val id: String,
    val fromEntityId: String,
    val toEntityId: String,
    val relationType: String,
    val evidenceRefs: List<MemoryEvidenceRef> = emptyList(),
    val confidence: Double,
    val inferred: Boolean,
    val status: MemoryStatus = MemoryStatus.ACTIVE,
    val createdAt: Long = 0L,
)

/** 实体（§7.2 Entity 最小投影）。 */
data class MemoryEntity(
    val id: String,
    val entityType: String,
    val canonicalName: String,
    val aliases: List<String> = emptyList(),
    val scope: MemoryScope = MemoryScope.GLOBAL,
    val scopeRef: String? = null,
    val sensitivity: DataClass = DataClass.D1_NORMAL_PERSONAL,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/**
 * 墓碑：用户删除/拒绝过的事实槽位。
 * 自动抽取命中墓碑时不能悄悄复活；[kind] 记录删除或拒绝。
 */
data class MemoryTombstone(
    val slotKey: String,
    val kind: MemoryChangeKind,
    val reason: String,
    val actor: SourceTrust,
    val createdAt: Long,
)

/**
 * 校验上下文：候选校验所需的全部外部事实（原始文本、可回溯来源、墓碑、现有事实、时间）。
 *
 * @param originalText 原始来源文本，用于主体归属与临时性检查；可为 null（调用方无法提供时）。
 * @param sourceTrust 原始来源的信任级别。
 * @param traceableSourceIds 可回溯来源 ID 集合；非空时候选证据必须全部来自该集合。
 * @param tombstones 已有墓碑。
 * @param existingFacts 现有事实（ACTIVE），用于 UPDATE/MERGE/CONFLICT/DELETE 的槽位匹配。
 * @param allowUserRestatement 是否允许用户明确重新陈述后从墓碑受控恢复。
 * @param allowTemporaryAsPreference 调用方显式放行的“临时即长期”场景（一般保持 false）。
 * @param now 当前时间（epoch millis），0 表示未知。
 */
data class ValidationContext(
    val originalText: String? = null,
    val sourceTrust: SourceTrust = SourceTrust.USER_EXPLICIT,
    val traceableSourceIds: Set<String> = emptySet(),
    val tombstones: List<MemoryTombstone> = emptyList(),
    val existingFacts: List<MemoryFact> = emptyList(),
    val allowUserRestatement: Boolean = false,
    val allowTemporaryAsPreference: Boolean = false,
    val now: Long = 0L,
)

/** 校验结果：接受规范化候选，或给出拒绝原因。 */
sealed class ValidationResult {
    data class Accepted(val normalizedCandidate: MemoryCandidate) : ValidationResult()

    data class Rejected(val reason: MemoryRejectReason, val detail: String = "") : ValidationResult()

    val isAccepted: Boolean get() = this is Accepted
}
