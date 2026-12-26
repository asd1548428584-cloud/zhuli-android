package com.zhuli.assistant.websearch

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** 全部走注入的假 fetcher，不触达网络。 */
class WebSearchServiceTest {
    private class Harness(
        val htmlByEngine: Map<SearchEngineId, String?>,
        val clock: () -> Long = { 1_000L },
        engines: List<SearchEngineId> = SearchEngineRegistry.DEFAULT_ENGINES,
    ) {
        val calls = mutableListOf<SearchEngineId>()
        val auditEvents = mutableListOf<WebNetworkAuditEvent>()

        val service = WebSearchService(
            engines = engines,
            clock = clock,
            fetcher = WebSearchService.EngineFetcher { engine, _, _ ->
                calls += engine
                htmlByEngine[engine]
            },
            audit = WebNetworkAudit { auditEvents += it },
        )

        suspend fun search(query: String, maxResults: Int = 8): SearchOutcome =
            service.search(query, maxResults)
    }

    private fun bingHtml(vararg hits: Pair<String, String>): String {
        val items = hits.joinToString("") { (url, title) ->
            "<li class=\"b_algo\"><div class=\"b_algoheader\"><a href=\"$url\"><h2>$title</h2></a></div>" +
                "<div class=\"b_caption\"><p>snippet $title</p></div></li>"
        }
        return "<html><body><ul>$items</ul></body></html>"
    }

    @Test
    fun emptyQueryShortCircuitsWithoutNetwork() = runTest {
        val h = Harness(emptyMap())
        val outcome = h.search("   ")
        assertThat(outcome.errorCode).isEqualTo(SearchCodes.EMPTY_QUERY)
        assertThat(outcome.hits).isEmpty()
        assertThat(h.calls).isEmpty()
    }

    @Test
    fun blockedQueryShortCircuitsWithoutNetwork() = runTest {
        // 拼接构造敏感形态，避免真实样例入库。
        val secretQuery = "密钥 " + "sk-" + "a".repeat(24)
        val h = Harness(emptyMap())
        val outcome = h.search(secretQuery)
        assertThat(outcome.errorCode).isEqualTo(SearchCodes.QUERY_BLOCKED)
        assertThat(h.calls).isEmpty()
    }

    @Test
    fun outcomeMarksQueryRedactedForSensitiveShapes() = runTest {
        val h = Harness(emptyMap())
        val outcome = h.search("联系我 13812345678 协程")
        assertThat(outcome.queryRedacted).isTrue()
    }

    @Test
    fun plainQueryReachesEnginesUnchanged() = runTest {
        val html = bingHtml("https://example.com/a" to "A")
        val h = Harness(mapOf(SearchEngineId.BING to html))
        val outcome = h.search("kotlin coroutines")
        assertThat(outcome.hits).hasSize(1)
        assertThat(outcome.queryRedacted).isFalse()
    }

    @Test
    fun tier1SufficientSkipsTier2() = runTest {
        // Bing 给足 8 条；百度/360 失败；TIER2 不应被发起。
        val html = bingHtml(
            "https://example.com/1" to "One",
            "https://example.com/2" to "Two",
            "https://example.com/3" to "Three",
            "https://example.com/4" to "Four",
            "https://example.com/5" to "Five",
            "https://example.com/6" to "Six",
            "https://example.com/7" to "Seven",
            "https://example.com/8" to "Eight",
        )
        val h = Harness(
            mapOf(
                SearchEngineId.BING to html,
                SearchEngineId.BAIDU to null,
                SearchEngineId.SO360 to null,
            ),
        )
        val outcome = h.search("kotlin coroutines")
        assertThat(outcome.hits).hasSize(8)
        assertThat(outcome.enginesAttempted)
            .containsExactly(SearchEngineId.BING, SearchEngineId.BAIDU, SearchEngineId.SO360).inOrder()
        assertThat(outcome.enginesFailed).containsExactly(SearchEngineId.BAIDU, SearchEngineId.SO360)
        // TIER2 引擎一次都没被调用。
        assertThat(h.calls.none { it in SearchEngineRegistry.TIER2 }).isTrue()
    }

    @Test
    fun tier2RunsWhenTier1Insufficient() = runTest {
        val bingHtml = bingHtml("https://example.com/1" to "One")
        val ddgHtml = "<html><body><div class=\"result\"><a class=\"result__a\" href=\"https://example.com/2\">Two</a>" +
            "<a class=\"result__snippet\">s</a></div></body></html>"
        val h = Harness(
            mapOf(
                SearchEngineId.BING to bingHtml,
                SearchEngineId.DUCKDUCKGO_HTML to ddgHtml,
            ),
        )
        val outcome = h.search("kotlin coroutines", maxResults = 8)
        assertThat(outcome.hits.map { it.url })
            .containsExactly("https://example.com/1", "https://example.com/2")
        assertThat(h.calls).contains(SearchEngineId.DUCKDUCKGO_HTML)
    }

    @Test
    fun dedupsSameUrlAcrossEngines() = runTest {
        // 百度返回带尾斜杠的同一页面：规范化后与 Bing 的直链同键。
        val bingHtml = bingHtml("https://example.com/shared" to "Shared")
        val baiduHtml = """
            <html><body><div class="result c-container">
            <h3 class="c-title"><a href="https://example.com/shared/">Shared（百度）</a></h3>
            </div></body></html>
        """.trimIndent()
        val h = Harness(
            mapOf(
                SearchEngineId.BING to bingHtml,
                SearchEngineId.BAIDU to baiduHtml,
            ),
        )
        val outcome = h.search("shared")
        // 同一规范 URL 只保留一条（先到者 Bing）。
        assertThat(outcome.hits).hasSize(1)
        assertThat(outcome.hits[0].engine).isEqualTo(SearchEngineId.BING)
    }

    @Test
    fun dedupsSo360JumpByRealTarget() = runTest {
        // 两条不同的 360 跳转链接，真实目标相同 → 去重为一条。
        val so360Html = """
            <html><body>
            <div class="g-card res-list"><a class="alink" href="https://m.so.com/jump?u=https%3A%2F%2Fexample.com%2Fsame&amp;m=111">
            <h3 class="res-title">First</h3></a><div class="summary">s1</div></div>
            <div class="g-card res-list"><a class="alink" href="https://m.so.com/jump?u=https%3A%2F%2Fexample.com%2Fsame&amp;m=222">
            <h3 class="res-title">Second</h3></a><div class="summary">s2</div></div>
            </body></html>
        """.trimIndent()
        val bingHtml = bingHtml("https://example.com/other" to "Other")
        val h = Harness(mapOf(SearchEngineId.SO360 to so360Html, SearchEngineId.BING to bingHtml))
        val outcome = h.search("same")
        // TIER1 并发按引擎顺序合并：Bing 的 Other 先入表，360 的 First 后入（Second 被去重）。
        assertThat(outcome.hits.map { it.title }).containsExactly("Other", "First")
    }

    @Test
    fun allEnginesFailedYieldsAllEnginesFailed() = runTest {
        val h = Harness(
            mapOf(
                SearchEngineId.BING to null,
                SearchEngineId.BAIDU to null,
                SearchEngineId.SO360 to null,
                SearchEngineId.DUCKDUCKGO_HTML to null,
                SearchEngineId.DUCKDUCKGO_LITE to null,
                SearchEngineId.YAHOO to null,
                SearchEngineId.MOJEEK to null,
                SearchEngineId.BRAVE to null,
                SearchEngineId.SEARXNG to null,
            ),
        )
        val outcome = h.search("anything")
        assertThat(outcome.errorCode).isEqualTo(SearchCodes.ALL_ENGINES_FAILED)
        assertThat(outcome.hits).isEmpty()
        assertThat(outcome.enginesAttempted).hasSize(9)
        assertThat(outcome.enginesFailed).hasSize(9)
    }

    @Test
    fun captchaPageCountsAsEngineFailure() = runTest {
        val captcha = "<html><head><title>Captcha</title></head><body>verify</body></html>"
        val h = Harness(mapOf(SearchEngineId.BING to captcha))
        val outcome = h.search("kotlin")
        assertThat(outcome.errorCode).isEqualTo(SearchCodes.ALL_ENGINES_FAILED)
        assertThat(outcome.enginesFailed).contains(SearchEngineId.BING)
    }

    @Test
    fun validHtmlWithoutResultsYieldsNoResults() = runTest {
        val empty = "<html><head><title>results</title></head><body>no results here</body></html>"
        val h = Harness(mapOf(SearchEngineId.BING to empty), engines = listOf(SearchEngineId.BING))
        val outcome = h.search("nothing")
        assertThat(outcome.errorCode).isEqualTo(SearchCodes.NO_RESULTS)
        assertThat(outcome.enginesFailed).isEmpty()
    }

    @Test
    fun capsResultsAtMaxResults() = runTest {
        val urls = (1..10).map { "https://example.com/$it" }
        val html = bingHtml(*urls.zip(listOf("a", "b", "c", "d", "e", "f", "g", "h", "i", "j")).toTypedArray())
        val h = Harness(mapOf(SearchEngineId.BING to html))
        val outcome = h.search("kotlin", maxResults = 3)
        assertThat(outcome.hits).hasSize(3)
    }

    @Test
    fun cachesSameQueryWithinTtl() = runTest {
        val html = bingHtml("https://example.com/a" to "A")
        val calls = mutableListOf<SearchEngineId>()
        val service = WebSearchService(
            engines = listOf(SearchEngineId.BING),
            clock = { 1_000L },
            fetcher = WebSearchService.EngineFetcher { engine, _, _ ->
                calls += engine
                html
            },
        )
        val first = service.search("cache-me")
        val second = service.search("cache-me")
        assertThat(first.hits).hasSize(1)
        assertThat(second.hits).hasSize(1)
        // 第二次命中缓存，Bing 只被请求一次。
        assertThat(calls).containsExactly(SearchEngineId.BING)
    }

    // ---- R-09：出网审计 ----

    @Test
    fun engineRequestsAreAudited() = runTest {
        val html = bingHtml("https://example.com/a" to "A")
        val h = Harness(mapOf(SearchEngineId.BING to html), engines = listOf(SearchEngineId.BING))
        h.search("kotlin coroutines")
        assertThat(h.auditEvents).hasSize(1)
        val event = h.auditEvents.single()
        assertThat(event.purpose).isEqualTo(WebAuditPurposes.SEARCH_ENGINE)
        assertThat(event.host).isEqualTo("www.bing.com")
        assertThat(event.allowed).isTrue()
        assertThat(event.reason).isNull()
    }

    @Test
    fun failedEngineFetchIsAuditedAsBlocked() = runTest {
        val events = mutableListOf<WebNetworkAuditEvent>()
        val service = WebSearchService(
            engines = listOf(SearchEngineId.BING),
            fetcher = WebSearchService.EngineFetcher { _, _, _ -> throw IllegalStateException("boom") },
            audit = WebNetworkAudit { events += it },
        )
        val outcome = service.search("kotlin")
        assertThat(outcome.errorCode).isEqualTo(SearchCodes.ALL_ENGINES_FAILED)
        // 请求先记放行，取数失败后补一条阻断事件。
        assertThat(events.map { it.allowed }).containsExactly(true, false).inOrder()
        assertThat(events.last().reason).isEqualTo("engine-fetch-failed")
    }
}
