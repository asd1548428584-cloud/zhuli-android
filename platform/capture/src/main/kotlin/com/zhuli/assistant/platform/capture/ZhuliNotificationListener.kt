package com.zhuli.assistant.platform.capture

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.zhuli.assistant.core.model.feedback.SelfReminderFeedbackPolicy
import com.zhuli.assistant.core.model.feedback.SourceOrigin

/**
 * 通知监听（V1.4 §6.2 / §15.2）。
 *
 * - 只在 [onListenerConnected] 后处理；断开只停止处理并 requestRebind（SecurityException 捕获）；
 * - 权限已授予 ≠ 实际连接：[NotificationListenerState] 分开记录两层状态；
 * - 快速解析：不调用 AI、不阻塞；噪声过滤 + 白名单 + 硬红线早筛后交给 sink；
 * - 同一通知更新（同 key）相同内容去重；同 key 内容变化生成新 sourceKey 入库，
 *   新内容不会被 sink 的唯一索引永久丢弃；删除通知不删源数据（no-op）。
 */
class ZhuliNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        NotificationListenerState.setConnected(this, true)
    }

    override fun onListenerDisconnected() {
        NotificationListenerState.setConnected(this, false)
        // 断开后系统只允许 requestRebind 等受限操作；权限不足必须安全捕获。
        try {
            requestRebind(ComponentName(this, ZhuliNotificationListener::class.java))
        } catch (_: SecurityException) {
            // 系统未授予绑定权限：等待系统重新绑定，不崩溃。
        } catch (_: Throwable) {
            // 其他运行时异常不得把监听进程带崩。
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!NotificationListenerState.isConnected(this)) return
        if (!CaptureRuntime.isSourceEnabled(CaptureSourceType.NOTIFICATION)) return
        if (!CaptureRuntime.isPackageAllowed(sbn.packageName)) return
        // A36：抑制本应用自身产生的通知被再次采集，避免“自己的提醒→又被采集→再生成”的自我反馈环。
        if (SelfReminderFeedbackPolicy.shouldSuppressAsCapture(SourceOrigin(sbn.packageName), packageName)) return
        try {
            val payload = NotificationParser.fromNotification(sbn)
            if (NotificationFilter.isNoise(payload)) return

            val content = NotificationPayloadSynthesis.synthesizeContentText(payload)
            if (content.isBlank()) return

            val hash = NotificationPayloadSynthesis.contentHash(content)
            val capture = CapturedSourceSanitizer.sanitize(
                CapturedSource(
                    sourceType = CaptureSourceType.NOTIFICATION,
                    sourceRef = NotificationParser.sourceRefOf(payload.key, payload.postTime, hash),
                    // P3：sourceKey 纳入内容哈希短尾——同 key 同内容幂等去重，
                    // 同 key 内容变化生成新键入库，不被 sink 的唯一索引永久丢弃。
                    sourceKey = NotificationParser.sourceKeyOf(payload.packageName, payload.key, hash),
                    capturedAt = payload.postTime,
                    contentType = "text/plain",
                    contentText = content,
                    originPackage = payload.packageName,
                    title = payload.title,
                    metadata = buildMap {
                        put("notificationKey", payload.key)
                        payload.category?.takeIf { it.isNotBlank() }?.let { put("category", it) }
                        put("clearable", payload.isClearable.toString())
                        payload.messages.takeIf { it.isNotEmpty() }?.let { put("messageStyle", it.size.toString()) }
                    },
                )
            )

            // 同 key 同内容去重（进程内 LRU）；跨进程主去重由 sink 负责。
            val dedupKey = "${capture.sourceKey}:$hash"
            if (!CaptureDeduplicator.remember(dedupKey)) return
            CaptureRuntime.submitAsync(capture)
        } catch (_: Throwable) {
            // 系统回调内任何异常都不得外抛。
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // 通知删除 ≠ 删除源数据：采集层 no-op，保留/删除策略由 sink 与记忆层处理。
    }
}
