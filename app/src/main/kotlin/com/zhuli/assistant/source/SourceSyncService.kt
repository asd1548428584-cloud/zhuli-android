package com.zhuli.assistant.source

import android.content.Context
import com.zhuli.assistant.background.BackgroundScheduler
import com.zhuli.assistant.core.data.repository.BackgroundJobInput
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.SourceInput
import com.zhuli.assistant.core.data.repository.SourceTypes
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.platform.capture.AppUsageReader
import com.zhuli.assistant.platform.capture.CalendarReader
import com.zhuli.assistant.platform.capture.CallLogReader
import com.zhuli.assistant.platform.capture.ContactsReader
import com.zhuli.assistant.platform.capture.LocationReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 来源手动同步（用户点「立即同步」）。
 *
 * 流程：来源开关 → 权限状态 → 批量可同步判定 → Reader 读取（各取前 [SYNC_LIMIT] 条）
 * → SourceRepository.submit（sourceKey 幂等防重复）→ 若允许云端 API 则入队 BATCH_ANALYZE
 * 并 scheduleImmediate。
 *
 * 边界：
 * - NOTIFICATION/SMS/SHARE 由系统事件自动采集，不批量同步（NOT_BATCH_SYNCABLE）；
 * - HEALTH 为 stub（NOT_AVAILABLE）；
 * - 正文只入库（SourceRepository），不含 API key；读取器异常吞成固定错误码；
 * - SCHEDULE_EXACT_ALARM 不阻塞来源开启（提醒可降级），不在本服务处理。
 */
class SourceSyncService(
    private val context: Context,
    private val handle: AppContainer.Bootstrapped,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun sync(sourceType: String): SourceSyncOutcome = withContext(Dispatchers.IO) {
        runCatching { syncInternal(sourceType) }
            .getOrElse {
                SourceSyncOutcome(
                    code = SourceAccessPolicy.SyncCodes.SYNC_FAILED,
                    label = SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.SYNC_FAILED),
                )
            }
    }

    private suspend fun syncInternal(sourceType: String): SourceSyncOutcome {
        if (SourceAccessPolicy.isUnavailable(sourceType)) {
            return outcome(SourceAccessPolicy.SyncCodes.NOT_AVAILABLE)
        }
        if (!SourceAccessPolicy.isBatchSyncable(sourceType)) {
            return outcome(SourceAccessPolicy.SyncCodes.NOT_BATCH_SYNCABLE)
        }
        if (!handle.dataSourceConfig.isEnabled(sourceType)) {
            return outcome(SourceAccessPolicy.SyncCodes.SOURCE_DISABLED)
        }
        val access = SourceAccessManager.status(context, sourceType)
        if (access.state != SourceAccessPolicy.SourceAccessState.READY) {
            val missing = access.missingRuntimePermissions.ifEmpty { listOf("SPECIAL_SETTINGS") }
            return SourceSyncOutcome(
                code = SourceAccessPolicy.SyncCodes.PERMISSION_REQUIRED,
                label = SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.PERMISSION_REQUIRED),
            ).copy(label = "${access.statusText}（${missing.joinToString(separator = "、")}）")
        }

        return when (sourceType) {
            SourceTypes.CALENDAR -> syncCalendar()
            SourceTypes.CONTACTS -> syncContacts()
            SourceTypes.CALL_LOG -> syncCallLog()
            SourceTypes.APP_USAGE -> syncAppUsage()
            SourceTypes.LOCATION -> syncLocation()
            else -> outcome(SourceAccessPolicy.SyncCodes.NOT_BATCH_SYNCABLE)
        }
    }

    private suspend fun syncCalendar(): SourceSyncOutcome {
        val events = CalendarReader(context).readUpcoming(daysAhead = 30, limit = SYNC_LIMIT)
        return submitEvents(
            sourceType = SourceTypes.CALENDAR,
            items = events.map { event ->
                SourceInput(
                    sourceType = SourceTypes.CALENDAR,
                    sourceRef = "calendar",
                    // eventId + 开始时间：同一事件重复同步幂等；改期会新增一条（可接受的边界）。
                    sourceKey = "calendar:${event.id}:${event.startMillis}",
                    capturedAt = event.startMillis.coerceAtLeast(0L),
                    contentType = "TEXT",
                    contentText = buildString {
                        event.title?.takeIf { it.isNotBlank() }?.let { append(it) }
                        event.description?.takeIf { it.isNotBlank() }?.let { append(" | ").append(it) }
                        event.location?.takeIf { it.isNotBlank() }?.let { append(" | 地点：").append(it) }
                        if (isBlank()) append("(无标题日历事件)")
                    },
                    title = event.title,
                    metadataJson = "allDay=${event.allDay};calendarId=${event.calendarId ?: -1}",
                )
            },
        )
    }

    private suspend fun syncContacts(): SourceSyncOutcome {
        val records = ContactsReader(context).readAll(limit = SYNC_LIMIT)
        return submitEvents(
            sourceType = SourceTypes.CONTACTS,
            items = records.map { contact ->
                val name = contact.displayName?.takeIf { it.isNotBlank() } ?: "未知联系人"
                val number = contact.number?.takeIf { it.isNotBlank() } ?: ""
                SourceInput(
                    sourceType = SourceTypes.CONTACTS,
                    sourceRef = "contacts",
                    // 姓名 + 号码：同一联系人同一号码幂等；号码变更会新增（Reader 不暴露 contactId）。
                    sourceKey = "contacts:${name.lowercase()}:$number",
                    capturedAt = clock(),
                    contentType = "TEXT",
                    contentText = if (number.isBlank()) name else "$name $number",
                    title = name,
                )
            },
        )
    }

    private suspend fun syncCallLog(): SourceSyncOutcome {
        val records = CallLogReader(context).readRecent(limit = SYNC_LIMIT)
        return submitEvents(
            sourceType = SourceTypes.CALL_LOG,
            items = records.map { record ->
                SourceInput(
                    sourceType = SourceTypes.CALL_LOG,
                    sourceRef = "calllog",
                    // 时间戳 + 脱敏号码 + 类型：Reader 不暴露 _ID，组合键已足够防重复。
                    sourceKey = "calllog:${record.timestampMillis}:${record.numberMasked ?: ""}:${record.callType}",
                    capturedAt = record.timestampMillis.coerceAtLeast(0L),
                    contentType = "TEXT",
                    contentText = buildString {
                        record.cachedName?.takeIf { it.isNotBlank() }?.let { append(it).append(' ') }
                        record.numberMasked?.let { append(it) }
                        append(" | ${callTypeLabel(record.callType)}")
                        if (record.durationSeconds > 0) append(" | ${record.durationSeconds}秒")
                    },
                    title = record.cachedName,
                    metadataJson = "callType=${record.callType};durationSeconds=${record.durationSeconds}",
                )
            },
        )
    }

    private suspend fun syncAppUsage(): SourceSyncOutcome {
        val records = AppUsageReader(context).readRecent(days = 1, limit = SYNC_LIMIT)
        val now = clock()
        return submitEvents(
            sourceType = SourceTypes.APP_USAGE,
            items = records.map { usage ->
                val dayKey = (usage.lastUsedTimeMillis ?: now) / DAY_MILLIS * DAY_MILLIS
                SourceInput(
                    sourceType = SourceTypes.APP_USAGE,
                    sourceRef = "app_usage",
                    // 包名 + 自然日：当日重复同步幂等。
                    sourceKey = "appusage:${usage.packageName}:$dayKey",
                    capturedAt = now,
                    contentType = "TEXT",
                    contentText = buildString {
                        append(usage.packageName)
                        append(" | 前台 ").append(usage.foregroundTimeMillis / 1000 / 60).append(" 分钟")
                        usage.lastUsedTimeMillis?.let {
                            append(" | 最后使用 ").append(it)
                        }
                    },
                    title = usage.packageName,
                )
            },
        )
    }

    private suspend fun syncLocation(): SourceSyncOutcome {
        val snapshot = LocationReader(context).lastKnownLocation()
        val lat = snapshot.latitude
        val lon = snapshot.longitude
        if (lat == null || lon == null) {
            return outcome(SourceAccessPolicy.SyncCodes.SYNC_EMPTY)
        }
        val ts = snapshot.timeMillis ?: clock()
        val input = SourceInput(
            sourceType = SourceTypes.LOCATION,
            sourceRef = "location",
            // 时间戳 + provider：同一快照重复同步幂等。
            sourceKey = "location:$ts:${snapshot.provider ?: "unknown"}",
            capturedAt = ts,
            contentType = "TEXT",
            contentText = buildString {
                append("位置快照 ").append(lat).append(',').append(lon)
                snapshot.accuracyMeters?.let { append(" | 精度±").append(it).append('m') }
                snapshot.provider?.let { append(" | ").append(it) }
            },
            title = "位置快照",
            metadataJson = "accuracyMeters=${snapshot.accuracyMeters ?: -1}",
        )
        return submitList(listOf(input))
    }

    /** 读取一批 SourceInput：逐条幂等入库，统计 created/skipped；允许 API 时入队 BATCH_ANALYZE。 */
    private suspend fun submitEvents(sourceType: String, items: List<SourceInput>): SourceSyncOutcome =
        submitList(items)

    private suspend fun submitList(items: List<SourceInput>): SourceSyncOutcome {
        if (items.isEmpty()) return outcome(SourceAccessPolicy.SyncCodes.SYNC_EMPTY)
        val allowApi = handle.dataSourceConfig.isApiAllowed(items.first().sourceType)
        var created = 0
        val createdIds = mutableListOf<String>()
        for (input in items) {
            val id = handle.sources.submit(input)
            if (id != null) {
                created++
                createdIds += id
            }
        }
        if (allowApi && createdIds.isNotEmpty()) {
            enqueueBatchAnalyze(createdIds)
        }
        return SourceSyncOutcome(
            code = SourceAccessPolicy.SyncCodes.SYNC_OK,
            created = created,
            skipped = items.size - created,
            label = SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.SYNC_OK, created),
        )
    }

    /** 仅在来源允许云端 API 处理时入队；dedupeKey=extract:<sourceId>，与 captureSink 一致。 */
    private suspend fun enqueueBatchAnalyze(sourceIds: List<String>) {
        val now = clock()
        runCatching {
            BackgroundJobRepository(handle.database.backgroundJobDao()).enqueue(
                BackgroundJobInput(
                    jobType = JobType.BATCH_ANALYZE,
                    notBefore = now,
                    dedupeKey = "extract:${sourceIds.first()}",
                    payloadJson = sourceIds.first(),
                ),
            )
            // 其余来源 id 由批量扫描按范围处理；每来源一条代表任务即可触发立即处理。
            for (id in sourceIds.drop(1)) {
                BackgroundJobRepository(handle.database.backgroundJobDao()).enqueue(
                    BackgroundJobInput(
                        jobType = JobType.BATCH_ANALYZE,
                        notBefore = now,
                        dedupeKey = "extract:$id",
                        payloadJson = id,
                    ),
                )
            }
            BackgroundScheduler.scheduleImmediate(context)
        }
    }

    private fun outcome(code: String) = SourceSyncOutcome(
        code = code,
        label = SourceAccessPolicy.outcomeMessage(code),
    )

    private fun callTypeLabel(callType: Int): String = when (callType) {
        1 -> "来电"
        2 -> "去电"
        3 -> "未接来电"
        4 -> "已拒接"
        5 -> "语音信箱"
        else -> "通话"
    }

    data class SourceSyncOutcome(
        val code: String,
        val created: Int = 0,
        val skipped: Int = 0,
        val label: String? = null,
    )

    companion object {
        /** 每个来源单次同步的条数上限（避免主线程/数据库长事务卡顿）。 */
        const val SYNC_LIMIT = 40
        private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    }
}
