package com.zhuli.assistant.core.ai

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.privacy.egress.EgressAuditSummary
import com.zhuli.assistant.core.privacy.egress.EgressConsent
import com.zhuli.assistant.core.privacy.egress.EgressGateway
import com.zhuli.assistant.core.privacy.egress.EgressPurpose
import com.zhuli.assistant.core.privacy.egress.EgressRequestOptions
import com.zhuli.assistant.core.privacy.egress.PayloadSchema
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test

class EmbeddingClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OpenAiCompatibleEmbeddingClient
    private val audits = mutableListOf<EgressAuditSummary>()
    private val apiKey = "unit-test-api-key"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OpenAiCompatibleEmbeddingClient(
            gateway = EgressGateway(),
            auditHandler = { audits += it },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun request(
        inputs: List<String> = listOf("你好"),
        dimensions: Int? = null,
        timeoutMillis: Long = 20_000,
        egress: EgressRequestOptions = EgressRequestOptions(
            purpose = EgressPurpose.EMBEDDING,
            consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.EMBEDDING)),
            dataClass = DataClass.D2_SENSITIVE_PERSONAL,
        ),
    ) = EmbeddingRequest(
        requestId = "local-embed-1",
        providerId = "default",
        modelId = "example-embed-model",
        baseUrl = server.url("/v1").toString().trimEnd('/'),
        inputs = inputs,
        dimensions = dimensions,
        timeoutMillis = timeoutMillis,
        egress = egress,
    )

    private fun embeddingResponse(vararg vectors: List<Double>, status: Int = 200): MockResponse =
        MockResponse()
            .setResponseCode(status)
            .setHeader("Content-Type", "application/json")
            .setHeader("x-request-id", "provider-req-7")
            .setBody(
                buildString {
                    append("{\"object\":\"list\",\"data\":[")
                    vectors.forEachIndexed { i, values ->
                        if (i > 0) append(',')
                        append("{\"object\":\"embedding\",\"index\":$i,\"embedding\":[")
                        values.forEachIndexed { j, v -> if (j > 0) append(','); append(v) }
                        append("]}")
                    }
                    append("],\"usage\":{\"prompt_tokens\":5,\"total_tokens\":5}}")
                },
            )

    @Test
    fun embedSendsAuthenticatedRequestAndParsesVectorsUsageAndRequestId() = runBlocking {
        server.enqueue(embeddingResponse(listOf(0.1, 0.2, 0.3), listOf(0.4, 0.5, 0.6)))
        val response = client.embed(request(inputs = listOf("第一句", "第二句"), dimensions = 1536), apiKey)

        assertThat(response.vectors.map { it.toList() }).containsExactly(
            listOf(0.1f, 0.2f, 0.3f),
            listOf(0.4f, 0.5f, 0.6f),
        ).inOrder()
        assertThat(response.usage).isEqualTo(EmbeddingUsage(promptTokens = 5, totalTokens = 5))
        assertThat(response.requestId).isEqualTo("provider-req-7")

        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/v1/embeddings")
        assertThat(recorded.getHeader("Authorization")).isEqualTo("Bearer $apiKey")
        assertThat(recorded.getHeader("Content-Type")).startsWith("application/json")
        val body = recorded.body.readUtf8()
        assertThat(body).contains("\"model\":\"example-embed-model\"")
        assertThat(body).contains("\"input\":[\"第一句\",\"第二句\"]")
        assertThat(body).contains("\"dimensions\":1536")

        val audit = audits.last()
        assertThat(audit.allowed).isTrue()
        assertThat(audit.purpose).isEqualTo(EgressPurpose.EMBEDDING)
        assertThat(audit.schema).isEqualTo(PayloadSchema.OPENAI_EMBEDDINGS)
        assertThat(audit.scannedStringFields).isGreaterThan(0)
    }

    @Test
    fun embedReordersVectorsByIndexField() = runBlocking {
        // 服务端乱序返回（index 1 在前），客户端按 index 重排回 inputs 顺序。
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                """{"data":[
                    {"index":1,"embedding":[0.4,0.5]},
                    {"index":0,"embedding":[0.1,0.2]}
                  ],"usage":{"prompt_tokens":2,"total_tokens":2}}""",
            ),
        )
        val response = client.embed(request(inputs = listOf("甲", "乙")), apiKey)
        assertThat(response.vectors.map { it.toList() }).containsExactly(
            listOf(0.1f, 0.2f),
            listOf(0.4f, 0.5f),
        ).inOrder()
    }

    @Test
    fun phoneNumberInInputIsRedactedBeforeSending() = runBlocking {
        val phone = "138" + "0013" + "8000"
        server.enqueue(embeddingResponse(listOf(0.1, 0.2)))
        val response = client.embed(request(inputs = listOf("我的手机号是$phone，请记住")), apiKey)

        assertThat(response.vectors.map { it.toList() }).isEqualTo(listOf(listOf(0.1f, 0.2f)))

        val body = server.takeRequest().body.readUtf8()
        assertThat(body).doesNotContain(phone)
        assertThat(body).contains("[手机号]")

        val audit = audits.last()
        assertThat(audit.allowed).isTrue()
        assertThat(audit.redactedStringFields).isGreaterThan(0)
        assertThat(audit.toString()).doesNotContain(phone)
    }

    @Test
    fun hardRedlineApiKeyBlocksBeforeNetwork() = runBlocking {
        // 字符串拼接避免 pre-commit 秘密扫描误报；这不是真实密钥。
        val fakeApiKey = "sk-" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4"
        val error = runCatching {
            client.embed(request(inputs = listOf("帮我保存这个配置 $fakeApiKey")), apiKey)
        }.exceptionOrNull()

        assertThat(error).isInstanceOf(ProviderException::class.java)
        val providerError = error as ProviderException
        assertThat(providerError.kind).isEqualTo(ProviderErrorKind.PRIVACY_BLOCKED)
        assertThat(providerError.egressBlockReason).isEqualTo("HARD_REDLINE_DETECTED")
        assertThat(server.requestCount).isEqualTo(0)

        val audit = audits.last()
        assertThat(audit.allowed).isFalse()
        assertThat(audit.blockedReason).isEqualTo("HARD_REDLINE_DETECTED")
        assertThat(audit.toString()).doesNotContain(fakeApiKey)
    }

    @Test
    fun defaultEgressWithoutConsentIsFailClosed() = runBlocking {
        // 旧调用方式（不传 egress）必须被网关阻断，不能绕过。
        val legacy = EmbeddingRequest(
            requestId = "legacy-embed-1",
            providerId = "default",
            modelId = "example-embed-model",
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            inputs = listOf("你好"),
        )
        val error = runCatching { client.embed(legacy, apiKey) }.exceptionOrNull()
        assertThat((error as ProviderException).kind).isEqualTo(ProviderErrorKind.PRIVACY_BLOCKED)
        assertThat((error as ProviderException).egressBlockReason).isEqualTo("CONSENT_MISSING")
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(audits.last().blockedReason).isEqualTo("CONSENT_MISSING")
    }

    @Test
    fun unauthorizedPurposeIsBlockedBeforeNetwork() = runBlocking {
        val error = runCatching {
            client.embed(
                request(
                    egress = EgressRequestOptions(
                        purpose = EgressPurpose.CHAT,
                        consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.CHAT)),
                    ),
                ),
                apiKey,
            )
        }.exceptionOrNull()

        assertThat((error as ProviderException).kind).isEqualTo(ProviderErrorKind.PRIVACY_BLOCKED)
        assertThat((error as ProviderException).egressBlockReason).isEqualTo("PURPOSE_NOT_ALLOWED")
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(audits.last().blockedReason).isEqualTo("PURPOSE_NOT_ALLOWED")
    }

    @Test
    fun authRateLimitServerAndBadRequestErrorsAreClassified() = runBlocking {
        for (case in listOf(
            ErrorCase(MockResponse().setResponseCode(401).setBody("no"), ProviderErrorKind.AUTH, false, null),
            ErrorCase(MockResponse().setResponseCode(403).setBody("no"), ProviderErrorKind.AUTH, false, null),
            ErrorCase(
                MockResponse().setResponseCode(429).setHeader("Retry-After", "7").setBody("slow"),
                ProviderErrorKind.RATE_LIMITED,
                true,
                7L,
            ),
            ErrorCase(MockResponse().setResponseCode(503).setBody("oops"), ProviderErrorKind.SERVER, true, null),
            ErrorCase(MockResponse().setResponseCode(400).setBody("bad"), ProviderErrorKind.BAD_REQUEST, false, null),
        )) {
            server.enqueue(case.response)
            val error = runCatching { client.embed(request(), apiKey) }.exceptionOrNull()
            assertThat(error).isInstanceOf(ProviderException::class.java)
            val providerError = error as ProviderException
            assertThat(providerError.kind).isEqualTo(case.expected)
            assertThat(providerError.retryable).isEqualTo(case.retryable)
            if (case.retryAfter != null) assertThat(providerError.retryAfterSeconds).isEqualTo(case.retryAfter)
        }
    }

    private data class ErrorCase(
        val response: MockResponse,
        val expected: ProviderErrorKind,
        val retryable: Boolean,
        val retryAfter: Long?,
    )

    @Test
    fun malformedMissingAndInconsistentResponsesAreInvalidResponse() = runBlocking {
        // 非 JSON。
        server.enqueue(MockResponse().setResponseCode(200).setBody("{not json"))
        assertThat((runCatching { client.embed(request(), apiKey) }.exceptionOrNull() as ProviderException)
            .kind).isEqualTo(ProviderErrorKind.INVALID_RESPONSE)

        // 缺 data。
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"object":"list"}"""))
        assertThat((runCatching { client.embed(request(), apiKey) }.exceptionOrNull() as ProviderException)
            .kind).isEqualTo(ProviderErrorKind.INVALID_RESPONSE)

        // 向量数不匹配。
        server.enqueue(embeddingResponse(listOf(0.1, 0.2)))
        assertThat((runCatching { client.embed(request(inputs = listOf("一", "二")), apiKey) }
            .exceptionOrNull() as ProviderException).kind).isEqualTo(ProviderErrorKind.INVALID_RESPONSE)

        // 维度不一致。
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":[{"embedding":[0.1,0.2]},{"embedding":[0.3]}]}""",
            ),
        )
        assertThat((runCatching { client.embed(request(), apiKey) }.exceptionOrNull() as ProviderException)
            .kind).isEqualTo(ProviderErrorKind.INVALID_RESPONSE)

        // embedding 非数字。
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":[{"embedding":["abc"]}]}""",
            ),
        )
        assertThat((runCatching { client.embed(request(), apiKey) }.exceptionOrNull() as ProviderException)
            .kind).isEqualTo(ProviderErrorKind.INVALID_RESPONSE)

        // 非有限数（溢出为 Infinity）。
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":[{"embedding":[1e999]}]}""",
            ),
        )
        assertThat((runCatching { client.embed(request(), apiKey) }.exceptionOrNull() as ProviderException)
            .kind).isEqualTo(ProviderErrorKind.INVALID_RESPONSE)
    }

    @Test
    fun blankApiKeyFailsBeforeNetwork() = runBlocking {
        val error = runCatching { client.embed(request(), "  ") }.exceptionOrNull()
        assertThat((error as ProviderException).kind).isEqualTo(ProviderErrorKind.AUTH)
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun invalidInputsAreRejectedBeforeNetwork() = runBlocking {
        // 空 inputs。
        assertThat((runCatching { client.embed(request(inputs = emptyList()), apiKey) }
            .exceptionOrNull() as ProviderException).kind).isEqualTo(ProviderErrorKind.BAD_REQUEST)
        // 超过 64 条。
        assertThat((runCatching {
            client.embed(request(inputs = List(65) { "x" }), apiKey)
        }.exceptionOrNull() as ProviderException).kind).isEqualTo(ProviderErrorKind.BAD_REQUEST)
        // 空白片段。
        assertThat((runCatching { client.embed(request(inputs = listOf("  ")), apiKey) }
            .exceptionOrNull() as ProviderException).kind).isEqualTo(ProviderErrorKind.BAD_REQUEST)
        // 超长片段。
        assertThat((runCatching {
            client.embed(request(inputs = listOf("x".repeat(32_001))), apiKey)
        }.exceptionOrNull() as ProviderException).kind).isEqualTo(ProviderErrorKind.BAD_REQUEST)

        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun timeoutAndNetworkFailureAreClassified() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val timeout = runCatching { client.embed(request(timeoutMillis = 1_000), apiKey) }.exceptionOrNull()
        assertThat((timeout as ProviderException).kind).isEqualTo(ProviderErrorKind.TIMEOUT)

        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val network = runCatching { client.embed(request(), apiKey) }.exceptionOrNull()
        assertThat((network as ProviderException).kind).isEqualTo(ProviderErrorKind.NETWORK)
        assertThat(network.retryable).isTrue()
    }

    @Test
    fun apiKeyNeverAppearsInRequestBodyOrAudit() = runBlocking {
        server.enqueue(embeddingResponse(listOf(0.1, 0.2)))
        client.embed(request(), apiKey)

        val body = server.takeRequest().body.readUtf8()
        assertThat(body).doesNotContain(apiKey)
        assertThat(audits.last().toString()).doesNotContain(apiKey)
    }
}
