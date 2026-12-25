package com.zhuli.assistant.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AgentArgsCodecTest {

    @Test
    fun roundTripPreservesAllEntries() {
        val args = mapOf(
            "title" to "给张老师回电话",
            "atEpochMillis" to "1700000000000",
            "note" to "含\"引号\"与中文",
            "empty" to "",
        )
        val encoded = AgentArgsCodec.encode(args)
        assertThat(AgentArgsCodec.decode(encoded)).isEqualTo(args)
    }

    @Test
    fun decodeBlankAndCorruptReturnsEmpty() {
        assertThat(AgentArgsCodec.decode(null)).isEmpty()
        assertThat(AgentArgsCodec.decode("")).isEmpty()
        assertThat(AgentArgsCodec.decode("   ")).isEmpty()
        assertThat(AgentArgsCodec.decode("not-json{")).isEmpty()
        assertThat(AgentArgsCodec.decode("[1,2,3]")).isEmpty()
    }

    @Test
    fun decodeValidObject() {
        assertThat(AgentArgsCodec.decode("{\"a\":\"b\",\"n\":42}")).containsEntry("a", "b")
    }

    @Test
    fun encodeEmptyMapIsEmptyObject() {
        assertThat(AgentArgsCodec.encode(emptyMap())).isEqualTo("{}")
        assertThat(AgentArgsCodec.decode("{}")).isEmpty()
    }
}