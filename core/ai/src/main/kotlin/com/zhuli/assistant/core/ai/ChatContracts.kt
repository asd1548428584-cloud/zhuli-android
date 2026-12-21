package com.zhuli.assistant.core.ai

import kotlinx.coroutines.flow.Flow

enum class ChatRole { SYSTEM, USER, ASSISTANT, TOOL }

data class ToolCall(
    val id: String,
    val name: String,
    /** JSON object text, never interpreted as code by the host. */
    val argumentsJson: String,
)

data class ChatMessage(
    val role: ChatRole,
    val content: String,
    val name: String? = null,
    val toolCallId: String? = null,
    val toolCalls: List<ToolCall> = emptyList(),
)

data class ToolDefinition(
    val name: String,
    val description: String,
    /** JSON Schema object as JSON text. */
    val parametersJsonSchema: String,
)

data class ChatUsage(
    val inputTokens: Long,
    val outputTokens: Long,
    val totalTokens: Long,
)

data class ChatRequest(
    val requestId: String,
    val providerId: String,
    val modelId: String,
    /** Already validated provider base URL (https, or loopback http in local mock tests). */
    val baseUrl: String,
    val messages: List<ChatMessage>,
    val tools: List<ToolDefinition> = emptyList(),
    val temperature: Double = 0.7,
    val maxOutputTokens: Int = 1024,
    val timeoutMillis: Long = 60_000,
    val purpose: String = "CHAT",
)

data class ChatResponse(
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val usage: ChatUsage? = null,
    val finishReason: String? = null,
    val requestId: String? = null,
)

sealed interface ChatStreamEvent {
    data class Delta(val text: String) : ChatStreamEvent

    data class ToolCallDelta(
        val index: Int,
        val id: String?,
        val name: String?,
        val argumentsDelta: String?,
    ) : ChatStreamEvent

    data class Completed(val finishReason: String?, val usage: ChatUsage?) : ChatStreamEvent
}

enum class ProviderErrorKind {
    AUTH,
    BAD_REQUEST,
    RATE_LIMITED,
    SERVER,
    TIMEOUT,
    NETWORK,
    INVALID_RESPONSE,
    CANCELLED,
}

class ProviderException(
    val kind: ProviderErrorKind,
    val httpStatus: Int? = null,
    val retryable: Boolean = false,
    val retryAfterSeconds: Long? = null,
    val requestId: String? = null,
    cause: Throwable? = null,
) : Exception(kind.name, cause)

sealed interface ConnectionTestResult {
    data class Success(val modelCount: Int?) : ConnectionTestResult
    data class Failure(val error: ProviderException) : ConnectionTestResult
}

/**
 * 云端模型客户端契约。密钥只在调用时以参数传入，不属于请求对象、不进入日志或数据库。
 */
interface ChatModelClient {
    suspend fun complete(request: ChatRequest, apiKey: String): ChatResponse

    fun stream(request: ChatRequest, apiKey: String): Flow<ChatStreamEvent>

    suspend fun testConnection(config: ProviderConfig, apiKey: String): ConnectionTestResult
}
