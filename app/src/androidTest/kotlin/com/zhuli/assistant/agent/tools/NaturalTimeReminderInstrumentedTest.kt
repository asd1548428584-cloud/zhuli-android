package com.zhuli.assistant.agent.tools

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.data.repository.ReminderStatus
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.platform.capture.ReminderScheduler
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P2：真实 Android 环境下 CreateReminderTool 接受自然语言时间（非 epoch 数字），
 * 解析为“明天下午三点”的本地时间，写入加密库并回读校验；同时验证自然时间表格通过 schema 校验。
 */
@RunWith(AndroidJUnit4::class)
class NaturalTimeReminderInstrumentedTest {
    @Test
    fun createReminderToolParsesNaturalTimeAndPersists() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ZhuliApplication>()
        val handle = when (val outcome = app.container.current() ?: app.container.bootstrap()) {
            is AppContainer.BootOutcome.Ready -> outcome.handle
            is AppContainer.BootOutcome.Blocked -> {
                fail("bootstrap blocked: ${outcome.code}")
                throw AssertionError("unreachable")
            }
        }
        val repo = ReminderRepository(handle.database.reminderDao())
        val id = "rem-natural-time-${UUID.randomUUID()}"
        val zone = ZoneId.systemDefault()
        val expectedLocal = ZonedDateTime.now(zone).toLocalDate().plusDays(1).atTime(15, 0)
        val tool = CreateReminderTool(
            context = app,
            reminderRepository = repo,
            idGenerator = { id },
        )
        try {
            val result = tool.execute(
                mapOf("title" to "自然时间解析测试", "atEpochMillis" to "明天下午三点"),
            )
            assertTrue("natural time reminder should succeed: $result", result.ok)
            assertEquals(id, result.externalReference)
            val persisted = repo.get(id)
            assertNotNull("reminder must be persisted", persisted)
            val actualLocal = java.time.Instant.ofEpochMilli(persisted!!.triggerAt).atZone(zone).toLocalDateTime()
            assertEquals(expectedLocal, actualLocal)
            assertEquals(ReminderStatus.PENDING, persisted.status)
            assertEquals("自然时间解析测试", persisted.title)
            assertTrue(persisted.triggerAt > System.currentTimeMillis())
        } finally {
            ReminderScheduler(app).cancel(id)
            repo.get(id)?.let { current ->
                repo.save(current.copy(status = ReminderStatus.CANCELLED, updatedAt = System.currentTimeMillis()))
            }
        }
    }
}
