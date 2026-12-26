package com.zhuli.assistant.core.model.connector

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConnectorStateTest {

    @Test
    fun canSyncRequiresAvailableAndAuthorized() {
        val ok = ConnectorState("gmail", Availability.SUPPORTED, ConnectorAuthState.AUTHORIZED)
        assertThat(ok.canSync).isTrue()

        val needsAuth = ConnectorState("gmail", Availability.SUPPORTED, ConnectorAuthState.NEEDS_AUTH)
        assertThat(needsAuth.canSync).isFalse()

        val partner = ConnectorState("parcel", Availability.PARTNER_ONLY, ConnectorAuthState.AUTHORIZED)
        assertThat(partner.canSync).isFalse()

        val notRequired = ConnectorState("cal", Availability.LIMITED, ConnectorAuthState.NOT_REQUIRED)
        assertThat(notRequired.canSync).isTrue()
    }

    @Test
    fun displayStatusIsHonest() {
        assertThat(
            ConnectorState("wechat", Availability.NOT_AVAILABLE, ConnectorAuthState.NOT_REQUIRED).displayStatus(),
        ).contains("不可用")
        assertThat(
            ConnectorState("parcel", Availability.PARTNER_ONLY, ConnectorAuthState.NOT_REQUIRED).displayStatus(),
        ).contains("合作方")
        assertThat(
            ConnectorState("gmail", Availability.LIMITED, ConnectorAuthState.NEEDS_AUTH).displayStatus(),
        ).contains("需要授权")
    }

    @Test
    fun catalogMarksPartnerOnlyAndNotAvailable() {
        assertThat(ConnectorCatalog.byAvailability(Availability.PARTNER_ONLY)).isNotEmpty()
        assertThat(ConnectorCatalog.get("wechat_personal")!!.availability)
            .isEqualTo(Availability.NOT_AVAILABLE)
        assertThat(ConnectorCatalog.get("parcel_agg")!!.individualAccountAllowed).isFalse()
    }

    @Test
    fun descriptorDerivesAccessModeFromChannel() {
        assertThat(
            ConnectorDescriptor("cal", "日历", ConnectorChannel.SYSTEM_PROVIDER, "CALENDAR").accessMode,
        ).isEqualTo(AccessMode.SYSTEM_PROVIDER)
        assertThat(
            ConnectorDescriptor("web", "网页", ConnectorChannel.API, "WEB").accessMode,
        ).isEqualTo(AccessMode.OAUTH_API)
        assertThat(
            ConnectorDescriptor("share", "分享", ConnectorChannel.SHARE, "SHARE").accessMode,
        ).isEqualTo(AccessMode.SHARE_IMPORT)
    }

    @Test
    fun syncCursorHoldsProgress() {
        val cursor = ConnectorSyncCursor("gmail", "page-42", 1000L)
        assertThat(cursor.cursor).isEqualTo("page-42")
    }
}