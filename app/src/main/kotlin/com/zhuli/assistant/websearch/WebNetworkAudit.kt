package com.zhuli.assistant.websearch

/**
 * 出网审计事件与注入式回调（R-09）。
 *
 * 隐私约定：事件只携带**主机**与判定结果（purpose/host/allowed/reason），
 * 不携带查询原文、不携带响应内容；调用方（ChatViewModel 由 lead 接线）可安全落盘/上报。
 */

/** 一次出网尝试的审计事件。 */
data class WebNetworkAuditEvent(
    val purpose: String,
    val host: String,
    val allowed: Boolean,
    val reason: String?,
)

/** 注入式审计回调（fun interface，可 lambda 注入）；不接线时为空操作。 */
fun interface WebNetworkAudit {
    fun onEvent(event: WebNetworkAuditEvent)
}

/** 审计事件的目的常量。 */
object WebAuditPurposes {
    /** 网页文字阅读（[WebPageReader]）。 */
    const val PAGE_READ = "web-page-read"

    /** 搜索引擎请求（[WebSearchService]）。 */
    const val SEARCH_ENGINE = "search-engine"
}