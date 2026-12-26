package com.zhuli.assistant.capability

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.settings.SettingType
import org.junit.Test

class BackgroundCapabilityProviderTest {
    @Test
    fun registersUserVisibleBackgroundPauseSwitch() {
        val provider = BackgroundCapabilityProvider()
        val settings = provider.contributeSettings()
        assertThat(settings).hasSize(1)
        val setting = settings.single()
        assertThat(setting.id).isEqualTo(BackgroundCapabilityProvider.ENABLED_ID)
        assertThat(setting.type).isEqualTo(SettingType.BOOLEAN)
        assertThat(setting.defaultValue).isEqualTo("true")
        assertThat(setting.userConfigurable).isTrue()
        assertThat(setting.autoTunable).isFalse()
        assertThat(provider.manifest.id.value).isEqualTo(BackgroundCapabilityProvider.MODULE_ID)
        assertThat(provider.manifest.declaredPermissions).isEmpty()
    }
}
