package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * CapturedSourceSanitizer 硬红线早筛单测（V1.4 §5.4 / §6.3 D3）。
 * 纯 JVM，不依赖 Android。
 */
class CapturedSourceSanitizerTest {

    @Test
    fun `masks verification code digits`() {
        val input = "您的验证码是 123456，5 分钟内有效"
        val output = CapturedSourceSanitizer.sanitizeText(input)
        assertThat(output).doesNotContain("123456")
        assertThat(output).contains("验证码")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks password value after keyword`() {
        val output = CapturedSourceSanitizer.sanitizeText("登录密码：Abc@1234")
        assertThat(output).doesNotContain("Abc@1234")
        assertThat(output).contains("密码")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks english password assignment`() {
        val output = CapturedSourceSanitizer.sanitizeText("password = hunter2pass")
        assertThat(output).doesNotContain("hunter2pass")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks api key assignment`() {
        val output = CapturedSourceSanitizer.sanitizeText("api_key = sk-1234567890abcdef")
        assertThat(output).doesNotContain("sk-1234567890abcdef")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks bearer token`() {
        val output = CapturedSourceSanitizer.sanitizeText("Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig")
        assertThat(output).doesNotContain("eyJhbGciOiJIUzI1NiJ9.payload.sig")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks jwt triple`() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9." + "eyJzdWIiOiIxMjM0NTYifQ." + "SflKxwRJSMeKKF2QT4fwpMe"
        val output = CapturedSourceSanitizer.sanitizeText("token: $jwt")
        assertThat(output).doesNotContain(jwt)
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks unionpay bank card number`() {
        val output = CapturedSourceSanitizer.sanitizeText("卡号 6222020200112233445")
        assertThat(output).doesNotContain("6222020200112233445")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks visa bank card number`() {
        val output = CapturedSourceSanitizer.sanitizeText("card 4111111111111111")
        assertThat(output).doesNotContain("4111111111111111")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks resident id number`() {
        val output = CapturedSourceSanitizer.sanitizeText("身份证 11010119900307777X")
        assertThat(output).doesNotContain("11010119900307777X")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `masks private key block`() {
        val begin = "-----BEGIN RSA " + "PRIVATE KEY-----"
        val end = "-----END RSA PRIVATE KEY-----"
        val input = begin + "\nMIIEpAIBAAKCAQEA7Flk8pPvX\n" + end
        val output = CapturedSourceSanitizer.sanitizeText(input)
        assertThat(output).doesNotContain("MIIEpAIBAAKCAQEA7Flk8pPvX")
        assertThat(output).contains(CapturedSourceSanitizer.REDACTED)
    }

    @Test
    fun `keeps normal personal text unchanged`() {
        val input = "明天下午三点开会，地点在望京 SOHO T1"
        assertThat(CapturedSourceSanitizer.sanitizeText(input)).isEqualTo(input)
    }

    @Test
    fun `keeps phone number unchanged`() {
        // 手机号属于 D2，保持原文（出网脱敏由 EgressGateway 负责）。
        val input = "可以联系我 13812345678"
        assertThat(CapturedSourceSanitizer.sanitizeText(input)).isEqualTo(input)
    }

    @Test
    fun `keeps address unchanged`() {
        val input = "家庭住址：北京市朝阳区望京街道 10 号"
        assertThat(CapturedSourceSanitizer.sanitizeText(input)).isEqualTo(input)
    }

    @Test
    fun `containsHardRedline detects codes and passwords`() {
        assertThat(CapturedSourceSanitizer.containsHardRedline("验证码 654321")).isTrue()
        assertThat(CapturedSourceSanitizer.containsHardRedline("密码：abc12345")).isTrue()
        assertThat(CapturedSourceSanitizer.containsHardRedline("明天开会")).isFalse()
        assertThat(CapturedSourceSanitizer.containsHardRedline(null)).isFalse()
        assertThat(CapturedSourceSanitizer.containsHardRedline("")).isFalse()
    }

    @Test
    fun `sanitize capture records hit count in metadata`() {
        val capture = CapturedSource(
            sourceType = CaptureSourceType.NOTIFICATION,
            sourceRef = "notification:key:1",
            sourceKey = "pkg:key",
            capturedAt = 1L,
            contentType = "text/plain",
            contentText = "验证码 654321",
            title = "支付宝",
        )
        val sanitized = CapturedSourceSanitizer.sanitize(capture)
        assertThat(sanitized.contentText).doesNotContain("654321")
        assertThat(sanitized.metadata[CapturedSourceSanitizer.META_REDACTED_COUNT]).isNotNull()
        // 原值不得残留在 title 或 metadata。
        assertThat(sanitized.title).isEqualTo("支付宝")
        assertThat(sanitized.metadata.values).doesNotContain("654321")
    }

    @Test
    fun `sanitize capture without redline keeps metadata empty`() {
        val capture = CapturedSource(
            sourceType = CaptureSourceType.SHARE,
            sourceRef = "share:1",
            sourceKey = "share:1",
            capturedAt = 1L,
            contentType = "text/plain",
            contentText = "普通分享内容",
        )
        val sanitized = CapturedSourceSanitizer.sanitize(capture)
        assertThat(sanitized.contentText).isEqualTo("普通分享内容")
        assertThat(sanitized.metadata).isEmpty()
    }

    @Test
    fun `redlineHitCount counts multiple hits`() {
        val text = "验证码 111111 密码：aaaaaaaa 卡号 622202020011223344"
        assertThat(CapturedSourceSanitizer.redlineHitCount(text)).isGreaterThan(2)
        assertThat(CapturedSourceSanitizer.redlineHitCount("普通文本")).isEqualTo(0)
    }

    @Test
    fun `short verification codes below four digits are not masked`() {
        // 4 位以下验证码不命中（避免误伤短数字），4-8 位命中。
        assertThat(CapturedSourceSanitizer.containsHardRedline("验证码 123")).isFalse()
        assertThat(CapturedSourceSanitizer.containsHardRedline("验证码 1234")).isTrue()
    }
}
