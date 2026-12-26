package com.zhuli.assistant.capability

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.settings.SettingType
import org.junit.Test

class PersonaCapabilityProviderTest {
    @Test
    fun exposesPersonaManifestAndSettings() {
        val provider = PersonaCapabilityProvider()
        assertThat(provider.manifest.id.value).isEqualTo("core.persona")

        val settings = provider.contributeSettings().associateBy { it.id }
        assertThat(settings.keys).containsExactly(
            PersonaCapabilityProvider.TONE_ID,
            PersonaCapabilityProvider.VERBOSITY_ID,
            PersonaCapabilityProvider.HUMOR_ID,
            PersonaCapabilityProvider.PROACTIVENESS_ID,
        )

        assertThat(settings.getValue(PersonaCapabilityProvider.HUMOR_ID).type).isEqualTo(SettingType.INTEGER)
        assertThat(settings.getValue(PersonaCapabilityProvider.HUMOR_ID).defaultValue).isEqualTo("0")
        assertThat(settings.getValue(PersonaCapabilityProvider.PROACTIVENESS_ID).type).isEqualTo(SettingType.INTEGER)
        assertThat(settings.getValue(PersonaCapabilityProvider.PROACTIVENESS_ID).defaultValue).isEqualTo("1")
    }
}