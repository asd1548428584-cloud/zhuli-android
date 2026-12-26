package com.zhuli.assistant.core.model.connector

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.net.URI

class OAuthAuthorizationRequestTest {

    private fun config(endpoint: String = "https://accounts.google.com/o/oauth2/v2/auth") = OAuthConfig(
        connectorId = "gmail",
        authorizationEndpoint = endpoint,
        tokenEndpoint = "https://oauth2.googleapis.com/token",
        clientId = "cid.apps.googleusercontent.com",
        redirectUri = "com.zhuli.assistant:/oauth2redirect",
        scopes = listOf("gmail.readonly", "calendar.readonly"),
    )

    @Test
    fun containsRequiredPkceParameters() {
        val url = OAuthAuthorizationRequest.buildUrl(
            config = config(),
            state = "xyz-state-123",
            codeChallenge = "challenge-abc",
        )
        assertThat(url).contains("response_type=code")
        assertThat(url).contains("client_id=")
        assertThat(url).contains("redirect_uri=")
        assertThat(url).contains("state=xyz-state-123")
        assertThat(url).contains("code_challenge=challenge-abc")
        assertThat(url).contains("code_challenge_method=S256")
    }

    @Test
    fun scopeJoinsWithEncodedSpaces() {
        val url = OAuthAuthorizationRequest.buildUrl(
            config = config(),
            state = "s",
            codeChallenge = "c",
        )
        assertThat(url).contains("scope=gmail.readonly%20calendar.readonly")
    }

    @Test
    fun appendsToExistingQueryWithAmpersand() {
        val url = OAuthAuthorizationRequest.buildUrl(
            config = config("https://example.com/auth?prompt=consent"),
            state = "s",
            codeChallenge = "c",
        )
        assertThat(url).contains("?prompt=consent&")
        assertThat(url).contains("response_type=code")
    }

    @Test
    fun doesNotContainClientSecret() {
        val url = OAuthAuthorizationRequest.buildUrl(
            config = config(),
            state = "s",
            codeChallenge = "c",
        )
        assertThat(url).doesNotContain("client_secret")
    }

    @Test
    fun encodesSpecialCharactersInValues() {
        val url = OAuthAuthorizationRequest.buildUrl(
            config = config(endpoint = "https://example.com/auth"),
            state = "s",
            codeChallenge = "c",
            extraParams = mapOf("login_hint" to "a b@example.com"),
        )
        val uri = URI(url)
        assertThat(uri).isNotNull()
        assertThat(url).contains("redirect_uri=com.zhuli.assistant%3A%2Foauth2redirect")
        assertThat(url).contains("login_hint=a%20b%40example.com")
    }
}