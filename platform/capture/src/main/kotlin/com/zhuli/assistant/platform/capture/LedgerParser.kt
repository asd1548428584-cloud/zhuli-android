package com.zhuli.assistant.platform.capture

/**
 * 账单金额本地解析（V1.4 §6.1：原有账本业务入口，只做本地解析）。
 *
 * 纯函数：不写库、不调 AI、不出网；识别「消费 23.50 元」「支出 ¥12」「收入 ¥100」等。
 */
data class AmountEntry(
    val amount: Double,
    val rawText: String,
    val type: AmountType,
)

enum class AmountType {
    EXPENSE,
    INCOME,
    UNKNOWN,
}

object LedgerParser {

    private const val MAX_ENTRIES = 50

    /** 千分位（1,234.56）或逗号/点小数（12,50）二选一，避免把千分位误读为小数。 */
    private const val AMOUNT = "(?:[0-9]{1,3}(?:,[0-9]{3})+(?:\\.[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)"
    private val EXPENSE_PATTERN =
        Regex("(?:支出|消费|花费|已付|支付|花费了)\\s*[:：]?\\s*(?:人民币|¥|￥|RMB)?\\s*($AMOUNT)")
    private val INCOME_PATTERN =
        Regex("(?:收入|入账|收到|工资|退款)\\s*[:：]?\\s*(?:人民币|¥|￥|RMB)?\\s*($AMOUNT)")
    private val BARE_PATTERN =
        Regex("(?:¥|￥)\\s*($AMOUNT)\\s*元?")

    /** 解析文本中的金额条目（支出优先，其次收入，最后裸金额；重叠只计一次）。 */
    fun parseAmounts(text: String, limit: Int = MAX_ENTRIES): List<AmountEntry> {
        if (text.isBlank()) return emptyList()
        val entries = mutableListOf<AmountEntry>()
        val taken = mutableListOf<IntRange>() // 已占用的字符区间，避免重复计数

        fun overlaps(range: IntRange): Boolean = taken.any { it.first <= range.last && range.first <= it.last }

        for (pattern in listOf(EXPENSE_PATTERN, INCOME_PATTERN, BARE_PATTERN)) {
            for (match in pattern.findAll(text)) {
                val range = match.range
                if (overlaps(range)) continue
                val raw = match.value.trim()
                val amount = parseAmount(match.groupValues[1]) ?: continue
                val type = when (pattern) {
                    EXPENSE_PATTERN -> AmountType.EXPENSE
                    INCOME_PATTERN -> AmountType.INCOME
                    else -> AmountType.UNKNOWN
                }
                entries += AmountEntry(amount, raw, type)
                taken += range
                if (entries.size >= limit) return entries
            }
        }
        return entries
    }

    /** 千分位/逗号小数 → Double；非法返回 null。 */
    private fun parseAmount(raw: String): Double? {
        val value = raw.trim()
        val normalized = when {
            value.contains(',') && value.contains('.') -> value.replace(",", "")
            Regex("^[0-9]{1,3}(,[0-9]{3})+$").matches(value) -> value.replace(",", "")
            else -> value.replace(',', '.')
        }
        val amount = normalized.toDoubleOrNull() ?: return null
        if (!amount.isFinite() || amount <= 0) return null
        return amount
    }
}
