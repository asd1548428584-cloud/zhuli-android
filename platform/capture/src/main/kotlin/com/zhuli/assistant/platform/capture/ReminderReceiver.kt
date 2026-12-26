package com.zhuli.assistant.platform.capture

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * 提醒到达接收器（exported=false，仅应用内部触发）。
 *
 * - 创建高优先级通知渠道 zhuli_reminders（API 26+）；
 * - POST_NOTIFICATIONS 未授权时安全捕获 SecurityException（Android 13+）；
 * - 点击打开宿主 App：用 packageManager.getLaunchIntentForPackage，不引用 app 类；
 * - 不访问网络；
 * - B4：展示结果通过 [CaptureRuntime.onReminderDelivered]（String ID）回调给 app 回写 FIRED。
 *
 * ID 兼容（R-05）：新调度写入字符串 extra；升级前注册的旧闹钟把 Long 存在同一 extra 键下，
 * [readReminderId] 按“字符串 → 旧 Long → data URI”顺序读取，保证历史提醒仍能回写正确 ID。
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        try {
            val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE)
                ?.take(MAX_TITLE_LEN)
                .orEmpty()
                .ifEmpty { "提醒" }
            val reminderId = readReminderId(intent)
            if (reminderId.isEmpty()) return
            val shown = show(context, title, reminderId)
            CaptureRuntime.onReminderDelivered?.invoke(reminderId, shown)
        } catch (_: Throwable) {
            // 通知失败不得影响广播接收器之外的进程。
        }
    }

    /**
     * 读出稳定字符串 ID：
     * 1. 新调度写入的字符串 extra；
     * 2. 旧版本写入的 Long extra（同键，Bundle 类型不匹配时安全返回默认值）；
     * 3. Intent data 的最后一段（zhuli://reminder/<id>）。
     */
    private fun readReminderId(intent: Intent): String {
        intent.getStringExtra(ReminderScheduler.EXTRA_REMINDER_ID)
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        // 升级前注册的闹钟：Long 存于同一 extra 键；类型不匹配时 getLongExtra 返回默认值。
        val legacyLong = intent.getLongExtra(ReminderScheduler.EXTRA_REMINDER_ID, LEGACY_LONG_MISSING)
        if (legacyLong >= 0L) return legacyLong.toString()
        return intent.data?.lastPathSegment?.takeIf { it.isNotBlank() }.orEmpty()
    }

    /** 展示通知；返回是否成功展示（决定是否回写 FIRED）。通知 ID 与 requestCode 同规则派生。 */
    private fun show(context: Context, title: String, reminderId: String): Boolean {
        val channelId = CHANNEL_ID
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "zhuli 提醒",
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }

        val notificationId = ReminderScheduler.requestCodeFor(reminderId)
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText("该提醒您的事项")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (launchIntent != null) {
            builder.setContentIntent(
                PendingIntent.getActivity(
                    context,
                    notificationId,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }

        return try {
            manager.notify(notificationId, builder.build())
            true
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS 未授权：安全降级，不崩溃，视为未展示。
            false
        }
    }

    companion object {
        const val CHANNEL_ID = "zhuli_reminders"
        const val MAX_TITLE_LEN = 40

        /** 旧 Long extra 缺失哨兵（真实提醒 ID 均为非负 epoch 系数值）。 */
        private const val LEGACY_LONG_MISSING = -1L
    }
}