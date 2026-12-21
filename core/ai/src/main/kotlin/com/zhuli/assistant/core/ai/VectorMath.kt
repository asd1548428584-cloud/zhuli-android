package com.zhuli.assistant.core.ai

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * 向量工具（V1.4 §7.5）：语义检索在限定候选集内的相似度计算。
 * 不同 embedding space（provider/model/version/dimension）的向量禁止混合计算，
 * 先按 scope、状态、敏感级、时间和类型过滤，再调用这里的纯函数排序。
 */

/**
 * 余弦相似度；维度不等、空向量、零向量或含非有限数（NaN/Infinity）时返回 null（无相似度信号）。
 * 结果限定在 [-1, 1]。
 */
fun cosineSimilarity(a: FloatArray, b: FloatArray): Float? {
    if (a.size != b.size || a.isEmpty()) return null
    var dot = 0f
    var normSquareA = 0f
    var normSquareB = 0f
    for (i in a.indices) {
        val x = a[i]
        val y = b[i]
        if (!x.isFinite() || !y.isFinite()) return null
        dot += x * y
        normSquareA += x * x
        normSquareB += y * y
    }
    val denominator = sqrt(normSquareA.toDouble()) * sqrt(normSquareB.toDouble())
    if (denominator == 0.0) return null
    val cos = (dot.toDouble() / denominator).toFloat()
    if (!cos.isFinite()) return null
    return cos.coerceIn(-1f, 1f)
}

/** L2 归一化；空向量、零向量或含非有限数时返回 null。 */
fun l2Normalize(a: FloatArray): FloatArray? {
    if (a.isEmpty()) return null
    var normSquare = 0f
    for (x in a) {
        if (!x.isFinite()) return null
        normSquare += x * x
    }
    val norm = sqrt(normSquare.toDouble()).toFloat()
    if (!norm.isFinite() || norm == 0f) return null
    return FloatArray(a.size) { a[it] / norm }
}

/**
 * 向量空间稳定 key（V1.4 §7.5 空间隔离）：version 为空按 "v1" 归一。
 * 不同 key 的向量不得比较；模型切换后走重建队列。
 */
fun embeddingSpaceKey(
    providerId: String,
    modelId: String,
    modelVersion: String?,
    dimension: Int,
): String = "$providerId|$modelId|${modelVersion ?: "v1"}|$dimension"

/** top-K 检索结果（id + 相似度）。 */
data class RankedEmbedding(
    val id: String,
    val score: Float,
)

/**
 * 按余弦相似度取前 k 个候选；相似度为 null（无信号）或低于 [minScore] 的候选被过滤，
 * 结果降序（同分按 id 稳定排序），最多 k 条。不含时间/状态过滤（由调用方先做）。
 */
fun topKByCosine(
    query: FloatArray,
    candidates: List<Pair<String, FloatArray>>,
    k: Int = 8,
    minScore: Float = 0.0f,
): List<Pair<String, Float>> {
    if (k <= 0) return emptyList()
    return candidates
        .mapNotNull { (id, vector) ->
            cosineSimilarity(query, vector)?.takeIf { it >= minScore }?.let { id to it }
        }
        .sortedWith(compareByDescending<Pair<String, Float>> { it.second }.thenBy { it.first })
        .take(k)
}

/** 本地 BLOB 编解码：小端 IEEE754 float32（§7.5 初版向量存储格式）。 */
object VectorBlobCodec {
    /** 编码为 4*len 字节的小端 float32；含非有限数抛 IllegalArgumentException。 */
    fun encode(vector: FloatArray): ByteArray {
        require(vector.all { it.isFinite() }) { "vector must contain only finite values" }
        val buffer = ByteBuffer.allocate(vector.size * SIZEOF_FLOAT).order(ByteOrder.LITTLE_ENDIAN)
        vector.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    /**
     * 解码；长度非 4 的倍数、为空、含非有限数或维度与 [expectedDimension] 不符时返回 null。
     */
    fun decode(bytes: ByteArray, expectedDimension: Int? = null): FloatArray? {
        if (bytes.isEmpty() || bytes.size % SIZEOF_FLOAT != 0) return null
        val count = bytes.size / SIZEOF_FLOAT
        if (expectedDimension != null && expectedDimension != count) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val values = FloatArray(count)
        for (i in values.indices) {
            val value = buffer.float
            if (!value.isFinite()) return null
            values[i] = value
        }
        return values
    }

    private const val SIZEOF_FLOAT = 4
}
