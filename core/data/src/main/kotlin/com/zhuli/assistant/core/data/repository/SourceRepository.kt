package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.DataSourceConfigDao
import com.zhuli.assistant.core.data.db.DataSourceConfigEntity
import com.zhuli.assistant.core.data.db.NotificationSourceRuleDao
import com.zhuli.assistant.core.data.db.NotificationSourceRuleEntity
import com.zhuli.assistant.core.data.db.SourceDao
import com.zhuli.assistant.core.data.db.SourceRecordEntity
import java.security.MessageDigest
import java.util.UUID

/** 数据源类型常量（与采集层、设置 UI、Api 授权共用）。 */
object SourceTypes {
    const val NOTIFICATION = "NOTIFICATION"
    const val SMS = "SMS"
    const val SHARE = "SHARE"
    const val CALENDAR = "CALENDAR"
    const val LOCATION = "LOCATION"
    const val HEALTH = "HEALTH"
    const val CONTACTS = "CONTACTS"
    const val CALL_LOG = "CALL_LOG"
    const val APP_USAGE = "APP_USAGE"
    const val FILE = "FILE"
    /** 对话来源（用户在本应用内直接输入；仅用于自动记忆抽取，不进入采集 UI 枚举 ALL）。 */
    const val CHAT = "CHAT"

    val ALL: List<String> = listOf(
        NOTIFICATION, SMS, SHARE, CALENDAR, LOCATION, HEALTH, CONTACTS, CALL_LOG, APP_USAGE, FILE,
    )
}

/** 采集层提交给本地来源库的输入（不含任何模型/网络调用）。 */
data class SourceInput(
    val sourceType: String,
    val sourceRef: String? = null,
    val sourceKey: String,
    val capturedAt: Long,
    val contentType: String = "TEXT",
    val contentText: String,
    val originPackage: String? = null,
    val title: String? = null,
    val privacyLevel: String = "D2",
    val retentionPolicy: String = "DEFAULT",
    val metadataJson: String? = null,
)

data class SourceSummary(
    val totalActive: Int,
    val byType: Map<String, Int>,
    val latestAt: Long?,
)

/**
 * 来源唯一事实源（A3）。原始正文仅存加密数据库；提交是幂等的（sourceKey 唯一，重复提交返回 null）。
 * 删除只清正文并留墓碑；真正清理由保留策略/用户二次确认执行。
 */
class SourceRepository(
    private val dao: SourceDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun submit(input: SourceInput): String? {
        if (input.contentText.isBlank() || input.sourceKey.isBlank()) return null
        val now = clock()
        val text = if (input.contentText.length > MAX_TEXT_LENGTH) {
            input.contentText.take(MAX_TEXT_LENGTH)
        } else {
            input.contentText
        }
        val entity = SourceRecordEntity(
            id = UUID.randomUUID().toString(),
            sourceType = input.sourceType.uppercase(),
            sourceRef = input.sourceRef,
            sourceKey = input.sourceKey.take(300),
            capturedAt = input.capturedAt.coerceAtLeast(0L),
            contentType = input.contentType,
            contentText = text,
            contentHash = sha256Hex(text),
            originPackage = input.originPackage,
            title = input.title?.take(300),
            privacyLevel = input.privacyLevel,
            retentionPolicy = input.retentionPolicy,
            metadataJson = input.metadataJson,
            deletedAt = null,
            createdAt = now,
        )
        return try {
            val rowId = dao.insertIgnore(entity)
            if (rowId == -1L) null else entity.id
        } catch (_: Exception) {
            null
        }
    }

    suspend fun get(id: String): SourceRecordEntity? = try {
        dao.get(id)
    } catch (_: Exception) {
        null
    }

    suspend fun recent(limit: Int = 50): List<SourceRecordEntity> = try {
        dao.recent(limit.coerceIn(1, 500))
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun recentByType(sourceType: String, limit: Int = 50): List<SourceRecordEntity> = try {
        dao.recentByType(sourceType, limit.coerceIn(1, 500))
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun countActive(): Int = try {
        dao.countActive()
    } catch (_: Exception) {
        0
    }

    suspend fun summary(): SourceSummary = try {
        val counts = SourceTypes.ALL.associateWith { type -> dao.countActiveByType(type) }
            .filterValues { it > 0 }
        SourceSummary(
            totalActive = dao.countActive(),
            byType = counts,
            latestAt = dao.recent(1).firstOrNull()?.capturedAt,
        )
    } catch (_: Exception) {
        SourceSummary(0, emptyMap(), null)
    }

    /** 仅清空正文并写 deletedAt；不物理删除行，供记忆重评估/审计引用。 */
    suspend fun softDelete(id: String): Boolean = try {
        dao.markDeleted(id, clock()) > 0
    } catch (_: Exception) {
        false
    }

    suspend fun purgeDeletedBefore(beforeMillis: Long): Int = try {
        dao.purgeDeletedBefore(beforeMillis)
    } catch (_: Exception) {
        0
    }

    /** P3：批量设置信息箱状态（只影响未删除来源）；返回实际更新行数。 */
    suspend fun setInboxState(ids: Collection<String>, state: String): Int = try {
        if (ids.isEmpty()) 0 else dao.setInboxState(ids.toList(), state)
    } catch (_: Exception) {
        0
    }

    /** A20：已软删除（墓碑）来源 id 集合，用于级联墓碑“证据全部失效”的非用户记忆事实。 */
    suspend fun deletedSourceIds(limit: Int = 5000): Set<String> = try {
        dao.deletedSourceIds(limit.coerceIn(1, 50_000)).toSet()
    } catch (_: Exception) {
        emptySet()
    }

    /** 按数据源保留期把过期来源置为 DELETED（清正文）；返回处理条数。 */
    suspend fun expireByRetention(retentionDaysByType: Map<String, Int>): Int {
        val now = clock()
        var count = 0
        for ((type, days) in retentionDaysByType) {
            if (days <= 0) continue
            val cutoff = now - days.toLong() * 86_400_000L
            try {
                val expired = dao.expiredCandidates(type, cutoff)
                for (row in expired) {
                    count += dao.markDeleted(row.id, now)
                }
            } catch (_: Exception) {
                // 某一来源类型失败不阻断其他类型；下一次维护重试。
            }
        }
        return count
    }

    companion object {
        private const val MAX_TEXT_LENGTH = 50_000

        fun sha256Hex(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
    }
}

class DataSourceConfigRepository(
    private val dao: DataSourceConfigDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 首次启动为每个数据源写入默认关闭配置；必须由用户逐项启用。 */
    suspend fun ensureDefaults() {
        for (type in SourceTypes.ALL) {
            val existing = runCatching { dao.get(type) }.getOrNull()
            if (existing == null) {
                dao.upsert(
                    DataSourceConfigEntity(
                        sourceType = type,
                        enabled = false,
                        retentionDays = defaultRetentionDays(type),
                        allowApiProcessing = false,
                        updatedAt = clock(),
                    ),
                )
            }
        }
    }

    suspend fun all(): List<DataSourceConfigEntity> = try {
        dao.all()
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun get(type: String): DataSourceConfigEntity? = try {
        dao.get(type)
    } catch (_: Exception) {
        null
    }

    suspend fun isEnabled(type: String): Boolean = get(type)?.enabled ?: false

    suspend fun isApiAllowed(type: String): Boolean = get(type)?.allowApiProcessing ?: false

    suspend fun setEnabled(type: String, enabled: Boolean): Boolean = update(type) { it.copy(enabled = enabled) }

    suspend fun setApiAllowed(type: String, allowed: Boolean): Boolean = update(type) { it.copy(allowApiProcessing = allowed) }

    suspend fun setRetentionDays(type: String, days: Int): Boolean =
        update(type) { it.copy(retentionDays = days.coerceIn(1, 3650)) }

    private suspend fun update(type: String, change: (DataSourceConfigEntity) -> DataSourceConfigEntity): Boolean {
        return try {
            val current = dao.get(type) ?: DataSourceConfigEntity(
                sourceType = type,
                enabled = false,
                retentionDays = defaultRetentionDays(type),
                allowApiProcessing = false,
                updatedAt = clock(),
            )
            dao.upsert(change(current).copy(updatedAt = clock()))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun defaultRetentionDays(type: String): Int = when (type) {
        SourceTypes.NOTIFICATION -> 7
        SourceTypes.APP_USAGE -> 14
        else -> 30
    }
}

class NotificationSourceRepository(
    private val dao: NotificationSourceRuleDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun all(): List<NotificationSourceRuleEntity> = try {
        dao.all()
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun isAllowed(packageName: String): Boolean = try {
        dao.get(packageName)?.enabled == true
    } catch (_: Exception) {
        false
    }

    suspend fun setAllowed(packageName: String, appLabel: String?, enabled: Boolean): Boolean = try {
        dao.upsert(
            NotificationSourceRuleEntity(
                packageName = packageName,
                appLabel = appLabel,
                enabled = enabled,
                updatedAt = clock(),
            ),
        )
        true
    } catch (_: Exception) {
        false
    }

    suspend fun remove(packageName: String): Boolean = try {
        dao.delete(packageName)
        true
    } catch (_: Exception) {
        false
    }
}
