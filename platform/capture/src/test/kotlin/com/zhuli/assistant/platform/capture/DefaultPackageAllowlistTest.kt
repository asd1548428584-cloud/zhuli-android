package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** DefaultPackageAllowlist 保守白名单单测（V1.4 §6.2：默认保守）。 */
class DefaultPackageAllowlistTest {

    @Test
    fun `allows instant messaging defaults`() {
        assertThat(DefaultPackageAllowlist.isAllowed("com.tencent.mm")).isTrue()
        assertThat(DefaultPackageAllowlist.isAllowed("com.tencent.mobileqq")).isTrue()
        assertThat(DefaultPackageAllowlist.isAllowed("com.android.mms")).isTrue()
    }

    @Test
    fun `denies system packages`() {
        assertThat(DefaultPackageAllowlist.isAllowed("android")).isFalse()
        assertThat(DefaultPackageAllowlist.isAllowed("com.android.systemui")).isFalse()
    }

    @Test
    fun `denies unknown packages by default`() {
        assertThat(DefaultPackageAllowlist.isAllowed("com.example.unknown")).isFalse()
        assertThat(DefaultPackageAllowlist.isAllowed("com.alibaba.aliyun")).isFalse()
    }

    @Test
    fun `capture runtime defaults to conservative allowlist and disabled sources`() {
        CaptureRuntime.resetForTest()
        assertThat(CaptureRuntime.isSourceEnabled(CaptureSourceType.NOTIFICATION)).isFalse()
        assertThat(CaptureRuntime.isSourceEnabled(CaptureSourceType.SMS)).isFalse()
        assertThat(CaptureRuntime.isPackageAllowed("com.tencent.mm")).isTrue()
        assertThat(CaptureRuntime.isPackageAllowed("com.example.unknown")).isFalse()
        assertThat(CaptureRuntime.sink).isNull()
        assertThat(CaptureRuntime.onBoot).isNull()
    }

    @Test
    fun `capture runtime install overrides configuration`() {
        CaptureRuntime.resetForTest()
        val submitted = mutableListOf<CapturedSource>()
        CaptureRuntime.install(
            sink = CaptureSink { capture -> submitted += capture; true },
            sourceEnabled = { true },
            packageAllowed = { true },
        )
        assertThat(CaptureRuntime.isSourceEnabled(CaptureSourceType.NOTIFICATION)).isTrue()
        assertThat(CaptureRuntime.isPackageAllowed("anything")).isTrue()
        // submitAsync 需要真实协程调度；这里只验证安装后的引用语义。
        assertThat(CaptureRuntime.sink).isNotNull()
        CaptureRuntime.resetForTest()
    }
}
