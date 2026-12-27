package com.zhuli.assistant.inbox

import com.zhuli.assistant.core.data.repository.JobStatus
import com.zhuli.assistant.core.model.inbox.InboxAssembler
import com.zhuli.assistant.core.model.inbox.InboxCanonicalKey
import com.zhuli.assistant.core.model.inbox.InboxChannel
import com.zhuli.assistant.core.model.inbox.InboxProcessingStatus
import com.zhuli.assistant.core.model.inbox.InboxSourceState
import com.zhuli.assistant.core.model.inbox.SourceEvent
import java.util.Locale

/** 信息箱投影所需的来源快照（不直接依赖 Room 实体，便于纯 JVM 测试）。 */
data class InboxSourceSnapshot(
    val sourceId: String,
    val sourceType: String,
    val sourceRef: String?,
    val sourceKey: String,
    val capturedAt: Long,
    val contentText: String,
    val title: String?,
    val originPackage: String?,
    val metadataJson: String?,
    val inboxState: String = InboxSourceState.ACTIVE,
    /** 该来源最近一次 BATCH_ANALYZE 任务的真实状态（无任务为 null）。 */
    val latestExtractionJobStatus: String? = null,
)

data class InboxSourceView(
    val sourceId: String,
    val sourceType: String,
    val channel: InboxChannel,
    val title: String,
    val excerpt: String,
    val occurredAt: Long,
    val status: InboxProcessingStatus,
    val userIgnored: Boolean,
    val originPackage: String?,
)

data class InboxItemView(
    val id: String,
    val channel: InboxChannel,
    val canonicalKey: String,
    val evidenceSourceIds: List<String>,
    val evidenceCount: Int,
    val sourceCount: Int,
    val status: InboxProcessingStatus,
    val occurredAt: Long,
    val title: String,
    val preview: String,
    val sources: List<InboxSourceView>,
    val userIgnored: Boolean,
)

/**
 * P3：来源处理状态映射（纯函数）。
 *
 * - 用户忽略（source.inboxState=IGNORED）优先于后台任务状态 → IGNORED；
 * - 最近一次 BATCH_ANALYZE 任务 SUCCEEDED → PROCESSED、FAILED → FAILED、CANCELLED → IGNORED；
 * - 其余（PENDING/RUNNING/PAUSED/RETRY_WAIT/无任务）→ PENDING。
 */
object InboxStatusPolicy {
    fun of(inboxState: String?, latestJobStatus: String?): InboxProcessingStatus {
        if (inboxState.equals(InboxSourceState.IGNORED, ignoreCase = true)) {
            return InboxProcessingStatus.IGNORED
        }
        return when (latestJobStatus?.uppercase(Locale.ROOT)) {
            JobStatus.SUCCEEDED -> InboxProcessingStatus.PROCESSED
            JobStatus.FAILED -> InboxProcessingStatus.FAILED
            JobStatus.CANCELLED -> InboxProcessingStatus.IGNORED
            else -> InboxProcessingStatus.PENDING
        }
    }
}

/**
 * P3：把真实来源行 + 最近抽取任务状态投影为信息箱条目。
 *
 * - canonicalKey 来自 [InboxCanonicalKey] 业务域规则，不再用原始 sourceKey；
 * - 时间线归并仍复用 [InboxAssembler]/InboxTimeline 的确定性跨来源聚合；
 * - 次数/来源数/最近时间/状态均从实际证据计算（每条来源按一次证据计）。
 */
object InboxProjection {
    private val WHITESPACE = Regex("\\s+")

    fun build(sources: List<InboxSourceSnapshot>): List<InboxItemView> {
        if (sources.isEmpty()) return emptyList()
        val normalized = sources.map { source ->
            val canonicalKey = InboxCanonicalKey.of(
                sourceType = source.sourceType,
                sourceRef = source.sourceRef,
                sourceKey = source.sourceKey,
                title = source.title,
                contentText = source.contentText,
                originPackage = source.originPackage,
                metadataJson = source.metadataJson,
                capturedAtMillis = source.capturedAt,
            )
            val status = InboxStatusPolicy.of(source.inboxState, source.latestExtractionJobStatus)
            val channel = InboxAssembler.channelOf(source.sourceType)
            val title = displayTitle(source)
            val view = InboxSourceView(
                sourceId = source.sourceId,
                sourceType = source.sourceType,
                channel = channel,
                title = title,
                excerpt = flatten(source.contentText).take(EXCERPT_CHARS),
                occurredAt = source.capturedAt,
                status = status,
                userIgnored = source.inboxState.equals(InboxSourceState.IGNORED, ignoreCase = true),
                originPackage = source.originPackage,
            )
            Triple(canonicalKey, status, view)
        }
        val events = normalized.map { (canonicalKey, status, view) ->
            SourceEvent(
                sourceId = view.sourceId,
                sourceType = view.sourceType,
                canonicalKey = canonicalKey,
                occurredAt = view.occurredAt,
                count = 1,
                status = status,
            )
        }
        val viewsBySourceId = normalized.associate { it.third.sourceId to it.third }
        val timeline = InboxAssembler.assemble(events)
        return timeline.map { item ->
            val groupSources = item.evidenceSourceIds.mapNotNull { viewsBySourceId[it] }
                .sortedWith(compareByDescending<InboxSourceView> { it.occurredAt }.thenBy { it.sourceId })
            val latest = groupSources.maxWithOrNull(compareBy<InboxSourceView> { it.occurredAt }.thenBy { it.sourceId })
            InboxItemView(
                id = item.id,
                channel = item.channel,
                canonicalKey = item.canonicalKey,
                evidenceSourceIds = item.evidenceSourceIds,
                evidenceCount = item.evidenceCount,
                sourceCount = item.evidenceSourceIds.size,
                status = item.status,
                occurredAt = item.occurredAt,
                title = latest?.title ?: item.canonicalKey,
                preview = latest?.excerpt.orEmpty().take(PREVIEW_CHARS),
                sources = groupSources,
                userIgnored = groupSources.isNotEmpty() && groupSources.all { it.userIgnored },
            )
        }.sortedWith(
            compareByDescending<InboxItemView> { it.occurredAt }
                .thenBy { it.channel.name }
                .thenBy { it.canonicalKey },
        )
    }

    /** 展示用安全摘要：单行、限长；不含额外推断。 */
    fun flatten(text: String): String = text.replace(WHITESPACE, " ").trim()

    private fun displayTitle(source: InboxSourceSnapshot): String {
        val explicit = source.title?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) return explicit.take(TITLE_CHARS)
        val firstLine = source.contentText.lineSequence().map { flatten(it) }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return firstLine.take(TITLE_CHARS).ifEmpty { "（无标题来源）" }
    }

    const val TITLE_CHARS: Int = 48
    const val PREVIEW_CHARS: Int = 180
    const val EXCERPT_CHARS: Int = 400
}
