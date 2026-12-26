package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * P4：记忆检索质量评测集（手工构造、无真实用户数据的固定夹具）。
 *
 * 度量 Recall@1 / Recall@3：每条查询的相关记忆是否出现在前 1 / 前 3 个结果中。
 * 仅评 MemoryRanker 的纯本地排序（关键词 + 可选注入相似度）；不代表真实线上召回效果。
 */
class MemoryRetrievalQualityEvalTest {
    private val now = 1_800_000_000_000L

    private fun fact(
        id: String,
        predicate: String,
        value: String,
        type: MemoryType = MemoryType.FACT,
        updatedAt: Long = 1_000L,
        confidence: Double = 0.8,
    ) = MemoryFact(
        id = id,
        memoryType = type,
        subjectEntityId = null,
        subjectName = MEMORY_USER_SUBJECT,
        predicate = predicate,
        value = value,
        scope = MemoryScope.GLOBAL,
        status = MemoryStatus.ACTIVE,
        confidence = confidence,
        basis = MemoryBasis.USER_EXPLICIT,
        observedAt = 1_000L,
        updatedAt = updatedAt,
    )

    private val facts = listOf(
        fact("coffee-americano", "偏好", "美式咖啡"),
        fact("coffee-latte", "偏好", "拿铁咖啡"),
        fact("job-engineer", "职业", "软件工程师"),
        fact("project-apollo", "项目", "Apollo 后端重构"),
        fact("project-atlas", "项目", "Atlas 移动端"),
        fact("family-daughter", "家人", "女儿小满 6 岁"),
        fact("health-peanut", "健康", "对花生过敏"),
        fact("sleep-routine", "作息", "晚上 11 点前睡觉"),
        fact("coffee-sugarfree", "偏好", "咖啡无糖"),
        fact("city-shanghai", "居住地", "上海"),
        fact("role-lead", "职位", "团队负责人"),
        fact("study-japanese", "学习", "正在学习日语"),
    )

    private data class EvalCase(val query: String, val relevantId: String)

    private val cases = listOf(
        EvalCase("美式咖啡", "coffee-americano"),
        EvalCase("花生过敏", "health-peanut"),
        EvalCase("Apollo", "project-apollo"),
        EvalCase("日语学习", "study-japanese"),
        EvalCase("女儿", "family-daughter"),
        EvalCase("上海", "city-shanghai"),
        EvalCase("团队负责人", "role-lead"),
        EvalCase("晚上11点前睡觉", "sleep-routine"),
        EvalCase("无糖咖啡", "coffee-sugarfree"),
    )

    @Test
    fun keywordRecallAt3IsPerfectOnFixedFixture() {
        var hitsAt1 = 0
        var hitsAt3 = 0
        for (case in cases) {
            val ranked = MemoryRanker.rank(facts, MemoryRanker.Query(text = case.query, now = now))
            val ids = ranked.map { it.fact.id }
            assertThat(ids.take(3)).contains(case.relevantId)
            if (ids.take(3).contains(case.relevantId)) hitsAt3++
            if (ids.firstOrNull() == case.relevantId) hitsAt1++
        }
        val count = cases.size.toDouble()
        val recallAt1 = hitsAt1 / count
        val recallAt3 = hitsAt3 / count
        assertThat(recallAt3).isWithin(0.0001).of(1.0)
        assertThat(recallAt1).isAtLeast(0.8)
    }

    @Test
    fun unrelatedQueryReturnsNoResultsAndStaysEmpty() {
        assertThat(
            MemoryRanker.rank(facts, MemoryRanker.Query(text = "量子力学超导材料", now = now)),
        ).isEmpty()
    }

    @Test
    fun injectedSemanticSimilarityCanSurfaceSemanticOnlyRelevantFact() {
        val semantic = fact("architecture-microservice", "架构", "微服务拆分")
        val all = facts + semantic
        val ranked = MemoryRanker.rank(
            all,
            MemoryRanker.Query(
                text = "系统解耦方案",
                now = now,
                similarityScore = { fact -> if (fact.id == "architecture-microservice") 0.95 else null },
            ),
        )
        assertThat(ranked.first().fact.id).isEqualTo("architecture-microservice")
    }

    @Test
    fun nonActiveFactsNeverAppearInEvaluationResults() {
        val deleted = fact("deleted-coffee", "偏好", "美式咖啡").copy(status = MemoryStatus.DELETED)
        val ranked = MemoryRanker.rank(facts + deleted, MemoryRanker.Query(text = "美式咖啡", now = now))
        assertThat(ranked.map { it.fact.id }).doesNotContain("deleted-coffee")
        assertThat(ranked.first().fact.id).isEqualTo("coffee-americano")
    }
}
