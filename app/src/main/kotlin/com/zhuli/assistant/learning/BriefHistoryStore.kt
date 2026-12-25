package com.zhuli.assistant.learning

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 简报历史条目（只存简报文本与元数据；不含 API Key、不含原始上下文 JSON）。
 */
data class BriefHistoryEntry(
    val kind: String,
    val text: String,
    val source: String,
    val label: String,
    val createdAt: Long,
) {
    val kindLabel: String get() = if (kind == "WEEKLY") "周报" else "日报"
    val sourceLabel: String get() = if (source == BriefSource.AI.name) "AI" else "本地"
    val preview: String get() = if (text.length <= BriefHistoryStore.HISTORY_PREVIEW_CHARS) {
        text
    } else {
        text.take(BriefHistoryStore.HISTORY_PREVIEW_CHARS) + "…"
    }
}

/**
 * 简报历史存储（filesDir/brief-history.json）。
 *
 * - 手工 JsonArray/JsonObject 编码（无 @Serializable 插件依赖）；
 * - 临时文件 + rename 原子替换；损坏 JSON 忽略并当作空历史；
 * - 最多保留 30 条，按新→旧；不写日志。
 * - B1：传入 [key] 时以 AES-GCM 加密落盘（[BriefHistoryCrypto]）；旧明文在下次写入时自动加密迁移。
 */
class BriefHistoryStore(
    private val file: File,
    /** B1：非空设备密钥时以 AES-GCM 加密落盘；为空保持明文（仅测试/迁移用）。 */
    private val key: ByteArray? = null,
) {

    suspend fun load(): List<BriefHistoryEntry> = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists() || file.length() == 0L) return@runCatching emptyList()
            val plain = readPlaintext(file.readText()) ?: return@runCatching emptyList()
            BriefHistoryCodec.decode(plain)
        }.getOrDefault(emptyList())
    }

    suspend fun append(entry: BriefHistoryEntry) {
        withContext(Dispatchers.IO) {
            val current = runCatching {
                if (file.exists() && file.length() > 0L) {
                    readPlaintext(file.readText())?.let { BriefHistoryCodec.decode(it) } ?: emptyList()
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())
            val next = (listOf(entry) + current).take(MAX_ENTRIES)
            writeFile(BriefHistoryCodec.encode(next))
        }
    }

    suspend fun clear() {
        withContext(Dispatchers.IO) {
            writeFile(BriefHistoryCodec.encode(emptyList()))
        }
    }

    /** 读取文件内容为明文：加密文件用 [key] 解密，明文文件原样返回（待下次写入加密）。 */
    private fun readPlaintext(raw: String): String? =
        if (BriefHistoryCrypto.isEncrypted(raw)) {
            key?.let { BriefHistoryCrypto.decrypt(raw, it) }
        } else {
            raw
        }

    private fun writeFile(text: String) {
        val dir = file.parentFile ?: File(".")
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        val payload = if (key != null) BriefHistoryCrypto.encrypt(text, key) else text
        tmp.writeText(payload)
        if (!tmp.renameTo(file)) {
            // rename 失败时也尽力直接写目标文件，保证历史不因原子写失败而丢失。
            runCatching { file.writeText(payload) }
            runCatching { tmp.delete() }
        }
    }

    companion object {
        const val MAX_ENTRIES: Int = 30
        const val HISTORY_PREVIEW_CHARS: Int = 80
    }
}

/** 纯编解码（无 I/O，便于 JVM 测试）。损坏输入返回空列表。 */
object BriefHistoryCodec {

    private val json = Json { isLenient = false }

    fun encode(entries: List<BriefHistoryEntry>): String = buildJsonArray {
        for (entry in entries) {
            add(
                buildJsonObject {
                    put("kind", entry.kind)
                    put("text", entry.text)
                    put("source", entry.source)
                    put("label", entry.label)
                    put("createdAt", entry.createdAt)
                },
            )
        }
    }.toString()

    fun decode(text: String): List<BriefHistoryEntry> = runCatching {
        val array = json.parseToJsonElement(text) as? JsonArray
            ?: return emptyList()
        array.mapNotNull { element ->
            (element as? JsonObject)?.let { obj ->
                entryOf(obj)
                    ?: return@mapNotNull null
            }
        }
    }.getOrDefault(emptyList())

    private fun entryOf(obj: JsonObject): BriefHistoryEntry? = runCatching {
        BriefHistoryEntry(
            kind = obj["kind"]?.stringOrNull().orEmpty(),
            text = obj["text"]?.stringOrNull().orEmpty(),
            source = obj["source"]?.stringOrNull().orEmpty(),
            label = obj["label"]?.stringOrNull().orEmpty(),
            createdAt = obj["createdAt"]?.longOrNull() ?: 0L,
        )
    }.getOrNull()

    private fun kotlinx.serialization.json.JsonElement?.stringOrNull(): String? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun kotlinx.serialization.json.JsonElement?.longOrNull(): Long? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()
}
