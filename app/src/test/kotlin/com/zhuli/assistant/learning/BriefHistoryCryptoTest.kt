package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** B1：简报历史加密与明文迁移测试。纯 Java File + AES-GCM，无 Android Context。 */
class BriefHistoryCryptoTest {

    @get:Rule
    val folder: TemporaryFolder = TemporaryFolder()

    private val key = ByteArray(32) { it.toByte() }

    private fun entry(text: String = "zhuli 今日简报内容", createdAt: Long = 1L) = BriefHistoryEntry(
        kind = "DAILY",
        text = text,
        source = BriefSource.AI.name,
        label = "AI 生成",
        createdAt = createdAt,
    )

    @Test
    fun encryptDecryptRoundtrip() {
        val text = "zhuli 简报 内容 123 中文"
        val enc = BriefHistoryCrypto.encrypt(text, key)
        assertThat(BriefHistoryCrypto.isEncrypted(enc)).isTrue()
        assertThat(enc).doesNotContain(text)
        assertThat(BriefHistoryCrypto.decrypt(enc, key)).isEqualTo(text)
    }

    @Test
    fun decryptWithWrongKeyReturnsNull() {
        val enc = BriefHistoryCrypto.encrypt("secret", key)
        val wrong = ByteArray(32) { (it + 1).toByte() }
        assertThat(BriefHistoryCrypto.decrypt(enc, wrong)).isNull()
    }

    @Test
    fun storeEncryptsWhenKeyProvided() = runTest {
        val file = folder.newFile("brief-history.json")
        val store = BriefHistoryStore(file, key)
        store.append(entry("第一条", 10L))
        val raw = file.readText()
        assertThat(BriefHistoryCrypto.isEncrypted(raw)).isTrue()
        assertThat(raw).doesNotContain("第一条")
        val reloaded = BriefHistoryStore(file, key).load()
        assertThat(reloaded).hasSize(1)
        assertThat(reloaded.first().text).isEqualTo("第一条")
    }

    @Test
    fun legacyPlaintextIsReadThenMigratedToEncrypted() = runTest {
        val file = folder.newFile("brief-history.json")
        // 旧版明文历史。
        file.writeText(BriefHistoryCodec.encode(listOf(entry("旧明文", 5L))))
        val store = BriefHistoryStore(file, key)
        // 明文仍可读取。
        assertThat(store.load()).hasSize(1)
        // 一次写入后整体转为加密。
        store.append(entry("新条", 6L))
        assertThat(BriefHistoryCrypto.isEncrypted(file.readText())).isTrue()
        assertThat(BriefHistoryStore(file, key).load()).hasSize(2)
    }
}