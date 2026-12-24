package com.zhuli.assistant.learning

import com.zhuli.assistant.core.brief.BriefKind
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.data.repository.ReminderStatus
import com.zhuli.assistant.core.data.repository.SourceSummary
import com.zhuli.assistant.core.data.repository.UsageSummary
import com.zhuli.assistant.di.AppContainer
import java.time.Instant
import java.time.ZoneId
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters

/**
 * 本地简报（A9）：收集本地统计 → BriefDraft → 纯文本排版；不调用模型、不编造数字。
 *
 * 说明：本地排版器与 core:brief.BriefComposer 等价（:app 已依赖 :core:brief，可按需切换）。
 * AI 生成见 BriefAiService：无 Provider/Key/预算/API 错误/隐私阻断时回退本模板文本。
 */
data class BriefItem(
    val title: String,
    val detail: String = "",
    val count: Int = 1,
    val sourceRefs: List<String> = emptyList(),
)

data class BriefSection(
    val title: String,
    val items: List<BriefItem>,
)

data class BriefDraft(
    val kind: String,
    val periodLabel: String,
    val generatedAt: Long,
    val sections: List<BriefSection>,
)

data class BriefData(
    val source: SourceSummary,
    val pendingReminders: Int,
    val dueReminders: Int,
    val memoryFactCount: Int,
    val memoryFactSamples: List<String>,
    val usage: UsageSummary,
    val nowMillis: Long,
    /** 本周（周一起）API 预估成本，微元；日报为 0。 */
    val weekCostMicros: Long = 0,
    /** 本周 API 请求数（usage.recent(500) 按 requestedAt 过滤；单周超 500 条会少算，只报可算的）。 */
    val weekRequests: Int = 0,
    /** 时间窗内新增来源数（sources.recent(500) 过滤 capturedAt）。 */
    val recentSourceCount: Int = 0,
    /** 时间窗内最近来源标题（最多 5 条，可为空；只标题，不含正文）。 */
    val recentSourceTitles: List<String> = emptyList(),
    /** 与 memoryFactSamples 对应的记忆事实 ID（云端上下文按 MemoryApiAccessPolicy 过滤用）。 */
    val memoryFactIds: List<String> = emptyList(),
) {
    /** 本地是否完全没有可汇总内容（来源/提醒/记忆全空）；为空时不浪费 API 调用。 */
    fun isEmpty(): Boolean =
        source.totalActive == 0 &&
            pendingReminders == 0 &&
            dueReminders == 0 &&
            memoryFactCount == 0 &&
            recentSourceCount == 0
}

/** 与 core:brief.BriefComposer 等价的纯排版器（本地，不依赖 Android）。 */
object BriefTextComposer {
    const val MAX_CHARS: Int = 6_000

    fun compose(draft: BriefDraft): String {
        val header = if (draft.kind == "WEEKLY") "zhuli 每周回顾" else "zhuli 今日简报"
        val out = StringBuilder()
        out.append(header).append(" · ").append(draft.periodLabel).append('\n')
        val nonEmptySections = draft.sections.filter { it.items.isNotEmpty() }
        if (nonEmptySections.isEmpty()) {
            out.append("这段时间没有可汇总的数据。\n")
            return clip(out.toString())
        }
        for (section in nonEmptySections) {
            out.append('\n').append("【").append(section.title).append("】\n")
            section.items.forEach { item ->
                out.append("· ").append(item.title)
                if (item.detail.isNotBlank()) out.append("：").append(item.detail)
                if (item.count > 1) out.append("（").append(item.count).append(" 条）")
                out.append('\n')
                if (item.sourceRefs.isNotEmpty()) {
                    out.append("  来源：").append(item.sourceRefs.take(3).joinToString("、")).append('\n')
                }
            }
        }
        out.append('\n').append("以上数字来自本地数据库统计；空数据不会生成推测。")
        return clip(out.toString())
    }

    private fun clip(text: String): String =
        if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS - 2) + "…"
}

/** 纯构造：从本地统计生成 BriefDraft；空数据 section 留空，不编造。 */
object BriefDraftBuilder {
    fun buildDaily(data: BriefData, periodLabel: String? = null): BriefDraft {
        val label = periodLabel ?: defaultPeriodLabel(data.nowMillis)
        val sections = mutableListOf<BriefSection>()

        sections += BriefSection(
            title = "本地来源",
            items = buildList {
                add(
                    BriefItem(
                        title = "有效来源",
                        detail = if (data.source.totalActive > 0) "共 ${data.source.totalActive} 条" else "暂无",
                        count = data.source.totalActive,
                    ),
                )
                data.source.byType.forEach { (type, count) ->
                    add(BriefItem(title = type, detail = "${count} 条", count = count))
                }
            },
        )

        sections += BriefSection(
            title = "提醒",
            items = buildList {
                add(
                    BriefItem(
                        title = "待处理提醒",
                        detail = if (data.pendingReminders > 0) "${data.pendingReminders} 条待处理" else "无待处理",
                        count = data.pendingReminders,
                    ),
                )
                add(
                    BriefItem(
                        title = "已到时提醒",
                        detail = if (data.dueReminders > 0) "${data.dueReminders} 条已到时" else "无已到时",
                        count = data.dueReminders,
                    ),
                )
            },
        )

        sections += BriefSection(
            title = "记忆事实",
            items = buildList {
                add(
                    BriefItem(
                        title = "ACTIVE 事实",
                        detail = if (data.memoryFactCount > 0) "共 ${data.memoryFactCount} 条" else "暂无",
                        count = data.memoryFactCount,
                    ),
                )
                data.memoryFactSamples.forEach { sample ->
                    add(BriefItem(title = sample, count = 1))
                }
            },
        )

        sections += BriefSection(
            title = "API 用量",
            items = buildList {
                add(
                    BriefItem(
                        title = "今日请求",
                        detail = "${data.usage.todayRequests} 次",
                        count = data.usage.todayRequests,
                    ),
                )
                add(
                    BriefItem(
                        title = "今日预估成本",
                        detail = formatMicros(data.usage.todayCostMicros),
                    ),
                )
                add(
                    BriefItem(
                        title = "累计请求",
                        detail = "${data.usage.totalRequests} 次",
                        count = data.usage.totalRequests,
                    ),
                )
            },
        )

        return BriefDraft(
            kind = "DAILY",
            periodLabel = label,
            generatedAt = data.nowMillis,
            sections = sections,
        )
    }

    /**
     * 周报草稿（纯构造）。weekStart 为本周一 0 点；周报只汇总可算的数字：
     * 本周 API 请求/费用、累计记忆数、活跃提醒数、时间窗内新增来源数。
     */
    fun buildWeekly(data: BriefData, weekStart: Long, now: Long, periodLabel: String? = null): BriefDraft {
        val label = periodLabel ?: defaultWeeklyPeriodLabel(weekStart, now)
        val sections = mutableListOf<BriefSection>()

        sections += BriefSection(
            title = "本地来源",
            items = buildList {
                add(
                    BriefItem(
                        title = "有效来源",
                        detail = if (data.source.totalActive > 0) "共 ${data.source.totalActive} 条" else "暂无",
                        count = data.source.totalActive,
                    ),
                )
                data.source.byType.forEach { (type, count) ->
                    add(BriefItem(title = type, detail = "${count} 条", count = count))
                }
                if (data.recentSourceCount > 0) {
                    add(
                        BriefItem(
                            title = "本周新增来源",
                            detail = "${data.recentSourceCount} 条",
                            count = data.recentSourceCount,
                        ),
                    )
                }
                data.recentSourceTitles.forEach { title ->
                    add(BriefItem(title = title, count = 1))
                }
            },
        )

        sections += BriefSection(
            title = "提醒",
            items = buildList {
                add(
                    BriefItem(
                        title = "待处理提醒",
                        detail = if (data.pendingReminders > 0) "${data.pendingReminders} 条待处理" else "无待处理",
                        count = data.pendingReminders,
                    ),
                )
                add(
                    BriefItem(
                        title = "已到时提醒",
                        detail = if (data.dueReminders > 0) "${data.dueReminders} 条已到时" else "无已到时",
                        count = data.dueReminders,
                    ),
                )
            },
        )

        sections += BriefSection(
            title = "记忆事实",
            items = buildList {
                add(
                    BriefItem(
                        title = "ACTIVE 事实（累计）",
                        detail = if (data.memoryFactCount > 0) "共 ${data.memoryFactCount} 条" else "暂无",
                        count = data.memoryFactCount,
                    ),
                )
                data.memoryFactSamples.forEach { sample ->
                    add(BriefItem(title = sample, count = 1))
                }
            },
        )

        sections += BriefSection(
            title = "API 用量（本周）",
            items = buildList {
                add(
                    BriefItem(
                        title = "本周请求",
                        detail = "${data.weekRequests} 次",
                        count = data.weekRequests,
                    ),
                )
                add(
                    BriefItem(
                        title = "本周预估成本",
                        detail = formatMicros(data.weekCostMicros),
                    ),
                )
                add(
                    BriefItem(
                        title = "今日请求",
                        detail = "${data.usage.todayRequests} 次",
                        count = data.usage.todayRequests,
                    ),
                )
                add(
                    BriefItem(
                        title = "累计请求",
                        detail = "${data.usage.totalRequests} 次",
                        count = data.usage.totalRequests,
                    ),
                )
            },
        )

        return BriefDraft(
            kind = "WEEKLY",
            periodLabel = label,
            generatedAt = now,
            sections = sections,
        )
    }

    private fun defaultPeriodLabel(nowMillis: Long): String =
        Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    private fun defaultWeeklyPeriodLabel(weekStart: Long, now: Long): String {
        val zone = ZoneId.systemDefault()
        val from = Instant.ofEpochMilli(weekStart).atZone(zone).toLocalDate().toString()
        val to = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        return "$from ~ $to"
    }

    internal fun formatMicros(micros: Long): String {
        if (micros <= 0) return "0"
        val whole = micros / 1_000_000
        val frac = (micros % 1_000_000) / 100_000
        return when {
            whole == 0L -> "${frac}×0.1 元"
            frac == 0L -> "$whole 元"
            else -> "$whole.$frac 元"
        }
    }
}

/** 本地简报服务：读取本地仓储 → BriefData → BriefDraft → 文本（不调用模型）。 */
class BriefService {
    suspend fun generateDaily(
        handle: AppContainer.Bootstrapped,
        nowMillis: Long = System.currentTimeMillis(),
    ): String =
        composeLocal(BriefKind.DAILY, collect(BriefKind.DAILY, handle, nowMillis))

    /**
     * 收集本地统计（纯本地读，不调用模型）。weekStartMillis 仅周报需要（本周一 0 点）；
     * 调用方未给时按本周一推算。
     */
    suspend fun collect(
        kind: BriefKind,
        handle: AppContainer.Bootstrapped,
        nowMillis: Long = System.currentTimeMillis(),
        weekStartMillis: Long? = null,
    ): BriefData {
        val memoryRepository = MemoryRepository(
            candidateDao = handle.database.memoryCandidateDao(),
            factDao = handle.database.memoryFactDao(),
            evidenceDao = handle.database.memoryEvidenceDao(),
            relationDao = handle.database.memoryRelationDao(),
            entityDao = handle.database.memoryEntityDao(),
            revisionDao = handle.database.memoryRevisionDao(),
            embeddingDao = handle.database.memoryEmbeddingDao(),
        )
        val reminderRepository = ReminderRepository(handle.database.reminderDao())

        val sourceSummary = handle.sources.summary()
        val reminders = reminderRepository.list()
        val pendingReminders = reminders.count { it.status == ReminderStatus.PENDING }
        val dueReminders = reminders.count { it.status == ReminderStatus.PENDING && it.triggerAt <= nowMillis }
        val facts = memoryRepository.getFacts(includeInactive = false, limit = 20)
        val sampleFacts = facts.take(5)
        val memoryFactSamples = sampleFacts.map { fact ->
            val subject = fact.subjectName?.takeIf { it.isNotBlank() } ?: "（未命名主体）"
            "${subject} · ${fact.predicate}: ${fact.value}".truncate(FACT_SAMPLE_MAX_CHARS)
        }
        val memoryFactIds = sampleFacts.map { it.id }
        val usage = handle.usage.summary(nowMillis)

        // 时间窗：周报=本周一 0 点起；日报=今日 0 点起。
        val windowStartMillis = weekStartMillis
            ?: if (kind == BriefKind.WEEKLY) startOfWeekMillis(nowMillis) else startOfDayMillis(nowMillis)
        val recentSources = handle.sources.recent(500).filter { it.capturedAt >= windowStartMillis }
        val weekRequests = handle.usage.recent(500).count { it.requestedAt in windowStartMillis..nowMillis }
        val weekCost = if (kind == BriefKind.WEEKLY) {
            handle.usage.spentBetween(windowStartMillis, nowMillis)
        } else {
            0L
        }

        return BriefData(
            source = sourceSummary,
            pendingReminders = pendingReminders,
            dueReminders = dueReminders,
            memoryFactCount = facts.size,
            memoryFactSamples = memoryFactSamples,
            usage = usage,
            nowMillis = nowMillis,
            weekCostMicros = weekCost,
            weekRequests = weekRequests,
            recentSourceCount = recentSources.size,
            recentSourceTitles = recentSources.mapNotNull { it.title?.takeIf { t -> t.isNotBlank() } }.take(5),
            memoryFactIds = memoryFactIds,
        )
    }

    /** 本地模板文本（AI 降级回退用；纯排版，不调用模型）。 */
    fun composeLocal(
        kind: BriefKind,
        data: BriefData,
        nowMillis: Long = data.nowMillis,
        weekStartMillis: Long? = null,
    ): String {
        val draft = when (kind) {
            BriefKind.DAILY -> BriefDraftBuilder.buildDaily(data)
            BriefKind.WEEKLY -> {
                val weekStart = weekStartMillis ?: startOfWeekMillis(nowMillis)
                BriefDraftBuilder.buildWeekly(data, weekStart, nowMillis)
            }
        }
        return BriefTextComposer.compose(draft)
    }
}

/** 今日 0 点毫秒（默认时区）。 */
internal fun startOfDayMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        .atStartOfDay(zone).toInstant().toEpochMilli()

/** 本周周一 0 点毫秒（默认时区）。 */
internal fun startOfWeekMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        .atStartOfDay(zone).toInstant().toEpochMilli()

internal fun String.truncate(maxChars: Int): String =
    if (length <= maxChars) this else take(maxChars) + "…"

private const val FACT_SAMPLE_MAX_CHARS: Int = 40
