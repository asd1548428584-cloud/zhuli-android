package com.zhuli.assistant.core.model.connector

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConnectorSyncPolicyTest {

    @Test
    fun oauthTokenExpiryHonorsSkew() {
        val token = OAuthTokenRef("gmail", "gmail_access", "gmail_refresh", expiresAtMillis = 100_000L, scope = "gmail.readonly")
        assertThat(token.isExpired(nowMillis = 50_000L, skewMillis = 60_000L)).isTrue() // 50s+60s>=100s
        assertThat(token.isExpired(nowMillis = 10_000L, skewMillis = 60_000L)).isFalse()
        assertThat(token.canRefresh()).isTrue()
        val noRefresh = token.copy(refreshTokenAlias = null)
        assertThat(noRefresh.canRefresh()).isFalse()
    }

    @Test
    fun notAvailableOrPartnerOrNeedsAuthDoNotRun() {
        fun st(av: Availability, auth: ConnectorAuthState) = ConnectorState("c", av, auth)
        assertThat(ConnectorSyncPolicy.decide(st(Availability.NOT_AVAILABLE, ConnectorAuthState.NOT_REQUIRED), 0, null).run).isFalse()
        assertThat(ConnectorSyncPolicy.decide(st(Availability.PARTNER_ONLY, ConnectorAuthState.AUTHORIZED), 0, null).run).isFalse()
        assertThat(ConnectorSyncPolicy.decide(st(Availability.UNVERIFIED, ConnectorAuthState.AUTHORIZED), 0, null).run).isFalse()
        assertThat(ConnectorSyncPolicy.decide(st(Availability.SUPPORTED, ConnectorAuthState.NEEDS_AUTH), 0, null).run).isFalse()
    }

    @Test
    fun dueWhenNeverSyncedOrPastInterval() {
        val ok = ConnectorState("gmail", Availability.SUPPORTED, ConnectorAuthState.AUTHORIZED)
        assertThat(ConnectorSyncPolicy.decide(ok, nowMillis = 0, lastSyncAtMillis = null).reason)
            .isEqualTo(SyncDecisionReason.DUE)
        // 已同步、未到间隔
        val notYet = ConnectorSyncPolicy.decide(ok, nowMillis = 1000L, lastSyncAtMillis = 0L, intervalMillis = 10_000L)
        assertThat(notYet.run).isFalse()
        assertThat(notYet.reason).isEqualTo(SyncDecisionReason.NOT_YET)
        // 超过间隔
        val due = ConnectorSyncPolicy.decide(ok, nowMillis = 20_000L, lastSyncAtMillis = 0L, intervalMillis = 10_000L)
        assertThat(due.run).isTrue()
    }

    @Test
    fun backoffGrowsAndCaps() {
        assertThat(ConnectorSyncPolicy.backoffMillis(0)).isEqualTo(0L)
        assertThat(ConnectorSyncPolicy.backoffMillis(1)).isEqualTo(30_000L)
        assertThat(ConnectorSyncPolicy.backoffMillis(2)).isEqualTo(60_000L)
        assertThat(ConnectorSyncPolicy.backoffMillis(3)).isEqualTo(120_000L)
        assertThat(ConnectorSyncPolicy.backoffMillis(20)).isEqualTo(ConnectorSyncPolicy.MAX_BACKOFF_MILLIS)
    }

    @Test
    fun backoffDefersSyncAfterFailures() {
        val ok = ConnectorState("gmail", Availability.SUPPORTED, ConnectorAuthState.AUTHORIZED)
        // 失败 3 次 → 退避 120s；now 在退避期内 → BACKOFF
        val decision = ConnectorSyncPolicy.decide(
            ok, nowMillis = 60_000L, lastSyncAtMillis = 0L, intervalMillis = 10_000L, consecutiveFailures = 3,
        )
        assertThat(decision.run).isFalse()
        assertThat(decision.reason).isEqualTo(SyncDecisionReason.BACKOFF)
        assertThat(decision.nextDueAtMillis).isEqualTo(120_000L)
    }
}