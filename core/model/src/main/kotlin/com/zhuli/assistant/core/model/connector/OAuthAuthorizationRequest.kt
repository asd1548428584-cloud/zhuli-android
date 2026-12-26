package com.zhuli.assistant.core.model.connector

import java.net.URLEncoder

/**
 * OAuth 2.0 授权请求 URL 构建（公共客户端 + PKCE，RFC 6749 / RFC 7636）。
 * 只负责拼接授权端点查询串，不处理 token 交换；绝不包含 client_secret。
 */
object OAuthAuthorizationRequest {

    /** UTF-8 URL 编码，并将 '+' 归一为 '%20'（保证 scope 中空格为 %20）。 */
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun buildUrl(
        config: OAuthConfig,
        state: String,
        codeChallenge: String,
        extraParams: Map<String, String> = emptyMap(),
    ): String {
        val params = linkedMapOf(
            "response_type" to "code",
            "client_id" to config.clientId,
            "redirect_uri" to config.redirectUri,
            "scope" to config.scopes.joinToString(" "),
            "state" to state,
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
        )
        params.putAll(extraParams)

        val query = params.entries.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }

        val separator = if (config.authorizationEndpoint.contains('?')) "&" else "?"
        return config.authorizationEndpoint + separator + query
    }
}