package com.zhuli.assistant.core.model.gui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GuiAutomationPolicyTest {

    @Test
    fun googlePlayWithAccessibilityStillSystemApiOnly() {
        assertThat(
            GuiAutomationPolicy.decide(DistributionChannel.GOOGLE_PLAY, hasAccessibilityService = true),
        ).isEqualTo(GuiDecision.ALLOWED_SYSTEM_API_ONLY)
        assertThat(
            GuiAutomationPolicy.decide(DistributionChannel.GOOGLE_PLAY, hasAccessibilityService = false),
        ).isEqualTo(GuiDecision.ALLOWED_SYSTEM_API_ONLY)
    }

    @Test
    fun sideloadWithAccessibilityAllowsAccessibility() {
        assertThat(
            GuiAutomationPolicy.decide(DistributionChannel.SIDELOAD_OFFICIAL, hasAccessibilityService = true),
        ).isEqualTo(GuiDecision.ALLOWED_ACCESSIBILITY)
    }

    @Test
    fun sideloadWithoutAccessibilityFallsBackToSystemApiOnly() {
        assertThat(
            GuiAutomationPolicy.decide(DistributionChannel.SIDELOAD_OFFICIAL, hasAccessibilityService = false),
        ).isEqualTo(GuiDecision.ALLOWED_SYSTEM_API_ONLY)
    }

    @Test
    fun unknownChannelDisablesPolicyPending() {
        assertThat(
            GuiAutomationPolicy.decide(DistributionChannel.UNKNOWN, hasAccessibilityService = true),
        ).isEqualTo(GuiDecision.DISABLED_POLICY_PENDING)
        assertThat(
            GuiAutomationPolicy.decide(DistributionChannel.UNKNOWN, hasAccessibilityService = false),
        ).isEqualTo(GuiDecision.DISABLED_POLICY_PENDING)
    }

    @Test
    fun rationaleIsNonBlankChineseForEveryDecision() {
        GuiDecision.values().forEach { decision ->
            val text = GuiAutomationPolicy.rationale(decision)
            assertThat(text).isNotEmpty()
            assertThat(text).containsMatch("[\\u4e00-\\u9fa5]")
        }
    }
}