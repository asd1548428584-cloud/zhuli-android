package com.zhuli.assistant.core.model.experience

/**
 * 一次“指令”的指纹：用于检测重复出现的同类流程。
 * - intentKey：归一化意图键（如“创建提醒”“查询日历今天”）。
 * - toolIds：该流程用到的工具 ID 列表（顺序稳定）。
 * - usesWriteTools：是否包含写工具（R2）；含写工具的复用仍须逐次审批，不得绕过。
 */
data class InstructionFingerprint(
    val intentKey: String,
    val toolIds: List<String>,
    val usesWriteTools: Boolean,
)

/** 形成的经验候选（可解释，供用户批准/停用/回滚）。 */
data class ExperienceCandidate(
    val intentKey: String,
    val occurrences: Int,
    val confidence: Double,
    /** 含写工具时为 true：复用该经验仍必须逐次审批（A15：不能绕过 R2 审批）。 */
    val requiresPerStepApproval: Boolean,
)

/**
 * 经验候选策略（A15 可测试切片）：从历史指令检测重复模式，够次数才形成候选经验。
 *
 * 规则：
 * 1. 同一 (intentKey, toolIds) 在历史中出现次数 ≥ [MIN_OCCURRENCES] 才形成候选。
 * 2. 含写工具（R2）的流程：候选仍标记 [ExperienceCandidate.requiresPerStepApproval] = true，
 *    复用时不自动执行写操作，必须逐次审批。
 * 3. 置信度随出现次数平缓上升并封顶，避免过度自信。
 *
 * 纯函数、无副作用；持久化与用户批准/回滚由上层 Experience/Proposal 仓储完成。
 */
object ExperienceCandidatePolicy {

    /** 形成候选所需的最少历史出现次数。 */
    const val MIN_OCCURRENCES: Int = 3

    fun evaluate(
        fingerprint: InstructionFingerprint,
        history: List<InstructionFingerprint>,
    ): ExperienceCandidate? {
        if (fingerprint.intentKey.isBlank()) return null
        val occurrences = history.count {
            it.intentKey == fingerprint.intentKey && it.toolIds == fingerprint.toolIds
        }
        if (occurrences < MIN_OCCURRENCES) return null
        // 置信度：基础 0.6，每多一次 +0.05，封顶 0.9。
        val confidence = (0.6 + 0.05 * (occurrences - MIN_OCCURRENCES)).coerceAtMost(0.9)
        return ExperienceCandidate(
            intentKey = fingerprint.intentKey,
            occurrences = occurrences,
            confidence = confidence,
            requiresPerStepApproval = fingerprint.usesWriteTools,
        )
    }
}