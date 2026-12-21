package com.zhuli.assistant.core.ai

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.privacy.egress.EgressAuditSummary
import com.zhuli.assistant.core.privacy.egress.EgressConsent
import com.zhuli.assistant.core.privacy.egress.EgressGateway
import com.zhuli.assistant.core.privacy.egress.EgressPurpose
import com.zhuli.assistant.core.privacy.egress.EgressRequestOptions
import com.zhuli.assistant.core.privacy.egress.OutboundAttachment
import com.zhuli.assistant.core.privacy.egress.PayloadSchema
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class OpenAiCompatibleClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OpenAiCompatibleClient
    private val audits = mutableListOf<EgressAuditSummary>()
    private val apiKey = "unit-test-api-key"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OpenAiCompatibleClient(
            gateway = EgressGateway(),
            auditHandler = { audits += it },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun request(
        messages: List<ChatMessage> = listOf(ChatMessage(ChatRole.USER, "你好")),
        tools: List<ToolDefinition> = emptyList(),
        timeoutMillis: Long = 20_000,
        egress: EgressRequestOptions = EgressRequestOptions(
            purpose = EgressPurpose.CHAT,
            consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.CHAT)),
            dataClass = DataClass.D2_SENSITIVE_PERSONAL,
        ),
    ) = ChatRequest(
        requestId = "local-req-1",
        providerId = "default",
        modelId = "example-model",
        baseUrl = server.url("/v1").toString().trimEnd('/'),
        messages = messages,
        tools = tools,
        timeoutMillis = timeoutMillis,
        egress = egress,
    )

    private fun jsonResponse(content: String, status: Int = 200) = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setHeader("x-request-id", "provider-req-99")
        .setBody(
            """{"id":"chatcmpl-1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"$content"},"finish_reason":"stop"}],"usage":{"prompt_tokens":11,"completion_tokens":7,"total_tokens":18}}""",
        )

    @Test
    fun completeSendsAuthenticatedRequestAndParsesContentUsageAndRequestId() = runBlocking {
        server.enqueue(jsonResponse("你好，我是 zhuli。"))
        val tools = listOf(
            ToolDefinition(
                name = "get_weather",
                description = "查询天气",
                parametersJsonSchema = """{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}""",
            ),
        )
        val response = client.complete(
            request(
                messages = listOf(
                    ChatMessage(ChatRole.SYSTEM, "你是助理"),
                    ChatMessage(ChatRole.USER, "今天怎么样？"),
                ),
                tools = tools,
            ),
            apiKey,
        )
        assertThat(response.content).isEqualTo("你好，我是 zhuli。")
        assertThat(response.usage).isEqualTo(ChatUsage(11, 7, 18))
        assertThat(response.finishReason).isEqualTo("stop")
        assertThat(response.requestId).isEqualTo("provider-req-99")

        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/v1/chat/completions")
        assertThat(recorded.getHeader("Authorization")).isEqualTo("Bearer $apiKey")
        assertThat(recorded.getHeader("Content-Type")).startsWith("application/json")
        val body = recorded.body.readUtf8()
        assertThat(body).contains("\"model\":\"example-model\"")
        assertThat(body).contains("\"stream\":false")
        assertThat(body).contains("\"role\":\"system\"")
        assertThat(body).contains("\"tools\"")
        assertThat(body).contains("\"get_weather\"")
        assertThat(body).contains("\"required\":[\"city\"]")
        assertThat(audits.last().allowed).isTrue()
    }

    @Test
    fun completeParsesToolCalls() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"get_weather","arguments":"{\"city\":\"北京\"}"}}]},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":20,"completion_tokens":5,"total_tokens":25}}""",
            ),
        )
        val response = client.complete(request(), apiKey)
        assertThat(response.content).isEmpty()
        assertThat(response.toolCalls).containsExactly(
            ToolCall(id = "call_1", name = "get_weather", argumentsJson = "{\"city\":\"北京\"}"),
        )
        assertThat(response.finishReason).isEqualTo("tool_calls")
    }

    @Test
    fun streamEmitsDeltasToolCallDeltasAndCompletedUsage() = runBlocking {
        val sse = buildString {
            append(": keepalive\n\n")
            append("data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"你\"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"好\"},\"finish_reason\":null}]}\n\n")
            val toolChunk = """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_2","type":"function","function":{"name":"remember","arguments":"{\"text\":"}}]},"finish_reason":null}]}"""
            append("data: " + toolChunk + "\n\n")
            append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":3,\"total_tokens\":12}}\n\n")
            append("data: [DONE]\n\n")
        }
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(sse),
        )
        val events = client.stream(request(), apiKey).toList()
        assertThat(events.filterIsInstance<ChatStreamEvent.Delta>().map { it.text }).containsExactly("你", "好").inOrder()
        val toolDelta = events.filterIsInstance<ChatStreamEvent.ToolCallDelta>().single()
        assertThat(toolDelta.id).isEqualTo("call_2")
        assertThat(toolDelta.name).isEqualTo("remember")
        assertThat(toolDelta.argumentsDelta).isEqualTo("{\"text\":")
        val completed = events.filterIsInstance<ChatStreamEvent.Completed>().single()
        assertThat(completed.finishReason).isEqualTo("stop")
        assertThat(completed.usage).isEqualTo(ChatUsage(9, 3, 12))

        val recorded = server.takeRequest()
        assertThat(recorded.getHeader("Accept")).isEqualTo("text/event-stream")
        val body = recorded.body.readUtf8()
        assertThat(body).contains("\"stream\":true")
        assertThat(body).contains("\"include_usage\":true")
    }

    @Test
    fun streamCancellationStopsSlowResponsePromptly() = runBlocking {
        val huge = buildString {
            repeat(500) {
                append("data: {\"choices\":[{\"delta\":{\"content\":\"x\"},\"finish_reason\":null}]}\n\n")
            }
            append("data: [DONE]\n\n")
        }
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream")
                .setBody(Buffer().writeUtf8(huge))
                .throttleBody(8, 20, TimeUnit.MILLISECONDS),
        )
        val first = withTimeout(8_000) {
            client.stream(request(), apiKey).filterIsInstance<ChatStreamEvent.Delta>().first()
        }
        assertThat(first.text).isEqualTo("x")
        // Both the collector and this test returned quickly; if the HTTP call kept the throttled
        // body alive, the enclosing runBlocking would still be blocked here.
    }

    @Test
    fun authRateLimitAndServerErrorsAreClassified() = runBlocking {
        for ((response, expected) in listOf(
            MockResponse().setResponseCode(401).setBody("no") to ProviderErrorKind.AUTH,
            MockResponse().setResponseCode(403).setBody("no") to ProviderErrorKind.AUTH,
            MockResponse().setResponseCode(429).setHeader("Retry-After", "7").setBody("slow") to ProviderErrorKind.RATE_LIMITED,
            MockResponse().setResponseCode(503).setBody("oops") to ProviderErrorKind.SERVER,
        )) {
            server.enqueue(response)
            val error = runCatching { client.complete(request(), apiKey) }.exceptionOrNull()
            assertThat(error).isInstanceOf(ProviderException::class.java)
            val providerError = error as ProviderException
            assertThat(providerError.kind).isEqualTo(expected)
            if (expected == ProviderErrorKind.AUTH) assertThat(providerError.retryable).isFalse()
            if (expected == ProviderErrorKind.RATE_LIMITED) {
                assertThat(providerError.retryable).isTrue()
                assertThat(providerError.retryAfterSeconds).isEqualTo(7)
            }
            if (expected == ProviderErrorKind.SERVER) assertThat(providerError.retryable).isTrue()
        }
    }

    @Test
    fun malformedJsonAndMalformedSseAreInvalidResponse() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{not json"))
        val completeError = runCatching { client.complete(request(), apiKey) }.exceptionOrNull()
        assertThat(completeError).isInstanceOf(ProviderException::class.java)
        assertThat((completeError as ProviderException).kind).isEqualTo(ProviderErrorKind.INVALID_RESPONSE)

        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody("data: {broken}\n\n"),
        )
        val streamError = runCatching { client.stream(request(), apiKey).toList() }.exceptionOrNull()
        assertThat(streamError).isInstanceOf(ProviderException::class.java)
        assertThat((streamError as ProviderException).kind).isEqualTo(ProviderErrorKind.INVALID_RESPONSE)
    }

    @Test
    fun timeoutAndNetworkFailureAreClassifiedAndSecondRequestCanRecover() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val timeout = runCatching { client.complete(request(timeoutMillis = 1_000), apiKey) }.exceptionOrNull()
        assertThat((timeout as ProviderException).kind).isEqualTo(ProviderErrorKind.TIMEOUT)

        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val network = runCatching { client.complete(request(), apiKey) }.exceptionOrNull()
        assertThat((network as ProviderException).kind).isEqualTo(ProviderErrorKind.NETWORK)
        assertThat(network.retryable).isTrue()

        server.enqueue(jsonResponse("恢复成功"))
        val ok = client.complete(request(), apiKey)
        assertThat(ok.content).isEqualTo("恢复成功")
    }

    @Test
    fun blankApiKeyFailsBeforeNetwork() = runBlocking {
        val error = runCatching { client.complete(request(), "  ") }.exceptionOrNull()
        assertThat((error as ProviderException).kind).isEqualTo(ProviderErrorKind.AUTH)
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun connectionTestUsesModelsEndpointAndClassifiesAuthFailure() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"id":"m1"},{"id":"m2"}]}"""),
        )
        val config = ProviderConfig(displayName = "mock", baseUrl = server.url("/v1").toString(), modelId = "m1").validated()
        val success = client.testConnection(config, apiKey)
        assertThat(success).isEqualTo(ConnectionTestResult.Success(2))
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/v1/models")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer $apiKey")

        val audit = audits.last()
        assertThat(audit.allowed).isTrue()
        assertThat(audit.purpose).isEqualTo(EgressPurpose.CONNECTION_TEST)
        assertThat(audit.schema).isEqualTo(PayloadSchema.EMPTY_BODY)

        server.enqueue(MockResponse().setResponseCode(401).setBody("denied"))
        val failure = client.testConnection(config, apiKey)
        assertThat(failure).isInstanceOf(ConnectionTestResult.Failure::class.java)
        assertThat((failure as ConnectionTestResult.Failure).error.kind).isEqualTo(ProviderErrorKind.AUTH)
    }

    // ---- A2：统一出网隐私门 -----------------------------------------------------------

    @Test
    fun userMessagePhoneNumberIsRedactedBeforeSending() = runBlocking {
        val phone = "138" + "0013" + "8000"
        server.enqueue(jsonResponse("好的"))
        val response = client.complete(
            request(messages = listOf(ChatMessage(ChatRole.USER, "我的手机号是$phone，请记住"))),
            apiKey,
        )
        assertThat(response.content).isEqualTo("好的")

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
            client.complete(
                request(messages = listOf(ChatMessage(ChatRole.USER, "帮我保存这个配置 $fakeApiKey"))),
                apiKey,
            )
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
    fun unauthorizedPurposeIsBlockedBeforeNetwork() = runBlocking {
        val error = runCatching {
            client.complete(
                request(
                    egress = EgressRequestOptions(
                        purpose = EgressPurpose.MEMORY_EXTRACT,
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
    fun binaryAttachmentWithoutConsentIsBlockedAndConsentedPasses() = runBlocking {
        val attachment = OutboundAttachment(name = "photo.png", mediaType = "image/png", sizeBytes = 12_345)

        val blocked = runCatching {
            client.complete(
                request(
                    egress = EgressRequestOptions(
                        purpose = EgressPurpose.CHAT,
                        consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.CHAT)),
                        attachments = listOf(attachment),
                    ),
                ),
                apiKey,
            )
        }.exceptionOrNull()
        assertThat((blocked as ProviderException).kind).isEqualTo(ProviderErrorKind.PRIVACY_BLOCKED)
        assertThat((blocked as ProviderException).egressBlockReason).isEqualTo("BINARY_NOT_CONSENTED")
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(audits.last().blockedReason).isEqualTo("BINARY_NOT_CONSENTED")

        server.enqueue(jsonResponse("收到"))
        val allowed = client.complete(
            request(
                egress = EgressRequestOptions(
                    purpose = EgressPurpose.CHAT,
                    consent = EgressConsent(
                        allowedPurposes = setOf(EgressPurpose.CHAT),
                        allowBinaryUpload = true,
                    ),
                    attachments = listOf(attachment),
                ),
            ),
            apiKey,
        )
        assertThat(allowed.content).isEqualTo("收到")
        assertThat(server.takeRequest().body.readUtf8()).contains("\"model\":\"example-model\"")
        val audit = audits.last()
        assertThat(audit.allowed).isTrue()
        assertThat(audit.attachmentCount).isEqualTo(1)
    }

    @Test
    fun streamPathAlsoGoesThroughGateway() = runBlocking {
        val phone = "139" + "1234" + "5678"
        val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(sse),
        )
        val events = client
            .stream(request(messages = listOf(ChatMessage(ChatRole.USER, "电话$phone"))), apiKey)
            .toList()
        assertThat(events.filterIsInstance<ChatStreamEvent.Completed>().single().finishReason).isEqualTo("stop")

        val body = server.takeRequest().body.readUtf8()
        assertThat(body).doesNotContain(phone)
        assertThat(body).contains("[手机号]")
        assertThat(audits.last().allowed).isTrue()
    }

    @Test
    fun defaultEgressWithoutConsentIsFailClosed() = runBlocking {
        // 旧调用方式（不传 egress）必须被网关阻断，不能绕过。
        val legacy = ChatRequest(
            requestId = "legacy-1",
            providerId = "default",
            modelId = "example-model",
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            messages = listOf(ChatMessage(ChatRole.USER, "你好")),
        )
        val error = runCatching { client.complete(legacy, apiKey) }.exceptionOrNull()
        assertThat((error as ProviderException).kind).isEqualTo(ProviderErrorKind.PRIVACY_BLOCKED)
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(audits.last().blockedReason).isEqualTo("CONSENT_MISSING")
    }
}
