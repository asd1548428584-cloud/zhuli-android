package com.zhuli.assistant.core.memory

/**
 * 来源失效→记忆级联策略（验收 A20）。
 *
 * 纯 JVM 规则：当一条记忆的全部证据来源都失效（被删除/撤回/链接失效）时，
 * 决定该记忆是保留（KEEP）还是打墓碑（TOMBSTONE）。
 *
 * 保守、安全原则：
 * - 证据尚在（allEvidenceSourcesGone == false）→ 永远 KEEP。
 * - 证据全失效时，仅“用户本人事实”（用户明确陈述/确认/纠正）→ KEEP，
 *   因为该事实属于用户本人、不因外部来源消失而被删除。
 * - 其它依据（外部来源/模型推断/规则抽取等）→ TOMBSTONE（软删除，保留修订链，不物理删）。
 */
enum class EvidenceCascadeAction {
    /** 保留记忆。 */
    KEEP,
    /** 打墓碑（软删除），保留修订链，不物理删除。 */
    TOMBSTONE,
}

/**
 * 数据层接线用的事实证据描述（验收 A20）。
 *
 * @param factId 事实唯一标识。
 * @param basis 该事实的记忆依据。
 * @param evidenceSourceIds 支撑该事实的证据来源 ID 集合。
 */
data class FactEvidence(
    val factId: String,
    val basis: MemoryBasis,
    val evidenceSourceIds: Set<String>,
)

object MemoryEvidenceCascadePolicy {

    /** 属于“用户本人事实”的依据：由用户本人提供，不随外部来源消失而删除。 */
    private val USER_OWNED_BASES = setOf(
        MemoryBasis.USER_EXPLICIT,
        MemoryBasis.USER_CONFIRMED,
        MemoryBasis.USER_CORRECTION,
    )

    /**
     * 决策：给定记忆依据与“全部证据来源是否均已消失”，返回级联动作。
     *
     * @param basis 记忆依据类型。
     * @param allEvidenceSourcesGone 该记忆的全部证据来源是否都已失效。
     */
    fun decide(basis: MemoryBasis, allEvidenceSourcesGone: Boolean): EvidenceCascadeAction {
        if (!allEvidenceSourcesGone) return EvidenceCascadeAction.KEEP
        return if (basis in USER_OWNED_BASES) {
            EvidenceCascadeAction.KEEP
        } else {
            EvidenceCascadeAction.TOMBSTONE
        }
    }

    /**
     * 批量选择需要打墓碑的事实（数据层接线辅助，验收 A20）。
     *
     * 对每个事实：仅当其证据来源非空、且全部证据来源都已失效（⊆ [goneSourceIds]）时，
     * 以 [decide] 判定；判定为 [EvidenceCascadeAction.TOMBSTONE] 的收集其 factId。
     * 证据来源为空的事实不处理（不墓碑，避免误删无证据的旧数据）。
     *
     * @param facts 待判定的事实证据列表。
     * @param goneSourceIds 已失效的来源 ID 集合。
     * @return 需要打墓碑的 factId，按输入顺序返回。
     */
    fun selectFactsToTombstone(
        facts: List<FactEvidence>,
        goneSourceIds: Set<String>,
    ): List<String> = facts
        .filter { fact ->
            fact.evidenceSourceIds.isNotEmpty() &&
                goneSourceIds.containsAll(fact.evidenceSourceIds) &&
                decide(fact.basis, allEvidenceSourcesGone = true) == EvidenceCascadeAction.TOMBSTONE
        }
        .map { it.factId }

    /** 返回给定动作的中文说明，便于日志/诊断。 */
    fun rationale(action: EvidenceCascadeAction): String = when (action) {
        EvidenceCascadeAction.KEEP ->
            "证据来源仍然存在，或该事实属于用户本人（明确陈述/确认/纠正），予以保留。"
        EvidenceCascadeAction.TOMBSTONE ->
            "证据来源已全部失效且该事实非用户本人所有，打墓碑软删除并保留修订链，不做物理删除。"
    }
}