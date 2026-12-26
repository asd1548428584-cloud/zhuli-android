package com.zhuli.assistant.core.model.connector

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OAuthPkceTest {

    @Test
    fun challengeMatchesRfc7636TestVector() {
        // RFC 7636 Appendix B 官方测试向量
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertThat(OAuthPkce.challengeS256(verifier)).isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
    }

    @Test
    fun verifierIsUrlSafeWithoutPadding() {
        val bytes = ByteArray(32) { (it * 7 + 3).toByte() }
        val verifier = OAuthPkce.newVerifier(bytes)
        assertThat(verifier).doesNotContain("=")
        assertThat(verifier).doesNotContain("+")
        assertThat(verifier).doesNotContain("/")
    }

    @Test
    fun challengeIsDeterministicAndUrlSafe() {
        val v = "abc123verifier"
        val c1 = OAuthPkce.challengeS256(v)
        val c2 = OAuthPkce.challengeS256(v)
        assertThat(c1).isEqualTo(c2)
        assertThat(c1).doesNotContain("=")
    }

    @Test
    fun rejectsLowEntropyVerifierInput() {
        var thrown = false
        try {
            OAuthPkce.newVerifier(ByteArray(8))
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        assertThat(thrown).isTrue()
    }

    @Test
    fun oauthConfigCarriesScopes() {
        val cfg = OAuthConfig(
            connectorId = "gmail",
            authorizationEndpoint = "https://accounts.google.com/o/oauth2/v2/auth",
            tokenEndpoint = "https://oauth2.googleapis.com/token",
            clientId = "cid.apps.googleusercontent.com",
            redirectUri = "com.zhuli.assistant:/oauth2redirect",
            scopes = listOf("gmail.readonly"),
        )
        assertThat(cfg.scopes).containsExactly("gmail.readonly")
    }
}