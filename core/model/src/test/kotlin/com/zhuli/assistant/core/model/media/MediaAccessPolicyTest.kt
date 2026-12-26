package com.zhuli.assistant.core.model.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaAccessPolicyTest {

    @Test
    fun imageWithPermissionIsReadable() {
        assertThat(MediaAccessPolicy.decide(MediaKind.IMAGE, readPermissionGranted = true, safAvailable = false))
            .isEqualTo(MediaAccessResult.READABLE)
    }

    @Test
    fun imageWithoutPermissionButSafIsReadable() {
        assertThat(MediaAccessPolicy.decide(MediaKind.IMAGE, readPermissionGranted = false, safAvailable = true))
            .isEqualTo(MediaAccessResult.READABLE)
    }

    @Test
    fun imageWithoutAnyAccessNeedsPermission() {
        assertThat(MediaAccessPolicy.decide(MediaKind.IMAGE, readPermissionGranted = false, safAvailable = false))
            .isEqualTo(MediaAccessResult.NEEDS_PERMISSION)
    }

    @Test
    fun documentWithSafIsReadable() {
        assertThat(MediaAccessPolicy.decide(MediaKind.DOCUMENT, readPermissionGranted = false, safAvailable = true))
            .isEqualTo(MediaAccessResult.READABLE)
    }

    @Test
    fun documentWithoutSafNeedsPermission() {
        assertThat(MediaAccessPolicy.decide(MediaKind.DOCUMENT, readPermissionGranted = true, safAvailable = false))
            .isEqualTo(MediaAccessResult.NEEDS_PERMISSION)
    }

    @Test
    fun rationaleIsNonEmptyChinesePerResult() {
        MediaAccessResult.values().forEach { result ->
            val text = MediaAccessPolicy.rationale(result)
            assertThat(text).isNotEmpty()
            assertThat(text).matches(".*[\\u4e00-\\u9fa5].*")
        }
    }
}