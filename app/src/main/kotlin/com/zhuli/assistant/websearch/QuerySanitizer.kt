package com.zhuli.assistant.websearch

import com.zhuli.assistant.core.privacy.SecretScanner

/**
 * 搜索查询清洗（V1.4 §6.4 相近规则，落到搜索场景）。
 *
 * 顺序：trim → 空 → 硬红线（命中即阻断，不发请求）→ 敏感形态脱敏。
 * - 硬红线复用 [SecretScanner]（API Key / Token / 私钥 / 卡号 / 证件号 / 验证码等）。
 * - 脱敏只针对手机号 / 邮箱 / 地址形态片段（与 EgressGateway.redactSensitiveText 一致），
 *   脱敏后的查询才允许出网；[cleaned] 的文本不含原始敏感片段。
 */
object QuerySanitizer {
    sealed interface Result {
        data object Empty : Result
        data object Blocked : Result
        data class Cleaned(val query: String, val redacted: Boolean) : Result
    }

    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    // B1：覆盖中国大陆手机号与带 + 前缀的国际号码（+81 等）。
    private val PHONE = Regex("(?<![0-9])(?:\\+\\d{1,3}(?:[ -]?\\d){6,14}|1[3-9]\\d{9})(?![0-9])")
    private val ADDRESS_RUN = Regex("[0-9]*[\\u4e00-\\u9fff]+(?:[0-9]+[\\u4e00-\\u9fff]*)*")
    private val ADDRESS_KEYWORDS =
        listOf("省", "市", "区", "县", "镇", "村", "路", "街", "巷", "大道", "道", "小区")
    private val BUILDING_SUFFIX = Regex("[0-9]+[号室楼栋幢]")

    fun clean(rawQuery: String): Result {
        val query = rawQuery.trim()
        if (query.isEmpty()) return Result.Empty
        if (SecretScanner.containsSecret(query)) return Result.Blocked
        val redacted = redactSensitiveText(query)
        return Result.Cleaned(redacted, redacted != query)
    }

    /** 与 EgressGateway 一致：只脱敏手机号/邮箱/地址形态片段，避免整句误伤。 */
    fun redactSensitiveText(text: String): String {
        var out = EMAIL.replace(text) { "[邮箱]" }
        out = PHONE.replace(out) { "[手机号]" }
        out = redactAddressTokens(out)
        return out
    }

    private fun redactAddressTokens(text: String): String {
        if (!text.any { it.code in 0x4E00..0x9FFF }) return text
        return ADDRESS_RUN.replace(text) { match ->
            val run = match.value
            val fragment = addressFragment(run) ?: return@replace run
            run.replace(fragment, "[地址]")
        }
    }

    private fun addressFragment(run: String): String? {
        val ranges = ArrayList<Pair<Int, Int>>()
        for (keyword in ADDRESS_KEYWORDS) {
            var index = run.indexOf(keyword)
            while (index >= 0) {
                ranges.add(index to index + keyword.length)
                index = run.indexOf(keyword, index + 1)
            }
        }
        BUILDING_SUFFIX.find(run)?.let { ranges.add(it.range.first to it.range.last + 1) }
        if (ranges.isEmpty()) return null
        // 关键词前通常还有 1–2 个字的城市/街道前缀（上海市、南京西路）；一并脱敏，避免泄露。
        val first = (ranges.minOf { it.first } - 2).coerceAtLeast(0)
        val last = ranges.maxOf { it.second }
        val fragment = run.substring(first, last)
        return if (fragment.length < 3) run else fragment
    }
}
