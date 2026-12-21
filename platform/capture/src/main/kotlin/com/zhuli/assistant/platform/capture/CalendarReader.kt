package com.zhuli.assistant.platform.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 系统日历只读（V1.4 §11.1：首版只做读取，写入由 A8 审批工具负责）。
 *
 * - 需要 READ_CALENDAR；未授权返回空；
 * - 只读 CalendarContract.Instances，不做任何写入；
 * - 异常安全：任何失败返回空列表，不把异常带出采集层。
 */
data class CalendarEvent(
    val id: Long,
    val title: String?,
    val description: String?,
    val location: String?,
    val startMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    val calendarId: Long?,
    val timeZone: String?,
)

class CalendarReader(private val context: Context) {

    /**
     * 读取未来 [daysAhead] 天的日历实例，按开始时间升序，最多 [limit] 条。
     */
    suspend fun readUpcoming(daysAhead: Int = 30, limit: Int = 200): List<CalendarEvent> =
        withContext(Dispatchers.IO) {
            runCatching { readUpcomingBlocking(daysAhead, limit) }.getOrDefault(emptyList())
        }

    private fun readUpcomingBlocking(daysAhead: Int, limit: Int): List<CalendarEvent> {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }

        val now = System.currentTimeMillis()
        val begin = now
        val end = now + daysAhead.coerceAtLeast(1) * 24L * 60L * 60L * 1000L

        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.Instances.BEGIN, begin.toString())
            .appendQueryParameter(CalendarContract.Instances.END, end.toString())
            .build()

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.EVENT_TIMEZONE,
        )

        val events = mutableListOf<CalendarEvent>()
        context.contentResolver.query(
            uri,
            projection,
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { cursor ->
            val idxId = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
            val idxTitle = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
            val idxBegin = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
            val idxEnd = cursor.getColumnIndex(CalendarContract.Instances.END)
            val idxAllDay = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
            val idxDescription = cursor.getColumnIndex(CalendarContract.Instances.DESCRIPTION)
            val idxLocation = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
            val idxCalendarId = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
            val idxTimeZone = cursor.getColumnIndex(CalendarContract.Instances.EVENT_TIMEZONE)

            while (cursor.moveToNext() && events.size < limit) {
                events += CalendarEvent(
                    id = cursor.getLongSafe(idxId),
                    title = cursor.getStringSafe(idxTitle),
                    description = cursor.getStringSafe(idxDescription),
                    location = cursor.getStringSafe(idxLocation),
                    startMillis = cursor.getLongSafe(idxBegin),
                    endMillis = cursor.getLongSafe(idxEnd),
                    allDay = cursor.getIntSafe(idxAllDay) != 0,
                    calendarId = if (idxCalendarId >= 0) cursor.getLong(idxCalendarId) else null,
                    timeZone = cursor.getStringSafe(idxTimeZone),
                )
            }
        }
        return events
    }
}
