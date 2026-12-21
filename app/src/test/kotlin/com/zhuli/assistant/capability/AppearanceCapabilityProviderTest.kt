package com.zhuli.assistant.capability

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.RiskLevel
import org.junit.Test

class AppearanceCapabilityProviderTest {
    @Test
    fun manifestIsLowRiskAndDeclaresNoPermissionsOrTools() {
        val provider = AppearanceCapabilityProvider()
        assertThat(provider.manifest.id.value).isEqualTo("core.appearance")
        assertThat(provider.manifest.apiVersion).isEqualTo(1)
        assertThat(provider.manifest.declaredPermissions).isEmpty()
        assertThat(provider.manifest.declaredToolIds).isEmpty()
        assertThat(provider.manifest.highestRisk).isEqualTo(RiskLevel.R0)
    }

    @Test
    fun contributesExactlyOneThemeSettingWithSafeDefault() {
        val settings = AppearanceCapabilityProvider().contributeSettings()
        assertThat(settings.map { it.id }).containsExactly("appearance.theme")
        val theme = settings.single()
        assertThat(theme.ownerModuleId).isEqualTo("core.appearance")
        assertThat(theme.defaultValue).isEqualTo("SYSTEM")
        assertThat(theme.options.map { it.value }).containsExactly("SYSTEM", "LIGHT", "DARK")
        assertThat(theme.userConfigurable).isTrue()
        assertThat(theme.autoTunable).isFalse()
    }
}
