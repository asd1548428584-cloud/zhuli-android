package com.zhuli.assistant.websearch

import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 无需 Key 的 HTML 搜索引擎注册表。
 *
 * 实测（2026-12-24，主机网络）：Bing / 百度 / 360 返回 200；DDG（HTML 与 Lite）、
 * Brave、SearXNG、Yahoo 超时；Mojeek 403（CAPTCHA）。全部适配器都实现，失败一律记录
 * [SearchEngineId] 进 enginesFailed，不向调用方抛异常。
 *
 * 分档（大陆网络优先）：TIER1 = Bing + 百度 + 360（先并发）；不足 maxResults 时再并发 TIER2。
 */
object HttpDefaults {
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"

    const val SEARCH_TIMEOUT_MILLIS = 7_000L
    const val PAGE_TIMEOUT_MILLIS = 10_000L
    const val MAX_PAGE_BYTES = 2_000_000
    const val MAX_REDIRECTS = 3
    const val MAX_TEXT_CHARS = 12_000
    const val SNIPPET_MAX_CHARS = 240

    /**
     * 搜索客户端：R-09 使用 [PublicDns]（只把已验证公网地址交给连接层）；
     * 关闭 OkHttp 自动跟随跳转——由 [WebSearchService] 手动逐跳校验后再发请求。
     */
    fun searchClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(SEARCH_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .readTimeout(SEARCH_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .writeTimeout(SEARCH_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(PublicDns())
        .build()

    /** 页面阅读：手动跟跳（最多 [MAX_REDIRECTS] 次，每次复验目标），超时 10s；DNS 收口到 [PublicDns]。 */
    fun pageClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(PAGE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .readTimeout(PAGE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .writeTimeout(PAGE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(PublicDns())
        .build()
}

object SearchEngineRegistry {
    data class Spec(
        val engine: SearchEngineId,
        val tier: Int,
        val buildUrl: (String) -> String,
        /** 搜索站自身的导航/聚合链接要过滤掉；按 host+path 判断。 */
        val isInternal: (host: String, path: String) -> Boolean,
        val parse: (Document, String, Int) -> List<SearchHit>,
    )

    val TIER1: List<SearchEngineId> = listOf(
        SearchEngineId.BING,
        SearchEngineId.BAIDU,
        SearchEngineId.SO360,
    )

    val TIER2: List<SearchEngineId> = listOf(
        SearchEngineId.DUCKDUCKGO_HTML,
        SearchEngineId.DUCKDUCKGO_LITE,
        SearchEngineId.YAHOO,
        SearchEngineId.MOJEEK,
        SearchEngineId.BRAVE,
        SearchEngineId.SEARXNG,
    )

    val DEFAULT_ENGINES: List<SearchEngineId> = TIER1 + TIER2

    private val specs: Map<SearchEngineId, Spec> = mapOf(
        SearchEngineId.BING to Spec(
            engine = SearchEngineId.BING,
            tier = 1,
            buildUrl = { q -> BING + encode(q) },
            isInternal = { host, _ ->
                host.equals("bing.com", true) || host.equals("microsoft.com", true) ||
                    host.equals("msn.com", true) || host.equals("go.microsoft.com", true)
            },
            parse = ::parseBing,
        ),
        SearchEngineId.BAIDU to Spec(
            engine = SearchEngineId.BAIDU,
            tier = 1,
            buildUrl = { q -> BAIDU + encode(q) },
            isInternal = { host, path ->
                // baidu.com/link?... 是结果跳转链接，保留可点击；其余百度自家导航过滤。
                host.equals("baidu.com", true) && !path.startsWith("/link")
            },
            parse = ::parseBaidu,
        ),
        SearchEngineId.SO360 to Spec(
            engine = SearchEngineId.SO360,
            tier = 1,
            buildUrl = { q -> SO360 + encode(q) },
            isInternal = { host, path ->
                // 桌面版导航/聚合全过滤；移动版只保留 /jump 结果跳转链接（可点击）。
                when {
                    host.equals("so.com", true) -> true
                    host.equals("m.so.com", true) -> !path.contains("/jump")
                    host.equals("360.cn", true) -> true
                    else -> false
                }
            },
            parse = ::parseSo360,
        ),
        SearchEngineId.DUCKDUCKGO_HTML to Spec(
            engine = SearchEngineId.DUCKDUCKGO_HTML,
            tier = 2,
            buildUrl = { q -> DUCKDUCKGO_HTML + encode(q) },
            isInternal = { host, _ ->
                host.equals("duckduckgo.com", true) || host.equals("duck.com", true)
            },
            parse = ::parseDuckDuckGoHtml,
        ),
        SearchEngineId.DUCKDUCKGO_LITE to Spec(
            engine = SearchEngineId.DUCKDUCKGO_LITE,
            tier = 2,
            buildUrl = { q -> DUCKDUCKGO_LITE + encode(q) },
            isInternal = { host, _ ->
                host.equals("duckduckgo.com", true) || host.equals("duck.com", true)
            },
            parse = ::parseDuckDuckGoLite,
        ),
        SearchEngineId.YAHOO to Spec(
            engine = SearchEngineId.YAHOO,
            tier = 2,
            buildUrl = { q -> YAHOO + encode(q) },
            isInternal = { host, _ ->
                host.equals("yahoo.com", true) || host.equals("search.yahoo.com", true)
            },
            parse = ::parseYahoo,
        ),
        SearchEngineId.MOJEEK to Spec(
            engine = SearchEngineId.MOJEEK,
            tier = 2,
            buildUrl = { q -> MOJEEK + encode(q) },
            isInternal = { host, _ -> host.equals("mojeek.com", true) },
            parse = ::parseMojeek,
        ),
        SearchEngineId.BRAVE to Spec(
            engine = SearchEngineId.BRAVE,
            tier = 2,
            buildUrl = { q -> BRAVE + encode(q) },
            isInternal = { host, _ -> host.equals("search.brave.com", true) || host.equals("brave.com", true) },
            parse = ::parseBrave,
        ),
        SearchEngineId.SEARXNG to Spec(
            engine = SearchEngineId.SEARXNG,
            tier = 2,
            buildUrl = { q -> SEARXNG + encode(q) },
            isInternal = { host, _ -> host.equals("searx.be", true) || host.equals("searxng", true) },
            parse = ::parseSearxng,
        ),
    )

    fun specOf(engine: SearchEngineId): Spec? = specs[engine]

    fun searchUrl(engine: SearchEngineId, query: String): String? =
        specs[engine]?.buildUrl(query)

    /** CAPTCHA / 反爬验证页：标题或结构命中即视为该引擎失败。 */
    fun isBlockedPage(doc: Document): Boolean {
        val title = doc.title().lowercase()
        return "captcha" in title ||
            "are you a robot" in title ||
            "verify you are human" in title ||
            "verify that you are human" in title ||
            doc.selectFirst(".captcha, #captcha, form[action*=captcha]") != null ||
            doc.selectFirst("noscript + form, .cf-anti-bot") != null
    }

    /** 统一收口：标题/URL 非空、非站内导航、摘要清洗截断。 */
    private fun collect(
        hits: MutableList<SearchHit>,
        spec: Spec,
        title: String,
        url: String,
        snippet: String,
        limit: Int,
    ) {
        val cleanTitle = compress(title)
        val cleanUrl = url.trim()
        if (cleanTitle.isEmpty() || cleanUrl.isEmpty()) return
        val parsed = runCatching { java.net.URI(cleanUrl) }.getOrNull() ?: return
        val host = parsed.host ?: return
        val path = parsed.rawPath ?: "/"
        if (spec.isInternal(host, path)) return
        hits += SearchHit(
            title = cleanTitle,
            url = cleanUrl,
            snippet = compress(snippet).take(HttpDefaults.SNIPPET_MAX_CHARS),
            engine = spec.engine,
        )
        if (hits.size >= limit) return
    }

    private fun compress(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    private fun encode(query: String): String =
        URLEncoder.encode(query, "UTF-8").replace("+", "%20")

    // ---- 各引擎解析（选择器基于公开 HTML 结构 + 2026-12-24 实测 Bing/360 片段） ----

    private fun parseBing(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.BING)
        for (block in doc.select("li.b_algo, div.b_algo")) {
            val anchor = block.selectFirst("h2 a") ?: block.selectFirst(".b_algoheader a") ?: continue
            var url = anchor.absUrl("href")
            if (url.isBlank()) url = block.selectFirst("a[href^=http]")?.absUrl("href").orEmpty()
            if (url.isBlank()) continue
            val decoded = UrlNormalization.decodeBingRedirect(url)
            if (decoded != null) url = decoded
            collect(hits, spec, anchor.text(), url, block.selectFirst(".b_caption p, .b_caption")?.text().orEmpty(), limit)
        }
        return hits
    }

    private fun parseBaidu(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.BAIDU)
        for (block in doc.select(".result, .c-container, .result-op")) {
            val anchor = block.selectFirst("h3 a") ?: continue
            val url = anchor.absUrl("href")
            val snippet = block.selectFirst(".c-abstract, .c-span-last, [class*=abstract]")?.text().orEmpty()
            collect(hits, spec, anchor.text(), url, snippet, limit)
        }
        return hits
    }

    private fun parseSo360(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.SO360)
        for (block in doc.select("div.res-list, li.res-list")) {
            val h3 = block.selectFirst("h3.res-title, .res-title")
            val anchor = h3?.parent() ?: block.selectFirst("a.res-title, a.alink[href*=jump]")
            val url = anchor?.absUrl("href").orEmpty()
            val title = anchor?.text()?.trim().orEmpty().ifEmpty { h3?.text().orEmpty() }
            val snippet = block.selectFirst(".summary, .res-con, .res-desc, .res-line-clamp")?.text().orEmpty()
            collect(hits, spec, title, url, snippet, limit)
        }
        return hits
    }

    private fun parseDuckDuckGoHtml(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.DUCKDUCKGO_HTML)
        for (block in doc.select("div.result, div.web-result")) {
            val anchor = block.selectFirst("a.result__a") ?: continue
            val raw = anchor.absUrl("href")
            val url = UrlNormalization.decodeDuckDuckGoRedirect(raw) ?: raw
            val snippet = block.selectFirst("a.result__snippet")?.text().orEmpty()
            collect(hits, spec, anchor.text(), url, snippet, limit)
        }
        return hits
    }

    private fun parseDuckDuckGoLite(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.DUCKDUCKGO_LITE)
        for (row in doc.select("table#links tr.result")) {
            val anchor = row.selectFirst("td.link a, a.link") ?: continue
            val snippet = row.selectFirst("td.snippet")?.text().orEmpty()
            val rawUrl = anchor.absUrl("href")
            val url = UrlNormalization.decodeDuckDuckGoRedirect(rawUrl) ?: rawUrl
            collect(hits, spec, anchor.text(), url, snippet, limit)
        }
        return hits
    }

    private fun parseYahoo(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.YAHOO)
        for (block in doc.select("div.dd, li.dd")) {
            val anchor = block.selectFirst("h3 a") ?: continue
            val snippet = block.selectFirst(".compText, p")?.text().orEmpty()
            collect(hits, spec, anchor.text(), anchor.absUrl("href"), snippet, limit)
        }
        return hits
    }

    private fun parseMojeek(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.MOJEEK)
        for (item in doc.select("ul.results-standard > li, li.r, article.result")) {
            val anchor = item.selectFirst("a.title") ?: continue
            val snippet = item.selectFirst("p.s, p.content")?.text().orEmpty()
            collect(hits, spec, anchor.text(), anchor.absUrl("href"), snippet, limit)
        }
        return hits
    }

    private fun parseBrave(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.BRAVE)
        for (block in doc.select("div.snippet")) {
            val anchor = block.selectFirst("a.result-header") ?: continue
            val snippet = block.selectFirst(".description, p")?.text().orEmpty()
            collect(hits, spec, anchor.text(), anchor.absUrl("href"), snippet, limit)
        }
        return hits
    }

    private fun parseSearxng(doc: Document, baseUrl: String, limit: Int): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val spec = specs.getValue(SearchEngineId.SEARXNG)
        for (block in doc.select("article.result, div.result")) {
            val anchor = block.selectFirst("h4 a, h3 a") ?: continue
            val snippet = block.selectFirst("p.content, p")?.text().orEmpty()
            collect(hits, spec, anchor.text(), anchor.absUrl("href"), snippet, limit)
        }
        return hits
    }

    private const val BING = "https://www.bing.com/search?q="
    private const val BAIDU = "https://www.baidu.com/s?wd="
    private const val SO360 = "https://www.so.com/s?q="
    private const val DUCKDUCKGO_HTML = "https://html.duckduckgo.com/html/?q="
    private const val DUCKDUCKGO_LITE = "https://lite.duckduckgo.com/lite/?q="
    private const val YAHOO = "https://search.yahoo.com/search?p="
    private const val MOJEEK = "https://www.mojeek.com/search?q="
    private const val BRAVE = "https://search.brave.com/search?q="
    private const val SEARXNG = "https://searx.be/search?q="
}
