package com.zhuli.assistant.agent.tools

import com.zhuli.assistant.agent.AgentTool
import com.zhuli.assistant.agent.AgentToolIds
import com.zhuli.assistant.agent.AgentToolResult
import com.zhuli.assistant.agent.descriptorSearchMemory
import com.zhuli.assistant.core.agent.ToolDescriptor
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.memory.MemoryRanker

/**
 * R0 search_memory：只读检索本地记忆。
 * - 只用字面关键词匹配（MemoryRanker），不发起任何出网；
 * - 每条摘要截断到 120 字符，最多返回 5 条；不返回证据原文全文；
 * - 无相关性信号返回空（不编造）。
 */
class SearchMemoryTool(
    private val memoryRepository: MemoryRepository,
    override val descriptor: ToolDescriptor = com.zhuli.assistant.agent.descriptorSearchMemory(),
) : AgentTool {
    override suspend fun execute(args: Map<String, String>): AgentToolResult {
        val query = args["query"]?.trim().orEmpty()
        if (query.isEmpty()) {
            return AgentToolResult(ok = false, summary = "请提供检索关键词", code = "MISSING_QUERY")
        }
        return try {
            val facts = memoryRepository.getFacts(includeInactive = false, limit = 500)
            val ranked = MemoryRanker.rank(
                facts = facts,
                query = MemoryRanker.Query(text = query, now = System.currentTimeMillis()),
            )
            if (ranked.isEmpty()) {
                AgentToolResult(ok = true, summary = "没有找到与「$query」相关的记忆")
            } else {
                val lines = ranked.take(MAX_ITEMS).map { scored ->
                    val fact = scored.fact
                    val line = buildString {
                        append(fact.subjectName?.takeIf { it.isNotBlank() } ?: "用户")
                        append("｜").append(fact.predicate).append("：")
                        append(truncate(fact.value, VALUE_MAX_CHARS))
                    }
                    line
                }
                val header = if (ranked.size > MAX_ITEMS) {
                    "找到 ${ranked.size} 条相关记忆（显示前 $MAX_ITEMS 条）："
                } else {
                    "找到 ${ranked.size} 条相关记忆："
                }
                AgentToolResult(ok = true, summary = header + lines.joinToString("\n"))
            }
        } catch (_: Exception) {
            AgentToolResult(ok = false, summary = "检索记忆失败", code = "MEMORY_SEARCH_FAILED")
        }
    }

    private fun truncate(text: String, maxChars: Int): String =
        if (text.length <= maxChars) text else text.take(maxChars) + "…"

    companion object {
        const val MAX_ITEMS: Int = 5
        const val VALUE_MAX_CHARS: Int = 120
    }
}
