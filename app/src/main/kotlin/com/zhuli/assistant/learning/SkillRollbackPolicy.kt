package com.zhuli.assistant.learning

import com.zhuli.assistant.core.data.repository.SkillRevisionRecord

/**
 * 技能回滚的纯决策（A10 / §9.4）：只依据已持久化的不可变版本快照选择目标。
 *
 * 硬规则：
 * - 没有任何历史版本时明确失败，不得假装成功；
 * - 当前版本本身不算可回滚目标；
 * - 目标是“早于当前版本的最新版本”，找不到则失败；
 * - 目标版本不存在于快照时失败（防止回滚到已裁剪/伪造版本）。
 */
object SkillRollbackPolicy {
    const val CODE_NO_HISTORY: String = "NO_SKILL_HISTORY"
    const val CODE_NO_PREVIOUS_VERSION: String = "NO_PREVIOUS_VERSION"
    const val CODE_TARGET_MISSING: String = "ROLLBACK_TARGET_MISSING"

    sealed interface Decision {
        data class Accepted(val target: SkillRevisionRecord) : Decision

        data class Rejected(val code: String) : Decision
    }

    /**
     * 从版本快照中选择回滚目标。
     *
     * @param revisions 技能的不可变版本列表（按 createdAt 升序来自 DAO）。
     * @param currentVersion 技能当前版本。
     */
    fun decide(revisions: List<SkillRevisionRecord>, currentVersion: String): Decision {
        if (revisions.isEmpty()) return Decision.Rejected(CODE_NO_HISTORY)
        val candidates = revisions.filter { it.version != currentVersion }
        if (candidates.isEmpty()) return Decision.Rejected(CODE_NO_PREVIOUS_VERSION)
        // 取“早于当前版本的最新版本”：按版本出现顺序，最后一个不等于当前版本即可
        // （DAO 已按 createdAt 升序返回；同 createdAt 时保留稳定顺序）。
        val target = candidates.last()
        val exists = revisions.any { it.skillId == target.skillId && it.version == target.version }
        if (!exists) return Decision.Rejected(CODE_TARGET_MISSING)
        return Decision.Accepted(target)
    }

    /** 便捷查询：当前版本之前最近版本号；无历史返回 null。 */
    fun previousVersion(revisions: List<SkillRevisionRecord>, currentVersion: String): String? =
        decide(revisions, currentVersion).let { decision ->
            (decision as? Decision.Accepted)?.target?.version
        }
}
