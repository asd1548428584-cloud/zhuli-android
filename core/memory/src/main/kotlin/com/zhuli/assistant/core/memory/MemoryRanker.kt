package com.zhuli.assistant.core.memory

/**
 * 记忆排序（§7.5：先按 scope/status/sensitivity/时间/类型过滤，再按相关性排序；
 * 语义相似度由调用方注入，缺失时纯字面匹配）。
 *
 * 纯函数：无相关性信号返回空；SUPERSEDED/DELETED/REJECTED/EXPIRED 与墓碑槽位不返回。
 */
object MemoryRanker {

    data class Query(
        val text: String,
        val intent: MemoryType? = null,
        val subjectEntityId: String? = null,
        val scope: MemoryScope? = null,
        val scopeRef: String? = null,
        val now: Long = 0L,
        /** 调用方注入的语义相似度（0..1）；None 表示无 embedding 结果。 */
        val similarityScore: ((MemoryFact) -> Double?)? = null,
        /** 墓碑槽位键集合；命中的槽位不返回（自动抽取不能复活）。 */
        val tombstonedSlotKeys: Set<String> = emptySet(),
    )

    data class ScoredMemory(val fact: MemoryFact, val score: Double, val matchedTerms: List<String>)

    /** 低于该分数的记忆不返回（无相关性信号）。 */
    const val MIN_SCORE: Double = 0.05

    private val LATIN_TOKEN = Regex("[a-z0-9]+")
    private val CJK_RUN = Regex("[\\u4e00-\\u9fff]+")

    fun rank(facts: List<MemoryFact>, query: Query, includeCandidates: Boolean = false): List<ScoredMemory> {
        if (query.text.isBlank() && query.intent == null && query.similarityScore == null) return emptyList()

        val eligible = facts.filter { fact ->
            when (fact.status) {
                MemoryStatus.ACTIVE -> true
                MemoryStatus.CANDIDATE -> includeCandidates
                else -> false
            }
        }.filter { fact ->
            query.tombstonedSlotKeys.isEmpty() || MemoryDeduplicator.slotKey(fact) !in query.tombstonedSlotKeys
        }.filter { fact ->
            query.scope == null || (fact.scope == query.scope &&
                (query.scopeRef == null || fact.scopeRef == query.scopeRef))
        }

        val queryTokens = tokenize(query.text)
        val scored = ArrayList<ScoredMemory>()
        for (fact in eligible) {
            val factText = factText(fact)
            val factTokens = tokenize(factText)
            val matched = queryTokens.intersect(factTokens).toList()
            val literal = if (queryTokens.isEmpty()) 0.0 else (matched.size.toDouble() / queryTokens.size).coerceIn(0.0, 1.0)

            val intentMatch = if (query.intent != null && fact.memoryType == query.intent) 1.0 else 0.0
            val subjectMatch = if (query.subjectEntityId != null && fact.subjectEntityId == query.subjectEntityId) 1.0 else 0.0
            val recency = recencyBonus(fact, query.now)
            val similarity = query.similarityScore?.invoke(fact)?.coerceIn(0.0, 1.0)

            val score = 0.5 * literal +
                0.15 * fact.confidence.coerceIn(0.0, 1.0) +
                0.1 * recency +
                0.1 * intentMatch +
                0.1 * subjectMatch +
                (if (similarity != null) 0.15 * similarity else 0.0)

            if (literal <= 0.0 && similarity == null) continue // 无相关性信号
            if (score < MIN_SCORE) continue
            scored += ScoredMemory(fact, score, matched)
        }
        return scored.sortedWith(compareByDescending<ScoredMemory> { it.score }.thenBy { it.fact.updatedAt })
    }

    private fun factText(fact: MemoryFact): String =
        "${fact.subjectName ?: ""} ${fact.predicate} ${fact.value} ${fact.qualifier ?: ""}"

    private fun recencyBonus(fact: MemoryFact, now: Long): Double {
        if (now <= 0) return 0.5
        val ageDays = ((now - fact.updatedAt).coerceAtLeast(0L)) / 86_400_000L
        return (1.0 - ageDays / 365.0).coerceIn(0.0, 1.0)
    }

    /** 分词：拉丁词 + 中文字符 bigram；中文按整段也保留，便于短谓词命中。 */
    private fun tokenize(text: String): Set<String> {
        if (text.isBlank()) return emptySet()
        val out = LinkedHashSet<String>()
        LATIN_TOKEN.findAll(text.lowercase()).forEach { out.add(it.value) }
        CJK_RUN.findAll(text).forEach { run ->
            out.add(run.value)
            for (i in 0 until run.value.length - 1) out.add(run.value.substring(i, i + 2))
        }
        return out
    }
}
