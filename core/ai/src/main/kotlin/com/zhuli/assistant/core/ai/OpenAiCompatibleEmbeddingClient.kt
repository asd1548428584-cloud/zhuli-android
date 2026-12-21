package com.zhuli.assistant.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import com.zhuli.assistant.core.privacy.egress.EgressAuditSummary
import com.zhuli.assistant.core.privacy.egress.EgressDecision
import com.zhuli.assistant.core.privacy.egress.EgressGateway
import com.zhuli.assistant.core.privacy.egress.OutboundRequest
import com.zhuli.assistant.core.privacy.egress.PayloadSchema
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
 * OpenAI-compatible Embeddings 客户端。
 *
 * A2 guarantees (V1.4 §6.4)：
 *  - 完整请求体先交给 [gateway]，只有网关放行的 sanitized payload 才会出网；
 *    不存在绕过网关的路径。
 *  - 阻断时先写审计（[auditHandler]）再抛 [ProviderException](PRIVACY_BLOCKED)，
 *    绝不发起网络请求；审计摘要不含正文或密钥。
 *  - API Key 只在构造 HTTP 头时注入，不进入请求体、日志或异常消息。
 *
 * 错误分类与 Chat 客户端一致（401/403→AUTH 不重试，429→RATE_LIMITED 带 Retry-After，
 * 5xx→SERVER 可重试，其他 4xx→BAD_REQUEST，IOException/超时→NETWORK/TIMEOUT，
 * 响应非 JSON/缺 data/向量非法→INVALID_RESPONSE）；异常不带响应体或密钥。
 */
class OpenAiCompatibleEmbeddingClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = false },
    private val gateway: EgressGateway = EgressGateway(),
    private val auditHandler: (EgressAuditSummary) -> Unit = {},
) : EmbeddingClient {

    override suspend fun embed(request: EmbeddingRequest, apiKey: String): EmbeddingResponse {
        requireValid(request)
        if (apiKey.isBlank()) throw ProviderException(ProviderErrorKind.AUTH, requestId = request.requestId)
        val body = gatedEmbeddingBody(request)
        val call = buildEmbeddingCall(request, apiKey, body)
        val response = awaitCall(call, request.requestId)
        return response.use { resp ->
            if (!resp.isSuccessful) throw httpError(resp, request.requestId)
            val remoteRequestId = responseRequestId(resp, request.requestId)
            val text = withContext(Dispatchers.IO) {
                resp.body?.string() ?: throw invalidResponse(remoteRequestId)
            }
            try {
                parseEmbeddingResponse(text, remoteRequestId, request.inputs.size)
            } catch (e: ProviderException) {
                throw e
            } catch (_: Exception) {
                throw invalidResponse(remoteRequestId)
            }
        }
    }

    /**
     * 唯一出网口：构造完整 JSON → EgressGateway → 返回真正要发送的（脱敏后）请求体。
     * 阻断时先写审计，再抛 [ProviderException]（PRIVACY_BLOCKED），绝不发起网络请求。
     */
    private fun gatedEmbeddingBody(request: EmbeddingRequest): String {
        val payloadJson = buildEmbeddingPayload(request)
        // Embedding 客户端只能发出 EMBEDDING 用途；即使调用方误配成其他已授权用途，
        // 也强制以 EMBEDDING 身份过网关（若 consent 不含 EMBEDDING 会被阻断）。
        val options = if (request.egress.purpose == com.zhuli.assistant.core.privacy.egress.EgressPurpose.EMBEDDING) {
            request.egress
        } else {
            request.egress.copy(purpose = com.zhuli.assistant.core.privacy.egress.EgressPurpose.EMBEDDING)
        }
        val outcome = gateway.evaluate(
            OutboundRequest(
                requestId = request.requestId,
                providerId = request.providerId,
                modelId = request.modelId,
                payloadJson = payloadJson,
                schema = PayloadSchema.OPENAI_EMBEDDINGS,
                options = options,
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

    /** 只发送网关白名单内的字段（model/input/dimensions），不发送未知字段。 */
    private fun buildEmbeddingPayload(request: EmbeddingRequest): String = buildJsonObject {
        put("model", request.modelId)
        put(
            "input",
            buildJsonArray {
                request.inputs.forEach { add(JsonPrimitive(it)) }
            },
        )
        request.dimensions?.let { put("dimensions", JsonPrimitive(it)) }
    }.toString()

    private fun buildEmbeddingCall(request: EmbeddingRequest, apiKey: String, bodyText: String): Call {
        val httpRequest = try {
            Request.Builder()
                .url("${request.baseUrl.trimEnd('/')}/embeddings")
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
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

    private fun parseEmbeddingResponse(body: String, requestId: String, expectedCount: Int): EmbeddingResponse {
        val root = json.parseToJsonElement(body).jsonObject
        val data = root["data"]?.jsonArray ?: throw invalidResponse(requestId)
        if (data.size != expectedCount) throw invalidResponse(requestId)
        val indexed = ArrayList<Pair<Int, FloatArray>>(data.size)
        var dimension = -1
        for ((position, item) in data.withIndex()) {
            val obj = runCatching { item.jsonObject }.getOrNull() ?: throw invalidResponse(requestId)
            val embedding = obj["embedding"]?.jsonArray ?: throw invalidResponse(requestId)
            if (embedding.isEmpty()) throw invalidResponse(requestId)
            val values = FloatArray(embedding.size)
            for (i in values.indices) {
                val value = (embedding[i] as? JsonPrimitive)?.doubleOrNull ?: throw invalidResponse(requestId)
                val finite = value.toFloat()
                if (!finite.isFinite()) throw invalidResponse(requestId)
                values[i] = finite
            }
            if (dimension == -1) dimension = values.size
            else if (dimension != values.size) throw invalidResponse(requestId)
            val index = (obj["index"] as? JsonPrimitive)?.intOrNull ?: position
            indexed.add(index to values)
        }
        indexed.sortBy { it.first }
        val vectors = indexed.map { it.second }
        val usage = root["usage"]?.let { runCatching { it.jsonObject }.getOrNull() }?.let { parseUsage(it) }
        return EmbeddingResponse(vectors = vectors, usage = usage, requestId = requestId)
    }

    private fun parseUsage(usage: JsonObject): EmbeddingUsage? {
        val prompt = usage["prompt_tokens"]?.let { it as? JsonPrimitive }?.longOrNull ?: return null
        val total = usage["total_tokens"]?.let { it as? JsonPrimitive }?.longOrNull ?: prompt
        if (prompt < 0 || total < 0) return null
        return EmbeddingUsage(prompt, total)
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

    private fun requireValid(request: EmbeddingRequest) {
        if (request.modelId.isBlank()) {
            throw ProviderException(ProviderErrorKind.BAD_REQUEST, requestId = request.requestId)
        }
        if (request.inputs.isEmpty() || request.inputs.size > MAX_INPUTS) {
            throw ProviderException(ProviderErrorKind.BAD_REQUEST, requestId = request.requestId)
        }
        for (input in request.inputs) {
            if (input.isBlank() || input.length > MAX_INPUT_CHARS) {
                throw ProviderException(ProviderErrorKind.BAD_REQUEST, requestId = request.requestId)
            }
        }
    }

    private companion object {
        const val MAX_INPUTS = 64
        const val MAX_INPUT_CHARS = 32_000
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
