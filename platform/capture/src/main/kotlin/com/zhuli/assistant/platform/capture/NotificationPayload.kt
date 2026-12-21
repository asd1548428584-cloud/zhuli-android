package com.zhuli.assistant.platform.capture

import java.security.MessageDigest

/**
 * 通知解析的纯数据结构与纯函数（V1.4 §6.2：解析/合成/哈希独立于 Android 类型，便于单测）。
 * Android [android.app.Notification] 的抽取在 [NotificationParser] 中完成，
 * 抽取结果通过 [parseExtras] 走与单测完全相同的纯路径。
 */

/** MessagingStyle 中的一条消息。 */
data class MessagePart(
    val sender: String?,
    val text: String,
    val timestampMillis: Long? = null,
)

/** 从 Notification extras 抽取出的结构化内容。 */
data class ExtractedNotification(
    val title: String?,
    val text: String?,
    val bigText: String?,
    val textLines: List<String>,
    val messages: List<MessagePart>,
)

/** 一条通知的完整解析结果（纯数据）。 */
data class NotificationPayload(
    val packageName: String,
    val key: String,
    val postTime: Long,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val textLines: List<String>,
    val messages: List<MessagePart>,
    val ongoing: Boolean,
    val groupSummary: Boolean,
    val category: String?,
    val isClearable: Boolean,
    val progress: Int,
    val progressMax: Int,
    val isMedia: Boolean,
)

/** 合成后的正文长度上限（字符）。 */
const val NOTIFICATION_CONTENT_LIMIT = 4000

object NotificationPayloadSynthesis {

    /**
     * 合成 contentText：
     * 1) MessagingStyle 消息优先，逐条合成“sender: text”；
     * 2) 否则 BigText > Text > TextLines；
     * 3) 标题与正文拼接；超长截断。
     */
    fun synthesizeContentText(payload: NotificationPayload, limit: Int = NOTIFICATION_CONTENT_LIMIT): String {
        val title = payload.title?.trim().orEmpty()
        val body: String? = when {
            payload.messages.isNotEmpty() -> payload.messages.joinToString("\n") { part ->
                val sender = part.sender?.trim().orEmpty()
                if (sender.isBlank()) part.text.trim() else "$sender: ${part.text.trim()}"
            }
            !payload.bigText.isNullOrBlank() -> payload.bigText.trim()
            !payload.text.isNullOrBlank() -> payload.text.trim()
            payload.textLines.any { it.isNotBlank() } -> payload.textLines.joinToString("\n").trim()
            else -> null
        }
        val raw = buildString {
            if (title.isNotEmpty()) append(title)
            if (!body.isNullOrEmpty()) {
                if (isNotEmpty()) append("\n")
                append(body)
            }
        }.trim()
        return if (raw.length > limit) raw.take(limit) else raw
    }

    /** 内容哈希（SHA-256 十六进制）：与 sink 配合做跨进程去重键。 */
    fun contentHash(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }
}

/**
 * 纯函数版 extras 解析：输入 Map<String, Any?>（与 Bundle 的 Map 视图同构），
 * 输出 [ExtractedNotification]。单测直接构造 Map 即可覆盖。
 */
fun parseExtras(extras: Map<String, Any?>): ExtractedNotification {
    fun charSequence(key: String): String? =
        (extras[key] as? CharSequence)?.toString()?.takeIf { it.isNotBlank() }

    val textLines = (extras[NotificationKeys.EXTRA_TEXT_LINES] as? Array<*>)
        ?.map { it?.toString().orEmpty() }
        .orEmpty()

    val messages = (extras[NotificationKeys.EXTRA_MESSAGES] as? Array<*>)
        ?.mapNotNull { parcelable ->
            val bundle = parcelable as? Map<*, *> ?: return@mapNotNull null
            val text = bundle[NotificationKeys.MESSAGE_KEY_TEXT]?.toString()
            if (text.isNullOrBlank()) return@mapNotNull null
            MessagePart(
                sender = bundle[NotificationKeys.MESSAGE_KEY_SENDER]?.toString(),
                text = text,
                timestampMillis = (bundle[NotificationKeys.MESSAGE_KEY_TIMESTAMP] as? Number)?.toLong(),
            )
        }
        .orEmpty()

    return ExtractedNotification(
        title = charSequence(NotificationKeys.EXTRA_TITLE),
        text = charSequence(NotificationKeys.EXTRA_TEXT),
        bigText = charSequence(NotificationKeys.EXTRA_BIG_TEXT),
        textLines = textLines,
        messages = messages,
    )
}

/** NotificationCompat extras 键名集中定义（避免散落字符串）。 */
object NotificationKeys {
    const val EXTRA_TITLE = "android.title"
    const val EXTRA_TEXT = "android.text"
    const val EXTRA_BIG_TEXT = "android.bigText"
    const val EXTRA_TEXT_LINES = "android.textLines"
    const val EXTRA_MESSAGES = "android.messages"
    const val EXTRA_TEMPLATE = "android.template"
    const val EXTRA_IS_MEDIA = "android.isMediaNotification"

    const val MESSAGE_KEY_SENDER = "sender"
    const val MESSAGE_KEY_TEXT = "text"
    const val MESSAGE_KEY_TIMESTAMP = "timestamp"
}
