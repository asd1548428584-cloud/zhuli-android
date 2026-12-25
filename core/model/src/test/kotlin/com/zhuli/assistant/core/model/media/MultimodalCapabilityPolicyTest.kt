package com.zhuli.assistant.core.model.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MultimodalCapabilityPolicyTest {

    @Test
    fun classifiesCommonMimeTypes() {
        assertThat(MultimodalCapabilityPolicy.classify("image/png")).isEqualTo(MediaKind.IMAGE)
        assertThat(MultimodalCapabilityPolicy.classify("video/mp4")).isEqualTo(MediaKind.VIDEO)
        assertThat(MultimodalCapabilityPolicy.classify("audio/mpeg")).isEqualTo(MediaKind.AUDIO)
        assertThat(MultimodalCapabilityPolicy.classify("application/pdf")).isEqualTo(MediaKind.DOCUMENT)
        assertThat(MultimodalCapabilityPolicy.classify("text/plain")).isEqualTo(MediaKind.DOCUMENT)
    }

    @Test
    fun unknownOrNullReturnsNull() {
        assertThat(MultimodalCapabilityPolicy.classify(null)).isNull()
        assertThat(MultimodalCapabilityPolicy.classify("")).isNull()
        assertThat(MultimodalCapabilityPolicy.classify("application/octet-stream")).isNull()
    }

    @Test
    fun supportDependsOnCapabilitySet() {
        val supported = setOf(MediaKind.IMAGE, MediaKind.DOCUMENT)
        assertThat(MultimodalCapabilityPolicy.isSupported(MediaKind.IMAGE, supported)).isTrue()
        assertThat(MultimodalCapabilityPolicy.isSupported(MediaKind.VIDEO, supported)).isFalse()
    }

    @Test
    fun unsupportedMessageIsExplicit() {
        assertThat(MultimodalCapabilityPolicy.unsupportedMessage(MediaKind.AUDIO)).contains("暂不支持")
    }
}