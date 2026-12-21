package com.zhuli.assistant.platform.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机广播接收器：通知宿主重排提醒/待分析队列（V1.4 §6：重启后恢复）。
 *
 * 实际重排逻辑由 app 通过 [CaptureRuntime.onBoot] 注册（capture 层不重排业务数据）。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            CaptureRuntime.onBoot?.invoke()
        } catch (_: Throwable) {
            // 重排回调失败不得影响系统广播。
        }
    }
}
