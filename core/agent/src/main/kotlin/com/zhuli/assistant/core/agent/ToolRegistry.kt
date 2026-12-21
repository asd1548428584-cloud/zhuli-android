package com.zhuli.assistant.core.agent

import com.zhuli.assistant.core.model.policy.RiskLevel
import kotlinx.serialization.json.JsonElement

/** V1.4 §8.2 工具声明与注册：纯 JVM，不含真实执行器。 */
enum class IdempotencyStrategy {
    IDEMPOTENT,
    IDEMPOTENT_READ,
    RETRY_ALLOWED,
    NEVER,
}

enum class SideEffectClass {
    READ_ONLY,
    INTERNAL_WRITE,
    SYSTEM_DATA_WRITE,
    EXTERNAL_ACTION,
}

data class ToolDescriptor(
    val toolId: String,
    val version: String,
    val name: String,
    val description: String,
    val inputJsonSchema: JsonElement,
    val outputJsonSchema: JsonElement? = null,
    val permissions: List<String> = emptyList(),
    val riskLevel: RiskLevel,
    val sideEffectClass: SideEffectClass,
    val idempotencyStrategy: IdempotencyStrategy,
    val timeoutMillis: Long,
    val maxRetries: Int = 3,
    val compensatingAction: String? = null,
    val auditFields: List<String> = emptyList(),
    /** 允许使用该工具的 scope；空 = 所有已注册工具。 */
    val allowlistedFor: List<String> = emptyList(),
    val requiredData: List<String> = emptyList(),
) {
    init {
        require(toolId.matches(Regex("^[A-Za-z][A-Za-z0-9_.-]{1,63}$"))) { "INVALID_TOOL_ID" }
        require(version.matches(Regex("^\\d+\\.\\d+\\.\\d+([-.+][0-9A-Za-z.-]+)?$"))) { "INVALID_TOOL_VERSION" }
        require(name.isNotBlank()) { "MISSING_TOOL_NAME" }
        require(description.isNotBlank()) { "MISSING_TOOL_DESCRIPTION" }
        require(timeoutMillis > 0) { "INVALID_TOOL_TIMEOUT" }
        require(maxRetries >= 0) { "INVALID_TOOL_RETRY_BUDGET" }
        require(permissions.all { it.isNotBlank() }) { "BLANK_PERMISSION" }
        require(permissions.size == permissions.toSet().size) { "DUPLICATE_PERMISSION" }
    }
}

sealed interface ToolRegistration {
    data class Accepted(val descriptor: ToolDescriptor) : ToolRegistration

    data class Rejected(val code: String, val toolId: String) : ToolRegistration
}

class ToolRegistry {
    private val descriptors = LinkedHashMap<String, LinkedHashMap<String, ToolDescriptor>>()

    fun register(descriptor: ToolDescriptor): ToolRegistration {
        val versions = descriptors.getOrPut(descriptor.toolId) { linkedMapOf() }
        if (versions.containsKey(descriptor.version)) {
            return ToolRegistration.Rejected("DUPLICATE_TOOL_VERSION", descriptor.toolId)
        }
        versions[descriptor.version] = descriptor
        return ToolRegistration.Accepted(descriptor)
    }

    /** 未注册工具返回 null（调用方必须拒绝执行）。version 为 null 时取最新注册版本。 */
    fun resolve(toolId: String, version: String? = null): ToolDescriptor? {
        val versions = descriptors[toolId] ?: return null
        if (version == null) return versions.values.lastOrNull()
        return versions[version]
    }

    fun isRegistered(toolId: String, version: String? = null): Boolean = resolve(toolId, version) != null

    fun versionsOf(toolId: String): List<String> = descriptors[toolId]?.keys?.toList() ?: emptyList()

    fun all(): List<ToolDescriptor> = descriptors.values.flatMap { it.values }

    /** allowlist 检查：空 allowlist 表示不限制 scope。 */
    fun isAuthorized(toolId: String, scope: String): Boolean {
        val descriptor = resolve(toolId) ?: return false
        return descriptor.allowlistedFor.isEmpty() || descriptor.allowlistedFor.any { it == scope }
    }
}
