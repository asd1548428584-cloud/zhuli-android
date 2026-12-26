package com.zhuli.assistant.capability

import com.zhuli.assistant.core.model.capability.CapabilityId
import com.zhuli.assistant.core.model.capability.CapabilityManifest
import com.zhuli.assistant.core.model.capability.CapabilityProvider
import com.zhuli.assistant.core.model.policy.RiskLevel
import com.zhuli.assistant.core.model.settings.SettingDefinition
import com.zhuli.assistant.core.model.settings.SettingType

/**
 * P6 主动提醒设置（用户可修改；出现在「设置 → 通用与外观」的开放设置列表中）。
 *
 * 只影响本地主动提醒通知的门控：总开关、免打扰时段、最小间隔、每日上限、紧急白名单。
 * 它不会绕过系统勿扰/通知权限，也不影响审批、安全策略或后台数据任务。
 */
class ProactiveCapabilityProvider : CapabilityProvider {
    override val manifest: CapabilityManifest = CapabilityManifest(
        id = CapabilityId(MODULE_ID),
        version = "1.0.0",
        displayName = "主动提醒",
        description = "已到时未送达提醒的本地补发通知；用户可控免打扰、频率与紧急白名单。",
        declaredPermissions = emptyList(),
        declaredToolIds = emptySet(),
        dataClasses = emptySet(),
        highestRisk = RiskLevel.R0,
    )

    override fun contributeSettings(): List<SettingDefinition> = listOf(
        SettingDefinition(
            id = ENABLED_ID,
            ownerModuleId = MODULE_ID,
            title = "启用主动提醒",
            description = "允许后台扫描已到点但尚未送达的提醒，并按门控补发本地通知。",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
            impact = "关闭后不再发出主动提醒通知；提醒数据与闹钟机制保留。不调用云端模型。",
        ),
        SettingDefinition(
            id = DND_ENABLED_ID,
            ownerModuleId = MODULE_ID,
            title = "启用免打扰时段",
            description = "在该时段内默认不发主动提醒；用户列出的紧急提醒除外。",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
            impact = "仅抑制本应用的主动提醒通知，不修改系统勿扰模式，也不取消提醒本身。",
        ),
        SettingDefinition(
            id = QUIET_START_ID,
            ownerModuleId = MODULE_ID,
            title = "免打扰开始（分钟）",
            description = "从 00:00 起的分钟数，例如 1320 表示 22:00；支持跨午夜。",
            type = SettingType.INTEGER,
            defaultValue = "1320",
            impact = "与结束时间组成 [开始, 结束) 免打扰窗口；开始等于结束时窗口不生效。",
            minValue = 0,
            maxValue = 1439,
        ),
        SettingDefinition(
            id = QUIET_END_ID,
            ownerModuleId = MODULE_ID,
            title = "免打扰结束（分钟）",
            description = "从 00:00 起的分钟数，例如 420 表示 07:00。",
            type = SettingType.INTEGER,
            defaultValue = "420",
            impact = "结束时刻起恢复主动提醒（仍受最小间隔与每日上限约束）。",
            minValue = 0,
            maxValue = 1439,
        ),
        SettingDefinition(
            id = MIN_INTERVAL_ID,
            ownerModuleId = MODULE_ID,
            title = "主动提醒最小间隔（分钟）",
            description = "两条主动提醒送达之间至少间隔的分钟数；0 表示不限制间隔。",
            type = SettingType.INTEGER,
            defaultValue = "30",
            impact = "间隔内的其他已到时提醒会被延后到后续扫描，不会丢弃。",
            minValue = 0,
            maxValue = 1440,
        ),
        SettingDefinition(
            id = DAILY_LIMIT_ID,
            ownerModuleId = MODULE_ID,
            title = "每日主动提醒上限",
            description = "自然日内最多主动送达多少条提醒；0 表示不限。",
            type = SettingType.INTEGER,
            defaultValue = "8",
            impact = "达到上限后当日不再补发；未送达的提醒仍保留，次日可继续。",
            minValue = 0,
            maxValue = 100,
        ),
        SettingDefinition(
            id = EMERGENCY_OVERRIDE_ID,
            ownerModuleId = MODULE_ID,
            title = "允许紧急白名单突破免打扰",
            description = "显式开启后，仅下方紧急清单中的提醒 ID 可在免打扰时段发出。",
            type = SettingType.BOOLEAN,
            defaultValue = "false",
            impact = "默认关闭。模型无法自行把提醒加入清单；紧急提醒仍受去重、间隔与每日上限约束。",
        ),
        SettingDefinition(
            id = EMERGENCY_IDS_ID,
            ownerModuleId = MODULE_ID,
            title = "紧急提醒 ID 白名单",
            description = "用户手动维护的提醒 ID，多个用英文逗号分隔（例如 rem-xxxx,rem-yyyy）。",
            type = SettingType.STRING,
            defaultValue = "",
            impact = "只有同时开启紧急覆盖且 ID 命中时才可突破免打扰；留空表示没有紧急提醒。",
            maxLength = 500,
        ),
    )

    companion object {
        const val MODULE_ID: String = "core.proactive"
        const val ENABLED_ID: String = "proactive.enabled"
        const val DND_ENABLED_ID: String = "proactive.dnd_enabled"
        const val QUIET_START_ID: String = "proactive.quiet_start_minute"
        const val QUIET_END_ID: String = "proactive.quiet_end_minute"
        const val MIN_INTERVAL_ID: String = "proactive.min_interval_minutes"
        const val DAILY_LIMIT_ID: String = "proactive.daily_limit"
        const val EMERGENCY_OVERRIDE_ID: String = "proactive.emergency_override_enabled"
        const val EMERGENCY_IDS_ID: String = "proactive.emergency_reminder_ids"
    }
}
