package com.zhuli.assistant.core.model.inbox

/** 原始来源事件（未归并，来自单一渠道）。 */
data class SourceEvent(
    val sourceId: String,
    val sourceType: String,
    val canonicalKey: String,
    val occurredAt: Long,
    val count: Int = 1,
    val status: InboxProcessingStatus = InboxProcessingStatus.PENDING,
)

/**
 * 信息箱组装器（A41）：把多渠道原始来源事件映射为渠道，并组装成按 canonicalKey 归并的时间线。
 * 纯函数、确定性。
 */
object InboxAssembler {

    fun channelOf(sourceType: String): InboxChannel = when (sourceType.uppercase()) {
        "SMS" -> InboxChannel.SMS
        "EMAIL", "MAIL" -> InboxChannel.EMAIL
        "SHARE", "SHARE_TEXT", "SHARE_URL" -> InboxChannel.SHARE
        "NOTIFICATION" -> InboxChannel.NOTIFICATION
        "CALENDAR", "REMINDER" -> InboxChannel.SYSTEM
        "CHAT" -> InboxChannel.SYSTEM
        else -> InboxChannel.API
    }

    fun assemble(events: List<SourceEvent>): List<TimelineItem> {
        val items = events.map { event ->
            TimelineItem(
                id = event.sourceId,
                channel = channelOf(event.sourceType),
                canonicalKey = event.canonicalKey,
                evidenceSourceIds = listOf(event.sourceId),
                evidenceCount = event.count,
                status = event.status,
                occurredAt = event.occurredAt,
            )
        }
        return InboxTimeline.build(items)
    }
}