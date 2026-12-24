package com.zhuli.assistant.source

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.zhuli.assistant.core.data.repository.SourceTypes
import com.zhuli.assistant.platform.capture.AppUsageReader
import com.zhuli.assistant.platform.capture.NotificationListenerState

/**
 * 来源授权状态判定（依赖 Android Context；纯映射在 [SourceAccessPolicy]）。
 *
 * 边界：
 * - NOTIFICATION：POST_NOTIFICATIONS 是 Android 13+ 运行时权限；即使授予，还需用户在系统
 *   设置开启「通知使用权」（NotificationListenerState.isEnabled），两者都满足才算 READY。
 * - APP_USAGE：PACKAGE_USAGE_STATS 是 AppOps 特殊权限（checkSelfPermission 常为 DENIED），
 *   用 AppUsageReader.isUsageStatsGranted() 判定，只能跳系统设置页开启。
 * - SCHEDULE_EXACT_ALARM：提醒功能可选降级，不作为开启来源的阻塞项（单独提示）。
 */
object SourceAccessManager {

    /** 该来源需要的普通运行时权限（Android 13 以下不含 POST_NOTIFICATIONS）。 */
    fun runtimePermissions(context: Context, sourceType: String): List<String> {
        val names = SourceAccessPolicy.runtimePermissionNames(sourceType)
        if (sourceType == SourceTypes.NOTIFICATION && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return emptyList()
        }
        return names
    }

    /** 运行时权限是否全部已授予（不含特殊权限判定）。 */
    fun isRuntimeGranted(context: Context, sourceType: String): Boolean {
        val names = runtimePermissions(context, sourceType)
        if (names.isEmpty()) return true
        return names.all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    /** 通知使用权是否已在系统设置启用。 */
    fun isNotificationListenerEnabled(context: Context): Boolean = runCatching {
        NotificationListenerState.isEnabled(context)
    }.getOrDefault(false)

    /** PACKAGE_USAGE_STATS（AppOps）是否已授权。 */
    fun isUsageStatsGranted(context: Context): Boolean = runCatching {
        AppUsageReader(context).isUsageStatsGranted()
    }.getOrDefault(false)

    /**
     * 来源完整状态：READY / NEEDS_RUNTIME_PERMISSION / NEEDS_SPECIAL_SETTINGS / UNAVAILABLE。
     * FILE/SHARE 无需权限直接 READY；HEALTH 恒为 UNAVAILABLE（stub）。
     */
    fun status(context: Context, sourceType: String): SourceAccessPolicy.SourceAccessInfo {
        if (SourceAccessPolicy.isUnavailable(sourceType)) {
            return SourceAccessPolicy.SourceAccessInfo(
                sourceType = sourceType,
                state = SourceAccessPolicy.SourceAccessState.UNAVAILABLE,
                statusText = "暂不可用",
            )
        }
        if (SourceAccessPolicy.needsNoPermission(sourceType)) {
            return SourceAccessPolicy.SourceAccessInfo(
                sourceType = sourceType,
                state = SourceAccessPolicy.SourceAccessState.READY,
                statusText = "可开启",
            )
        }
        return when (sourceType) {
            SourceTypes.NOTIFICATION -> {
                if (!isRuntimeGranted(context, sourceType)) {
                    info(
                        sourceType,
                        SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION,
                        "需要运行时权限",
                        missingRuntimePermissions = runtimePermissions(context, sourceType),
                    )
                } else if (!isNotificationListenerEnabled(context)) {
                    info(sourceType, SourceAccessPolicy.SourceAccessState.NEEDS_SPECIAL_SETTINGS, "需要在系统设置开启通知使用权")
                } else {
                    info(sourceType, SourceAccessPolicy.SourceAccessState.READY, "可开启")
                }
            }

            SourceTypes.APP_USAGE -> {
                if (isUsageStatsGranted(context)) {
                    info(sourceType, SourceAccessPolicy.SourceAccessState.READY, "可开启")
                } else {
                    info(sourceType, SourceAccessPolicy.SourceAccessState.NEEDS_SPECIAL_SETTINGS, "需要在系统设置开启使用情况访问")
                }
            }

            else -> {
                if (isRuntimeGranted(context, sourceType)) {
                    info(sourceType, SourceAccessPolicy.SourceAccessState.READY, "可开启")
                } else {
                    val missing = runtimePermissions(context, sourceType)
                    info(
                        sourceType,
                        SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION,
                        "需要运行时权限",
                        missingRuntimePermissions = missing,
                        actionLabel = "申请权限",
                    )
                }
            }
        }
    }

    /** 权限中心批量刷新：HUB_ORDER 全部来源的状态。 */
    fun hubInfos(context: Context): List<SourceAccessPolicy.SourceAccessInfo> =
        SourceAccessPolicy.HUB_ORDER.map { status(context, it) }

    /** 特殊设置页 Intent（通知使用权 / 使用情况访问）。无法直接 request，只能跳转。 */
    fun specialSettingsIntent(context: Context, sourceType: String): Intent? {
        val intent = when (sourceType) {
            SourceTypes.NOTIFICATION -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            SourceTypes.APP_USAGE -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            else -> null
        } ?: return null
        // 部分系统 ROM 需要显式标志；从应用内启动系统设置页。
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }

    /**
     * 精确闹钟申请页（提醒可选能力；单独提示，不阻塞来源开启）。
     * 未声明 SCHEDULE_EXACT_ALARM 或系统不允许时返回 null。
     */
    fun exactAlarmIntent(context: Context): Intent? = runCatching {
        val canRequest = android.content.Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
        canRequest.data = Uri.parse("package:${context.packageName}")
        canRequest.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        canRequest
    }.getOrNull()

    private fun info(
        sourceType: String,
        state: SourceAccessPolicy.SourceAccessState,
        statusText: String,
        missingRuntimePermissions: List<String> = emptyList(),
        actionLabel: String? = null,
    ) = SourceAccessPolicy.SourceAccessInfo(
        sourceType = sourceType,
        state = state,
        missingRuntimePermissions = missingRuntimePermissions,
        statusText = statusText,
        actionLabel = actionLabel,
    )
}
