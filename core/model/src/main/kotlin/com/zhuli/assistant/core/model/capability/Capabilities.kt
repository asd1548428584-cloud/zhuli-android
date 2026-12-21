package com.zhuli.assistant.core.model.capability

import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.model.policy.RiskLevel
import com.zhuli.assistant.core.model.settings.SettingDefinition

const val CAPABILITY_API_VERSION: Int = 1

@JvmInline
value class CapabilityId(val value: String) {
    init {
        require(ID.matches(value)) { "INVALID_CAPABILITY_ID" }
    }

    override fun toString(): String = value

    private companion object {
        val ID = Regex("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+$")
    }
}

/**
 * 能力模块的静态声明。声明权限/风险/数据类别不代表获得权限，也不代表已接通。
 */
data class CapabilityManifest(
    val id: CapabilityId,
    val version: String,
    val displayName: String,
    val description: String,
    val apiVersion: Int = CAPABILITY_API_VERSION,
    val dependencies: List<CapabilityId> = emptyList(),
    val declaredPermissions: List<String> = emptyList(),
    val declaredToolIds: Set<String> = emptySet(),
    val dataClasses: Set<DataClass> = emptySet(),
    val highestRisk: RiskLevel = RiskLevel.R0,
) {
    init {
        require(VERSION.matches(version)) { "INVALID_CAPABILITY_VERSION" }
        require(displayName.isNotBlank()) { "MISSING_CAPABILITY_NAME" }
        require(description.isNotBlank()) { "MISSING_CAPABILITY_DESCRIPTION" }
        require(apiVersion >= 1) { "INVALID_API_VERSION" }
        require(dependencies.size == dependencies.toSet().size) { "DUPLICATE_DEPENDENCY" }
        require(id !in dependencies) { "SELF_DEPENDENCY" }
        require(declaredToolIds.all { TOOL_ID.matches(it) }) { "INVALID_TOOL_ID" }
    }

    private companion object {
        val VERSION = Regex("^\\d+\\.\\d+\\.\\d+([-.+][0-9A-Za-z.-]+)?$")
        val TOOL_ID = Regex("^[a-z][a-z0-9_]{1,63}$")
    }
}

/**
 * 工具声明的最小契约（A0 只建立注册通道；真正执行器与 Policy/Approval 在 A7 实现）。
 */
data class ToolDeclaration(
    val toolId: String,
    val version: String,
    val description: String,
    val riskLevel: RiskLevel,
)

/**
 * 能力模块契约。模块只声明和注册，不能自行绕开宿主去拿权限、发网络请求或写库。
 */
interface CapabilityProvider {
    val manifest: CapabilityManifest

    fun contributeSettings(): List<SettingDefinition> = emptyList()

    fun contributeTools(): List<ToolDeclaration> = emptyList()

    /** 依赖全部 STARTED，且设置/工具已注册成功后调用。 */
    fun onStart(host: CapabilityHost) {}

    fun onStop() {}
}

/** 宿主提供给模块的受限注册/诊断入口。 */
interface CapabilityHost {
    fun registerSettings(owner: CapabilityId, definitions: List<SettingDefinition>)

    fun registerTools(owner: CapabilityId, tools: List<ToolDeclaration>)

    fun emitDiagnostic(event: DiagnosticEvent)
}

enum class CapabilityState { REGISTERED, STARTED, FAILED, STOPPED }

data class CapabilityRecord(
    val manifest: CapabilityManifest,
    val state: CapabilityState,
    /** 固定错误码，不含异常 message / 用户内容。 */
    val failureCode: String? = null,
)

enum class CapabilityRejection { DUPLICATE_ID, UNSUPPORTED_API_VERSION, MISSING_DEPENDENCY, INVALID_MANIFEST }

sealed interface CapabilityRegistration {
    data class Accepted(val id: CapabilityId) : CapabilityRegistration
    data class Rejected(val reason: CapabilityRejection, val id: String) : CapabilityRegistration
}

/**
 * 纯 Kotlin 能力注册表：注册校验、依赖顺序启动、逆序停止、固定失败码。
 *
 * 同进程内生命周期由宿主唯一持有；A0 不做运行时下载或动态加载。
 */
class CapabilityRegistry(private val hostApiVersion: Int = CAPABILITY_API_VERSION) {
    private val providers = LinkedHashMap<CapabilityId, CapabilityProvider>()
    private val states = LinkedHashMap<CapabilityId, CapabilityState>()
    private val failures = HashMap<CapabilityId, String>()

    @Synchronized
    fun register(provider: CapabilityProvider): CapabilityRegistration {
        val manifest = try {
            provider.manifest
        } catch (e: IllegalArgumentException) {
            return CapabilityRegistration.Rejected(CapabilityRejection.INVALID_MANIFEST, "unknown")
        }
        val id = manifest.id
        if (providers.containsKey(id)) {
            return CapabilityRegistration.Rejected(CapabilityRejection.DUPLICATE_ID, id.value)
        }
        if (manifest.apiVersion > hostApiVersion) {
            return CapabilityRegistration.Rejected(CapabilityRejection.UNSUPPORTED_API_VERSION, id.value)
        }
        if (manifest.dependencies.any { !providers.containsKey(it) }) {
            return CapabilityRegistration.Rejected(CapabilityRejection.MISSING_DEPENDENCY, id.value)
        }
        providers[id] = provider
        states[id] = CapabilityState.REGISTERED
        return CapabilityRegistration.Accepted(id)
    }

    /**
     * 按依赖顺序启动全部已注册模块。启动失败只记录固定失败码，不泄露异常内容。
     * 依赖未成功启动的模块直接标 FAILED / DEPENDENCY_NOT_STARTED。
     */
    @Synchronized
    fun startAll(host: CapabilityHost): List<CapabilityRecord> {
        val order = topologicalOrder()
        if (order == null) {
            providers.keys.forEach { id ->
                if (states[id] == CapabilityState.REGISTERED) {
                    states[id] = CapabilityState.FAILED
                    failures[id] = "DEPENDENCY_CYCLE"
                }
            }
            return snapshot()
        }
        for (id in order) {
            if (states[id] != CapabilityState.REGISTERED) continue
            val provider = providers.getValue(id)
            if (provider.manifest.dependencies.any { states[it] != CapabilityState.STARTED }) {
                states[id] = CapabilityState.FAILED
                failures[id] = "DEPENDENCY_NOT_STARTED"
                continue
            }
            try {
                host.registerSettings(id, provider.contributeSettings())
                host.registerTools(id, provider.contributeTools())
                provider.onStart(host)
                states[id] = CapabilityState.STARTED
                failures.remove(id)
            } catch (e: Exception) {
                states[id] = CapabilityState.FAILED
                failures[id] = "START_FAILED"
            }
        }
        return snapshot()
    }

    /** 逆序停止所有 STARTED 模块；单个 onStop 抛错不阻断其余模块停止。 */
    @Synchronized
    fun stopAll() {
        providers.keys.reversed().forEach { id ->
            if (states[id] == CapabilityState.STARTED) {
                try {
                    providers.getValue(id).onStop()
                } catch (_: Exception) {
                    // 停止阶段不抛异常到宿主；状态仍标 STOPPED，失败计数由后续批次补审计。
                }
                states[id] = CapabilityState.STOPPED
            }
        }
    }

    @Synchronized
    fun snapshot(): List<CapabilityRecord> = providers.values.map { provider ->
        val id = provider.manifest.id
        CapabilityRecord(
            manifest = provider.manifest,
            state = states[id] ?: CapabilityState.REGISTERED,
            failureCode = failures[id],
        )
    }

    private fun topologicalOrder(): List<CapabilityId>? {
        val order = ArrayList<CapabilityId>(providers.size)
        val remaining = LinkedHashMap(providers)
        while (remaining.isNotEmpty()) {
            val ready = remaining.values.firstOrNull { provider ->
                provider.manifest.dependencies.all { dep -> dep in order }
            } ?: return null
            order.add(ready.manifest.id)
            remaining.remove(ready.manifest.id)
        }
        return order
    }
}
