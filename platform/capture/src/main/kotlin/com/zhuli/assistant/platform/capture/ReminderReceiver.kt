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
 * - B4：展示结果通过 [CaptureRuntime.onReminderDelivered] 回调给 app 回写 FIRED。
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        try {
            val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE)
                ?.take(MAX_TITLE_LEN)
                .orEmpty()
                .ifEmpty { "提醒" }
            val reminderId = intent.getLongExtra(ReminderScheduler.EXTRA_REMINDER_ID, System.currentTimeMillis())
            val shown = show(context, title, reminderId)
            CaptureRuntime.onReminderDelivered?.invoke(reminderId, shown)
        } catch (_: Throwable) {
            // 通知失败不得影响广播接收器之外的进程。
        }
    }

    /** 展示通知；返回是否成功展示（决定是否回写 FIRED）。 */
    private fun show(context: Context, title: String, reminderId: Long): Boolean {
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
                    reminderId.toInt(),
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }

        return try {
            manager.notify(reminderId.toInt(), builder.build())
            true
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS 未授权：安全降级，不崩溃，视为未展示。
            false
        }
    }

    companion object {
        const val CHANNEL_ID = "zhuli_reminders"
        const val MAX_TITLE_LEN = 40
    }
}
