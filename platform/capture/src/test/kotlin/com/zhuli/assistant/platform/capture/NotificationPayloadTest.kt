package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** NotificationPayload 纯解析/合成/哈希单测（不依赖 Android）。 */
class NotificationPayloadTest {

    private fun payload(
        title: String? = null,
        text: String? = null,
        bigText: String? = null,
        textLines: List<String> = emptyList(),
        messages: List<MessagePart> = emptyList(),
        ongoing: Boolean = false,
        groupSummary: Boolean = false,
        category: String? = null,
        progress: Int = 0,
        progressMax: Int = 0,
        isMedia: Boolean = false,
        isClearable: Boolean = true,
    ) = NotificationPayload(
        packageName = "com.example.app",
        key = "key|1|2",
        postTime = 1700000000000L,
        title = title,
        text = text,
        bigText = bigText,
        textLines = textLines,
        messages = messages,
        ongoing = ongoing,
        groupSummary = groupSummary,
        category = category,
        isClearable = isClearable,
        progress = progress,
        progressMax = progressMax,
        isMedia = isMedia,
    )

    @Test
    fun `parseExtras extracts title text bigText and textLines`() {
        val extras = mapOf(
            NotificationKeys.EXTRA_TITLE to "标题",
            NotificationKeys.EXTRA_TEXT to "正文",
            NotificationKeys.EXTRA_BIG_TEXT to "大正文",
            NotificationKeys.EXTRA_TEXT_LINES to arrayOf("第一行", "第二行"),
        )
        val extracted = parseExtras(extras)
        assertThat(extracted.title).isEqualTo("标题")
        assertThat(extracted.text).isEqualTo("正文")
        assertThat(extracted.bigText).isEqualTo("大正文")
        assertThat(extracted.textLines).containsExactly("第一行", "第二行")
        assertThat(extracted.messages).isEmpty()
    }

    @Test
    fun `parseExtras extracts MessagingStyle messages`() {
        val extras = mapOf(
            NotificationKeys.EXTRA_MESSAGES to arrayOf(
                mapOf(
                    NotificationKeys.MESSAGE_KEY_SENDER to "张三",
                    NotificationKeys.MESSAGE_KEY_TEXT to "你在吗",
                    NotificationKeys.MESSAGE_KEY_TIMESTAMP to 1700000000000L,
                ),
                mapOf(
                    NotificationKeys.MESSAGE_KEY_TEXT to "在的",
                ),
            ),
        )
        val extracted = parseExtras(extras)
        assertThat(extracted.messages).hasSize(2)
        assertThat(extracted.messages[0].sender).isEqualTo("张三")
        assertThat(extracted.messages[0].text).isEqualTo("你在吗")
        assertThat(extracted.messages[0].timestampMillis).isEqualTo(1700000000000L)
        assertThat(extracted.messages[1].sender).isNull()
    }

    @Test
    fun `parseExtras ignores blank messages`() {
        val extras = mapOf(
            NotificationKeys.EXTRA_MESSAGES to arrayOf(mapOf(NotificationKeys.MESSAGE_KEY_TEXT to "  ")),
        )
        assertThat(parseExtras(extras).messages).isEmpty()
    }

    @Test
    fun `synthesis prefers MessagingStyle messages`() {
        val p = payload(messages = listOf(MessagePart("张三", "你好"), MessagePart("李四", "晚上一起吃饭")))
        val content = NotificationPayloadSynthesis.synthesizeContentText(p)
        assertThat(content).isEqualTo("张三: 你好\n李四: 晚上一起吃饭")
    }

    @Test
    fun `synthesis prefers bigText over text`() {
        val p = payload(title = "标题", text = "正文", bigText = "大正文")
        assertThat(NotificationPayloadSynthesis.synthesizeContentText(p)).isEqualTo("标题\n大正文")
    }

    @Test
    fun `synthesis falls back to text then textLines`() {
        val withText = payload(title = "T", text = "正文")
        assertThat(NotificationPayloadSynthesis.synthesizeContentText(withText)).isEqualTo("T\n正文")

        val withLines = payload(title = "T", textLines = listOf("行1", "行2"))
        assertThat(NotificationPayloadSynthesis.synthesizeContentText(withLines)).isEqualTo("T\n行1\n行2")
    }

    @Test
    fun `synthesis returns blank for empty notification`() {
        assertThat(NotificationPayloadSynthesis.synthesizeContentText(payload())).isEmpty()
    }

    @Test
    fun `synthesis truncates to limit`() {
        val p = payload(text = "a".repeat(5000))
        val content = NotificationPayloadSynthesis.synthesizeContentText(p, limit = 100)
        assertThat(content.length).isEqualTo(100)
    }

    @Test
    fun `contentHash is stable and differs for different content`() {
        val a = NotificationPayloadSynthesis.contentHash("hello")
        val b = NotificationPayloadSynthesis.contentHash("hello")
        val c = NotificationPayloadSynthesis.contentHash("world")
        assertThat(a).isEqualTo(b)
        assertThat(a).isNotEqualTo(c)
        assertThat(a).hasLength(64)
    }

    @Test
    fun `sourceKey and sourceRef formats`() {
        assertThat(NotificationParser.sourceKeyOf("com.a", "key|1")).isEqualTo("com.a:key|1")
        assertThat(NotificationParser.sourceRefOf("key|1", 1700000000000L, "abcdef1234"))
            .isEqualTo("notification:key|1:1700000000000")
        assertThat(NotificationParser.sourceRefOf("key|1", 0L, "abcdef123456"))
            .isEqualTo("notification:key|1:abcdef123456")
    }

    @Test
    fun `content sensitive sourceKey embeds content hash tail`() {
        val hash = NotificationPayloadSynthesis.contentHash("content v1")
        assertThat(NotificationParser.sourceKeyOf("com.a", "key|1", hash))
            .isEqualTo("com.a:key|1:${hash.take(16)}")
        // 同 key 内容变化 → 新键，新内容不被唯一索引吞掉。
        val changed = NotificationPayloadSynthesis.contentHash("content v2")
        assertThat(NotificationParser.sourceKeyOf("com.a", "key|1", changed))
            .isNotEqualTo(NotificationParser.sourceKeyOf("com.a", "key|1", hash))
    }
}
