package com.zhuli.assistant.core.memory

import com.zhuli.assistant.core.privacy.SecretScanner

/**
 * 长期记忆敏感值策略（§7.6 / §26.3：秘密值绝不让进入长期记忆）。
 *
 * 复用 core:privacy 的 [SecretScanner]（API Key/Token/JWT/银行卡/证件号/验证码），
 * 再补充手机号与密码类关键词。命中即拒绝保存（fail-closed），不做“脱敏后保存”。
 * 不复制未来 EgressGateway 的类，也不依赖 core:data。
 */
object SensitiveMemoryPolicy {

    /** 手机号形态（中国大陆 11 位，或带 + 前缀的国际号码）。 */
    private val PHONE = Regex("(?<![0-9])(?:\\+\\d{1,3}(?:[ -]?\\d){6,14}|1[3-9]\\d{9})(?![0-9])")

    /** 命中即视为秘密的谓词/值关键词（大小写不敏感）。 */
    val BANNED_KEYWORDS = listOf(
        "密码", "口令", "api key", "apikey", "api_key", "token", "令牌",
        "私钥", "私钥文件", "passphrase", "passwd",
        "验证码", "校验码", "动态码", "取款密码", "支付密码", "交易密码",
        "信用卡号", "银行卡号", "卡号", "证件号", "身份证号", "口令",
    )

    /** 判断文本是否含秘密形态。 */
    fun isSensitive(text: String): Boolean {
        if (text.isBlank()) return false
        if (PHONE.containsMatchIn(text)) return true
        if (BANNED_KEYWORDS.any { text.contains(it, ignoreCase = true) }) return true
        return SecretScanner.containsSecret(text)
    }

    /** 脱敏（仅用于修订摘要等派生文本，不用于保存事实值）。 */
    fun redact(text: String): String = SecretScanner.redact(text)

    /** 返回候选中命中的敏感字段名列表（用于诊断/拒绝详情）。 */
    fun sensitiveFields(candidate: MemoryCandidate): List<String> {
        val fields = linkedMapOf<String, String>()
        fields["predicate"] = candidate.predicate
        fields["value"] = candidate.value
        fields["qualifier"] = candidate.qualifier ?: ""
        fields["subjectName"] = candidate.subjectName ?: ""
        candidate.evidenceRefs.forEach { ref ->
            if (ref.excerpt != null) fields["excerpt:${ref.sourceId}"] = ref.excerpt
        }
        return fields.filterValues { isSensitive(it) }.keys.toList()
    }
}
