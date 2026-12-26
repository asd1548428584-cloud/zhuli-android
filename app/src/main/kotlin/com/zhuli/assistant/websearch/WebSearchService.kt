package com.zhuli.assistant.websearch

import java.net.InetAddress
import java.net.URI
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/**
 * 免费多引擎搜索服务（无 Key）。
 *
 * - 查询清洗：[QuerySanitizer]（空 → EMPTY_QUERY；硬红线 → QUERY_BLOCKED 且不发请求；
 *   敏感形态 → [手机号]/[邮箱]/[地址] 脱敏，queryRedacted=true）。
 * - 分档并发：TIER1（Bing+百度+360）先并发；结果不足 maxResults 才并发 TIER2；
 *   每引擎超时 7s，典型总时延 7s 左右，两档全跑最坏 ~14s。
 * - 失败隔离：引擎失败/被拦截/CAPTCHA 一律记入 enginesFailed，不向调用方抛异常；
 *   全失败 → ALL_ENGINES_FAILED；无结果且无失败 → NO_RESULTS。
 * - 去重：按 [UrlNormalization.canonicalKey]（去掉 fragment/默认端口），保留先到者。
 * - 隐私：查询原文不写日志、不进 outcome；不缓存原始查询到磁盘。
 * - R-09：实际连接使用已验证的公网地址——搜索请求经注入的 [dns]（默认 [PublicDns]）解析，
 *   OkHttp 只会拿到校验过的同一批地址；跳转关闭自动跟随，改为手动逐跳预检后再发请求。
 *
 * @param fetcher 可注入的取页器（单测用假实现，不走网络）；默认 OkHttp 实现。
 */
class WebSearchService(
    httpClient: OkHttpClient = HttpDefaults.searchClient(),
    engines: List<SearchEngineId> = SearchEngineRegistry.DEFAULT_ENGINES,
    clock: () -> Long = System::currentTimeMillis,
    fetcher: EngineFetcher? = null,
    /**
     * R-09：搜索引擎请求实际连接使用的 DNS（默认 [PublicDns]，生产不得放宽）。
     * 测试可显式注入专用实现。
     */
    dns: Dns = PublicDns(),
    /**
     * R-09：地址判定策略（默认严格公网判定 [PublicNetwork.isPublicAddress]）。
     * 仅测试可显式注入宽松实现；生产默认必须保持严格。
     */
    addressPolicy: (InetAddress) -> Boolean = PublicNetwork::isPublicAddress,
    /** 出网审计回调（可空；由 ChatViewModel 等上层接线，只记主机与判定，不记查询原文）。 */
    audit: WebNetworkAudit? = null,
) {
    data class CacheEntry(val expiresAt: Long, val outcome: SearchOutcome)

    // 连接层用的就是这同一个安全 DNS 实例：校验过的地址即实际拨号的地址。
    private val secureClient = httpClient.newBuilder().dns(dns).build()
    private val clock = clock
    private val fetcher: EngineFetcher =
        fetcher ?: OkHttpEngineFetcher(secureClient, addressPolicy, audit)
    private val addressPolicy = addressPolicy
    private val audit = audit
    private val enginesInUse: List<SearchEngineId> = engines.ifEmpty { SearchEngineRegistry.DEFAULT_ENGINES }

    /** 进程内短 TTL 缓存（30 条、5 分钟）；只存 outcome，不存查询原文。 */
    private val cache = linkedMapOf<String, CacheEntry>()
    private val cacheLock = Any()

    suspend fun search(rawQuery: String, maxResults: Int = DEFAULT_MAX_RESULTS): SearchOutcome {
        val sanitized = QuerySanitizer.clean(rawQuery)
        return when (sanitized) {
            is QuerySanitizer.Result.Empty -> SearchOutcome(
                hits = emptyList(),
                enginesAttempted = emptyList(),
                enginesFailed = emptyList(),
                queryRedacted = false,
                errorCode = SearchCodes.EMPTY_QUERY,
            )
            is QuerySanitizer.Result.Blocked -> SearchOutcome(
                hits = emptyList(),
                enginesAttempted = emptyList(),
                enginesFailed = emptyList(),
                queryRedacted = false,
                errorCode = SearchCodes.QUERY_BLOCKED,
            )
            is QuerySanitizer.Result.Cleaned -> searchCleaned(sanitized, maxResults)
        }
    }

    private suspend fun searchCleaned(
        cleaned: QuerySanitizer.Result.Cleaned,
        maxResults: Int,
    ): SearchOutcome {
        val limit = if (maxResults <= 0) DEFAULT_MAX_RESULTS else maxResults.coerceAtMost(MAX_RESULTS_CAP)
        val cacheKey = cleaned.query.hashCode().toString() + ":" + limit
        synchronized(cacheLock) {
            cache[cacheKey]?.let { entry ->
                if (entry.expiresAt >= clock()) return entry.outcome
            }
        }

        val tier1 = enginesInUse.filter { SearchEngineRegistry.specOf(it)?.tier == 1 }
        val tier2 = enginesInUse.filter { SearchEngineRegistry.specOf(it)?.tier == 2 }

        val merged = LinkedHashMap<String, SearchHit>()
        val attempted = ArrayList<SearchEngineId>()
        val failed = ArrayList<SearchEngineId>()

        val tiers = listOf(tier1, tier2)
        for ((index, tier) in tiers.withIndex()) {
            if (tier.isEmpty()) continue
            val results = runTier(tier, cleaned.query, limit)
            results.forEach { result ->
                val engine = when (result) {
                    is EngineFetch.Hit -> result.engine
                    is EngineFetch.Failed -> result.engine
                }
                attempted += engine
                when (result) {
                    is EngineFetch.Hit -> result.hits.forEach { hit ->
                        merged.putIfAbsent(dedupKey(hit), hit)
                    }
                    is EngineFetch.Failed -> {
                        failed += engine
                    }
                }
            }
            // TIER1 足够、或已到最后一档，就不再发起下一档。
            if (index == tiers.lastIndex || merged.size >= limit) break
        }

        val hits = merged.values.toList().take(limit)
        val allFailed = attempted.isNotEmpty() && failed.size == attempted.size
        val errorCode = when {
            hits.isEmpty() && allFailed -> SearchCodes.ALL_ENGINES_FAILED
            hits.isEmpty() -> SearchCodes.NO_RESULTS
            else -> null
        }
        val warning = when {
            hits.isEmpty() && allFailed -> "所有引擎均不可用或被反爬拦截"
            failed.isNotEmpty() -> "部分引擎失败：${failed.joinToString(", ") { it.displayName }}"
            else -> null
        }
        val outcome = SearchOutcome(
            hits = hits,
            enginesAttempted = attempted,
            enginesFailed = failed,
            queryRedacted = cleaned.redacted,
            errorCode = errorCode,
            warning = warning,
        )
        synchronized(cacheLock) {
            cache[cacheKey] = CacheEntry(clock() + CACHE_TTL_MILLIS, outcome)
            if (cache.size > CACHE_MAX_ENTRIES) {
                val first = cache.keys.first()
                cache.remove(first)
            }
        }
        return outcome
    }

    /** 去重键：360 跳转链接按真实目标去重；其余按规范化 URL。 */
    private fun dedupKey(hit: SearchHit): String {
        val real = UrlNormalization.decodeSo360Redirect(hit.url)
            ?: UrlNormalization.decodeDuckDuckGoRedirect(hit.url)
            ?: hit.url
        return UrlNormalization.canonicalKey(real)
    }

    private suspend fun runTier(
        tier: List<SearchEngineId>,
        query: String,
        limit: Int,
    ): List<EngineFetch> = coroutineScope {
        tier.map { engine ->
            async { fetchOne(engine, query, limit) }
        }.awaitAll()
    }

    private suspend fun fetchOne(engine: SearchEngineId, query: String, limit: Int): EngineFetch {
        val spec = SearchEngineRegistry.specOf(engine) ?: return EngineFetch.Failed(engine)
        val baseUrl = spec.buildUrl(query)
        val host = runCatching { URI(baseUrl).host }.getOrNull().orEmpty()
        // 每个引擎请求触发一次审计（放行）；失败/空结果补一条阻断事件。
        audit?.onEvent(WebNetworkAuditEvent(WebAuditPurposes.SEARCH_ENGINE, host, allowed = true, null))
        var failureReason: String? = null
        val html: String? = try {
            fetcher.fetch(engine, query, limit)
        } catch (t: Throwable) {
            failureReason = "engine-fetch-failed"
            null
        }
        if (html == null) {
            audit?.onEvent(
                WebNetworkAuditEvent(
                    WebAuditPurposes.SEARCH_ENGINE,
                    host,
                    allowed = false,
                    failureReason ?: "engine-fetch-empty",
                ),
            )
            return EngineFetch.Failed(engine)
        }
        return runCatching {
            val doc = Jsoup.parse(html, baseUrl)
            if (SearchEngineRegistry.isBlockedPage(doc)) return@runCatching EngineFetch.Failed(engine)
            // 页面取回且解析成功：即使零结果也算"成功但无结果"，由上层区分 NO_RESULTS。
            EngineFetch.Hit(engine, spec.parse(doc, baseUrl, limit))
        }.getOrElse { EngineFetch.Failed(engine) }
    }

    sealed interface EngineFetch {
        data class Hit(val engine: SearchEngineId, val hits: List<SearchHit>) : EngineFetch
        data class Failed(val engine: SearchEngineId) : EngineFetch
    }

    fun interface EngineFetcher {
        suspend fun fetch(engine: SearchEngineId, query: String, maxResults: Int): String?
    }

    private class OkHttpEngineFetcher(
        private val client: OkHttpClient,
        private val addressPolicy: (InetAddress) -> Boolean,
        private val audit: WebNetworkAudit?,
    ) : EngineFetcher {
        override suspend fun fetch(engine: SearchEngineId, query: String, maxResults: Int): String? =
            // 必须离开主线程：Android 会拒绝主线程的阻塞网络请求（NetworkOnMainThreadException）。
            // 放在服务内部而不是只依赖调用方，保证聊天页/设置页/未来后台调用都安全。
            withContext(Dispatchers.IO) {
                val spec = SearchEngineRegistry.specOf(engine) ?: return@withContext null
                // R-09：关闭 OkHttp 自动跟随跳转，改为手动逐跳——每跳先经连接层同一个安全 DNS
                // 预检（私网/解析失败 fail-closed），再发请求；最多 MAX_REDIRECTS 次。
                var current = spec.buildUrl(query)
                var redirects = 0
                loop@ while (true) {
                    val host = runCatching { URI(current).host }.getOrNull().orEmpty()
                    if (!PublicNetwork.verifyPublicHost(
                            client.dns,
                            host,
                            WebAuditPurposes.SEARCH_ENGINE,
                            audit,
                            addressPolicy,
                        )
                    ) {
                        return@withContext null
                    }
                    val request = Request.Builder()
                        .url(current)
                        .header("User-Agent", HttpDefaults.USER_AGENT)
                        .header("Accept-Language", HttpDefaults.ACCEPT_LANGUAGE)
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .get()
                        .build()
                    val response = runCatching { client.newCall(request).execute() }.getOrNull()
                        ?: return@withContext null
                    if (response.code in 300..399) {
                        redirects += 1
                        val location = response.header("Location")
                        response.close()
                        if (redirects > HttpDefaults.MAX_REDIRECTS || location.isNullOrBlank()) {
                            return@withContext null
                        }
                        val resolved = runCatching { URI(current).resolve(location) }.getOrNull()?.toString()
                            ?: return@withContext null
                        if (!UrlNormalization.isReadablePageUrl(resolved)) return@withContext null
                        current = resolved
                        continue@loop
                    }
                    val text = if (!response.isSuccessful) {
                        response.close()
                        null
                    } else {
                        response.use { it.body?.string() }
                    }
                    if (text != null) return@withContext text
                    return@withContext null
                }
                @Suppress("UNREACHABLE_CODE")
                return@withContext null
            }
    }

    companion object {
        const val DEFAULT_MAX_RESULTS = 8
        const val MAX_RESULTS_CAP = 50
        const val CACHE_TTL_MILLIS = 5 * 60_000L
        const val CACHE_MAX_ENTRIES = 30
    }
}
