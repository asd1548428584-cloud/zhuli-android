package com.zhuli.assistant.core.model.capability

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.model.policy.RiskLevel
import com.zhuli.assistant.core.model.settings.SettingDefinition
import com.zhuli.assistant.core.model.settings.SettingType
import com.zhuli.assistant.core.model.settings.SettingsRegistry
import org.junit.Test

class CapabilityRegistryTest {
    private val appearanceId = CapabilityId("core.appearance")
    private val readerId = CapabilityId("feature.reader")

    private fun manifest(
        id: CapabilityId,
        version: String = "1.0.0",
        dependencies: List<CapabilityId> = emptyList(),
    ) = CapabilityManifest(
        id = id,
        version = version,
        displayName = "测试模块 $id",
        description = "用于测试能力注册表。",
        dependencies = dependencies,
        dataClasses = setOf(DataClass.D0_PUBLIC),
        highestRisk = RiskLevel.R0,
    )

    private fun provider(
        id: CapabilityId,
        dependencies: List<CapabilityId> = emptyList(),
        apiVersion: Int = CAPABILITY_API_VERSION,
        settings: List<SettingDefinition> = emptyList(),
        events: MutableList<String>? = null,
        failOnStart: Boolean = false,
    ): CapabilityProvider = object : CapabilityProvider {
        override val manifest = manifest(id, dependencies = dependencies).copy(apiVersion = apiVersion)

        override fun contributeSettings(): List<SettingDefinition> = settings

        override fun onStart(host: CapabilityHost) {
            events?.add("start:${id.value}")
            if (failOnStart) error("boom")
        }

        override fun onStop() {
            events?.add("stop:${id.value}")
        }
    }

    private class TestHost(private val settings: SettingsRegistry) : CapabilityHost {
        val tools = mutableListOf<ToolDeclaration>()
        val diagnostics = mutableListOf<DiagnosticEvent>()

        override fun registerSettings(owner: CapabilityId, definitions: List<SettingDefinition>) {
            definitions.forEach { definition ->
                if (definition.ownerModuleId != null && definition.ownerModuleId != owner.value) {
                    error("owner mismatch")
                }
                settings.register(definition)
            }
        }

        override fun registerTools(owner: CapabilityId, tools: List<ToolDeclaration>) {
            this.tools += tools
        }

        override fun emitDiagnostic(event: DiagnosticEvent) {
            diagnostics += event
        }
    }

    private fun themeSetting() = SettingDefinition(
        id = "appearance.theme",
        ownerModuleId = appearanceId.value,
        title = "主题",
        description = "选择明暗主题。",
        type = SettingType.ENUM,
        defaultValue = "SYSTEM",
        impact = "立即改变配色。",
        options = listOf(
            com.zhuli.assistant.core.model.settings.SettingOption("SYSTEM", "跟随系统"),
            com.zhuli.assistant.core.model.settings.SettingOption("LIGHT", "浅色"),
        ),
    )

    @Test
    fun startsInDependencyOrderAndStopsInReverse() {
        val registry = CapabilityRegistry()
        val events = mutableListOf<String>()
        assertThat(registry.register(provider(appearanceId, events = events)))
            .isEqualTo(CapabilityRegistration.Accepted(appearanceId))
        assertThat(registry.register(provider(readerId, dependencies = listOf(appearanceId), events = events)))
            .isEqualTo(CapabilityRegistration.Accepted(readerId))
        val host = TestHost(SettingsRegistry())
        val started = registry.startAll(host)
        assertThat(started.map { it.state }).containsExactly(CapabilityState.STARTED, CapabilityState.STARTED)
        assertThat(events).containsExactly("start:core.appearance", "start:feature.reader").inOrder()
        registry.stopAll()
        assertThat(events).containsExactly(
            "start:core.appearance",
            "start:feature.reader",
            "stop:feature.reader",
            "stop:core.appearance",
        ).inOrder()
        assertThat(registry.snapshot().map { it.state }).containsExactly(CapabilityState.STOPPED, CapabilityState.STOPPED)
    }

    @Test
    fun rejectsDuplicateMissingDependencyAndNewerApi() {
        val registry = CapabilityRegistry(hostApiVersion = 1)
        registry.register(provider(appearanceId))
        val duplicate = registry.register(provider(appearanceId))
        assertThat(duplicate).isEqualTo(CapabilityRegistration.Rejected(CapabilityRejection.DUPLICATE_ID, "core.appearance"))
        val missing = registry.register(provider(CapabilityId("feature.orphan"), dependencies = listOf(readerId)))
        assertThat(missing).isEqualTo(
            CapabilityRegistration.Rejected(CapabilityRejection.MISSING_DEPENDENCY, "feature.orphan"),
        )
        val tooNew = registry.register(provider(CapabilityId("feature.new"), apiVersion = 2))
        assertThat(tooNew).isEqualTo(
            CapabilityRegistration.Rejected(CapabilityRejection.UNSUPPORTED_API_VERSION, "feature.new"),
        )
        assertThat(registry.snapshot()).hasSize(1)
    }

    @Test
    fun failedDependencyBlocksDependentWithFixedCodes() {
        val registry = CapabilityRegistry()
        val events = mutableListOf<String>()
        registry.register(provider(appearanceId, events = events, failOnStart = true))
        registry.register(provider(readerId, dependencies = listOf(appearanceId), events = events))
        val records = registry.startAll(TestHost(SettingsRegistry()))
        assertThat(records[0].state).isEqualTo(CapabilityState.FAILED)
        assertThat(records[0].failureCode).isEqualTo("START_FAILED")
        assertThat(records[1].state).isEqualTo(CapabilityState.FAILED)
        assertThat(records[1].failureCode).isEqualTo("DEPENDENCY_NOT_STARTED")
        assertThat(events).containsExactly("start:core.appearance")
    }

    @Test
    fun settingsAndToolsAreRegisteredThroughHost() {
        val settings = SettingsRegistry()
        val registry = CapabilityRegistry()
        registry.register(provider(appearanceId, settings = listOf(themeSetting())))
        val host = TestHost(settings)
        registry.startAll(host)
        assertThat(settings.find("appearance.theme")).isNotNull()
        assertThat(host.tools).isEmpty()
    }

    @Test
    fun duplicateSettingFromSecondModuleFailsOnlyThatModule() {
        val settings = SettingsRegistry()
        val registry = CapabilityRegistry()
        val duplicate = themeSetting().copy(ownerModuleId = readerId.value)
        registry.register(provider(appearanceId, settings = listOf(themeSetting())))
        registry.register(provider(readerId, settings = listOf(duplicate.copy(id = "appearance.theme", ownerModuleId = readerId.value))))
        val records = registry.startAll(TestHost(settings))
        assertThat(records[0].state).isEqualTo(CapabilityState.STARTED)
        assertThat(records[1].state).isEqualTo(CapabilityState.FAILED)
        assertThat(records[1].failureCode).isEqualTo("START_FAILED")
    }

    @Test
    fun invalidCapabilityIdIsRejectedAtConstruction() {
        val error = runCatching { CapabilityId("Not Valid!") }.exceptionOrNull()
        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
    }
}
