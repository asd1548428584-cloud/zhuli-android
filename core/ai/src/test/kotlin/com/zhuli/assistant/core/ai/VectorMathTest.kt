package com.zhuli.assistant.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VectorMathTest {

    @Test
    fun cosineIdenticalVectorsIsOne() {
        val v = floatArrayOf(1f, 2f, 3f)
        assertThat(cosineSimilarity(v, v)!!).isWithin(1e-5f).of(1f)
    }

    @Test
    fun cosineOrthogonalVectorsIsZero() {
        assertThat(cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f))!!).isWithin(1e-6f).of(0f)
    }

    @Test
    fun cosineOppositeVectorsIsMinusOne() {
        assertThat(cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(-1f, 0f))!!).isWithin(1e-5f).of(-1f)
    }

    @Test
    fun cosineNormalizesMagnitude() {
        val a = floatArrayOf(1f, 0f)
        val b = floatArrayOf(10f, 0f)
        assertThat(cosineSimilarity(a, b)!!).isWithin(1e-6f).of(1f)
    }

    @Test
    fun cosineDimensionMismatchIsNull() {
        assertThat(cosineSimilarity(floatArrayOf(1f, 2f), floatArrayOf(1f))).isNull()
    }

    @Test
    fun cosineEmptyOrZeroVectorIsNull() {
        assertThat(cosineSimilarity(floatArrayOf(), floatArrayOf())).isNull()
        assertThat(cosineSimilarity(floatArrayOf(0f, 0f), floatArrayOf(1f, 1f))).isNull()
        assertThat(cosineSimilarity(floatArrayOf(1f, 1f), floatArrayOf(0f, 0f))).isNull()
    }

    @Test
    fun cosineNonFiniteIsNull() {
        assertThat(cosineSimilarity(floatArrayOf(Float.NaN, 1f), floatArrayOf(1f, 1f))).isNull()
        assertThat(cosineSimilarity(floatArrayOf(Float.POSITIVE_INFINITY, 1f), floatArrayOf(1f, 1f))).isNull()
        assertThat(cosineSimilarity(floatArrayOf(1f, 1f), floatArrayOf(Float.NEGATIVE_INFINITY, 1f))).isNull()
    }

    @Test
    fun l2NormalizeProducesUnitVectorAndRejectsDegenerate() {
        val normalized = l2Normalize(floatArrayOf(3f, 4f))
        assertThat(normalized).isNotNull()
        assertThat(normalized!!.size).isEqualTo(2)
        assertThat(normalized[0]).isWithin(1e-6f).of(0.6f)
        assertThat(normalized[1]).isWithin(1e-6f).of(0.8f)
        assertThat(l2Normalize(floatArrayOf(0f, 0f))).isNull()
        assertThat(l2Normalize(floatArrayOf())).isNull()
        assertThat(l2Normalize(floatArrayOf(1f, Float.NaN))).isNull()
    }

    @Test
    fun encodeDecodeRoundtrip() {
        val original = floatArrayOf(0.1f, -2.5f, 3.14159f, 1f, 0f, -0f)
        val decoded = VectorBlobCodec.decode(VectorBlobCodec.encode(original))
        assertThat(decoded).isNotNull()
        assertThat(decoded!!).isEqualTo(original)
    }

    @Test
    fun encodeProducesLittleEndianFloat32() {
        // 1.0f 的 IEEE754 小端字节序：00 00 80 3F。
        assertThat(VectorBlobCodec.encode(floatArrayOf(1f))).isEqualTo(byteArrayOf(0x00, 0x00, 0x80.toByte(), 0x3F))
        assertThat(VectorBlobCodec.encode(floatArrayOf(1f)).size).isEqualTo(4)
    }

    @Test
    fun encodeRejectsNonFinite() {
        assertThat(runCatching { VectorBlobCodec.encode(floatArrayOf(1f, Float.NaN)) }.exceptionOrNull())
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(runCatching { VectorBlobCodec.encode(floatArrayOf(Float.POSITIVE_INFINITY)) }.exceptionOrNull())
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun decodeRejectsInvalidInput() {
        // 长度非 4 的倍数。
        assertThat(VectorBlobCodec.decode(byteArrayOf(0x00, 0x00, 0x80.toByte()))).isNull()
        // 空字节。
        assertThat(VectorBlobCodec.decode(ByteArray(0))).isNull()
        // 维度不符。
        assertThat(VectorBlobCodec.decode(byteArrayOf(0x00, 0x00, 0x80.toByte(), 0x3F), expectedDimension = 2)).isNull()
        // 非有限数：IEEE754 NaN 小端字节 00 00 C0 7F。
        assertThat(VectorBlobCodec.decode(byteArrayOf(0x00, 0x00, 0xC0.toByte(), 0x7F))).isNull()
        // 合法且维度相符时正常解码。
        val decoded = VectorBlobCodec.decode(byteArrayOf(0x00, 0x00, 0x80.toByte(), 0x3F), expectedDimension = 1)
        assertThat(decoded).isNotNull()
        assertThat(decoded!!).isEqualTo(floatArrayOf(1f))
    }

    @Test
    fun embeddingSpaceKeyIsStableAndVersionNormalized() {
        assertThat(embeddingSpaceKey("prov-1", "model-a", "v2", 768)).isEqualTo("prov-1|model-a|v2|768")
        // version 为空按 "v1" 归一。
        assertThat(embeddingSpaceKey("prov-1", "model-a", null, 768)).isEqualTo("prov-1|model-a|v1|768")
        assertThat(embeddingSpaceKey("prov-1", "model-b", null, 768)).isNotEqualTo(
            embeddingSpaceKey("prov-1", "model-a", null, 768),
        )
    }

    @Test
    fun embeddingSpaceKeyOnDataClassMatchesFunction() {
        val space = EmbeddingSpace(providerId = "p", modelId = "m", modelVersion = "v9", dimension = 3)
        assertThat(space.key).isEqualTo(embeddingSpaceKey("p", "m", "v9", 3))
        assertThat(EmbeddingSpace(providerId = "p", modelId = "m", dimension = 3).key)
            .isEqualTo(embeddingSpaceKey("p", "m", null, 3))
    }

    @Test
    fun topKByCosineSortsDescendingAndRespectsMinScoreAndK() {
        val query = floatArrayOf(1f, 0f)
        val candidates = listOf(
            "zero" to floatArrayOf(0f, 1f),        // 相似度 0
            "high" to floatArrayOf(1f, 0.01f),     // 接近 1
            "mid" to floatArrayOf(0.7f, 0.7f),     // ≈ 0.707
            "low" to floatArrayOf(0.3f, 0.4f),     // 0.6
            "neg" to floatArrayOf(-1f, 0f),        // -1
        )
        val ranked = topKByCosine(query, candidates, k = 3, minScore = 0.5f)
        assertThat(ranked.map { it.first }).containsExactly("high", "mid", "low").inOrder()
        assertThat(ranked[0].second).isWithin(1e-4f).of(1f)

        // k 边界：k 大于候选数时全返回（minScore 过滤后）。
        val all = topKByCosine(query, candidates, k = 99)
        assertThat(all).hasSize(4) // high/mid/low/zero（neg 被 minScore=0 过滤? -1 < 0 被过滤）
        assertThat(all.first().first).isEqualTo("high")

        // minScore 过滤。
        assertThat(topKByCosine(query, candidates, k = 8, minScore = 0.9f).map { it.first })
            .containsExactly("high")
    }

    @Test
    fun topKByCosineFiltersNullSimilarityAndZeroK() {
        val query = floatArrayOf(1f, 0f)
        // 零向量候选 → cosine 为 null → 过滤。
        val ranked = topKByCosine(query, listOf("zero" to floatArrayOf(0f, 0f), "hit" to floatArrayOf(1f, 0f)))
        assertThat(ranked.map { it.first }).containsExactly("hit")

        assertThat(topKByCosine(query, listOf("hit" to floatArrayOf(1f, 0f)), k = 0)).isEmpty()
        assertThat(topKByCosine(floatArrayOf(1f, 0f), emptyList())).isEmpty()
    }

    @Test
    fun rankedEmbeddingHoldsIdAndScore() {
        val ranked = RankedEmbedding(id = "m1", score = 0.9f)
        assertThat(ranked.id).isEqualTo("m1")
        assertThat(ranked.score).isEqualTo(0.9f)
    }
}
