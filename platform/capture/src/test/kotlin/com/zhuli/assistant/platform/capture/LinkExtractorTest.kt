package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** LinkExtractor 链接提取单测（纯函数）。 */
class LinkExtractorTest {

    @Test
    fun `extracts http url`() {
        val urls = LinkExtractor.extractUrls("请访问 https://example.com/a?b=1 谢谢")
        assertThat(urls).containsExactly("https://example.com/a?b=1")
    }

    @Test
    fun `extracts https and http`() {
        val urls = LinkExtractor.extractUrls("http://a.org 与 https://b.org")
        assertThat(urls).containsExactly("http://a.org", "https://b.org")
    }

    @Test
    fun `extracts www domain`() {
        assertThat(LinkExtractor.extractUrls("见 www.example.com")).containsExactly("www.example.com")
    }

    @Test
    fun `trims trailing punctuation`() {
        val urls = LinkExtractor.extractUrls("链接 https://a.org。结束")
        assertThat(urls).containsExactly("https://a.org")
    }

    @Test
    fun `deduplicates repeated urls`() {
        val urls = LinkExtractor.extractUrls("https://a.com https://a.com")
        assertThat(urls).hasSize(1)
    }

    @Test
    fun `returns empty for plain text`() {
        assertThat(LinkExtractor.extractUrls("今天没有链接")).isEmpty()
        assertThat(LinkExtractor.extractUrls("")).isEmpty()
    }

    @Test
    fun `keeps order of multiple urls`() {
        val urls = LinkExtractor.extractUrls("先 https://first.com 后 https://second.com")
        assertThat(urls).containsExactly("https://first.com", "https://second.com")
    }
}
