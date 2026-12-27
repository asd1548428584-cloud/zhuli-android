package com.zhuli.assistant.proactive

import com.zhuli.assistant.core.brief.ProactiveGateDecision
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.di.AppContainer.Bootstrapped
import java.time.ZoneId

data class ProactiveScanOutcome(
    val dueCount: Int,
    val deliveredCount: Int,
    val suppressedCount: Int,
    val failedCount: Int,
)

/**
 * P6：`PROACTIVE_SCAN` 的业务实现。
 *
 * 只看“超过 60 秒仍未处理”的 PENDING 提醒（避免与正在触发的普通提醒闹钟抢跑），
 * 每轮最多补发 [MAX_PER_SCAN] 条；门控默认 30 分钟间隔，因此通常一轮最多一条。
 * 每一条真实送达、展示失败、整轮汇总都只写固定码与安全元数据诊断，不写标题/正文。
 * 扫描本身不删除、不改写提醒；只有用户点“稍后/忽略”才改变提醒状态。
 */
class ProactiveScanService(
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    suspend fun scan(handle: Bootstrapped, sink: ProactiveNotificationSink): ProactiveScanOutcome {
        val now = clock()
        val config = ProactiveSettings.load(handle.settings)
        val overdue = ReminderRepository(handle.database.reminderDao()).due(now - OVERDUE_GRACE_MILLIS)
        if (overdue.isEmpty() || !config.enabled) {
            return ProactiveScanOutcome(dueCount = overdue.size, deliveredCount = 0, suppressedCount = 0, failedCount = 0)
        }

        // 只读取固定码的送达事件；最近一次 / 当日计数 / 同 triggerAt 去重都由纯策略计算。
        val history = handle.diagnostics
            .recentByCode(ProactiveScanPolicy.CATEGORY, ProactiveScanPolicy.DELIVERED_CODE)
            .toMutableList()
        var delivered = 0
        var failed = 0
        val suppressed = LinkedHashMap<String, Int>()
        for (reminder in overdue.take(MAX_PER_SCAN)) {
            val decision = ProactiveScanPolicy.decide(
                reminderId = reminder.id,
                triggerAtMillis = reminder.triggerAt,
                config = config,
                deliveredEvents = history,
                nowMillis = now,
                zone = zone,
            )
            if (decision != ProactiveGateDecision.ALLOW) {
                suppressed[decision.name] = (suppressed[decision.name] ?: 0) + 1
                continue
            }
            val shown = runCatching { sink.show(reminder) }.getOrDefault(false)
            val attrs = mapOf(
                "reminderId" to reminder.id,
                "triggerDigest" to ProactiveScanPolicy.triggerDigest(reminder.triggerAt),
            )
            if (shown) {
                handle.diagnostics.record(
                    DiagnosticSeverity.INFO,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.DELIVERED_CODE,
                    attrs,
                )
                // 同一轮里刚送达的一条也必须计入冷却/每日计数，不能一口气连发多条。
                history += DiagnosticEvent(
                    occurredAt = now,
                    severity = DiagnosticSeverity.INFO,
                    category = ProactiveScanPolicy.CATEGORY,
                    code = ProactiveScanPolicy.DELIVERED_CODE,
                    attributes = attrs,
                )
                delivered++
            } else {
                failed++
                handle.diagnostics.record(
                    DiagnosticSeverity.WARN,
                    ProactiveScanPolicy.CATEGORY,
                    ProactiveScanPolicy.SHOW_FAILED_CODE,
                    attrs,
                )
            }
        }

        if (delivered > 0 || failed > 0 || suppressed.isNotEmpty()) {
            handle.diagnostics.record(
                DiagnosticSeverity.INFO,
                ProactiveScanPolicy.CATEGORY,
                ProactiveScanPolicy.SCAN_SUMMARY_CODE,
                mapOf(
                    "due" to overdue.size.toString(),
                    "sent" to delivered.toString(),
                    "failed" to failed.toString(),
                    "suppressed" to suppressed.values.sum().toString(),
                ),
            )
        }
        return ProactiveScanOutcome(
            dueCount = overdue.size,
            deliveredCount = delivered,
            suppressedCount = suppressed.values.sum(),
            failedCount = failed,
        )
    }

    companion object {
        const val MAX_PER_SCAN: Int = 5

        /** 只接管已经超过 60 秒仍未送达的提醒，给 AlarmManager 正常触发留出余量。 */
        const val OVERDUE_GRACE_MILLIS: Long = 60_000L
    }
}
