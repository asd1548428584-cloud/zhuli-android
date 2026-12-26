package com.zhuli.assistant.core.model.connector

/**
 * OAuth 令牌“引用”（方案 2.4/3.2）：只保存指向 SecretStore 的别名的引用，
 * 真正的 access/refresh token 存于 Android Keystore 包装的 SecretStore，绝不明文落库或写日志。
 */
data class OAuthTokenRef(
    val connectorId: String,
    val accessTokenAlias: String,
    val refreshTokenAlias: String?,
    val expiresAtMillis: Long?,
    val scope: String,
) {
    /** 是否已过期（含提前 [skewMillis] 刷新裕量）。 */
    fun isExpired(nowMillis: Long, skewMillis: Long = 60_000L): Boolean =
        expiresAtMillis != null && nowMillis + skewMillis >= expiresAtMillis

    fun canRefresh(): Boolean = !refreshTokenAlias.isNullOrBlank()
}

enum class SyncDecisionReason { DUE, NOT_YET, NEEDS_AUTH, NOT_AVAILABLE, BACKOFF }

data class SyncDecision(val run: Boolean, val reason: SyncDecisionReason, val nextDueAtMillis: Long?)

/**
 * 连接器同步调度策略（本地确定性、纯函数）：结合可用性/授权/上次同步/失败退避决定是否同步。
 * 不对不可用/仅合作方/需授权状态发起同步；失败按指数退避，避免高频轮询与无谓失败。
 */
object ConnectorSyncPolicy {

    val DEFAULT_INTERVAL_MILLIS: Long = 15 * 60_000L
    val MAX_BACKOFF_MILLIS: Long = 6 * 60 * 60_000L

    fun decide(
        state: ConnectorState,
        nowMillis: Long,
        lastSyncAtMillis: Long?,
        intervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
        consecutiveFailures: Int = 0,
    ): SyncDecision {
        if (state.availability == Availability.NOT_AVAILABLE ||
            state.availability == Availability.PARTNER_ONLY ||
            state.availability == Availability.UNVERIFIED
        ) {
            return SyncDecision(false, SyncDecisionReason.NOT_AVAILABLE, null)
        }
        if (!state.canSync) {
            return SyncDecision(false, SyncDecisionReason.NEEDS_AUTH, null)
        }
        if (lastSyncAtMillis == null) {
            return SyncDecision(true, SyncDecisionReason.DUE, null)
        }
        val wait = maxOf(intervalMillis, backoffMillis(consecutiveFailures))
        val due = lastSyncAtMillis + wait
        if (nowMillis < due) {
            val reason = if (consecutiveFailures > 0) SyncDecisionReason.BACKOFF else SyncDecisionReason.NOT_YET
            return SyncDecision(false, reason, due)
        }
        return SyncDecision(true, SyncDecisionReason.DUE, null)
    }

    /** 指数退避：0→0；1→30s；2→60s；3→120s … 封顶 6h。 */
    fun backoffMillis(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= 0) return 0L
        var value = 30_000L
        repeat((consecutiveFailures - 1).coerceAtMost(12)) {
            value = (value * 2).coerceAtMost(MAX_BACKOFF_MILLIS)
        }
        return value.coerceAtMost(MAX_BACKOFF_MILLIS)
    }
}