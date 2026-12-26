package com.zhuli.assistant.core.model.inbox

import com.zhuli.assistant.core.model.parcel.ParcelAssembler
import com.zhuli.assistant.core.model.parcel.ParcelCarrier
import com.zhuli.assistant.core.model.parcel.ParcelKeys
import java.security.MessageDigest
import java.util.Locale

/**
 * P3：信息箱业务域 canonicalKey（纯函数、确定性）。
 *
 * 不再把原始 sourceKey 当成所有事件的统一键：
 * - 日历事件按事件 ID（忽略改期产生的不同开始时间）归并；
 * - 快递按现有 ParcelKeys 的“承运商 + 规整运单号”归并，跨短信/通知/分享可合并；
 * - 取件通知按“取件码”归并；
 * - 提醒按提醒 ID 归并；
 * - 其余来源保守回退到“类型 + 内容摘要（过短文本附 sourceKey）”，不做无依据的跨渠道合并。
 */
object InboxCanonicalKey {
    private val PICKUP_CODE = Regex(
        "(?:取件码|取件号|取货码|提货码|自提码|取件密码)[：:\\s]*([A-Za-z0-9-]{4,16})",
    )
    private val PICKUP_BY_CODE = Regex("凭[：:\\s]*([A-Za-z0-9-]{4,16})[\\s]*取件")
    private val CALENDAR_KEY = Regex("^calendar:([^:]+):")
    private val WHITESPACE = Regex("\\s+")

    fun of(
        sourceType: String,
        sourceRef: String?,
        sourceKey: String,
        title: String?,
        contentText: String,
        originPackage: String?,
        metadataJson: String?,
    ): String {
        val type = sourceType.uppercase(Locale.ROOT)
        val content = normalize(contentText)

        if (type == "CALENDAR" || sourceKey.startsWith("calendar:", ignoreCase = true)) {
            val eventId = CALENDAR_KEY.find(sourceKey)?.groupValues?.get(1)
            return if (!eventId.isNullOrBlank()) {
                "calendar:event:$eventId"
            } else {
                "calendar:content:${digest(content)}"
            }
        }

        // 部分快递通知会写成 “SF 1234567890123”。原文本可能先命中纯数字段，再合并去空格结果，
        // 优先带承运商前缀的候选，保证与另一渠道的 “SF1234567890123” 归并到同一 canonicalKey。
        val candidates = (
            ParcelAssembler.extractTrackingNumbers(contentText) +
                ParcelAssembler.extractTrackingNumbers(contentText.replace(" ", ""))
            ).distinct()
        val tracking = candidates.firstOrNull { ParcelKeys.detectCarrier(it) != ParcelCarrier.OTHER }
            ?: candidates.firstOrNull()
        if (tracking != null) {
            val carrier = ParcelKeys.detectCarrier(tracking)
            return "parcel:${carrier.name}:${ParcelKeys.normalize(tracking)}"
        }

        val pickupCode = PICKUP_CODE.find(contentText)?.groupValues?.get(1)
            ?: PICKUP_BY_CODE.find(contentText)?.groupValues?.get(1)
        if (!pickupCode.isNullOrBlank()) {
            return "pickup:${pickupCode.uppercase(Locale.ROOT)}"
        }

        val reminderId = metadataValue(metadataJson, "reminderId")
            ?: metadataValue(metadataJson, "reminder_id")
        if (!reminderId.isNullOrBlank()) return "reminder:$reminderId"
        if (type == "REMINDER") {
            val id = sourceKey.removePrefix("reminder:").substringBefore(':').takeIf { it.isNotBlank() }
                ?: digest(content)
            return "reminder:$id"
        }

        val fallbackSeed = if (content.length >= 8) content else "$type|$sourceKey|$content"
        return "raw:$type:${digest(fallbackSeed)}"
    }

    private fun metadataValue(metadataJson: String?, key: String): String? {
        if (metadataJson.isNullOrBlank()) return null
        return metadataJson.split(';').firstNotNullOfOrNull { part ->
            val index = part.indexOf('=')
            if (index <= 0) return@firstNotNullOfOrNull null
            val k = part.substring(0, index).trim()
            val v = part.substring(index + 1).trim()
            if (k.equals(key, ignoreCase = true) && v.isNotEmpty()) v else null
        }
    }

    private fun normalize(text: String): String =
        text.replace(WHITESPACE, " ").trim().lowercase(Locale.ROOT)

    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(24)
}
