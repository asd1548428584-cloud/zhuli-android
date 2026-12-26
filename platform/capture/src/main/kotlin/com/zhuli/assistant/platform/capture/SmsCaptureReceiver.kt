package com.zhuli.assistant.platform.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * 短信采集入口（V1.4 §11.5：短信范围沿用旧项目已确认设计）。
 *
 * - 只监听 SMS_RECEIVED（不监听 SMS_DELIVER，避免与默认短信应用重复）；
 * - 只本地存储，不调用 AI；权限不足/来源未启用时安全 no-op；
 * - 收到即保存，重复由 sink 去重；sourceKey = sender+timestamp+内容哈希短尾
 *   （[CaptureKeyFactory.smsSourceKey]），同正文幂等、同毫秒不同正文互不吞；
 */
class SmsCaptureReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        try {
            if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
            if (!CaptureRuntime.isSourceEnabled(CaptureSourceType.SMS)) return

            val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            if (parts.isEmpty()) return

            val sender = parts.first().originatingAddress ?: return
            val body = StringBuilder()
            var timestamp = 0L
            for (part in parts) {
                if (timestamp == 0L) timestamp = part.timestampMillis
                body.append(part.messageBody)
            }
            val text = body.toString()
            if (text.isBlank()) return

            val sanitized = CapturedSourceSanitizer.sanitizeText(text)
            val capture = CapturedSource(
                sourceType = CaptureSourceType.SMS,
                sourceRef = "sms:$sender:$timestamp",
                // P3：sender+timestamp 基础上追加内容哈希短尾——同发送人同毫秒的不同短信
                // 不再被 sink 的 sourceKey 唯一索引吞掉；同正文仍幂等去重。
                sourceKey = CaptureKeyFactory.smsSourceKey(sender, timestamp, sanitized),
                capturedAt = timestamp,
                contentType = "text/plain",
                contentText = sanitized,
                originPackage = sender,
                title = sender,
                metadata = buildMap { put("smsParts", parts.size.toString()) },
            )
            val dedupKey = "${capture.sourceKey}:${NotificationPayloadSynthesis.contentHash(sanitized)}"
            if (!CaptureDeduplicator.remember(dedupKey)) return
            CaptureRuntime.submitAsync(capture)
        } catch (_: Throwable) {
            // 系统广播回调内不得外抛。
        }
    }
}
