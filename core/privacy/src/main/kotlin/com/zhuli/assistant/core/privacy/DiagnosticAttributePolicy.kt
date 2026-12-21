package com.zhuli.assistant.core.privacy

/**
 * 诊断事件属性的最小化/白名单策略。
 *
 * 只允许短 ASCII 键和值；任何可能携带正文、标题、消息、查询、提示词的键一律丢弃；
 * 命中秘密值形态的值也丢弃。A0 的数据库表没有“正文”列，这是第二道防线。
 */
object DiagnosticAttributePolicy {
    const val MAX_ATTRIBUTES: Int = 16

    private val KEY = Regex("^[a-z][a-zA-Z0-9_]{0,31}$")
    private val SAFE_VALUE = Regex("^[A-Za-z0-9_.:/+=-]{1,64}$")
    private val BANNED_KEY_PARTS = listOf(
        "content", "text", "title", "body", "message", "password", "passwd", "secret",
        "token", "key", "cookie", "authorization", "phone", "address", "email", "name",
        "query", "url", "prompt", "argument", "result", "sms", "notify", "summary",
    )

    fun sanitize(attributes: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((key, value) in attributes) {
            if (out.size >= MAX_ATTRIBUTES) break
            val lowerKey = key.lowercase()
            if (!KEY.matches(key)) continue
            if (BANNED_KEY_PARTS.any { lowerKey.contains(it) }) continue
            if (!SAFE_VALUE.matches(value)) continue
            if (SecretScanner.containsSecret(value)) continue
            out[key] = value
        }
        return out
    }
}
