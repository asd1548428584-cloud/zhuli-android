package com.zhuli.assistant.core.agent

import java.security.MessageDigest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 稳定规范化 JSON：递归按键名排序、数字规范化（1 与 1.0 同 hash）、字符串最小转义。
 * 用于审批绑定参数指纹（V1.4 §8.4）。
 */
object CanonicalJson {
    fun canonicalize(element: JsonElement): String = when (element) {
        JsonNull -> "null"
        is JsonPrimitive -> {
            if (element !is JsonNull && element.toString().firstOrNull() == '"') {
                quoted(element.content)
            } else {
                number(element.content)
            }
        }
        is JsonArray -> "[" + element.joinToString(",") { canonicalize(it) } + "]"
        is JsonObject -> "{" +
            element.entries.sortedBy { it.key }
                .joinToString(",") { "\"${escape(it.key)}\":${canonicalize(it.value)}" } +
            "}"
        else -> element.toString()
    }

    fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** 把扁平参数 Map 规范化为稳定 JSON 并计算 SHA-256。 */
    fun canonicalArgsHash(args: Map<String, String>): String {
        val obj = buildJsonObject {
            args.forEach { (k, v) -> put(k, v) }
        }
        return sha256Hex(canonicalize(obj))
    }

    private fun quoted(value: String): String = "\"${escape(value)}\""

    private fun escape(value: String): String {
        val sb = StringBuilder()
        value.forEach { c ->
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun number(content: String): String {
        val long = content.toLongOrNull()
        if (long != null && !content.contains('.') && !content.contains('e') && !content.contains('E')) {
            return content
        }
        val d = content.toDoubleOrNull() ?: return content
        if (d.isNaN() || d.isInfinite()) return content
        return if (d == Math.floor(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString()
    }
}
