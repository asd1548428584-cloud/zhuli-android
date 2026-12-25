package com.zhuli.assistant.core.model.dedupe

/** 单个来源对某事件的一次观测（保留证据来源）。 */
data class EventObservation(
    val sourceId: String,
    val domain: String,
    /** 规范化身份键（如同一运单号/同一日程开始时刻+标题），由上层按域生成。 */
    val canonicalKey: String,
    val occurredAt: Long,
)

/** 跨来源合并后的唯一事件（保留全部证据来源）。 */
data class CanonicalEvent(
    val id: String,
    val domain: String,
    val canonicalKey: String,
    /** 全部证据来源（去重后）；用于可追溯与“哪些渠道印证了这个事件”。 */
    val evidenceSourceIds: List<String>,
    /** 观测次数（含同一来源的多次）。 */
    val occurrenceCount: Int,
) {
    val distinctSourceCount: Int get() = evidenceSourceIds.size
}

/**
 * 多源去重（A35）：同一域内 canonicalKey 相同的多个来源观测，只生成一个 [CanonicalEvent]，
 * 并保留全部证据来源。
 *
 * 纯函数、幂等：对输入顺序不敏感（按 domain+key 分组），不同 key 各自独立成事件。
 * canonicalKey 的生成（如运单号规整、日程指纹）由上层按域负责，本类只做归并。
 */
object CanonicalEventMerger {

    fun merge(observations: List<EventObservation>): List<CanonicalEvent> {
        if (observations.isEmpty()) return emptyList()
        return observations
            .groupBy { it.domain.lowercase() to it.canonicalKey }
            .map { (identity, group) ->
                val domain = identity.first
                val key = identity.second
                CanonicalEvent(
                    id = "$domain:$key",
                    domain = domain,
                    canonicalKey = key,
                    evidenceSourceIds = group.map { it.sourceId }.distinct().sorted(),
                    occurrenceCount = group.size,
                )
            }
            .sortedWith(compareBy({ it.domain }, { it.canonicalKey }))
    }
}