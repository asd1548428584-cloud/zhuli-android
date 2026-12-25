package com.zhuli.assistant.capability

import com.zhuli.assistant.core.model.capability.CapabilityId
import com.zhuli.assistant.core.model.capability.CapabilityManifest
import com.zhuli.assistant.core.model.capability.CapabilityProvider
import com.zhuli.assistant.core.model.policy.RiskLevel
import com.zhuli.assistant.core.model.settings.SettingDefinition
import com.zhuli.assistant.core.model.settings.SettingType

/**
 * 注册 AI/预算相关设置。金额内部单位为“微元”（1 元 = 1,000,000 微元）；0 表示不限额。
 * 预算是本地硬约束：设置可以调高/调低，但模型工具、技能和自动学习都不能修改它。
 */
class AiCapabilityProvider : CapabilityProvider {
    override val manifest: CapabilityManifest = CapabilityManifest(
        id = CapabilityId(MODULE_ID),
        version = "1.0.0",
        displayName = "AI 与预算",
        description = "注册 API 用量预算与单任务调用上限；不申请权限、不直接调用网络。",
        declaredPermissions = emptyList(),
        declaredToolIds = emptySet(),
        dataClasses = emptySet(),
        highestRisk = RiskLevel.R0,
    )

    override fun contributeSettings(): List<SettingDefinition> = listOf(
        SettingDefinition(
            id = DAILY_LIMIT_ID,
            ownerModuleId = MODULE_ID,
            title = "每日 API 预算",
            description = "以微元为内部单位（1 元 = 1,000,000 微元）；0 表示不限额。",
            type = SettingType.INTEGER,
            defaultValue = "0",
            impact = "达到限额后本地停止新的 API 请求，数据与任务保留；调高预算或次日自动恢复。",
            minValue = 0,
            maxValue = MAX_LIMIT_MICROS,
        ),
        SettingDefinition(
            id = MONTHLY_LIMIT_ID,
            ownerModuleId = MODULE_ID,
            title = "每月 API 预算",
            description = "以微元为内部单位（1 元 = 1,000,000 微元）；0 表示不限额。",
            type = SettingType.INTEGER,
            defaultValue = "0",
            impact = "达到限额后本地停止新的 API 请求，直到用户调高预算或进入下一自然月。",
            minValue = 0,
            maxValue = MAX_LIMIT_MICROS,
        ),
        SettingDefinition(
            id = PER_TASK_MAX_CALLS_ID,
            ownerModuleId = MODULE_ID,
            title = "单任务最大模型调用数",
            description = "一个任务最多发起的模型请求次数（Agent 在 A7 使用；聊天每次用户发送计 1 次）。",
            type = SettingType.INTEGER,
            defaultValue = "8",
            impact = "达到上限后任务暂停；模型不能自行提高该上限。",
            minValue = 1,
            maxValue = 50,
        ),
        SettingDefinition(
            id = EMBEDDING_MODEL_ID,
            ownerModuleId = MODULE_ID,
            title = "Embedding 模型 ID",
            description = "用于记忆语义检索的云端 embedding 模型；留空则使用当前 Provider 配置的模型 ID。",
            type = SettingType.STRING,
            defaultValue = "",
            impact = "修改后旧向量空间不再混用，需要点击「重建 Embedding 索引」生成新空间向量；模型切换失败时关键词检索仍可用。",
            maxLength = 120,
        ),
        SettingDefinition(
            id = MAX_OUTPUT_TOKENS_ID,
            ownerModuleId = MODULE_ID,
            title = "最大回复输出 Token",
            description = "单次模型请求的最大输出 token 数；推理型模型建议设为 4096~8192 才能输出完整回答。",
            type = SettingType.INTEGER,
            defaultValue = "2048",
            impact = "过小会导致回答被截断，或推理模型只输出思考而无正文；仍受 API 预算硬约束。",
            minValue = 256,
            maxValue = 32768,
        ),
    )

    companion object {
        const val MODULE_ID: String = "core.ai"
        const val DAILY_LIMIT_ID: String = "budget.daily_limit_micros"
        const val MONTHLY_LIMIT_ID: String = "budget.monthly_limit_micros"
        const val PER_TASK_MAX_CALLS_ID: String = "budget.per_task_max_calls"
        const val EMBEDDING_MODEL_ID: String = "embedding.model_id"
        const val MAX_OUTPUT_TOKENS_ID: String = "ai.max_output_tokens"
        const val MAX_LIMIT_MICROS: Long = 1_000_000_000_000L
        const val DEFAULT_PER_TASK_MAX_CALLS: Int = 8
        const val DEFAULT_MAX_OUTPUT_TOKENS: Int = 2048
    }
}
