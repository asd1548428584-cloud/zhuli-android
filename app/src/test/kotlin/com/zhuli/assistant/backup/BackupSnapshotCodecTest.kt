package com.zhuli.assistant.backup

import com.google.common.truth.Truth.assertThat
import java.util.Base64
import org.junit.Test

/**
 * 纯 JVM 备份快照编解码测试（不依赖 Android）。
 */
class BackupSnapshotCodecTest {

    private fun sampleSnapshot(): BackupSnapshot = BackupSnapshot(
        createdAt = 1_700_000_000_000L,
        schemaVersion = 5,
        tables = listOf(
            SnapshotTable(
                name = "setting_value",
                columns = listOf("settingId", "value", "updatedAt"),
                rows = listOf(
                    listOf(SnapshotValue.TextValue("theme"), SnapshotValue.TextValue("DARK"), SnapshotValue.IntValue(123L)),
                    listOf(SnapshotValue.Null, SnapshotValue.Null, SnapshotValue.IntValue(456L)),
                ),
            ),
            SnapshotTable(
                name = "memory_embedding",
                columns = listOf("id", "vector", "dimension"),
                rows = listOf(
                    listOf(SnapshotValue.IntValue(1L), SnapshotValue.BlobValue(blobBase64(byteArrayOf(1, 2, 3))), SnapshotValue.IntValue(3L)),
                ),
            ),
        ),
    )

    private fun blobBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    @Test
    fun roundTrip_preservesSnapshot() {
        val bytes = BackupSnapshotCodec.encode(sampleSnapshot())
        val decoded = BackupSnapshotCodec.decode(bytes)
        assertThat(decoded.createdAt).isEqualTo(1_700_000_000_000L)
        assertThat(decoded.schemaVersion).isEqualTo(5)
        assertThat(decoded.tables.map { it.name }).containsExactly("setting_value", "memory_embedding")
        assertThat(decoded.tables[0].rows[0][0]).isEqualTo(SnapshotValue.TextValue("theme"))
        assertThat(decoded.tables[1].rows[0][1]).isEqualTo(SnapshotValue.BlobValue(blobBase64(byteArrayOf(1, 2, 3))))
    }

    @Test
    fun roundTrip_nullValue() {
        val snap = BackupSnapshot(
            createdAt = 0L,
            schemaVersion = 5,
            tables = listOf(SnapshotTable("setting_value", listOf("v"), listOf(listOf(SnapshotValue.Null)))),
        )
        val decoded = BackupSnapshotCodec.decode(BackupSnapshotCodec.encode(snap))
        assertThat(decoded.tables[0].rows[0][0]).isEqualTo(SnapshotValue.Null)
    }

    @Test
    fun roundTrip_integerValue() {
        val snap = BackupSnapshot(
            createdAt = 0L,
            schemaVersion = 5,
            tables = listOf(SnapshotTable("setting_value", listOf("v"), listOf(listOf(SnapshotValue.IntValue(-42L))))),
        )
        val decoded = BackupSnapshotCodec.decode(BackupSnapshotCodec.encode(snap))
        assertThat(decoded.tables[0].rows[0][0]).isEqualTo(SnapshotValue.IntValue(-42L))
    }

    @Test
    fun roundTrip_realValue() {
        val snap = BackupSnapshot(
            createdAt = 0L,
            schemaVersion = 5,
            tables = listOf(SnapshotTable("setting_value", listOf("v"), listOf(listOf(SnapshotValue.RealValue(3.14))))),
        )
        val decoded = BackupSnapshotCodec.decode(BackupSnapshotCodec.encode(snap))
        assertThat(decoded.tables[0].rows[0][0]).isEqualTo(SnapshotValue.RealValue(3.14))
    }

    @Test
    fun roundTrip_stringValue() {
        val snap = BackupSnapshot(
            createdAt = 0L,
            schemaVersion = 5,
            tables = listOf(SnapshotTable("setting_value", listOf("v"), listOf(listOf(SnapshotValue.TextValue("hello"))))),
        )
        val decoded = BackupSnapshotCodec.decode(BackupSnapshotCodec.encode(snap))
        assertThat(decoded.tables[0].rows[0][0]).isEqualTo(SnapshotValue.TextValue("hello"))
    }

    @Test
    fun roundTrip_blobValue() {
        val bytes = byteArrayOf(9, 8, 7, 6)
        val snap = BackupSnapshot(
            createdAt = 0L,
            schemaVersion = 5,
            tables = listOf(SnapshotTable("memory_embedding", listOf("v"), listOf(listOf(SnapshotValue.BlobValue(blobBase64(bytes)))))),
        )
        val decoded = BackupSnapshotCodec.decode(BackupSnapshotCodec.encode(snap))
        assertThat(decoded.tables[0].rows[0][0]).isEqualTo(SnapshotValue.BlobValue(blobBase64(bytes)))
    }

    @Test
    fun preview_countsAndNames() {
        val preview = BackupSnapshotCodec.preview(BackupSnapshotCodec.encode(sampleSnapshot()), 5)
        assertThat(preview.tableCount).isEqualTo(2)
        assertThat(preview.rowCount).isEqualTo(3)
        assertThat(preview.tableNames).containsExactly("setting_value", "memory_embedding")
        assertThat(preview.schemaMatches).isTrue()
        assertThat(preview.warnings).isEmpty()
    }

    @Test
    fun preview_schemaMismatchWarnsOnly() {
        val preview = BackupSnapshotCodec.preview(BackupSnapshotCodec.encode(sampleSnapshot()), 6)
        assertThat(preview.schemaMatches).isFalse()
        assertThat(preview.warnings).isNotEmpty()
    }

    @Test
    fun decode_rejectsUnknownFormat() {
        val bad = """{"format":"other","formatVersion":1,"createdAt":1,"schemaVersion":5,"tables":[]}"""
            .toByteArray()
        assertThat(catchCode { BackupSnapshotCodec.decode(bad) }).isEqualTo("BACKUP_UNSUPPORTED_FORMAT")
    }

    @Test
    fun decode_rejectsUnknownFormatVersion() {
        val bad = """{"format":"zhuli-backup-snapshot","formatVersion":2,"createdAt":1,"schemaVersion":5,"tables":[]}"""
            .toByteArray()
        assertThat(catchCode { BackupSnapshotCodec.decode(bad) }).isEqualTo("BACKUP_UNSUPPORTED_FORMAT")
    }

    @Test
    fun decode_rejectsInvalidJson() {
        val bad = "{not json".toByteArray()
        assertThat(catchCode { BackupSnapshotCodec.decode(bad) }).isEqualTo("BACKUP_FORMAT_INVALID")
    }

    @Test
    fun decode_rejectsUnknownTable() {
        val bad = """{"format":"zhuli-backup-snapshot","formatVersion":1,"createdAt":1,"schemaVersion":5,"tables":[{"name":"evil_table","columns":["x"],"rows":[]}]}"""
            .toByteArray()
        assertThat(catchCode { BackupSnapshotCodec.decode(bad) }).isEqualTo("BACKUP_TABLE_NOT_ALLOWED")
    }

    @Test
    fun decode_rejectsForbiddenColumn() {
        val bad = """{"format":"zhuli-backup-snapshot","formatVersion":1,"createdAt":1,"schemaVersion":5,"tables":[{"name":"provider_config","columns":["apiKey"],"rows":[]}]}"""
            .toByteArray()
        assertThat(catchCode { BackupSnapshotCodec.decode(bad) }).isEqualTo("BACKUP_COLUMN_INVALID")
    }

    @Test
    fun decode_rejectsRowColumnMismatch() {
        val bad = """{"format":"zhuli-backup-snapshot","formatVersion":1,"createdAt":1,"schemaVersion":5,"tables":[{"name":"setting_value","columns":["a","b"],"rows":[["x"]]}]}"""
            .toByteArray()
        assertThat(catchCode { BackupSnapshotCodec.decode(bad) }).isEqualTo("BACKUP_ROW_MISMATCH")
    }

    @Test
    fun dependencyOrder_parentsBeforeChildren() {
        assertThat(BackupTableOrder.index("conversation")).isLessThan(BackupTableOrder.index("message"))
        assertThat(BackupTableOrder.index("source_record")).isLessThan(BackupTableOrder.index("source_segment"))
        assertThat(BackupTableOrder.index("memory_fact")).isLessThan(BackupTableOrder.index("memory_evidence"))
        assertThat(BackupTableOrder.index("skill")).isLessThan(BackupTableOrder.index("skill_revision"))
        assertThat(BackupTableOrder.index("workflow")).isLessThan(BackupTableOrder.index("workflow_revision"))
        assertThat(BackupTableOrder.DELETE_ORDER.first()).isEqualTo("backup_manifest")
    }

    @Test
    fun validateSchema_mismatchThrows() {
        val snap = sampleSnapshot()
        val ex = catchCode { BackupSnapshotCodec.validateSchema(snap, 6) }
        assertThat(ex).isEqualTo("BACKUP_SCHEMA_MISMATCH")
        catchCode { BackupSnapshotCodec.validateSchema(snap, 5) }
    }

    @Test
    fun isAllowedTable_rejectsUnknown() {
        assertThat(BackupSnapshotCodec.isAllowedTable("setting_value")).isTrue()
        assertThat(BackupSnapshotCodec.isAllowedTable("evil_table")).isFalse()
        assertThat(BackupSnapshotCodec.isAllowedTable("drop table")).isFalse()
    }

    @Test
    fun encode_rejectsOversizedString() {
        val big = "x".repeat(BackupFormat.MAX_STRING_LENGTH + 1)
        val snap = BackupSnapshot(
            createdAt = 0L,
            schemaVersion = 5,
            tables = listOf(SnapshotTable("setting_value", listOf("v"), listOf(listOf(SnapshotValue.TextValue(big))))),
        )
        assertThat(catchCode { BackupSnapshotCodec.encode(snap) }).isEqualTo("BACKUP_TOO_LARGE")
    }

    @Test
    fun decode_rejectsOversizedContainer() {
        val big = ByteArray(BackupFormat.MAX_SNAPSHOT_BYTES + 1)
        assertThat(catchCode { BackupSnapshotCodec.decode(big) }).isEqualTo("BACKUP_TOO_LARGE")
    }

    @Test
    fun decode_rejectsBadBlobMarker() {
        val bad = """{"format":"zhuli-backup-snapshot","formatVersion":1,"createdAt":1,"schemaVersion":5,"tables":[{"name":"memory_embedding","columns":["v"],"rows":[[{"evil":"eA=="}]]}]}"""
            .toByteArray()
        assertThat(catchCode { BackupSnapshotCodec.decode(bad) }).isEqualTo("BACKUP_VALUE_INVALID")
    }

    @Test
    fun decode_rejectsInvalidBlobBase64() {
        val bad = """{"format":"zhuli-backup-snapshot","formatVersion":1,"createdAt":1,"schemaVersion":5,"tables":[{"name":"memory_embedding","columns":["v"],"rows":[[{"${'$'}blob":"!!!not-base64!!!"}]]}]}"""
            .toByteArray()
        assertThat(catchCode { BackupSnapshotCodec.decode(bad) }).isEqualTo("BACKUP_VALUE_INVALID")
    }

    private fun catchCode(block: () -> Unit): String = try {
        block()
        "NO_EXCEPTION"
    } catch (e: BackupFormatException) {
        e.code
    }
}
