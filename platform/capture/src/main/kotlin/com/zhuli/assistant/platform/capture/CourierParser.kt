package com.zhuli.assistant.platform.capture

/**
 * 快递取件码本地解析（V1.4 §6.1：原有快递业务入口，只做本地解析/去重/限流）。
 *
 * 纯函数：不写库、不调 AI、不出网；识别常见「凭取件码 …」「取件码：…」「菜鸟驿站 …」等模式。
 */
data class PickupCode(
    /** 取件码本体（如 1234 / A1-2-3）。 */
    val code: String,
    /** 命中的来源描述（如 菜鸟驿站）。 */
    val source: String?,
)

object CourierParser {

    private const val MAX_CODES = 20

    private val PATTERNS: List<Pair<Regex, String?>> = listOf(
        // 「凭取件码 1234」「取件码：A1-2-3」「请使用取件码 8899」
        Regex("(?:请使用|凭|使用|输入)?\\s*取件码\\s*[:：]?\\s*([A-Za-z0-9][A-Za-z0-9\\-]{2,15})") to null,
        // 「取货码/提货码/取码 1234」
        Regex("(?:取货码|提货码|取码)\\s*[:：]?\\s*([A-Za-z0-9][A-Za-z0-9\\-]{2,15})") to null,
        // 「菜鸟驿站/驿站/快递柜/丰巢 …123456」
        Regex("(?:菜鸟驿站|驿站|快递柜|丰巢|快递服务站)[^\\n]{0,30}?(\\d{4,8})") to "快递柜/驿站",
    )

    /** 解析文本中的取件码（按出现顺序去重，最多 [limit] 条）。 */
    fun parsePickupCodes(text: String, limit: Int = MAX_CODES): List<PickupCode> {
        if (text.isBlank()) return emptyList()
        val result = LinkedHashMap<String, PickupCode>()
        for ((pattern, source) in PATTERNS) {
            for (match in pattern.findAll(text)) {
                val code = match.groupValues[1].trim()
                if (code.isEmpty()) continue
                if (!result.containsKey(code)) {
                    result[code] = PickupCode(code = code, source = source ?: match.value.take(24))
                    if (result.size >= limit.coerceAtLeast(1)) return result.values.toList()
                }
            }
        }
        return result.values.toList()
    }
}
