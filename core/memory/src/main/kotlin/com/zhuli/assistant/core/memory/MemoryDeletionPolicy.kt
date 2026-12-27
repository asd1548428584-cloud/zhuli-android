package com.zhuli.assistant.core.memory

/**
 * 物理删除前的影响预览（只含计数，不携带记忆原文/证据内容）。
 */
data class MemoryDeletionImpact(
    val evidenceCount: Int,
    val revisionCount: Int,
    val embeddingCount: Int,
) {
    val totalLinkedRows: Int get() = evidenceCount + revisionCount + embeddingCount

    /** 批量彻底删除的影响预览聚合。 */
    operator fun plus(other: MemoryDeletionImpact): MemoryDeletionImpact = MemoryDeletionImpact(
        evidenceCount = evidenceCount + other.evidenceCount,
        revisionCount = revisionCount + other.revisionCount,
        embeddingCount = embeddingCount + other.embeddingCount,
    )

    companion object {
        val EMPTY = MemoryDeletionImpact(0, 0, 0)
    }
}

/**
 * P4：记忆物理删除保护规则（纯函数）。
 *
 * 不可逆的彻底删除只允许作用于已经软删除（DELETED 墓碑）的事实；有效/候选/被取代等
 * 状态必须先走软删除，避免一次误触直接清掉事实、证据、修订链与向量索引。
 */
object MemoryDeletionPolicy {
    fun canPurge(status: MemoryStatus): Boolean = status == MemoryStatus.DELETED

    /** 批量软删除只允许 ACTIVE 事实；其他状态（含已删除/候选/被取代）不会被重复删除。 */
    fun canSoftDelete(status: MemoryStatus): Boolean = status == MemoryStatus.ACTIVE
}
