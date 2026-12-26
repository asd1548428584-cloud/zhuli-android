package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HealthConnectCapabilityProbeTest {

    @Test
    fun android14PlusIsAvailable() {
        assertThat(HealthConnectCapabilityProbe.probe(34, hasHealthConnectPackage = false))
            .isEqualTo(HealthConnectAvailability.AVAILABLE)
    }

    @Test
    fun android9To13NeedsPackage() {
        assertThat(HealthConnectCapabilityProbe.probe(31, hasHealthConnectPackage = true))
            .isEqualTo(HealthConnectAvailability.AVAILABLE)
        assertThat(HealthConnectCapabilityProbe.probe(31, hasHealthConnectPackage = false))
            .isEqualTo(HealthConnectAvailability.NEEDS_INSTALL)
    }

    @Test
    fun oldSdkUnsupported() {
        assertThat(HealthConnectCapabilityProbe.probe(27, hasHealthConnectPackage = true))
            .isEqualTo(HealthConnectAvailability.UNSUPPORTED)
    }

    @Test
    fun statusTextIsHonest() {
        assertThat(HealthConnectCapabilityProbe.statusText(HealthConnectAvailability.AVAILABLE)).contains("授权")
        assertThat(HealthConnectCapabilityProbe.statusText(HealthConnectAvailability.NEEDS_INSTALL)).contains("安装")
        assertThat(HealthConnectCapabilityProbe.statusText(HealthConnectAvailability.UNSUPPORTED)).contains("不支持")
    }
}