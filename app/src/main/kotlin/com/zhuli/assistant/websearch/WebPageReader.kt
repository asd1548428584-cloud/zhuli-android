package com.zhuli.assistant.websearch

import com.zhuli.assistant.core.privacy.SecretScanner
import java.net.InetAddress
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import okio.Buffer

/**
 * 网页文字阅读器（只文字；无图片/音频/视频理解，不执行 JS，不处理登录/付费墙，不绕过 CAPTCHA）。
 *
 * 安全策略：
 * - 只允许 http/https；拒绝本地/私网目标（localhost、127.*、10.*、172.16-31.*、
 *   192.168.*、169.254.*、*.local、IPv6 回环/ULA/链路本地等）。
 * - R-09：实际连接使用已验证的公网地址——连接层 DNS 收口到注入的 [dns]（默认 [PublicDns]），
 *   OkHttp 只会拿到校验过的同一批地址；每跳（含初始 URL 与每个重定向 Location）先经同一
 *   安全 DNS 预检，私网/解析失败一律 fail-closed（PRIVATE_ADDRESS_BLOCKED），杜绝 rebinding。
 * - 响应体 ≤ 2MB；连接/读取超时 10s；手动跟跳转（最多 3 次），每次复验目标地址。
 * - Content-Type 只放行 text/html、application/xhtml+xml、text/plain。
 * - 解析纯函数 [HtmlPageExtractor.extract]，网络层只负责拉字节与策略判定。
 */
class WebPageReader(
    httpClient: OkHttpClient = HttpDefaults.pageClient(),
    clock: () -> Long = System::currentTimeMillis,
    /**
     * R-09：实际连接所使用的 DNS。默认 [PublicDns]——校验后只把公网地址交给 OkHttp 连接层；
     * 测试可显式注入专用实现（如指向 MockWebServer 的宽松 DNS），生产默认不得放宽。
     */
    dns: Dns = PublicDns(),
    /**
     * R-09：地址判定策略（默认严格公网判定 [PublicNetwork.isPublicAddress]）。
     * 仅测试可显式注入宽松实现配合本地 MockWebServer；生产默认必须保持严格。
     */
    addressPolicy: (InetAddress) -> Boolean = PublicNetwork::isPublicAddress,
    /** 出网审计回调（可空；由 ChatViewModel 等上层接线，只记主机与判定，不记查询原文）。 */
    audit: WebNetworkAudit? = null,
) {
    // 关键：连接层用的就是注入的这同一个安全 DNS 实例——校验过的地址即实际拨号的地址。
    private val client = httpClient.newBuilder().dns(dns).build()
    private val dns = dns
    private val clock = clock
    private val addressPolicy = addressPolicy
    private val audit = audit

    suspend fun read(rawUrl: String): PageReadResult = withContext(Dispatchers.IO) {
        val requested = rawUrl.trim()
        if (!UrlNormalization.isReadablePageUrl(requested)) {
            return@withContext PageReadResult.Failed(PageReadCodes.INVALID_URL)
        }
        var current = requested
        var redirects = 0
        while (true) {
            val uri = runCatching { URI(current) }.getOrNull()
                ?: return@withContext PageReadResult.Failed(PageReadCodes.INVALID_URL)
            // B1：URL 自身含硬红线秘密（API Key/Token 等）时不发出请求。
            if (SecretScanner.containsSecret(current)) {
                audit?.onEvent(
                    WebNetworkAuditEvent(
                        WebAuditPurposes.PAGE_READ,
                        uri.host.orEmpty(),
                        allowed = false,
                        reason = PageReadCodes.SECRET_IN_URL,
                    ),
                )
                return@withContext PageReadResult.Failed(PageReadCodes.SECRET_IN_URL)
            }
            // R-09：每跳都先经同一安全 DNS 预检（触发审计）；未通过即 fail-closed，不发请求。
            if (!PublicNetwork.verifyPublicHost(dns, uri.host, WebAuditPurposes.PAGE_READ, audit, addressPolicy)) {
                return@withContext PageReadResult.Failed(PageReadCodes.PRIVATE_ADDRESS_BLOCKED)
            }
            val request = Request.Builder()
                .url(current)
                .header("User-Agent", HttpDefaults.USER_AGENT)
                .header("Accept-Language", HttpDefaults.ACCEPT_LANGUAGE)
                .header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                )
                .get()
                .build()
            val response = try {
                client.newCall(request).execute()
            } catch (t: Throwable) {
                return@withContext PageReadResult.Failed(PageReadCodes.FETCH_FAILED)
            }
            if (response.code in 300..399) {
                val location = response.header("Location")
                response.close()
                redirects += 1
                if (redirects > HttpDefaults.MAX_REDIRECTS || location.isNullOrBlank()) {
                    return@withContext PageReadResult.Failed(PageReadCodes.FETCH_FAILED)
                }
                val resolved = runCatching { URI(current).resolve(location) }.getOrNull()?.toString()
                    ?: return@withContext PageReadResult.Failed(PageReadCodes.FETCH_FAILED)
                if (!UrlNormalization.isReadablePageUrl(resolved)) {
                    return@withContext PageReadResult.Failed(PageReadCodes.INVALID_URL)
                }
                current = resolved
                continue
            }
            if (!response.isSuccessful) {
                response.close()
                return@withContext PageReadResult.Failed(PageReadCodes.HTTP_ERROR)
            }

            val contentType = response.header("Content-Type").orEmpty()
            val mediaType = runCatching {
                contentType.substringBefore(';').trim().lowercase()
            }.getOrNull().orEmpty()
            // 多读 1 字节用于判断超限；只读取上限内的字节，避免整体读进超大响应。
            val body = response.body
            if (body == null) {
                response.close()
                return@withContext PageReadResult.Failed(PageReadCodes.FETCH_FAILED)
            }
            if (body.contentLength() > HttpDefaults.MAX_PAGE_BYTES) {
                response.close()
                return@withContext PageReadResult.Failed(PageReadCodes.TOO_LARGE)
            }
            val bytes: ByteArray = try {
                val buffer = Buffer()
                val read = body.source().read(buffer, HttpDefaults.MAX_PAGE_BYTES + 1L)
                if (read < 0L) ByteArray(0) else buffer.readByteArray()
            } catch (_: Throwable) {
                response.close()
                return@withContext PageReadResult.Failed(PageReadCodes.FETCH_FAILED)
            }
            response.close()
            if (bytes.isEmpty()) {
                return@withContext PageReadResult.Failed(PageReadCodes.FETCH_FAILED)
            }

            if (bytes.size > HttpDefaults.MAX_PAGE_BYTES) {
                return@withContext PageReadResult.Failed(PageReadCodes.TOO_LARGE)
            }
            if (mediaType != "text/html" && mediaType != "application/xhtml+xml" &&
                mediaType != "text/plain"
            ) {
                return@withContext PageReadResult.Failed(PageReadCodes.UNSUPPORTED_CONTENT)
            }
            val text = String(bytes, Charsets.UTF_8).trim()
            if (text.isEmpty()) {
                return@withContext PageReadResult.Failed(PageReadCodes.EMPTY_CONTENT)
            }
            if (mediaType == "text/plain") {
                val host = runCatching { URI(current).host }.getOrNull().orEmpty()
                return@withContext PageReadResult.Success(
                    WebPage(
                        requestedUrl = requested,
                        finalUrl = current,
                        title = host.ifEmpty { current },
                        siteName = host.ifEmpty { null },
                        description = null,
                        text = text,
                        fetchedAt = clock(),
                        charCount = text.length,
                    ),
                )
            }
            val page = HtmlPageExtractor.extract(text, requested, current, clock())
                ?: return@withContext PageReadResult.Failed(PageReadCodes.PARSE_FAILED)
            if (page.text.isEmpty()) {
                return@withContext PageReadResult.Failed(PageReadCodes.EMPTY_CONTENT)
            }
            return@withContext PageReadResult.Success(page)
        }
        // `while (true)` 的所有出口都在循环内 return@withContext；这里只是编译期类型兜底。
        PageReadResult.Failed(PageReadCodes.FETCH_FAILED)
    }
}

/**
 * 纯函数：把 HTML 变成 [WebPage]（无网络、无时钟依赖；now 由调用方传入）。
 * 解析失败返回 null（调用方映射为 PARSE_FAILED）。
 */
object HtmlPageExtractor {
    const val MAX_TEXT_CHARS = 12_000

    private val REMOVE_SELECTOR =
        "script, style, noscript, svg, iframe, form, nav, header, footer, aside, template, button"

    fun extract(html: String, requestedUrl: String, finalUrl: String, now: Long): WebPage? =
        runCatching {
            // 纯文本响应由 WebPageReader 的 text/plain 分支处理；这里只解析真正的 HTML。
            if (!html.contains('<')) return null
            val doc = Jsoup.parse(html, finalUrl)
            doc.select(REMOVE_SELECTOR).remove()

            val content = doc.selectFirst("article, main, body") ?: return null
            val siteName = runCatching { URI(finalUrl).host }.getOrNull()
            val title = doc.title().trim().ifEmpty {
                doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty().trim()
            }.ifEmpty { siteName.orEmpty() }
            val description = listOfNotNull(
                doc.selectFirst("meta[name=description]")?.attr("content"),
                doc.selectFirst("meta[property=og:description]")?.attr("content"),
            ).firstOrNull()?.trim()?.ifEmpty { null }

            val text = compress(content.text()).take(MAX_TEXT_CHARS)
            WebPage(
                requestedUrl = requestedUrl,
                finalUrl = finalUrl,
                title = title,
                siteName = siteName,
                description = description,
                text = text,
                fetchedAt = now,
                charCount = text.length,
            )
        }.getOrNull()

    private fun compress(text: String): String = text.replace(Regex("\\s+"), " ").trim()
}
