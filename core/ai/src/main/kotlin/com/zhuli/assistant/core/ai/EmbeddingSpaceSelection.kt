package com.zhuli.assistant.core.ai

/** 已存储 embedding space key 的解析结果。 */
data class EmbeddingSpaceCoordinates(
    val providerId: String,
    val modelId: String,
    val modelVersion: String,
    val dimension: Int,
    val key: String,
)

/**
 * P4：确定性 Embedding 空间选择（纯函数）。
 *
 * 存储 key 格式来自 [embeddingSpaceKey]：`providerId|modelId|version|dimension`。
 * 只允许选择当前 active Provider + 当前 embedding 模型对应的空间；不同 provider/model 的旧向量
 * 即使还在库里也不会参与本次查询或相似度计算，避免跨空间混算。
 */
object EmbeddingSpaceSelection {
    fun parse(key: String): EmbeddingSpaceCoordinates? {
        val parts = key.split('|')
        if (parts.size != 4) return null
        val providerId = parts[0]
        val modelId = parts[1]
        val modelVersion = parts[2]
        val dimension = parts[3].toIntOrNull()
        if (providerId.isBlank() || modelId.isBlank() || modelVersion.isBlank()) return null
        if (dimension == null || dimension <= 0) return null
        return EmbeddingSpaceCoordinates(providerId, modelId, modelVersion, dimension, key)
    }

    /**
     * @param supportBySpace 每个已存 space 中可用的 ACTIVE 事实向量数量。
     * @return 匹配 providerId + modelId 的空间 key；无匹配返回 null（调用方降级关键词检索）。
     *
     * 同模型可有多个版本/维度时按确定性顺序选择：
     * 1) 可用向量数更多；2) 合法版本优先 v1（历史默认空间）；3) 维度更大；4) key 字典序。
     */
    fun select(
        supportBySpace: Map<String, Int>,
        providerId: String,
        modelId: String,
    ): String? {
        if (providerId.isBlank() || modelId.isBlank()) return null
        return supportBySpace.asSequence()
            .mapNotNull { (key, support) ->
                val parsed = parse(key) ?: return@mapNotNull null
                if (parsed.providerId != providerId || parsed.modelId != modelId) return@mapNotNull null
                if (support <= 0) return@mapNotNull null
                Triple(parsed, support, key)
            }
            .sortedWith(
                compareByDescending<Triple<EmbeddingSpaceCoordinates, Int, String>> { it.second }
                    .thenBy { if (it.first.modelVersion == "v1") 0 else 1 }
                    .thenByDescending { it.first.dimension }
                    .thenBy { it.third },
            )
            .firstOrNull()
            ?.third
    }
}
