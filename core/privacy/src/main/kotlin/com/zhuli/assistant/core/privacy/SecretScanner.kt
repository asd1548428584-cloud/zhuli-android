package com.zhuli.assistant.core.privacy

/**
 * 秘密值扫描/遮盖的 A0 基线。
 *
 * 只返回位置与类别，不保存命中原文；调用方得到的是已遮盖的文本。完整出网隐私管线
 * （EgressGateway：完整请求体扫描、白名单结构、fail-closed）在 A2 实现；A2 的硬红线
 * 检查复用本扫描器的全部模式（含 OAuth token / Cookie / 明文凭据字段等扩展）。
 */
object SecretScanner {
    enum class SecretKind {
        PRIVATE_KEY,
        API_KEY,
        GITHUB_TOKEN,
        GOOGLE_API_KEY,
        AWS_ACCESS_KEY,
        JWT,
        AUTHORIZATION_HEADER,
        BANK_CARD,
        NATIONAL_ID,
        VERIFICATION_CODE,
        OAUTH_TOKEN,
        COOKIE,
        CREDENTIAL_FIELD,
    }

    data class Span(val kind: SecretKind, val start: Int, val end: Int) {
        init {
            require(start in 0..end)
        }
    }

    private val simplePatterns: List<Pair<SecretKind, Regex>> = listOf(
        SecretKind.PRIVATE_KEY to Regex(
            "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----",
        ),
        SecretKind.API_KEY to Regex("\\bsk-(?:proj-|ant-|live-|test-)?[A-Za-z0-9_-]{20,}\\b"),
        SecretKind.API_KEY to Regex("\\bsk_(?:live|test)_[A-Za-z0-9]{16,}\\b"),
        SecretKind.GITHUB_TOKEN to Regex(
            "\\b(?:gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{40,})\\b",
        ),
        SecretKind.GOOGLE_API_KEY to Regex("\\bAIza[0-9A-Za-z_-]{30,}\\b"),
        SecretKind.AWS_ACCESS_KEY to Regex("\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b"),
        SecretKind.JWT to Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b"),
        SecretKind.AUTHORIZATION_HEADER to Regex("(?i)\\b(?:Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]{16,}"),
        SecretKind.NATIONAL_ID to Regex(
            "(?<![0-9])[1-9][0-9]{5}(?:19|20)[0-9]{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12][0-9]|3[01])[0-9]{3}[0-9Xx](?![0-9])",
        ),
        SecretKind.OAUTH_TOKEN to Regex(
            "(?i)\\b(?:access|refresh|id|client)[_-]?token\\s*[\"']?\\s*[:=]\\s*[\"']?[A-Za-z0-9._~+/=-]{16,}",
        ),
        SecretKind.COOKIE to Regex(
            "(?i)\\b(?:cookie|session[-_]?(?:id|token)|jsessionid|phpsessid)\\s*[\"']?\\s*[:=]\\s*[\"']?[A-Za-z0-9._~+/=-]{8,}",
        ),
        SecretKind.CREDENTIAL_FIELD to Regex(
            "(?i)\\b(?:api[-_]?key|secret|password|passwd|pwd|private[-_]?key|token)\\s*[\"']?\\s*[:=]\\s*[\"']?[A-Za-z0-9._~+/=-]{8,}",
        ),
    )

    private val cardCandidate = Regex("(?<![0-9])(?:[0-9][ -]?){12,19}(?![0-9])")

    private val verificationCode = Regex(
        "(?:验证码|校验码|动态码|安全码|verification\\s*code|OTP|otp)\\s*(?:是|为|:|：)?\\s*([0-9]{4,8})",
    )

    fun scan(text: String): List<Span> {
        if (text.isEmpty()) return emptyList()
        val spans = ArrayList<Span>()
        for ((kind, pattern) in simplePatterns) {
            pattern.findAll(text).forEach { match ->
                spans.add(Span(kind, match.range.first, match.range.last + 1))
            }
        }
        cardCandidate.findAll(text).forEach { match ->
            var end = match.range.last + 1
            while (end > match.range.first && !text[end - 1].isDigit()) end--
            val digits = text.substring(match.range.first, end).filter { it.isDigit() }
            if (digits.length in 13..19 && luhnValid(digits)) {
                spans.add(Span(SecretKind.BANK_CARD, match.range.first, end))
            }
        }
        verificationCode.findAll(text).forEach { match ->
            val digits = match.groups[1] ?: return@forEach
            spans.add(Span(SecretKind.VERIFICATION_CODE, digits.range.first, digits.range.last + 1))
        }
        return spans.sortedWith(compareBy<Span> { it.start }.thenBy { it.end })
    }

    fun containsSecret(text: String): Boolean = scan(text).isNotEmpty()

    fun redact(text: String, placeholder: String = "[已屏蔽敏感值]"): String {
        val spans = scan(text)
        if (spans.isEmpty()) return text
        val out = StringBuilder(text.length + placeholder.length)
        var cursor = 0
        for (span in spans) {
            if (span.end <= cursor) continue
            val start = maxOf(span.start, cursor)
            if (start > cursor) out.append(text, cursor, start)
            out.append(placeholder)
            cursor = span.end
        }
        if (cursor < text.length) out.append(text, cursor, text.length)
        return out.toString()
    }

    private fun luhnValid(digits: String): Boolean {
        var sum = 0
        var double = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (double) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            double = !double
        }
        return sum % 10 == 0
    }
}
