package com.zhuli.assistant.agent.tools

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.zhuli.assistant.agent.AgentTool
import com.zhuli.assistant.agent.AgentToolIds
import com.zhuli.assistant.agent.AgentToolResult
import com.zhuli.assistant.agent.descriptorCreateCalendarEvent
import com.zhuli.assistant.agent.descriptorDeleteCalendarEvent
import com.zhuli.assistant.agent.descriptorListCalendar
import com.zhuli.assistant.agent.descriptorUpdateCalendarEvent
import com.zhuli.assistant.core.agent.ToolDescriptor
import com.zhuli.assistant.platform.capture.CalendarEvent
import com.zhuli.assistant.platform.capture.CalendarReader
import java.util.Date
import java.text.SimpleDateFormat
import java.util.Locale

/** R0 list_calendar：只读读取未来日历（权限不足返回固定码，不猜内容）。 */
class ListCalendarTool(
    private val context: Context,
    private val reader: CalendarReader = CalendarReader(context),
    override val descriptor: ToolDescriptor = descriptorListCalendar(),
) : AgentTool {
    override suspend fun execute(args: Map<String, String>): AgentToolResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return AgentToolResult(
                ok = false,
                summary = "未授予日历读取权限，无法读取日程",
                code = "PERMISSION_DENIED:READ_CALENDAR",
            )
        }
        return try {
            val days = args["days"]?.trim()?.toIntOrNull()?.coerceIn(1, 90) ?: DEFAULT_DAYS
            val events = reader.readUpcoming(daysAhead = days, limit = MAX_ITEMS)
            if (events.isEmpty()) {
                AgentToolResult(ok = true, summary = "未来 $days 天没有日程")
            } else {
                val lines = events.map { format(it) }
                AgentToolResult(ok = true, summary = "未来 $days 天有 ${events.size} 个日程：" + lines.joinToString("\n"))
            }
        } catch (_: Exception) {
            AgentToolResult(ok = false, summary = "读取日历失败", code = "CALENDAR_READ_FAILED")
        }
    }

    private fun format(event: CalendarEvent): String {
        val start = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(event.startMillis))
        val end = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(event.endMillis))
        return "- ${event.title ?: "（无标题）"}（$start–$end）"
    }

    companion object {
        const val DEFAULT_DAYS: Int = 7
        const val MAX_ITEMS: Int = 10
    }
}

/** R2 create_calendar_event：写 CalendarContract.Events（需 WRITE_CALENDAR + 逐次审批）。 */
class CreateCalendarEventTool(
    private val context: Context,
    private val reader: CalendarReader = CalendarReader(context),
    override val descriptor: ToolDescriptor = descriptorCreateCalendarEvent(),
) : AgentTool {
    override suspend fun execute(args: Map<String, String>): AgentToolResult {
        if (!hasWriteCalendarPermission()) {
            return AgentToolResult(
                ok = false,
                summary = "未授予日历写入权限，无法创建事件",
                code = "PERMISSION_DENIED:WRITE_CALENDAR",
            )
        }
        val title = args["title"]?.trim().orEmpty()
        val now = System.currentTimeMillis()
        val beginRaw = args["beginEpochMillis"]?.trim().orEmpty()
        val endRaw = args["endEpochMillis"]?.trim().orEmpty()
        val begin = NaturalTimeParser.parseMillis(beginRaw, now)
        val end = NaturalTimeParser.parseMillis(endRaw, now)
        val description = args["description"]?.takeIf { it.isNotBlank() }
        if (title.isEmpty() || begin == null || begin <= 0L || end == null || end <= 0L) {
            return AgentToolResult(
                ok = false,
                summary = "事件参数无效（title/beginEpochMillis/endEpochMillis 必填；时间可为 epoch 毫秒或自然时间）",
                code = "INVALID_EVENT_ARGS",
            )
        }
        val timeRejection = AgentTimeGuard.validateEventWindow(begin, end, now)
        if (timeRejection != null) {
            return AgentToolResult(ok = false, summary = timeRejection.summary, code = timeRejection.code)
        }
        return try {
            // P2-C5：支持显式指定 calendarId（多日历）；未指定时沿用「第一个可用日历」。
            val calendarId = resolveCalendarId(args["calendarId"])
                ?: return AgentToolResult(ok = false, summary = "没有可用的日历账户或指定的日历不可写", code = "NO_CALENDAR_ACCOUNT")
            val conflictNote = if (hasReadCalendarPermission()) {
                val conflicts = AgentTimeGuard.conflicts(
                    reader.readUpcoming(daysAhead = 30, limit = 200),
                    begin,
                    end,
                )
                if (conflicts.isNotEmpty()) {
                    return AgentToolResult(
                        ok = false,
                        summary = "该时间与已有日程冲突：${AgentTimeGuard.conflictSummary(conflicts)}。请先调整时间或处理冲突日程。",
                        code = "CONFLICTED_WITH",
                    )
                }
                ""
            } else {
                "（未检查日程冲突：未授予日历读取权限）"
            }
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DESCRIPTION, description)
                put(CalendarContract.Events.DTSTART, begin)
                put(CalendarContract.Events.DTEND, end)
                put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
                put(CalendarContract.Events.STATUS, CalendarContract.Events.STATUS_CONFIRMED)
            }
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: return AgentToolResult(ok = false, summary = "日历写入失败", code = "CALENDAR_INSERT_FAILED")
            val eventId = ContentUris.parseId(uri)
            // A28/A42：写入后回读校验，确认事件确实存在且开始时间一致。
            val verified = runCatching {
                context.contentResolver.query(uri, arrayOf(CalendarContract.Events.DTSTART), null, null, null)?.use { c ->
                    c.moveToFirst() && c.getLong(0) == begin
                } ?: false
            }.getOrDefault(false)
            if (!verified) {
                return AgentToolResult(
                    ok = false,
                    summary = "日历事件写入后回读校验失败",
                    code = "VERIFY_FAILED",
                    externalReference = eventId.toString(),
                )
            }
            AgentToolResult(
                ok = true,
                summary = "已创建日历事件「$title」$conflictNote",
                externalReference = eventId.toString(),
            )
        } catch (_: Exception) {
            AgentToolResult(ok = false, summary = "日历写入失败（可能需要 WRITE_CALENDAR 权限）", code = "CALENDAR_INSERT_FAILED")
        }
    }

    /** 指定 calendarId 时校验该日历存在（可读）；返回 null 表示不存在，由调用方给出统一拒绝。 */
    private fun resolveCalendarId(calendarIdArg: String?): Long? {
        val raw = calendarIdArg?.trim().orEmpty()
        if (raw.isEmpty()) return pickCalendarId()
        val requested = raw.toLongOrNull()?.takeIf { it > 0L } ?: return null
        return try {
            val exists = context.contentResolver.query(
                ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, requested),
                arrayOf(CalendarContract.Calendars._ID),
                null,
                null,
                null,
            )?.use { it.moveToFirst() } ?: false
            if (exists) requested else null
        } catch (_: Exception) {
            null
        }
    }

    /** 选第一个非本地/设备占位的日历；失败返回 null。 */
    private fun pickCalendarId(): Long? = try {
        val uri = CalendarContract.Calendars.CONTENT_URI
        val projection = arrayOf(CalendarContract.Calendars._ID)
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun hasWriteCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasReadCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
}

/** R2 delete_calendar_event：按事件 id 删除（需 WRITE_CALENDAR + 逐次审批）。 */
class DeleteCalendarEventTool(
    private val context: Context,
    override val descriptor: ToolDescriptor = descriptorDeleteCalendarEvent(),
) : AgentTool {
    override suspend fun execute(args: Map<String, String>): AgentToolResult {
        if (!hasWriteCalendarPermission()) {
            return AgentToolResult(
                ok = false,
                summary = "未授予日历写入权限，无法删除事件",
                code = "PERMISSION_DENIED:WRITE_CALENDAR",
            )
        }
        val eventId = args["eventId"]?.trim()?.toLongOrNull()
        if (eventId == null || eventId <= 0L) {
            return AgentToolResult(ok = false, summary = "事件 id 无效", code = "INVALID_EVENT_ID")
        }
        return try {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
            val deleted = context.contentResolver.delete(uri, null, null)
            if (deleted > 0) {
                // A28/A42：删除后回读校验，确认事件确实不存在。
                val stillExists = runCatching {
                    context.contentResolver.query(uri, arrayOf(CalendarContract.Events._ID), null, null, null)?.use { it.moveToFirst() } ?: false
                }.getOrDefault(true)
                if (stillExists) {
                    AgentToolResult(
                        ok = false,
                        summary = "日历事件删除后校验失败（仍然存在）",
                        code = "VERIFY_FAILED",
                        externalReference = eventId.toString(),
                    )
                } else {
                    AgentToolResult(ok = true, summary = "已删除日历事件 #$eventId")
                }
            } else {
                AgentToolResult(ok = false, summary = "事件不存在或已被删除", code = "EVENT_NOT_FOUND")
            }
        } catch (_: Exception) {
            AgentToolResult(ok = false, summary = "删除日历事件失败", code = "CALENDAR_DELETE_FAILED")
        }
    }

    private fun hasWriteCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
}

/** R2 update_calendar_event：按事件 id 更新标题/描述/时间（需 READ+WRITE_CALENDAR + 逐次审批）。 */
class UpdateCalendarEventTool(
    private val context: Context,
    private val reader: CalendarReader = CalendarReader(context),
    override val descriptor: ToolDescriptor = descriptorUpdateCalendarEvent(),
) : AgentTool {
    override suspend fun execute(args: Map<String, String>): AgentToolResult {
        if (!hasWriteCalendarPermission()) {
            return AgentToolResult(
                ok = false,
                summary = "未授予日历写入权限，无法更新事件",
                code = "PERMISSION_DENIED:WRITE_CALENDAR",
            )
        }
        val eventId = args["eventId"]?.trim()?.toLongOrNull()
        if (eventId == null || eventId <= 0L) {
            return AgentToolResult(ok = false, summary = "事件 id 无效", code = "INVALID_EVENT_ID")
        }
        val beginRaw = args["beginEpochMillis"]
        val endRaw = args["endEpochMillis"]
        val now = System.currentTimeMillis()
        val requestedBegin = when {
            beginRaw == null -> null
            else -> NaturalTimeParser.parseMillis(beginRaw, now)
                ?: return AgentToolResult(
                    ok = false,
                    summary = "开始时间无效（需要 epoch 毫秒或可解析的自然时间）",
                    code = "INVALID_EVENT_ARGS",
                )
        }
        val requestedEnd = when {
            endRaw == null -> null
            else -> NaturalTimeParser.parseMillis(endRaw, now)
                ?: return AgentToolResult(
                    ok = false,
                    summary = "结束时间无效（需要 epoch 毫秒或可解析的自然时间）",
                    code = "INVALID_EVENT_ARGS",
                )
        }
        val titleArg = args["title"]
        val descriptionArg = args["description"]
        if (titleArg == null && descriptionArg == null && beginRaw == null && endRaw == null) {
            return AgentToolResult(
                ok = false,
                summary = "至少需要提供标题、描述、开始时间或结束时间之一",
                code = "INVALID_UPDATE_ARGS",
            )
        }
        if (!hasReadCalendarPermission()) {
            return AgentToolResult(
                ok = false,
                summary = "未授予日历读取权限，无法读取并核验要更新的事件",
                code = "PERMISSION_DENIED:READ_CALENDAR",
            )
        }
        val existing = try {
            queryExisting(eventId)
        } catch (_: Exception) {
            return AgentToolResult(ok = false, summary = "读取日历事件失败", code = "CALENDAR_READ_FAILED")
        } ?: return AgentToolResult(ok = false, summary = "事件不存在或缺少可用时间", code = "EVENT_NOT_FOUND")

        val others = if (requestedBegin != null || requestedEnd != null) {
            try {
                reader.readUpcoming(daysAhead = 30, limit = 200)
            } catch (_: Exception) {
                return AgentToolResult(ok = false, summary = "读取日历以检查冲突失败，未更新", code = "CALENDAR_READ_FAILED")
            }
        } else {
            emptyList()
        }
        val planned = when (
            val outcome = CalendarUpdatePolicy.plan(
                existing = existing,
                titleArg = titleArg,
                descriptionArg = descriptionArg,
                requestedBeginMillis = requestedBegin,
                requestedEndMillis = requestedEnd,
                nowMillis = now,
                otherEvents = others,
            )
        ) {
            is CalendarUpdateOutcome.Rejected -> return AgentToolResult(ok = false, summary = outcome.summary, code = outcome.code)
            is CalendarUpdateOutcome.Planned -> outcome
        }
        if (!planned.titleChanged && !planned.descriptionChanged && !planned.timeChanged) {
            return AgentToolResult(ok = true, summary = "日历事件「${planned.newTitle}」无需修改")
        }
        return try {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
            val values = ContentValues().apply {
                if (planned.titleChanged) put(CalendarContract.Events.TITLE, planned.newTitle)
                if (planned.descriptionChanged) put(CalendarContract.Events.DESCRIPTION, planned.newDescription)
                if (planned.timeChanged) {
                    put(CalendarContract.Events.DTSTART, planned.newBeginMillis)
                    put(CalendarContract.Events.DTEND, planned.newEndMillis)
                    put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
                }
            }
            val updated = context.contentResolver.update(uri, values, null, null)
            if (updated <= 0) {
                return AgentToolResult(ok = false, summary = "事件不存在或更新失败", code = "CALENDAR_UPDATE_FAILED")
            }
            // A28/A42：更新后回读核验实际列值，不能只以 update 行数当成功。
            val verified = runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(
                        CalendarContract.Events.TITLE,
                        CalendarContract.Events.DESCRIPTION,
                        CalendarContract.Events.DTSTART,
                        CalendarContract.Events.DTEND,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use false
                    fun text(column: String): String? {
                        val index = cursor.getColumnIndex(column)
                        return if (index >= 0 && !cursor.isNull(index)) cursor.getString(index) else null
                    }
                    fun long(column: String): Long {
                        val index = cursor.getColumnIndex(column)
                        return if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else -1L
                    }
                    val titleOk = !planned.titleChanged || text(CalendarContract.Events.TITLE) == planned.newTitle
                    val descriptionOk = !planned.descriptionChanged ||
                        text(CalendarContract.Events.DESCRIPTION)?.takeIf { it.isNotBlank() } == planned.newDescription
                    val timeOk = !planned.timeChanged ||
                        (long(CalendarContract.Events.DTSTART) == planned.newBeginMillis &&
                            long(CalendarContract.Events.DTEND) == planned.newEndMillis)
                    titleOk && descriptionOk && timeOk
                } ?: false
            }.getOrDefault(false)
            if (!verified) {
                return AgentToolResult(
                    ok = false,
                    summary = "日历事件更新后回读校验失败",
                    code = "VERIFY_FAILED",
                    externalReference = eventId.toString(),
                )
            }
            AgentToolResult(
                ok = true,
                summary = "已更新日历事件「${planned.newTitle}」",
                externalReference = eventId.toString(),
            )
        } catch (_: Exception) {
            AgentToolResult(ok = false, summary = "日历事件更新失败", code = "CALENDAR_UPDATE_FAILED")
        }
    }

    private fun queryExisting(eventId: Long): ExistingCalendarEvent? {
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.RRULE,
        )
        return context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val begin = cursor.getLong(cursor.getColumnIndexOrThrow(CalendarContract.Events.DTSTART))
            val end = cursor.getLong(cursor.getColumnIndexOrThrow(CalendarContract.Events.DTEND))
            if (begin <= 0L || end <= 0L) return@use null
            ExistingCalendarEvent(
                id = eventId,
                title = cursor.getString(cursor.getColumnIndexOrThrow(CalendarContract.Events.TITLE)),
                description = cursor.getString(cursor.getColumnIndexOrThrow(CalendarContract.Events.DESCRIPTION)),
                beginMillis = begin,
                endMillis = end,
                allDay = cursor.getInt(cursor.getColumnIndexOrThrow(CalendarContract.Events.ALL_DAY)) != 0,
                rrule = cursor.getString(cursor.getColumnIndexOrThrow(CalendarContract.Events.RRULE)),
            )
        }
    }

    private fun hasWriteCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasReadCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
}
