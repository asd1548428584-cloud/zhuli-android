package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TaskStateMachineTest {
    private fun task(status: TaskStatus) = AgentTask(
        id = "task-1",
        goal = "整理日程",
        status = status,
        createdAt = 1_000L,
        updatedAt = 1_000L,
    )

    @Test
    fun legalPathProgressesAndCompletes() {
        val t = task(TaskStatus.CREATED)
        assertThat(TaskStateMachine.transition(t, TaskStatus.PLANNING, 2_000L))
            .isEqualTo(TransitionResult.Accepted(t.copy(status = TaskStatus.PLANNING, updatedAt = 2_000L)))
        val planned = (TaskStateMachine.transition(t, TaskStatus.PLANNING, 2_000L) as TransitionResult.Accepted).task
        assertThat(planned.status).isEqualTo(TaskStatus.PLANNING)
        assertThat(TaskStateMachine.transition(planned, TaskStatus.READY, 3_000L)).isInstanceOf(TransitionResult.Accepted::class.java)
        val ready = (TaskStateMachine.transition(planned, TaskStatus.READY, 3_000L) as TransitionResult.Accepted).task
        val running = (TaskStateMachine.transition(ready, TaskStatus.RUNNING, 4_000L) as TransitionResult.Accepted).task
        val verifying = (TaskStateMachine.transition(running, TaskStatus.VERIFYING, 5_000L) as TransitionResult.Accepted).task
        val done = (TaskStateMachine.transition(verifying, TaskStatus.COMPLETED, 6_000L) as TransitionResult.Accepted).task
        assertThat(done.status).isEqualTo(TaskStatus.COMPLETED)
        assertThat(done.updatedAt).isEqualTo(6_000L)
    }

    @Test
    fun terminalStateCannotGoBack() {
        val done = task(TaskStatus.COMPLETED)
        val rejected = TaskStateMachine.transition(done, TaskStatus.RUNNING, 9_000L)
        assertThat(rejected).isEqualTo(TransitionResult.Rejected(TaskStatus.COMPLETED, TaskStatus.RUNNING, "TERMINAL_STATE:COMPLETED"))
        val failed = task(TaskStatus.FAILED)
        assertThat(TaskStateMachine.transition(failed, TaskStatus.RUNNING, 9_000L)).isInstanceOf(TransitionResult.Rejected::class.java)
        val cancelled = task(TaskStatus.CANCELLED)
        assertThat(TaskStateMachine.transition(cancelled, TaskStatus.RUNNING, 9_000L)).isInstanceOf(TransitionResult.Rejected::class.java)
    }

    @Test
    fun unknownCannotRetryRunningDirectly() {
        val unknown = task(TaskStatus.UNKNOWN)
        val rejected = TaskStateMachine.transition(unknown, TaskStatus.RUNNING, 9_000L)
        assertThat(rejected).isEqualTo(
            TransitionResult.Rejected(TaskStatus.UNKNOWN, TaskStatus.RUNNING, "UNKNOWN_REQUIRES_RESOLUTION"),
        )
        assertThat(TaskStateMachine.canTransition(TaskStatus.UNKNOWN, TaskStatus.RUNNING)).isFalse()
    }

    @Test
    fun unknownRecoversOnlyThroughExternalResolution() {
        val unknown = task(TaskStatus.UNKNOWN)
        val success = TaskStateMachine.resolveUnknown(unknown, TaskStateMachine.UnknownResolution.EXTERNAL_CONFIRMED_SUCCESS, 9_000L)
        assertThat((success as TransitionResult.Accepted).task.status).isEqualTo(TaskStatus.VERIFYING)
        val failure = TaskStateMachine.resolveUnknown(unknown, TaskStateMachine.UnknownResolution.EXTERNAL_CONFIRMED_FAILURE, 9_000L)
        assertThat((failure as TransitionResult.Accepted).task.status).isEqualTo(TaskStatus.FAILED)
        val abort = TaskStateMachine.resolveUnknown(unknown, TaskStateMachine.UnknownResolution.HUMAN_ABORT, 9_000L)
        assertThat((abort as TransitionResult.Accepted).task.status).isEqualTo(TaskStatus.CANCELLED)
    }

    @Test
    fun resolveUnknownRejectedOutsideUnknownState() {
        val running = task(TaskStatus.RUNNING)
        val rejected = TaskStateMachine.resolveUnknown(running, TaskStateMachine.UnknownResolution.HUMAN_ABORT, 9_000L)
        assertThat(rejected).isEqualTo(TransitionResult.Rejected(TaskStatus.RUNNING, TaskStatus.RUNNING, "NOT_IN_UNKNOWN_STATE"))
    }

    @Test
    fun illegalAndNoOpTransitionsAreRejectedWithCodes() {
        assertThat(TaskStateMachine.transition(task(TaskStatus.READY), TaskStatus.PAUSED, 1L))
            .isEqualTo(TransitionResult.Rejected(TaskStatus.READY, TaskStatus.PAUSED, "ILLEGAL_TRANSITION:READY->PAUSED"))
        assertThat(TaskStateMachine.transition(task(TaskStatus.CREATED), TaskStatus.CREATED, 1L))
            .isEqualTo(TransitionResult.Rejected(TaskStatus.CREATED, TaskStatus.CREATED, "NO_OP_TRANSITION"))
        assertThat(TaskStateMachine.transition(task(TaskStatus.PAUSED), TaskStatus.VERIFYING, 1L))
            .isEqualTo(TransitionResult.Rejected(TaskStatus.PAUSED, TaskStatus.VERIFYING, "ILLEGAL_TRANSITION:PAUSED->VERIFYING"))
    }

    @Test
    fun pausedCanResumeRunning() {
        val paused = task(TaskStatus.PAUSED)
        val resumed = TaskStateMachine.transition(paused, TaskStatus.RUNNING, 2_000L)
        assertThat(resumed).isInstanceOf(TransitionResult.Accepted::class.java)
        assertThat((resumed as TransitionResult.Accepted).task.status).isEqualTo(TaskStatus.RUNNING)
    }
}
