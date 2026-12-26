package com.zhuli.assistant.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EmbeddingSpaceSelectionTest {
    @Test
    fun parsesAndRejectsMalformedSpaceKeys() {
        val key = embeddingSpaceKey("openai", "text-embedding-3-small", null, 1536)
        val parsed = EmbeddingSpaceSelection.parse(key)
        assertThat(parsed).isNotNull()
        assertThat(parsed!!.providerId).isEqualTo("openai")
        assertThat(parsed.modelId).isEqualTo("text-embedding-3-small")
        assertThat(parsed.modelVersion).isEqualTo("v1")
        assertThat(parsed.dimension).isEqualTo(1536)
        assertThat(EmbeddingSpaceSelection.parse("bad")).isNull()
        assertThat(EmbeddingSpaceSelection.parse("p|m|v1|0")).isNull()
        assertThat(EmbeddingSpaceSelection.parse("p|m|v1|abc")).isNull()
        assertThat(EmbeddingSpaceSelection.parse("|m|v1|1536")).isNull()
    }

    @Test
    fun onlyCurrentProviderAndModelSpacesAreEligible() {
        val oldModel = embeddingSpaceKey("p1", "old-embed", null, 1536)
        val otherProvider = embeddingSpaceKey("p2", "new-embed", null, 1536)
        val current = embeddingSpaceKey("p1", "new-embed", null, 3072)
        val support = mapOf(oldModel to 100, otherProvider to 100, current to 1)
        assertThat(EmbeddingSpaceSelection.select(support, "p1", "new-embed")).isEqualTo(current)
        assertThat(EmbeddingSpaceSelection.select(support, "p1", "missing-model")).isNull()
        assertThat(EmbeddingSpaceSelection.select(emptyMap(), "p1", "new-embed")).isNull()
    }

    @Test
    fun zeroSupportSpaceIsIgnored() {
        val only = embeddingSpaceKey("p1", "embed", null, 1536)
        assertThat(EmbeddingSpaceSelection.select(mapOf(only to 0), "p1", "embed")).isNull()
    }

    @Test
    fun moreSupportedSpaceWinsDeterministically() {
        val small = embeddingSpaceKey("p1", "embed", null, 768)
        val large = embeddingSpaceKey("p1", "embed", null, 1536)
        assertThat(EmbeddingSpaceSelection.select(mapOf(small to 2, large to 5), "p1", "embed"))
            .isEqualTo(large)
        assertThat(EmbeddingSpaceSelection.select(mapOf(small to 7, large to 2), "p1", "embed"))
            .isEqualTo(small)
    }

    @Test
    fun equalSupportPrefersV1ThenLargerDimensionThenLexicalKey() {
        val v2 = embeddingSpaceKey("p1", "embed", "v2", 3072)
        val v1 = embeddingSpaceKey("p1", "embed", null, 1536)
        assertThat(EmbeddingSpaceSelection.select(mapOf(v2 to 3, v1 to 3), "p1", "embed")).isEqualTo(v1)

        val d768 = embeddingSpaceKey("p1", "embed", null, 768)
        val d1536 = embeddingSpaceKey("p1", "embed", null, 1536)
        assertThat(EmbeddingSpaceSelection.select(mapOf(d768 to 3, d1536 to 3), "p1", "embed")).isEqualTo(d1536)

        val vA = embeddingSpaceKey("p1", "embed", "v2", 1536)
        val vB = embeddingSpaceKey("p1", "embed", "v3", 1536)
        assertThat(EmbeddingSpaceSelection.select(mapOf(vB to 3, vA to 3), "p1", "embed"))
            .isEqualTo(vA)
    }
}
