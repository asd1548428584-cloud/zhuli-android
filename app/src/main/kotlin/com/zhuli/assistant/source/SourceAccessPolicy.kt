package com.zhuli.assistant.source

import com.zhuli.assistant.core.data.repository.SourceTypes

/**
 * 来源权限/同步的纯逻辑策略（可在普通 JVM 单测运行，不依赖 Android Context/Compose）。
 *
 * Context 相关的判定（checkSelfPermission / AppOps / 通知监听）在 [SourceAccessManager]；
 * 这里只放「来源类型 → 权限字符串 / 特殊设置 / 是否可批量同步 / 固定文案」等无副作用映射。
 */
object SourceAccessPolicy {

    enum class SourceAccessState {
        /** 权限齐备，可以开启采集。 */
        READY,

        /** 缺少普通运行时权限，可通过 RequestMultiplePermissions 申请。 */
        NEEDS_RUNTIME_PERMISSION,

        /** 运行时权限已齐，但需要用户在系统特殊设置页开启（通知使用权 / 使用情况访问）。 */
        NEEDS_SPECIAL_SETTINGS,

        /** 当前版本不支持（Health stub 等）。 */
        UNAVAILABLE,
    }

    /** 一个来源的授权状态快照（纯数据，UI 直接展示）。 */
    data class SourceAccessInfo(
        val sourceType: String,
        val state: SourceAccessState,
        val missingRuntimePermissions: List<String> = emptyList(),
        val statusText: String,
        val actionLabel: String? = null,
    )

    /** 同步结果固定码（UI 映射为中文，不携带正文）。 */
    object SyncCodes {
        const val SOURCE_DISABLED = "SOURCE_DISABLED"
        const val PERMISSION_REQUIRED = "PERMISSION_REQUIRED"
        const val NOT_BATCH_SYNCABLE = "NOT_BATCH_SYNCABLE"
        const val NOT_AVAILABLE = "NOT_AVAILABLE"
        const val SYNC_OK = "SYNC_OK"
        const val SYNC_EMPTY = "SYNC_EMPTY"
        const val SYNC_FAILED = "SYNC_FAILED"
    }

    /**
     * 权限中心展示顺序（FILE 为用户主动选择，不进权限中心；HEALTH 展示为不可用）。
     * 与 [SourceTypes.ALL] 保持一致即可追加 FILE。
     */
    val HUB_ORDER: List<String> = listOf(
        SourceTypes.NOTIFICATION,
        SourceTypes.SMS,
        SourceTypes.SHARE,
        SourceTypes.CALENDAR,
        SourceTypes.CONTACTS,
        SourceTypes.CALL_LOG,
        SourceTypes.APP_USAGE,
        SourceTypes.LOCATION,
        SourceTypes.HEALTH,
    )

    /** 可批量同步的来源（其余来源由系统事件自动采集）。 */
    fun isBatchSyncable(sourceType: String): Boolean = when (sourceType) {
        SourceTypes.CALENDAR, SourceTypes.CONTACTS, SourceTypes.CALL_LOG, SourceTypes.APP_USAGE, SourceTypes.LOCATION -> true
        else -> false
    }

    /** 该来源是否完全不可用（Health stub 等）。 */
    fun isUnavailable(sourceType: String): Boolean = sourceType == SourceTypes.HEALTH

    /** 无需任何 Android 权限（分享由用户主动触发；文件由用户选择）。 */
    fun needsNoPermission(sourceType: String): Boolean =
        sourceType == SourceTypes.SHARE || sourceType == SourceTypes.FILE

    /**
     * 来源需要的普通运行时权限（纯映射；Android 13+ 的 POST_NOTIFICATIONS 由系统决定是否弹窗）。
     * NOTIFICATION/APP_USAGE 不需要普通运行时权限（后者是 AppOps 特殊权限）。
     */
    fun runtimePermissionNames(sourceType: String): List<String> = when (sourceType) {
        SourceTypes.SMS -> listOf("android.permission.RECEIVE_SMS", "android.permission.READ_SMS")
        SourceTypes.CALENDAR -> listOf("android.permission.READ_CALENDAR")
        SourceTypes.CONTACTS -> listOf("android.permission.READ_CONTACTS")
        SourceTypes.CALL_LOG -> listOf("android.permission.READ_CALL_LOG")
        SourceTypes.LOCATION -> listOf(
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
        )
        SourceTypes.NOTIFICATION -> listOf("android.permission.POST_NOTIFICATIONS")
        else -> emptyList()
    }

    /** 特殊设置键（需要跳系统设置页，无法直接 request）。null 表示无。 */
    fun specialSettingsKey(sourceType: String): String? = when (sourceType) {
        SourceTypes.NOTIFICATION -> "notification_listener"
        SourceTypes.APP_USAGE -> "usage_access"
        else -> null
    }

    /** 该来源是否只差特殊设置（运行时权限已齐或本就不需要）。 */
    fun isSpecialOnly(sourceType: String): Boolean =
        specialSettingsKey(sourceType) != null && runtimePermissionNames(sourceType).isEmpty()

    /** 一键申请是否对该来源有效（有运行时权限可申请，且不是特殊权限-only）。 */
    fun canRequestRuntimePermissions(sourceType: String): Boolean =
        runtimePermissionNames(sourceType).isNotEmpty() && !isSpecialOnly(sourceType)

    /** 汇总一批来源的运行时权限（去重，保持稳定顺序）。 */
    fun oneClickRuntimePermissions(infos: List<SourceAccessInfo>): List<String> {
        val ordered = HUB_ORDER.filter { it in infos.map { i -> i.sourceType } }
        val result = LinkedHashSet<String>()
        for (type in ordered) {
            val info = infos.first { it.sourceType == type }
            if (info.state == SourceAccessState.NEEDS_RUNTIME_PERMISSION) {
                result.addAll(info.missingRuntimePermissions)
            }
        }
        return result.toList()
    }

    /**
     * 一键开启判定：运行时权限全部已授予（granted 集合）且来源不是特殊权限-only、不是不可用。
     * 特殊权限-only（通知监听/使用情况）的来源不会被一键开启，必须先跳系统设置。
     */
    fun canBeEnabledAfterGrant(
        sourceType: String,
        granted: Set<String>,
        state: SourceAccessState,
    ): Boolean = when (sourceType) {
        SourceTypes.HEALTH -> false
        SourceTypes.NOTIFICATION, SourceTypes.APP_USAGE -> false // 特殊权限，需用户在系统页开启
        else -> state != SourceAccessState.UNAVAILABLE &&
            runtimePermissionNames(sourceType).all { it in granted }
    }

    /** 同步结果固定码 → 中文短句（created 仅 SYNC_OK/SYNC_EMPTY 使用）。 */
    fun outcomeMessage(code: String, created: Int = 0): String = when (code) {
        SyncCodes.SOURCE_DISABLED -> "来源未开启，请先打开开关"
        SyncCodes.PERMISSION_REQUIRED -> "缺少 Android 权限，无法采集"
        SyncCodes.NOT_BATCH_SYNCABLE -> "该来源由系统事件自动采集，无需手动同步"
        SyncCodes.NOT_AVAILABLE -> "该来源暂不可用"
        SyncCodes.SYNC_OK -> if (created > 0) "同步完成：入库 $created 条" else "同步完成：没有新数据"
        SyncCodes.SYNC_EMPTY -> "同步完成：没有新数据"
        SyncCodes.SYNC_FAILED -> "同步失败，请查看诊断日志"
        else -> "同步结束"
    }

    /** 已安装应用列表：按 label 排序（中文按拼音不可用时用 String 默认序），再按包名；空查询返回全部。 */
    fun filterAndSortApps(apps: List<InstalledAppInfo>, query: String): List<InstalledAppInfo> {
        val q = query.trim()
        val filtered = if (q.isEmpty()) apps else apps.filter {
            it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
        }
        return filtered.sortedWith(compareBy({ it.label }, { it.packageName }))
    }

    /** 通知白名单默认启用判定（复用采集层保守白名单；纯函数包装避免测试依赖 Android）。 */
    fun defaultNotificationAllowed(packageName: String, defaultPackages: Set<String>, systemPackages: Set<String>): Boolean =
        packageName !in systemPackages && packageName in defaultPackages
}
