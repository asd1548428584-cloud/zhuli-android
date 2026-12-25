package com.zhuli.assistant.core.model.parcel

/** 承运商（未知归 OTHER；可由用户显式指定）。 */
enum class ParcelCarrier { SF, JD, EMS, ZTO, YTO, YUNDA, OTHER }

/** 单条轨迹事件。 */
data class ParcelTrackingEvent(
    val status: String,
    val description: String? = null,
    val occurredAt: Long,
)

/**
 * 快递统一实体（A38 基础）：运单号 + 承运商 + 轨迹事件。
 * - [canonicalKey] 用于跨渠道（短信/邮件/分享/通知）去重合并（对接 A35）。
 */
data class Parcel(
    val trackingNumber: String,
    val carrier: ParcelCarrier,
    val events: List<ParcelTrackingEvent> = emptyList(),
) {
    /** 最新轨迹（按发生时间）。 */
    fun latest(): ParcelTrackingEvent? = events.maxByOrNull { it.occurredAt }

    /** 规范化去重键：承运商 + 规整后的运单号。 */
    val canonicalKey: String get() = "${carrier.name}:${ParcelKeys.normalize(trackingNumber)}"
}

/** 运单号规整与承运商识别（纯函数）。 */
object ParcelKeys {

    /** 去空格/连字符并大写。 */
    fun normalize(trackingNumber: String): String =
        trackingNumber.trim().uppercase().replace(" ", "").replace("-", "")

    /** 基于前缀的保守识别；无法判定返回 OTHER（不臆测）。 */
    fun detectCarrier(trackingNumber: String): ParcelCarrier {
        val n = normalize(trackingNumber)
        return when {
            n.startsWith("SF") -> ParcelCarrier.SF
            n.startsWith("JD") -> ParcelCarrier.JD
            n.startsWith("EMS") || n.startsWith("EA") || n.startsWith("EB") -> ParcelCarrier.EMS
            n.startsWith("ZTO") -> ParcelCarrier.ZTO
            n.startsWith("YTO") -> ParcelCarrier.YTO
            n.startsWith("YD") -> ParcelCarrier.YUNDA
            else -> ParcelCarrier.OTHER
        }
    }
}