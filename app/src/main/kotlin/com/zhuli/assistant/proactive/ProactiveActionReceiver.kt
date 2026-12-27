package com.zhuli.assistant.proactive

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.platform.capture.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * P6：主动提醒通知上的反馈动作（仅应用内显式 PendingIntent 触发，exported=false）。
 *
 * - 稍后 15 或 60 分钟：提醒回到 PENDING，更新时间并重新注册闹钟；
 * - 忽略：提醒置为 DISMISSED，取消闹钟并不再进入主动扫描；
 * - 完成（P6-2）：提醒置为 FIRED 并记完成时间，取消闹钟；
 * - 所有反馈都会收起通知、写固定码诊断（只含提醒 ID，不含标题正文）并通知 UI 刷新。
 */
class ProactiveActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        actionScope.launch {
            try {
                handleAction(context.applicationContext, intent)
            } catch (_: Throwable) {
                // 反馈处理失败不得拖垮接收器；提醒和通知状态保持原样。
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleAction(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_SNOOZE && action != ACTION_DISMISS && action != ACTION_COMPLETE) return
        val reminderId = intent.getStringExtra(EXTRA_REMINDER_ID)?.takeIf { it.isNotBlank() } ?: return
        val app = context.applicationContext as? ZhuliApplication ?: return
        val handle = ((app.container.current() ?: app.container.bootstrap()) as? AppContainer.BootOutcome.Ready)?.handle
            ?: return
        val repository = ReminderRepository(handle.database.reminderDao())
        val reminder = repository.get(reminderId) ?: return
        val now = System.currentTimeMillis()

        when (action) {
            ACTION_SNOOZE -> {
                val requestedMinutes = intent.getIntExtra(
                    EXTRA_SNOOZE_MINUTES,
                    ProactiveNotificationFeedback.SNOOZE_MINUTES,
                )
                val minutes = requestedMinutes.takeIf {
                    it in ProactiveNotificationFeedback.ALLOWED_SNOOZE_MINUTES
                } ?: ProactiveNotificationFeedback.SNOOZE_MINUTES
                val snoozed = ProactiveNotificationFeedback.snoozed(reminder, now, minutes)
                repository.save(snoozed)
                ReminderScheduler(context).schedule(snoozed.id, snoozed.triggerAt, snoozed.title)
                handle.diagnostics.record(
                    DiagnosticSeverity.INFO,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.SNOOZED_CODE,
                    mapOf(
                        "reminderId" to reminderId,
                        "minutes" to minutes.toString(),
                    ),
                )
            }

            ACTION_DISMISS -> {
                val dismissed = ProactiveNotificationFeedback.dismissed(reminder, now)
                repository.save(dismissed)
                ReminderScheduler(context).cancel(reminderId)
                handle.diagnostics.record(
                    DiagnosticSeverity.INFO,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.DISMISSED_CODE,
                    mapOf("reminderId" to reminderId),
                )
            }

            ACTION_COMPLETE -> {
                val completed = ProactiveNotificationFeedback.completed(reminder, now)
                repository.save(completed)
                ReminderScheduler(context).cancel(reminderId)
                handle.diagnostics.record(
                    DiagnosticSeverity.INFO,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.COMPLETED_CODE,
                    mapOf("reminderId" to reminderId),
                )
            }
        }

        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(
                AndroidProactiveNotifier.notificationIdFor(reminderId),
            )
        }
        app.container.notifyDataChanged()
    }

    companion object {
        const val ACTION_SNOOZE: String = "com.zhuli.assistant.proactive.ACTION_SNOOZE"
        const val ACTION_DISMISS: String = "com.zhuli.assistant.proactive.ACTION_DISMISS"
        const val ACTION_COMPLETE: String = "com.zhuli.assistant.proactive.ACTION_COMPLETE"
        const val EXTRA_REMINDER_ID: String = "zhuli.extra.proactiveReminderId"
        const val EXTRA_SNOOZE_MINUTES: String = "zhuli.extra.proactiveSnoozeMinutes"

        private val actionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
