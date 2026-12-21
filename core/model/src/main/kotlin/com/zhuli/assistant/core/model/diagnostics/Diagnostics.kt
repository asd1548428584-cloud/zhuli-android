package com.zhuli.assistant.core.model.diagnostics

enum class DiagnosticSeverity { INFO, WARN, ERROR }

/**
 * 一条结构化诊断事件。
 *
 * 设计上不包含任何自由文本/正文/标题字段。attributes 只能由
 * `DiagnosticAttributePolicy` 过滤后的非敏感元数据构成（如计数、结果码、阶段名）。
 */
data class DiagnosticEvent(
    val occurredAt: Long,
    val severity: DiagnosticSeverity,
    val category: String,
    val code: String,
    val attributes: Map<String, String> = emptyMap(),
)

object DiagnosticTokens {
    private val TOKEN = Regex("^[A-Z][A-Z0-9_]{1,39}$")

    fun isToken(value: String): Boolean = TOKEN.matches(value)

    /** 固定分类，避免把自由文本误当分类写入数据库。 */
    object Category {
        const val APP = "APP_LIFECYCLE"
        const val DATABASE = "DATABASE"
        const val SETTINGS = "SETTINGS"
        const val CAPABILITY = "CAPABILITY"
        const val DEV = "DEV_PROBE"
        const val AI = "AI_PROVIDER"
        const val BUDGET = "API_BUDGET"
    }

    object Code {
        const val APP_STARTED = "APP_STARTED"
        const val DATABASE_READY = "DATABASE_READY"
        const val DATABASE_BLOCKED = "DATABASE_BLOCKED"
        const val SETTING_CHANGED = "SETTING_CHANGED"
        const val SETTING_RESET = "SETTING_RESET"
        const val CAPABILITY_STARTED = "CAPABILITY_STARTED"
        const val LOCAL_PROBE = "LOCAL_PROBE"
        const val PROVIDER_SAVED = "PROVIDER_SAVED"
        const val PROVIDER_TEST_OK = "PROVIDER_TEST_OK"
        const val PROVIDER_TEST_FAILED = "PROVIDER_TEST_FAILED"
        const val BUDGET_BLOCKED = "BUDGET_BLOCKED"
        const val CHAT_REQUEST = "CHAT_REQUEST"
    }
}
