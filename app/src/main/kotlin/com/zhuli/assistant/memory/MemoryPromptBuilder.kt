package com.zhuli.assistant.memory

import com.zhuli.assistant.core.memory.MemoryEvidenceRole
import com.zhuli.assistant.core.memory.MemoryExtractionSchema
import com.zhuli.assistant.core.memory.SourceTrust

/**
 * 记忆抽取提示词构造（纯函数，便于 JVM 测试）。
 *
 * system = MemoryExtractionSchema.SYSTEM_PROMPT + 输出 JSON Schema 文本；
 * user = 来源元数据 + 正文（正文属于用户数据，出网时由 EgressRequestOptions 显式授权）。
 */
object MemoryPromptBuilder {

    /** 送进模型的正文上限（字符）。 */
    const val USER_TEXT_MAX_CHARS: Int = 12_000

    /** 证据摘录上限（字符）。 */
    const val EXCERPT_MAX_CHARS: Int = 120

    fun buildSystemMessage(): String =
        """
        ${MemoryExtractionSchema.SYSTEM_PROMPT}

        输出必须严格符合下面的 JSON Schema；只输出 JSON，不要输出任何解释：
        ${MemoryExtractionSchema.OUTPUT_JSON_SCHEMA}
        """.trimIndent()

    /** 抽取输入：一条未删除来源。 */
    data class SourcePayload(
        val sourceId: String,
        val sourceType: String,
        val title: String?,
        val text: String,
    )

    fun buildUserMessage(source: SourcePayload): String = buildString {
        append("来源ID：").append(source.sourceId).append('\n')
        append("来源类型：").append(source.sourceType).append('\n')
        source.title?.takeIf { it.isNotBlank() }?.let {
            append("标题：").append(it).append('\n')
        }
        append("正文：\n").append(source.text)
    }

    /** 截断正文并附标记；截断不丢关键前缀。 */
    fun truncate(text: String, maxChars: Int = USER_TEXT_MAX_CHARS): String =
        if (text.length <= maxChars) text else text.take(maxChars) + "…（已截断）"

    /**
     * 来源类型 → 信任级别（B1 安全修复）。
     *
     * 只有用户在本应用内直接输入（CHAT）才视为用户陈述。用户从其它应用“分享”过来的内容
     * （网页、他人转发的文本、其它 App 正文）属于外部未验证资料，不得当成用户本人事实；
     * 通知、短信等一律外部来源。
     */
    fun sourceTrustForSourceType(sourceType: String): SourceTrust = when (sourceType.uppercase()) {
        "CHAT" -> SourceTrust.USER_EXPLICIT
        else -> SourceTrust.EXTERNAL_DATA
    }

    /** 默认证据角色：用户陈述 / 用户确认 / 外部来源。 */
    fun evidenceRoleFor(sourceTrust: SourceTrust): MemoryEvidenceRole = when (sourceTrust) {
        SourceTrust.USER_EXPLICIT -> MemoryEvidenceRole.USER_STATEMENT
        SourceTrust.USER_CONFIRMED -> MemoryEvidenceRole.USER_CONFIRMATION
        else -> MemoryEvidenceRole.EXTERNAL_SOURCE
    }
}
