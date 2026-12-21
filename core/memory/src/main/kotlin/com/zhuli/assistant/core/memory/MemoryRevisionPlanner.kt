package com.zhuli.assistant.core.memory

import com.zhuli.assistant.core.privacy.SecretScanner

/**
 * 修订计划器（§7.2 MemoryRevision / §7.6 记忆维护）。
 *
 * 修订记录只保存摘要（截断 + 脱敏），绝不保存整行敏感原文；
 * 每次更新 revisionNo 递增，旧 revision 链保留。
 */
object MemoryRevisionPlanner {

    /** 摘要最大字符数（含脱敏占位符）。 */
    const val SUMMARY_MAX_CHARS: Int = 80

    /** 摘要字段名。 */
    private val SUMMARY_FIELDS = listOf("value", "predicate", "qualifier", "scope")

    /**
     * 规划一条修订记录。
     * [beforeFact]/[afterFact] 可以为 null（新增时无 before，删除时无 after）。
     */
    fun planRevision(
        memoryId: String,
        revisionNo: Int,
        changeKind: MemoryChangeKind,
        beforeFact: MemoryFact?,
        afterFact: MemoryFact?,
        reason: String,
        actor: SourceTrust,
        sourceId: String?,
        now: Long,
    ): MemoryRevision {
        require(revisionNo > 0) { "revisionNo 必须为正" }
        return MemoryRevision(
            memoryId = memoryId,
            revisionNo = revisionNo,
            changeKind = changeKind,
            beforeSummary = beforeFact?.let { summarize(it) } ?: "(无)",
            afterSummary = afterFact?.let { summarize(it) } ?: "(无)",
            reason = reason,
            actor = actor,
            sourceId = sourceId,
            createdAt = now,
        )
    }

    /** 下一个修订号。 */
    fun nextRevisionNo(latestRevision: Int): Int = latestRevision + 1

    /**
     * 事实摘要：只取 value/predicate/qualifier/scope 的脱敏短摘要。
     * 顺序：脱敏 → 截断，任何一步都不保留秘密原文。
     */
    fun summarize(fact: MemoryFact): String {
        val parts = SUMMARY_FIELDS.mapNotNull { field ->
            when (field) {
                "value" -> fact.value.takeIf { it.isNotBlank() }?.let { "value=$it" }
                "predicate" -> fact.predicate.takeIf { it.isNotBlank() }?.let { "predicate=$it" }
                "qualifier" -> fact.qualifier?.takeIf { it.isNotBlank() }?.let { "qualifier=$it" }
                "scope" -> "scope=${fact.scope.scopeKey}"
                else -> null
            }
        }
        return summarize(parts.joinToString(" | "))
    }

    /** 通用摘要：脱敏 + 截断。 */
    fun summarize(text: String): String {
        val redacted = SecretScanner.redact(text)
        return if (redacted.length <= SUMMARY_MAX_CHARS) redacted else redacted.substring(0, SUMMARY_MAX_CHARS)
    }
}
