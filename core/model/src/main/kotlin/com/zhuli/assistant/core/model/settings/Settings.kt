package com.zhuli.assistant.core.model.settings

enum class SettingType { BOOLEAN, INTEGER, ENUM, STRING }

data class SettingOption(val value: String, val label: String)

/**
 * 可注册的设置项定义（V1.4 §13.5）。
 *
 * 每个设置项必须说明默认值、取值范围与修改影响；UI 由宿主统一渲染，模块不能私藏硬编码开关。
 */
data class SettingDefinition(
    val id: String,
    val ownerModuleId: String? = null,
    val title: String,
    val description: String,
    val type: SettingType,
    val defaultValue: String,
    val impact: String,
    val options: List<SettingOption> = emptyList(),
    val minValue: Long? = null,
    val maxValue: Long? = null,
    val maxLength: Int? = null,
    /** 普通设置可由用户修改；安全硬规则不得注册为可关闭的普通设置。 */
    val userConfigurable: Boolean = true,
    /** 只有非安全、可撤销参数才允许加入自动优化候选。 */
    val autoTunable: Boolean = false,
)

class SettingValidationException(message: String) : IllegalArgumentException(message)

/** 纯 Kotlin 设置注册与校验内核；持久化由 core:data 的 SettingsRepository 负责。 */
class SettingsRegistry {
    private val definitions = LinkedHashMap<String, SettingDefinition>()

    @Synchronized
    fun register(definition: SettingDefinition) {
        if (definitions.containsKey(definition.id)) {
            throw SettingValidationException("DUPLICATE_SETTING_ID")
        }
        validateDefinition(definition)
        definitions[definition.id] = definition
    }

    @Synchronized
    fun all(): List<SettingDefinition> = definitions.values.toList()

    @Synchronized
    fun forModule(moduleId: String): List<SettingDefinition> =
        definitions.values.filter { it.ownerModuleId == moduleId }

    @Synchronized
    fun find(id: String): SettingDefinition? = definitions[id]

    fun normalize(definition: SettingDefinition, raw: String): String {
        val value = when (definition.type) {
            SettingType.BOOLEAN -> when (raw.trim().lowercase()) {
                "true" -> "true"
                "false" -> "false"
                else -> throw SettingValidationException("NOT_A_BOOLEAN")
            }

            SettingType.INTEGER -> {
                val parsed = raw.trim().toLongOrNull() ?: throw SettingValidationException("NOT_AN_INTEGER")
                val min = definition.minValue
                val max = definition.maxValue
                if (min != null && parsed < min) throw SettingValidationException("BELOW_MINIMUM")
                if (max != null && parsed > max) throw SettingValidationException("ABOVE_MAXIMUM")
                parsed.toString()
            }

            SettingType.ENUM -> {
                if (definition.options.none { it.value == raw }) {
                    throw SettingValidationException("NOT_AN_ALLOWED_OPTION")
                }
                raw
            }

            SettingType.STRING -> {
                val limit = definition.maxLength ?: throw SettingValidationException("STRING_LIMIT_MISSING")
                if (raw.length > limit) throw SettingValidationException("TOO_LONG")
                if (raw.any { it.code < 0x20 && it != '\t' }) {
                    throw SettingValidationException("CONTROL_CHARACTER")
                }
                raw
            }
        }
        return value
    }

    fun normalize(id: String, raw: String): String {
        val definition = find(id) ?: throw SettingValidationException("UNKNOWN_SETTING")
        return normalize(definition, raw)
    }

    private fun validateDefinition(definition: SettingDefinition) {
        require(ID.matches(definition.id)) { "INVALID_SETTING_ID" }
        require(definition.title.isNotBlank()) { "MISSING_SETTING_TITLE" }
        require(definition.description.isNotBlank()) { "MISSING_SETTING_DESCRIPTION" }
        require(definition.impact.isNotBlank()) { "MISSING_SETTING_IMPACT" }
        if (definition.autoTunable) {
            require(definition.userConfigurable) { "AUTO_TUNABLE_MUST_BE_USER_CONFIGURABLE" }
        }
        when (definition.type) {
            SettingType.ENUM -> {
                require(definition.options.isNotEmpty()) { "ENUM_OPTIONS_MISSING" }
                require(definition.options.map { it.value }.toSet().size == definition.options.size) {
                    "DUPLICATE_ENUM_OPTION"
                }
                require(definition.options.all { it.value.isNotBlank() && it.label.isNotBlank() }) {
                    "EMPTY_ENUM_OPTION"
                }
            }

            SettingType.INTEGER -> {
                val min = definition.minValue
                val max = definition.maxValue
                require(min != null && max != null && min <= max) { "INVALID_INTEGER_RANGE" }
            }

            SettingType.STRING -> {
                val limit = definition.maxLength
                require(limit != null && limit in 1..2000) { "INVALID_STRING_LIMIT" }
            }

            SettingType.BOOLEAN -> Unit
        }
        try {
            normalize(definition, definition.defaultValue)
        } catch (e: SettingValidationException) {
            throw SettingValidationException("INVALID_DEFAULT_VALUE:${e.message}")
        }
    }

    private companion object {
        val ID = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
    }
}
