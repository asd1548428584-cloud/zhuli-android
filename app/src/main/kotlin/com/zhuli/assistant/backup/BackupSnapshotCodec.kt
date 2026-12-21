package com.zhuli.assistant.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 纯 JVM 备份快照编解码（不依赖 Android）。
 *
 * JSON 结构（V1.4 §12.3 / A11）：
 * ```
 * {
 *   "format": "zhuli-backup-snapshot",
 *   "formatVersion": 1,
 *   "createdAt": <millis>,
 *   "schemaVersion": <db version>,
 *   "tables": [
 *     { "name": "setting_value", "columns": ["..."], "rows": [[...], ...] }
 *   ]
 * }
 * ```
 * 单元格：NULL→null；INTEGER→Long；REAL→Double；TEXT→String；BLOB→`{"$blob":"<base64>"}`。
 * 表名/列名用严格标识符白名单校验；表清单为硬编码允许列表（fail-closed）。
 */
object BackupFormat {
    const val FORMAT: String = "zhuli-backup-snapshot"
    const val FORMAT_VERSION: Int = 1
    const val MAX_SNAPSHOT_BYTES: Int = 64 * 1024 * 1024
    const val MAX_TABLES: Int = 64
    const val MAX_COLUMNS: Int = 64
    const val MAX_ROWS_PER_TABLE: Int = 1_000_000
    const val MAX_STRING_LENGTH: Int = 1_000_000
    const val MAX_BLOB_BYTES: Int = 8 * 1024 * 1024
    const val BLOB_KEY: String = "\$blob"

    fun formatStamp(nowMillis: Long): String =
        java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date(nowMillis))

    fun defaultFileName(nowMillis: Long = System.currentTimeMillis()): String =
        "zhuli-backup-${formatStamp(nowMillis)}.zlb"

    fun sha256Hex(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/** 单元格值（保序类型）。 */
sealed class SnapshotValue {
    data object Null : SnapshotValue()
    data class IntValue(val value: Long) : SnapshotValue()
    data class RealValue(val value: Double) : SnapshotValue()
    data class TextValue(val value: String) : SnapshotValue()
    data class BlobValue(val base64: String) : SnapshotValue()
}

data class SnapshotTable(
    val name: String,
    val columns: List<String>,
    val rows: List<List<SnapshotValue>>,
)

data class BackupSnapshot(
    val createdAt: Long,
    val schemaVersion: Int,
    val tables: List<SnapshotTable>,
)

data class BackupPreview(
    val createdAt: Long,
    val schemaVersion: Int,
    val tableCount: Int,
    val rowCount: Int,
    val tableNames: List<String>,
    val schemaMatches: Boolean,
    val warnings: List<String>,
)

/** 编解码/校验失败；[code] 为固定错误码（不携带原始异常文本）。 */
class BackupFormatException(val code: String) : Exception(code)

/**
 * 表插入顺序（父表先于子表）；删除时反向。
 * 覆盖 V1.4 业务表；未列出的允许表按字母序追加在末尾。
 */
object BackupTableOrder {
    val INSERT_ORDER: List<String> = listOf(
        "setting_value",
        "provider_config",
        "data_source_config",
        "notification_source_rule",
        "conversation",
        "source_record",
        "memory_entity",
        "memory_fact",
        "memory_candidate",
        "memory_relation",
        "message",
        "source_segment",
        "memory_evidence",
        "memory_revision",
        "memory_embedding",
        "agent_task",
        "plan",
        "agent_step",
        "approval",
        "tool_execution",
        "background_job",
        "reminder",
        "skill",
        "skill_revision",
        "workflow",
        "workflow_revision",
        "evolution_proposal",
        "learned_experience",
        "api_usage",
        "outbound_audit",
        "diagnostic_event",
        "backup_manifest",
    )

    val DELETE_ORDER: List<String> = INSERT_ORDER.reversed()

    fun index(name: String): Int {
        val i = INSERT_ORDER.indexOf(name)
        return if (i < 0) INSERT_ORDER.size else i
    }
}

object BackupSnapshotCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
        isLenient = false
    }

    private val identifier = Regex("^[A-Za-z_][A-Za-z0-9_]*\$")

    // 硬编码允许表清单（与 ZhuliDatabase entities 对齐）；任何不在清单内的表一律拒绝。
    private val allowedTables: Set<String> = BackupTableOrder.INSERT_ORDER.toSet()

    // 疑似秘密列名：出现即拒绝（fail-closed）。
    private val forbiddenColumns: Set<String> = setOf(
        "apikey", "api_key", "api-key", "secret", "password", "passwd", "token",
        "credential", "credentials", "privatekey", "private_key", "access_token",
        "refresh_token", "cookie", "session_token",
    )

    fun encode(snapshot: BackupSnapshot): ByteArray {
        if (snapshot.tables.size > BackupFormat.MAX_TABLES) {
            throw BackupFormatException("BACKUP_TOO_MANY_TABLES")
        }
        val tables = snapshot.tables.map { table ->
            if (table.columns.size > BackupFormat.MAX_COLUMNS) {
                throw BackupFormatException("BACKUP_TOO_MANY_COLUMNS")
            }
            if (table.rows.size > BackupFormat.MAX_ROWS_PER_TABLE) {
                throw BackupFormatException("BACKUP_TOO_MANY_ROWS")
            }
            table.columns.forEach { col ->
                if (!isValidIdentifier(col) || isForbiddenColumn(col)) {
                    throw BackupFormatException("BACKUP_COLUMN_INVALID")
                }
            }
            if (table.name !in allowedTables || !isValidIdentifier(table.name)) {
                throw BackupFormatException("BACKUP_TABLE_NOT_ALLOWED")
            }
            buildJsonObject {
                put("name", JsonPrimitive(table.name))
                put(
                    "columns",
                    buildJsonArray { table.columns.forEach { col -> add(JsonPrimitive(col)) } },
                )
                put(
                    "rows",
                    buildJsonArray {
                        table.rows.forEach { row ->
                            add(
                                buildJsonArray {
                                    row.forEach { cell -> add(encodeValue(cell)) }
                                },
                            )
                        }
                    },
                )
            }
        }
        val root = buildJsonObject {
            put("format", JsonPrimitive(BackupFormat.FORMAT))
            put("formatVersion", JsonPrimitive(BackupFormat.FORMAT_VERSION))
            put("createdAt", JsonPrimitive(snapshot.createdAt))
            put("schemaVersion", JsonPrimitive(snapshot.schemaVersion))
            put("tables", buildJsonArray { tables.forEach { add(it) } })
        }
        val text = root.toString()
        if (text.length > BackupFormat.MAX_SNAPSHOT_BYTES) {
            throw BackupFormatException("BACKUP_TOO_LARGE")
        }
        return text.toByteArray(Charsets.UTF_8)
    }

    /**
     * 解析并结构校验（不校验 schemaVersion）。失败抛 [BackupFormatException]。
     */
    fun decode(bytes: ByteArray): BackupSnapshot {
        if (bytes.size > BackupFormat.MAX_SNAPSHOT_BYTES) {
            throw BackupFormatException("BACKUP_TOO_LARGE")
        }
        val root = try {
            json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject
        } catch (_: Exception) {
            throw BackupFormatException("BACKUP_FORMAT_INVALID")
        }

        val format = root["format"]?.jsonPrimitive?.content
        if (format != BackupFormat.FORMAT) {
            throw BackupFormatException("BACKUP_UNSUPPORTED_FORMAT")
        }
        val formatVersion = root["formatVersion"]?.jsonPrimitive?.content?.toIntOrNull()
        if (formatVersion != BackupFormat.FORMAT_VERSION) {
            throw BackupFormatException("BACKUP_UNSUPPORTED_FORMAT")
        }
        val createdAt = root["createdAt"]?.jsonPrimitive?.content?.toLongOrNull()
        if (createdAt == null) throw BackupFormatException("BACKUP_FORMAT_INVALID")
        val schemaVersion = root["schemaVersion"]?.jsonPrimitive?.content?.toIntOrNull()
        if (schemaVersion == null) throw BackupFormatException("BACKUP_FORMAT_INVALID")

        val tablesEl = root["tables"]?.jsonArray
            ?: throw BackupFormatException("BACKUP_FORMAT_INVALID")
        if (tablesEl.size > BackupFormat.MAX_TABLES) {
            throw BackupFormatException("BACKUP_TOO_MANY_TABLES")
        }
        val tables = tablesEl.mapNotNull { element -> decodeTable(element) }
        return BackupSnapshot(createdAt = createdAt, schemaVersion = schemaVersion, tables = tables)
    }

    private fun decodeTable(element: kotlinx.serialization.json.JsonElement): SnapshotTable? {
        val obj = element.jsonObject ?: return null
        val name = obj["name"]?.jsonPrimitive?.content
        if (name.isNullOrEmpty() || name !in allowedTables || !isValidIdentifier(name)) {
            throw BackupFormatException("BACKUP_TABLE_NOT_ALLOWED")
        }
        val columnsEl = obj["columns"]?.jsonArray
            ?: throw BackupFormatException("BACKUP_FORMAT_INVALID")
        if (columnsEl.isEmpty() || columnsEl.size > BackupFormat.MAX_COLUMNS) {
            throw BackupFormatException("BACKUP_COLUMN_INVALID")
        }
        val columns = columnsEl.map { col ->
            val s = col.jsonPrimitive?.content
            if (s.isNullOrEmpty() || !isValidIdentifier(s) || isForbiddenColumn(s)) {
                throw BackupFormatException("BACKUP_COLUMN_INVALID")
            }
            s
        }
        val rowsEl = obj["rows"]?.jsonArray ?: throw BackupFormatException("BACKUP_FORMAT_INVALID")
        if (rowsEl.size > BackupFormat.MAX_ROWS_PER_TABLE) {
            throw BackupFormatException("BACKUP_TOO_MANY_ROWS")
        }
        val rows = rowsEl.map { rowEl ->
            val row = rowEl.jsonArray
            if (row.size != columns.size) throw BackupFormatException("BACKUP_ROW_MISMATCH")
            row.map { cell -> decodeValue(cell) }
        }
        return SnapshotTable(name = name, columns = columns, rows = rows)
    }

    private fun decodeValue(element: kotlinx.serialization.json.JsonElement): SnapshotValue {
        return when {
        element is JsonNull -> SnapshotValue.Null
            element is JsonObject -> {
                // 只接受 {"$blob":"<base64>"}
                val entries = element.entries
                if (entries.size != 1 || entries.single().key != BackupFormat.BLOB_KEY) {
                    throw BackupFormatException("BACKUP_VALUE_INVALID")
                }
                val b64 = entries.single().value.jsonPrimitive?.content
                if (b64.isNullOrEmpty()) throw BackupFormatException("BACKUP_VALUE_INVALID")
                val bytes = runCatching { java.util.Base64.getDecoder().decode(b64) }.getOrNull()
                    ?: throw BackupFormatException("BACKUP_VALUE_INVALID")
                if (bytes.size > BackupFormat.MAX_BLOB_BYTES) {
                    throw BackupFormatException("BACKUP_TOO_LARGE")
                }
                SnapshotValue.BlobValue(b64)
            }
            element is JsonPrimitive -> {
                val p = element
                val content = p.content
                if (p.isString) {
                    if (content.length > BackupFormat.MAX_STRING_LENGTH) {
                        throw BackupFormatException("BACKUP_TOO_LARGE")
                    }
                    SnapshotValue.TextValue(content)
                } else {
                    val long = runCatching { content.toLong() }.getOrNull()
                    if (long != null && INTEGER_PATTERN.matches(content)) {
                        SnapshotValue.IntValue(long)
                    } else {
                        val d = runCatching { content.toDouble() }.getOrNull()
                            ?: throw BackupFormatException("BACKUP_VALUE_INVALID")
                        SnapshotValue.RealValue(d)
                    }
                }
            }
            else -> throw BackupFormatException("BACKUP_VALUE_INVALID")
        }
    }

    private fun encodeValue(value: SnapshotValue): kotlinx.serialization.json.JsonElement = when (value) {
        SnapshotValue.Null -> JsonNull
        is SnapshotValue.IntValue -> JsonPrimitive(value.value)
        is SnapshotValue.RealValue -> JsonPrimitive(value.value)
        is SnapshotValue.TextValue -> {
            if (value.value.length > BackupFormat.MAX_STRING_LENGTH) {
                throw BackupFormatException("BACKUP_TOO_LARGE")
            }
            JsonPrimitive(value.value)
        }
        is SnapshotValue.BlobValue -> {
            if (java.util.Base64.getDecoder().decode(value.base64).size > BackupFormat.MAX_BLOB_BYTES) {
                throw BackupFormatException("BACKUP_TOO_LARGE")
            }
            buildJsonObject { put(BackupFormat.BLOB_KEY, JsonPrimitive(value.base64)) }
        }
    }

    /** 校验 schemaVersion 是否与当前数据库一致；不一致抛 [BackupFormatException]。 */
    fun validateSchema(snapshot: BackupSnapshot, expectedSchemaVersion: Int) {
        if (snapshot.schemaVersion != expectedSchemaVersion) {
            throw BackupFormatException("BACKUP_SCHEMA_MISMATCH")
        }
    }

    /** 预览：解码后统计，不修改数据库；schema 不匹配只作为 warning。 */
    fun preview(bytes: ByteArray, expectedSchemaVersion: Int?): BackupPreview {
        val snapshot = decode(bytes)
        val warnings = mutableListOf<String>()
        if (expectedSchemaVersion != null && snapshot.schemaVersion != expectedSchemaVersion) {
            warnings.add("schema mismatch: snapshot=${snapshot.schemaVersion} expected=$expectedSchemaVersion")
        }
        return BackupPreview(
            createdAt = snapshot.createdAt,
            schemaVersion = snapshot.schemaVersion,
            tableCount = snapshot.tables.size,
            rowCount = snapshot.tables.sumOf { it.rows.size },
            tableNames = snapshot.tables.map { it.name },
            schemaMatches = expectedSchemaVersion == null || snapshot.schemaVersion == expectedSchemaVersion,
            warnings = warnings,
        )
    }

    fun isAllowedTable(name: String): Boolean = name in allowedTables && isValidIdentifier(name)

    fun isForbiddenColumn(name: String): Boolean = forbiddenColumns.contains(name.trim().lowercase())

    fun isValidIdentifier(name: String): Boolean = identifier.matches(name)

    private val INTEGER_PATTERN = Regex("-?\\d+")
}
