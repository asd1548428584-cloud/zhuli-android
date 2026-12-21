package com.zhuli.assistant.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class ProviderConfigTest {
    private fun config(url: String = "https://api.example.com/v1/") = ProviderConfig(
        displayName = " 测试 Provider ",
        baseUrl = url,
        modelId = "example-model",
    )

    @Test
    fun normalizesHttpsBaseUrlAndTrimsFields() {
        val normalized = config().validated()
        assertThat(normalized.displayName).isEqualTo("测试 Provider")
        assertThat(normalized.baseUrl).isEqualTo("https://api.example.com/v1")
        assertThat(ProviderConfig.secretAlias("default")).isEqualTo("provider.default.api_key")
    }

    @Test
    fun allowsHttpOnlyForLoopbackMockEndpoints() {
        assertThat(config("http://127.0.0.1:8080/v1/").validated().baseUrl).isEqualTo("http://127.0.0.1:8080/v1")
        assertThat(config("http://localhost:8080").validated().baseUrl).isEqualTo("http://localhost:8080")
        for (url in listOf("http://api.example.com/v1", "ftp://api.example.com/v1", "https://api.example.com/v1?x=1", "https://user:pass@api.example.com/v1", "https://api.example.com/v1#frag", "not a url")) {
            val error = runCatching { config(url).validated() }.exceptionOrNull()
            assertThat(error).isInstanceOf(ProviderConfigException::class.java)
        }
    }

    @Test
    fun rejectsInvalidIdModelAndPrice() {
        assertThrows(ProviderConfigException::class.java) {
            config().copy(id = "Bad ID!").validated()
        }
        assertThrows(ProviderConfigException::class.java) {
            config().copy(modelId = "has space").validated()
        }
        assertThrows(ProviderConfigException::class.java) {
            config().copy(inputPriceMicrosPerMillionTokens = -1).validated()
        }
    }
}
