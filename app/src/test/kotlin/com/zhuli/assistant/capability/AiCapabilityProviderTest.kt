package com.zhuli.assistant.capability

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.settings.SettingType
import com.zhuli.assistant.ui.AppViewModel
import org.junit.Test

class AiCapabilityProviderTest {
    @Test
    fun registersBudgetSettingsWithSafeDefaultsAndValidation() {
        val provider = AiCapabilityProvider()
        assertThat(provider.manifest.id.value).isEqualTo("core.ai")
        val settings = provider.contributeSettings().associateBy { it.id }
        assertThat(settings.keys).containsExactly(
            AiCapabilityProvider.DAILY_LIMIT_ID,
            AiCapabilityProvider.MONTHLY_LIMIT_ID,
            AiCapabilityProvider.PER_TASK_MAX_CALLS_ID,
            AiCapabilityProvider.EMBEDDING_MODEL_ID,
            AiCapabilityProvider.MAX_OUTPUT_TOKENS_ID,
        )
        assertThat(settings.getValue(AiCapabilityProvider.DAILY_LIMIT_ID).defaultValue).isEqualTo("0")
        assertThat(settings.getValue(AiCapabilityProvider.MONTHLY_LIMIT_ID).type).isEqualTo(SettingType.INTEGER)
        assertThat(settings.getValue(AiCapabilityProvider.PER_TASK_MAX_CALLS_ID).defaultValue).isEqualTo("8")
        assertThat(settings.getValue(AiCapabilityProvider.EMBEDDING_MODEL_ID).defaultValue).isEqualTo("")
        assertThat(settings.getValue(AiCapabilityProvider.MAX_OUTPUT_TOKENS_ID).defaultValue).isEqualTo("2048")
        assertThat(settings.values.all { it.autoTunable }).isFalse()
    }

    @Test
    fun parsesYuanInputForPricesAndBudgets() {
        assertThat(AppViewModel.parseYuanPerMillionToMicros("0")).isEqualTo(0L)
        assertThat(AppViewModel.parseYuanPerMillionToMicros("2")).isEqualTo(2_000_000L)
        assertThat(AppViewModel.parseYuanPerMillionToMicros("0.15")).isEqualTo(150_000L)
        assertThat(AppViewModel.parseYuanPerMillionToMicros("")).isNull()
        assertThat(AppViewModel.parseYuanPerMillionToMicros("-1")).isNull()
        assertThat(AppViewModel.parseYuanPerMillionToMicros("abc")).isNull()
        assertThat(AppViewModel.microsToYuanText(2_000_000L)).isEqualTo("2")
        assertThat(AppViewModel.microsToYuanText(150_000L)).isEqualTo("0.15")
    }
}
