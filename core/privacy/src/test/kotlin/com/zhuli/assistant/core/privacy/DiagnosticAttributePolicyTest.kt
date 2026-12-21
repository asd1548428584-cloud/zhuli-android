package com.zhuli.assistant.core.privacy

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DiagnosticAttributePolicyTest {
    @Test
    fun keepsOnlyNonSensitiveShortMetadata() {
        val sanitized = DiagnosticAttributePolicy.sanitize(
            mapOf(
                "count" to "3",
                "owner" to "core.appearance",
                "schema" to "2",
                "outcome" to "OK",
            ),
        )
        assertThat(sanitized).containsExactly(
            "count", "3",
            "owner", "core.appearance",
            "schema", "2",
            "outcome", "OK",
        )
    }

    @Test
    fun dropsContentBearingKeysEvenIfValueLooksHarmless() {
        val sanitized = DiagnosticAttributePolicy.sanitize(
            mapOf(
                "title" to "hello",
                "body" to "hello",
                "message" to "hello",
                "apiKey" to "hello",
                "userQuery" to "hello",
                "prompt" to "hello",
                "count" to "1",
            ),
        )
        assertThat(sanitized).containsExactly("count", "1")
    }

    @Test
    fun dropsSecretShapedValueUnderAllowedKey() {
        val secret = "sk-" + "Z".repeat(32)
        val sanitized = DiagnosticAttributePolicy.sanitize(mapOf("stage" to secret))
        assertThat(sanitized).isEmpty()
        assertThat(sanitized.toString()).doesNotContain(secret)
    }

    @Test
    fun dropsValuesThatCouldCarryFreeText() {
        val sanitized = DiagnosticAttributePolicy.sanitize(
            mapOf(
                "stage" to "密码是 123456",
                "count" to "1",
                "unsafe" to "a b c",
            ),
        )
        assertThat(sanitized).containsExactly("count", "1")
    }

    @Test
    fun capsAttributeCount() {
        val input = (1..40).associate { "attr$it" to it.toString() }
        assertThat(DiagnosticAttributePolicy.sanitize(input)).hasSize(DiagnosticAttributePolicy.MAX_ATTRIBUTES)
    }
}
