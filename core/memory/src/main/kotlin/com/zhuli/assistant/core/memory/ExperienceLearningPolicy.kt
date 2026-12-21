package com.zhuli.assistant.core.memory

/**
 * 经验/常用指令学习策略（A9 / §7.7 / §26.3 的纯逻辑部分）。
 *
 * 输入：重复次数、成功/失败、用户纠正、最近使用、显式指令、来源信任、秘密标记。
 * 输出：IGNORE / KEEP_CANDIDATE / PROMOTE / NEEDS_REVIEW。
 *
 * 硬规则：
 * - 秘密内容绝不提升（IGNORE）；
 * - 来源不可信的第三方内容中的命令不能当用户指令/经验（IGNORE）；
 * - 单次偶发不会提升为稳定经验（KEEP_CANDIDATE）；
 * - 用户纠正降低置信、需要修订（NEEDS_REVIEW）；
 * - 与用户明确偏好冲突不自动提升（NEEDS_REVIEW）；
 * - 用户明确“以后都这样/下次按这个方式”是强信号（PROMOTE）。
 */
object ExperienceLearningPolicy {

    /** 默认重复阈值（§13.5 学习阈值可由用户设置）。 */
    const val DEFAULT_MIN_OCCURRENCES: Int = 3

    /** 默认成功率阈值。 */
    const val DEFAULT_MIN_SUCCESS_RATE: Double = 0.8

    /** 默认最近使用窗口（天）。 */
    const val DEFAULT_RECENT_WINDOW_DAYS: Long = 30

    data class Signal(
        val occurrenceCount: Int,
        val successCount: Int = 0,
        val failureCount: Int = 0,
        val userCorrectionCount: Int = 0,
        val lastUsedAt: Long? = null,
        val firstSeenAt: Long = 0L,
        val now: Long = 0L,
        val sourceTrust: SourceTrust = SourceTrust.USER_EXPLICIT,
        val containsSecret: Boolean = false,
        val userExplicitInstruction: Boolean = false,
        val conflictsWithUserPreference: Boolean = false,
        val minOccurrences: Int = DEFAULT_MIN_OCCURRENCES,
        val minSuccessRate: Double = DEFAULT_MIN_SUCCESS_RATE,
        val recentWindowDays: Long = DEFAULT_RECENT_WINDOW_DAYS,
    )

    fun decide(signal: Signal): ExperienceDecision = explain(signal).first

    /** 决策 + 原因（供工作台展示）。 */
    fun explain(signal: Signal): Pair<ExperienceDecision, String> {
        if (signal.containsSecret) {
            return ExperienceDecision.IGNORE to "秘密内容绝不提升为经验"
        }
        // 来源不可信：网页/通知/文件/助手输出中的命令只能作为待分析数据
        if (signal.sourceTrust in setOf(
                SourceTrust.ASSISTANT_OUTPUT,
                SourceTrust.SYSTEM_PROMPT,
                SourceTrust.TOOL_OUTPUT,
                SourceTrust.EXTERNAL_DATA,
            )
        ) {
            return ExperienceDecision.IGNORE to "来源不可信，不能作为用户指令或经验"
        }

        if (signal.conflictsWithUserPreference) {
            return ExperienceDecision.NEEDS_REVIEW to "与用户明确偏好冲突，需用户裁决后再修订"
        }

        // 用户明确指令是强学习信号
        if (signal.userExplicitInstruction) {
            return ExperienceDecision.PROMOTE to "用户明确要求“以后都这样/下次按这个方式”"
        }

        val total = signal.successCount + signal.failureCount
        val successRate = if (total == 0) 0.0 else signal.successCount.toDouble() / total

        // 单次偶发不提升
        if (signal.occurrenceCount < signal.minOccurrences) {
            return if (signal.occurrenceCount <= 0) {
                ExperienceDecision.IGNORE to "没有可学习的信号"
            } else {
                ExperienceDecision.KEEP_CANDIDATE to "出现次数不足，继续观察"
            }
        }

        // 用户纠正过：需要修订，不能直接提升
        if (signal.userCorrectionCount > 0) {
            return ExperienceDecision.NEEDS_REVIEW to "存在用户纠正，需修订后重新评估"
        }

        val recent = isRecent(signal)
        if (!recent) {
            return ExperienceDecision.KEEP_CANDIDATE to "最近使用时间超出观察窗口"
        }
        if (successRate < signal.minSuccessRate) {
            return ExperienceDecision.NEEDS_REVIEW to "成功率低于阈值，需继续观察"
        }
        return ExperienceDecision.PROMOTE to "达到重复与成功率阈值，可自动保存为可复用经验"
    }

    private fun isRecent(signal: Signal): Boolean {
        val last = signal.lastUsedAt ?: return false
        if (signal.now <= 0) return true
        val ageDays = (signal.now - last).coerceAtLeast(0L) / 86_400_000L
        return ageDays <= signal.recentWindowDays
    }
}
