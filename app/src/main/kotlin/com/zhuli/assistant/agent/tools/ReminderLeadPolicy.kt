package com.zhuli.assistant.agent.tools

/**
 * P2：提醒「提前量」策略（纯函数，不访问数据库/系统服务）。
 *
 * 语义：`atEpochMillis` 表示**事件开始时间**，`leadMinutes` 表示提前多少分钟提醒。
 * - leadMinutes 缺省/空 → 触发时间就是事件时间（与既有行为一致）；
 * - 0 < leadMinutes <= 1440 → 触发时间 = 事件时间 - leadMinutes 分钟；
 * - 计算出的触发时间距当前不足 60 秒（含已过去）→ 拒绝 `REJECTED_TOO_EARLY`；
 * - 非整数/负数/超过 1440 → 拒绝 `INVALID_LEAD_MINUTES`。
 *
 * 只做确定性计算，不读取系统时间以外的任何状态；真实创建/调度仍由工具与 ReminderScheduler 完成。
 */
sealed interface ReminderLeadOutcome {
    data class Planned(val triggerAtMillis: Long, val leadMinutes: Int) : ReminderLeadOutcome
    data class Rejected(val code: String, val summary: String) : ReminderLeadOutcome
}

object ReminderLeadPolicy {
    /** 最大提前量：1 天（分钟）。 */
    const val MAX_LEAD_MINUTES: Int = 1440

    /** 触发时间至少要比当前晚这么多，避免创建“立刻炸”的提醒。 */
    const val MIN_LEAD_AHEAD_MILLIS: Long = 60_000L

    fun plan(eventStartMillis: Long, leadMinutesArg: String?, nowMillis: Long): ReminderLeadOutcome {
        if (eventStartMillis <= 0L) {
            return ReminderLeadOutcome.Rejected("INVALID_AT_TIME", "事件时间无效")
        }
        val raw = leadMinutesArg?.trim().orEmpty()
        val lead = if (raw.isEmpty()) {
            0
        } else {
            raw.toIntOrNull()
                ?: return ReminderLeadOutcome.Rejected("INVALID_LEAD_MINUTES", "提前分钟数必须是整数")
        }
        if (lead < 0 || lead > MAX_LEAD_MINUTES) {
            return ReminderLeadOutcome.Rejected(
                "INVALID_LEAD_MINUTES",
                "提前分钟数需在 0–$MAX_LEAD_MINUTES 之间",
            )
        }
        val triggerAt = eventStartMillis - lead * 60_000L
        if (triggerAt <= nowMillis + MIN_LEAD_AHEAD_MILLIS) {
            return ReminderLeadOutcome.Rejected(
                "REJECTED_TOO_EARLY",
                if (lead > 0) {
                    "按提前 $lead 分钟计算，提醒时间已在当前 60 秒内或已过去，未创建"
                } else {
                    "提醒时间过早（早于当前 60 秒以上）"
                },
            )
        }
        return ReminderLeadOutcome.Planned(triggerAtMillis = triggerAt, leadMinutes = lead)
    }
}
