package com.zhuli.assistant.platform.capture

/**
 * 采集硬红线早筛（V1.4 §5.4 / §6.3 D3）。
 *
 * 密码、短信/邮箱验证码、API Key、Token、Cookie、私钥、银行卡完整号、证件完整号码
 * 属于硬红线：必须在采集时本地遮盖具体值，不把原值继续写入普通消息副本、来源分析载荷或长期存储。
 * 手机号/地址等 D2 数据保持原文（出网脱敏由 EgressGateway 负责，不在本层处理）。
 *
 * 本对象全部为纯函数，可在 JVM 单测中直接验证。
 */

object CapturedSourceSanitizer {

    /** 遮盖占位符。 */
    const val REDACTED = "████"

    /** metadata 中记录早筛命中次数。 */
    const val META_REDACTED_COUNT = "sanitizedHardRedlines"

    private const val MAX_VALUE_LEN = 64

    // ---- 模式定义（顺序即替换顺序） -------------------------------------------

    /** 私钥块整体遮盖。 */
    private val PRIVATE_KEY_BLOCK =
        Regex("(?s)-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----.*?-----END [A-Z0-9 ]*PRIVATE KEY-----")

    /** JWT 三段式令牌。 */
    private val JWT = Regex("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}")

    /** 验证码/校验码/动态码（含中英文关键词）。 */
    private val VERIFICATION_CODE =
        Regex("(验证码|校验码|动态码|校验口令|verification code|security code)\\s*[是为:：]?\\s*(\\d{4,8})")

    /** 密码/口令赋值。 */
    private val PASSWORD =
        Regex("(密码|口令|password|passwd|pwd)\\s*[:：=]\\s*(\\S{" + 4 + ",$MAX_VALUE_LEN})", RegexOption.IGNORE_CASE)

    /** API Key / Secret / Token 等凭据赋值。 */
    private val SECRET_ASSIGNMENT =
        Regex("(api[_-]?key|secret[_-]?key|access[_-]?key|access[_-]?token|auth[_-]?token|client[_-]?secret|apikey)\\s*[:：=]\\s*([A-Za-z0-9_\\-./=+" + "]{8,$MAX_VALUE_LEN})", RegexOption.IGNORE_CASE)

    /** Bearer 令牌。 */
    private val BEARER = Regex("(?i)Bearer\\s+[A-Za-z0-9_\\-.=/+" + "]{20,$MAX_VALUE_LEN}")

    /** 银行卡完整号（62 银联 16-19 位、Visa 16 位、MasterCard 16 位、Amex 14 位）。 */
    private val BANK_CARD =
        Regex("\\b(?:62\\d{14,17}|4\\d{15}|5[1-5]\\d{14}|3[47]\\d{12})\\b")

    /** 中国大陆身份证完整号码（18 位）。 */
    private val ID_NUMBER = Regex("\\b\\d{17}[\\dXx]\\b")

    private val PATTERNS: List<Regex> = listOf(
        PRIVATE_KEY_BLOCK,
        JWT,
        VERIFICATION_CODE,
        PASSWORD,
        SECRET_ASSIGNMENT,
        BEARER,
        BANK_CARD,
        ID_NUMBER,
    )

    /** 文本是否命中任一硬红线模式（未做替换）。 */
    fun containsHardRedline(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return PATTERNS.any { it.containsMatchIn(text) }
    }

    /**
     * 遮盖文本中的硬红线值，返回处理后的新文本。
     * 未命中时原样返回；命中时具体值替换为占位符，描述词（验证码/密码等）保留。
     */
    fun sanitizeText(text: String?): String {
        if (text.isNullOrBlank()) return text ?: ""
        var result = text
        // 验证码：保留“验证码”前缀，仅遮盖数字。
        result = VERIFICATION_CODE.replace(result) { "验证码 $REDACTED" }
        // 密码/凭据：保留键名，遮盖值。
        result = PASSWORD.replace(result) { "${it.groupValues[1]}: $REDACTED" }
        result = SECRET_ASSIGNMENT.replace(result) { "${it.groupValues[1]}: $REDACTED" }
        result = BEARER.replace(result) { "Bearer $REDACTED" }
        // 整体类：私钥块 / JWT / 卡号 / 证件号直接遮盖。
        result = PRIVATE_KEY_BLOCK.replace(result, REDACTED)
        result = JWT.replace(result, REDACTED)
        result = BANK_CARD.replace(result, REDACTED)
        result = ID_NUMBER.replace(result, REDACTED)
        return result
    }

    /** 统计文本命中的硬红线命中数（用于 metadata 留痕，不记录原文）。 */
    fun redlineHitCount(text: String?): Int {
        if (text.isNullOrBlank()) return 0
        var count = 0
        for (pattern in PATTERNS) {
            count += pattern.findAll(text).count()
        }
        return count
    }

    /**
     * 对完整采集对象做早筛：标题与正文中的硬红线值全部遮盖，
     * metadata 记录命中次数（不保留任何原值）。
     */
    fun sanitize(capture: CapturedSource): CapturedSource {
        val sanitizedTitle = sanitizeText(capture.title)
        val sanitizedText = sanitizeText(capture.contentText)
        val hits = redlineHitCount(capture.contentText) + redlineHitCount(capture.title)
        val metadata = if (hits > 0) capture.metadata + (META_REDACTED_COUNT to hits.toString()) else capture.metadata
        return capture.copy(
            title = sanitizedTitle,
            contentText = sanitizedText,
            metadata = metadata,
        )
    }
}
