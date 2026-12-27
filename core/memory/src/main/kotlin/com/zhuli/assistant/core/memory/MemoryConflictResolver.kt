package com.zhuli.assistant.core.memory

/**
 * 冲突裁决 / 归约器（§7.4 规则 5/7、A4 验收：冲突不能直接覆盖；用户纠正产生修订记录）。
 *
 * 输入：现有 ACTIVE 事实 + 新候选 + 可选用户裁决。
 * 输出：计划动作（新增 / 旧 SUPERSEDED+新 revision / 冲突待定 / 删除+墓碑 / 无动作）。
 *
 * 硬规则：
 * - 用户明确纠正 → 旧值 SUPERSEDED，保留 revision 链，新值 ACTIVE；
 * - 模型推断与旧 ACTIVE 冲突且用户未裁决 → CONFLICT_PENDING_USER，绝不覆盖；
 * - DELETE 产生墓碑，之后自动抽取不能复活（由校验器 TOMBSTONED 兜底）；
 * - 无来源证据的候选不能成为 ACTIVE。
 */
object MemoryConflictResolver {

    enum class UserDecision {
        ACCEPT_NEW,
        KEEP_OLD,
        MERGE_BOTH,
    }

    data class Input(
        val existing: List<MemoryFact>,
        val candidate: MemoryCandidate,
        val tombstones: List<MemoryTombstone> = emptyList(),
        val userDecision: UserDecision? = null,
        val now: Long = 0L,
    )

    sealed class Resolution {
        data class AddNew(val fact: MemoryFact) : Resolution()

        data class UpdateExisting(
            val superseded: MemoryFact,
            val newFact: MemoryFact,
            val revision: MemoryRevision,
        ) : Resolution()

        data class ConflictPending(val candidate: MemoryCandidate, val conflicting: MemoryFact) : Resolution()

        data class Delete(val fact: MemoryFact, val tombstone: MemoryTombstone) : Resolution()

        data class Noop(val reason: String) : Resolution()
    }

    private val USER_EVIDENCE_ROLES = setOf(
        MemoryEvidenceRole.USER_STATEMENT,
        MemoryEvidenceRole.USER_CONFIRMATION,
        MemoryEvidenceRole.USER_CORRECTION,
    )

    private fun List<MemoryEvidenceRef>.hasUserEvidence(): Boolean = any { it.role in USER_EVIDENCE_ROLES }

    fun resolve(input: Input): Resolution {
        val candidate = input.candidate
        if (candidate.evidenceRefs.isEmpty()) {
            return Resolution.Noop("NO_EVIDENCE: 无来源证据不能成为 ACTIVE")
        }

        // DELETE：删除建议 → 墓碑（已有墓碑则不重复删除）
        if (candidate.action == MemoryAction.DELETE) {
            val target = input.existing.firstOrNull {
                it.status == MemoryStatus.ACTIVE && MemoryDeduplicator.slotKey(it) == MemoryDeduplicator.slotKey(candidate)
            }
            if (target == null) return Resolution.Noop("NO_TARGET: 无可删除的 ACTIVE 事实")
            if (input.tombstones.any { it.slotKey == MemoryDeduplicator.slotKey(target) }) {
                return Resolution.Noop("ALREADY_TOMBSTONED: 槽位已墓碑化")
            }
            val tombstone = MemoryTombstone(
                slotKey = MemoryDeduplicator.slotKey(target),
                kind = MemoryChangeKind.DELETE,
                reason = candidate.value.ifBlank { "用户删除" },
                actor = if (candidate.evidenceRefs.hasUserEvidence()) SourceTrust.USER_EXPLICIT else candidate.proposedBy,
                createdAt = input.now,
            )
            return Resolution.Delete(target, tombstone)
        }

        val key = MemoryDeduplicator.slotKey(candidate)
        val existingActive = input.existing.firstOrNull {
            it.status == MemoryStatus.ACTIVE && MemoryDeduplicator.slotKey(it) == key
        }

        // 无匹配 ACTIVE：新增（CONFLICT 无基可冲突）
        if (existingActive == null) {
            return when (candidate.action) {
                MemoryAction.CONFLICT -> Resolution.Noop("NO_BASE: CONFLICT 无既有事实可冲突")
                else -> Resolution.AddNew(toFact(candidate, input.now))
            }
        }

        val sameValue = existingActive.value.trim() == candidate.value.trim()
        if (sameValue) {
            return Resolution.Noop("DUPLICATE: 值与既有 ACTIVE 事实一致，由去重器强化证据")
        }

        // 用户裁决优先
        when (input.userDecision) {
            UserDecision.KEEP_OLD -> return Resolution.Noop("USER_KEEPS_OLD: 用户选择保留旧值")
            UserDecision.MERGE_BOTH -> {
                val merged = mergeValues(existingActive, candidate)
                return buildUpdate(candidate, existingActive, merged, input, isUser = true)
            }
            else -> Unit
        }

        // 用户明确纠正/确认 → 旧值 SUPERSEDED，保留 revision 链
        val isUserCorrection = candidate.evidenceRefs.any { it.role == MemoryEvidenceRole.USER_CORRECTION } ||
            candidate.proposedBy == SourceTrust.USER_EXPLICIT && candidate.evidenceRefs.hasUserEvidence()
        if (isUserCorrection || input.userDecision == UserDecision.ACCEPT_NEW) {
            return buildUpdate(candidate, existingActive, candidate.value, input, isUser = isUserCorrection)
        }

        // P4-4：规则可自动判定的情形不打扰用户，也不覆盖用户确认过的事实：
        // 1) 模型推断 vs 用户明确/确认/纠正过的事实 → 自动保留用户事实；
        // 2) 新候选置信度明显低于旧值（差 ≥ 0.2）→ 自动保留旧值。
        val userBasis = existingActive.basis == MemoryBasis.USER_EXPLICIT ||
            existingActive.basis == MemoryBasis.USER_CONFIRMED ||
            existingActive.basis == MemoryBasis.USER_CORRECTION
        if (candidate.proposedBy == SourceTrust.MODEL_INFERENCE && userBasis) {
            return Resolution.Noop("AUTO_KEEP_USER_FACT: 模型推断不覆盖用户明确/确认过的事实")
        }
        if (candidate.confidence + AUTO_KEEP_CONFIDENCE_GAP <= existingActive.confidence) {
            return Resolution.Noop("AUTO_LOW_CONFIDENCE_KEEP_OLD: 新候选置信度明显低于既有事实，自动保留旧值")
        }

        // 其余模型推断/外部来源与旧 ACTIVE 冲突 → 待定，绝不自动覆盖
        return Resolution.ConflictPending(candidate, existingActive)
    }

    /** 新候选置信度比旧值低这么多（含）时自动保留旧值（规则可判定，不进入待确认）。 */
    const val AUTO_KEEP_CONFIDENCE_GAP: Double = 0.2

    private fun buildUpdate(
        candidate: MemoryCandidate,
        oldFact: MemoryFact,
        newValue: String,
        input: Input,
        isUser: Boolean,
    ): Resolution.UpdateExisting {
        val newRevisionNo = oldFact.revision + 1
        val basis = if (isUser) {
            MemoryBasis.USER_CORRECTION
        } else {
            basisFor(candidate)
        }
        val newFact = MemoryFact(
            id = "${oldFact.id}::r$newRevisionNo",
            memoryType = candidate.memoryType,
            subjectEntityId = candidate.subjectEntityId ?: oldFact.subjectEntityId,
            subjectName = candidate.subjectName ?: oldFact.subjectName,
            predicate = candidate.predicate.trim(),
            qualifier = candidate.qualifier?.trim(),
            value = newValue.trim(),
            scope = candidate.scope,
            scopeRef = candidate.scopeRef,
            status = MemoryStatus.ACTIVE,
            confidence = candidate.confidence,
            basis = basis,
            validFrom = input.now,
            validUntil = if (candidate.action == MemoryAction.UPDATE) oldFact.validUntil else
                MemoryGovernancePolicy.defaultValidUntil(candidate.memoryType, input.now),
            observedAt = input.now,
            updatedAt = input.now,
            revision = newRevisionNo,
            ruleVersion = MemoryGovernancePolicy.RULE_VERSION,
            ruleReason = if (isUser) "用户纠正/确认" else "新证据更新",
        )
        val revision = MemoryRevisionPlanner.planRevision(
            memoryId = oldFact.id,
            revisionNo = newRevisionNo,
            changeKind = MemoryChangeKind.SUPERSEDE,
            beforeFact = oldFact,
            afterFact = newFact,
            reason = if (isUser) "用户纠正/确认" else "新证据更新",
            actor = if (isUser) SourceTrust.USER_EXPLICIT else candidate.proposedBy,
            sourceId = candidate.rawSourceId,
            now = input.now,
        )
        val superseded = oldFact.copy(status = MemoryStatus.SUPERSEDED, updatedAt = input.now)
        return Resolution.UpdateExisting(superseded, newFact, revision)
    }

    private fun toFact(candidate: MemoryCandidate, now: Long): MemoryFact = MemoryFact(
        id = candidate.candidateId,
        memoryType = candidate.memoryType,
        subjectEntityId = candidate.subjectEntityId,
        subjectName = candidate.subjectName,
        predicate = candidate.predicate.trim(),
        qualifier = candidate.qualifier?.trim(),
        value = candidate.value.trim(),
        scope = candidate.scope,
        scopeRef = candidate.scopeRef,
        status = MemoryStatus.ACTIVE,
        confidence = candidate.confidence,
        basis = basisFor(candidate),
        validFrom = now,
        validUntil = MemoryGovernancePolicy.defaultValidUntil(candidate.memoryType, now),
        observedAt = now,
        updatedAt = now,
        revision = 1,
        ruleVersion = MemoryGovernancePolicy.RULE_VERSION,
        ruleReason = MemoryGovernancePolicy.reasonFor(basisFor(candidate), null),
    )

    private fun basisFor(candidate: MemoryCandidate): MemoryBasis = when (candidate.proposedBy) {
        SourceTrust.USER_EXPLICIT -> MemoryBasis.USER_EXPLICIT
        SourceTrust.USER_CONFIRMED -> MemoryBasis.USER_CONFIRMED
        SourceTrust.EXTERNAL_DATA -> MemoryBasis.EXTERNAL_SOURCE
        SourceTrust.RULE_EXTRACTION -> MemoryBasis.RULE_EXTRACTION
        else -> MemoryBasis.MODEL_INFERENCE
    }

    private fun mergeValues(old: MemoryFact, candidate: MemoryCandidate): String {
        val oldV = old.value.trim()
        val newV = candidate.value.trim()
        return if (oldV == newV) oldV else "$oldV / $newV"
    }
}

/** [MemoryConflictResolver] 的别名入口（归约器语义）。 */
object MemoryReducer {
    fun reduce(input: MemoryConflictResolver.Input): MemoryConflictResolver.Resolution =
        MemoryConflictResolver.resolve(input)
}
