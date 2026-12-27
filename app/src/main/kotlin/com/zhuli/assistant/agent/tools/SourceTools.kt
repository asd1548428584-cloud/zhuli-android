package com.zhuli.assistant.agent.tools

import com.zhuli.assistant.agent.AgentTool
import com.zhuli.assistant.agent.AgentToolResult
import com.zhuli.assistant.core.agent.ToolDescriptor
import com.zhuli.assistant.core.data.db.SourceRecordEntity
import com.zhuli.assistant.core.data.repository.SourceRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * V2.0 P2：R0 search_sources —— 只读查询本地已采集来源（通知/短信/分享/日历等）。
 *
 * 边界：
 * - 只读本地数据库，不发起任何网络/模型调用；
 * - 不返回来源正文全文：每条只给「类型 + 标题/首行摘要（≤ 60 字）+ 采集时间」，最多 5 条；
 * - 关键词为空时返回固定拒绝码，不列出全部来源；
 * - 已删除（墓碑）来源不参与匹配。
 */
class SearchSourcesTool(
    private val sourceRepository: SourceRepository,
    override val descriptor: ToolDescriptor,
) : AgentTool {
    override suspend fun execute(args: Map<String, String>): AgentToolResult {
        val query = args["query"]?.trim().orEmpty()
        if (query.isEmpty()) {
            return AgentToolResult(ok = false, summary = "请提供检索关键词", code = "MISSING_QUERY")
        }
        val sourceType = args["sourceType"]?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)
        val days = args["days"]?.trim()?.toIntOrNull()?.coerceIn(1, 365)
        val now = System.currentTimeMillis()
        val notBefore = days?.let { now - it * 86_400_000L }
        return try {
            val all = sourceRepository.recent(limit = SCAN_LIMIT)
            val matched = all.asSequence()
                .filter { it.deletedAt == null }
                .filter { sourceType == null || it.sourceType.equals(sourceType, ignoreCase = true) }
                .filter { notBefore == null || it.capturedAt >= notBefore }
                .filter { record -> matches(record, query) }
                .take(MAX_ITEMS)
                .toList()
            if (matched.isEmpty()) {
                AgentToolResult(ok = true, summary = "没有找到与「$query」相关的来源记录")
            } else {
                val lines = matched.map { format(it) }
                AgentToolResult(
                    ok = true,
                    summary = "找到 ${matched.size} 条相关来源（按采集时间倒序，显示摘要）：\n" + lines.joinToString("\n"),
                )
            }
        } catch (_: Exception) {
            AgentToolResult(ok = false, summary = "检索来源失败", code = "SOURCE_SEARCH_FAILED")
        }
    }

    private fun matches(record: SourceRecordEntity, query: String): Boolean {
        val q = query.lowercase(Locale.ROOT)
        val title = record.title?.lowercase(Locale.ROOT).orEmpty()
        val content = record.contentText.lowercase(Locale.ROOT)
        return title.contains(q) || content.contains(q)
    }

    private fun format(record: SourceRecordEntity): String {
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(record.capturedAt))
        val snippet = record.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: record.contentText.replace(WHITESPACE, " ").trim()
        return "- [${record.sourceType}] ${truncate(snippet, SNIPPET_MAX_CHARS)}（$time）"
    }

    private fun truncate(text: String, maxChars: Int): String =
        if (text.length <= maxChars) text else text.take(maxChars) + "…"

    companion object {
        const val MAX_ITEMS: Int = 5
        const val SNIPPET_MAX_CHARS: Int = 60

        /** 每次最多扫描最近 200 条来源（与 SourceRepository.recent 上限一致）。 */
        const val SCAN_LIMIT: Int = 200

        private val WHITESPACE = Regex("\\s+")
    }
}
