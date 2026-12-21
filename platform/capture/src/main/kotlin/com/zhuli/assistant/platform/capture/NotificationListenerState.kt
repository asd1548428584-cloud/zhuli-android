package com.zhuli.assistant.platform.capture

import android.content.Context
import androidx.core.app.NotificationManagerCompat

/**
 * 通知监听连接状态（V1.4 §6.2 / §15.2：权限已授予 ≠ 实际连接）。
 *
 * - [isEnabled]：用户在系统设置中启用了本应用的通知使用权（权限层）；
 * - [isConnected]：Listener 进程内实际绑定成功（连接层）；
 * 两者必须分开展示，不能把“权限已授予”当成绿色正常。
 */
object NotificationListenerState {

    private const val PREFS_NAME = "zhuli_capture_listener"
    private const val KEY_CONNECTED = "listener_connected"

    fun setConnected(context: Context, connected: Boolean) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CONNECTED, connected)
                .apply()
        } catch (_: Throwable) {
            // 状态记录失败不影响监听本身。
        }
    }

    fun isConnected(context: Context): Boolean {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_CONNECTED, false)
        } catch (_: Throwable) {
            false
        }
    }

    /** 通知使用权是否已在系统设置中启用（权限层状态）。 */
    fun isEnabled(context: Context): Boolean {
        return try {
            val packageName = context.packageName
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(packageName)
        } catch (_: Throwable) {
            false
        }
    }
}
