package com.zhuli.assistant.core.brief

enum class BriefKind { DAILY, WEEKLY }

/**
 * 简报的一条数据摘要。所有数字都必须由调用方从本地数据库统计得到；
 * 空数据时不得编造。sourceRefs 用于"可追溯来源"，不含正文。
 */
data class BriefItem(
    val title: String,
    val detail: String,
    val count: Int = 1,
    val sourceRefs: List<String> = emptyList(),
)

data class BriefSection(
    val title: String,
    val items: List<BriefItem>,
)

data class BriefDraft(
    val kind: BriefKind,
    val periodLabel: String,
    val generatedAt: Long,
    val sections: List<BriefSection>,
)

enum class SuggestionKind { TASK_DUE, SCHEDULE_CONFLICT, PROJECT_STALLED, HABIT_CHANGE, MEMORY_CONFLICT, OTHER }
enum class SuggestionPriority { LOW, NORMAL, HIGH, USER_DEFINED_EMERGENCY }

data class ProactiveSuggestion(
    val id: String,
    val kind: SuggestionKind,
    val title: String,
    val body: String,
    val priority: SuggestionPriority,
    val sourceRefs: List<String> = emptyList(),
    val createdAt: Long,
)

enum class QuietHoursDecision { ALLOWED, SUPPRESSED_QUIET_HOURS, SUPPRESSED_RATE_LIMITED }
