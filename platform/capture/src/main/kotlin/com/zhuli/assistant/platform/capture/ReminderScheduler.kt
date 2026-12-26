package com.zhuli.assistant.platform.capture

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * 提醒/闹钟调度（V1.4 §11.2：精确闹钟只用于确实需要精确时间的提醒）。
 *
 * - API 31+ 先 canScheduleExactAlarms()，未授权降级为 setAndAllowWhileIdle 并返回 APPROXIMATE；
 * - PendingIntent requestCode 基于 reminderId，data URI 为 zhuli://reminder/$id；
 * - 不做后台批量调度（那是 WorkManager 的职责）。
 */
enum class ScheduleResult {
    /** 已按精确闹钟注册。 */
    SCHEDULED_EXACT,

    /** 精确闹钟权限未授予，已降级为非精确闹钟。 */
    SCHEDULED_APPROXIMATE,

    /** 精确闹钟被系统拒绝/调用抛 SecurityException。 */
    DENIED_EXACT,

    /** 触发时间过早（早于当前 60 秒以上），拒绝注册。 */
    REJECTED_TOO_EARLY,
}

class ReminderScheduler(private val context: Context) {

    fun schedule(reminderId: Long, triggerAtMillis: Long, title: String): ScheduleResult {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return ScheduleResult.DENIED_EXACT
        val intent = Intent(ACTION_REMINDER)
            .setData(Uri.parse("zhuli://reminder/$reminderId"))
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_REMINDER_ID, reminderId)

        val pendingIntent = pendingIntent(reminderId, intent)
        val now = System.currentTimeMillis()
        if (triggerAtMillis < now - REJECT_EARLY_MILLIS) {
            return ScheduleResult.REJECTED_TOO_EARLY
        }

        return try {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                alarmManager.canScheduleExactAlarms()
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
                ScheduleResult.SCHEDULED_EXACT
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
                ScheduleResult.SCHEDULED_APPROXIMATE
            }
        } catch (_: SecurityException) {
            ScheduleResult.DENIED_EXACT
        }
    }

    fun cancel(reminderId: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(ACTION_REMINDER).setData(Uri.parse("zhuli://reminder/$reminderId"))
        try {
            alarmManager.cancel(pendingIntent(reminderId, intent))
        } catch (_: Throwable) {
            // 取消失败不影响宿主。
        }
    }

    private fun pendingIntent(reminderId: Long, intent: Intent): PendingIntent {
        val requestCode = reminderId.toInt()
        // D3 修复：显式指定接收器组件。仅设置 action 的隐式广播在 Android 8+ 受后台执行限制，
        // 闹钟触发时不会投递到清单声明、exported=false 的 ReminderReceiver（实测 broadcasts rc=0/sz=0），
        // 导致提醒不弹通知、不回写 FIRED。改为显式组件后保证投递。
        intent.setClass(context, ReminderReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        /** 提醒到达广播 action（与清单一致）。 */
        const val ACTION_REMINDER = "com.zhuli.assistant.platform.capture.ACTION_REMINDER"
        const val EXTRA_TITLE = "zhuli.extra.title"
        const val EXTRA_REMINDER_ID = "zhuli.extra.reminderId"

        /** 早于当前 60 秒以上的触发时间视为无效。 */
        private const val REJECT_EARLY_MILLIS = 60_000L
    }
}
