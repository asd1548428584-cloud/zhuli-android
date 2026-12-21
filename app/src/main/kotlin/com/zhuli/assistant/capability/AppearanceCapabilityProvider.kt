package com.zhuli.assistant.capability

import com.zhuli.assistant.core.model.capability.CapabilityId
import com.zhuli.assistant.core.model.capability.CapabilityManifest
import com.zhuli.assistant.core.model.capability.CapabilityProvider
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.model.policy.RiskLevel
import com.zhuli.assistant.core.model.settings.SettingDefinition
import com.zhuli.assistant.core.model.settings.SettingOption
import com.zhuli.assistant.core.model.settings.SettingType

/**
 * 内置外观能力：只注册一个纯显示主题设置，用作 Capability/Settings 契约的端到端示例。
 * 不申请权限、不读取用户数据、不注册任何工具。
 */
class AppearanceCapabilityProvider : CapabilityProvider {
    override val manifest: CapabilityManifest = CapabilityManifest(
        id = CapabilityId(MODULE_ID),
        version = "1.0.0",
        displayName = "界面外观",
        description = "提供界面主题设置；不读取数据、不申请任何 Android 权限。",
        declaredPermissions = emptyList(),
        declaredToolIds = emptySet(),
        dataClasses = emptySet(),
        highestRisk = RiskLevel.R0,
    )

    override fun contributeSettings(): List<SettingDefinition> = listOf(themeDefinition())

    companion object {
        const val MODULE_ID: String = "core.appearance"
        const val THEME_ID: String = "appearance.theme"

        fun themeDefinition(): SettingDefinition = SettingDefinition(
            id = THEME_ID,
            ownerModuleId = MODULE_ID,
            title = "主题",
            description = "选择界面明暗主题；仅影响显示。",
            type = SettingType.ENUM,
            defaultValue = "SYSTEM",
            impact = "立即生效并保存；可随时恢复默认（跟随系统），不影响任何数据或权限。",
            options = listOf(
                SettingOption("SYSTEM", "跟随系统"),
                SettingOption("LIGHT", "浅色"),
                SettingOption("DARK", "深色"),
            ),
            userConfigurable = true,
            autoTunable = false,
        )
    }
}
