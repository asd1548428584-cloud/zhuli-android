package com.zhuli.assistant.memory

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.memory.MemoryEvidenceRole
import com.zhuli.assistant.core.memory.MemoryScope
import com.zhuli.assistant.core.memory.MemoryType
import com.zhuli.assistant.core.memory.SourceTrust
import org.junit.Test

class MemoryCandidateMapperTest {

    private fun rawCandidate(
        action: String = "ADD",
        value: String = "巷角咖啡",
        evidence: List<MemoryExtractionParser.RawEvidenceRef> = listOf(
            MemoryExtractionParser.RawEvidenceRef(
                sourceId = "src-1",
                sourceSegmentId = null,
                role = "USER_STATEMENT",
                excerpt = "我常去巷角咖啡".repeat(30),
            ),
        ),
        proposedBy: String? = "USER_EXPLICIT",
    ) = MemoryExtractionParser.RawCandidate(
        action = action,
        memoryType = "FACT",
        subjectEntityId = null,
        subjectName = "用户",
        predicate = "常去的咖啡店",
        value = value,
        qualifier = null,
        scope = "GLOBAL",
        scopeRef = null,
        confidence = 0.8,
        evidenceRefs = evidence,
        proposedBy = proposedBy,
    )

    @Test
    fun mapsAllFieldsIntoDomainCandidate() {
        val candidate = MemoryCandidateMapper.toCandidate(
            rawCandidate(),
            sourceId = "src-1",
            sourceTrust = SourceTrust.USER_EXPLICIT,
            now = 1_700_000_000_000L,
        )
        assertThat(candidate.action.name).isEqualTo("ADD")
        assertThat(candidate.memoryType).isEqualTo(MemoryType.FACT)
        assertThat(candidate.predicate).isEqualTo("常去的咖啡店")
        assertThat(candidate.value).isEqualTo("巷角咖啡")
        assertThat(candidate.scope).isEqualTo(MemoryScope.GLOBAL)
        assertThat(candidate.confidence).isEqualTo(0.8)
        assertThat(candidate.rawSourceId).isEqualTo("src-1")
        assertThat(candidate.createdAt).isEqualTo(1_700_000_000_000L)
    }

    @Test
    fun keepsOnlyEvidenceTiedToExtractedSource() {
        val raw = rawCandidate(
            evidence = listOf(
                MemoryExtractionParser.RawEvidenceRef("src-1", null, "USER_STATEMENT", "本地摘录"),
                MemoryExtractionParser.RawEvidenceRef("src-OTHER", null, "EXTERNAL_SOURCE", "别的来源"),
                MemoryExtractionParser.RawEvidenceRef("src-1", "seg-2", "USER_CONFIRMATION", null),
            ),
        )
        val candidate = MemoryCandidateMapper.toCandidate(raw, "src-1", SourceTrust.USER_EXPLICIT, 0L)
        assertThat(candidate.evidenceRefs).hasSize(2)
        assertThat(candidate.evidenceRefs.all { it.sourceId == "src-1" }).isTrue()
        assertThat(candidate.evidenceRefs.any { it.sourceSegmentId == "seg-2" }).isTrue()
    }

    @Test
    fun truncatesEvidenceExcerpt() {
        val candidate = MemoryCandidateMapper.toCandidate(rawCandidate(), "src-1", SourceTrust.USER_EXPLICIT, 0L)
        val excerpt = candidate.evidenceRefs.first().excerpt!!
        assertThat(excerpt.length).isAtMost(MemoryPromptBuilder.EXCERPT_MAX_CHARS + 3)
        assertThat(excerpt).endsWith("…")
    }

    @Test
    fun fallsBackToSourceTrustRoleForInvalidRole() {
        val raw = rawCandidate(
            evidence = listOf(MemoryExtractionParser.RawEvidenceRef("src-1", null, "NOT_A_ROLE", "x")),
        )
        val candidate = MemoryCandidateMapper.toCandidate(raw, "src-1", SourceTrust.EXTERNAL_DATA, 0L)
        assertThat(candidate.evidenceRefs.first().role).isEqualTo(MemoryEvidenceRole.EXTERNAL_SOURCE)
    }

    @Test
    fun ignoresModelDeclaredProposedByAndDerivesFromSource() {
        // B1：模型声明的 proposedBy 被忽略；外部来源一律推导为 EXTERNAL_DATA，不能自称 USER_EXPLICIT。
        val candidate = MemoryCandidateMapper.toCandidate(
            rawCandidate(proposedBy = "USER_EXPLICIT"),
            "src-1",
            SourceTrust.EXTERNAL_DATA,
            0L,
        )
        assertThat(candidate.proposedBy).isEqualTo(SourceTrust.EXTERNAL_DATA)
    }

    @Test
    fun infersUserExplicitWhenUserStatedAndProposedByMissing() {
        val raw = rawCandidate(
            evidence = listOf(MemoryExtractionParser.RawEvidenceRef("src-1", null, "USER_STATEMENT", null)),
            proposedBy = null,
        )
        val candidate = MemoryCandidateMapper.toCandidate(raw, "src-1", SourceTrust.USER_EXPLICIT, 0L)
        assertThat(candidate.proposedBy).isEqualTo(SourceTrust.USER_EXPLICIT)
    }

    @Test
    fun derivesExternalProvenanceForExternalDataWithoutUserEvidence() {
        val raw = rawCandidate(
            evidence = listOf(MemoryExtractionParser.RawEvidenceRef("src-1", null, "USER_STATEMENT", null)),
            proposedBy = null,
        )
        val candidate = MemoryCandidateMapper.toCandidate(raw, "src-1", SourceTrust.EXTERNAL_DATA, 0L)
        assertThat(candidate.proposedBy).isEqualTo(SourceTrust.EXTERNAL_DATA)
        // 关键：即便模型把 role 标成 USER_STATEMENT，外部来源证据角色也被推导为 EXTERNAL_SOURCE。
        assertThat(candidate.evidenceRefs.first().role).isEqualTo(MemoryEvidenceRole.EXTERNAL_SOURCE)
    }

    @Test
    fun dropsEvidenceWithoutSourceId() {
        val raw = rawCandidate(
            evidence = listOf(
                MemoryExtractionParser.RawEvidenceRef("", null, "USER_STATEMENT", "x"),
                MemoryExtractionParser.RawEvidenceRef("src-1", null, "USER_STATEMENT", "y"),
            ),
        )
        val candidate = MemoryCandidateMapper.toCandidate(raw, "src-1", SourceTrust.USER_EXPLICIT, 0L)
        assertThat(candidate.evidenceRefs).hasSize(1)
        assertThat(candidate.evidenceRefs.first().excerpt).isEqualTo("y")
    }
}
