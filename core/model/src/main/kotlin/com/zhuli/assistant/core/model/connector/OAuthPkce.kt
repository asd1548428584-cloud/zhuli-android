package com.zhuli.assistant.core.model.connector

import java.security.MessageDigest
import java.util.Base64

/** OAuth 2.0 授权配置（公共客户端 + PKCE，不内嵌 client_secret）。 */
data class OAuthConfig(
    val connectorId: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val clientId: String,
    val redirectUri: String,
    val scopes: List<String>,
)

/**
 * PKCE（RFC 7636）工具（B3.2 授权流程基础）：生成 code_verifier 与 S256 code_challenge。
 * 真实 token 交换/刷新/撤销由上层网络与 SecretStore 完成；此处只做纯计算，便于测试。
 */
object OAuthPkce {

    /** RFC 4648 base64url，无填充。 */
    fun base64UrlNoPad(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** 由调用方提供的随机字节（建议 ≥32 字节）生成 code_verifier。 */
    fun newVerifier(randomBytes: ByteArray): String {
        require(randomBytes.size >= 32) { "verifier entropy must be >= 32 bytes" }
        return base64UrlNoPad(randomBytes)
    }

    /** S256 challenge = BASE64URL-NO-PAD( SHA256( ASCII(verifier) ) )。 */
    fun challengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return base64UrlNoPad(digest)
    }
}