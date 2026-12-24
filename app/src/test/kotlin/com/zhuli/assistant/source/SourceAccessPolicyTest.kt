package com.zhuli.assistant.source

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.SourceTypes
import org.junit.Test

/**
 * SourceAccessPolicy 纯逻辑单测（JVM，不实例化 Android Context/Compose）。
 */
class SourceAccessPolicyTest {

    @Test
    fun hubOrderCoversPermissionCenterSourcesWithoutFile() {
        assertThat(SourceAccessPolicy.HUB_ORDER).containsExactly(
            SourceTypes.NOTIFICATION,
            SourceTypes.SMS,
            SourceTypes.SHARE,
            SourceTypes.CALENDAR,
            SourceTypes.CONTACTS,
            SourceTypes.CALL_LOG,
            SourceTypes.APP_USAGE,
            SourceTypes.LOCATION,
            SourceTypes.HEALTH,
        ).inOrder()
        assertThat(SourceAccessPolicy.HUB_ORDER).doesNotContain(SourceTypes.FILE)
    }

    @Test
    fun smsRequiresReceiveAndReadSms() {
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.SMS))
            .containsExactly("android.permission.RECEIVE_SMS", "android.permission.READ_SMS")
    }

    @Test
    fun calendarRequiresReadCalendar() {
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.CALENDAR))
            .containsExactly("android.permission.READ_CALENDAR")
    }

    @Test
    fun locationRequiresFineAndCoarse() {
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.LOCATION))
            .containsExactly(
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_COARSE_LOCATION",
            )
    }

    @Test
    fun notificationRequiresPostNotificationsOnly() {
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.NOTIFICATION))
            .containsExactly("android.permission.POST_NOTIFICATIONS")
    }

    @Test
    fun shareAndFileNeedNoPermission() {
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.SHARE)).isEmpty()
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.FILE)).isEmpty()
        assertThat(SourceAccessPolicy.needsNoPermission(SourceTypes.SHARE)).isTrue()
        assertThat(SourceAccessPolicy.needsNoPermission(SourceTypes.FILE)).isTrue()
    }

    @Test
    fun appUsageHasNoRuntimePermissionButSpecialSettings() {
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.APP_USAGE)).isEmpty()
        assertThat(SourceAccessPolicy.specialSettingsKey(SourceTypes.APP_USAGE)).isEqualTo("usage_access")
        assertThat(SourceAccessPolicy.isSpecialOnly(SourceTypes.APP_USAGE)).isTrue()
        assertThat(SourceAccessPolicy.canRequestRuntimePermissions(SourceTypes.APP_USAGE)).isFalse()
    }

    @Test
    fun notificationSpecialSettingsKeyAndRequestRules() {
        assertThat(SourceAccessPolicy.specialSettingsKey(SourceTypes.NOTIFICATION)).isEqualTo("notification_listener")
        // 通知的运行时权限可申请，但特殊设置键存在 → 不算“只差特殊设置”之外的一键可开。
        assertThat(SourceAccessPolicy.canRequestRuntimePermissions(SourceTypes.NOTIFICATION)).isTrue()
        assertThat(SourceAccessPolicy.specialSettingsKey(SourceTypes.SMS)).isNull()
        assertThat(SourceAccessPolicy.specialSettingsKey(SourceTypes.CALENDAR)).isNull()
        assertThat(SourceAccessPolicy.isSpecialOnly(SourceTypes.SMS)).isFalse()
    }

    @Test
    fun batchSyncableSourcesAreExactlyTheManualOnes() {
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.CALENDAR)).isTrue()
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.CONTACTS)).isTrue()
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.CALL_LOG)).isTrue()
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.APP_USAGE)).isTrue()
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.LOCATION)).isTrue()
        // 自动入口类不批量同步。
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.NOTIFICATION)).isFalse()
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.SMS)).isFalse()
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.SHARE)).isFalse()
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.HEALTH)).isFalse()
        assertThat(SourceAccessPolicy.isBatchSyncable(SourceTypes.FILE)).isFalse()
    }

    @Test
    fun healthIsUnavailable() {
        assertThat(SourceAccessPolicy.isUnavailable(SourceTypes.HEALTH)).isTrue()
        assertThat(SourceAccessPolicy.isUnavailable(SourceTypes.SMS)).isFalse()
    }

    @Test
    fun oneClickPermissionsDeduplicateAndFollowHubOrder() {
        val infos = listOf(
            SourceAccessPolicy.SourceAccessInfo(
                sourceType = SourceTypes.CALL_LOG,
                state = SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION,
                missingRuntimePermissions = listOf("android.permission.READ_CALL_LOG"),
                statusText = "x",
            ),
            SourceAccessPolicy.SourceAccessInfo(
                sourceType = SourceTypes.SMS,
                state = SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION,
                missingRuntimePermissions = listOf("android.permission.RECEIVE_SMS", "android.permission.READ_SMS"),
                statusText = "x",
            ),
            SourceAccessPolicy.SourceAccessInfo(
                sourceType = SourceTypes.CONTACTS,
                state = SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION,
                missingRuntimePermissions = listOf("android.permission.READ_CONTACTS"),
                statusText = "x",
            ),
            SourceAccessPolicy.SourceAccessInfo(
                sourceType = SourceTypes.LOCATION,
                state = SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION,
                missingRuntimePermissions = listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"),
                statusText = "x",
            ),
        )
        val merged = SourceAccessPolicy.oneClickRuntimePermissions(infos)
        // SMS 在 HUB_ORDER 中先于 CALL_LOG/LOCATION → 顺序稳定；无重复。
        assertThat(merged).containsExactly(
            "android.permission.RECEIVE_SMS",
            "android.permission.READ_SMS",
            "android.permission.READ_CONTACTS",
            "android.permission.READ_CALL_LOG",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
        ).inOrder()
        assertThat(merged).hasSize(6)
    }

    @Test
    fun oneClickIgnoresReadyAndSpecialOnlySources() {
        val infos = listOf(
            SourceAccessPolicy.SourceAccessInfo(
                sourceType = SourceTypes.SHARE,
                state = SourceAccessPolicy.SourceAccessState.READY,
                statusText = "x",
            ),
            SourceAccessPolicy.SourceAccessInfo(
                sourceType = SourceTypes.APP_USAGE,
                state = SourceAccessPolicy.SourceAccessState.NEEDS_SPECIAL_SETTINGS,
                statusText = "x",
            ),
        )
        assertThat(SourceAccessPolicy.oneClickRuntimePermissions(infos)).isEmpty()
    }

    @Test
    fun canBeEnabledAfterGrantOnlyForFullyGrantedRuntimeSources() {
        val smsGranted = setOf("android.permission.RECEIVE_SMS", "android.permission.READ_SMS")
        assertThat(
            SourceAccessPolicy.canBeEnabledAfterGrant(
                SourceTypes.SMS,
                smsGranted,
                SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION,
            ),
        ).isTrue()
        assertThat(
            SourceAccessPolicy.canBeEnabledAfterGrant(
                SourceTypes.SMS,
                setOf("android.permission.RECEIVE_SMS"),
                SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION,
            ),
        ).isFalse()
        // 特殊权限来源绝不一键开启。
        assertThat(
            SourceAccessPolicy.canBeEnabledAfterGrant(
                SourceTypes.NOTIFICATION,
                smsGranted,
                SourceAccessPolicy.SourceAccessState.READY,
            ),
        ).isFalse()
        assertThat(
            SourceAccessPolicy.canBeEnabledAfterGrant(
                SourceTypes.APP_USAGE,
                smsGranted,
                SourceAccessPolicy.SourceAccessState.READY,
            ),
        ).isFalse()
        // 不可用来源。
        assertThat(
            SourceAccessPolicy.canBeEnabledAfterGrant(
                SourceTypes.HEALTH,
                smsGranted,
                SourceAccessPolicy.SourceAccessState.UNAVAILABLE,
            ),
        ).isFalse()
        // 无需权限来源（分享）可直接开启。
        assertThat(
            SourceAccessPolicy.canBeEnabledAfterGrant(
                SourceTypes.SHARE,
                emptySet(),
                SourceAccessPolicy.SourceAccessState.READY,
            ),
        ).isTrue()
    }

    @Test
    fun outcomeMessagesAreFixedChineseText() {
        assertThat(SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.SOURCE_DISABLED))
            .isEqualTo("来源未开启，请先打开开关")
        assertThat(SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.PERMISSION_REQUIRED))
            .isEqualTo("缺少 Android 权限，无法采集")
        assertThat(SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.NOT_BATCH_SYNCABLE))
            .isEqualTo("该来源由系统事件自动采集，无需手动同步")
        assertThat(SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.NOT_AVAILABLE))
            .isEqualTo("该来源暂不可用")
        assertThat(SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.SYNC_FAILED))
            .isEqualTo("同步失败，请查看诊断日志")
        assertThat(SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.SYNC_OK, created = 12))
            .isEqualTo("同步完成：入库 12 条")
        assertThat(SourceAccessPolicy.outcomeMessage(SourceAccessPolicy.SyncCodes.SYNC_EMPTY))
            .isEqualTo("同步完成：没有新数据")
    }

    @Test
    fun filterAndSortAppsByLabelThenPackage() {
        val apps = listOf(
            InstalledAppInfo("com.example.b", "Beta"),
            InstalledAppInfo("com.example.a", "Alpha"),
            InstalledAppInfo("com.tencent.mm", "微信"),
            InstalledAppInfo("com.example.c", "Gamma"),
        )
        val sorted = SourceAccessPolicy.filterAndSortApps(apps, "")
        assertThat(sorted.map { it.label }).containsExactly("Alpha", "Beta", "Gamma", "微信").inOrder()
    }

    @Test
    fun filterAndSortAppsByQueryMatchesLabelOrPackage() {
        val apps = listOf(
            InstalledAppInfo("com.tencent.mm", "微信"),
            InstalledAppInfo("com.tencent.mobileqq", "QQ"),
            InstalledAppInfo("org.telegram.messenger", "Telegram"),
        )
        assertThat(SourceAccessPolicy.filterAndSortApps(apps, "tencent").map { it.packageName })
            .containsExactly("com.tencent.mobileqq", "com.tencent.mm").inOrder()
        assertThat(SourceAccessPolicy.filterAndSortApps(apps, "telegram").map { it.label })
            .containsExactly("Telegram")
        assertThat(SourceAccessPolicy.filterAndSortApps(apps, "  ").map { it.packageName }).hasSize(3)
        assertThat(SourceAccessPolicy.filterAndSortApps(apps, "不存在")).isEmpty()
    }

    @Test
    fun defaultNotificationAllowedUsesConservativeLists() {
        val defaults = setOf("com.tencent.mm", "com.tencent.mobileqq", "com.android.mms")
        val system = setOf("android", "com.android.systemui")
        assertThat(SourceAccessPolicy.defaultNotificationAllowed("com.tencent.mm", defaults, system)).isTrue()
        assertThat(SourceAccessPolicy.defaultNotificationAllowed("com.tencent.mobileqq", defaults, system)).isTrue()
        assertThat(SourceAccessPolicy.defaultNotificationAllowed("com.whatsapp", defaults, system)).isFalse()
        assertThat(SourceAccessPolicy.defaultNotificationAllowed("com.android.systemui", defaults, system)).isFalse()
        assertThat(SourceAccessPolicy.defaultNotificationAllowed("com.example.other", defaults, system)).isFalse()
    }

    @Test
    fun syncOutcomeCarriesFixedCodeAndCounts() {
        val outcome = SourceSyncService.SourceSyncOutcome(
            code = SourceAccessPolicy.SyncCodes.SYNC_OK,
            created = 3,
            skipped = 1,
            label = "同步完成：入库 3 条",
        )
        assertThat(outcome.code).isEqualTo(SourceAccessPolicy.SyncCodes.SYNC_OK)
        assertThat(outcome.created).isEqualTo(3)
        assertThat(outcome.skipped).isEqualTo(1)
        assertThat(outcome.label).isEqualTo("同步完成：入库 3 条")
    }

    @Test
    fun callsAndContactsMapToTheirPermissions() {
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.CALL_LOG))
            .containsExactly("android.permission.READ_CALL_LOG")
        assertThat(SourceAccessPolicy.runtimePermissionNames(SourceTypes.CONTACTS))
            .containsExactly("android.permission.READ_CONTACTS")
    }
}
