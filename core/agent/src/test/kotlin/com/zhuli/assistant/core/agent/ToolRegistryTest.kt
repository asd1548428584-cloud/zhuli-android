package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ToolRegistryTest {
    private fun descriptor(
        toolId: String,
        version: String = "1.0.0",
        risk: com.zhuli.assistant.core.model.policy.RiskLevel = com.zhuli.assistant.core.model.policy.RiskLevel.R0,
    ) = ToolDescriptor(
        toolId = toolId,
        version = version,
        name = "Tool $toolId",
        description = "测试工具",
        inputJsonSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { put("q", buildJsonObject { put("type", "string") }) })
        },
        riskLevel = risk,
        sideEffectClass = SideEffectClass.READ_ONLY,
        idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
        timeoutMillis = 5_000L,
    )

    @Test
    fun registerAcceptsAndResolvesLatest() {
        val registry = ToolRegistry()
        assertThat(registry.register(descriptor("calendar.read"))).isEqualTo(ToolRegistration.Accepted(descriptor("calendar.read")))
        assertThat(registry.resolve("calendar.read")?.toolId).isEqualTo("calendar.read")
        assertThat(registry.isRegistered("calendar.read")).isTrue()
    }

    @Test
    fun duplicateToolVersionIsRejected() {
        val registry = ToolRegistry()
        registry.register(descriptor("calendar.read"))
        val rejected = registry.register(descriptor("calendar.read"))
        assertThat(rejected).isEqualTo(ToolRegistration.Rejected("DUPLICATE_TOOL_VERSION", "calendar.read"))
        assertThat(registry.all()).hasSize(1)
    }

    @Test
    fun multipleVersionsAreRecordedAndResolvedByVersion() {
        val registry = ToolRegistry()
        registry.register(descriptor("calendar.write", "1.0.0"))
        registry.register(descriptor("calendar.write", "1.1.0"))
        assertThat(registry.versionsOf("calendar.write")).containsExactly("1.0.0", "1.1.0").inOrder()
        assertThat(registry.resolve("calendar.write", "1.0.0")?.version).isEqualTo("1.0.0")
        assertThat(registry.resolve("calendar.write", "1.1.0")?.version).isEqualTo("1.1.0")
        assertThat(registry.resolve("calendar.write")?.version).isEqualTo("1.1.0")
    }

    @Test
    fun unregisteredToolIsRejected() {
        val registry = ToolRegistry()
        assertThat(registry.resolve("shell.exec")).isNull()
        assertThat(registry.isRegistered("shell.exec")).isFalse()
        assertThat(registry.resolve("calendar.read", "9.9.9")).isNull()
    }

    @Test
    fun allowlistScopesTools() {
        val scoped = descriptor("notify.send").copy(
            allowlistedFor = listOf("personal"),
            riskLevel = com.zhuli.assistant.core.model.policy.RiskLevel.R2,
            sideEffectClass = SideEffectClass.EXTERNAL_ACTION,
        )
        val registry = ToolRegistry()
        registry.register(scoped)
        assertThat(registry.isAuthorized("notify.send", "personal")).isTrue()
        assertThat(registry.isAuthorized("notify.send", "work")).isFalse()
        assertThat(registry.isAuthorized("unregistered.tool", "personal")).isFalse()
    }
}
