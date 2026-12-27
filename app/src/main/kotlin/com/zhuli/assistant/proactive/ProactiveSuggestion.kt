package com.zhuli.assistant.proactive

/**
 * P6-C1：除「到点未送达提醒补发」之外的主动建议信号（本地规则产生，不含正文/参数/秘密）。
 *
 * 目前支持两类：
 * - PENDING_MEMORY_CANDIDATES：待确认记忆候选累计达到阈值（每天最多一次）；
 * - EXPIRING_APPROVALS：待审批操作即将过期（到期前 30 分钟内，最多提示 3 条）。
 *
 * 文案均为固定模板，只填可公开的计数/工具名/分钟数；信号本身不触发任何执行动作。
 */
data class ProactiveSuggestionSignal(
    val kind: String,
    /** 稳定去重键（已脱敏；用于同一事项不重复提醒）。 */
    val dedupeKey: String,
    val title: String,
    val body: String,
)

/** 待审批条目的最小安全视图（不含参数/摘要）。 */
data class PendingApprovalBrief(
    val approvalId: String,
    val toolName: String,
    val expiresAt: Long,
)

object ProactiveSuggestionPolicy {
    const val KIND_PENDING_MEMORY_CANDIDATES: String = "PENDING_MEMORY_CANDIDATES"
    const val KIND_EXPIRING_APPROVALS: String = "EXPIRING_APPROVALS"
    const val KIND_CALENDAR_CONFLICTS: String = "CALENDAR_CONFLICTS"
    const val KIND_STALLED_TASKS: String = "STALLED_TASKS"

    /** 日程冲突只看未来 24 小时内；最多提示 2 组冲突，避免刷屏。 */
    const val CALENDAR_LOOKAHEAD_MILLIS: Long = 86_400_000L
    const val MAX_CONFLICT_SIGNALS: Int = 2

    /** 任务超过 3 天没有更新（且未结束）视为停滞。 */
    const val STALLED_TASK_AFTER_MILLIS: Long = 3 * 86_400_000L

    /** 只读的日程时间窗（不含正文/描述）。 */
    data class CalendarWindowEvent(
        val id: Long,
        val title: String,
        val startMillis: Long,
        val endMillis: Long,
    )

    /** 待确认记忆候选达到多少条才提示。 */
    const val MEMORY_CANDIDATE_THRESHOLD: Int = 5

    /** 审批到期前多久开始提示。 */
    const val APPROVAL_LEAD_MILLIS: Long = 30 * 60_000L

    /** 单轮最多提示多少条即将到期的审批。 */
    const val MAX_APPROVAL_SIGNALS: Int = 3

    /** 待确认记忆候选信号：同一天只产生一个（dedupeKey 带自然日）。 */
    fun memoryCandidateSignal(pendingCandidates: Int, nowMillis: Long): ProactiveSuggestionSignal? {
        if (pendingCandidates < MEMORY_CANDIDATE_THRESHOLD) return null
        val day = nowMillis / 86_400_000L
        return ProactiveSuggestionSignal(
            kind = KIND_PENDING_MEMORY_CANDIDATES,
            dedupeKey = "memory-candidates:d$day",
            title = "有 $pendingCandidates 条记忆候选待确认",
            body = "后台抽取的记忆候选已累计 $pendingCandidates 条，可在「记忆」页接受、修改或拒绝。",
        )
    }

    /**
     * 即将到期审批信号：只取 `now < expiresAt <= now + 30 分钟` 的 PENDING 审批，
     * 按到期时间升序最多 [MAX_APPROVAL_SIGNALS] 条；去重键绑定 approvalId 与分钟级到期时间。
     */
    fun expiringApprovalSignals(
        pending: List<PendingApprovalBrief>,
        nowMillis: Long,
    ): List<ProactiveSuggestionSignal> = pending.asSequence()
        .filter { it.expiresAt > nowMillis && it.expiresAt - nowMillis <= APPROVAL_LEAD_MILLIS }
        .sortedBy { it.expiresAt }
        .take(MAX_APPROVAL_SIGNALS)
        .map { approval ->
            val minutesLeft = ((approval.expiresAt - nowMillis) / 60_000L).coerceAtLeast(1L)
            val expiresMinute = approval.expiresAt / 60_000L
            ProactiveSuggestionSignal(
                kind = KIND_EXPIRING_APPROVALS,
                dedupeKey = "approval-expiring:${approval.approvalId}:$expiresMinute",
                title = "有 1 项待审批操作即将过期",
                body = "「${approval.toolName}」的操作审批约 $minutesLeft 分钟后过期，过期后需重新发起。可在「计划」页批准或拒绝。",
            )
        }
        .toList()

    /**
     * P6-1：未来 24 小时内的日程时间冲突（纯函数）。
     * 只比较开始/结束时间重叠；同一自然日同 id 对的冲突只提示一次（dedupeKey 带自然日）。
     */
    fun calendarConflictSignals(
        events: List<CalendarWindowEvent>,
        nowMillis: Long,
    ): List<ProactiveSuggestionSignal> {
        val horizon = nowMillis + CALENDAR_LOOKAHEAD_MILLIS
        val window = events.asSequence()
            .filter { it.endMillis > it.startMillis && it.endMillis > nowMillis && it.startMillis <= horizon }
            .sortedBy { it.startMillis }
            .toList()
        if (window.size < 2) return emptyList()
        val day = nowMillis / 86_400_000L
        val signals = ArrayList<ProactiveSuggestionSignal>(MAX_CONFLICT_SIGNALS)
        outer@ for (i in window.indices) {
            for (j in i + 1 until window.size) {
                val a = window[i]
                val b = window[j]
                if (b.startMillis >= a.endMillis) break
                if (a.startMillis < b.endMillis && b.startMillis < a.endMillis) {
                    val lowId = minOf(a.id, b.id)
                    val highId = maxOf(a.id, b.id)
                    signals += ProactiveSuggestionSignal(
                        kind = KIND_CALENDAR_CONFLICTS,
                        dedupeKey = "calendar-conflict:${lowId}:${highId}:d$day",
                        title = "日程时间冲突",
                        body = "「${a.title.take(24)}」与「${b.title.take(24)}」时间重叠，可在日历或「今日」页调整。",
                    )
                    if (signals.size >= MAX_CONFLICT_SIGNALS) break@outer
                }
            }
        }
        return signals
    }

    /**
     * P6-1：长时间未结束的任务（纯函数）。传入 (任务id, 最近更新时间) 列表；同一自然日只提示一次。
     */
    fun stalledTaskSignal(
        tasks: List<Pair<String, Long>>,
        nowMillis: Long,
    ): ProactiveSuggestionSignal? {
        val staleCount = tasks.count { (_, updatedAt) -> updatedAt > 0L && nowMillis - updatedAt >= STALLED_TASK_AFTER_MILLIS }
        if (staleCount <= 0) return null
        val day = nowMillis / 86_400_000L
        return ProactiveSuggestionSignal(
            kind = KIND_STALLED_TASKS,
            dedupeKey = "stalled-tasks:d$day",
            title = "有 $staleCount 个任务长时间未完成",
            body = "超过 3 天没有进展，可在「计划」页查看、取消或重新制定。",
        )
    }
}
