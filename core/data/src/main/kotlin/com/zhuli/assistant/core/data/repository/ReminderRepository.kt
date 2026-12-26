package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.ReminderDao
import com.zhuli.assistant.core.data.db.ReminderEntity
import java.util.UUID

/** 提醒状态（§11.2）。 */
object ReminderStatus {
    const val PENDING = "PENDING"
    const val FIRED = "FIRED"
    const val DISMISSED = "DISMISSED"
    const val CANCELLED = "CANCELLED"
}

data class ReminderRecord(
    val id: String,
    val title: String,
    val body: String?,
    val triggerAt: Long,
    val status: String,
    val sourceId: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val firedAt: Long?,
    val repeatRule: String?,
    val externalRef: String?,
)

/** 提醒持久化（§11.2）。最小字段集。 */
class ReminderRepository(
    private val dao: ReminderDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun save(record: ReminderRecord) {
        dao.upsert(record.toEntity())
    }

    suspend fun get(id: String): ReminderRecord? = try {
        dao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun list(status: String? = null): List<ReminderRecord> = try {
        val rows = if (status == null) dao.all() else dao.byStatus(status)
        rows.map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun due(now: Long = clock()): List<ReminderRecord> = try {
        dao.due(now).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun markFired(id: String): Boolean = try {
        dao.markFired(id, clock()) > 0
    } catch (_: Exception) {
        false
    }
}

private fun ReminderRecord.toEntity() = ReminderEntity(
    id = id,
    title = title,
    body = body,
    triggerAt = triggerAt,
    status = status,
    sourceId = sourceId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    firedAt = firedAt,
    repeatRule = repeatRule,
    externalRef = externalRef,
)

private fun ReminderEntity.toDomain() = ReminderRecord(
    id = id,
    title = title,
    body = body,
    triggerAt = triggerAt,
    status = status,
    sourceId = sourceId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    firedAt = firedAt,
    repeatRule = repeatRule,
    externalRef = externalRef,
)

/**
 * 新提醒的稳定字符串 ID：rem-<uuid>。
 *
 * 全链路（工具创建 → Repository → ReminderScheduler → ReminderReceiver → 回写 FIRED）
 * 使用同一规则：跨重启唯一、非进程内计数器、可安全用于 zhuli://reminder/<id> 与 requestCode 派生。
 * 历史提醒的数字字符串 ID 不受影响。
 */
fun newReminderId(): String = "rem-${UUID.randomUUID()}"
