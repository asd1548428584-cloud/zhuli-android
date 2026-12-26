package com.zhuli.assistant.proactive

import com.zhuli.assistant.capability.ProactiveCapabilityProvider
import com.zhuli.assistant.core.brief.ProactiveGateConfig
import com.zhuli.assistant.core.data.repository.SettingsRepository

/** 把用户设置读成纯函数门控配置；未设置或非法值均回退到保守默认。 */
object ProactiveSettings {
    suspend fun load(settings: SettingsRepository): ProactiveGateConfig = ProactiveGateConfig(
        enabled = readBool(settings, ProactiveCapabilityProvider.ENABLED_ID, true),
        dndEnabled = readBool(settings, ProactiveCapabilityProvider.DND_ENABLED_ID, true),
        quietStartMinute = readInt(settings, ProactiveCapabilityProvider.QUIET_START_ID, 1320)
            .coerceIn(0, 1439),
        quietEndMinute = readInt(settings, ProactiveCapabilityProvider.QUIET_END_ID, 420)
            .coerceIn(0, 1439),
        minIntervalMinutes = readInt(settings, ProactiveCapabilityProvider.MIN_INTERVAL_ID, 30)
            .coerceIn(0, 1440),
        dailyLimit = readInt(settings, ProactiveCapabilityProvider.DAILY_LIMIT_ID, 8)
            .coerceIn(0, 100),
        emergencyOverrideEnabled = readBool(
            settings,
            ProactiveCapabilityProvider.EMERGENCY_OVERRIDE_ID,
            false,
        ),
        emergencyReminderIds = parseIds(
            settings.read(ProactiveCapabilityProvider.EMERGENCY_IDS_ID).orEmpty(),
        ),
    )

    /** 逗号分隔的提醒 ID 白名单；去空白、去空项，拒绝超长/控制字符 ID。 */
    fun parseIds(raw: String): Set<String> = raw
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.length <= 80 && it.all { ch -> ch.code >= 0x21 && ch.code <= 0x7E } }
        .toSet()

    private suspend fun readBool(settings: SettingsRepository, id: String, default: Boolean): Boolean =
        settings.read(id)?.toBooleanStrictOrNull() ?: default

    private suspend fun readInt(settings: SettingsRepository, id: String, default: Int): Int =
        settings.read(id)?.toIntOrNull() ?: default
}
