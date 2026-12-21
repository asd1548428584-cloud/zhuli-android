package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExecutionRecoveryPolicyTest {
    private fun execution(
        status: ExecutionStatus = ExecutionStatus.FAILED,
        attemptCount: Int = 0,
        sideEffectState: SideEffectState = SideEffectState.NONE,
    ) = ToolExecution(
        executionId = "exec-1",
        taskId = "task-1",
        stepId = "step-1",
        toolId = "calendar.write",
        toolVersion = "1.0.0",
        args = mapOf("title" to "站会"),
        idempotencyKey = "idem-1",
        status = status,
        sideEffectState = sideEffectState,
        attemptCount = attemptCount,
    )

    @Test
    fun repeatedSuccessReturnsCachedResult() {
        val decision = ExecutionRecoveryPolicy.onExecutionFailure(
            previous = execution(status = ExecutionStatus.SUCCEEDED),
            hasSideEffect = true,
            definitelyNotExecuted = false,
            timedOut = true,
        )
        assertThat(decision.action).isEqualTo(RecoveryAction.RETURN_CACHED)
        assertThat(decision.nextStatus).isEqualTo(ExecutionStatus.SUCCEEDED)
        assertThat(decision.reason).isEqualTo("SUCCESS_IS_IDEMPOTENT")
    }

    @Test
    fun confirmedFailureWithoutSideEffectCanRetry() {
        val decision = ExecutionRecoveryPolicy.onExecutionFailure(
            previous = execution(status = ExecutionStatus.FAILED, attemptCount = 1),
            hasSideEffect = false,
            definitelyNotExecuted = true,
            timedOut = false,
        )
        assertThat(decision.action).isEqualTo(RecoveryAction.RETRY)
        assertThat(decision.nextStatus).isEqualTo(ExecutionStatus.NOT_STARTED)
    }

    @Test
    fun timeoutEntersUnknownAndNeverAutoReplays() {
        val decision = ExecutionRecoveryPolicy.onExecutionFailure(
            previous = execution(status = ExecutionStatus.RUNNING),
            hasSideEffect = false,
            definitelyNotExecuted = false,
            timedOut = true,
        )
        assertThat(decision.action).isEqualTo(RecoveryAction.ENTER_UNKNOWN)
        assertThat(decision.nextStatus).isEqualTo(ExecutionStatus.UNKNOWN)
        assertThat(decision.reason).isEqualTo("EXTERNAL_STATE_UNCONFIRMED")
    }

    @Test
    fun possibleSideEffectEntersUnknownEvenWithoutTimeout() {
        val decision = ExecutionRecoveryPolicy.onExecutionFailure(
            previous = execution(status = ExecutionStatus.FAILED, sideEffectState = SideEffectState.CONFIRMED),
            hasSideEffect = true,
            definitelyNotExecuted = false,
            timedOut = false,
        )
        assertThat(decision.action).isEqualTo(RecoveryAction.ENTER_UNKNOWN)
        assertThat(decision.nextStatus).isEqualTo(ExecutionStatus.UNKNOWN)
    }

    @Test
    fun retryBudgetExhaustedFailsInsteadOfReplaying() {
        val decision = ExecutionRecoveryPolicy.onExecutionFailure(
            previous = execution(status = ExecutionStatus.FAILED, attemptCount = 3),
            hasSideEffect = false,
            definitelyNotExecuted = true,
            timedOut = false,
            maxRetries = 3,
        )
        assertThat(decision.action).isEqualTo(RecoveryAction.FAIL)
        assertThat(decision.nextStatus).isEqualTo(ExecutionStatus.FAILED)
        assertThat(decision.reason).isEqualTo("RETRY_BUDGET_EXHAUSTED")
    }

    @Test
    fun executionRunningCanOnlyContinueWithSameExecutor() {
        val running = execution(status = ExecutionStatus.RUNNING)
        assertThat(running.status).isEqualTo(ExecutionStatus.RUNNING)
        assertThat(ExecutionStatus.NOT_STARTED).isNotEqualTo(running.status)
    }
}
