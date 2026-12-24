package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 简报历史存储测试：纯 Java File（无 Android Context），临时目录可跑 JVM。
 */
class BriefHistoryStoreTest {

    @get:Rule
    val folder: TemporaryFolder = TemporaryFolder()

    private fun entry(
        kind: String = "DAILY",
        text: String = "zhuli 今日简报内容",
        source: String = BriefSource.AI.name,
        createdAt: Long = 1_700_000_000_000L,
    ) = BriefHistoryEntry(
        kind = kind,
        text = text,
        source = source,
        label = if (source == BriefSource.AI.name) "AI 生成" else "本地模板（原因：未配置 API）",
        createdAt = createdAt,
    )

    @Test
    fun codecRoundtripKeepsAllFields() {
        val entries = listOf(
            entry(text = "第一条", createdAt = 1L),
            entry(kind = "WEEKLY", text = "第二条", source = BriefSource.LOCAL_FALLBACK.name, createdAt = 2L),
        )
        val decoded = BriefHistoryCodec.decode(BriefHistoryCodec.encode(entries))
        assertThat(decoded).hasSize(2)
        assertThat(decoded[0].text).isEqualTo("第一条")
        assertThat(decoded[1].kind).isEqualTo("WEEKLY")
        assertThat(decoded[1].source).isEqualTo(BriefSource.LOCAL_FALLBACK.name)
        assertThat(decoded[1].createdAt).isEqualTo(2L)
    }

    @Test
    fun codecIgnoresCorruptJson() {
        assertThat(BriefHistoryCodec.decode("{not json")).isEmpty()
        assertThat(BriefHistoryCodec.decode("[1,2,3]")).isEmpty()
        assertThat(BriefHistoryCodec.decode("[]")).isEmpty()
    }

    @Test
    fun codecIgnoresTruncatedJson() {
        val text = BriefHistoryCodec.encode(listOf(entry(), entry()))
        // 截断一半 → 非法 JSON → 整批忽略。
        assertThat(BriefHistoryCodec.decode(text.substring(0, text.length / 2))).isEmpty()
    }

    @Test
    fun storeAppendThenLoadAcrossInstances() = runTest {
        val file = folder.newFile("brief-history.json")
        val store = BriefHistoryStore(file)
        store.append(entry(text = "第一条", createdAt = 10L))
        store.append(entry(kind = "WEEKLY", text = "第二条", createdAt = 20L))

        val reloaded = BriefHistoryStore(file).load()
        assertThat(reloaded).hasSize(2)
        assertThat(reloaded.first().text).isEqualTo("第二条")
        assertThat(reloaded.last().text).isEqualTo("第一条")
    }

    @Test
    fun storeKeepsAtMost30Newest() = runTest {
        val file = folder.newFile("brief-history.json")
        val store = BriefHistoryStore(file)
        val many = (1..35).map { entry(text = "第 $it 条", createdAt = it.toLong()) }
        many.forEach { store.append(it) }

        val loaded = store.load()
        assertThat(loaded).hasSize(30)
        // 保留最新 30 条（createdAt 1..35 → 6..35）
        assertThat(loaded.first().createdAt).isEqualTo(35L)
        assertThat(loaded.last().createdAt).isEqualTo(6L)
    }

    @Test
    fun storeClearRemovesHistory() = runTest {
        val file = folder.newFile("brief-history.json")
        val store = BriefHistoryStore(file)
        store.append(entry())
        store.clear()
        assertThat(store.load()).isEmpty()
    }

    @Test
    fun storeLeavesNoTempFileBehind() = runTest {
        val file = folder.newFile("brief-history.json")
        val store = BriefHistoryStore(file)
        store.append(entry())
        val dir = file.parentFile
        val temps = dir.listFiles { f -> f.name.endsWith(".tmp") }?.toList().orEmpty()
        assertThat(temps).isEmpty()
        assertThat(file.length()).isGreaterThan(0L)
    }

    @Test
    fun storeLoadsEmptyWhenFileMissing() = runTest {
        val file = File(folder.root, "absent.json")
        assertThat(BriefHistoryStore(file).load()).isEmpty()
    }

    @Test
    fun entryPreviewTruncatesLongText() {
        val longText = "字".repeat(200)
        val preview = entry(text = longText).preview
        assertThat(preview.length).isLessThan(longText.length)
        assertThat(preview).endsWith("…")
    }
}
