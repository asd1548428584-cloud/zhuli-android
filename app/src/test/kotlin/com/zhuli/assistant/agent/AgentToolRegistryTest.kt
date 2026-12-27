package com.zhuli.assistant.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.agent.IdempotencyStrategy
import com.zhuli.assistant.core.agent.SideEffectClass
import com.zhuli.assistant.core.model.policy.RiskLevel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Test

class AgentToolRegistryTest {
    private fun coreRegistry() = buildCoreToolRegistry()

    @Test
    fun allSevenToolsAreRegistered() {
        val registry = coreRegistry()
        listOf(
            AgentToolIds.SEARCH_MEMORY,
            AgentToolIds.LIST_REMINDERS,
            AgentToolIds.LIST_CALENDAR,
            AgentToolIds.CREATE_REMINDER,
            AgentToolIds.CREATE_CALENDAR_EVENT,
            AgentToolIds.DELETE_CALENDAR_EVENT,
            AgentToolIds.UPDATE_CALENDAR_EVENT,
            AgentToolIds.SEARCH_SOURCES,
        ).forEach { toolId ->
            assertThat(registry.isRegistered(toolId)).isTrue()
        }
        assertThat(registry.all()).hasSize(8)
    }

    @Test
    fun noR3ToolIsRegistered() {
        val registry = coreRegistry()
        // R3（付款/不可逆）不注册任何可执行工具；模型提议 payment 会被 PlanValidator 拒绝。
        listOf("payment", "shell", "send_message", "transfer", "delete_all_data").forEach { toolId ->
            assertThat(registry.isRegistered(toolId)).isFalse()
        }
    }

    @Test
    fun readToolsAreR0AndWriteToolsAreR2() {
        val registry = coreRegistry()
        val byId = registry.all().associateBy { it.toolId }
        assertThat(byId[AgentToolIds.SEARCH_MEMORY]?.riskLevel).isEqualTo(RiskLevel.R0)
        assertThat(byId[AgentToolIds.LIST_REMINDERS]?.riskLevel).isEqualTo(RiskLevel.R0)
        assertThat(byId[AgentToolIds.LIST_CALENDAR]?.riskLevel).isEqualTo(RiskLevel.R0)
        assertThat(byId[AgentToolIds.CREATE_REMINDER]?.riskLevel).isEqualTo(RiskLevel.R2)
        assertThat(byId[AgentToolIds.CREATE_CALENDAR_EVENT]?.riskLevel).isEqualTo(RiskLevel.R2)
        assertThat(byId[AgentToolIds.DELETE_CALENDAR_EVENT]?.riskLevel).isEqualTo(RiskLevel.R2)
        assertThat(byId[AgentToolIds.UPDATE_CALENDAR_EVENT]?.riskLevel).isEqualTo(RiskLevel.R2)
    }

    @Test
    fun writeToolsRequireCalendarPermissionAndNeverIdempotent() {
        val registry = coreRegistry()
        val byId = registry.all().associateBy { it.toolId }
        assertThat(byId[AgentToolIds.CREATE_CALENDAR_EVENT]?.permissions).contains("android.permission.WRITE_CALENDAR")
        assertThat(byId[AgentToolIds.DELETE_CALENDAR_EVENT]?.permissions).contains("android.permission.WRITE_CALENDAR")
        assertThat(byId[AgentToolIds.UPDATE_CALENDAR_EVENT]?.permissions).contains("android.permission.WRITE_CALENDAR")
        assertThat(byId[AgentToolIds.UPDATE_CALENDAR_EVENT]?.permissions).contains("android.permission.READ_CALENDAR")
        assertThat(byId[AgentToolIds.CREATE_REMINDER]?.idempotencyStrategy).isEqualTo(IdempotencyStrategy.NEVER)
        assertThat(byId[AgentToolIds.SEARCH_MEMORY]?.idempotencyStrategy).isEqualTo(IdempotencyStrategy.IDEMPOTENT_READ)
        assertThat(byId[AgentToolIds.SEARCH_MEMORY]?.sideEffectClass).isEqualTo(SideEffectClass.READ_ONLY)
        assertThat(byId[AgentToolIds.CREATE_REMINDER]?.sideEffectClass).isEqualTo(SideEffectClass.SYSTEM_DATA_WRITE)
    }

    @Test
    fun schemasAreStrictObjectsWithRequiredFields() {
        val registry = coreRegistry()
        val byId = registry.all().associateBy { it.toolId }
        val search = byId[AgentToolIds.SEARCH_MEMORY]!!.inputJsonSchema as JsonObject
        assertThat((search["type"] as kotlinx.serialization.json.JsonPrimitive).content).isEqualTo("object")
        assertThat((search["additionalProperties"] as kotlinx.serialization.json.JsonPrimitive).content).isEqualTo("false")
        val required = (search["required"] as JsonArray).map { it.toString() }
        assertThat(required).contains("\"query\"")

        val createEvent = byId[AgentToolIds.CREATE_CALENDAR_EVENT]!!.inputJsonSchema as JsonObject
        val eventRequired = (createEvent["required"] as JsonArray).map { it.toString() }
        assertThat(eventRequired).containsExactly("\"title\"", "\"beginEpochMillis\"", "\"endEpochMillis\"")
        val updateEvent = byId[AgentToolIds.UPDATE_CALENDAR_EVENT]!!.inputJsonSchema as JsonObject
        val updateRequired = (updateEvent["required"] as JsonArray).map { it.toString() }
        assertThat(updateRequired).containsExactly("\"eventId\"")
    }

    @Test
    fun toolIdsMatchDeclarationRegex() {
        val registry = coreRegistry()
        registry.all().forEach { descriptor ->
            assertThat(descriptor.toolId).matches("^[a-z][a-z0-9_]{1,63}$")
            assertThat(descriptor.version).isEqualTo("1.0.0")
        }
    }
}
