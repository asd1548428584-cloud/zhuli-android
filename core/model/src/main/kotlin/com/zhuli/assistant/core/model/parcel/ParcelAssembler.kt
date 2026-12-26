package com.zhuli.assistant.core.model.parcel

/** 单一来源的一次快递观测（短信/通知/邮件/分享等）。 */
data class ParcelObservation(
    val sourceId: String,
    val text: String,
    val occurredAt: Long,
)

/**
 * 快递四源归并（A38）：从多来源自由文本中抽取运单号并归并为 [Parcel]。
 */
object ParcelAssembler {

    /** 字母前缀型（如 SF1234567890123）或纯数字型（12~18 位）运单号。 */
    private val TRACKING_REGEX =
        Regex("(?<![A-Za-z0-9])(?:[A-Za-z]{2,4}\\d{10,16}|\\d{12,18})(?![A-Za-z0-9])")

    /** 中国大陆手机号（11 位）。 */
    private val MOBILE_REGEX = Regex("^1[3-9]\\d{9}$")

    /**
     * 从自由文本中抽取候选运单号。
     * - 去重并保持出现顺序；
     * - 明确排除中国大陆手机号。
     */
    fun extractTrackingNumbers(text: String): List<String> {
        val result = LinkedHashSet<String>()
        for (match in TRACKING_REGEX.findAll(text)) {
            val candidate = match.value
            if (MOBILE_REGEX.matches(candidate)) continue
            result.add(candidate)
        }
        return result.toList()
    }

    /**
     * 归并多条观测为快递列表：
     * - 每条观测抽取运单号，用 [ParcelKeys.detectCarrier] 识别承运商、[ParcelKeys.normalize] 规整；
     * - 按 canonicalKey（carrier.name + ":" + normalize）合并同一运单；
     * - 每个观测生成一条事件（status = "来源:<sourceId>"）；
     * - 输出按 canonicalKey 升序，事件按 occurredAt 升序。
     */
    fun assemble(observations: List<ParcelObservation>): List<Parcel> {
        class Agg(val trackingNumber: String, val carrier: ParcelCarrier) {
            val events = mutableListOf<ParcelTrackingEvent>()
        }

        val aggregated = LinkedHashMap<String, Agg>()
        for (obs in observations) {
            for (raw in extractTrackingNumbers(obs.text)) {
                val normalized = ParcelKeys.normalize(raw)
                val carrier = ParcelKeys.detectCarrier(raw)
                val key = "${carrier.name}:$normalized"
                val agg = aggregated.getOrPut(key) { Agg(normalized, carrier) }
                agg.events.add(
                    ParcelTrackingEvent(status = "来源:${obs.sourceId}", occurredAt = obs.occurredAt),
                )
            }
        }

        return aggregated.entries
            .sortedBy { it.key }
            .map { (_, agg) ->
                Parcel(
                    trackingNumber = agg.trackingNumber,
                    carrier = agg.carrier,
                    events = agg.events.sortedWith(
                        compareBy({ it.occurredAt }, { it.status }, { it.description ?: "" }),
                    ),
                )
            }
    }
}