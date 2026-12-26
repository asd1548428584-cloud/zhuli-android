package com.zhuli.assistant.core.model.parcel

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ParcelAssemblerTest {

    @Test
    fun extractFindsSfTrackingNumberAndDetectsCarrier() {
        val numbers = ParcelAssembler.extractTrackingNumbers("您的顺丰快递 SF1234567890123 已发货")
        assertThat(numbers).containsExactly("SF1234567890123")
        assertThat(ParcelKeys.detectCarrier(numbers.first())).isEqualTo(ParcelCarrier.SF)
    }

    @Test
    fun extractIgnoresMainlandMobileNumber() {
        val numbers = ParcelAssembler.extractTrackingNumbers("联系电话 13800138000 请查收")
        assertThat(numbers).doesNotContain("13800138000")
    }

    @Test
    fun assembleMergesSameTrackingNumberFromTwoSources() {
        val observations = listOf(
            ParcelObservation(sourceId = "sms", text = "顺丰 SF1234567890123 已发货", occurredAt = 100L),
            ParcelObservation(sourceId = "notification", text = "您的包裹 SF1234567890123 已到达", occurredAt = 200L),
        )
        val parcels = ParcelAssembler.assemble(observations)
        assertThat(parcels).hasSize(1)
        assertThat(parcels.first().carrier).isEqualTo(ParcelCarrier.SF)
        assertThat(parcels.first().events).hasSize(2)
    }

    @Test
    fun assembleKeepsDistinctTrackingNumbersSeparate() {
        val observations = listOf(
            ParcelObservation(sourceId = "sms", text = "SF1234567890123 已发货", occurredAt = 100L),
            ParcelObservation(sourceId = "sms", text = "JD0000000000123 已揽收", occurredAt = 100L),
        )
        val parcels = ParcelAssembler.assemble(observations)
        assertThat(parcels).hasSize(2)
    }

    @Test
    fun assembleIsDeterministicRegardlessOfObservationOrder() {
        val observations = listOf(
            ParcelObservation(sourceId = "sms", text = "SF1234567890123 已发货", occurredAt = 100L),
            ParcelObservation(sourceId = "notification", text = "SF1234567890123 已到达", occurredAt = 200L),
        )
        val forward = ParcelAssembler.assemble(observations)
        val reversed = ParcelAssembler.assemble(observations.reversed())
        assertThat(forward).isEqualTo(reversed)
    }
}