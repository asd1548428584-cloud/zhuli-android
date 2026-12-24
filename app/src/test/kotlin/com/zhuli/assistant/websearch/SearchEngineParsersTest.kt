package com.zhuli.assistant.websearch

import com.google.common.truth.Truth.assertThat
import org.jsoup.Jsoup
import org.junit.Test

/**
 * 各引擎 HTML 解析测试。fixture 来源：
 * - Bing / 360：2026-12-24 主机实测返回片段裁剪（真实结构）；
 * - 其余引擎：公开 HTML 结构样例（主机实测超时/403，无法取到真实片段）。
 * 测试不依赖外网。
 */
class SearchEngineParsersTest {
    private fun parse(engine: SearchEngineId, html: String, query: String = "kotlin coroutines guide", limit: Int = 8): List<SearchHit> {
        val spec = SearchEngineRegistry.specOf(engine) ?: error("unknown engine $engine")
        val baseUrl = spec.buildUrl(query)
        return spec.parse(Jsoup.parse(html, baseUrl), baseUrl, limit)
    }

    @Test
    fun parsesBingResults() {
        // 真实抓取片段裁剪：b_algo + b_algoheader/h2 + b_caption。
        val html = """
            <html><head><title>kotlin coroutines guide - Bing</title></head><body><ul id="b_results">
            <li class="b_algo" data-id iid="SERP.5252">
              <div class="b_algoheader"><a href="https://kotlinlang.org/"><h2><strong>Kotlin</strong> Programming Language</h2></a></div>
              <div class="b_caption"><p class="b_lineclamp3">What 623 developers told us about AI-assisted workflows.</p></div>
            </li>
            <li class="b_algo">
              <div class="b_algoheader"><a href="https://www.runoob.com/kotlin/kotlin-tutorial.html"><h2>Kotlin 教程</h2></a></div>
              <div class="b_caption"><p class="b_lineclamp3">Kotlin 教程，提供的 division…</p></div>
            </li>
            </ul></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.BING, html)
        assertThat(hits).hasSize(2)
        assertThat(hits[0].title).isEqualTo("Kotlin Programming Language")
        assertThat(hits[0].url).isEqualTo("https://kotlinlang.org/")
        assertThat(hits[0].snippet).isEqualTo("What 623 developers told us about AI-assisted workflows.")
        assertThat(hits[0].engine).isEqualTo(SearchEngineId.BING)
        assertThat(hits[1].title).isEqualTo("Kotlin 教程")
    }

    @Test
    fun decodesBingRedirectToRealUrl() {
        // bing.com/ck/a?u=a1<urlsafe-base64> → https://example.com/path
        val b64 = "aHR0cHM6Ly9leGFtcGxlLmNvbS9wYXRo"
        val html = """
            <html><body><ul>
            <li class="b_algo"><div class="b_algoheader"><a href="https://www.bing.com/ck/a?!&amp;&amp;p=xx&amp;u=a1$b64"><h2>Example Domain</h2></a></div>
            <div class="b_caption"><p>Just a test page.</p></div></li>
            </ul></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.BING, html)
        assertThat(hits).hasSize(1)
        assertThat(hits[0].url).isEqualTo("https://example.com/path")
        assertThat(hits[0].title).isEqualTo("Example Domain")
    }

    @Test
    fun parsesSo360MobileResultsKeepingClickableJump() {
        // 真实抓取片段裁剪：m.so.com res-list + alink(jump?u=) + res-title + summary。
        val html = """
            <html><body>
            <div data-pcurl="https://www.jianshu.com/p/8248d2bbdbb6" class="g-card res-list">
              <a class="alink" href="https://m.so.com/jump?u=https%3A%2F%2Fwww.jianshu.com%2Fp%2F8248d2bbdbb6&amp;m=2a47ce&amp;from=m.so.com">
                <h3 class="res-title"><em>Kotlin</em> Coroutine 入门指南</h3>
              </a>
              <div class="summary">什么是 Coroutine Coroutine 能够解决什么问题</div>
              <div class="res-supplement"><cite><span class="res-site-name">简书</span></cite></div>
            </div>
            <div class="g-card res-list">
              <a class="alink" href="https://m.so.com/jump?u=https%3A%2F%2Fexample.com%2Fx&amp;m=9f8e">
                <h3 class="res-title">Example X</h3>
              </a>
              <div class="summary">Example summary text</div>
            </div>
            </body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.SO360, html)
        assertThat(hits).hasSize(2)
        assertThat(hits[0].title).isEqualTo("Kotlin Coroutine 入门指南")
        // 跳转链接保留可点击形态（真实目标在 u= 参数里）。
        assertThat(hits[0].url).startsWith("https://m.so.com/jump?u=https%3A%2F%2Fwww.jianshu.com%2Fp%2F8248d2bbdbb6")
        assertThat(hits[0].snippet).isEqualTo("什么是 Coroutine Coroutine 能够解决什么问题")
        assertThat(hits[1].url).startsWith("https://m.so.com/jump?u=https%3A%2F%2Fexample.com%2Fx")
    }

    @Test
    fun parsesBaiduResultsKeepingLinkRedirect() {
        val html = """
            <html><body><div id="content_left">
            <div class="result c-container">
              <h3 class="c-title"><a href="//www.baidu.com/link?url=abc123&amp;wd=kotlin">Kotlin 协程指南</a></h3>
              <div class="c-abstract">Kotlin 协程是 JVM 上的并发方案…</div>
            </div>
            <div class="result c-container">
              <h3 class="c-title"><a href="//baijiahao.baidu.com/s?id=12345">百家号：协程详解</a></h3>
              <div class="c-abstract">摘要内容…</div>
            </div>
            </div></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.BAIDU, html)
        assertThat(hits).hasSize(2)
        assertThat(hits[0].title).isEqualTo("Kotlin 协程指南")
        assertThat(hits[0].url).startsWith("https://www.baidu.com/link?url=abc123")
        assertThat(hits[1].url).startsWith("https://baijiahao.baidu.com/s?id=12345")
    }

    @Test
    fun parsesDuckDuckGoHtmlAndDecodesUddg() {
        val html = """
            <html><body>
            <div class="result results_links results_links_deep web-result">
              <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2F&amp;rut=xxx">Kotlinlang</a>
              <a class="result__snippet">The Kotlin programming language page.</a>
            </div>
            <div class="result">
              <a class="result__a" href="https://example.com/ddg-direct">Direct link</a>
              <a class="result__snippet">Direct snippet.</a>
            </div>
            </body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.DUCKDUCKGO_HTML, html)
        assertThat(hits).hasSize(2)
        assertThat(hits[0].url).isEqualTo("https://kotlinlang.org/")
        assertThat(hits[0].title).isEqualTo("Kotlinlang")
        assertThat(hits[1].url).isEqualTo("https://example.com/ddg-direct")
    }

    @Test
    fun parsesDuckDuckGoLiteTableRows() {
        val html = """
            <html><body><table id="links">
            <tr class="result">
              <td class="num">1</td>
              <td class="link"><a rel="nofollow" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Flite">Example Lite</a></td>
              <td class="snippet">Lite snippet text</td>
            </tr>
            </table></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.DUCKDUCKGO_LITE, html)
        assertThat(hits).hasSize(1)
        assertThat(hits[0].url).isEqualTo("https://example.com/lite")
        assertThat(hits[0].snippet).isEqualTo("Lite snippet text")
    }

    @Test
    fun parsesYahooResults() {
        val html = """
            <html><body><div class="dd">
            <h3><a href="https://example.com/yahoo">Yahoo result</a></h3>
            <p class="compText">Yahoo snippet text</p>
            </div></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.YAHOO, html)
        assertThat(hits).hasSize(1)
        assertThat(hits[0].title).isEqualTo("Yahoo result")
        assertThat(hits[0].url).isEqualTo("https://example.com/yahoo")
        assertThat(hits[0].snippet).isEqualTo("Yahoo snippet text")
    }

    @Test
    fun parsesMojeekResults() {
        val html = """
            <html><body><ul class="results-standard">
            <li class="r"><a class="title" href="https://example.com/mojeek">Example Mojeek</a><p class="s">Mojeek snippet</p></li>
            </ul></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.MOJEEK, html)
        assertThat(hits).hasSize(1)
        assertThat(hits[0].title).isEqualTo("Example Mojeek")
        assertThat(hits[0].url).isEqualTo("https://example.com/mojeek")
        assertThat(hits[0].snippet).isEqualTo("Mojeek snippet")
    }

    @Test
    fun parsesBraveResults() {
        val html = """
            <html><body><div class="snippet">
            <a class="result-header" href="https://example.com/brave">Brave result</a>
            <p class="description">Brave snippet</p>
            </div></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.BRAVE, html)
        assertThat(hits).hasSize(1)
        assertThat(hits[0].title).isEqualTo("Brave result")
        assertThat(hits[0].url).isEqualTo("https://example.com/brave")
    }

    @Test
    fun parsesSearxngResults() {
        val html = """
            <html><body><article class="result">
            <h4><a href="https://example.com/searx">SearXNG result</a></h4>
            <p class="content">SearXNG snippet</p>
            </article></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.SEARXNG, html)
        assertThat(hits).hasSize(1)
        assertThat(hits[0].title).isEqualTo("SearXNG result")
        assertThat(hits[0].url).isEqualTo("https://example.com/searx")
    }

    @Test
    fun truncatedSnippetsAt240Chars() {
        val longSnippet = "x".repeat(500)
        val html = """
            <html><body><ul>
            <li class="b_algo"><div class="b_algoheader"><a href="https://example.com/long"><h2>Long</h2></a></div>
            <div class="b_caption"><p>$longSnippet</p></div></li>
            </ul></body></html>
        """.trimIndent()
        val hits = parse(SearchEngineId.BING, html)
        assertThat(hits[0].snippet).hasLength(240)
    }

    @Test
    fun blockedCaptchaPageIsDetected() {
        val captchaHtml = "<html><head><title>Captcha</title></head><body>verify</body></html>"
        val doc = Jsoup.parse(captchaHtml)
        assertThat(SearchEngineRegistry.isBlockedPage(doc)).isTrue()

        val robotHtml = "<html><head><title>Are you a robot?</title></head><body>?</body></html>"
        assertThat(SearchEngineRegistry.isBlockedPage(Jsoup.parse(robotHtml))).isTrue()

        val normalHtml = "<html><head><title>Search results</title></head><body>ok</body></html>"
        assertThat(SearchEngineRegistry.isBlockedPage(Jsoup.parse(normalHtml))).isFalse()
    }

    @Test
    fun emptyOrGarbageHtmlYieldsNoHits() {
        assertThat(parse(SearchEngineId.BING, "<html><body>nothing here</body></html>")).isEmpty()
        assertThat(parse(SearchEngineId.SO360, "")).isEmpty()
        assertThat(parse(SearchEngineId.DUCKDUCKGO_HTML, "not even html")).isEmpty()
    }
}
