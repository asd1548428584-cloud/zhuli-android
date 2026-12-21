package com.zhuli.assistant.platform.capture

/**
 * 链接本地提取（V1.4 §6.1：用户主动分享链接仅做本地提取与展示）。
 *
 * **不做任意 HTTP 抓取**：出网必须经过 EgressGateway，网页抓取留待网关后接入。
 */
object LinkExtractor {

    /**
     * URL 由 ASCII 组成：排除空白、尖括号、引号与中日韩字符/全角标点，
     * 使中文句子里的 URL 在标点处自然截断。
     */
    private val URL_REGEX =
        Regex("(?i)\\b(?:https?://|www\\.)[^\\s<>\"'\\u3000-\\u303F\\u4E00-\\u9FFF\\uFF01-\\uFF5E]+")

    /** 尾部常见标点（不属于 URL）。 */
    private val TRAILING_CHARS = setOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'', '>', '》', '」', '』')

    private const val MAX_URLS = 50

    /** 提取文本中的 URL（保留顺序去重，超限截断）。 */
    fun extractUrls(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (match in URL_REGEX.findAll(text)) {
            var url = match.value.trimEnd { c -> c in TRAILING_CHARS }
            // 去掉尾部标点后可能只剩孤立的 "www."，丢弃。
            if (url.length <= "www.".length) continue
            if (seen.add(url) && seen.size >= MAX_URLS) break
        }
        return seen.toList()
    }
}
