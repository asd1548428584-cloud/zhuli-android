package com.zhuli.assistant.core.privacy.egress

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * 严格 payload 结构校验（fail-closed，V1.4 §6.4 第 5 条）。
 *
 * 白名单只包含本工程自己生成的字段集合；任何未知顶层字段、缺失必填字段或类型错误
 * 都返回 [ShapeResult.Rejected]，绝不"宽容放行"。
 */
internal object PayloadValidators {
    private val CHAT_KEYS = setOf(
        "model", "messages", "temperature", "max_tokens", "stream", "stream_options", "tools",
    )
    private val MESSAGE_KEYS = setOf("role", "content", "name", "tool_call_id", "tool_calls")
    private val ROLES = setOf("system", "user", "assistant", "tool")
    private val TEXT_PART_KEYS = setOf("type", "text")
    private val IMAGE_PART_KEYS = setOf("type", "image_url")
    private val AUDIO_PART_KEYS = setOf("type", "input_audio")
    private val IMAGE_URL_KEYS = setOf("url", "detail")
    private val AUDIO_KEYS = setOf("data", "format")
    private val TOOL_CALL_KEYS = setOf("id", "type", "function")
    private val FUNCTION_KEYS = setOf("name", "arguments")
    private val TOOL_KEYS = setOf("type", "function")
    private val TOOL_FUNCTION_KEYS = setOf("name", "description", "parameters")
    private val EMBEDDING_KEYS = setOf("model", "input", "encoding_format", "dimensions", "user")

    internal sealed interface ShapeResult {
        data class Ok(val hasBinaryMedia: Boolean) : ShapeResult

        data class Rejected(val code: EgressBlockCode) : ShapeResult
    }

    fun validateChat(root: JsonObject): ShapeResult {
        if (root.keys.any { it !in CHAT_KEYS }) return reject()
        val model = string(root["model"]) ?: return reject()
        if (model.isEmpty()) return reject()
        val messages = array(root["messages"]) ?: return reject()
        if (messages.isEmpty()) return reject()
        var hasBinaryMedia = false
        for (item in messages) {
            val message = objectOrNull(item) ?: return reject()
            if (message.keys.any { it !in MESSAGE_KEYS }) return reject()
            val role = string(message["role"]) ?: return reject()
            if (role !in ROLES) return reject()
            when (val content = message["content"]) {
                is JsonNull -> {}
                is JsonPrimitive -> if (!content.isJsonString()) return reject()
                is JsonArray -> {
                    if (content.isEmpty()) return reject()
                    for (part in content) {
                        val isMedia = validatePart(part) ?: return reject()
                        if (isMedia) hasBinaryMedia = true
                    }
                }
                else -> return reject()
            }
            message["name"]?.let { if (string(it) == null) return reject() }
            message["tool_call_id"]?.let { if (string(it) == null) return reject() }
            val toolCalls = message["tool_calls"]?.let { array(it) }
            if (toolCalls != null) {
                for (call in toolCalls) {
                    val callObj = objectOrNull(call) ?: return reject()
                    if (callObj.keys.any { it !in TOOL_CALL_KEYS }) return reject()
                    if (string(callObj["type"]) != "function") return reject()
                    val function = objectOrNull(callObj["function"]) ?: return reject()
                    if (function.keys.any { it !in FUNCTION_KEYS }) return reject()
                    if ((string(function["name"]) ?: "").isEmpty()) return reject()
                    val arguments = function["arguments"] as? JsonPrimitive ?: return reject()
                    if (!arguments.isJsonString()) return reject()
                }
            }
        }
        val temperature = root["temperature"]
        if (temperature != null && !isNumber(temperature)) return reject()
        val maxTokens = root["max_tokens"]
        if (maxTokens != null && !isNumber(maxTokens)) return reject()
        val stream = root["stream"]
        if (stream != null && !isBoolean(stream)) return reject()
        val streamOptions = root["stream_options"]
        if (streamOptions != null) {
            val options = objectOrNull(streamOptions) ?: return reject()
            if (options.keys.any { it !in setOf("include_usage") }) return reject()
            val includeUsage = options["include_usage"] as? JsonPrimitive ?: return reject()
            if (!isBoolean(includeUsage)) return reject()
        }
        val tools = root["tools"]?.let { array(it) }
        if (tools != null) {
            for (tool in tools) {
                val toolObj = objectOrNull(tool) ?: return reject()
                if (toolObj.keys.any { it !in TOOL_KEYS }) return reject()
                if (string(toolObj["type"]) != "function") return reject()
                val function = objectOrNull(toolObj["function"]) ?: return reject()
                if (function.keys.any { it !in TOOL_FUNCTION_KEYS }) return reject()
                if ((string(function["name"]) ?: "").isEmpty()) return reject()
                if (string(function["description"]) == null) return reject()
                if (objectOrNull(function["parameters"]) == null) return reject()
            }
        }
        return ShapeResult.Ok(hasBinaryMedia)
    }

    fun validateEmbeddings(root: JsonObject): ShapeResult {
        if (root.keys.any { it !in EMBEDDING_KEYS }) return reject()
        val model = string(root["model"]) ?: return reject()
        if (model.isEmpty()) return reject()
        val input = root["input"] ?: return reject()
        when (input) {
            is JsonPrimitive -> {
                if (!input.isJsonString()) return reject()
            }
            is JsonArray -> {
                if (input.isEmpty()) return reject()
                for (item in input) if (string(item) == null) return reject()
            }
            else -> return reject()
        }
        root["encoding_format"]?.let { if (string(it) == null) return reject() }
        val dimensions = root["dimensions"]
        if (dimensions != null && !isNumber(dimensions)) return reject()
        root["user"]?.let { if (string(it) == null) return reject() }
        return ShapeResult.Ok(false)
    }

    /** EMPTY_BODY：只允许空对象或空字符串（连接测试等无用户数据的场景）。 */
    fun validateEmpty(root: JsonObject?): ShapeResult {
        val obj = root ?: return reject()
        return if (obj.isEmpty()) ShapeResult.Ok(false) else reject()
    }

    /** 文本/媒体内容部件；返回 true 表示二进制媒体（需二进制上传授权），null 表示结构非法。 */
    private fun validatePart(part: JsonElement): Boolean? {
        val obj = objectOrNull(part) ?: return null
        val type = string(obj["type"]) ?: return null
        val keys = when (type) {
            "text" -> TEXT_PART_KEYS
            "image_url" -> IMAGE_PART_KEYS
            "input_audio" -> AUDIO_PART_KEYS
            else -> return null
        }
        if (obj.keys.any { it !in keys }) return null
        return when (type) {
            "text" -> {
                if (string(obj["text"]) == null) return null
                false
            }
            "image_url" -> {
                val imageUrl = objectOrNull(obj["image_url"]) ?: return null
                if (imageUrl.keys.any { it !in IMAGE_URL_KEYS }) return null
                if (string(imageUrl["url"]) == null) return null
                true
            }
            "input_audio" -> {
                val audio = objectOrNull(obj["input_audio"]) ?: return null
                if (audio.keys.any { it !in AUDIO_KEYS }) return null
                true
            }
            else -> return null
        }
    }

    private fun reject() = ShapeResult.Rejected(EgressBlockCode.UNKNOWN_PAYLOAD_SHAPE)

    private fun isNumber(element: JsonElement): Boolean =
        element is JsonPrimitive && element.doubleOrNull != null

    private fun isBoolean(element: JsonElement): Boolean =
        element is JsonPrimitive && element.booleanOrNull != null

    private fun string(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.let { if (it.isJsonString()) it.contentOrNull else null }

    private fun JsonPrimitive.isJsonString(): Boolean = this !is JsonNull && toString().firstOrNull() == '"'

    private fun objectOrNull(element: JsonElement?): JsonObject? =
        runCatching { element?.jsonObject }.getOrNull()

    private fun array(element: JsonElement?): JsonArray? =
        runCatching { element?.jsonArray }.getOrNull()
}
