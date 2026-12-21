package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** NotificationFilter 噪声过滤单测（纯函数）。 */
class NotificationFilterTest {

    private fun payload(
        title: String? = "标题",
        text: String? = "正文",
        ongoing: Boolean = false,
        groupSummary: Boolean = false,
        category: String? = null,
        progress: Int = 0,
    progressMax: Int = 0,
    isMedia: Boolean = false,
    messages: List<MessagePart> = emptyList(),
    ) = NotificationPayload(
        packageName = "com.tencent.mm",
        key = "key|1",
        postTime = 1L,
        title = title,
        text = text,
        bigText = null,
        textLines = emptyList(),
        messages = messages,
        ongoing = ongoing,
        groupSummary = groupSummary,
        category = category,
        isClearable = true,
        progress = progress,
        progressMax = progressMax,
        isMedia = isMedia,
    )

    @Test
    fun `valid message is not noise`() {
        assertThat(NotificationFilter.isNoise(payload())).isFalse()
    }

    @Test
    fun `ongoing notification is noise`() {
        assertThat(NotificationFilter.isNoise(payload(ongoing = true))).isTrue()
    }

    @Test
    fun `group summary is noise`() {
        assertThat(NotificationFilter.isNoise(payload(groupSummary = true))).isTrue()
    }

    @Test
    fun `media notification is noise`() {
        assertThat(NotificationFilter.isNoise(payload(isMedia = true))).isTrue()
    }

    @Test
    fun `progress bar is noise`() {
        assertThat(NotificationFilter.isNoise(payload(progress = 50, progressMax = 100))).isTrue()
        assertThat(NotificationFilter.isNoise(payload(progressMax = 100))).isTrue()
    }

    @Test
    fun `call category is noise`() {
        assertThat(NotificationFilter.isNoise(payload(category = "call"))).isTrue()
    }

    @Test
    fun `battery category is noise`() {
        assertThat(NotificationFilter.isNoise(payload(category = "battery"))).isTrue()
    }

    @Test
    fun `service category is noise`() {
        assertThat(NotificationFilter.isNoise(payload(category = "service"))).isTrue()
    }

    @Test
    fun `progress category is noise`() {
        assertThat(NotificationFilter.isNoise(payload(category = "progress"))).isTrue()
    }

    @Test
    fun `empty content is noise`() {
        assertThat(NotificationFilter.isNoise(payload(title = null, text = null))).isTrue()
        assertThat(NotificationFilter.isNoise(payload(title = "  ", text = "   "))).isTrue()
    }

    @Test
    fun `message style content is not noise`() {
        val p = payload(
            title = null,
            text = null,
            messages = listOf(MessagePart("张三", "你好")),
        )
        assertThat(NotificationFilter.isNoise(p)).isFalse()
    }

    @Test
    fun `isContentEmpty covers textLines`() {
        val p = payload(title = null, text = null)
        assertThat(NotificationFilter.isContentEmpty(p)).isTrue()
    }
}
