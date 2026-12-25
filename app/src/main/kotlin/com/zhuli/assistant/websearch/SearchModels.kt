package com.zhuli.assistant.websearch

/**
 * 联网搜索与网页阅读的纯数据模型（zhuli 1.1「免费多引擎搜索 + 网页文字阅读」核心）。
 *
 * 隐私约定：
 * - [SearchOutcome] 只保存清洗/脱敏后的查询状态标记（[queryRedacted]），不保存原始查询文本，
 *   也不保存任何敏感片段；调用方不得把 outcome 之外的查询原文写进审计或日志。
 * - [WebPage] 只保存可公开的页面文字（标题/描述/正文），正文上限见 [HtmlPageExtractor.MAX_TEXT_CHARS]。
 */
object WebSearchApi {
    const val ENGINE_LIST_VERSION = "1.1.0"
}

/** 搜索引擎标识。displayName 只用于 UI 展示。 */
enum class SearchEngineId(val displayName: String) {
    BING("Bing"),
    DUCKDUCKGO_HTML("DuckDuckGo HTML"),
    DUCKDUCKGO_LITE("DuckDuckGo Lite"),
    YAHOO("Yahoo"),
    MOJEEK("Mojeek"),
    BRAVE("Brave"),
    BAIDU("百度"),
    SO360("360 搜索"),
    SEARXNG("SearXNG"),
}

/** 单条搜索结果。url 保持可点击形态（部分引擎的跳转链接按原样保留）。 */
data class SearchHit(
    val title: String,
    val url: String,
    val snippet: String,
    val engine: SearchEngineId,
)

/**
 * 一次搜索的汇总结果。
 *
 * @param enginesAttempted 实际发起过请求的引擎（按优先级顺序）。
 * @param enginesFailed 其中失败/被拦截/CAPTCHA 的引擎；失败不抛到上层，全部记录在这里。
 * @param queryRedacted 查询是否做过敏感形态脱敏（[手机号]/[邮箱]/[地址]）；不携带原文。
 * @param errorCode 为空表示成功；否则取 EMPTY_QUERY / QUERY_BLOCKED / ALL_ENGINES_FAILED / NO_RESULTS。
 * @param warning 面向用户的补充说明（只含引擎名等静态信息，绝不含查询原文）。
 */
data class SearchOutcome(
    val hits: List<SearchHit>,
    val enginesAttempted: List<SearchEngineId>,
    val enginesFailed: List<SearchEngineId>,
    val queryRedacted: Boolean,
    val errorCode: String? = null,
    val warning: String? = null,
) {
    val ok: Boolean get() = errorCode == null && hits.isNotEmpty()
}

/** 网页文字阅读的结果。code 取固定集合：INVALID_URL / PRIVATE_ADDRESS_BLOCKED / FETCH_FAILED / HTTP_ERROR / TOO_LARGE / UNSUPPORTED_CONTENT / EMPTY_CONTENT / PARSE_FAILED。 */
sealed interface PageReadResult {
    data class Success(val page: WebPage) : PageReadResult
    data class Failed(val code: String) : PageReadResult
}

/** 一次网页阅读得到的内容（只文字；不含图片/音频/视频二进制，不执行 JS）。 */
data class WebPage(
    val requestedUrl: String,
    val finalUrl: String,
    val title: String,
    val siteName: String?,
    val description: String?,
    val text: String,
    val fetchedAt: Long,
    val charCount: Int,
)

/** 错误码常量（与 [PageReadResult.Failed.code] 对齐，避免魔法字符串散落）。 */
object PageReadCodes {
    const val INVALID_URL = "INVALID_URL"
    const val PRIVATE_ADDRESS_BLOCKED = "PRIVATE_ADDRESS_BLOCKED"
    const val SECRET_IN_URL = "SECRET_IN_URL"
    const val FETCH_FAILED = "FETCH_FAILED"
    const val HTTP_ERROR = "HTTP_ERROR"
    const val TOO_LARGE = "TOO_LARGE"
    const val UNSUPPORTED_CONTENT = "UNSUPPORTED_CONTENT"
    const val EMPTY_CONTENT = "EMPTY_CONTENT"
    const val PARSE_FAILED = "PARSE_FAILED"
}

/** 搜索侧错误码常量。 */
object SearchCodes {
    const val EMPTY_QUERY = "EMPTY_QUERY"
    const val QUERY_BLOCKED = "QUERY_BLOCKED"
    const val ALL_ENGINES_FAILED = "ALL_ENGINES_FAILED"
    const val NO_RESULTS = "NO_RESULTS"
}

/**
 * 从任意文本里提取 http/https URL（保守模式）。
 *
 * - [firstUrl] 返回第一个可用 URL；[allUrls] 按出现位置返回全部（去重保序）。
 * - 自动去掉中文/英文尾标点（。，；：！？、等）与括号、包裹符号后缀。
 * - 支持裸域名（如 `example.com/path`），但要求域名前是空白或行首，避免把
 *   `mailto:example.com`、版本号、文件名里的点号误判成网页。
 * - 不支持 javascript:、file:、content: 等其它 scheme。
 */
object UrlExtractor {
    private val HTTP_URL = Regex(
        "https?://[^\\s<>\"'\\u00A0\\uFF08\\uFF09\\uFF3B\\uFF3D\\u300A\\u300B\\u3010\\u3011" +
            "\\u201C\\u201D\\u2018\\u2019\\u300C\\u300D\\uFF0C\\uFF1B\\uFF1A\\uFF01\\uFF1F\\u3001\\u2026\\u00B7]+",
        RegexOption.IGNORE_CASE,
    )

    private val BARE_DOMAIN = Regex(
        "(?<![A-Za-z0-9.@\\-])((?:[A-Za-z0-9](?:[A-Za-z0-9\\-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63})" +
            "(?:/[^\\s<>\"']{0,2048})?",
    )

    /** URL 尾部需要剥掉的标点/括号/包裹符号（中文尾标点 + 英文标点 + 包裹符号）。 */
    private val TRAILING_JUNK = ".,;:!?)]}\"'`~*#。，；：！？、）】》”’」』《…·"

    /** 可能包裹 URL 的成对符号（只在与尾部标点成对时剥掉）。 */
    private val LEADING_WRAP = "《【「『“\"'`"

    /** 常见文件扩展名：裸域名匹配时直接排除，避免把 readme.md 这类文件名当网页。 */
    private val EXCLUDED_BARE_TLDS = setOf(
        "md", "txt", "pdf", "png", "jpg", "jpeg", "gif", "zip", "doc", "docx",
        "xls", "xlsx", "ppt", "pptx", "mp3", "mp4", "apk", "jar",
    )

    fun firstUrl(text: String): String? = allUrls(text).firstOrNull()

    fun allUrls(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val found = LinkedHashMap<String, Int>()

        // 先抽 http(s) URL（按出现位置去重）。
        for (match in HTTP_URL.findAll(text)) {
            val cleaned = trimWrapped(trimTrailingJunk(match.value))
            if (cleaned.isNotEmpty()) found[cleaned] = match.range.first
        }
        // http URL 占掉的位置不再参与裸域名匹配，避免同一个域名被抽两次。
        val remaining = HTTP_URL.replace(text) { " " }
        for (match in BARE_DOMAIN.findAll(remaining)) {
            val cleaned = cleanBareDomain(match.value)
            if (cleaned != null) found.putIfAbsent(cleaned, match.range.first)
        }
        return found.keys.toList()
    }

    private fun trimTrailingJunk(raw: String): String {
        var end = raw.length
        while (end > 0 && raw[end - 1] in TRAILING_JUNK) end--
        return raw.substring(0, end)
    }

    /** 去掉成对包裹的引号/书名号/方头括号。 */
    private fun trimWrapped(s: String): String {
        var out = s
        while (out.isNotEmpty() && out[0] in LEADING_WRAP && out.last() in TRAILING_JUNK) {
            out = out.substring(1, out.length - 1)
        }
        return out
    }

    /**
     * 裸域名收口：
     * - 剥掉尾部标点（含路径里带出来的标点）与域名尾部的孤立点；
     * - 域名/主机过短丢弃；裸域名默认不带 scheme，由调用方自行补全。
     */
    private fun cleanBareDomain(raw: String): String? {
        var value = trimTrailingJunk(raw)
        while (value.isNotEmpty() && value.last() == '.') value = value.substring(0, value.length - 1)
        if (value.length < 4) return null
        val host = value.substringBefore('/')
        if (host.length < 4) return null
        val tld = host.substringAfterLast('.').lowercase()
        if (tld in EXCLUDED_BARE_TLDS) return null
        return value
    }
}
