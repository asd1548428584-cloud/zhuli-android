package com.zhuli.assistant.core.ai

import java.net.URI

class ProviderConfigException(val code: String) : IllegalArgumentException(code)

/**
 * Provider 的非敏感配置。API Key 永远不在这里：它由 SecretStore 以
 * `provider.<id>.api_key` 的 alias 单独加密保存。
 */
data class ProviderConfig(
    val id: String = DEFAULT_ID,
    val displayName: String,
    val baseUrl: String,
    val modelId: String,
    val enabled: Boolean = true,
    /** 以货币微单位计（1 元 = 1,000,000 微元），每百万 token 的价格；0 表示未知/免费。 */
    val inputPriceMicrosPerMillionTokens: Long = 0,
    val outputPriceMicrosPerMillionTokens: Long = 0,
) {
    /** 校验并返回规范化后的配置；失败抛 [ProviderConfigException]（固定错误码）。 */
    fun validated(): ProviderConfig {
        if (!ID.matches(id)) throw ProviderConfigException("INVALID_PROVIDER_ID")
        val name = displayName.trim()
        if (name.isEmpty() || name.length > 80) throw ProviderConfigException("INVALID_DISPLAY_NAME")
        val model = modelId.trim()
        if (model.isEmpty() || model.length > 120 || model.any { it.isWhitespace() }) {
            throw ProviderConfigException("INVALID_MODEL_ID")
        }
        if (inputPriceMicrosPerMillionTokens < 0 || outputPriceMicrosPerMillionTokens < 0) {
            throw ProviderConfigException("INVALID_PRICE")
        }
        return copy(
            displayName = name,
            baseUrl = normalizeBaseUrl(baseUrl),
            modelId = model,
        )
    }

    companion object {
        const val DEFAULT_ID: String = "default"
        private val ID = Regex("^[a-z0-9][a-z0-9_-]{0,30}$")

        fun secretAlias(providerId: String): String = "provider.$providerId.api_key"

        /**
         * 允许 https；仅对回环地址（模拟器/本机 mock 测试）允许 http。
         * 禁止 URL 内嵌用户名密码、query、fragment。
         */
        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > 500) throw ProviderConfigException("INVALID_BASE_URL")
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                throw ProviderConfigException("INVALID_BASE_URL")
            }
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            if (host.isNullOrEmpty()) throw ProviderConfigException("INVALID_BASE_URL")
            val loopback = host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
            if (scheme != "https" && !(scheme == "http" && loopback)) {
                throw ProviderConfigException("BASE_URL_MUST_BE_HTTPS")
            }
            if (uri.userInfo != null || uri.query != null || uri.fragment != null) {
                throw ProviderConfigException("INVALID_BASE_URL")
            }
            if (uri.port != -1 && uri.port !in 1..65535) throw ProviderConfigException("INVALID_BASE_URL")
            val path = (uri.rawPath ?: "").trimEnd('/')
            return buildString {
                append(scheme).append("://").append(uri.host)
                if (uri.port != -1) append(':').append(uri.port)
                append(path)
            }
        }
    }
}
