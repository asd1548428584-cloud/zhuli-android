package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** CallLogMasker 号码脱敏单测（纯函数，规格：不向模型返回完整号码）。 */
class CallLogMaskTest {

    @Test
    fun `masks mobile number keeping prefix and suffix`() {
        assertThat(CallLogMasker.maskNumber("13812345678")).isEqualTo("138****5678")
    }

    @Test
    fun `masks short number completely`() {
        assertThat(CallLogMasker.maskNumber("1234")).isEqualTo("****")
    }

    @Test
    fun `masks medium length keeping last two`() {
        assertThat(CallLogMasker.maskNumber("123456")).isEqualTo("***56")
    }

    @Test
    fun `masks number with separators`() {
        assertThat(CallLogMasker.maskNumber("010-12345678")).isEqualTo("010****5678")
    }

    @Test
    fun `returns null for blank input`() {
        assertThat(CallLogMasker.maskNumber(null)).isNull()
        assertThat(CallLogMasker.maskNumber("")).isNull()
        assertThat(CallLogMasker.maskNumber("   ")).isNull()
    }

    @Test
    fun `returns null for non digit input`() {
        assertThat(CallLogMasker.maskNumber("unknown")).isNull()
    }

    @Test
    fun `never returns full number`() {
        val masked = CallLogMasker.maskNumber("13912349876")
        assertThat(masked).doesNotContain("13912349876")
    }
}
