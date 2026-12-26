package com.zhuli.assistant.core.model.inbox

/** 信息箱渠道（数据来自哪里）。 */
enum class InboxChannel { SMS, EMAIL, SHARE, NOTIFICATION, API, SYSTEM }

/** 处理状态。 */
enum class InboxProcessingStatus { PENDING, PROCESSED, FAILED, IGNORED }

/** 来源在信息箱中的用户状态（P3：忽略只影响展示，不删除原始来源与记忆证据）。 */
object InboxSourceState {
    const val ACTIVE: String = "ACTIVE"
    const val IGNORED: String = "IGNORED"
}

/** 信息箱条目（可跨来源合并后的时间线条目）。 */
data class TimelineItem(
    val id: String,
    val channel: InboxChannel,
    val canonicalKey: String,
    val evidenceSourceIds: List<String>,
    val evidenceCount: Int,
    val status: InboxProcessingStatus,
    val occurredAt: Long,
)

/**
 * 信息箱时间线（A41 基础）：按 canonicalKey 合并多渠道同事件，保留证据数量与来源，
 * 并聚合处理状态（任一 FAILED→FAILED；有 PENDING→PENDING；全 PROCESSED→PROCESSED；否则 IGNORED）。
 * 纯函数、确定性。
 */
object InboxTimeline {

    fun build(items: List<TimelineItem>): List<TimelineItem> {
        if (items.isEmpty()) return emptyList()
        return items.groupBy { it.canonicalKey }
            .map { (key, group) ->
                val sorted = group.sortedBy { it.occurredAt }
                TimelineItem(
                    id = key,
                    channel = sorted.first().channel,
                    canonicalKey = key,
                    evidenceSourceIds = group.flatMap { it.evidenceSourceIds }.distinct().sorted(),
                    evidenceCount = group.sumOf { it.evidenceCount },
                    status = aggregateStatus(group.map { it.status }),
                    occurredAt = sorted.last().occurredAt,
                )
            }
            .sortedWith(compareBy({ it.channel.name }, { it.canonicalKey }))
    }

    fun aggregateStatus(statuses: List<InboxProcessingStatus>): InboxProcessingStatus = when {
        statuses.isEmpty() -> InboxProcessingStatus.IGNORED
        statuses.any { it == InboxProcessingStatus.FAILED } -> InboxProcessingStatus.FAILED
        statuses.any { it == InboxProcessingStatus.PENDING } -> InboxProcessingStatus.PENDING
        statuses.all { it == InboxProcessingStatus.PROCESSED } -> InboxProcessingStatus.PROCESSED
        else -> InboxProcessingStatus.IGNORED
    }
}
