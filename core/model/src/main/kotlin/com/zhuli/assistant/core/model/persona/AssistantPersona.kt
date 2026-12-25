package com.zhuli.assistant.core.model.persona

/** 人格预设。 */
enum class PersonaPreset { PROFESSIONAL, FRIENDLY, CONCISE, CUSTOM }

/** 语气风格。 */
enum class ToneStyle { NEUTRAL, WARM, FORMAL, CASUAL }

/** 详细程度。 */
enum class Verbosity { BRIEF, BALANCED, DETAILED }

/**
 * 助手人格设置（A40 基础）。
 *
 * 说明：人格只影响**表达风格**（语气/详细程度/幽默/主动程度/场景风格），
 * 绝不改变安全策略（审批、隐私、硬红线等）。见 [PersonaPolicy.AFFECTS_SAFETY]。
 */
data class AssistantPersona(
    val preset: PersonaPreset = PersonaPreset.PROFESSIONAL,
    val tone: ToneStyle = ToneStyle.NEUTRAL,
    val verbosity: Verbosity = Verbosity.BALANCED,
    /** 幽默程度 0..3。 */
    val humor: Int = 0,
    /** 主动程度 0..3。 */
    val proactiveness: Int = 1,
    val sceneStyle: String? = null,
)

sealed interface PersonaValidation {
    data object Valid : PersonaValidation
    data class Invalid(val reason: String) : PersonaValidation
}

object PersonaPolicy {

    /** 人格开关永不改变安全策略。 */
    const val AFFECTS_SAFETY: Boolean = false

    const val HUMOR_MIN: Int = 0
    const val HUMOR_MAX: Int = 3
    const val PROACTIVENESS_MIN: Int = 0
    const val PROACTIVENESS_MAX: Int = 3

    fun validate(persona: AssistantPersona): PersonaValidation = when {
        persona.humor !in HUMOR_MIN..HUMOR_MAX -> PersonaValidation.Invalid("HUMOR_OUT_OF_RANGE")
        persona.proactiveness !in PROACTIVENESS_MIN..PROACTIVENESS_MAX ->
            PersonaValidation.Invalid("PROACTIVENESS_OUT_OF_RANGE")
        else -> PersonaValidation.Valid
    }
}