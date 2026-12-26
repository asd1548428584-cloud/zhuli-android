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
 * - 全链路统一稳定字符串 ID：新提醒为 rem-<uuid>，历史提醒为数字字符串；
 *   Intent data 为 zhuli://reminder/<id>，extra 为字符串 ID（读取时兼容旧 Long extra）；
 * - PendingIntent requestCode 由 [requestCodeFor] 从字符串 ID 稳定派生：
 *   同一 ID 固定不变，不同 ID 的 PendingIntent 由 data URI 区分。
 *   不再使用 Long.toInt() 作为唯一键（会截断大 Long，且无法承载 UUID 型 ID）；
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

    fun schedule(reminderId: String, triggerAtMillis: Long, title: String): ScheduleResult {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return ScheduleResult.DENIED_EXACT
        val intent = Intent(ACTION_REMINDER)
            .setData(Uri.parse(reminderUri(reminderId)))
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

    fun cancel(reminderId: String) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(ACTION_REMINDER).setData(Uri.parse(reminderUri(reminderId)))
        try {
            alarmManager.cancel(pendingIntent(reminderId, intent))
        } catch (_: Throwable) {
            // 取消失败不影响宿主。
        }
    }

    private fun pendingIntent(reminderId: String, intent: Intent): PendingIntent {
        val requestCode = requestCodeFor(reminderId)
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

        private const val REMINDER_URI_PREFIX = "zhuli://reminder/"
        private const val REJECT_EARLY_MILLIS = 60_000L

        /**
         * 提醒 Intent data URI（zhuli://reminder/<id>）。
         *
         * 纯函数：同一 ID 必须得到同一 URI，不同 ID 必须得到不同 URI；
         * 调用方（工具 / 重排）保证 ID 非空且不含 `/`、`#` 等 URI 分隔字符
         * （rem-<uuid> 与历史数字 ID 均满足）。
         */
        fun reminderUri(reminderId: String): String =
            REMINDER_URI_PREFIX + requireValidId(reminderId)

        /**
         * 由稳定字符串 ID 派生 PendingIntent requestCode 与通知 ID。
         *
         * 纯函数：FNV-1a 32 位哈希取正——跨进程、跨重启确定（同一 ID 固定），
         * 不依赖进程内计数器；不同 ID 的 PendingIntent 再由 data URI 进一步区分。
         */
        fun requestCodeFor(reminderId: String): Int = stableHash32(requireValidId(reminderId))

        private fun requireValidId(id: String): String =
            id.takeIf { it.isNotBlank() && !id.any { c -> c == '/' || c == '#' || c == '?' } }
                ?: throw IllegalArgumentException("reminderId must be a non-blank URI-safe string")

        private fun stableHash32(value: String): Int {
            var hash = 0x811C9DC5.toInt()
            for (byte in value.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (byte.toInt() and 0xFF)
                hash = hash * 0x01000193
            }
            return hash and 0x7FFFFFFF
        }
    }
}