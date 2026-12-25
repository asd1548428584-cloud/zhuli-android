package com.zhuli.assistant.core.model.parcel

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ParcelTest {

    @Test
    fun normalizeRemovesSpacesAndHyphensAndUppercases() {
        assertThat(ParcelKeys.normalize(" sf-123 456 ")).isEqualTo("SF123456")
    }

    @Test
    fun detectCarrierByPrefix() {
        assertThat(ParcelKeys.detectCarrier("SF1234567890")).isEqualTo(ParcelCarrier.SF)
        assertThat(ParcelKeys.detectCarrier("jd0001")).isEqualTo(ParcelCarrier.JD)
        assertThat(ParcelKeys.detectCarrier("EMS123")).isEqualTo(ParcelCarrier.EMS)
        assertThat(ParcelKeys.detectCarrier("999XYZ")).isEqualTo(ParcelCarrier.OTHER)
    }

    @Test
    fun canonicalKeyIsStableAcrossFormatting() {
        val a = Parcel("SF-123 456", ParcelCarrier.SF)
        val b = Parcel("sf123456", ParcelCarrier.SF)
        assertThat(a.canonicalKey).isEqualTo(b.canonicalKey)
        assertThat(a.canonicalKey).isEqualTo("SF:SF123456")
    }

    @Test
    fun latestReturnsMostRecentEvent() {
        val parcel = Parcel(
            trackingNumber = "SF1",
            carrier = ParcelCarrier.SF,
            events = listOf(
                ParcelTrackingEvent("已揽收", occurredAt = 10L),
                ParcelTrackingEvent("运输中", occurredAt = 30L),
                ParcelTrackingEvent("派送中", occurredAt = 20L),
            ),
        )
        assertThat(parcel.latest()!!.status).isEqualTo("运输中")
    }

    @Test
    fun emptyEventsLatestIsNull() {
        assertThat(Parcel("SF1", ParcelCarrier.SF).latest()).isNull()
    }
}