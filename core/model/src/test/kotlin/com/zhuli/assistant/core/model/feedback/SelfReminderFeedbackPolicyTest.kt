package com.zhuli.assistant.core.model.feedback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SelfReminderFeedbackPolicyTest {

    private val own = "com.zhuli.assistant"

    @Test
    fun ownPackageIsSuppressedAsCapture() {
        assertThat(
            SelfReminderFeedbackPolicy.shouldSuppressAsCapture(SourceOrigin(own), own),
        ).isTrue()
    }

    @Test
    fun externalPackageIsNotSuppressed() {
        assertThat(
            SelfReminderFeedbackPolicy.shouldSuppressAsCapture(SourceOrigin("com.tencent.mm"), own),
        ).isFalse()
    }

    @Test
    fun ownPackageNotEligibleForNewMemory() {
        assertThat(
            SelfReminderFeedbackPolicy.isEligibleForNewMemory(SourceOrigin(own), own),
        ).isFalse()
        assertThat(
            SelfReminderFeedbackPolicy.isEligibleForNewMemory(SourceOrigin("com.android.mms"), own),
        ).isTrue()
    }

    @Test
    fun blankPackageNotSuppressed() {
        assertThat(
            SelfReminderFeedbackPolicy.shouldSuppressAsCapture(SourceOrigin(""), own),
        ).isFalse()
    }
}