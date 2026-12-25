package com.zhuli.assistant.core.model.connector

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConnectorRegistryTest {

    @Test
    fun defaultsHaveDistinctIdsAndAllChannelsCovered() {
        val ids = ConnectorRegistry.all().map { it.id }
        assertThat(ids).containsNoDuplicates()
        val channels = ConnectorRegistry.all().map { it.channel }.toSet()
        assertThat(channels).containsAtLeast(
            ConnectorChannel.API,
            ConnectorChannel.SYSTEM_PROVIDER,
            ConnectorChannel.SHARE,
            ConnectorChannel.NOTIFICATION,
            ConnectorChannel.INTERNAL,
        )
    }

    @Test
    fun byChannelFiltersCorrectly() {
        assertThat(ConnectorRegistry.byChannel(ConnectorChannel.API).map { it.id })
            .containsExactly("web_search", "page_read")
        assertThat(ConnectorRegistry.byChannel(ConnectorChannel.SYSTEM_PROVIDER).map { it.id })
            .containsExactly("reminder", "calendar")
    }

    @Test
    fun preferredForPrefersApiOverNotification() {
        // A34：WEB 域存在 API 渠道（web_search/page_read），应优先于任何通知兜底。
        val preferred = ConnectorRegistry.preferredFor("WEB")
        assertThat(preferred).isNotNull()
        assertThat(preferred!!.channel).isEqualTo(ConnectorChannel.API)
    }

    @Test
    fun channelPriorityOrdersOfficialBeforeFallback() {
        assertThat(ConnectorRegistry.channelPriority(ConnectorChannel.API))
            .isLessThan(ConnectorRegistry.channelPriority(ConnectorChannel.NOTIFICATION))
        assertThat(ConnectorRegistry.channelPriority(ConnectorChannel.SYSTEM_PROVIDER))
            .isLessThan(ConnectorRegistry.channelPriority(ConnectorChannel.SHARE))
        assertThat(ConnectorRegistry.channelPriority(ConnectorChannel.NOTIFICATION))
            .isLessThan(ConnectorRegistry.channelPriority(ConnectorChannel.GUI))
    }

    @Test
    fun unknownDomainReturnsNull() {
        assertThat(ConnectorRegistry.preferredFor("NOPE")).isNull()
        assertThat(ConnectorRegistry.get("nope")).isNull()
    }
}