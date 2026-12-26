package com.zhuli.assistant.capability

import com.zhuli.assistant.core.model.capability.CapabilityId
import com.zhuli.assistant.core.model.capability.CapabilityManifest
import com.zhuli.assistant.core.model.capability.CapabilityProvider
import com.zhuli.assistant.core.model.policy.RiskLevel
import com.zhuli.assistant.core.model.settings.SettingDefinition
import com.zhuli.assistant.core.model.settings.SettingType

/**
 * 助手人格能力：注册表达风格相关设置（语气/详略/幽默/主动程度）。
 * 只影响表达与交互风格，不影响任何安全策略、审批或权限。
 */
class PersonaCapabilityProvider : CapabilityProvider {
    override val manifest: CapabilityManifest = CapabilityManifest(
        id = CapabilityId(MODULE_ID),
        version = "1.0.0",
        displayName = "助手人格",
        description = "助手表达风格（语气/详略/幽默/主动程度），不影响安全策略。",
        declaredPermissions = emptyList(),
        declaredToolIds = emptySet(),
        dataClasses = emptySet(),
        highestRisk = RiskLevel.R0,
    )

    override fun contributeSettings(): List<SettingDefinition> = listOf(
        SettingDefinition(
            id = TONE_ID,
            ownerModuleId = MODULE_ID,
            title = "语气",
            description = "助手回复的表达语气风格，例如 NEUTRAL、WARM、PROFESSIONAL。",
            type = SettingType.STRING,
            defaultValue = "NEUTRAL",
            impact = "仅改变表达风格，不影响安全策略、审批与权限。",
            maxLength = 40,
        ),
        SettingDefinition(
            id = VERBOSITY_ID,
            ownerModuleId = MODULE_ID,
            title = "详细程度",
            description = "助手回复的详略程度，例如 CONCISE、BALANCED、DETAILED。",
            type = SettingType.STRING,
            defaultValue = "BALANCED",
            impact = "仅改变回复详略，不影响安全策略、审批与权限。",
            maxLength = 40,
        ),
        SettingDefinition(
            id = HUMOR_ID,
            ownerModuleId = MODULE_ID,
            title = "幽默程度(0-3)",
            description = "助手表达中的幽默程度，0 表示严肃，3 表示较多幽默。",
            type = SettingType.INTEGER,
            defaultValue = "0",
            impact = "仅改变表达风格，不影响安全策略、审批与权限。",
            minValue = 0,
            maxValue = 3,
        ),
        SettingDefinition(
            id = PROACTIVENESS_ID,
            ownerModuleId = MODULE_ID,
            title = "主动程度(0-3)",
            description = "助手主动追问或给建议的程度，0 表示被动，3 表示更主动。",
            type = SettingType.INTEGER,
            defaultValue = "1",
            impact = "仅改变交互主动性，不影响安全策略、审批与权限。",
            minValue = 0,
            maxValue = 3,
        ),
    )

    companion object {
        const val MODULE_ID: String = "core.persona"
        const val TONE_ID: String = "persona.tone"
        const val VERBOSITY_ID: String = "persona.verbosity"
        const val HUMOR_ID: String = "persona.humor"
        const val PROACTIVENESS_ID: String = "persona.proactiveness"
    }
}