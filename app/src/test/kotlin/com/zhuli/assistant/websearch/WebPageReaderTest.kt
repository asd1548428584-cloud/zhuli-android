package com.zhuli.assistant.websearch

import com.google.common.truth.Truth.assertThat
import java.net.URI
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test

class WebPageReaderTest {
    private lateinit var server: MockWebServer

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stopServer() {
        server.shutdown()
    }

    private fun pageUrl(path: String = "/page"): String =
        server.url(path).toString()

    /** MockWebServer 跑在 localhost；网络层测试注入宽松主机策略以越过私网拦截。 */
    private fun permissiveReader(clock: () -> Long = { 0L }) =
        WebPageReader(clock = clock, isBlockedHost = { false })

    // ---- 纯解析：HtmlPageExtractor ----

    @Test
    fun extractorRemovesScriptStyleAndChrome() {
        val html = """
            <!DOCTYPE html>
            <html><head>
              <title>协程指南</title>
              <meta name="description" content="Kotlin 协程入门">
              <script>var a = 1;</script>
              <style>.x { color: red }</style>
            </head><body>
              <nav>导航链接</nav>
              <article>
                <p>第一段正文。</p>
                <script>var b = 2;</script>
                <p>第二段正文。</p>
              </article>
              <footer>页脚</footer>
            </body></html>
        """.trimIndent()
        val page = HtmlPageExtractor.extract(html, "https://example.com/a", "https://example.com/a", 123L)
            ?: error("extract returned null")
        assertThat(page.title).isEqualTo("协程指南")
        assertThat(page.description).isEqualTo("Kotlin 协程入门")
        assertThat(page.siteName).isEqualTo("example.com")
        assertThat(page.text).isEqualTo("第一段正文。 第二段正文。")
        assertThat(page.text).doesNotContain("var a")
        assertThat(page.text).doesNotContain("导航链接")
        assertThat(page.fetchedAt).isEqualTo(123L)
        assertThat(page.charCount).isEqualTo(page.text.length)
    }

    @Test
    fun extractorPrefersArticleOverBodyChrome() {
        val html = """
            <html><head><title>T</title></head><body>
            <header>站点头部</header>
            <main><p>正文内容</p></main>
            <aside>侧栏推荐</aside>
            </body></html>
        """.trimIndent()
        val page = HtmlPageExtractor.extract(html, "https://example.com", "https://example.com", 0L)
            ?: error("null")
        assertThat(page.text).isEqualTo("正文内容")
    }

    @Test
    fun extractorFallsBackToOgTitleAndDescription() {
        val html = """
            <html><head>
            <meta property="og:title" content="OG 标题">
            <meta property="og:description" content="OG 描述">
            </head><body><main><p>正文</p></main></body></html>
        """.trimIndent()
        val page = HtmlPageExtractor.extract(html, "https://example.com", "https://example.com", 0L)
            ?: error("null")
        assertThat(page.title).isEqualTo("OG 标题")
        assertThat(page.description).isEqualTo("OG 描述")
    }

    @Test
    fun extractorTruncatesTextAt12kChars() {
        val longText = "字".repeat(HtmlPageExtractor.MAX_TEXT_CHARS + 500)
        val html = "<html><head><title>t</title></head><body><main><p>$longText</p></main></body></html>"
        val page = HtmlPageExtractor.extract(html, "https://example.com", "https://example.com", 0L)
            ?: error("null")
        assertThat(page.text).hasLength(HtmlPageExtractor.MAX_TEXT_CHARS)
        assertThat(page.charCount).isEqualTo(HtmlPageExtractor.MAX_TEXT_CHARS)
    }

    @Test
    fun extractorReturnsNullForUnparseableContent() {
        assertThat(HtmlPageExtractor.extract("not html at all", "https://example.com", "https://example.com", 0L)).isNull()
    }

    @Test
    fun extractorReturnsNullWhenNoContentContainer() {
        // 无 article/main/body 容器（Jsoup 总会构造 body，此处给一个被清空的极端文档）。
        val html = "<html><head><title>t</title></head><body></body></html>"
        val page = HtmlPageExtractor.extract(html, "https://example.com", "https://example.com", 0L)
        // body 存在但无文字：text 为空串（read 层再映射为 EMPTY_CONTENT）。
        assertThat(page?.text).isEmpty()
    }

    // ---- 安全校验：纯函数 ----

    @Test
    fun rejectsPrivateAndLoopbackHosts() {
        val blocked = listOf(
            "http://localhost/x",
            "http://localhost./x",
            "http://127.0.0.1/x",
            "http://127.1.2.3/x",
            "http://10.0.0.1/x",
            "http://172.16.0.1/x",
            "http://172.31.255.255/x",
            "http://192.168.1.1/x",
            "http://169.254.169.254/latest/meta-data/",
            "http://myhost.local/x",
            "http://[::1]/x",
            "http://[::ffff:127.0.0.1]/x",
            "http://2130706433/x",
            "http://0x7f.0.0.1/x",
            "http://0177.0.0.1/x",
        )
        for (raw in blocked) {
            assertThat(UrlNormalization.isPrivateOrLoopback(URI(raw).host)).isTrue()
        }
        // 172.32 不在 16-31 段内、公网地址放行。
        assertThat(UrlNormalization.isPrivateOrLoopback("172.32.0.1")).isFalse()
        assertThat(UrlNormalization.isPrivateOrLoopback("example.com")).isFalse()
        assertThat(UrlNormalization.isPrivateOrLoopback("8.8.8.8")).isFalse()
    }

    @Test
    fun rejectsNonHttpSchemes() {
        assertThat(UrlNormalization.isReadablePageUrl("javascript:alert(1)")).isFalse()
        assertThat(UrlNormalization.isReadablePageUrl("file:///etc/passwd")).isFalse()
        assertThat(UrlNormalization.isReadablePageUrl("content://media/external/file")).isFalse()
        assertThat(UrlNormalization.isReadablePageUrl("")).isFalse()
        assertThat(UrlNormalization.isReadablePageUrl("https://example.com/a b")).isFalse()
        assertThat(UrlNormalization.isReadablePageUrl("https://example.com/a")).isTrue()
    }

    // ---- 网络层：MockWebServer ----

    @Test
    fun readsHtmlPageOverHttp() = runTest {
        server.enqueue(
            MockResponse()
                .setBody("<html><head><title>Mock 页</title></head><body><main><p>你好，世界。</p></main></body></html>")
                .addHeader("Content-Type", "text/html; charset=utf-8"),
        )
        val reader = permissiveReader { 42L }
        val result = reader.read(pageUrl())
        assertThat(result).isInstanceOf(PageReadResult.Success::class.java)
        val page = (result as PageReadResult.Success).page
        assertThat(page.title).isEqualTo("Mock 页")
        assertThat(page.text).isEqualTo("你好，世界。")
        assertThat(page.fetchedAt).isEqualTo(42L)
        val recorded: RecordedRequest = server.takeRequest()
        assertThat(recorded.getHeader("User-Agent")).isEqualTo(HttpDefaults.USER_AGENT)
        assertThat(recorded.path).startsWith("/page")
    }

    @Test
    fun followsRedirectThenReadsFinalPage() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/final"))
        server.enqueue(
            MockResponse()
                .setBody("<html><head><title>Final</title></head><body><main><p>最终正文</p></main></body></html>")
                .addHeader("Content-Type", "text/html; charset=utf-8"),
        )
        val reader = permissiveReader { 7L }
        val result = reader.read(pageUrl())
        assertThat(result).isInstanceOf(PageReadResult.Success::class.java)
        val page = (result as PageReadResult.Success).page
        assertThat(page.finalUrl).endsWith("/final")
        assertThat(page.text).isEqualTo("最终正文")
    }

    @Test
    fun rejectsRedirectBeyondThreeHops() = runTest {
        val base = pageUrl()
        // 4 次 302 后仍未到终页：第 5 次跟随被 MAX_REDIRECTS 拒绝。
        listOf("/r1", "/r2", "/r3", "/r4").forEach { path ->
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", path))
        }
        server.enqueue(MockResponse().setBody("<html><body></body></html>"))
        val reader = permissiveReader()
        val result = reader.read(base)
        assertThat(result).isEqualTo(PageReadResult.Failed(PageReadCodes.FETCH_FAILED))
    }

    @Test
    fun rejectsNonHtmlContentType() = runTest {
        server.enqueue(
            MockResponse()
                .setBody("%PDF-1.4 binary")
                .addHeader("Content-Type", "application/pdf"),
        )
        val reader = permissiveReader()
        val result = reader.read(pageUrl())
        assertThat(result).isEqualTo(PageReadResult.Failed(PageReadCodes.UNSUPPORTED_CONTENT))
    }

    @Test
    fun rejectsBodyOverTwoMb() = runTest {
        val big = "x".repeat(HttpDefaults.MAX_PAGE_BYTES + 1)
        server.enqueue(
            MockResponse()
                .setBody(big)
                .addHeader("Content-Type", "text/html; charset=utf-8"),
        )
        val reader = permissiveReader()
        val result = reader.read(pageUrl())
        assertThat(result).isEqualTo(PageReadResult.Failed(PageReadCodes.TOO_LARGE))
    }

    @Test
    fun httpErrorStatusMapsToHttpError() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("not found"))
        val reader = permissiveReader()
        val result = reader.read(pageUrl())
        assertThat(result).isEqualTo(PageReadResult.Failed(PageReadCodes.HTTP_ERROR))
    }

    @Test
    fun emptyBodyMapsToEmptyContent() = runTest {
        server.enqueue(MockResponse().setBody("   ").addHeader("Content-Type", "text/html; charset=utf-8"))
        val reader = permissiveReader()
        val result = reader.read(pageUrl())
        assertThat(result).isEqualTo(PageReadResult.Failed(PageReadCodes.EMPTY_CONTENT))
    }

    @Test
    fun localhostTargetIsBlockedWithoutNetwork() = runTest {
        val reader = WebPageReader()
        val result = reader.read("http://localhost:8080/secret")
        assertThat(result).isEqualTo(PageReadResult.Failed(PageReadCodes.PRIVATE_ADDRESS_BLOCKED))
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun invalidUrlMapsToInvalidUrl() = runTest {
        val reader = WebPageReader()
        assertThat(reader.read("ftp://example.com/a"))
            .isEqualTo(PageReadResult.Failed(PageReadCodes.INVALID_URL))
        assertThat(reader.read("  "))
            .isEqualTo(PageReadResult.Failed(PageReadCodes.INVALID_URL))
    }

    @Test
    fun plainTextPageIsReturnedAsText() = runTest {
        server.enqueue(
            MockResponse()
                .setBody("这是一段纯文本正文。")
                .addHeader("Content-Type", "text/plain; charset=utf-8"),
        )
        val reader = permissiveReader { 99L }
        val result = reader.read(pageUrl())
        assertThat(result).isInstanceOf(PageReadResult.Success::class.java)
        val page = (result as PageReadResult.Success).page
        assertThat(page.text).isEqualTo("这是一段纯文本正文。")
        assertThat(page.description).isNull()
        assertThat(page.siteName).isIn(listOf("localhost", "127.0.0.1"))
    }

    @Test
    fun urlWithSecretIsBlockedWithoutNetwork() = runTest {
        val reader = permissiveReader()
        val secretUrl = pageUrl("/leak") + "?k=" + "sk-" + "a".repeat(24)
        val result = reader.read(secretUrl)
        assertThat(result).isEqualTo(PageReadResult.Failed(PageReadCodes.SECRET_IN_URL))
        assertThat(server.requestCount).isEqualTo(0)
    }
}
