package com.zhuli.assistant.core.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.DiagnosticEventEntity
import com.zhuli.assistant.core.data.db.SettingValueEntity
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.db.ZhuliDatabaseFactory
import com.zhuli.assistant.core.data.keystore.DatabasePassphraseStore
import com.zhuli.assistant.core.data.keystore.KeystoreCipher
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class DatabaseEncryptionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "zhuli_test_encrypted.db"
    private val prefsName = "zhuli_db_key_test"
    private val keyAlias = "zhuli.test.db.passphrase.v1"
    private lateinit var passphraseStore: DatabasePassphraseStore

    @Before
    fun setUp() {
        deleteDatabaseFiles()
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
        deleteKeystoreAlias()
        passphraseStore = DatabasePassphraseStore(context, KeystoreCipher(keyAlias), prefsName)
        System.loadLibrary("sqlcipher")
    }

    @After
    fun tearDown() {
        deleteDatabaseFiles()
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
        deleteKeystoreAlias()
    }

    private fun passphrase(): ByteArray = when (val outcome = passphraseStore.loadOrCreate()) {
        is DatabasePassphraseStore.Outcome.Ready -> outcome.passphrase
        is DatabasePassphraseStore.Outcome.Blocked -> error(outcome.code)
    }

    @Test
    fun createsEncryptedDatabaseReopensItAndFileContainsNoPlaintext() {
        val passphrase = passphrase()
        val canary = "CANARY_MARKER_9f3a7c"
        val db = ZhuliDatabaseFactory.create(context, passphrase, dbName)
        runBlocking {
            db.diagnosticsDao().insert(
                DiagnosticEventEntity(
                    occurredAt = 1_700_000_000_000L,
                    severity = "INFO",
                    category = "TEST",
                    code = "CANARY",
                    attributes = "marker=$canary",
                ),
            )
        }
        db.close()

        assertThat(ZhuliDatabaseFactory.looksLikePlaintextSqlite(context, dbName)).isFalse()
        val bytesOnDisk = allDatabaseBytesAsLatin1()
        assertThat(bytesOnDisk).doesNotContain("SQLite format 3")
        assertThat(bytesOnDisk).doesNotContain("CANARY_MARKER_9f3a7c")
        assertThat(bytesOnDisk).doesNotContain("CANARY")

        // 模拟进程重启后的重新打开：必须使用同一 Keystore 包装口令解密成功。
        val reopened = ZhuliDatabaseFactory.create(context, passphrase, dbName)
        val rows = runBlocking { reopened.diagnosticsDao().recent(10) }
        assertThat(rows.map { it.code }).containsExactly("CANARY")
        assertThat(rows.first().attributes).isEqualTo("marker=$canary")
        reopened.close()
    }

    @Test
    fun wrongPassphraseCannotOpenAndDoesNotDestroyData() {
        val passphrase = passphrase()
        val db = ZhuliDatabaseFactory.create(context, passphrase, dbName)
        runBlocking {
            db.diagnosticsDao().insert(
                DiagnosticEventEntity(
                    occurredAt = 1L,
                    severity = "INFO",
                    category = "TEST",
                    code = "KEEP_ME",
                ),
            )
        }
        db.close()

        val wrong = ZhuliDatabaseFactory.create(context, ByteArray(32) { 7 }, dbName)
        val openResult = runCatching { wrong.openHelper.writableDatabase }
        assertThat(openResult.isFailure).isTrue()
        runCatching { wrong.close() }

        val reopened = ZhuliDatabaseFactory.create(context, passphrase, dbName)
        val rows = runBlocking { reopened.diagnosticsDao().recent(10) }
        assertThat(rows.map { it.code }).containsExactly("KEEP_ME")
        reopened.close()
    }

    @Test
    fun closedFileBackupRestoreKeepsEncryptionAndData() {
        val passphrase = passphrase()
        val db = ZhuliDatabaseFactory.create(context, passphrase, dbName)
        runBlocking {
            db.diagnosticsDao().insert(
                DiagnosticEventEntity(
                    occurredAt = 10L,
                    severity = "INFO",
                    category = "TEST",
                    code = "BEFORE_BACKUP",
                ),
            )
        }
        db.close()

        val backupDir = File(context.cacheDir, "zhuli_test_backup").apply {
            deleteRecursively()
            mkdirs()
        }
        copyDatabaseFiles(backupDir)

        // 备份后继续写入，再恢复备份；恢复后应回到备份时刻的状态。
        val mutated = ZhuliDatabaseFactory.create(context, passphrase, dbName)
        runBlocking {
            mutated.diagnosticsDao().insert(
                DiagnosticEventEntity(
                    occurredAt = 20L,
                    severity = "INFO",
                    category = "TEST",
                    code = "AFTER_BACKUP",
                ),
            )
        }
        mutated.close()

        deleteDatabaseFiles()
        restoreDatabaseFiles(backupDir)

        val restored = ZhuliDatabaseFactory.create(context, passphrase, dbName)
        val rows = runBlocking { restored.diagnosticsDao().recent(10) }
        assertThat(rows.map { it.code }).containsExactly("BEFORE_BACKUP")
        restored.close()
        assertThat(ZhuliDatabaseFactory.looksLikePlaintextSqlite(context, dbName)).isFalse()
        backupDir.deleteRecursively()
    }

    @Test
    fun migratesEncryptedV1SchemaToCurrentAndPreservesRows() {
        val passphrase = passphrase()
        val file = context.getDatabasePath(dbName)
        file.parentFile?.mkdirs()
        val identityHash = readV1IdentityHash()

        val raw = SQLiteDatabase.openOrCreateDatabase(file, passphrase, null, null)
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `diagnostic_event` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`occurredAt` INTEGER NOT NULL, " +
                "`severity` TEXT NOT NULL, " +
                "`category` TEXT NOT NULL, " +
                "`code` TEXT NOT NULL, " +
                "`attributes` TEXT)",
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_diagnostic_event_occurredAt` ON `diagnostic_event` (`occurredAt`)",
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_diagnostic_event_category_code` ON `diagnostic_event` (`category`, `code`)",
        )
        raw.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES(42, '$identityHash')",
        )
        raw.execSQL(
            "INSERT INTO diagnostic_event (occurredAt, severity, category, code, attributes) " +
                "VALUES (123, 'INFO', 'TEST', 'LEGACY_ROW', 'v=1')",
        )
        raw.version = 1
        raw.close()

        val migrated = ZhuliDatabaseFactory.create(context, passphrase, dbName)
        val version = migrated.openHelper.writableDatabase.version
        assertThat(version).isEqualTo(com.zhuli.assistant.core.data.db.ZhuliDatabase.VERSION)
        val rows = runBlocking { migrated.diagnosticsDao().recent(10) }
        assertThat(rows.map { it.code }).containsExactly("LEGACY_ROW")
        runBlocking {
            migrated.settingsDao().upsert(SettingValueEntity("appearance.theme", "DARK", 99L, "TEST"))
            assertThat(migrated.settingsDao().get("appearance.theme")?.value).isEqualTo("DARK")
            migrated.providerDao().upsert(
                com.zhuli.assistant.core.data.db.ProviderConfigEntity(
                    id = "default",
                    displayName = "migrated",
                    baseUrl = "https://example.com/v1",
                    modelId = "m",
                    enabled = true,
                    inputPriceMicrosPerMillionTokens = 0,
                    outputPriceMicrosPerMillionTokens = 0,
                    updatedAt = 100L,
                ),
            )
            assertThat(migrated.providerDao().get("default")?.displayName).isEqualTo("migrated")
            migrated.sourceDao().upsert(
                com.zhuli.assistant.core.data.db.SourceRecordEntity(
                    id = "migrated-source",
                    sourceType = "SHARE",
                    sourceRef = "test",
                    sourceKey = "share:migrated",
                    capturedAt = 1L,
                    contentType = "TEXT",
                    contentText = "合成迁移测试文本",
                    contentHash = "hash",
                    originPackage = null,
                    title = null,
                    privacyLevel = "D2",
                    retentionPolicy = "DEFAULT",
                    metadataJson = null,
                    deletedAt = null,
                    createdAt = 1L,
                ),
            )
            assertThat(migrated.sourceDao().get("migrated-source")?.contentText).isEqualTo("合成迁移测试文本")
            migrated.outboundAuditDao().insert(
                com.zhuli.assistant.core.data.db.OutboundAuditEntity(
                    requestId = "r",
                    providerId = "default",
                    modelId = "m",
                    purpose = "CHAT",
                    dataClass = "D2_SENSITIVE_PERSONAL",
                    schema = "OPENAI_CHAT_COMPLETIONS",
                    sourceIds = null,
                    scannedStringFields = 1,
                    redactedStringFields = 0,
                    scannedBytes = 10,
                    attachmentCount = 0,
                    allowed = true,
                    blockedReason = null,
                    recordedAt = 1L,
                ),
            )
            assertThat(migrated.outboundAuditDao().count()).isEqualTo(1)

            // v5 新表迁移后可写：记忆 / Agent / 后台 / 技能版本 / 经验。
            migrated.memoryFactDao().upsert(
                com.zhuli.assistant.core.data.db.MemoryFactEntity(
                    id = "migrated-fact",
                    memoryType = "FACT",
                    subjectEntityId = null,
                    subjectName = "用户",
                    predicate = "prefers",
                    qualifier = null,
                    value = "dark-mode",
                    scope = "GLOBAL",
                    scopeRef = null,
                    status = "ACTIVE",
                    confidence = 0.9,
                    basis = "USER_EXPLICIT",
                    validFrom = null,
                    validUntil = null,
                    observedAt = 1L,
                    updatedAt = 1L,
                    revision = 1,
                    sourceId = null,
                    tombstoneAt = null,
                    tombstoneReason = null,
                ),
            )
            assertThat(migrated.memoryFactDao().get("migrated-fact")?.value).isEqualTo("dark-mode")

            migrated.agentTaskDao().upsert(
                com.zhuli.assistant.core.data.db.AgentTaskEntity(
                    id = "migrated-task",
                    goal = "示例任务",
                    status = "CREATED",
                    providerId = "default",
                    modelId = "m",
                    planVersion = null,
                    modelCallCount = 0,
                    toolCallCount = 0,
                    maxModelCalls = 30,
                    maxToolCalls = 50,
                    lastErrorCode = null,
                    parentTaskId = null,
                    createdAt = 1L,
                    updatedAt = 1L,
                    finishedAt = null,
                ),
            )
            assertThat(migrated.agentTaskDao().get("migrated-task")?.goal).isEqualTo("示例任务")

            migrated.backgroundJobDao().upsert(
                com.zhuli.assistant.core.data.db.BackgroundJobEntity(
                    id = "migrated-job",
                    jobType = "BATCH_ANALYZE",
                    scopeId = null,
                    sourceRange = null,
                    status = "PENDING",
                    priority = 0,
                    createdAt = 1L,
                    notBefore = 1L,
                    lastAttemptAt = null,
                    attemptCount = 0,
                    maxAttempts = 3,
                    leaseOwner = null,
                    leaseExpiresAt = null,
                    progressCurrent = 0,
                    progressTotal = 0,
                    nextCursor = null,
                    lastErrorCode = null,
                    lastErrorAt = null,
                    finishedAt = null,
                    estimatedTokens = null,
                    estimatedCostMicros = null,
                    budgetPeriod = null,
                    dedupeKey = null,
                    payloadJson = null,
                    pausedReason = null,
                ),
            )
            assertThat(migrated.backgroundJobDao().get("migrated-job")?.status).isEqualTo("PENDING")

            migrated.skillRevisionDao().insert(
                com.zhuli.assistant.core.data.db.SkillRevisionEntity(
                    id = 0L,
                    skillId = "migrated-skill",
                    version = "1.0.0",
                    dslJson = "{}",
                    state = "DRAFT",
                    createdBy = "test",
                    approvedBy = null,
                    createdAt = 1L,
                    approvedAt = null,
                    testReportJson = null,
                    changeReason = null,
                ),
            )
            assertThat(migrated.skillRevisionDao().get("migrated-skill", "1.0.0")?.dslJson).isEqualTo("{}")

            migrated.learnedExperienceDao().upsert(
                com.zhuli.assistant.core.data.db.LearnedExperienceEntity(
                    id = "migrated-exp",
                    kind = "EXPERIENCE",
                    title = "示例经验",
                    content = "做 X 时先 Y",
                    aliasesJson = null,
                    scope = "GLOBAL",
                    confidence = 0.8,
                    status = "ACTIVE",
                    sourceEvidenceJson = null,
                    useCount = 0,
                    successCount = 0,
                    failureCount = 0,
                    lastUsedAt = null,
                    pinned = false,
                    createdAt = 1L,
                    updatedAt = 1L,
                    version = 1,
                    previousVersionId = null,
                ),
            )
            assertThat(migrated.learnedExperienceDao().get("migrated-exp")?.title).isEqualTo("示例经验")
        }
        migrated.close()
        assertThat(ZhuliDatabaseFactory.looksLikePlaintextSqlite(context, dbName)).isFalse()
    }

    private fun readV1IdentityHash(): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val databaseAssetFolder = "com.zhuli.assistant.core.data.db.ZhuliDatabase"
        val json = listOf(instrumentation.context, instrumentation.targetContext).firstNotNullOfOrNull { ctx ->
            listOf("$databaseAssetFolder/1.json", "1.json").firstNotNullOfOrNull { path ->
                runCatching { ctx.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
            }
        } ?: error("A0 schema asset 1.json is missing")
        return JSONObject(json).getJSONObject("database").getString("identityHash")
    }

    private fun databaseFiles(): List<File> {
        val dir = context.getDatabasePath(dbName).parentFile ?: return emptyList()
        return dir.listFiles()?.filter { it.name == dbName || it.name.startsWith("$dbName-") } ?: emptyList()
    }

    private fun deleteDatabaseFiles() {
        databaseFiles().forEach { it.delete() }
    }

    private fun copyDatabaseFiles(destination: File) {
        databaseFiles().forEach { source ->
            source.copyTo(File(destination, source.name), overwrite = true)
        }
    }

    private fun restoreDatabaseFiles(source: File) {
        val targetDir = context.getDatabasePath(dbName).parentFile ?: return
        source.listFiles()?.forEach { file ->
            file.copyTo(File(targetDir, file.name), overwrite = true)
        }
    }

    private fun allDatabaseBytesAsLatin1(): String {
        val builder = StringBuilder()
        databaseFiles().forEach { file ->
            builder.append(String(file.readBytes(), Charsets.ISO_8859_1))
        }
        return builder.toString()
    }

    private fun deleteKeystoreAlias() {
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(keyAlias)
        }
    }
}
