package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MemoryExtractionSchemaTest {

    @Test
    fun schemaConstantsArePresent() {
        assertThat(MemoryExtractionSchema.SYSTEM_PROMPT).isNotEmpty()
        assertThat(MemoryExtractionSchema.OUTPUT_JSON_SCHEMA).isNotEmpty()
        assertThat(MemoryExtractionSchema.SYSTEM_PROMPT).contains("我哥哥是律师")
        assertThat(MemoryExtractionSchema.SYSTEM_PROMPT).contains("NO_MEMORY")
    }

    @Test
    fun schemaCoversActionsAndTypesButNotModelDeclaredTrust() {
        val schema = MemoryExtractionSchema.OUTPUT_JSON_SCHEMA
        for (action in MemoryAction.entries) {
            assertThat(schema).contains(action.name)
        }
        for (type in MemoryType.entries) {
            assertThat(schema).contains(type.name)
        }
        // B1：模型不得自声明 proposedBy 或证据 role。
        assertThat(schema).doesNotContain("proposedBy")
        assertThat(schema).doesNotContain("USER_STATEMENT")
        assertThat(schema).doesNotContain("USER_EXPLICIT")
    }

    @Test
    fun nameValidatorsAcceptEnumValues() {
        assertThat(MemoryExtractionSchema.isValidAction("ADD")).isTrue()
        assertThat(MemoryExtractionSchema.isValidAction("SUPERSEDE")).isFalse()
        assertThat(MemoryExtractionSchema.isValidMemoryType("FACT")).isTrue()
        assertThat(MemoryExtractionSchema.isValidMemoryType("FAKE")).isFalse()
        assertThat(MemoryExtractionSchema.isValidScope("GLOBAL")).isTrue()
        assertThat(MemoryExtractionSchema.isValidEvidenceRole("USER_STATEMENT")).isTrue()
        assertThat(MemoryExtractionSchema.isValidEvidenceRole("FAKE")).isFalse()
    }
}
