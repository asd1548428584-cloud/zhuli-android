package com.zhuli.assistant.learning

import com.zhuli.assistant.core.privacy.SecretScanner

/**
 * 经验/常用指令新增输入的纯校验（A9 / §7.7）。
 *
 * 只产出固定错误码，不把用户内容或秘密原文带回 UI；秘密检测复用 core:privacy.SecretScanner。
 */
object LearningInputValidator {
    const val CODE_EMPTY_TITLE: String = "EMPTY_TITLE"
    const val CODE_EMPTY_CONTENT: String = "EMPTY_CONTENT"
    const val CODE_TITLE_TOO_LONG: String = "TITLE_TOO_LONG"
    const val CODE_CONTENT_TOO_LONG: String = "CONTENT_TOO_LONG"
    const val CODE_SECRET_DETECTED: String = "SECRET_DETECTED"
    const val CODE_INVALID_KIND: String = "INVALID_EXPERIENCE_KIND"

    const val MAX_TITLE_LENGTH: Int = 80
    const val MAX_CONTENT_LENGTH: Int = 2_000

    /** 合法经验类型（与 core:data.ExperienceKind 对齐）。 */
    val SUPPORTED_KINDS: Set<String> = setOf("EXPERIENCE", "INSTRUCTION")

    /**
     * 校验标题/内容/类型；通过返回 null，失败返回固定错误码。
     * 顺序：类型 → 长度 → 秘密。秘密永远最后检查，绝不因其它错误跳过。
     */
    fun validate(title: String, content: String, kind: String): String? {
        if (kind !in SUPPORTED_KINDS) return CODE_INVALID_KIND
        val cleanTitle = title.trim()
        val cleanContent = content.trim()
        if (cleanTitle.isEmpty()) return CODE_EMPTY_TITLE
        if (cleanContent.isEmpty()) return CODE_EMPTY_CONTENT
        if (cleanTitle.length > MAX_TITLE_LENGTH) return CODE_TITLE_TOO_LONG
        if (cleanContent.length > MAX_CONTENT_LENGTH) return CODE_CONTENT_TOO_LONG
        if (containsSecret(cleanTitle) || containsSecret(cleanContent)) return CODE_SECRET_DETECTED
        return null
    }

    /** 秘密检测；单独暴露便于测试与组合。 */
    fun containsSecret(text: String): Boolean = SecretScanner.containsSecret(text)
}
