package com.zhuli.assistant.core.model.proactive

/**
 * 免打扰时间窗（分钟粒度，支持跨午夜，如 22:00–07:00）。
 * 起止均为“当日第几分钟”(0..1439)；[start, end) 半开区间。
 */
data class DndWindow(val startMinuteOfDay: Int, val endMinuteOfDay: Int) {
    fun contains(minuteOfDay: Int): Boolean {
        val m = minuteOfDay.coerceIn(0, 1439)
        val start = startMinuteOfDay.coerceIn(0, 1439)
        val end = endMinuteOfDay.coerceIn(0, 1439)
        return if (start <= end) {
            m in start until end
        } else {
            // 跨午夜窗：例如 22:00(1320) → 07:00(420)
            m >= start || m < end
        }
    }
}

/** 主动提醒被抑制的原因（可解释，供 UI/诊断展示）。 */
enum class ProactiveSuppressReason {
    /** 已对该触发时刻提醒过，或处于去重冷却期。 */
    ALREADY_NOTIFIED,

    /** 处于免打扰时段且非紧急。 */
    DO_NOT_DISTURB,
}

data class ProactiveDecision(val emit: Boolean, val reason: ProactiveSuppressReason? = null)

/**
 * 主动提醒策略（A18 可测试切片）：决定“是否应发出主动提醒”。
 *
 * 规则：
 * 1. 去重：同一触发时刻只提醒一次；冷却期内重复不再次提醒。
 * 2. 免打扰：处于 DND 时段且非紧急 → 抑制（返回 DO_NOT_DISTURB，稍后可再提醒）。
 * 3. 紧急级别由用户控制：`emergency=true` 时突破 DND（但仍受去重约束）。
 *
 * 说明：本策略纯函数、无副作用，便于单测；实际调度/通知/回写由上层接入。
 */
object ProactiveReminderPolicy {

    /** 去重冷却期：30 分钟。 */
    const val DEDUPE_COOLDOWN_MILLIS: Long = 30 * 60_000L

    fun evaluate(
        nowMillis: Long,
        triggerAtMillis: Long,
        minuteOfDay: Int,
        lastNotifiedAtMillis: Long?,
        dnd: DndWindow?,
        emergency: Boolean,
    ): ProactiveDecision {
        if (lastNotifiedAtMillis != null) {
            // 已对该触发时刻提醒过。
            if (lastNotifiedAtMillis >= triggerAtMillis) {
                return ProactiveDecision(false, ProactiveSuppressReason.ALREADY_NOTIFIED)
            }
            // 冷却期内不重复。
            if (nowMillis - lastNotifiedAtMillis < DEDUPE_COOLDOWN_MILLIS) {
                return ProactiveDecision(false, ProactiveSuppressReason.ALREADY_NOTIFIED)
            }
        }
        if (dnd != null && dnd.contains(minuteOfDay) && !emergency) {
            return ProactiveDecision(false, ProactiveSuppressReason.DO_NOT_DISTURB)
        }
        return ProactiveDecision(true, null)
    }
}