package com.zhuli.assistant.proactive

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.capability.BackgroundCapabilityProvider
import com.zhuli.assistant.capability.ProactiveCapabilityProvider
import com.zhuli.assistant.background.BackgroundRuntime
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.ReminderRecord
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.data.repository.ReminderStatus
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.platform.capture.ReminderScheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P6：真实加密库 + 真实 Android 通知渠道上的主动提醒闭环。
 *
 * 覆盖：已到时提醒扫描 → 用户门控 → 真实通知 → 去重 → 「稍后 15 分钟」→ 再次到期可送达 →
 * 「忽略」→ 不再进入扫描；同时验证送达/稍后/忽略诊断与通知收起。
 * 测试前临时暂停后台队列，避免和 WorkManager 的自动扫描抢跑；结束后恢复设置。
 */
@RunWith(AndroidJUnit4::class)
class ProactiveScanInstrumentedTest {
    @Test
    fun scanNotifySnoozeAndDismissRoundTrip() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ZhuliApplication>()
        val handle = when (val outcome = app.container.current() ?: app.container.bootstrap()) {
            is AppContainer.BootOutcome.Ready -> outcome.handle
            is AppContainer.BootOutcome.Blocked -> {
                fail("bootstrap blocked: ${outcome.code}")
                throw AssertionError("unreachable")
            }
        }
        assertTrue(
            "PROACTIVE_SCAN handler must be registered at app startup",
            BackgroundRuntime.Handlers.get(JobType.PROACTIVE_SCAN) != null,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val manager = app.getSystemService(NotificationManager::class.java)
        val settings = handle.settings
        val previous = mapOf(
            BackgroundCapabilityProvider.ENABLED_ID to settings.read(BackgroundCapabilityProvider.ENABLED_ID),
            ProactiveCapabilityProvider.ENABLED_ID to settings.read(ProactiveCapabilityProvider.ENABLED_ID),
            ProactiveCapabilityProvider.DND_ENABLED_ID to settings.read(ProactiveCapabilityProvider.DND_ENABLED_ID),
            ProactiveCapabilityProvider.MIN_INTERVAL_ID to settings.read(ProactiveCapabilityProvider.MIN_INTERVAL_ID),
            ProactiveCapabilityProvider.DAILY_LIMIT_ID to settings.read(ProactiveCapabilityProvider.DAILY_LIMIT_ID),
            ProactiveCapabilityProvider.EMERGENCY_OVERRIDE_ID to settings.read(ProactiveCapabilityProvider.EMERGENCY_OVERRIDE_ID),
        )

        val reminderId = "rem-proactive-test-${System.nanoTime()}"
        val repository = ReminderRepository(handle.database.reminderDao())
        val notifier = AndroidProactiveNotifier(app)
        val service = ProactiveScanService()
        val scheduler = ReminderScheduler(app)
        try {
            // 暂停后台队列，避免自动扫描在测试断言前先送达。
            settings.write(BackgroundCapabilityProvider.ENABLED_ID, "false")
            settings.write(ProactiveCapabilityProvider.ENABLED_ID, "true")
            settings.write(ProactiveCapabilityProvider.DND_ENABLED_ID, "false")
            settings.write(ProactiveCapabilityProvider.MIN_INTERVAL_ID, "0")
            settings.write(ProactiveCapabilityProvider.DAILY_LIMIT_ID, "0")
            settings.write(ProactiveCapabilityProvider.EMERGENCY_OVERRIDE_ID, "false")
            delay(1_500)

            val now = System.currentTimeMillis()
            // 该测试使用共享的调试库：先取消历史遗留的已到时提醒，保证本轮扫描只针对本测试提醒。
            repository.due(now - ProactiveScanService.OVERDUE_GRACE_MILLIS)
                .forEach { other -> repository.save(other.copy(status = ReminderStatus.CANCELLED, updatedAt = now)) }
            val firstTrigger = now - 5 * 60_000L
            repository.save(
                ReminderRecord(
                    id = reminderId,
                    title = "主动提醒 E2E",
                    body = "测试稍后与忽略反馈",
                    triggerAt = firstTrigger,
                    status = ReminderStatus.PENDING,
                    sourceId = null,
                    createdAt = now,
                    updatedAt = now,
                    firedAt = null,
                    repeatRule = null,
                    externalRef = null,
                ),
            )

            // 1) 首次扫描：送达真实通知并写 PROACTIVE_DELIVERED。
            val first = service.scan(handle, notifier)
            assertTrue("first scan should deliver: $first", first.deliveredCount >= 1)
            val delivered = handle.diagnostics.recentByCode(
                ProactiveScanPolicy.CATEGORY,
                ProactiveScanPolicy.DELIVERED_CODE,
            ).filter { it.attributes["reminderId"] == reminderId }
            assertTrue("delivered diagnostic missing", delivered.isNotEmpty())
            val notificationId = AndroidProactiveNotifier.notificationIdFor(reminderId)
            assertTrue(
                "active proactive notification missing",
                manager.activeNotifications.any { it.id == notificationId && it.packageName == app.packageName },
            )
            suspend fun deliveredCountForThisReminder(): Int =
                handle.diagnostics.recentByCode(
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.DELIVERED_CODE,
                ).count { it.attributes["reminderId"] == reminderId }
            val deliveredAfterFirst = deliveredCountForThisReminder()
            assertTrue(deliveredAfterFirst >= 1)

            // 2) 同一触发时刻再次扫描：去重，不重复发。
            val second = service.scan(handle, notifier)
            // 只断言本次直接扫描的结果，避免把后台并发扫描写入的诊断计数误判为本次重复送达。
            assertEquals(0, second.deliveredCount)
            assertTrue(second.suppressedCount >= 1)

            // 3) 点“稍后 15 分钟”：提醒回到 PENDING 且时间后移，通知收起，写 PROACTIVE_SNOOZED。
            val snoozeSentAt = System.currentTimeMillis()
            app.sendBroadcast(
                Intent(ProactiveActionReceiver.ACTION_SNOOZE)
                    .setPackage(app.packageName)
                    .putExtra(ProactiveActionReceiver.EXTRA_REMINDER_ID, reminderId),
            )
            var snoozed = repository.get(reminderId)
            var waited = 0L
            while (waited < 10_000L && (snoozed?.triggerAt ?: 0L) < snoozeSentAt + 14 * 60_000L) {
                delay(200)
                waited += 200
                snoozed = repository.get(reminderId)
            }
            assertTrue("snooze did not move trigger: $snoozed", (snoozed?.triggerAt ?: 0L) >= snoozeSentAt + 14 * 60_000L)
            assertEquals(ReminderStatus.PENDING, snoozed?.status)
            assertFalse(
                "notification should be canceled after snooze",
                manager.activeNotifications.any { it.id == notificationId && it.packageName == app.packageName },
            )
            assertTrue(
                "snoozed diagnostic missing",
                handle.diagnostics.recentByCode(
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.SNOOZED_CODE,
                ).any { it.attributes["reminderId"] == reminderId },
            )

            // 4) 将其重新改为已到时（模拟 15 分钟后又错过闹钟）：新 triggerAt 不属于已送达去重键。
            val secondTrigger = System.currentTimeMillis() - 5 * 60_000L
            repository.save(snoozed!!.copy(triggerAt = secondTrigger, status = ReminderStatus.PENDING))
            val third = service.scan(handle, notifier)
            assertTrue("rescheduled trigger should be delivered again: $third", third.deliveredCount >= 1)
            assertTrue(deliveredCountForThisReminder() > deliveredAfterFirst)

            // 5) 点“忽略”：提醒变为 DISMISSED，通知收起，写 PROACTIVE_DISMISSED，之后不再进入扫描。
            app.sendBroadcast(
                Intent(ProactiveActionReceiver.ACTION_DISMISS)
                    .setPackage(app.packageName)
                    .putExtra(ProactiveActionReceiver.EXTRA_REMINDER_ID, reminderId),
            )
            var dismissed = repository.get(reminderId)
            waited = 0L
            while (waited < 10_000L && dismissed?.status != ReminderStatus.DISMISSED) {
                delay(200)
                waited += 200
                dismissed = repository.get(reminderId)
            }
            assertEquals(ReminderStatus.DISMISSED, dismissed?.status)
            assertFalse(
                "notification should be canceled after dismiss",
                manager.activeNotifications.any { it.id == notificationId && it.packageName == app.packageName },
            )
            assertTrue(
                "dismissed diagnostic missing",
                handle.diagnostics.recentByCode(
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.DISMISSED_CODE,
                ).any { it.attributes["reminderId"] == reminderId },
            )
            val deliveredBeforeFourth = handle.diagnostics.recentByCode(
                ProactiveScanPolicy.CATEGORY,
                ProactiveScanPolicy.DELIVERED_CODE,
            ).count { it.attributes["reminderId"] == reminderId }
            val fourth = service.scan(handle, notifier)
            assertFalse(
                "dismissed reminder must not enter due scan",
                repository.due(System.currentTimeMillis() - 60_000L).any { it.id == reminderId },
            )
            assertFalse(
                "dismissed reminder must not be scanned again",
                handle.diagnostics.recentByCode(
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.DELIVERED_CODE,
                ).count { it.attributes["reminderId"] == reminderId } > deliveredBeforeFourth,
            )
        } finally {
            runCatching { scheduler.cancel(reminderId) }
            runCatching { manager?.cancel(AndroidProactiveNotifier.notificationIdFor(reminderId)) }
            runCatching { repository.get(reminderId)?.let { repository.save(it.copy(status = ReminderStatus.CANCELLED)) } }
            previous.forEach { (id, value) -> if (value != null) runCatching { settings.write(id, value) } }
        }
    }
}
