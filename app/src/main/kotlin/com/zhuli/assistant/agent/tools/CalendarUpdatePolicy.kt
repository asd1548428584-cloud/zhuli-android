package com.zhuli.assistant.agent.tools

import com.zhuli.assistant.platform.capture.CalendarEvent

/** 更新前从系统日历读到的原事件（只含更新决策需要的非敏感字段）。 */
data class ExistingCalendarEvent(
    val id: Long,
    val title: String?,
    val description: String?,
    val beginMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    /** 重复规则（RRULE）；为空表示单次事件。重复事件的“单次改期”会改写整条规则，默认拒绝改时间。 */
    val rrule: String? = null,
)

sealed interface CalendarUpdateOutcome {
    data class Planned(
        val eventId: Long,
        val newTitle: String,
        val newDescription: String?,
        val newBeginMillis: Long,
        val newEndMillis: Long,
        val titleChanged: Boolean,
        val descriptionChanged: Boolean,
        val timeChanged: Boolean,
    ) : CalendarUpdateOutcome

    data class Rejected(val code: String, val summary: String) : CalendarUpdateOutcome
}

/**
 * P2：update_calendar_event 的本地确定性决策（纯函数，不访问 ContentResolver）。
 *
 * - 至少提供 title/description/begin/end 之一；
 * - title 提供时不得为空白；description 提供空串表示清空；所有字符串都会去掉首尾空白；
 * - 只改标题/描述时不重新校验时间（允许整理历史日程说明）；修改任一时间字段时必须：
 *   事件不是全天、不是重复事件（有 RRULE）、新区间是未来正长度、不与现有其他日程冲突；
 * - 冲突检查排除被更新事件自身；
 * - 不推测参数：无法解析的时间/非法 id 由工具层用固定码拒绝。
 */
object CalendarUpdatePolicy {
    fun plan(
        existing: ExistingCalendarEvent,
        titleArg: String?,
        descriptionArg: String?,
        requestedBeginMillis: Long?,
        requestedEndMillis: Long?,
        nowMillis: Long,
        otherEvents: List<CalendarEvent>,
    ): CalendarUpdateOutcome {
        if (titleArg == null && descriptionArg == null &&
            requestedBeginMillis == null && requestedEndMillis == null
        ) {
            return CalendarUpdateOutcome.Rejected("INVALID_UPDATE_ARGS", "至少需要提供标题、描述、开始时间或结束时间之一")
        }
        val newTitle = if (titleArg != null) titleArg.trim() else existing.title.orEmpty()
        if (titleArg != null && newTitle.isEmpty()) {
            return CalendarUpdateOutcome.Rejected("INVALID_UPDATE_ARGS", "标题不能为空")
        }
        val titleChanged = titleArg != null && newTitle != existing.title.orEmpty()
        val newDescription = if (descriptionArg != null) {
            descriptionArg.trim().takeIf { it.isNotEmpty() }
        } else {
            existing.description
        }
        val descriptionChanged = descriptionArg != null && newDescription != existing.description

        val hasRequestedTime = requestedBeginMillis != null || requestedEndMillis != null
        val newBegin = requestedBeginMillis ?: existing.beginMillis
        val newEnd = requestedEndMillis ?: existing.endMillis
        val timeChanged = hasRequestedTime && (newBegin != existing.beginMillis || newEnd != existing.endMillis)
        if (hasRequestedTime) {
            if (existing.allDay) {
                return CalendarUpdateOutcome.Rejected(
                    "UNSUPPORTED_ALL_DAY_EVENT",
                    "暂不支持修改全天事件的时间；可只修改标题或描述",
                )
            }
            if (!existing.rrule.isNullOrBlank()) {
                return CalendarUpdateOutcome.Rejected(
                    "UNSUPPORTED_RECURRING_EVENT",
                    "暂不支持修改重复事件的时间（会改写整条重复规则）；可只修改标题或描述",
                )
            }
            val rejection = AgentTimeGuard.validateEventWindow(newBegin, newEnd, nowMillis)
            if (rejection != null) {
                return CalendarUpdateOutcome.Rejected(rejection.code, rejection.summary)
            }
            val conflicts = AgentTimeGuard.conflicts(
                otherEvents.filter { it.id != existing.id },
                newBegin,
                newEnd,
            )
            if (conflicts.isNotEmpty()) {
                return CalendarUpdateOutcome.Rejected(
                    "CONFLICTED_WITH",
                    "修改后的时间与已有日程冲突：${AgentTimeGuard.conflictSummary(conflicts)}。请先调整时间或处理冲突日程。",
                )
            }
        }
        return CalendarUpdateOutcome.Planned(
            eventId = existing.id,
            newTitle = newTitle,
            newDescription = newDescription,
            newBeginMillis = newBegin,
            newEndMillis = newEnd,
            titleChanged = titleChanged,
            descriptionChanged = descriptionChanged,
            timeChanged = timeChanged,
        )
    }
}
