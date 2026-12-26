package com.zhuli.assistant.memory

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MemoryInjectionPolicyTest {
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

    @Test
    fun nullPolicyFailsClosedAndInjectsNothing() = runTest {
        val raw = listOf(memory("m1"), memory("m2"))
        assertThat(MemoryInjectionPolicy.filterForCloud(raw, null)).isEmpty()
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
}
