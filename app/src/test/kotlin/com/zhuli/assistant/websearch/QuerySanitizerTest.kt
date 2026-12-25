package com.zhuli.assistant.websearch

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class QuerySanitizerTest {
    @Test
    fun emptyOrBlankQueryIsEmpty() {
        assertThat(QuerySanitizer.clean("   ")).isEqualTo(QuerySanitizer.Result.Empty)
        assertThat(QuerySanitizer.clean("")).isEqualTo(QuerySanitizer.Result.Empty)
    }

    @Test
    fun blocksHardRedlineSecretsWithoutNetwork() {
        // 用拼接构造敏感形态，避免真实样例进入仓库。
        val apiKeyQuery = "我的密钥是 " + "sk-" + "a".repeat(24) + " 怎么用"
        assertThat(QuerySanitizer.clean(apiKeyQuery)).isEqualTo(QuerySanitizer.Result.Blocked)

        val jwtQuery = "token " + "eyJ" + "a".repeat(12) + "." + "b".repeat(12) + "." + "c".repeat(12)
        assertThat(QuerySanitizer.clean(jwtQuery)).isEqualTo(QuerySanitizer.Result.Blocked)

        val keyQuery = "配置 " + "api_key" + " = " + "zz".repeat(16)
        assertThat(QuerySanitizer.clean(keyQuery)).isEqualTo(QuerySanitizer.Result.Blocked)
    }

    @Test
    fun redactsPhoneNumberShape() {
        val result = QuerySanitizer.clean("联系我 13812345678 协程入门") as QuerySanitizer.Result.Cleaned
        assertThat(result.query).isEqualTo("联系我 [手机号] 协程入门")
        assertThat(result.redacted).isTrue()
    }

    @Test
    fun redactsInternationalPhoneShape() {
        val result = QuerySanitizer.clean("call +81 90 1234 5678 tomorrow") as QuerySanitizer.Result.Cleaned
        assertThat(result.query).contains("[手机号]")
        assertThat(result.query).doesNotContain("90 1234 5678")
        assertThat(result.redacted).isTrue()
    }

    @Test
    fun redactsEmailShape() {
        val result = QuerySanitizer.clean("发到 test.user+1@example.co.jp 看看") as QuerySanitizer.Result.Cleaned
        assertThat(result.query).isEqualTo("发到 [邮箱] 看看")
        assertThat(result.redacted).isTrue()
    }

    @Test
    fun redactsAddressShapeFragment() {
        val result = QuerySanitizer.clean("北京市海淀区中关村大街1号 天气") as QuerySanitizer.Result.Cleaned
        assertThat(result.query).contains("[地址]")
        assertThat(result.query).doesNotContain("中关村大街")
        assertThat(result.redacted).isTrue()
    }

    @Test
    fun keepsPlainQueryUnchanged() {
        val result = QuerySanitizer.clean("  kotlin coroutines guide  ") as QuerySanitizer.Result.Cleaned
        assertThat(result.query).isEqualTo("kotlin coroutines guide")
        assertThat(result.redacted).isFalse()
    }

    @Test
    fun redactDirectMethodMatchesGatewayStyle() {
        val text = "电话 13912345678；邮箱 a@b.cn；地址上海市静安区南京西路100号"
        val redacted = QuerySanitizer.redactSensitiveText(text)
        assertThat(redacted).isEqualTo("电话 [手机号]；邮箱 [邮箱]；地址[地址]")
    }
}
