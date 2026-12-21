package com.zhuli.assistant.learning

import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.data.repository.ReminderStatus
import com.zhuli.assistant.core.data.repository.SourceSummary
import com.zhuli.assistant.core.data.repository.UsageSummary
import com.zhuli.assistant.di.AppContainer
import java.time.Instant
import java.time.ZoneId

/**
 * 今日简报（A9）：全部本地统计，不调用模型、不编造数字。
 *
 * 说明：:app 当前未声明 :core:brief 依赖（也不允许本批改 build.gradle.kts）。因此这里
 * 内置与 core:brief.BriefComposer 等价的纯 JVM 排版器（BriefTextComposer + 本地 BriefDraft
 * 模型）。lead 给 :app 补上 `implementation(project(":core:brief"))` 后，可把本地模型换成
 * core:brief.BriefDraft 并直接调用 BriefComposer.compose（错误码/文案已对齐）。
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
)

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

/** 纯构造：从本地统计生成今日 BriefDraft；空数据 section 留空，不编造。 */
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

    private fun defaultPeriodLabel(nowMillis: Long): String =
        Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    internal fun formatMicros(micros: Long): String {
        if (micros <= 0) return "0"
        val whole = micros / 1_000_000
        val frac = (micros % 1_000_000) / 100_000
        return if (whole == 0L) "${frac}×0.1 元" else "$whole.$frac 元"
    }
}

/** 今日简报服务：读取本地仓储 → BriefDraft → BriefTextComposer 文本。 */
class BriefService {
    suspend fun generateDaily(
        handle: AppContainer.Bootstrapped,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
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
        val memoryFactSamples = facts.take(5).map { fact ->
            val subject = fact.subjectName?.takeIf { it.isNotBlank() } ?: "（未命名主体）"
            "$subject · ${fact.predicate}"
        }
        val usage = handle.usage.summary(nowMillis)

        val draft = BriefDraftBuilder.buildDaily(
            BriefData(
                source = sourceSummary,
                pendingReminders = pendingReminders,
                dueReminders = dueReminders,
                memoryFactCount = facts.size,
                memoryFactSamples = memoryFactSamples,
                usage = usage,
                nowMillis = nowMillis,
            ),
        )
        return BriefTextComposer.compose(draft)
    }
}
