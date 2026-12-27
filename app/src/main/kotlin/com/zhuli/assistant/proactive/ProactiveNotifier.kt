package com.zhuli.assistant.proactive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.zhuli.assistant.core.data.repository.ReminderRecord
import com.zhuli.assistant.platform.capture.ReminderScheduler
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 可替换的通知出口：生产实现走 Android 通知，测试可注入假实现验证扫描逻辑。 */
interface ProactiveNotificationSink {
    suspend fun show(reminder: ReminderRecord): Boolean

    /** P6-C1：非提醒类主动建议（待确认候选、即将到期审批）。默认不展示，由生产实现覆盖。 */
    suspend fun showSuggestion(signal: ProactiveSuggestionSignal): Boolean = false
}

/**
 * P6：主动补发通知。
 *
 * - 独立渠道 `zhuli_proactive`，与普通提醒渠道分开，用户可单独关闭；
 * - 通知带「稍后 15 分钟」「稍后 60 分钟」「忽略」三个反馈动作（显式广播到应用内 Receiver）；
 * - 成功展示后取消该提醒仍在注册的旧闹钟，避免同一提醒再次弹出造成重复打扰；
 * - POST_NOTIFICATIONS 未授权时安全返回 false，不崩溃、不误记为已送达。
 *
 * 通知由本应用包名发出，通知监听器会通过 SelfReminderFeedbackPolicy 抑制自我采集。
 */
class AndroidProactiveNotifier(
    private val context: Context,
) : ProactiveNotificationSink {
    override suspend fun show(reminder: ReminderRecord): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(manager)
        val notificationId = notificationIdFor(reminder.id)
        val launchIntent = (context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent().setClassName(context.packageName, "com.zhuli.assistant.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        val title = reminder.title.trim().take(MAX_TITLE_LEN).ifEmpty { "提醒" }
        val triggerText = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            .format(Date(reminder.triggerAt))
        val bodyText = buildString {
            append("原定 $triggerText 触发")
            reminder.body?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" · ").append(it.take(MAX_BODY_LEN)) }
            // P6-C2：固定文案说明触发依据，让用户知道为什么收到这条通知；不拼接任何模型/外部文本。
            append("\n依据：该提醒已到时间，但系统闹钟未送达，已自动补发。可在“设置‑主动服务”调整频率或关闭。")
        }

        val contentIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        fun actionIntent(action: String, tag: String, snoozeMinutes: Int? = null): PendingIntent {
            val intent = Intent(context, ProactiveActionReceiver::class.java)
                .setAction(action)
                .setData(
                    Uri.Builder()
                        .scheme("zhuli")
                        .authority("proactive")
                        .appendPath(reminder.id)
                        .appendPath(tag)
                        .build(),
                )
                .putExtra(ProactiveActionReceiver.EXTRA_REMINDER_ID, reminder.id)
            if (snoozeMinutes != null) {
                intent.putExtra(ProactiveActionReceiver.EXTRA_SNOOZE_MINUTES, snoozeMinutes)
            }
            return PendingIntent.getBroadcast(
                context,
                ReminderScheduler.requestCodeFor("proactive-${reminder.id}-$tag"),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(
                NotificationCompat.Action.Builder(
                    0,
                    "稍后 ${ProactiveNotificationFeedback.SNOOZE_MINUTES} 分钟",
                    actionIntent(ProactiveActionReceiver.ACTION_SNOOZE, "snooze"),
                ).build(),
            )
            .addAction(
                NotificationCompat.Action.Builder(
                    0,
                    "稍后 ${ProactiveNotificationFeedback.SNOOZE_LONG_MINUTES} 分钟",
                    actionIntent(
                        ProactiveActionReceiver.ACTION_SNOOZE,
                        "snooze-long",
                        ProactiveNotificationFeedback.SNOOZE_LONG_MINUTES,
                    ),
                ).build(),
            )
            .addAction(
                NotificationCompat.Action.Builder(
                    0,
                    "忽略",
                    actionIntent(ProactiveActionReceiver.ACTION_DISMISS, "dismiss"),
                ).build(),
            )
            // P6-2：用户主动确认已处理完 → 记 FIRED（完成），不再补发。
            .addAction(
                NotificationCompat.Action.Builder(
                    0,
                    "已完成",
                    actionIntent(ProactiveActionReceiver.ACTION_COMPLETE, "complete"),
                ).build(),
            )

        return try {
            manager.notify(notificationId, builder.build())
            // 已用主动通知接管该提醒；取消旧闹钟，防止同一提醒随后再弹一次。
            runCatching { ReminderScheduler(context).cancel(reminder.id) }
            true
        } catch (_: SecurityException) {
            // Android 13+ POST_NOTIFICATIONS 未授权：不崩溃，也不记为已送达。
            false
        } catch (_: Exception) {
            false
        }
    }

    /** P6-C1：展示非提醒类主动建议（同渠道，只含固定文案；无审批/执行动作，仅可点开应用查看）。 */
    override suspend fun showSuggestion(signal: ProactiveSuggestionSignal): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(manager)
        val notificationId = suggestionNotificationIdFor(signal.dedupeKey)
        val launchIntent = (context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent().setClassName(context.packageName, "com.zhuli.assistant.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val contentIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = signal.body.take(MAX_SUGGESTION_BODY_LEN)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(signal.title.take(MAX_TITLE_LEN))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        return try {
            manager.notify(notificationId, builder.build())
            true
        } catch (_: SecurityException) {
            // Android 13+ POST_NOTIFICATIONS 未授权：不崩溃，也不记为已送达。
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun ensureChannel(manager: NotificationManager) {
        // minSdk 28 已高于 NotificationChannel 的 API 26 门槛，无需再按版本分支。
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "zhuli 主动提醒",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "已到点但未送达提醒的补发通知；可在此单独关闭，不影响普通提醒。"
                },
            )
        }
    }

    companion object {
        const val CHANNEL_ID: String = "zhuli_proactive"
        const val MAX_TITLE_LEN: Int = 40
        const val MAX_BODY_LEN: Int = 80

        fun notificationIdFor(reminderId: String): Int =
            ReminderScheduler.requestCodeFor("proactive-$reminderId")

        /** 建议通知正文最大字符数（比提醒正文略长，仍为固定模板文案）。 */
        const val MAX_SUGGESTION_BODY_LEN: Int = 140

        /** P6-C1：建议通知 id 由去重键稳定派生（同一信号重复展示只更新同一条通知）。 */
        fun suggestionNotificationIdFor(dedupeKey: String): Int =
            ReminderScheduler.requestCodeFor("proactive-signal-$dedupeKey")
    }
}
