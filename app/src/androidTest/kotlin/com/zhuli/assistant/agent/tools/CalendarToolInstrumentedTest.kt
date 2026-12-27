package com.zhuli.assistant.agent.tools

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P2：真实 Android CalendarProvider 端到端验证。
 *
 * 在模拟器里用 CALLER_IS_SYNCADAPTER 创建一个本地测试日历（清空数据的模拟器没有账户），
 * 然后走 CreateCalendarEventTool → UpdateCalendarEventTool → DeleteCalendarEventTool，
 * 并在工具之外直接用 ContentResolver 回读确认数据库列值，覆盖“执行后回读验证”的真实路径。
 */
@RunWith(AndroidJUnit4::class)
class CalendarToolInstrumentedTest {
    @Test
    fun createUpdateReadbackAndDeleteUseRealCalendarProvider() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val resolver = app.contentResolver
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            for (permission in listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) {
                instrumentation.uiAutomation.grantRuntimePermission(app.packageName, permission)
            }
        }
        assertEquals(
            PackageManager.PERMISSION_GRANTED,
            ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR),
        )
        assertEquals(
            PackageManager.PERMISSION_GRANTED,
            ContextCompat.checkSelfPermission(app, Manifest.permission.WRITE_CALENDAR),
        )

        val accountName = "zhuli-calendar-e2e-${System.currentTimeMillis()}"
        val calendarsUri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .build()
        val calendarValues = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, accountName)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "Zhuli 日历 E2E 测试")
            put(CalendarContract.Calendars.CALENDAR_COLOR, Color.BLUE)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, accountName)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
        }
        val calendarUri = resolver.insert(calendarsUri, calendarValues)
            ?: error("无法在真实 CalendarProvider 创建本地测试日历")
        val calendarId = ContentUris.parseId(calendarUri)
        var eventId: Long? = null
        try {
            val now = System.currentTimeMillis()
            val begin = now + 2 * 3_600_000L
            val end = begin + 3_600_000L
            val create = CreateCalendarEventTool(app).execute(
                mapOf(
                    "title" to "Zhuli 日历 E2E 原始标题",
                    "beginEpochMillis" to begin.toString(),
                    "endEpochMillis" to end.toString(),
                    "description" to "真实 CalendarProvider 创建",
                ),
            )
            assertTrue("create should succeed: $create", create.ok)
            eventId = create.externalReference?.toLongOrNull()
            assertNotNull("create must return event id", eventId)
            val created = readEvent(app, eventId!!)
            assertEquals("Zhuli 日历 E2E 原始标题", created?.get("title"))
            assertEquals("真实 CalendarProvider 创建", created?.get("description"))
            assertEquals(begin, created?.get("begin"))
            assertEquals(end, created?.get("end"))

            val newBegin = begin + 24 * 3_600_000L
            val newEnd = newBegin + 45 * 60_000L
            val update = UpdateCalendarEventTool(app).execute(
                mapOf(
                    "eventId" to eventId.toString(),
                    "title" to "Zhuli 日历 E2E 更新标题",
                    "description" to "真实 CalendarProvider 更新",
                    "beginEpochMillis" to newBegin.toString(),
                    "endEpochMillis" to newEnd.toString(),
                ),
            )
            assertTrue("update should succeed: $update", update.ok)
            val updated = readEvent(app, eventId)
            assertEquals("Zhuli 日历 E2E 更新标题", updated?.get("title"))
            assertEquals("真实 CalendarProvider 更新", updated?.get("description"))
            assertEquals(newBegin, updated?.get("begin"))
            assertEquals(newEnd, updated?.get("end"))

            val delete = DeleteCalendarEventTool(app).execute(mapOf("eventId" to eventId.toString()))
            assertTrue("delete should succeed: $delete", delete.ok)
            assertNull("event must be gone after delete", readEvent(app, eventId))
            eventId = null
        } finally {
            eventId?.let { id ->
                runCatching {
                    resolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null)
                }
            }
            runCatching {
                val deleteCalendarUri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
                    .appendPath(calendarId.toString())
                    .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                    .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
                    .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                    .build()
                resolver.delete(deleteCalendarUri, null, null)
            }
        }
    }

    private fun readEvent(app: Context, eventId: Long): Map<String, Any?>? {
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        return app.contentResolver.query(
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
            if (!cursor.moveToFirst()) return@use null
            mapOf(
                "title" to cursor.getString(cursor.getColumnIndexOrThrow(CalendarContract.Events.TITLE)),
                "description" to cursor.getString(cursor.getColumnIndexOrThrow(CalendarContract.Events.DESCRIPTION)),
                "begin" to cursor.getLong(cursor.getColumnIndexOrThrow(CalendarContract.Events.DTSTART)),
                "end" to cursor.getLong(cursor.getColumnIndexOrThrow(CalendarContract.Events.DTEND)),
            )
        }
    }
}
