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
 * - 验证码通知按“渠道 + 验证码 + 自然日”归并（同一码跨天不合并，避免把旧验证码和新验证码混为一谈）；
 * - 账单/支付类通知按“金额 + 自然日”归并（仅当文本明确命中消费/支付/入账等词与“X 元”金额）；
 * - 联系人/位置来源按“类型 + 规范化标识/文本摘要”归并（不跨类型合并）；
 * - 其余来源保守回退到“类型 + 内容摘要（过短文本附 sourceKey）”，不做无依据的跨渠道合并。
 */
object InboxCanonicalKey {
    private val PICKUP_CODE = Regex(
        "(?:取件码|取件号|取货码|提货码|自提码|取件密码)[：:\\s]*([A-Za-z0-9-]{4,16})",
    )
    private val PICKUP_BY_CODE = Regex("凭[：:\\s]*([A-Za-z0-9-]{4,16})[\\s]*取件")
    private val CALENDAR_KEY = Regex("^calendar:([^:]+):")
    private val WHITESPACE = Regex("\\s+")

    /** 验证码类短信/通知：验证码/校验码/动态码/确认码/安全码 后 12 个非数字字符内出现 4–8 位数字。 */
    private val OTP_CODE = Regex("(?:验证码|校验码|动态码|确认码|安全码)[^0-9]{0,12}([0-9]{4,8})")

    /** 账单/支付类：消费/支付/付款/扣款/支出/入账/收入/转账/还款 后 10 个非数字字符内出现「N 元」。 */
    private val BILL_AMOUNT = Regex(
        "(?:消费|支付|付款|扣款|支出|入账|收入|转账|还款)[^0-9]{0,10}([0-9]+(?:\\.[0-9]{1,2})?)\\s*元",
    )

    fun of(
        sourceType: String,
        sourceRef: String?,
        sourceKey: String,
        title: String?,
        contentText: String,
        originPackage: String?,
        metadataJson: String?,
        /** 采集时间（毫秒）；验证码/账单类按自然日分桶去重时需要，缺省时退化为内容摘要。 */
        capturedAtMillis: Long? = null,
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

        // 验证码：按「渠道 + 验证码 + 自然日」归并，同一验证码在不同渠道同一天视为同一事件。
        val otpCode = OTP_CODE.find(contentText)?.groupValues?.get(1)
        if (!otpCode.isNullOrBlank()) {
            val channel = originPackage?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: type
            return "otp:$channel:$otpCode:${dayBucket(capturedAtMillis, contentText)}"
        }

        // 账单/支付：按「金额 + 自然日」归并；金额规整为最多两位小数的十进制数字串。
        val billAmount = BILL_AMOUNT.find(contentText)?.groupValues?.get(1)
        if (!billAmount.isNullOrBlank()) {
            val normalizedAmount = billAmount.trim().trimEnd('0').trimEnd('.').ifEmpty { "0" }
            return "bill:$normalizedAmount:${dayBucket(capturedAtMillis, contentText)}"
        }

        // 联系人 / 位置：同类型内按稳定标识或规范化内容归并，不跨类型合并。
        if (type == "CONTACTS") {
            val seed = sourceRef?.trim()?.takeIf { it.isNotEmpty() } ?: normalize(contentText)
            return "contact:${digest(seed)}"
        }
        if (type == "LOCATION") {
            return "location:${digest(normalize(contentText))}"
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

    /** 自然日桶：有采集时间时按 UTC 日序号；没有时用内容摘要，保证纯函数可重放。 */
    private fun dayBucket(capturedAtMillis: Long?, content: String): String =
        if (capturedAtMillis != null && capturedAtMillis > 0L) {
            "d" + (capturedAtMillis / 86_400_000L).toString()
        } else {
            "h" + digest(content).take(8)
        }

    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(24)
}
