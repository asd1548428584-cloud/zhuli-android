package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryCandidateValidatorTest {

    private val fakeApiKey = "sk-" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4"

    private fun candidate(
        action: MemoryAction = MemoryAction.ADD,
        predicate: String = "职业",
        value: String = "工程师",
        subjectName: String? = MEMORY_USER_SUBJECT,
        confidence: Double = 0.9,
        evidence: List<MemoryEvidenceRef> = listOf(
            MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.USER_STATEMENT),
        ),
        proposedBy: SourceTrust = SourceTrust.USER_EXPLICIT,
        memoryType: MemoryType = MemoryType.FACT,
        qualifier: String? = null,
    ): MemoryCandidate = MemoryCandidate(
        candidateId = "c-1",
        action = action,
        memoryType = memoryType,
        subjectName = subjectName,
        predicate = predicate,
        value = value,
        qualifier = qualifier,
        confidence = confidence,
        evidenceRefs = evidence,
        proposedBy = proposedBy,
    )

    @Test
    fun acceptsUserExplicitFactWithEvidence() {
        val result = MemoryCandidateValidator.validate(candidate(), ValidationContext())
        assertThat(result.isAccepted).isTrue()
        assertThat((result as ValidationResult.Accepted).normalizedCandidate.value).isEqualTo("工程师")
    }

    @Test
    fun rejectsCandidateWithoutEvidence() {
        val result = MemoryCandidateValidator.validate(
            candidate(evidence = emptyList()),
            ValidationContext(),
        )
        assertThat(result).isInstanceOf(ValidationResult.Rejected::class.java)
        assertThat((result as ValidationResult.Rejected).reason).isEqualTo(MemoryRejectReason.NO_EVIDENCE)
    }

    @Test
    fun rejectsEvidenceThatCannotBeTracedBack() {
        val result = MemoryCandidateValidator.validate(
            candidate(),
            ValidationContext(traceableSourceIds = setOf("src-other")),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.EVIDENCE_NOT_TRACEABLE)
    }

    @Test
    fun rejectsAssistantOutputAsSourceOfUserFact() {
        val result = MemoryCandidateValidator.validate(
            candidate(
                evidence = listOf(MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.ASSISTANT_STATEMENT)),
                proposedBy = SourceTrust.ASSISTANT_OUTPUT,
            ),
            ValidationContext(sourceTrust = SourceTrust.ASSISTANT_OUTPUT),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.PROVENANCE_FORBIDDEN)
    }

    @Test
    fun rejectsModelInferenceWithOverconfidentScore() {
        val result = MemoryCandidateValidator.validate(
            candidate(
                confidence = 0.9,
                evidence = listOf(MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.EXTERNAL_SOURCE)),
                proposedBy = SourceTrust.MODEL_INFERENCE,
            ),
            ValidationContext(sourceTrust = SourceTrust.EXTERNAL_DATA),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.INVALID_CONFIDENCE)
    }

    @Test
    fun acceptsModelInferenceWithinConfidenceCap() {
        val result = MemoryCandidateValidator.validate(
            candidate(
                confidence = 0.6,
                evidence = listOf(MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.EXTERNAL_SOURCE)),
                proposedBy = SourceTrust.MODEL_INFERENCE,
            ),
            ValidationContext(sourceTrust = SourceTrust.EXTERNAL_DATA),
        )
        assertThat(result.isAccepted).isTrue()
    }

    @Test
    fun rejectsApiKeyAsMemoryValue() {
        val result = MemoryCandidateValidator.validate(
            candidate(value = "配置密钥是 $fakeApiKey"),
            ValidationContext(),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.SENSITIVE_NOT_MEMORIZED)
    }

    @Test
    fun rejectsVerificationCodeAndBankCardShapes() {
        val code = MemoryCandidateValidator.validate(
            candidate(value = "验证码是 123456"),
            ValidationContext(),
        )
        assertThat((code as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.SENSITIVE_NOT_MEMORIZED)

        val card = MemoryCandidateValidator.validate(
            candidate(value = "卡号 6222020200112233 0031"),
            ValidationContext(),
        )
        assertThat((card as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.SENSITIVE_NOT_MEMORIZED)
    }

    @Test
    fun rejectsChineseMobileNumberAsMemoryValue() {
        val result = MemoryCandidateValidator.validate(
            candidate(predicate = "手机", value = "手机号 13812345678"),
            ValidationContext(),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.SENSITIVE_NOT_MEMORIZED)
    }

    @Test
    fun rejectsBrotherOccupationRecordedAsUser() {
        val result = MemoryCandidateValidator.validate(
            candidate(value = "律师"),
            ValidationContext(originalText = "我哥哥是律师"),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.SUBJECT_MISMATCH)
    }

    @Test
    fun rejectsTombstonedSlotForAutomaticExtraction() {
        val c = candidate()
        val tombstone = MemoryTombstone(
            slotKey = MemoryDeduplicator.slotKey(c),
            kind = MemoryChangeKind.DELETE,
            reason = "用户删除",
            actor = SourceTrust.USER_EXPLICIT,
            createdAt = 1L,
        )
        val result = MemoryCandidateValidator.validate(
            c,
            ValidationContext(tombstones = listOf(tombstone)),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.TOMBSTONED)
    }

    @Test
    fun allowsControlledRestoreWhenUserRestatesAndConfirms() {
        val c = candidate()
        val tombstone = MemoryTombstone(
            slotKey = MemoryDeduplicator.slotKey(c),
            kind = MemoryChangeKind.DELETE,
            reason = "用户删除",
            actor = SourceTrust.USER_EXPLICIT,
            createdAt = 1L,
        )
        val result = MemoryCandidateValidator.validate(
            c,
            ValidationContext(
                tombstones = listOf(tombstone),
                allowUserRestatement = true,
            ),
        )
        assertThat(result.isAccepted).isTrue()
    }

    @Test
    fun rejectsTemporaryArrangementAsLongTermPreference() {
        val result = MemoryCandidateValidator.validate(
            candidate(
                memoryType = MemoryType.PREFERENCE,
                predicate = "偏好",
                value = "喝美式",
            ),
            ValidationContext(originalText = "明天临时来一杯美式"),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.TEMPORARY_NOT_LONG_TERM)
    }

    @Test
    fun acceptsPersistentPreferenceWhenUserSaysAlways() {
        val result = MemoryCandidateValidator.validate(
            candidate(
                memoryType = MemoryType.PREFERENCE,
                predicate = "偏好",
                value = "喝美式",
            ),
            ValidationContext(originalText = "以后都这样，记住我喝美式"),
        )
        assertThat(result.isAccepted).isTrue()
    }

    @Test
    fun rejectsDeleteWithoutUserEvidence() {
        val result = MemoryCandidateValidator.validate(
            candidate(
                action = MemoryAction.DELETE,
                evidence = listOf(MemoryEvidenceRef(sourceId = "src-1", role = MemoryEvidenceRole.EXTERNAL_SOURCE)),
                proposedBy = SourceTrust.EXTERNAL_DATA,
            ),
            ValidationContext(sourceTrust = SourceTrust.EXTERNAL_DATA),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.DELETE_REQUIRES_USER)
    }

    @Test
    fun rejectsUpdateWithoutMatchingActiveFact() {
        val result = MemoryCandidateValidator.validate(
            candidate(action = MemoryAction.UPDATE),
            ValidationContext(existingFacts = emptyList()),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.NO_MATCHING_FACT)
    }

    @Test
    fun acceptsUpdateWhenMatchingActiveFactExists() {
        val existing = MemoryFact(
            id = "f-1",
            memoryType = MemoryType.FACT,
            subjectEntityId = null,
            subjectName = MEMORY_USER_SUBJECT,
            predicate = "职业",
            value = "工程师",
            scope = MemoryScope.GLOBAL,
            status = MemoryStatus.ACTIVE,
            confidence = 0.9,
            basis = MemoryBasis.USER_EXPLICIT,
            observedAt = 1L,
            updatedAt = 1L,
        )
        val result = MemoryCandidateValidator.validate(
            candidate(action = MemoryAction.UPDATE),
            ValidationContext(existingFacts = listOf(existing)),
        )
        assertThat(result.isAccepted).isTrue()
    }

    @Test
    fun rejectsNoMemoryActionAsDeclaredNoMemory() {
        val result = MemoryCandidateValidator.validate(
            candidate(action = MemoryAction.NO_MEMORY),
            ValidationContext(),
        )
        assertThat((result as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.NO_MEMORY_DECLARED)
    }

    @Test
    fun rejectsMissingSubjectPredicateAndValue() {
        val noSubject = MemoryCandidateValidator.validate(
            candidate(subjectName = null).copy(subjectEntityId = null),
            ValidationContext(),
        )
        assertThat((noSubject as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.MISSING_SUBJECT)

        val noPredicate = MemoryCandidateValidator.validate(
            candidate(predicate = "  "),
            ValidationContext(),
        )
        assertThat((noPredicate as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.MISSING_PREDICATE)

        val noValue = MemoryCandidateValidator.validate(
            candidate(value = ""),
            ValidationContext(),
        )
        assertThat((noValue as ValidationResult.Rejected).reason)
            .isEqualTo(MemoryRejectReason.INVALID_VALUE)
    }
}
