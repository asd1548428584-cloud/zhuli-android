package com.zhuli.assistant.core.model.inbox

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InboxTimelineTest {

    private fun item(
        key: String,
        channel: InboxChannel = InboxChannel.SMS,
        sources: List<String> = listOf("sms"),
        count: Int = 1,
        status: InboxProcessingStatus = InboxProcessingStatus.PENDING,
        at: Long = 0L,
    ) = TimelineItem(key, channel, key, sources, count, status, at)

    @Test
    fun mergesSameKeyAcrossChannels() {
        val timeline = InboxTimeline.build(
            listOf(
                item("SF1", InboxChannel.SMS, listOf("sms"), 1, at = 1),
                item("SF1", InboxChannel.EMAIL, listOf("email"), 2, at = 5),
            ),
        )
        assertThat(timeline).hasSize(1)
        assertThat(timeline[0].evidenceCount).isEqualTo(3)
        assertThat(timeline[0].evidenceSourceIds).containsExactly("email", "sms")
        assertThat(timeline[0].occurredAt).isEqualTo(5)
    }

    @Test
    fun aggregatesStatusFailedDominates() {
        assertThat(
            InboxTimeline.aggregateStatus(
                listOf(InboxProcessingStatus.PROCESSED, InboxProcessingStatus.FAILED),
            ),
        ).isEqualTo(InboxProcessingStatus.FAILED)
        assertThat(
            InboxTimeline.aggregateStatus(
                listOf(InboxProcessingStatus.PROCESSED, InboxProcessingStatus.PENDING),
            ),
        ).isEqualTo(InboxProcessingStatus.PENDING)
        assertThat(
            InboxTimeline.aggregateStatus(
                listOf(InboxProcessingStatus.PROCESSED, InboxProcessingStatus.PROCESSED),
            ),
        ).isEqualTo(InboxProcessingStatus.PROCESSED)
    }

    @Test
    fun differentKeysStaySeparate() {
        val timeline = InboxTimeline.build(listOf(item("A"), item("B")))
        assertThat(timeline).hasSize(2)
    }

    @Test
    fun emptyInputEmptyOutput() {
        assertThat(InboxTimeline.build(emptyList())).isEmpty()
    }

    @Test
    fun buildIsDeterministic() {
        val a = item("Z", InboxChannel.EMAIL)
        val b = item("A", InboxChannel.SMS)
        assertThat(InboxTimeline.build(listOf(a, b))).isEqualTo(InboxTimeline.build(listOf(b, a)))
    }
}