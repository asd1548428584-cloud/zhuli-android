package com.zhuli.assistant.proactive

import com.zhuli.assistant.core.brief.ProactiveGateDecision
import com.zhuli.assistant.core.data.repository.ApprovalRepository
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.di.AppContainer.Bootstrapped
import java.time.ZoneId

data class ProactiveScanOutcome(
    val dueCount: Int,
    val deliveredCount: Int,
    val suppressedCount: Int,
    val failedCount: Int,
)

/**
 * P6：`PROACTIVE_SCAN` 的业务实现。
 *
 * 只看“超过 60 秒仍未处理”的 PENDING 提醒（避免与正在触发的普通提醒闹钟抢跑），
 * 每轮最多补发 [MAX_PER_SCAN] 条；门控默认 30 分钟间隔，因此通常一轮最多一条。
 * 每一条真实送达、展示失败、整轮汇总都只写固定码与安全元数据诊断，不写标题/正文。
 * 扫描本身不删除、不改写提醒；只有用户点“稍后/忽略”才改变提醒状态。
 */
class ProactiveScanService(
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** P6-1：未来 24h 日程窗口来源（由 app 层提供 CalendarReader；缺省为空，不读系统数据）。 */
    private val calendarEventsProvider: suspend () -> List<ProactiveSuggestionPolicy.CalendarWindowEvent> = { emptyList() },
) {
    suspend fun scan(handle: Bootstrapped, sink: ProactiveNotificationSink): ProactiveScanOutcome {
        val now = clock()
        // P6-2：读取最近反馈（忽略/稍后/完成），连续忽略时在本次扫描临时降频（只收紧不放宽）。
        val feedbackKinds: List<String> = runCatching<List<String>> {
            (
                handle.diagnostics.recentByCode(ProactiveScanPolicy.CATEGORY, ProactiveScanPolicy.DISMISSED_CODE) +
                    handle.diagnostics.recentByCode(ProactiveScanPolicy.CATEGORY, ProactiveScanPolicy.SNOOZED_CODE) +
                    handle.diagnostics.recentByCode(ProactiveScanPolicy.CATEGORY, ProactiveScanPolicy.COMPLETED_CODE)
                ).sortedBy { it.occurredAt }.map { event ->
                    when (event.code) {
                        ProactiveScanPolicy.DISMISSED_CODE -> "DISMISSED"
                        ProactiveScanPolicy.SNOOZED_CODE -> "SNOOZED"
                        else -> "COMPLETED"
                    }
                }
            }.getOrDefault(emptyList())
        val config = ProactiveFeedbackPolicy.adjust(ProactiveSettings.load(handle.settings), feedbackKinds)
        val overdue = ReminderRepository(handle.database.reminderDao()).due(now - OVERDUE_GRACE_MILLIS)
        if (overdue.isEmpty() || !config.enabled) {
            return ProactiveScanOutcome(dueCount = overdue.size, deliveredCount = 0, suppressedCount = 0, failedCount = 0)
        }

        // 只读取固定码的送达事件；最近一次 / 当日计数 / 同 triggerAt 去重都由纯策略计算。
        // P6-C1：提醒类与非提醒类建议共用同一份送达历史做每日上限/最小间隔/免打扰门控。
        val history = (
            handle.diagnostics.recentByCode(ProactiveScanPolicy.CATEGORY, ProactiveScanPolicy.DELIVERED_CODE) +
                handle.diagnostics.recentByCode(
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.SUGGESTION_DELIVERED_CODE,
                )
            ).toMutableList()
        var delivered = 0
        var failed = 0
        val suppressed = LinkedHashMap<String, Int>()
        for (reminder in overdue.take(MAX_PER_SCAN)) {
            val decision = ProactiveScanPolicy.decide(
                reminderId = reminder.id,
                triggerAtMillis = reminder.triggerAt,
                config = config,
                deliveredEvents = history,
                nowMillis = now,
                zone = zone,
            )
            if (decision != ProactiveGateDecision.ALLOW) {
                suppressed[decision.name] = (suppressed[decision.name] ?: 0) + 1
                continue
            }
            val shown = runCatching { sink.show(reminder) }.getOrDefault(false)
            val attrs = mapOf(
                "reminderId" to reminder.id,
                "triggerDigest" to ProactiveScanPolicy.triggerDigest(reminder.triggerAt),
            )
            if (shown) {
                handle.diagnostics.record(
                    DiagnosticSeverity.INFO,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.DELIVERED_CODE,
                    attrs,
                )
                // 同一轮里刚送达的一条也必须计入冷却/每日计数，不能一口气连发多条。
                history += DiagnosticEvent(
                    occurredAt = now,
                    severity = DiagnosticSeverity.INFO,
                    category = ProactiveScanPolicy.CATEGORY,
                    code = ProactiveScanPolicy.DELIVERED_CODE,
                    attributes = attrs,
                )
                delivered++
            } else {
                failed++
                // P6-2：展示被系统拒绝/失败 → 记 REJECTED（不记为已送达）。
                handle.diagnostics.record(
                    DiagnosticSeverity.WARN,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.REJECTED_CODE,
                    attrs,
                )
            }
        }

        // P6-C1：非提醒类主动建议（待确认记忆候选累计 / 待审批即将过期）。
        // 同一轮里与提醒共用送达历史、每日上限与最小间隔，避免与提醒补发一起“轰炸”。
        val signals = collectSignals(handle, now)
        for (signal in signals) {
            val decision = ProactiveScanPolicy.decideForSignal(
                dedupeKey = signal.dedupeKey,
                config = config,
                deliveredEvents = history,
                nowMillis = now,
                zone = zone,
            )
            if (decision != ProactiveGateDecision.ALLOW) {
                suppressed["SIGNAL_${decision.name}"] = (suppressed["SIGNAL_${decision.name}"] ?: 0) + 1
                continue
            }
            val shown = runCatching { sink.showSuggestion(signal) }.getOrDefault(false)
            val attrs = mapOf(
                ProactiveScanPolicy.SIGNAL_KEY_ATTR to signal.dedupeKey,
                ProactiveScanPolicy.SIGNAL_KIND_ATTR to signal.kind,
            )
            if (shown) {
                handle.diagnostics.record(
                    DiagnosticSeverity.INFO,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.SUGGESTION_DELIVERED_CODE,
                    attrs,
                )
                // 送达后立即计入冷却/每日计数，避免同轮继续发送。
                history += DiagnosticEvent(
                    occurredAt = now,
                    severity = DiagnosticSeverity.INFO,
                    category = ProactiveScanPolicy.CATEGORY,
                    code = ProactiveScanPolicy.SUGGESTION_DELIVERED_CODE,
                    attributes = attrs,
                )
                delivered++
            } else {
                failed++
                handle.diagnostics.record(
                    DiagnosticSeverity.WARN,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.SUGGESTION_SHOW_FAILED_CODE,
                    attrs,
                )
            }
        }

        if (delivered > 0 || failed > 0 || suppressed.isNotEmpty()) {
            handle.diagnostics.record(
                DiagnosticSeverity.INFO,
                ProactiveScanPolicy.CATEGORY,
                ProactiveScanPolicy.SCAN_SUMMARY_CODE,
                mapOf(
                    "due" to overdue.size.toString(),
                    "sent" to delivered.toString(),
                    "failed" to failed.toString(),
                    "suppressed" to suppressed.values.sum().toString(),
                ),
            )
        }
        return ProactiveScanOutcome(
            dueCount = overdue.size,
            deliveredCount = delivered,
            suppressedCount = suppressed.values.sum(),
            failedCount = failed,
        )
    }

    /**
     * P6-C1：收集本轮可用的非提醒类主动建议（只读本地数据库，失败按空处理，不影响提醒补发）。
     * - 待确认记忆候选：`memory_candidate` 中 status=CANDIDATE 的累计数量 ≥ 阈值；
     * - 待审批即将过期：approval 表 PENDING 且 30 分钟内到期（最多 3 条）。
     */
    private suspend fun collectSignals(handle: Bootstrapped, now: Long): List<ProactiveSuggestionSignal> {
        val signals = ArrayList<ProactiveSuggestionSignal>(1)
        val pendingCandidates = runCatching {
            handle.database.memoryCandidateDao().countByStatus("CANDIDATE")
        }.getOrNull()
        if (pendingCandidates != null) {
            ProactiveSuggestionPolicy.memoryCandidateSignal(pendingCandidates, now)?.let { signals += it }
        }
        val expiring = runCatching {
            ApprovalRepository(handle.database.approvalDao()).listPending().map { approval ->
                PendingApprovalBrief(
                    approvalId = approval.approvalId,
                    toolName = approval.toolId,
                    expiresAt = approval.expiresAt,
                )
            }
        }.getOrNull()
        if (expiring != null) {
            signals += ProactiveSuggestionPolicy.expiringApprovalSignals(expiring, now)
        }
        // P6-1：日程冲突（未来 24h，只读时间窗，不读描述/地点）。
        val calendarWindows = runCatching { calendarEventsProvider() }.getOrDefault(emptyList())
        if (calendarWindows.isNotEmpty()) {
            signals += ProactiveSuggestionPolicy.calendarConflictSignals(calendarWindows, now)
        }
        // P6-1：长时间未结束的任务（非终态且 >3 天未更新）。
        val openTasks = runCatching {
            handle.database.agentTaskDao().list(200)
                .filter { it.status !in TERMINAL_TASK_STATUSES }
                .map { it.id to it.updatedAt }
        }.getOrNull()
        if (openTasks != null) {
            ProactiveSuggestionPolicy.stalledTaskSignal(openTasks, now)?.let { signals += it }
        }
        return signals
    }

    companion object {
        private val TERMINAL_TASK_STATUSES = setOf("COMPLETED", "FAILED", "CANCELLED")
        const val MAX_PER_SCAN: Int = 5

        /** 只接管已经超过 60 秒仍未送达的提醒，给 AlarmManager 正常触发留出余量。 */
        const val OVERDUE_GRACE_MILLIS: Long = 60_000L
    }
}
