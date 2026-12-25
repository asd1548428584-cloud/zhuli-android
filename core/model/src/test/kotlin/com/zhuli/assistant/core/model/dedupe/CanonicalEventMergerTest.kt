package com.zhuli.assistant.core.model.dedupe

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CanonicalEventMergerTest {

    private fun obs(source: String, domain: String, key: String, at: Long = 0L) =
        EventObservation(source, domain, key, at)

    @Test
    fun sameEventFromTwoSourcesMergesToOne() {
        val event = CanonicalEventMerger.merge(
            listOf(
                obs("sms", "PARCEL", "SF123", 1L),
                obs("email", "PARCEL", "SF123", 2L),
            ),
        )
        assertThat(event).hasSize(1)
        assertThat(event[0].domain).isEqualTo("parcel")
        assertThat(event[0].distinctSourceCount).isEqualTo(2)
        assertThat(event[0].evidenceSourceIds).containsExactly("sms", "email")
        assertThat(event[0].occurrenceCount).isEqualTo(2)
    }

    @Test
    fun sameSourceRepeatedKeepsOneDistinctSource() {
        val event = CanonicalEventMerger.merge(
            listOf(
                obs("sms", "PARCEL", "SF1"),
                obs("sms", "PARCEL", "SF1"),
            ),
        )
        assertThat(event).hasSize(1)
        assertThat(event[0].distinctSourceCount).isEqualTo(1)
        assertThat(event[0].occurrenceCount).isEqualTo(2)
    }

    @Test
    fun differentKeysAreSeparateEvents() {
        val events = CanonicalEventMerger.merge(
            listOf(
                obs("sms", "PARCEL", "SF1"),
                obs("sms", "PARCEL", "SF2"),
            ),
        )
        assertThat(events).hasSize(2)
    }

    @Test
    fun differentDomainsWithSameKeyAreSeparate() {
        val events = CanonicalEventMerger.merge(
            listOf(
                obs("sms", "PARCEL", "X"),
                obs("email", "EVENT", "X"),
            ),
        )
        assertThat(events).hasSize(2)
    }

    @Test
    fun emptyInputYieldsEmpty() {
        assertThat(CanonicalEventMerger.merge(emptyList())).isEmpty()
    }

    @Test
    fun mergeIsIdempotentAndOrderInsensitive() {
        val a = obs("sms", "PARCEL", "SF9", 1L)
        val b = obs("email", "PARCEL", "SF9", 2L)
        val first = CanonicalEventMerger.merge(listOf(a, b))
        val second = CanonicalEventMerger.merge(listOf(b, a))
        assertThat(first).isEqualTo(second)
    }
}