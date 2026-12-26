package com.zhuli.assistant.memory

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MemoryInjectionPolicyTest {
    private val fakeApiKey = "sk-" + "proj-" + "a".repeat(24)

    private fun memory(id: String) = MemoryRetrievalService.RetrievedMemory(
        memoryId = id,
        subjectName = "用户",
        predicate = "prefers",
        value = "dark-mode",
        memoryType = "PREFERENCE",
        confidence = 0.9,
        status = "ACTIVE",
        score = 0.8,
        matchedTerms = listOf("偏好"),
        evidenceCount = 1,
        evidenceExcerpts = listOf("用户说喜欢深色模式"),
    )

    private fun memory(
        id: String,
        predicate: String,
        value: String,
        memoryType: String = "FACT",
        excerpts: List<String> = listOf("用户陈述"),
    ) = MemoryRetrievalService.RetrievedMemory(
        memoryId = id,
        subjectName = "用户",
        predicate = predicate,
        value = value,
        memoryType = memoryType,
        confidence = 0.9,
        status = "ACTIVE",
        score = 0.8,
        matchedTerms = listOf(),
        evidenceCount = excerpts.size,
        evidenceExcerpts = excerpts,
    )

    @Test
    fun nullPolicyFailsClosedAndInjectsNothing() = runTest {
        val raw = listOf(memory("m1"), memory("m2"))
        assertThat(MemoryInjectionPolicy.filterForCloud(raw, isAllowed = null)).isEmpty()
    }

    @Test
    fun onlyExplicitlyAllowedMemoriesPass() = runTest {
        val raw = listOf(memory("m1"), memory("m2"), memory("m3"))
        val result = MemoryInjectionPolicy.filterForCloud(raw) { it == "m1" || it == "m3" }
        assertThat(result.map { it.memoryId }).containsExactly("m1", "m3").inOrder()
    }

    @Test
    fun policyExceptionFailsClosedForThatMemory() = runTest {
        val raw = listOf(memory("m1"), memory("m2"))
        val result = MemoryInjectionPolicy.filterForCloud(raw) { id ->
            if (id == "m1") throw IllegalStateException("policy unavailable") else true
        }
        assertThat(result.map { it.memoryId }).containsExactly("m2")
    }

    @Test
    fun emptyInputNeedsNoPolicyCall() = runTest {
        var calls = 0
        val result = MemoryInjectionPolicy.filterForCloud(emptyList()) { calls++; true }
        assertThat(result).isEmpty()
        assertThat(calls).isEqualTo(0)
    }

    @Test
    fun overItemLimitTruncatesToDefaultFiveInInputOrder() = runTest {
        val raw = (1..7).map { memory("m$it") }
        val result = MemoryInjectionPolicy.filterForCloud(raw) { true }
        assertThat(result.map { it.memoryId }).containsExactly("m1", "m2", "m3", "m4", "m5").inOrder()
    }

    @Test
    fun itemLimitIsConfigurable() = runTest {
        val raw = (1..6).map { memory("m$it") }
        val result = MemoryInjectionPolicy.filterForCloud(raw, maxItems = 2) { true }
        assertThat(result.map { it.memoryId }).containsExactly("m1", "m2").inOrder()
    }

    @Test
    fun zeroOrNegativeLimitsInjectNothing() = runTest {
        val raw = listOf(memory("m1"), memory("m2"))
        assertThat(MemoryInjectionPolicy.filterForCloud(raw, maxItems = 0) { true }).isEmpty()
        assertThat(MemoryInjectionPolicy.filterForCloud(raw, maxChars = 0) { true }).isEmpty()
    }

    @Test
    fun overCharLimitSkipsOversizedEntriesButKeepsSmallOnes() = runTest {
        // 长值按 300 截断后单条约 345 字符；预算 350 只够第一条，小条目也装不下。
        val long = "x".repeat(800)
        val raw = listOf(
            memory("big1", "prefers", long),
            memory("big2", "prefers", long),
            memory("small", "prefers", "dark-mode"),
        )
        val result = MemoryInjectionPolicy.filterForCloud(raw, maxChars = 350) { true }
        assertThat(result.map { it.memoryId }).containsExactly("big1").inOrder()
    }

    @Test
    fun charLimitIsConfigurableAndGreedyWithinBudget() = runTest {
        val raw = listOf(
            memory("a", "prefers", "short-one"),
            memory("b", "prefers", "y".repeat(200)),
            memory("c", "prefers", "z".repeat(200)),
        )
        // a=54、b/c 各 245；预算 310：a+b=299 装得下，c 超预算被跳过。
        val result = MemoryInjectionPolicy.filterForCloud(raw, maxChars = 310) { true }
        assertThat(result.map { it.memoryId }).containsExactly("a", "b").inOrder()
    }

    @Test
    fun secretPredicatesAreBlockedEvenWhenAuthorized() = runTest {
        val raw = listOf(
            memory("pwd", "has_password", "Hunter2!-pass"),
            memory("totp", "totp_code", "492039"),
            memory("apikey", "backup_api_key", fakeApiKey),
        )
        val result = MemoryInjectionPolicy.filterForCloud(raw) { true }
        assertThat(result).isEmpty()
    }

    @Test
    fun secretMemoryTypesAreBlockedEvenWhenAuthorized() = runTest {
        val raw = listOf(
            memory("cred", "note", "login credential material", memoryType = "CREDENTIAL"),
            memory("tok", "note", "session token payload", memoryType = "TOKEN"),
        )
        val result = MemoryInjectionPolicy.filterForCloud(raw) { true }
        assertThat(result).isEmpty()
    }

    @Test
    fun sensitiveValuesAreBlockedEvenWhenAuthorized() = runTest {
        val raw = listOf(
            // 值本身是明显的秘密形态（API Key / 手机号 / 密码关键词）。
            memory("sk", "prefers", fakeApiKey),
            memory("phone", "phone_number", "13812345678"),
            memory("pwdtext", "nickname", "我的密码是Abcdef123456"),
        )
        val result = MemoryInjectionPolicy.filterForCloud(raw) { true }
        assertThat(result).isEmpty()
    }

    @Test
    fun secretsHiddenInEvidenceExcerptsAreAlsoBlocked() = runTest {
        val raw = listOf(
            memory("leak", "prefers", "dark-mode", excerpts = listOf("用户说他的 API key 是 $fakeApiKey")),
        )
        val result = MemoryInjectionPolicy.filterForCloud(raw) { true }
        assertThat(result).isEmpty()
    }

    @Test
    fun ordinaryPreferencesSurviveFilteringAndLimits() = runTest {
        val raw = listOf(
            memory("pref1", "prefers", "dark-mode", memoryType = "PREFERENCE"),
            memory("fact1", "works_at", "某科技公司", memoryType = "FACT"),
            memory("rel1", "knows", "李雷是同事", memoryType = "RELATION"),
        )
        val result = MemoryInjectionPolicy.filterForCloud(raw) { true }
        assertThat(result.map { it.memoryId }).containsExactly("pref1", "fact1", "rel1").inOrder()
    }

    @Test
    fun mixedFlowKeepsStableOrderAndDropsSecretsAndOverflows() = runTest {
        val long = "x".repeat(900)
        val raw = listOf(
            memory("ok1", "prefers", "dark-mode"),
            memory("secret", "has_password", "Hunter2!"),
            memory("ok2", "works_at", "某科技公司"),
            memory("big", "prefers", long),
            memory("ok3", "knows", "韩梅梅是朋友"),
            memory("ok4", "prefers", "tea"),
            memory("ok5", "prefers", "coffee"),
            memory("ok6", "prefers", "music"),
        )
        // 预算 440：big（345）在 ok1+ok2 之后装不下被跳过；敏感条目被剔除；
        // 其余保持输入顺序，且条数不超过默认上限 5。
        val result = MemoryInjectionPolicy.filterForCloud(raw, maxChars = 440) { true }
        assertThat(result.map { it.memoryId }).containsExactly("ok1", "ok2", "ok3", "ok4", "ok5").inOrder()
    }

    @Test
    fun injectionCharCostMatchesSerializedFragment() = runTest {
        val m = memory("cost1", "prefers", "dark-mode")
        // 固定开销 32 + subjectName(2) + predicate(7) + value(9) + memoryType(4)。
        assertThat(MemoryInjectionPolicy.injectionCharCost(m)).isEqualTo(32 + 2 + 7 + 9 + 4)
    }
}
