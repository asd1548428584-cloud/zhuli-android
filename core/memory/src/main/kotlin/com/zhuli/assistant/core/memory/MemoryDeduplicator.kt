package com.zhuli.assistant.core.memory

/**
 * 去重与强化（§7.4 防错规则 4：多条通知重复出现不代表独立证据；按来源独立键去重）。
 *
 * 槽位键 = 主体 + 谓词 + 限定符 + 作用域；独立证据键 = 来源 ID（同一来源重复出现不累加）。
 */
object MemoryDeduplicator {

    /** 动作优先级：合并重复候选时保留更强意图。 */
    private val ACTION_PRIORITY: Map<MemoryAction, Int> = mapOf(
        MemoryAction.ADD to 5,
        MemoryAction.UPDATE to 4,
        MemoryAction.MERGE to 3,
        MemoryAction.CONFLICT to 2,
        MemoryAction.DELETE to 1,
        MemoryAction.REJECT to 0,
        MemoryAction.NO_MEMORY to -1,
    )

    /** 来源信任优先级：合并后取最可信的提出者。 */
    private val TRUST_PRIORITY: Map<SourceTrust, Int> = mapOf(
        SourceTrust.USER_EXPLICIT to 6,
        SourceTrust.USER_CONFIRMED to 5,
        SourceTrust.RULE_EXTRACTION to 4,
        SourceTrust.EXTERNAL_DATA to 3,
        SourceTrust.MODEL_INFERENCE to 2,
        SourceTrust.TOOL_OUTPUT to 1,
        SourceTrust.ASSISTANT_OUTPUT to 0,
        SourceTrust.SYSTEM_PROMPT to -1,
    )

    /**
     * 生成事实槽位键。相同键 = 同一事实槽位（更新/冲突/去重的依据）。
     * 主体为空时按用户本人处理，保证候选与事实的键一致。
     */
    fun slotKey(
        subject: String?,
        predicate: String,
        qualifier: String?,
        scope: MemoryScope,
        scopeRef: String?,
    ): String {
        val subjectPart = subject?.trim()?.takeIf { it.isNotBlank() } ?: MEMORY_USER_SUBJECT
        val predicatePart = predicate.trim()
        val qualifierPart = qualifier?.trim()?.takeIf { it.isNotBlank() } ?: ""
        return "$subjectPart|$predicatePart|$qualifierPart|${scope.scopeKey}:${scopeRef?.takeIf { it.isNotBlank() } ?: ""}"
    }

    fun slotKey(candidate: MemoryCandidate): String =
        slotKey(candidate.subjectEntityId ?: candidate.subjectName, candidate.predicate, candidate.qualifier, candidate.scope, candidate.scopeRef)

    fun slotKey(fact: MemoryFact): String =
        slotKey(fact.subjectEntityId ?: fact.subjectName, fact.predicate, fact.qualifier, fact.scope, fact.scopeRef)

    /** 独立证据键：同一来源（sourceId）无论重复出现多少次，都只算一份独立证据。 */
    fun evidenceIndependentKey(ref: MemoryEvidenceRef): String = ref.sourceId

    /** 一批证据引用的独立来源键集合。 */
    fun evidenceIndependentKeys(refs: List<MemoryEvidenceRef>): Set<String> = refs.map { evidenceIndependentKey(it) }.toSet()

    /** 独立证据计数（去重后的来源数）。 */
    fun independentEvidenceCount(refs: List<MemoryEvidenceRef>): Int = evidenceIndependentKeys(refs).size

    /** 两条证据是否来自同一独立来源。 */
    fun sameIndependentEvidence(a: MemoryEvidenceRef, b: MemoryEvidenceRef): Boolean =
        evidenceIndependentKey(a) == evidenceIndependentKey(b)

    /**
     * 合并两批证据：按独立来源键去重，保留首次出现的引用（顺序稳定）。
     * 相同文本在多个来源命中时不会累加独立证据。
     */
    fun mergeEvidence(existing: List<MemoryEvidenceRef>, incoming: List<MemoryEvidenceRef>): List<MemoryEvidenceRef> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<MemoryEvidenceRef>()
        for (ref in existing + incoming) {
            if (seen.add(evidenceIndependentKey(ref))) out.add(ref)
        }
        return out
    }

    /**
     * 合并同一槽位的重复候选：
     * - 动作取优先级最高者；
     * - 置信度取最大（保守：重复来源不自动放大，但也不低于任一来源）；
     * - 证据按独立来源键合并；
     * - 主体/作用域取首个非空；
     * - createdAt 取最早。
     */
    fun mergeCandidates(candidates: List<MemoryCandidate>): List<MemoryCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val groups = LinkedHashMap<String, MutableList<MemoryCandidate>>()
        for (candidate in candidates) {
            groups.getOrPut(slotKey(candidate)) { ArrayList() }.add(candidate)
        }
        return groups.values.map { mergeGroup(it) }
    }

    private fun mergeGroup(group: List<MemoryCandidate>): MemoryCandidate {
        val representative = group.maxByOrNull { ACTION_PRIORITY[it.action]!! }!!
        val mergedEvidence = group.flatMap { it.evidenceRefs }.let { mergeEvidence(emptyList(), it) }
        val proposedBy = group.maxByOrNull { TRUST_PRIORITY[it.proposedBy]!! }!!.proposedBy
        return representative.copy(
            confidence = group.maxOf { it.confidence },
            evidenceRefs = mergedEvidence,
            proposedBy = proposedBy,
            createdAt = group.minOf { it.createdAt },
            subjectEntityId = group.firstNotNullOfOrNull { it.subjectEntityId },
            subjectName = group.firstNotNullOfOrNull { it.subjectName?.takeIf { s -> s.isNotBlank() } },
            scopeRef = group.firstNotNullOfOrNull { it.scopeRef?.takeIf { s -> s.isNotBlank() } },
        )
    }

    /**
     * 强化：新增 [addedIndependentCount] 份独立证据后，置信度小幅上调（上限 1.0），
     * revision +1，updatedAt 更新。不改变槽位键与状态。
     */
    fun reinforce(fact: MemoryFact, addedIndependentCount: Int, now: Long): MemoryFact {
        if (addedIndependentCount <= 0) return fact
        val boosted = (fact.confidence + 0.05 * addedIndependentCount).coerceAtMost(1.0)
        return fact.copy(confidence = boosted, revision = fact.revision + 1, updatedAt = now)
    }

    /** 两个事实是否同一槽位（用于冲突/更新匹配）。 */
    fun sameSlot(a: MemoryFact, b: MemoryFact): Boolean = slotKey(a) == slotKey(b)
}
