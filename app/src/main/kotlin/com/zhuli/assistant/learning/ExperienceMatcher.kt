package com.zhuli.assistant.learning

import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.core.data.repository.LearnedExperienceRecord
import java.util.Locale

/** P5：Chat 命中一条已批准经验的投影（仅标题/类型/分数/正文与风险提示，无工具参数）。 */
data class ExperienceMatch(
    val id: String,
    val title: String,
    val kind: String,
    val score: Double,
    val content: String,
    val requiresPerStepApproval: Boolean,
    /** P5-C2：脱敏后的参数模式摘要（工具链顺序）；空串表示无可用证据。 */
    val pattern: String = "",
)

/**
 * P5：Chat 相似任务的经验匹配（纯函数）。
 *
 * 只匹配 ACTIVE 经验；使用“标题/别名 与用户输入的归一化字符二元组 Dice 相似度”，
 * 大字/数字被归一到 `#`，避免日期/金额不同导致重复指令失配。
 * 只是检索并注入建议/模板，不执行任何工具、不携带参数或审批令牌。
 */
object ExperienceMatcher {
    const val MIN_SCORE: Double = 0.42
    const val MAX_MATCHES: Int = 2
    const val MAX_CONTEXT_CHARS: Int = 600

    fun match(
        userText: String,
        records: List<LearnedExperienceRecord>,
        limit: Int = MAX_MATCHES,
    ): List<ExperienceMatch> {
        val input = normalizeForMatch(userText)
        if (input.length < 2) return emptyList()
        return records.asSequence()
            .filter { it.status == ExperienceStatus.ACTIVE && it.content.isNotBlank() }
            .mapNotNull { record ->
                val texts = (listOf(record.title) + ExperienceAliasCodec.decode(record.aliasesJson))
                    .map { normalizeForMatch(it) }
                    .filter { it.length >= 2 }
                val score = texts.maxOfOrNull { similarity(input, it) } ?: 0.0
                if (score < MIN_SCORE) return@mapNotNull null
                ExperienceMatch(
                    id = record.id,
                    title = record.title,
                    kind = record.kind,
                    score = score,
                    content = record.content.take(MAX_CONTEXT_CHARS),
                    requiresPerStepApproval = experienceRequiresApproval(record.sourceEvidenceJson),
                    pattern = ExperiencePatternPolicy.summarizeFromEvidence(record.sourceEvidenceJson),
                )
            }
            .sortedWith(compareByDescending<ExperienceMatch> { it.score }.thenBy { it.id })
            .take(limit.coerceIn(1, 5))
            .toList()
    }

    fun normalizeForMatch(text: String): String = text.trim().lowercase(Locale.ROOT)
        .replace(Regex("\\d+"), "#")
        .filter { it.isLetterOrDigit() || it == '#' }

    private fun experienceRequiresApproval(sourceEvidenceJson: String?): Boolean =
        ExperienceEvidenceCodec.decode(sourceEvidenceJson)?.requiresPerStepApproval
            ?: listOf("create_reminder", "create_calendar_event", "delete_calendar_event", "update_calendar_event")
                .any { it in (sourceEvidenceJson ?: "") }

    private fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.contains(b) || b.contains(a)) {
            val shorter = minOf(a.length, b.length).toDouble()
            val longer = maxOf(a.length, b.length).toDouble()
            return (0.86 + 0.1 * (shorter / longer)).coerceAtMost(0.98)
        }
        val gramsA = bigrams(a)
        val gramsB = bigrams(b)
        if (gramsA.isEmpty() || gramsB.isEmpty()) return 0.0
        val overlap = gramsA.intersect(gramsB).size
        return (2.0 * overlap) / (gramsA.size + gramsB.size)
    }

    private fun bigrams(text: String): Set<String> {
        if (text.length < 2) return emptySet()
        return (0 until text.length - 1).mapTo(HashSet()) { text.substring(it, it + 2) }
    }
}
