package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.agent.Approval
import com.zhuli.assistant.core.agent.ApprovalStatus
import com.zhuli.assistant.core.agent.AgentTask
import com.zhuli.assistant.core.agent.ExecutionStatus
import com.zhuli.assistant.core.agent.SideEffectState
import com.zhuli.assistant.core.agent.TaskStatus
import com.zhuli.assistant.core.agent.ToolExecution
import com.zhuli.assistant.core.data.db.AgentStepEntity
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.AgentTaskRepository
import com.zhuli.assistant.core.data.repository.ApprovalRepository
import com.zhuli.assistant.core.data.repository.ToolExecutionRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentPersistenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ZhuliDatabase
    private lateinit var tasks: AgentTaskRepository
    private lateinit var approvals: ApprovalRepository
    private lateinit var executions: ToolExecutionRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ZhuliDatabase::class.java).allowMainThreadQueries().build()
        tasks = AgentTaskRepository(db.agentTaskDao(), db.agentStepDao(), db.planDao(), clock = { 1_000L })
        approvals = ApprovalRepository(db.approvalDao(), clock = { 1_000L })
        executions = ToolExecutionRepository(db.toolExecutionDao(), clock = { 1_000L })
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun taskCreateGetListAndTransition() = runBlocking {
        tasks.createTask(AgentTask(id = "task-1", goal = "整理通知", createdAt = 1_000L, updatedAt = 1_000L))
        assertThat(tasks.getTask("task-1")?.goal).isEqualTo("整理通知")
        assertThat(tasks.listTasks()).hasSize(1)

        assertThat(tasks.transition("task-1", TaskStatus.PLANNING)).isTrue()
        assertThat(tasks.getTask("task-1")?.status).isEqualTo(TaskStatus.PLANNING)
        // 非法迁移：CANCELLED -> RUNNING 被拒。
        tasks.transition("task-1", TaskStatus.CANCELLED)
        assertThat(tasks.transition("task-1", TaskStatus.RUNNING)).isFalse()
    }

    @Test
    fun taskRecordsCallCounts() = runBlocking {
        tasks.createTask(AgentTask(id = "task-2", goal = "g", createdAt = 1_000L, updatedAt = 1_000L))
        tasks.recordModelCall("task-2")
        tasks.recordToolCall("task-2")
        tasks.recordToolCall("task-2")
        val task = tasks.getTask("task-2")!!
        assertThat(task.modelCallCount).isEqualTo(1)
        assertThat(task.toolCallCount).isEqualTo(2)
    }

    @Test
    fun stepsAndPlansPersist() = runBlocking {
        tasks.createTask(AgentTask(id = "task-3", goal = "g", createdAt = 1_000L, updatedAt = 1_000L))
        tasks.addStep(
            AgentStepEntity(
                id = "step-1",
                taskId = "task-3",
                stepId = "step-1",
                stepIndex = 0,
                status = "READY",
                createdAt = 1_000L,
            ),
        )
        assertThat(tasks.listSteps("task-3")).hasSize(1)

        tasks.savePlan(
            AgentTaskRepository.StoredPlan(
                id = "plan-1",
                taskId = "task-3",
                version = 1,
                status = "DRAFT",
                planJson = "{\"steps\":[]}",
                createdAt = 1_000L,
                updatedAt = 1_000L,
            ),
        )
        assertThat(tasks.listPlans("task-3")).hasSize(1)
        assertThat(tasks.listPlans("task-3").first().planJson).isEqualTo("{\"steps\":[]}")
    }

    @Test
    fun approvalDecideIsOneTimeAndSweepExpired() = runBlocking {
        val approval = Approval(
            approvalId = "apv-1",
            taskId = "task-1",
            stepId = "step-1",
            toolCallId = "call-1",
            toolId = "notify",
            toolVersion = "1.0.0",
            canonicalArgsSha256 = "abc",
            riskLevel = com.zhuli.assistant.core.model.policy.RiskLevel.R2,
            policyVersion = "policy-1",
            createdAt = 1_000L,
            expiresAt = 10_000L,
        )
        assertThat(approvals.insert(approval, "{}")).isTrue()
        assertThat(approvals.listPending()).hasSize(1)

        assertThat(approvals.decide("apv-1", ApprovalStatus.APPROVED, "user")).isTrue()
        assertThat(approvals.decide("apv-1", ApprovalStatus.DENIED, "user")).isFalse()
        assertThat(approvals.get("apv-1")?.status).isEqualTo(ApprovalStatus.APPROVED)

        // 一次性消费：成功后再消费被拒。
        assertThat(approvals.consume("apv-1")).isTrue()
        assertThat(approvals.consume("apv-1")).isFalse()
        assertThat(approvals.get("apv-1")?.consumed).isTrue()
    }

    @Test
    fun expiredApprovalsAreSwept() = runBlocking {
        val approval = Approval(
            approvalId = "apv-2",
            taskId = "task-1",
            stepId = "step-1",
            toolCallId = "call-2",
            toolId = "notify",
            toolVersion = "1.0.0",
            canonicalArgsSha256 = "def",
            riskLevel = com.zhuli.assistant.core.model.policy.RiskLevel.R2,
            policyVersion = "policy-1",
            createdAt = 1_000L,
            expiresAt = 5_000L,
        )
        approvals.insert(approval, "{}")
        // 把时钟推到过期之后。
        val lateApprovals = ApprovalRepository(db.approvalDao(), clock = { 9_000L })
        assertThat(lateApprovals.sweepExpired()).isEqualTo(1)
        assertThat(lateApprovals.get("apv-2")?.status).isEqualTo(ApprovalStatus.EXPIRED)
    }

    @Test
    fun toolExecutionIsIdempotentAndClaimableOnce() = runBlocking {
        val execution = ToolExecution(
            executionId = "exec-1",
            taskId = "task-1",
            stepId = "step-1",
            toolId = "notify",
            toolVersion = "1.0.0",
            args = mapOf("text" to "hi"),
            idempotencyKey = "key-1",
        )
        val first = executions.insertOrGet(execution, argsSha256 = "hash-1")
        assertThat(first).isNotNull()
        // 相同 idempotencyKey 重复插入返回已有记录，不新增。
        val second = executions.insertOrGet(execution, argsSha256 = "hash-1")
        assertThat(second).isNotNull()
        assertThat(executions.byIdempotencyKey("key-1")).isNotNull()
        assertThat(db.toolExecutionDao().forTask("task-1")).hasSize(1)

        assertThat(executions.claim("exec-1", "worker-a")).isTrue()
        assertThat(executions.claim("exec-1", "worker-b")).isFalse()
        executions.markSucceeded("exec-1", "sent", "OK")
        assertThat(executions.get("exec-1")?.status).isEqualTo(ExecutionStatus.SUCCEEDED)
    }

    @Test
    fun toolExecutionMarksUnknownOnTimeout() = runBlocking {
        val execution = ToolExecution(
            executionId = "exec-2",
            taskId = "task-1",
            stepId = "step-1",
            toolId = "pay",
            toolVersion = "1.0.0",
            args = emptyMap(),
            idempotencyKey = "key-2",
            sideEffectState = SideEffectState.UNKNOWN,
        )
        executions.insertOrGet(execution, argsSha256 = null)
        executions.claim("exec-2", "worker-a")
        executions.markUnknown("exec-2", "TIMEOUT")
        assertThat(executions.get("exec-2")?.status).isEqualTo(ExecutionStatus.UNKNOWN)
    }

    @Test
    fun concurrentDecideOnlyOneWins() = runBlocking {
        val approval = Approval(
            approvalId = "apv-3",
            taskId = "task-1",
            stepId = "step-1",
            toolCallId = "call-3",
            toolId = "notify",
            toolVersion = "1.0.0",
            canonicalArgsSha256 = "ghi",
            riskLevel = com.zhuli.assistant.core.model.policy.RiskLevel.R2,
            policyVersion = "policy-1",
            createdAt = 1_000L,
            expiresAt = 10_000L,
        )
        approvals.insert(approval, "{}")
        val results = listOf(
            async { approvals.decide("apv-3", ApprovalStatus.APPROVED, "user-a") },
            async { approvals.decide("apv-3", ApprovalStatus.DENIED, "user-b") },
        ).awaitAll()
        // 原子条件更新：无论并发顺序如何，恰好一个决策生效。
        assertThat(results.count { it }).isEqualTo(1)
        assertThat(results.count { !it }).isEqualTo(1)
    }

    @Test
    fun cancelledTaskApprovalsCannotBeDecided() = runBlocking {
        val approval = Approval(
            approvalId = "apv-4",
            taskId = "task-1",
            stepId = "step-1",
            toolCallId = "call-4",
            toolId = "notify",
            toolVersion = "1.0.0",
            canonicalArgsSha256 = "jkl",
            riskLevel = com.zhuli.assistant.core.model.policy.RiskLevel.R2,
            policyVersion = "policy-1",
            createdAt = 1_000L,
            expiresAt = 10_000L,
        )
        approvals.insert(approval, "{}")
        assertThat(approvals.cancelPendingForTask("task-1")).isTrue()
        assertThat(approvals.get("apv-4")?.status).isEqualTo(ApprovalStatus.CANCELLED)
        // 取消后旧审批不可再决策/执行。
        assertThat(approvals.decide("apv-4", ApprovalStatus.APPROVED, "user")).isFalse()
        assertThat(approvals.listPending()).isEmpty()
    }

    @Test
    fun concurrentSameTargetTransitionHasSingleWinner() = runBlocking {
        tasks.createTask(
            AgentTask(id = "task-c", goal = "g", status = TaskStatus.READY, createdAt = 1_000L, updatedAt = 1_000L),
        )
        val outcomes = (1..6).map { i ->
            async { tasks.transition("task-c", TaskStatus.RUNNING) }
        }.awaitAll()
        // READY→RUNNING 只可能成功一次；其余在重读后见到 RUNNING（NO_OP）被拒。
        assertThat(outcomes.count { it }).isEqualTo(1)
        assertThat(tasks.getTask("task-c")?.status).isEqualTo(TaskStatus.RUNNING)
    }

    @Test
    fun concurrentMixedTargetTransitionsStayConsistent() = runBlocking {
        tasks.createTask(
            AgentTask(id = "task-d", goal = "g", status = TaskStatus.READY, createdAt = 1_000L, updatedAt = 1_000L),
        )
        val outcomes = (1..6).map { i ->
            async {
                if (i % 2 == 0) tasks.transition("task-d", TaskStatus.RUNNING) else tasks.transition("task-d", TaskStatus.CANCELLED)
            }
        }.awaitAll()
        // 重试下可能链式成功（READY→RUNNING→CANCELLED），但终态必须自洽且至少一个成功、不悬挂。
        assertThat(outcomes.count { it }).isAtLeast(1)
        assertThat(tasks.getTask("task-d")?.status).isIn(setOf(TaskStatus.RUNNING, TaskStatus.CANCELLED))
    }
}
