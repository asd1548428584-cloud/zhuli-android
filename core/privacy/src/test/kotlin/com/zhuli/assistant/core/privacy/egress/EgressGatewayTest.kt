package com.zhuli.assistant.core.privacy.egress

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class EgressGatewayTest {
    private val gateway = EgressGateway()
    private val strictJson = Json { isLenient = false }

    private fun chatRequest(
        payloadJson: String,
        purpose: EgressPurpose = EgressPurpose.CHAT,
        consent: EgressConsent = EgressConsent(allowedPurposes = setOf(EgressPurpose.CHAT)),
        attachments: List<OutboundAttachment> = emptyList(),
        dataClass: com.zhuli.assistant.core.model.policy.DataClass =
            com.zhuli.assistant.core.model.policy.DataClass.D2_SENSITIVE_PERSONAL,
    ) = OutboundRequest(
        requestId = "req-gw-1",
        providerId = "provider-1",
        modelId = "model-1",
        payloadJson = payloadJson,
        schema = PayloadSchema.OPENAI_CHAT_COMPLETIONS,
        options = EgressRequestOptions(
            purpose = purpose,
            consent = consent,
            attachments = attachments,
            dataClass = dataClass,
        ),
    )

    private fun embeddingRequest(
        payloadJson: String,
        purpose: EgressPurpose = EgressPurpose.EMBEDDING,
    ) = OutboundRequest(
        requestId = "req-gw-2",
        providerId = "provider-1",
        modelId = "model-1",
        payloadJson = payloadJson,
        schema = PayloadSchema.OPENAI_EMBEDDINGS,
        options = EgressRequestOptions(
            purpose = purpose,
            consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.EMBEDDING)),
        ),
    )

    private fun chatPayload(
        messages: List<Pair<String, String>>,
        tools: List<Pair<String, String>> = emptyList(),
        extra: Map<String, JsonElement> = emptyMap(),
    ): String = buildJsonObject {
        put("model", "gpt-4o-mini")
        put("messages", buildJsonArray {
            messages.forEach { (role, content) ->
                add(buildJsonObject {
                    put("role", role)
                    put("content", content)
                })
            }
        })
        put("temperature", 0.7)
        put("max_tokens", 1024)
        put("stream", false)
        if (tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                tools.forEach { (name, description) ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", name)
                            put("description", description)
                            put("parameters", buildJsonObject { put("type", "object") })
                        })
                    })
                }
            })
        }
        extra.forEach { (key, value) -> put(key, value) }
    }.toString()

    @Test
    fun chatPayloadWithSystemHistoryToolArgsAndToolResultIsAllowed() {
        val payload = chatPayload(
            messages = listOf(
                "system" to "你是助理，只回答事实。",
                "user" to "北京天气怎么样？",
                "assistant" to "",
                "tool" to "晴，25 度",
            ),
            tools = listOf("get_weather" to "查询城市天气"),
        )
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat(decision).isInstanceOf(EgressDecision.Allowed::class.java)
        val allowed = decision as EgressDecision.Allowed
        assertThat(allowed.audit.allowed).isTrue()
        assertThat(allowed.audit.blockedReason).isNull()
        assertThat(allowed.audit.scannedStringFields).isGreaterThan(0)
        // 输出仍是合法 JSON，且结构完整。
        val reparsed = strictJson.parseToJsonElement(allowed.sanitizedPayloadJson)
        assertThat(reparsed).isNotNull()
        assertThat(allowed.sanitizedPayloadJson).contains("\"model\":\"gpt-4o-mini\"")
    }

    @Test
    fun unknownTopLevelFieldIsRejected() {
        val payload = chatPayload(
            messages = listOf("user" to "你好"),
            extra = mapOf("extra" to JsonPrimitive(1)),
        )
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat(decision).isInstanceOf(EgressDecision.Blocked::class.java)
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.UNKNOWN_PAYLOAD_SHAPE)
    }

    @Test
    fun missingRequiredFieldIsRejected() {
        // 缺 model：结构不完整，fail-closed。
        val payload = buildJsonObject {
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "user"); put("content", "你好") })
            })
            put("temperature", 0.7)
            put("max_tokens", 1024)
            put("stream", false)
        }.toString()
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.UNKNOWN_PAYLOAD_SHAPE)
    }

    @Test
    fun nonJsonPayloadIsUnreadable() {
        val decision = gateway.evaluate(chatRequest("not json{"))
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.PAYLOAD_UNREADABLE)
    }

    @Test
    fun oversizedPayloadIsTooLarge() {
        val bigGateway = EgressGateway(maxPayloadBytes = 128)
        val payload = chatPayload(messages = listOf("user" to "x".repeat(200)))
        val decision = bigGateway.evaluate(chatRequest(payload))
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.PAYLOAD_TOO_LARGE)
    }

    @Test
    fun emptyConsentBlocksAsMissing() {
        val decision = gateway.evaluate(
            chatRequest(
                chatPayload(messages = listOf("user" to "你好")),
                consent = EgressConsent(),
            ),
        )
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.CONSENT_MISSING)
        assertThat(decision.audit.allowed).isFalse()
        assertThat(decision.audit.blockedReason).isEqualTo("CONSENT_MISSING")
    }

    @Test
    fun purposeOutsideConsentIsNotAllowed() {
        val decision = gateway.evaluate(
            chatRequest(
                chatPayload(messages = listOf("user" to "你好")),
                purpose = EgressPurpose.MEMORY_EXTRACT,
            ),
        )
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.PURPOSE_NOT_ALLOWED)
    }

    @Test
    fun unsupportedSchemaAndWrongShapeForSchemaAreRejected() {
        // Chat 形状走 EMBEDDINGS schema：结构不匹配。
        val chatShaped = chatPayload(messages = listOf("user" to "你好"))
        val mismatched = gateway.evaluate(
            OutboundRequest(
                requestId = "req-gw-3",
                providerId = "provider-1",
                modelId = "model-1",
                payloadJson = chatShaped,
                schema = PayloadSchema.OPENAI_EMBEDDINGS,
                options = EgressRequestOptions(
                    purpose = EgressPurpose.EMBEDDING,
                    consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.EMBEDDING)),
                ),
            ),
        )
        assertThat((mismatched as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.UNKNOWN_PAYLOAD_SHAPE)

        // EMPTY_BODY 只接受空对象/空字符串。
        assertThat(
            (gateway.evaluate(
                emptyBodyRequest("[]"),
            ) as EgressDecision.Blocked).code,
        ).isEqualTo(EgressBlockCode.UNKNOWN_PAYLOAD_SHAPE)
        val emptyOk = gateway.evaluate(emptyBodyRequest(""))
        assertThat(emptyOk).isInstanceOf(EgressDecision.Allowed::class.java)
        assertThat((emptyOk as EgressDecision.Allowed).sanitizedPayloadJson).isEqualTo("{}")
    }

    @Test
    fun hardRedlineApiKeyBlocksWithoutRedaction() {
        // 字符串拼接避免 pre-commit 秘密扫描误报；这不是真实密钥。
        val fakeApiKey = "sk-" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4"
        val payload = chatPayload(messages = listOf("user" to "配置 $fakeApiKey 谢谢"))
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat(decision).isInstanceOf(EgressDecision.Blocked::class.java)
        val blocked = decision as EgressDecision.Blocked
        assertThat(blocked.code).isEqualTo(EgressBlockCode.HARD_REDLINE_DETECTED)
        assertThat(blocked.audit.toString()).doesNotContain(fakeApiKey)
    }

    @Test
    fun sensitiveKeyInNestedToolArgumentsBlocks() {
        // tool arguments 是字符串化的 JSON：其中出现 password 字段同样整轮阻断。
        val payload = buildJsonObject {
            put("model", "gpt-4o-mini")
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", "查一下")
                })
                add(buildJsonObject {
                    put("role", "assistant")
                    put("content", "")
                    put("tool_calls", buildJsonArray {
                        add(buildJsonObject {
                            put("id", "call_1")
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", "save_note")
                                put("arguments", "{\"password\":\"hunter2\",\"text\":\"hi\"}")
                            })
                        })
                    })
                })
            })
            put("temperature", 0.7)
            put("max_tokens", 1024)
            put("stream", false)
        }.toString()
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.HARD_REDLINE_DETECTED)
    }

    @Test
    fun phoneEmailAndAddressAreRedacted() {
        val payload = chatPayload(
            messages = listOf(
                "user" to "电话13800138000，邮箱 test.user+tag@example.com，住址 北京市朝阳区幸福路1号院",
            ),
        )
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat(decision).isInstanceOf(EgressDecision.Allowed::class.java)
        val allowed = decision as EgressDecision.Allowed
        val sanitized = allowed.sanitizedPayloadJson
        assertThat(sanitized).doesNotContain("13800138000")
        assertThat(sanitized).doesNotContain("test.user+tag@example.com")
        assertThat(sanitized).doesNotContain("北京市朝阳区幸福路1号院")
        assertThat(sanitized).contains("[手机号]")
        assertThat(sanitized).contains("[邮箱]")
        assertThat(sanitized).contains("[地址]")
        assertThat(allowed.audit.redactedStringFields).isGreaterThan(0)
        // 脱敏后 JSON 仍可解析。
        strictJson.parseToJsonElement(sanitized)
        assertThat(allowed.audit.toString())
            .doesNotContain("13800138000")
    }

    @Test
    fun internationalPhoneIsRedacted() {
        val payload = chatPayload(messages = listOf("user" to "call +81 90 1234 5678 tomorrow"))
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat(decision).isInstanceOf(EgressDecision.Allowed::class.java)
        val sanitized = (decision as EgressDecision.Allowed).sanitizedPayloadJson
        assertThat(sanitized).contains("[手机号]")
        assertThat(sanitized).doesNotContain("90 1234 5678")
    }

    @Test
    fun ordinaryNumbersAndWordsAreNotOverRedacted() {
        val payload = chatPayload(
            messages = listOf("user" to "明天下午三点提醒我开会，订单号 202612210001，金额 128.50 元"),
        )
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat(decision).isInstanceOf(EgressDecision.Allowed::class.java)
        val sanitized = (decision as EgressDecision.Allowed).sanitizedPayloadJson
        assertThat(sanitized).contains("202612210001")
        assertThat(sanitized).contains("128.50")
        assertThat(sanitized).contains("明天下午三点提醒我开会")
        assertThat((decision as EgressDecision.Allowed).audit.redactedStringFields).isEqualTo(0)
    }

    @Test
    fun toolSchemaSecretsAreBlocked() {
        // tools.parameters 中的 api_key 字段名属于硬红线。
        val payload = buildJsonObject {
            put("model", "gpt-4o-mini")
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", "保存配置")
                })
            })
            put("temperature", 0.7)
            put("max_tokens", 1024)
            put("stream", false)
            put("tools", buildJsonArray {
                add(buildJsonObject {
                    put("type", "function")
                    put("function", buildJsonObject {
                        put("name", "save_config")
                        put("description", "保存配置")
                        put("parameters", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("api_key", buildJsonObject { put("type", "string") })
                            })
                        })
                    })
                })
            })
        }.toString()
        val decision = gateway.evaluate(chatRequest(payload))
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.HARD_REDLINE_DETECTED)
    }

    @Test
    fun imagePartRequiresBinaryConsent() {
        val payload = buildJsonObject {
            put("model", "gpt-4o-mini")
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", "看看这张图") })
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject { put("url", "https://example.com/a.png") })
                        })
                    })
                })
            })
            put("temperature", 0.7)
            put("max_tokens", 1024)
            put("stream", false)
        }.toString()

        val blocked = gateway.evaluate(chatRequest(payload))
        assertThat((blocked as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.BINARY_NOT_CONSENTED)

        val consent = EgressConsent(
            allowedPurposes = setOf(EgressPurpose.CHAT),
            allowBinaryUpload = true,
        )
        val allowed = gateway.evaluate(chatRequest(payload, consent = consent))
        assertThat(allowed).isInstanceOf(EgressDecision.Allowed::class.java)
    }

    @Test
    fun attachmentsRequireBinaryConsent() {
        val attachment = OutboundAttachment(name = "voice.opus", mediaType = "audio/opus", sizeBytes = 40_000)
        val denied = gateway.evaluate(
            chatRequest(
                chatPayload(messages = listOf("user" to "转写这段语音")),
                attachments = listOf(attachment),
            ),
        )
        assertThat((denied as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.BINARY_NOT_CONSENTED)

        val consent = EgressConsent(
            allowedPurposes = setOf(EgressPurpose.CHAT),
            allowBinaryUpload = true,
        )
        val allowed = gateway.evaluate(
            chatRequest(
                chatPayload(messages = listOf("user" to "转写这段语音")),
                consent = consent,
                attachments = listOf(attachment),
            ),
        )
        assertThat(allowed).isInstanceOf(EgressDecision.Allowed::class.java)
        assertThat((allowed as EgressDecision.Allowed).audit.attachmentCount).isEqualTo(1)
    }

    @Test
    fun embeddingSensitiveInputIsRedacted() {
        val decision = gateway.evaluate(
            embeddingRequest("""{"model":"text-embedding-3","input":"联系 13800138000"}"""),
        )
        assertThat(decision).isInstanceOf(EgressDecision.Allowed::class.java)
        val sanitized = (decision as EgressDecision.Allowed).sanitizedPayloadJson
        assertThat(sanitized).contains("[手机号]")
        assertThat(sanitized).doesNotContain("13800138000")
    }

    @Test
    fun embeddingHardRedlineBlocks() {
        val fakeApiKey = "sk-" + "Z9y8X7w6V5u4T3s2R1q0P9o8I7u6Y5"
        val decision = gateway.evaluate(
            embeddingRequest("""{"model":"text-embedding-3","input":"配置 $fakeApiKey"}"""),
        )
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.HARD_REDLINE_DETECTED)
    }

    @Test
    fun auditNeverContainsSecretsOrContent() {
        val fakeApiKey = "sk-" + "Q1w2E3r4T5y6U7i8O9p0A1s2D3f4G5h"
        val payload = chatPayload(messages = listOf("user" to "密钥 $fakeApiKey 别外传"))
        val decision = gateway.evaluate(chatRequest(payload))
        val audit = decision.audit
        assertThat(audit.requestId).isEqualTo("req-gw-1")
        assertThat(audit.providerId).isEqualTo("provider-1")
        assertThat(audit.modelId).isEqualTo("model-1")
        assertThat(audit.purpose).isEqualTo(EgressPurpose.CHAT)
        assertThat(audit.schema).isEqualTo(PayloadSchema.OPENAI_CHAT_COMPLETIONS)
        assertThat(audit.attachmentCount).isEqualTo(0)
        assertThat(audit.toString()).doesNotContain(fakeApiKey)
        assertThat(audit.toString()).doesNotContain("别外传")
    }

    @Test
    fun scannedFieldsCapBlocksHugePayload() {
        val capGateway = EgressGateway(maxScannedFields = 4)
        val payload = chatPayload(messages = listOf("user" to "a", "system" to "b"))
        val decision = capGateway.evaluate(chatRequest(payload))
        // system/user/model/temperature/max_tokens/stream 字符串字段已超过 4 个。
        assertThat((decision as EgressDecision.Blocked).code)
            .isEqualTo(EgressBlockCode.PAYLOAD_TOO_LARGE)
    }

    private fun emptyBodyRequest(payloadJson: String) = OutboundRequest(
        requestId = "req-gw-4",
        providerId = "provider-1",
        modelId = "model-1",
        payloadJson = payloadJson,
        schema = PayloadSchema.EMPTY_BODY,
        options = EgressRequestOptions(
            purpose = EgressPurpose.CONNECTION_TEST,
            consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.CONNECTION_TEST)),
        ),
    )
}
