package com.zhuli.assistant.core.memory

/**
 * P4-C2 / P4-C4：记忆治理规则（纯函数，不访问数据库/网络）。
 *
 * - [RULE_VERSION]：写入事实时记录的规则版本，便于以后调整抽取/保存策略时区分新旧数据；
 * - [reasonFor]：把可信依据（[MemoryBasis]）与来源类型翻译成固定中文可信理由，不包含正文；
 * - [defaultValidUntil]：只给 EVENT（一次性事件类）事实设置默认有效期（90 天），
 *   偏好/事实/项目等长期记忆不自动过期；
 * - [isExpired]：ACTIVE 且 validUntil 已到 → 视为过期，检索/注入时不再使用（但不改写其状态）。
 */
object MemoryGovernancePolicy {
    const val RULE_VERSION: String = "mem-rule-v1"

    /** EVENT 类事实的默认有效期：90 天。 */
    const val EVENT_TTL_MILLIS: Long = 90L * 86_400_000L

    fun reasonFor(basis: MemoryBasis, sourceType: String?): String = when (basis) {
        MemoryBasis.USER_EXPLICIT ->
            if (sourceType?.equals("CHAT", ignoreCase = true) == true) {
                "用户在本应用对话中明确陈述（低风险自动保存）"
            } else {
                "用户明确提供"
            }
        MemoryBasis.USER_CONFIRMED -> "用户确认候选"
        MemoryBasis.USER_CORRECTION -> "用户纠正"
        MemoryBasis.EXTERNAL_SOURCE -> "外部来源证据"
        MemoryBasis.RULE_EXTRACTION -> "规则抽取"
        MemoryBasis.MODEL_INFERENCE -> "模型推断（需用户确认）"
    }

    fun defaultValidUntil(memoryType: MemoryType, nowMillis: Long): Long? =
        if (memoryType == MemoryType.EVENT) nowMillis + EVENT_TTL_MILLIS else null

    fun isExpired(fact: MemoryFact, nowMillis: Long): Boolean {
        if (fact.status != MemoryStatus.ACTIVE) return false
        val until = fact.validUntil ?: return false
        return until > 0L && until <= nowMillis
    }

    /** 为新建事实补齐规则版本、可信理由与默认有效期（已有值不覆盖）。 */
    fun withRuleDefaults(fact: MemoryFact, sourceType: String?): MemoryFact = fact.copy(
        ruleVersion = fact.ruleVersion ?: RULE_VERSION,
        ruleReason = fact.ruleReason ?: reasonFor(fact.basis, sourceType),
        validUntil = fact.validUntil ?: defaultValidUntil(fact.memoryType, fact.observedAt),
    )
}
