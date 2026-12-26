package com.zhuli.assistant.agent.tools

import com.zhuli.assistant.platform.capture.CalendarEvent

/**
 * P2：写日历前的本地时间校验与冲突检测（不依赖模型自行判断）。
 *
 * - 过去时间 / 零长度或倒置区间一律拒绝；
 * - 与已有日程重叠的区间返回冲突事件，由上层要求用户先选择，不静默写入；
 * - 仅做本地确定性判断，时区仍由系统日历与传入的 epoch 毫秒共同决定。
 */
object AgentTimeGuard {
    const val PAST_TOLERANCE_MILLIS: Long = 60_000L

    data class WindowRejection(val code: String, val summary: String)

    fun validateEventWindow(beginMillis: Long, endMillis: Long, nowMillis: Long): WindowRejection? = when {
        beginMillis <= 0L || endMillis <= 0L -> WindowRejection(
            "INVALID_EVENT_ARGS",
            "事件时间无效（需要正的 epoch 毫秒）",
        )
        beginMillis < nowMillis - PAST_TOLERANCE_MILLIS -> WindowRejection(
            "INVALID_PAST_TIME",
            "不能创建过去时间的日程；请确认日期和时间",
        )
        endMillis <= beginMillis -> WindowRejection(
            "INVALID_EVENT_RANGE",
            "结束时间必须晚于开始时间",
        )
        else -> null
    }

    fun conflicts(
        events: List<CalendarEvent>,
        beginMillis: Long,
        endMillis: Long,
    ): List<CalendarEvent> = events.filter { event ->
        event.startMillis < endMillis && event.endMillis > beginMillis
    }

    fun conflictSummary(conflicts: List<CalendarEvent>, maxItems: Int = 3): String =
        conflicts.take(maxItems).joinToString("；") { event ->
            val title = event.title?.takeIf { it.isNotBlank() } ?: "（无标题）"
            "$title（${event.startMillis}–${event.endMillis}）"
        }
}
