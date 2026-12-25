package com.zhuli.assistant.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * B2：审批参数 JSON 编解码。
 *
 * 待审批动作的规范化参数需持久化到 `approval.argsJson`（SQLCipher 加密库），
 * 以便 App 进程重启后仍能恢复并重新校验，而不是依赖进程内 Map。
 */
object AgentArgsCodec {
    private val json = Json { isLenient = false }

    fun encode(args: Map<String, String>): String = buildJsonObject {
        args.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
    }.toString()

    /** 解析；空/损坏输入返回空 Map（调用方结合 rawArgs==null 判定不可用）。 */
    fun decode(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = json.parseToJsonElement(raw) as? JsonObject ?: return emptyMap()
            obj.mapNotNull { (key, value) ->
                (value as? JsonPrimitive)?.let { key to it.content }
            }.toMap()
        }.getOrDefault(emptyMap())
    }
}