package com.zhuli.assistant.memory

import java.util.Locale

/**
 * P4-C3：本地低风险预筛（纯函数，不访问数据库/网络/模型）。
 *
 * 目的：不是每条聊天消息都值得调用模型做记忆抽取。对明显不含事实信号的短句
 * （空文本、纯标点/表情、寒暄致谢、单字应答、过短的纯文字）直接在本地跳过，
 * 省掉一次抽取调用；任何拿不准的情况一律**不跳过**（宁可多花一次调用，也不漏记忆）。
 *
 * 规则刻意保守：
 * - 只有整条文本完全匹配固定寒暄/应答集合才跳过，不做“包含”判断；
 * - 含数字的短文本不跳过（可能是金额/时间/数量等事实）；
 * - 返回固定原因码，供诊断记录（不记录正文）。
 */
object LocalPreferenceFilter {
    /** 被视为“过短且无数字”的字符数下限（不含空白）。 */
    const val MIN_CHARS: Int = 6

    private val PUNCT_OR_SYMBOL_ONLY = Regex("^[\\p{P}\\p{S}\\s]+$")

    /** 整条消息仅为寒暄/应答（允许重复与尾部标点）。 */
    private val SOCIAL_ONLY = Regex(
        "^(?:你好|您好|嗨|哈喽|hi|hello|hey|在吗|在不在|谢谢|多谢|感谢|好的|好吧|好|嗯|嗯嗯|哦|噢|ok|okay|" +
            "收到|明白|明白了|知道了|哈哈+|呵呵|测试|test|1|啊|呀|的)+[!！。.~～?？、,，\\s]*$",
        RegexOption.IGNORE_CASE,
    )

    /** 返回跳过原因（固定码）；null 表示不跳过，应走正常抽取。 */
    fun skipReason(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return "EMPTY"
        if (PUNCT_OR_SYMBOL_ONLY.matches(trimmed)) return "PUNCT_ONLY"
        if (SOCIAL_ONLY.matches(trimmed.lowercase(Locale.ROOT))) return "SOCIAL_ONLY"
        val visible = trimmed.filterNot { it.isWhitespace() }
        if (visible.length < MIN_CHARS && visible.none { it.isDigit() }) return "TOO_SHORT"
        return null
    }

    fun shouldSkip(text: String): Boolean = skipReason(text) != null
}
