package com.zhuli.assistant.learning

import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.core.data.repository.LearnedExperienceRecord

/**
 * P5：经验生命周期纯规则。
 *
 * 版本语义：
 * - 编辑：把当前版本置 ARCHIVED，生成 version+1 的新行（previousVersionId=旧 id）；保留累计效果计数；
 * - 回滚：把当前版本置 ARCHIVED，用 previous 的标题/正文/别名/置信度/证据生成 version+1 的新 ACTIVE 行，
 *   累计效果计数沿用当前版本；当前旧版本仍保留可再次回滚；
 * - 批准：CANDIDATE（或 DISABLED/ARCHIVED）→ ACTIVE；
 * - 停用：ACTIVE → DISABLED。
 * 这些规则不接触工具审批：任何版本复用 R2 写工具都必须逐次批准。
 */
object ExperienceLifecycle {
    fun approve(current: LearnedExperienceRecord, nowMillis: Long): LearnedExperienceRecord =
        if (current.status == ExperienceStatus.ACTIVE) current
        else current.copy(status = ExperienceStatus.ACTIVE, updatedAt = nowMillis)

    fun disable(current: LearnedExperienceRecord, nowMillis: Long): LearnedExperienceRecord =
        current.copy(status = ExperienceStatus.DISABLED, updatedAt = nowMillis)

    fun edit(
        current: LearnedExperienceRecord,
        newId: String,
        title: String,
        content: String,
        nowMillis: Long,
    ): Pair<LearnedExperienceRecord, LearnedExperienceRecord> {
        val archived = current.copy(status = ExperienceStatus.ARCHIVED, updatedAt = nowMillis)
        val next = current.copy(
            id = newId,
            title = title.trim(),
            content = content.trim(),
            // 编辑候选不会自动视为批准：候选编辑后仍是候选，需用户显式批准。
            status = if (current.status == ExperienceStatus.CANDIDATE) {
                ExperienceStatus.CANDIDATE
            } else {
                ExperienceStatus.ACTIVE
            },
            version = current.version + 1,
            previousVersionId = current.id,
            createdAt = nowMillis,
            updatedAt = nowMillis,
        )
        return archived to next
    }

    fun rollback(
        current: LearnedExperienceRecord,
        previous: LearnedExperienceRecord,
        newId: String,
        nowMillis: Long,
    ): Pair<LearnedExperienceRecord, LearnedExperienceRecord> {
        val archived = current.copy(status = ExperienceStatus.ARCHIVED, updatedAt = nowMillis)
        val next = current.copy(
            id = newId,
            kind = previous.kind,
            title = previous.title,
            content = previous.content,
            aliasesJson = previous.aliasesJson,
            sourceEvidenceJson = previous.sourceEvidenceJson,
            confidence = previous.confidence,
            status = ExperienceStatus.ACTIVE,
            version = current.version + 1,
            previousVersionId = current.id,
            createdAt = nowMillis,
            updatedAt = nowMillis,
        )
        return archived to next
    }
}
