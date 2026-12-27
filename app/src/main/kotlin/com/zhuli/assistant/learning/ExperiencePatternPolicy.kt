package com.zhuli.assistant.learning

import com.zhuli.assistant.core.privacy.SecretScanner
import java.util.Locale

/**
 * P5-C2：经验「参数模式」摘要（纯函数、脱敏）。
 *
 * 经验只记录“执行过哪些工具、按什么顺序”的结构化模式，不记录也不复用旧参数值：
 * - 工具 id 必须是小写白名单格式（[a-z][a-z0-9_]{1,63}），其他一律丢弃；
 * - 含秘密特征（SecretScanner 命中）的串丢弃；
 * - 去重、最多 [MAX_TOOLS] 个、总长度 ≤ [MAX_PATTERN_CHARS]；
 * - 没有可用工具 id 时返回空串（调用方不展示该字段）。
 *
 * 该模式只用于在提示词里告诉模型“这类经验通常按这几个工具的先后顺序完成”，
 * 实际参数仍需每次由模型重新生成并经风险分级/逐次审批。
 */
object ExperiencePatternPolicy {
    const val MAX_TOOLS: Int = 6
    const val MAX_PATTERN_CHARS: Int = 160

    private val SAFE_TOOL = Regex("^[a-z][a-z0-9_]{1,63}$")

    fun summarize(toolIds: List<String>): String {
        val safe = toolIds.asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() && SAFE_TOOL.matches(it) && !SecretScanner.containsSecret(it) }
            .distinct()
            .take(MAX_TOOLS)
            .toList()
        if (safe.isEmpty()) return ""
        return ("工具链：" + safe.joinToString(" → ")).take(MAX_PATTERN_CHARS)
    }

    fun summarizeFromEvidence(sourceEvidenceJson: String?): String =
        summarize(ExperienceEvidenceCodec.decode(sourceEvidenceJson)?.toolIds.orEmpty())
}
