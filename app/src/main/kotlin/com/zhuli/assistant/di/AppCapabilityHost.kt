package com.zhuli.assistant.di

import com.zhuli.assistant.core.model.capability.CapabilityHost
import com.zhuli.assistant.core.model.capability.CapabilityId
import com.zhuli.assistant.core.model.capability.ToolDeclaration
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.settings.SettingDefinition
import com.zhuli.assistant.core.model.settings.SettingsRegistry

/**
 * 宿主为 Capability 模块提供的受限入口：模块只能注册声明过的设置/工具，不能直接拿数据库、
 * Keystore、网络或 Android 权限。
 */
class AppCapabilityHost(
    private val settingsRegistry: SettingsRegistry,
) : CapabilityHost {
    private val tools = LinkedHashMap<String, ToolDeclaration>()

    override fun registerSettings(owner: CapabilityId, definitions: List<SettingDefinition>) {
        definitions.forEach { definition ->
            require(definition.ownerModuleId == owner.value) { "SETTING_OWNER_MISMATCH" }
            settingsRegistry.register(definition)
        }
    }

    override fun registerTools(owner: CapabilityId, tools: List<ToolDeclaration>) {
        tools.forEach { tool ->
            require(tool.toolId !in this.tools) { "DUPLICATE_TOOL_ID" }
            this.tools[tool.toolId] = tool
        }
    }

    override fun emitDiagnostic(event: DiagnosticEvent) {
        // A0 的模块生命周期很短且没有后台任务；诊断只由宿主写固定事件。
        // 后续批次在接入持久诊断写入后再开放给模块。
    }

    fun toolSnapshot(): List<ToolDeclaration> = tools.values.toList()
}
