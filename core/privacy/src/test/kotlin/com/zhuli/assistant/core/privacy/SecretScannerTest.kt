package com.zhuli.assistant.core.privacy

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.privacy.SecretScanner.SecretKind
import org.junit.Test

class SecretScannerTest {
    private val fakeApiKey = "sk-" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4"
    private val fakeJwt = "eyJ" + "hbGciOiJIUzI1NiJ9" + "." + "eyJzdWIiOiIxMjM0NTY3ODkwIn0" + "." + "SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"

    @Test
    fun detectsCommonSecretShapes() {
        assertThat(SecretScanner.scan(fakeApiKey).map { it.kind }).contains(SecretKind.API_KEY)
        assertThat(SecretScanner.scan(fakeJwt).map { it.kind }).contains(SecretKind.JWT)
        assertThat(SecretScanner.scan("token gh" + "p_" + "x".repeat(36)).map { it.kind })
            .contains(SecretKind.GITHUB_TOKEN)
        assertThat(SecretScanner.scan("AIza" + "x".repeat(35)).map { it.kind })
            .contains(SecretKind.GOOGLE_API_KEY)
        assertThat(SecretScanner.scan("AKIA" + "ABCDEFGHIJKLMNOP").map { it.kind })
            .contains(SecretKind.AWS_ACCESS_KEY)
        assertThat(SecretScanner.scan("Authorization: Bearer " + "z".repeat(24)).map { it.kind })
            .contains(SecretKind.AUTHORIZATION_HEADER)
        val beginMarker = "-----BEGIN " + "PRIVATE KEY-----"
        val endMarker = "-----END " + "PRIVATE KEY-----"
        assertThat(
            SecretScanner.scan("$beginMarker\n" + "A".repeat(32) + "\n$endMarker").map { it.kind },
        ).contains(SecretKind.PRIVATE_KEY)
    }

    @Test
    fun redactsSecretWithoutKeepingOriginalValue() {
        val text = "请帮我保存这个配置 $fakeApiKey ，谢谢"
        val redacted = SecretScanner.redact(text)
        assertThat(redacted).doesNotContain(fakeApiKey)
        assertThat(redacted).contains("[已屏蔽敏感值]")
        assertThat(redacted).contains("请帮我保存这个配置")
    }

    @Test
    fun ordinaryChineseAndPublicNumbersAreNotFlagged() {
        assertThat(SecretScanner.scan("明天下午三点提醒我开会，联系电话 13800138000")).isEmpty()
        assertThat(SecretScanner.scan("订单号 202612210001，金额 128.50 元")).isEmpty()
        assertThat(SecretScanner.scan("请访问 https://example.com/docs/quickstart 查看")).isEmpty()
    }

    @Test
    fun detectsLuhnValidCardButNotInvalidNumber() {
        assertThat(SecretScanner.scan("卡号 4111 1111 1111 1111").map { it.kind })
            .contains(SecretKind.BANK_CARD)
        assertThat(SecretScanner.scan("4111 1111 1111 1112")).isEmpty()
    }

    @Test
    fun detectsNationalIdAndVerificationCode() {
        assertThat(SecretScanner.scan("身份证 11010519491231002X").map { it.kind })
            .contains(SecretKind.NATIONAL_ID)
        val sms = "您的验证码是 482913，5分钟内有效"
        assertThat(SecretScanner.scan(sms).map { it.kind }).contains(SecretKind.VERIFICATION_CODE)
        assertThat(SecretScanner.redact(sms)).doesNotContain("482913")
    }

    @Test
    fun redactionKeepsTextOutsideMatchedSpans() {
        val text = "a ${fakeJwt} b ${fakeApiKey} c"
        val redacted = SecretScanner.redact(text)
        assertThat(redacted).isEqualTo("a [已屏蔽敏感值] b [已屏蔽敏感值] c")
    }
}
