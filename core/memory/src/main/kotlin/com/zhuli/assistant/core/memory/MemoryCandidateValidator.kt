package com.zhuli.assistant.core.memory

/**
 * 候选校验器（§7.3“抽取结果落地前由本机验证”、§7.4 防错规则 2/3/8、A4 验收）。
 *
 * 校验顺序（fail-closed，任何一条命中即拒绝）：
 * 1. 动作合法性（NO_MEMORY/REJECT 视为不入库）；
 * 2. 主体/谓词/值完整性；
 * 3. 置信度范围与“无用户证据不得高置信”；
 * 4. 来源证据存在性与可回溯性；
 * 5. 来源信任（助手回答/系统提示词/工具日志/模型生成文本不能直接成为用户事实来源）；
 * 6. 敏感值禁入长期记忆；
 * 7. 主体归属（我哥哥是律师 ≠ 用户是律师）；
 * 8. 墓碑（自动抽取不能悄悄复活）；
 * 9. 单次临时安排不得默认为长期偏好；
 * 10. DELETE 必须有用户证据；
 * 11. UPDATE/MERGE/CONFLICT/DELETE 必须命中现有 ACTIVE 事实槽位。
 */
object MemoryCandidateValidator {

    /** 无用户证据的候选置信度上限（模型推断不得高置信）。 */
    const val MAX_MODEL_CONFIDENCE: Double = 0.7

    private val USER_EVIDENCE_ROLES = setOf(
        MemoryEvidenceRole.USER_STATEMENT,
        MemoryEvidenceRole.USER_CONFIRMATION,
        MemoryEvidenceRole.USER_CORRECTION,
    )

    /** 不能单独支撑用户事实的证据角色。 */
    private val FORBIDDEN_EVIDENCE_ROLES = setOf(
        MemoryEvidenceRole.ASSISTANT_STATEMENT,
        MemoryEvidenceRole.SYSTEM_PROMPT,
        MemoryEvidenceRole.TOOL_LOG,
        MemoryEvidenceRole.MODEL_INFERENCE,
    )

    private val TEMPORAL_HINTS = Regex("明天|今天|今晚|这次|临时|一下|本周|这周|下周|待会儿|稍后|马上|现在|今晚|日内")

    private val PERSISTENT_HINTS = Regex("以后|一直|每次|记住|总是|通常|长期|永久|今后|日常|习惯|一贯|平常|都这样|按这个方式")

    private val PREFERENCE_PREDICATES = setOf("偏好", "喜欢", "习惯", "常用", "默认", "风格", "口味", "称呼", "作息")

    private fun List<MemoryEvidenceRef>.hasUserEvidence(): Boolean = any { it.role in USER_EVIDENCE_ROLES }

    fun validate(candidate: MemoryCandidate, context: ValidationContext): ValidationResult {
        // 1. 动作合法性
        when (candidate.action) {
            MemoryAction.NO_MEMORY -> return reject(MemoryRejectReason.NO_MEMORY_DECLARED, "模型声明不形成记忆")
            MemoryAction.REJECT -> return reject(MemoryRejectReason.LOW_VALUE, "模型声明候选无价值")
            else -> Unit
        }

        // 2. 完整性
        if ((candidate.subjectEntityId == null || candidate.subjectEntityId.isBlank()) &&
            (candidate.subjectName == null || candidate.subjectName.isBlank())
        ) {
            return reject(MemoryRejectReason.MISSING_SUBJECT)
        }
        if (candidate.predicate.isBlank()) return reject(MemoryRejectReason.MISSING_PREDICATE)
        if (candidate.value.isBlank()) return reject(MemoryRejectReason.INVALID_VALUE)

        // 3. 置信度
        if (candidate.confidence < 0.0 || candidate.confidence > 1.0) {
            return reject(MemoryRejectReason.INVALID_CONFIDENCE, "confidence=${candidate.confidence} 不在 0..1")
        }

        // 4. 来源证据存在性与可回溯性
        if (candidate.evidenceRefs.isEmpty()) return reject(MemoryRejectReason.NO_EVIDENCE)
        if (candidate.evidenceRefs.any { it.sourceId.isBlank() }) return reject(MemoryRejectReason.NO_EVIDENCE)
        if (context.traceableSourceIds.isNotEmpty() &&
            candidate.evidenceRefs.any { it.sourceId !in context.traceableSourceIds }
        ) {
            return reject(MemoryRejectReason.EVIDENCE_NOT_TRACEABLE, "证据来源不在可回溯集合内")
        }

        val userEvidence = candidate.evidenceRefs.hasUserEvidence()
        if (candidate.action == MemoryAction.DELETE && !userEvidence) {
            return reject(MemoryRejectReason.DELETE_REQUIRES_USER, "删除必须由用户明确提出/确认")
        }

        // 5. 来源信任：助手回答/系统提示词/工具日志/模型生成文本不能直接成为用户事实来源。
        //    模型基于外部来源的推断允许，但置信度受上限约束（见上）。
        if (!userEvidence) {
            val allForbidden = candidate.evidenceRefs.all { it.role in FORBIDDEN_EVIDENCE_ROLES }
            val untrustedSource = candidate.proposedBy == SourceTrust.ASSISTANT_OUTPUT ||
                context.sourceTrust == SourceTrust.ASSISTANT_OUTPUT ||
                context.sourceTrust == SourceTrust.SYSTEM_PROMPT ||
                context.sourceTrust == SourceTrust.TOOL_OUTPUT
            if (allForbidden || untrustedSource) {
                return reject(
                    MemoryRejectReason.PROVENANCE_FORBIDDEN,
                    "助手回答/系统提示词/工具日志/模型生成文本不能直接成为用户事实来源",
                )
            }
            if (candidate.confidence > MAX_MODEL_CONFIDENCE) {
                return reject(MemoryRejectReason.INVALID_CONFIDENCE, "无用户证据的候选置信度不得超过 $MAX_MODEL_CONFIDENCE")
            }
        }

        // 6. 敏感值
        val sensitive = SensitiveMemoryPolicy.sensitiveFields(candidate)
        if (sensitive.isNotEmpty()) {
            return reject(MemoryRejectReason.SENSITIVE_NOT_MEMORIZED, "敏感字段: ${sensitive.joinToString()}")
        }

        // 7. 主体归属
        val subjectVerdict = SubjectGuard.validate(
            candidate.subjectName,
            candidate.predicate,
            candidate.value,
            context.originalText,
        )
        if (subjectVerdict.status == SubjectGuard.SubjectStatus.SUBJECT_IS_OTHER_PERSON) {
            return reject(MemoryRejectReason.SUBJECT_MISMATCH, subjectVerdict.message)
        }

        // 8. 墓碑
        val key = MemoryDeduplicator.slotKey(candidate)
        val tombstone = context.tombstones.firstOrNull { it.slotKey == key }
        if (tombstone != null) {
            val canRestore = userEvidence && context.allowUserRestatement
            if (!canRestore) {
                return reject(MemoryRejectReason.TOMBSTONED, "槽位已被 ${tombstone.kind} 墓碑化，需用户确认后恢复")
            }
        }

        // 9. 单次临时安排不应默认为长期偏好
        val isPreferenceLike = candidate.memoryType == MemoryType.PREFERENCE ||
            candidate.predicate in PREFERENCE_PREDICATES
        if (candidate.action == MemoryAction.ADD && isPreferenceLike &&
            !context.allowTemporaryAsPreference && context.originalText != null
        ) {
            val text = context.originalText
            if (TEMPORAL_HINTS.containsMatchIn(text) && !PERSISTENT_HINTS.containsMatchIn(text)) {
                return reject(MemoryRejectReason.TEMPORARY_NOT_LONG_TERM, "单次临时安排不得默认为长期偏好")
            }
        }

        // 10. DELETE 必须有用户证据
        if (candidate.action == MemoryAction.DELETE && !userEvidence) {
            return reject(MemoryRejectReason.DELETE_REQUIRES_USER, "删除必须由用户明确提出/确认")
        }

        // 11. UPDATE/MERGE/CONFLICT/DELETE 必须命中现有 ACTIVE 事实
        if (candidate.action != MemoryAction.ADD) {
            val matched = context.existingFacts.firstOrNull {
                it.status == MemoryStatus.ACTIVE && MemoryDeduplicator.slotKey(it) == key
            }
            if (matched == null) return reject(MemoryRejectReason.NO_MATCHING_FACT, "槽位 $key 无 ACTIVE 事实可更新/删除")
        }

        return ValidationResult.Accepted(normalized(candidate))
    }

    private fun normalized(candidate: MemoryCandidate): MemoryCandidate = candidate.copy(
        subjectName = candidate.subjectName?.trim(),
        predicate = candidate.predicate.trim(),
        value = candidate.value.trim(),
        qualifier = candidate.qualifier?.trim(),
    )

    private fun reject(reason: MemoryRejectReason, detail: String = ""): ValidationResult =
        ValidationResult.Rejected(reason, detail)
}
