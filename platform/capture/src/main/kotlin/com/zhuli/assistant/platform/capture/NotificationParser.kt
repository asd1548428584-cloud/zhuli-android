package com.zhuli.assistant.platform.capture

import android.app.Notification
import android.service.notification.StatusBarNotification

/**
 * Android 通知 → [NotificationPayload] 适配器。
 *
 * 只做结构抽取（title/text/bigText/textLines/MessagingStyle/ongoing/groupSummary/category/progress），
 * 不做任何 AI 调用；抽取后的纯逻辑全部在 [NotificationPayloadSynthesis] / [NotificationFilter]。
 */
object NotificationParser {

    /** 从 StatusBarNotification 抽取纯数据。 */
    fun fromNotification(sbn: StatusBarNotification): NotificationPayload {
        val notification = sbn.notification
        val flags = notification.flags
        val extras = notification.extras
        val extrasMap = HashMap<String, Any?>()
        extras.keySet().forEach { key -> extrasMap[key] = extras.get(key) }
        val extracted = parseExtras(extrasMap)

        return NotificationPayload(
            packageName = sbn.packageName,
            key = sbn.key,
            postTime = sbn.postTime,
            title = extracted.title,
            text = extracted.text,
            bigText = extracted.bigText,
            textLines = extracted.textLines,
            messages = extracted.messages,
            ongoing = flags and Notification.FLAG_ONGOING_EVENT != 0,
            groupSummary = flags and Notification.FLAG_GROUP_SUMMARY != 0,
            category = notification.category,
            isClearable = try { sbn.isClearable } catch (_: Throwable) { true },
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0),
            progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0),
            isMedia = try {
                extras.getBoolean(NotificationKeys.EXTRA_IS_MEDIA, false)
            } catch (_: Throwable) {
                false
            },
        )
    }

    /**
     * 构造去重键：packageName + 通知 key。
     * 完整去重键 = "$sourceKey:$contentHash"，由调用方拼接。
     */
    fun sourceKeyOf(packageName: String, key: String): String = "$packageName:$key"

    /**
     * sourceRef：`notification:$key:$postTime`；postTime 为 0 时退化为内容哈希尾段。
     */
    fun sourceRefOf(key: String, postTime: Long, contentHash: String): String =
        if (postTime > 0) "notification:$key:$postTime" else "notification:$key:${contentHash.take(12)}"
}
