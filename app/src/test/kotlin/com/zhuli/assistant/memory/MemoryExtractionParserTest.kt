package com.zhuli.assistant.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryExtractionParserTest {

    private val validCandidateJson = """
        {
          "candidates": [
            {
              "action": "ADD",
              "memoryType": "FACT",
              "subjectName": "用户",
              "predicate": "常去的咖啡店",
              "value": "巷角咖啡",
              "qualifier": null,
              "scope": "GLOBAL",
              "scopeRef": null,
              "confidence": 0.8,
              "evidenceRefs": [
                {
                  "sourceId": "src-1",
                  "role": "USER_STATEMENT",
                  "excerpt": "我常去巷角咖啡"
                }
              ],
              "proposedBy": "USER_EXPLICIT"
            }
          ]
        }
        """

    @Test
    fun parsesValidCandidatesArray() {
        val result = MemoryExtractionParser.parse(validCandidateJson)
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Ok::class.java)
        val ok = result as MemoryExtractionParser.ParseResult.Ok
        assertThat(ok.candidates).hasSize(1)
        val raw = ok.candidates.first()
        assertThat(raw.action).isEqualTo("ADD")
        assertThat(raw.predicate).isEqualTo("常去的咖啡店")
        assertThat(raw.confidence).isEqualTo(0.8)
        assertThat(raw.evidenceRefs).hasSize(1)
        assertThat(raw.evidenceRefs.first().sourceId).isEqualTo("src-1")
    }

    @Test
    fun stripsMarkdownCodeFence() {
        val fenced = "```json\n$validCandidateJson\n```"
        val result = MemoryExtractionParser.parse(fenced)
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Ok::class.java)
    }

    @Test
    fun rejectsUnknownAction() {
        val json = validCandidateJson.replace("\"ADD\"", "\"SUMMARIZE\"")
        val result = MemoryExtractionParser.parse(json)
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Failed::class.java)
        assertThat((result as MemoryExtractionParser.ParseResult.Failed).code)
            .isEqualTo(MemoryExtractionParser.CODE_INVALID_MODEL_OUTPUT)
    }

    @Test
    fun rejectsMalformedJson() {
        val result = MemoryExtractionParser.parse("{ candidates: oops }")
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Failed::class.java)
    }

    @Test
    fun rejectsMissingCandidatesArray() {
        val result = MemoryExtractionParser.parse("{}")
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Failed::class.java)
    }

    @Test
    fun rejectsEmptyCandidatesArray() {
        val result = MemoryExtractionParser.parse("{\"candidates\": []}")
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Failed::class.java)
    }

    @Test
    fun rejectsInvalidConfidence() {
        val json = validCandidateJson.replace("0.8", "2.5")
        val result = MemoryExtractionParser.parse(json)
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Failed::class.java)
    }

    @Test
    fun rejectsInvalidMemoryType() {
        val json = validCandidateJson.replace("\"FACT\"", "\"GUess\"")
        val result = MemoryExtractionParser.parse(json)
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Failed::class.java)
    }

    @Test
    fun rejectsBlankPredicateOrValue() {
        val json = validCandidateJson.replace("常去的咖啡店", "  ")
        val result = MemoryExtractionParser.parse(json)
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Failed::class.java)
    }

    @Test
    fun acceptsMissingEvidenceRefsAndDefaultsScope() {
        val json = """
            {"candidates": [{"action": "ADD", "memoryType": "PREFERENCE",
              "predicate": "口味", "value": "微辣", "confidence": 0.5}]}
        """.trimIndent()
        val result = MemoryExtractionParser.parse(json)
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Ok::class.java)
        val raw = (result as MemoryExtractionParser.ParseResult.Ok).candidates.first()
        assertThat(raw.evidenceRefs).isEmpty()
        assertThat(raw.scope).isEqualTo("GLOBAL")
    }

    @Test
    fun rejectsInvalidEvidenceRole() {
        val json = validCandidateJson.replace("USER_STATEMENT", "VOICE_FROM_MARS")
        val result = MemoryExtractionParser.parse(json)
        assertThat(result).isInstanceOf(MemoryExtractionParser.ParseResult.Failed::class.java)
    }

    @Test
    fun stripCodeFenceReturnsNullForBlankContent() {
        assertThat(MemoryExtractionParser.stripCodeFence("   ")).isNull()
        assertThat(MemoryExtractionParser.stripCodeFence("```")).isNull()
    }

    @Test
    fun parseEvidenceReadsEncodedRefs() {
        val refs = MemoryExtractionParser.parseEvidenceRefs(
            "[{\"sourceId\":\"src-9\",\"role\":\"USER_STATEMENT\",\"excerpt\":\"我常去巷角咖啡\"}]",
        )
        assertThat(refs).hasSize(1)
        assertThat(refs.first().sourceId).isEqualTo("src-9")
        assertThat(refs.first().role.name).isEqualTo("USER_STATEMENT")
        assertThat(MemoryExtractionParser.parseEvidenceRefs(null)).isEmpty()
        assertThat(MemoryExtractionParser.parseEvidenceRefs("not-json")).isEmpty()
    }
}
