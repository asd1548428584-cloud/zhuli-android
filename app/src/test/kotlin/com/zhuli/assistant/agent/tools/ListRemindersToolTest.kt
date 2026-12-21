package com.zhuli.assistant.agent.tools

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.ReminderDao
import com.zhuli.assistant.core.data.db.ReminderEntity
import com.zhuli.assistant.core.data.repository.ReminderRepository
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** ListRemindersTool 纯 JVM 测试：假 DAO 验证只读列出与状态过滤。 */
class ListRemindersToolTest {
    private fun reminder(
        id: String,
        title: String,
        status: String,
        triggerAt: Long = 1_700_000_000_000L,
    ) = ReminderEntity(
        id = id, title = title, body = "正文", triggerAt = triggerAt, status = status,
        sourceId = null, createdAt = 1_000L, updatedAt = 1_000L, firedAt = null,
        repeatRule = null, externalRef = null,
    )

    private fun repository(reminders: List<ReminderEntity>) = ReminderRepository(
        object : ReminderDao {
            override suspend fun upsert(entity: ReminderEntity) = 1L
            override suspend fun get(id: String) = null
            override suspend fun all() = reminders
            override suspend fun byStatus(status: String) = reminders
            override suspend fun due(now: Long) = emptyList<Nothing>()
            override suspend fun markFired(id: String, now: Long) = 0
        },
    )

    @Test
    fun listsAllReminders() = runBlocking {
        val tool = ListRemindersTool(repository(listOf(reminder("r1", "复盘", "PENDING"), reminder("r2", "吃药", "PENDING"))))
        val result = tool.execute(emptyMap())
        assertThat(result.ok).isTrue()
        assertThat(result.summary).contains("复盘")
        assertThat(result.summary).contains("吃药")
        assertThat(result.summary).contains("共 2 条")
    }

    @Test
    fun filtersByStatus() = runBlocking {
        val tool = ListRemindersTool(repository(listOf(reminder("r1", "复盘", "PENDING"), reminder("r2", "旧提醒", "FIRED"))))
        val result = tool.execute(mapOf("status" to "PENDING"))
        assertThat(result.ok).isTrue()
        assertThat(result.summary).contains("复盘")
    }

    @Test
    fun emptyRemindersReported() = runBlocking {
        val tool = ListRemindersTool(repository(emptyList()))
        val result = tool.execute(emptyMap())
        assertThat(result.ok).isTrue()
        assertThat(result.summary).contains("没有提醒")
    }
}
