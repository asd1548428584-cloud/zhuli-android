package com.zhuli.assistant.capability

import com.zhuli.assistant.core.model.capability.CapabilityId
import com.zhuli.assistant.core.model.capability.CapabilityManifest
import com.zhuli.assistant.core.model.capability.CapabilityProvider
import com.zhuli.assistant.core.model.policy.RiskLevel
import com.zhuli.assistant.core.model.settings.SettingDefinition
import com.zhuli.assistant.core.model.settings.SettingType

/**
 * 后台任务设置（P1-A / R-02）。
 *
 * 只注册一个用户可理解的总开关：关闭后后台队列不再领取新任务，
 * 已经开始的单个任务可执行到本次结果落库；重新开启后按数据库状态恢复。
 * 预算与逐来源云端处理授权仍由各自策略独立判断，本开关不能绕过它们。
 */
class BackgroundCapabilityProvider : CapabilityProvider {
    override val manifest: CapabilityManifest = CapabilityManifest(
        id = CapabilityId(MODULE_ID),
        version = "1.0.0",
        displayName = "后台任务",
        description = "提供后台处理总开关；不申请权限、不直接执行任务。",
        declaredPermissions = emptyList(),
        declaredToolIds = emptySet(),
        dataClasses = emptySet(),
        highestRisk = RiskLevel.R0,
    )

    override fun contributeSettings(): List<SettingDefinition> = listOf(
        SettingDefinition(
            id = ENABLED_ID,
            ownerModuleId = MODULE_ID,
            title = "允许后台处理",
            description = "控制后台队列是否继续领取新任务；关闭不会删除任务、数据或已保存的来源。",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
            impact = "关闭后后台任务暂停领取（本地保留清理也会暂停）；重新开启后按原状态恢复，不消耗重试次数。",
            userConfigurable = true,
            autoTunable = false,
        ),
    )

    companion object {
        const val MODULE_ID: String = "core.background"
        const val ENABLED_ID: String = "background.enabled"
    }
}
