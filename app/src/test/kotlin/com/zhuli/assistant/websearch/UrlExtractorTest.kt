package com.zhuli.assistant.websearch

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UrlExtractorTest {
    @Test
    fun extractsHttpUrlFromText() {
        val text = " Kotlin 协程指南见 https://kotlinlang.org/docs/coroutines-basics.html 详解"
        assertThat(UrlExtractor.firstUrl(text)).isEqualTo("https://kotlinlang.org/docs/coroutines-basics.html")
    }

    @Test
    fun stripsTrailingChinesePunctuation() {
        assertThat(UrlExtractor.firstUrl("参考 https://example.com/a。")).isEqualTo("https://example.com/a")
        assertThat(UrlExtractor.firstUrl("参考 https://example.com/a（详解）")).isEqualTo("https://example.com/a")
        assertThat(UrlExtractor.firstUrl("参考 https://example.com/a，")).isEqualTo("https://example.com/a")
    }

    @Test
    fun stripsAsciiTrailingPunctuation() {
        assertThat(UrlExtractor.firstUrl("see https://example.com/a.")).isEqualTo("https://example.com/a")
        assertThat(UrlExtractor.firstUrl("see https://example.com/a),")).isEqualTo("https://example.com/a")
    }

    @Test
    fun unwrapsWrappedUrl() {
        assertThat(UrlExtractor.firstUrl("《https://example.com/a》")).isEqualTo("https://example.com/a")
        assertThat(UrlExtractor.firstUrl("\"https://example.com/a\"")).isEqualTo("https://example.com/a")
    }

    @Test
    fun returnsAllUrlsInOrder() {
        val text = "先看 https://a.example/1 再看 https://b.example/2 最后 http://c.example/3"
        assertThat(UrlExtractor.allUrls(text)).containsExactly(
            "https://a.example/1",
            "https://b.example/2",
            "http://c.example/3",
        ).inOrder()
    }

    @Test
    fun dedupsRepeatedUrls() {
        val text = "https://example.com/a https://example.com/a"
        assertThat(UrlExtractor.allUrls(text)).containsExactly("https://example.com/a")
    }

    @Test
    fun returnsNullWhenNoUrl() {
        assertThat(UrlExtractor.firstUrl("没有任何链接，也没有域名")).isNull()
        assertThat(UrlExtractor.allUrls("普通一句话。")).isEmpty()
    }

    @Test
    fun doesNotMatchVersionNumbersOrFileNames() {
        // 版本号（数字 TLD）与文件名不应被当成裸域名。
        assertThat(UrlExtractor.allUrls("Kotlin 2.3.20 发布；readme.md 文件")).isEmpty()
    }

    @Test
    fun supportsBareDomainConservatively() {
        assertThat(UrlExtractor.firstUrl("详见 example.com/guide 页面")).isEqualTo("example.com/guide")
        assertThat(UrlExtractor.firstUrl("访问 example.com 了解")).isEqualTo("example.com")
    }

    @Test
    fun doesNotSupportNonHttpSchemes() {
        assertThat(UrlExtractor.allUrls("javascript:alert(1) file:///etc/passwd mailto:a@b.com")).isEmpty()
    }
}
