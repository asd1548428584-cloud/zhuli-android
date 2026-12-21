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
    fun schemaCoversAllActionsAndEvidenceRoles() {
        val schema = MemoryExtractionSchema.OUTPUT_JSON_SCHEMA
        for (action in MemoryAction.entries) {
            assertThat(schema).contains(action.name)
        }
        for (role in MemoryEvidenceRole.entries) {
            assertThat(schema).contains(role.name)
        }
        for (type in MemoryType.entries) {
            assertThat(schema).contains(type.name)
        }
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
