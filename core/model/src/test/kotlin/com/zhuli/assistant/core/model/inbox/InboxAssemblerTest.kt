package com.zhuli.assistant.core.model.inbox

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InboxAssemblerTest {

    @Test
    fun channelOfMapsSourceTypes() {
        assertThat(InboxAssembler.channelOf("SMS")).isEqualTo(InboxChannel.SMS)
        assertThat(InboxAssembler.channelOf("share")).isEqualTo(InboxChannel.SHARE)
        assertThat(InboxAssembler.channelOf("notification")).isEqualTo(InboxChannel.NOTIFICATION)
        assertThat(InboxAssembler.channelOf("calendar")).isEqualTo(InboxChannel.SYSTEM)
        assertThat(InboxAssembler.channelOf("chat")).isEqualTo(InboxChannel.SYSTEM)
        assertThat(InboxAssembler.channelOf("unknown")).isEqualTo(InboxChannel.API)
    }

    @Test
    fun assembleMergesSameCanonicalKeyAcrossChannels() {
        val timeline = InboxAssembler.assemble(
            listOf(
                SourceEvent("s1", "sms", "EVT1", 1, count = 1),
                SourceEvent("s2", "notification", "EVT1", 2, count = 1),
            ),
        )
        assertThat(timeline).hasSize(1)
        assertThat(timeline[0].evidenceCount).isEqualTo(2)
        assertThat(timeline[0].evidenceSourceIds).containsExactly("s1", "s2")
    }

    @Test
    fun assembleKeepsDifferentKeysSeparate() {
        val timeline = InboxAssembler.assemble(
            listOf(
                SourceEvent("s1", "sms", "A", 1),
                SourceEvent("s2", "notification", "B", 2),
            ),
        )
        assertThat(timeline).hasSize(2)
    }

    @Test
    fun assembleEmptyInputEmptyOutput() {
        assertThat(InboxAssembler.assemble(emptyList())).isEmpty()
    }
}