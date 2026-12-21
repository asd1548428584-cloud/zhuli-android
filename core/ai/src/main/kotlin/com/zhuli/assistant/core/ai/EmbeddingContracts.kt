package com.zhuli.assistant.core.ai

import com.zhuli.assistant.core.privacy.egress.EgressRequestOptions

/**
 * 一次 embedding 请求（V1.4 §5.1 / §7.5 / A5）。
 *
 * - [inputs] 是待向量化的文本片段，顺序必须和响应向量一一对应；
 * - [baseUrl] 必须是调用方已校验的 Provider 基址（https，或回环 http 的本地 mock）；
 * - [egress] 默认无任何授权：未显式授权的请求会被 EgressGateway fail-closed 阻断（§6.4）。
 *   调用方必须传 purpose=EMBEDDING + 用户授权，embedding inputs 同样必须过网关。
 * - API Key 只在 [EmbeddingClient.embed] 调用时以参数传入，不属于请求对象、不进日志。
 */
data class EmbeddingRequest(
    val requestId: String,
    val providerId: String,
    val modelId: String,
    val baseUrl: String,
    val inputs: List<String>,
    /** 可选输出维度；与响应向量长度一致性由客户端校验。 */
    val dimensions: Int? = null,
    val timeoutMillis: Long = 60_000,
    val egress: EgressRequestOptions = EgressRequestOptions(),
)

/** 用量（OpenAI prompt_tokens/total_tokens 的子集）。 */
data class EmbeddingUsage(
    val promptTokens: Long,
    val totalTokens: Long,
)

/**
 * 解析后的 embedding 响应：[vectors] 的顺序与 [EmbeddingRequest.inputs] 对齐；
 * 每个向量非空、维度一致且元素均为有限数（NaN/Infinity 一律按 INVALID_RESPONSE 拒绝）。
 */
data class EmbeddingResponse(
    val vectors: List<FloatArray>,
    val usage: EmbeddingUsage? = null,
    val requestId: String,
)

/**
 * 云端 embedding 客户端契约（§5.1）。密钥只在调用时传入；不落请求对象、不进日志或数据库。
 */
interface EmbeddingClient {
    suspend fun embed(request: EmbeddingRequest, apiKey: String): EmbeddingResponse
}

/**
 * 向量空间（V1.4 §7.5）：不同 provider/model/version/dimension 的向量禁止混合计算；
 * 模型切换后必须走重建队列。[key] 是空间隔离的稳定标识，version 为空时按 "v1" 归一。
 */
data class EmbeddingSpace(
    val providerId: String,
    val modelId: String,
    val modelVersion: String? = null,
    val dimension: Int,
) {
    val key: String get() = embeddingSpaceKey(providerId, modelId, modelVersion, dimension)
}
