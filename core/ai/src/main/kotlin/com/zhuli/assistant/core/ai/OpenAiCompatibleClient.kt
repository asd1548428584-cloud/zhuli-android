package com.zhuli.assistant.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import com.zhuli.assistant.core.privacy.egress.EgressAuditSummary
import com.zhuli.assistant.core.privacy.egress.EgressConsent
import com.zhuli.assistant.core.privacy.egress.EgressDecision
import com.zhuli.assistant.core.privacy.egress.EgressGateway
import com.zhuli.assistant.core.privacy.egress.EgressPurpose
import com.zhuli.assistant.core.privacy.egress.OutboundRequest
import com.zhuli.assistant.core.privacy.egress.PayloadSchema
import com.zhuli.assistant.core.privacy.egress.EgressRequestOptions
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * OpenAI Chat Completions compatible client (chat, streaming, tool calls, models).
 *
 * A1 guarantees:
 *  - Auth header is injected here only; apiKey is never stored in ChatRequest or logged.
 *  - Errors are classified into fixed [ProviderErrorKind] values; raw response bodies / messages
 *    are never put into exceptions shown to the UI.
 *  - Streaming is cancelable: cancelling the Flow cancels the underlying HTTP call immediately.
 *
 * A2 guarantees (V1.4 §6.4):
 *  - Every complete/stream body is fully built, then forced through [gateway]; only the gateway's
 *    sanitized payload is ever sent. There is no path that bypasses the gateway.
 *  - Blocked requests throw [ProviderException] with [ProviderErrorKind.PRIVACY_BLOCKED] before any
 *    network I/O; audit summaries (no content) are reported via [auditHandler].
 *  - testConnection sends no user data: EMPTY_BODY schema with CONNECTION_TEST consent only.
 */
class OpenAiCompatibleClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = false },
    private val gateway: EgressGateway = EgressGateway(),
    private val auditHandler: (EgressAuditSummary) -> Unit = {},
) : ChatModelClient {

    override suspend fun complete(request: ChatRequest, apiKey: String): ChatResponse {
        val call = buildChatCall(request, apiKey, stream = false)
        val response = awaitCall(call, request.requestId)
        return response.use { resp ->
            if (!resp.isSuccessful) throw httpError(resp, request.requestId)
            val body = withContext(Dispatchers.IO) {
                resp.body?.string() ?: throw ProviderException(
                    ProviderErrorKind.INVALID_RESPONSE,
                    requestId = responseRequestId(resp, request.requestId),
                )
            }
            val remoteRequestId = responseRequestId(resp, request.requestId)
            try {
                parseComplete(body, remoteRequestId)
            } catch (e: ProviderException) {
                throw e
            } catch (_: Exception) {
                throw ProviderException(ProviderErrorKind.INVALID_RESPONSE, requestId = remoteRequestId)
            }
        }
    }

    override fun stream(request: ChatRequest, apiKey: String): Flow<ChatStreamEvent> = callbackFlow {
        val call: Call
        try {
            call = buildChatCall(request, apiKey, stream = true)
        } catch (e: ProviderException) {
            close(e)
            return@callbackFlow
        }
        val localRequestId = request.requestId
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (e is InterruptedIOException) {
                    close(mapIoException(e, localRequestId))
                } else if (call.isCanceled()) {
                    close(CancellationException("cancelled"))
                } else {
                    close(mapIoException(e, localRequestId))
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        close(httpError(resp, localRequestId))
                        return
                    }
                    val remoteRequestId = responseRequestId(resp, localRequestId)
                    val source = resp.body?.source()
                    if (source == null) {
                        close(ProviderException(ProviderErrorKind.INVALID_RESPONSE, requestId = remoteRequestId))
                        return
                    }
                    var sawData = false
                    var finishReason: String? = null
                    var usage: ChatUsage? = null
                    var sawDone = false
                    try {
                        while (!sawDone) {
                            val line = source.readUtf8Line() ?: break
                            val trimmed = line.trim()
                            if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                            if (trimmed.startsWith("event:") || trimmed.startsWith("id:") || trimmed.startsWith("retry:")) continue
                            if (!trimmed.startsWith("data:")) {
                                close(
                                    ProviderException(
                                        ProviderErrorKind.INVALID_RESPONSE,
                                        requestId = remoteRequestId,
                                    ),
                                )
                                return
                            }
                            val payload = trimmed.removePrefix("data:").trim()
                            if (payload == "[DONE]") {
                                sawDone = true
                                break
                            }
                            val chunk = try {
                                json.parseToJsonElement(payload).jsonObject
                            } catch (_: Exception) {
                                close(
                                    ProviderException(
                                        ProviderErrorKind.INVALID_RESPONSE,
                                        requestId = remoteRequestId,
                                    ),
                                )
                                return
                            }
                            sawData = true
                            val choices = chunk["choices"]?.let { element ->
                                runCatching { element.jsonArray }.getOrNull()
                            } ?: run {
                                close(
                                    ProviderException(
                                        ProviderErrorKind.INVALID_RESPONSE,
                                        requestId = remoteRequestId,
                                    ),
                                )
                                return
                            }
                            val first = choices.firstOrNull()?.let { runCatching { it.jsonObject }.getOrNull() }
                            if (first != null) {
                                val delta = first["delta"]?.let { runCatching { it.jsonObject }.getOrNull() }
                                val content = delta?.get("content")?.let { it as? JsonPrimitive }?.contentOrNull
                                if (!content.isNullOrEmpty()) {
                                    val sent = trySendBlocking(ChatStreamEvent.Delta(content))
                                    if (!sent.isSuccess) {
                                        call.cancel()
                                        return
                                    }
                                }
                                val toolCalls = delta?.get("tool_calls")?.let { runCatching { it.jsonArray }.getOrNull() }
                                toolCalls?.forEachIndexed { arrayIndex, element ->
                                    val tc = runCatching { element.jsonObject }.getOrNull() ?: return@forEachIndexed
                                    val index = tc["index"]?.let { it as? JsonPrimitive }?.intOrNull ?: arrayIndex
                                    val fn = tc["function"]?.let { runCatching { it.jsonObject }.getOrNull() }
                                    val sent = trySendBlocking(
                                        ChatStreamEvent.ToolCallDelta(
                                            index = index,
                                            id = tc["id"]?.let { it as? JsonPrimitive }?.contentOrNull,
                                            name = fn?.get("name")?.let { it as? JsonPrimitive }?.contentOrNull,
                                            argumentsDelta = fn?.get("arguments")?.let { it as? JsonPrimitive }?.contentOrNull,
                                        ),
                                    )
                                    if (!sent.isSuccess) {
                                        call.cancel()
                                        return
                                    }
                                }
                                first["finish_reason"]?.let { it as? JsonPrimitive }?.contentOrNull?.let {
                                    finishReason = it
                                }
                            }
                            chunk["usage"]?.let { runCatching { it.jsonObject }.getOrNull() }?.let {
                                usage = parseUsage(it) ?: usage
                            }
                        }
                    } catch (e: IOException) {
                        if (e is InterruptedIOException) {
                            close(mapIoException(e, remoteRequestId))
                        } else if (call.isCanceled()) {
                            close(CancellationException("cancelled"))
                        } else {
                            close(mapIoException(e, remoteRequestId))
                        }
                        return
                    } catch (_: Exception) {
                        close(ProviderException(ProviderErrorKind.INVALID_RESPONSE, requestId = remoteRequestId))
                        return
                    }
                    if (!sawData) {
                        close(ProviderException(ProviderErrorKind.INVALID_RESPONSE, requestId = remoteRequestId))
                        return
                    }
                    if (!sawDone && finishReason == null) {
                        close(ProviderException(ProviderErrorKind.INVALID_RESPONSE, requestId = remoteRequestId))
                        return
                    }
                    trySendBlocking(ChatStreamEvent.Completed(finishReason, usage))
                    close()
                }
            }
        })
        awaitClose { call.cancel() }
    }

    override suspend fun testConnection(config: ProviderConfig, apiKey: String): ConnectionTestResult {
        if (apiKey.isBlank()) {
            return ConnectionTestResult.Failure(ProviderException(ProviderErrorKind.AUTH))
        }
        val normalized = try {
            config.validated()
        } catch (e: ProviderConfigException) {
            return ConnectionTestResult.Failure(
                ProviderException(ProviderErrorKind.BAD_REQUEST, requestId = e.code),
            )
        }
        val gateBlock = try {
            gatedEmptyBody("${normalized.id}")
            null
        } catch (e: ProviderException) {
            e
        }
        if (gateBlock != null) {
            return ConnectionTestResult.Failure(gateBlock)
        }
        val request = try {
            Request.Builder()
                .url("${normalized.baseUrl}/models")
                .header("Authorization", "Bearer $apiKey")
                .header("Accept", "application/json")
                .get()
                .build()
        } catch (_: Exception) {
            return ConnectionTestResult.Failure(ProviderException(ProviderErrorKind.BAD_REQUEST))
        }
        return try {
            val response = awaitCall(httpClient.newCall(request), normalized.id)
            response.use { resp ->
                if (!resp.isSuccessful) {
                    return ConnectionTestResult.Failure(httpError(resp, normalized.id))
                }
                val body = withContext(Dispatchers.IO) { resp.body?.string().orEmpty() }
                val count = runCatching {
                    val root = json.parseToJsonElement(body).jsonObject
                    root["data"]?.jsonArray?.size
                }.getOrNull()
                if (count == null) {
                    ConnectionTestResult.Failure(
                        ProviderException(ProviderErrorKind.INVALID_RESPONSE, requestId = normalized.id),
                    )
                } else {
                    ConnectionTestResult.Success(count)
                }
            }
        } catch (e: ProviderException) {
            ConnectionTestResult.Failure(e)
        }
    }

    private fun buildChatCall(request: ChatRequest, apiKey: String, stream: Boolean): Call {
        if (apiKey.isBlank()) throw ProviderException(ProviderErrorKind.AUTH, requestId = request.requestId)
        val body = gatedChatBody(request, stream)
        return buildCallFromUrl(
            request = request,
            apiKey = apiKey,
            stream = stream,
            url = "${request.baseUrl.trimEnd('/')}/chat/completions",
            bodyText = body,
        )
    }

    /**
     * 唯一出网口：构造完整 JSON → EgressGateway → 返回真正要发送的（脱敏后）请求体。
     * 阻断时先写审计，再抛 [ProviderException]（PRIVACY_BLOCKED），绝不发起网络请求。
     */
    private fun gatedChatBody(request: ChatRequest, stream: Boolean): String {
        val payloadJson = buildChatRequestBody(request, stream)
        val outcome = gateway.evaluate(
            OutboundRequest(
                requestId = request.requestId,
                providerId = request.providerId,
                modelId = request.modelId,
                payloadJson = payloadJson,
                schema = PayloadSchema.OPENAI_CHAT_COMPLETIONS,
                options = request.egress,
            ),
        )
        auditHandler(outcome.audit)
        return when (outcome) {
            is EgressDecision.Allowed -> outcome.sanitizedPayloadJson
            is EgressDecision.Blocked -> throw ProviderException(
                ProviderErrorKind.PRIVACY_BLOCKED,
                requestId = request.requestId,
                egressBlockReason = outcome.code.name,
            )
        }
    }

    /** 连接测试：无用户数据，EMPTY_BODY + CONNECTION_TEST 授权。 */
    private fun gatedEmptyBody(requestId: String) {
        val outcome = gateway.evaluate(
            OutboundRequest(
                requestId = requestId,
                providerId = requestId,
                modelId = "",
                payloadJson = "{}",
                schema = PayloadSchema.EMPTY_BODY,
                options = EgressRequestOptions(
                    purpose = EgressPurpose.CONNECTION_TEST,
                    consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.CONNECTION_TEST)),
                ),
            ),
        )
        auditHandler(outcome.audit)
        if (outcome is EgressDecision.Blocked) {
            throw ProviderException(
                ProviderErrorKind.PRIVACY_BLOCKED,
                requestId = requestId,
                egressBlockReason = outcome.code.name,
            )
        }
    }

    private fun buildCallFromUrl(
        request: ChatRequest,
        apiKey: String,
        stream: Boolean,
        url: String,
        bodyText: String,
    ): Call {
        val httpRequest = try {
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .header("Accept", if (stream) "text/event-stream" else "application/json")
                .post(bodyText.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        } catch (_: Exception) {
            throw ProviderException(ProviderErrorKind.BAD_REQUEST, requestId = request.requestId)
        }
        val client = httpClient.newBuilder()
            .callTimeout(request.timeoutMillis.coerceIn(1_000, 10 * 60_000), TimeUnit.MILLISECONDS)
            .build()
        return client.newCall(httpRequest)
    }

    private fun buildChatRequestBody(request: ChatRequest, stream: Boolean): String {
        val root = buildJsonObject {
            put("model", request.modelId)
            put(
                "messages",
                buildJsonArray {
                    request.messages.forEach { add(messageToJson(it)) }
                },
            )
            put("temperature", JsonPrimitive(request.temperature))
            put("max_tokens", JsonPrimitive(request.maxOutputTokens))
            put("stream", JsonPrimitive(stream))
            if (stream) {
                put(
                    "stream_options",
                    buildJsonObject { put("include_usage", JsonPrimitive(true)) },
                )
            }
            if (request.tools.isNotEmpty()) {
                put(
                    "tools",
                    buildJsonArray {
                        request.tools.forEach { tool ->
                            add(
                                buildJsonObject {
                                    put("type", "function")
                                    put(
                                        "function",
                                        buildJsonObject {
                                            put("name", tool.name)
                                            put("description", tool.description)
                                            put(
                                                "parameters",
                                                runCatching { json.parseToJsonElement(tool.parametersJsonSchema) }
                                                    .getOrElse { JsonObject(emptyMap()) },
                                            )
                                        },
                                    )
                                },
                            )
                        }
                    },
                )
            }
        }
        return root.toString()
    }

    private fun messageToJson(message: ChatMessage): JsonObject = buildJsonObject {
        put("role", message.role.name.lowercase())
        if (message.role == ChatRole.ASSISTANT && message.toolCalls.isNotEmpty() && message.content.isEmpty()) {
            put("content", JsonNull)
        } else {
            put("content", message.content)
        }
        message.name?.let { put("name", it) }
        message.toolCallId?.let { put("tool_call_id", it) }
        if (message.toolCalls.isNotEmpty()) {
            put(
                "tool_calls",
                buildJsonArray {
                    message.toolCalls.forEach { call ->
                        add(
                            buildJsonObject {
                                put("id", call.id)
                                put("type", "function")
                                put(
                                    "function",
                                    buildJsonObject {
                                        put("name", call.name)
                                        put("arguments", call.argumentsJson)
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
    }

    private fun parseComplete(body: String, requestId: String): ChatResponse {
        val root = json.parseToJsonElement(body).jsonObject
        val choices = root["choices"]?.jsonArray ?: throw invalidResponse(requestId)
        val first = choices.firstOrNull()?.jsonObject ?: throw invalidResponse(requestId)
        val message = first["message"]?.jsonObject ?: throw invalidResponse(requestId)
        val content = message["content"]?.let { it as? JsonPrimitive }?.contentOrNull ?: ""
        val toolCalls = message["tool_calls"]?.let { element ->
            runCatching {
                element.jsonArray.mapNotNull { item ->
                    val obj = runCatching { item.jsonObject }.getOrNull() ?: return@mapNotNull null
                    val fn = obj["function"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: return@mapNotNull null
                    ToolCall(
                        id = obj["id"]?.let { it as? JsonPrimitive }?.contentOrNull.orEmpty(),
                        name = fn["name"]?.let { it as? JsonPrimitive }?.contentOrNull.orEmpty(),
                        argumentsJson = fn["arguments"]?.let { it as? JsonPrimitive }?.contentOrNull.orEmpty(),
                    )
                }
            }.getOrNull() ?: emptyList()
        } ?: emptyList()
        return ChatResponse(
            content = content,
            toolCalls = toolCalls,
            usage = root["usage"]?.let { runCatching { it.jsonObject }.getOrNull() }?.let { parseUsage(it) },
            finishReason = first["finish_reason"]?.let { it as? JsonPrimitive }?.contentOrNull,
            requestId = requestId,
        )
    }

    private fun parseUsage(usage: JsonObject): ChatUsage? {
        val input = usage["prompt_tokens"]?.let { it as? JsonPrimitive }?.longOrNull
            ?: usage["input_tokens"]?.let { it as? JsonPrimitive }?.longOrNull
            ?: return null
        val output = usage["completion_tokens"]?.let { it as? JsonPrimitive }?.longOrNull
            ?: usage["output_tokens"]?.let { it as? JsonPrimitive }?.longOrNull
            ?: 0L
        val total = usage["total_tokens"]?.let { it as? JsonPrimitive }?.longOrNull ?: (input + output)
        if (input < 0 || output < 0 || total < 0) return null
        return ChatUsage(input, output, total)
    }

    private fun invalidResponse(requestId: String) =
        ProviderException(ProviderErrorKind.INVALID_RESPONSE, requestId = requestId)

    private fun responseRequestId(response: Response, fallback: String): String =
        response.header("x-request-id")
            ?: response.header("request-id")
            ?: response.header("openai-request-id")
            ?: fallback

    private fun httpError(response: Response, fallbackRequestId: String): ProviderException {
        val status = response.code
        val kind = when {
            status == 401 || status == 403 -> ProviderErrorKind.AUTH
            status == 429 -> ProviderErrorKind.RATE_LIMITED
            status in 500..599 -> ProviderErrorKind.SERVER
            else -> ProviderErrorKind.BAD_REQUEST
        }
        val retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(0L, 3600L)
        return ProviderException(
            kind = kind,
            httpStatus = status,
            retryable = status == 408 || status == 429 || status in 500..599,
            retryAfterSeconds = retryAfter,
            requestId = responseRequestId(response, fallbackRequestId),
        )
    }

    private fun mapIoException(e: IOException, requestId: String): ProviderException {
        val kind = if (e is SocketTimeoutException || e is InterruptedIOException) {
            ProviderErrorKind.TIMEOUT
        } else {
            ProviderErrorKind.NETWORK
        }
        return ProviderException(
            kind = kind,
            retryable = true,
            requestId = requestId,
            cause = e,
        )
    }

    private suspend fun awaitCall(call: Call, requestId: String): Response =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (e is InterruptedIOException) {
                        continuation.resumeWithException(mapIoException(e, requestId))
                    } else if (call.isCanceled()) {
                        continuation.cancel()
                    } else {
                        continuation.resumeWithException(mapIoException(e, requestId))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response)
                }
            })
        }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
