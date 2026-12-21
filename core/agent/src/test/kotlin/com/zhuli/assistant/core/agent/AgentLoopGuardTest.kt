package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AgentLoopGuardTest {
    @Test
    fun modelCallBudgetStopsTheLoop() {
        val guard = AgentLoopGuard(AgentLimits(maxModelCalls = 2))
        assertThat(guard.recordModelCall().allowed).isTrue()
        assertThat(guard.recordModelCall().allowed).isTrue()
        val exceeded = guard.recordModelCall()
        assertThat(exceeded.allowed).isFalse()
        assertThat(exceeded.code).isEqualTo("MODEL_CALL_BUDGET_EXCEEDED")
    }

    @Test
    fun toolCallBudgetIsCountedPerTask() {
        val guard = AgentLoopGuard(AgentLimits(maxToolCalls = 1))
        assertThat(guard.recordToolCall("calendar.read").allowed).isTrue()
        val exceeded = guard.recordToolCall("calendar.read")
        assertThat(exceeded.allowed).isFalse()
        assertThat(exceeded.code).isEqualTo("TOOL_CALL_BUDGET_EXCEEDED")
    }

    @Test
    fun retryBudgetIsPerTool() {
        val guard = AgentLoopGuard(AgentLimits(maxRetriesPerTool = 2))
        assertThat(guard.recordRetry("calendar.write").allowed).isTrue()
        assertThat(guard.recordRetry("calendar.write").allowed).isTrue()
        assertThat(guard.recordRetry("calendar.write").allowed).isFalse()
        assertThat(guard.recordRetry("calendar.read").allowed).isTrue()
        val snapshot = guard.snapshot()
        assertThat(snapshot.retriesPerTool["calendar.write"]).isEqualTo(3)
        assertThat(snapshot.retriesPerTool["calendar.read"]).isEqualTo(1)
    }

    @Test
    fun limitsAreReadOnlyForTheGuard() {
        val limits = AgentLimits(maxSteps = 5)
        val guard = AgentLoopGuard(limits)
        assertThat(guard.limits).isEqualTo(limits)
        // AgentLoopGuard 没有任何改写 limits 的 API；模型/技能只能读取
        val methodNames = guard.javaClass.methods.map { it.name }
        assertThat(methodNames).doesNotContain("setLimits")
        assertThat(methodNames).doesNotContain("modifyLimits")
    }

    @Test
    fun resetAllowsNewTask() {
        val guard = AgentLoopGuard(AgentLimits(maxModelCalls = 1))
        guard.recordModelCall()
        guard.reset()
        assertThat(guard.recordModelCall().allowed).isTrue()
    }
}
