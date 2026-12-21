package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class CanonicalJsonTest {
    @Test
    fun keyOrderDoesNotChangeHash() {
        val a = Json.parseToJsonElement("""{"b":2,"a":1}""")
        val b = Json.parseToJsonElement("""{"a":1,"b":2}""")
        assertThat(CanonicalJson.canonicalize(a)).isEqualTo(CanonicalJson.canonicalize(b))
        assertThat(CanonicalJson.canonicalArgsHash(mapOf("b" to "2", "a" to "1")))
            .isEqualTo(CanonicalJson.canonicalArgsHash(mapOf("a" to "1", "b" to "2")))
    }

    @Test
    fun numbersAreNormalized() {
        val a = Json.parseToJsonElement("""{"n":1}""")
        val b = Json.parseToJsonElement("""{"n":1.0}""")
        assertThat(CanonicalJson.canonicalize(a)).isEqualTo(CanonicalJson.canonicalize(b))
        assertThat(CanonicalJson.canonicalize(Json.parseToJsonElement("""{"n":1.5}"""))).isEqualTo("""{"n":1.5}""")
    }

    @Test
    fun nestedStructuresAreStable() {
        val a = buildJsonObject {
            put("outer", buildJsonObject {
                put("inner", buildJsonArray { add(Json.parseToJsonElement("""{"y":2,"x":1}""")) })
            })
        }
        val expected = """{"outer":{"inner":[{"x":1,"y":2}]}}"""
        assertThat(CanonicalJson.canonicalize(a)).isEqualTo(expected)
    }

    @Test
    fun sha256IsStableAndHex() {
        val hash = CanonicalJson.sha256Hex("abc")
        assertThat(hash).hasLength(64)
        assertThat(hash).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test
    fun stringEscapingIsMinimalAndStable() {
        val a = Json.parseToJsonElement("""{"s":"a\"b\\c"}""")
        val b = buildJsonObject { put("s", "a\"b\\c") }
        assertThat(CanonicalJson.canonicalize(a)).isEqualTo(CanonicalJson.canonicalize(b))
    }
}
