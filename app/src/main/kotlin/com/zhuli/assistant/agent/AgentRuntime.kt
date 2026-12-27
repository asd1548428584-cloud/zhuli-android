package com.zhuli.assistant.agent

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.zhuli.assistant.core.agent.AgentLimits
import com.zhuli.assistant.core.agent.AgentTask
import com.zhuli.assistant.core.agent.ApprovalBinder
import com.zhuli.assistant.core.agent.ApprovalRequest
import com.zhuli.assistant.core.agent.ApprovalStatus
import com.zhuli.assistant.core.agent.ApprovalValidator
import com.zhuli.assistant.core.agent.ApprovalValidation
import com.zhuli.assistant.core.agent.CanonicalJson
import com.zhuli.assistant.core.agent.ExecutionStatus
import com.zhuli.assistant.core.agent.PlanStep
import com.zhuli.assistant.core.agent.PolicyDecisionKind
import com.zhuli.assistant.core.agent.PolicyEngine
import com.zhuli.assistant.core.agent.SideEffectClass
import com.zhuli.assistant.core.agent.TaskStatus
import com.zhuli.assistant.core.agent.TaskStateMachine
import com.zhuli.assistant.core.agent.ToolCallContext
import com.zhuli.assistant.core.agent.ToolDescriptor
import com.zhuli.assistant.core.agent.ToolExecution
import com.zhuli.assistant.core.agent.ToolRegistry
import com.zhuli.assistant.core.agent.TaskPolicy
import com.zhuli.assistant.core.model.policy.RiskLevel
import com.zhuli.assistant.core.data.db.AgentStepEntity
import com.zhuli.assistant.core.data.repository.AgentTaskRepository
import com.zhuli.assistant.core.data.repository.ApprovalRepository
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.data.repository.ToolExecutionRepository
import com.zhuli.assistant.di.AppContainer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

sealed interface AgentOutcome {
    data class Planned(val taskId: String, val summary: String, val stepCount: Int) : AgentOutcome

    data class WaitingApproval(
        val taskId: String,
        val approvalId: String,
        val toolName: String,
        val argSummary: String = "",
        val riskLevel: String = "R2",
        val expiresAt: Long = 0L,
    ) : AgentOutcome

    data class Completed(val taskId: String) : AgentOutcome

    data class Rejected(val code: String) : AgentOutcome
}

data class AgentSnapshot(
    val tasks: List<AgentTaskRecord>,
    val pendingApprovals: List<PendingApprovalRecord>,
)

data class AgentTaskRecord(
    val id: String,
    val goal: String,
    val status: TaskStatus,
    val steps: List<AgentStepEntity>,
    val lastErrorCode: String?,
)

data class PendingApprovalRecord(
    val approvalId: String,
    val taskId: String,
    val stepId: String,
    val toolId: String,
    val toolName: String,
    val riskLevel: String,
    val argSummary: String,
    val expiresAt: Long,
)

/**
 * A8 Agent 运行时：计划 → 策略门 → 审批 → 幂等执行 → UNKNOWN 处理。
 *
 * - R0 经 PolicyEngine 判定 ALLOW 后直接执行；
 * - R2 必须先 ApprovalBinder.create + ApprovalRepository.insert + 用户批准 + ApprovalValidator
 *   精确绑定校验 + 一次性 consume，任何一步不满足都不执行；
 * - R3 不注册任何可执行工具（core 注册表就没有，PolicyEngine 也会 DENY）；
 * - 写工具抛异常/可能已有副作用 → ToolExecution 标 UNKNOWN，禁止自动重放；
 * - 状态迁移一律经 core:agent TaskStateMachine / AgentTaskRepository.transition。
 */
class AgentRuntime(
    private val container: AppContainer,
    private val handle: AppContainer.Bootstrapped,
    private val context: Context,
) {
    private val coreRegistry: ToolRegistry = buildCoreToolRegistry()
    private val toolRegistry: AgentToolRegistry = buildAgentToolRegistry(
        context = context,
        memoryRepository = memoryRepository(),
        reminderRepository = reminderRepository(),
        sourceRepository = handle.sources,
    )
    private val planner: AgentPlanner = AgentPlanner(
        chatClient = container.chatClient,
        providerRepository = handle.providers,
        usageRepository = handle.usage,
        diagnostics = handle.diagnostics,
        settings = handle.settings,
        toolCatalogText = { toolRegistry.catalogText() },
        coreToolRegistry = coreRegistry,
    )
    private val taskRepository = AgentTaskRepository(
        taskDao = handle.database.agentTaskDao(),
        stepDao = handle.database.agentStepDao(),
        planDao = handle.database.planDao(),
    )
    private val approvalRepository = ApprovalRepository(handle.database.approvalDao())
    private val executionRepository = ToolExecutionRepository(handle.database.toolExecutionDao())
    private val policyEngine = PolicyEngine()
    private val permissionState = AndroidPermissionState()

    // B3：任务变更互斥（task-10 竞态修复）：串行化 executeTask/approveAndContinue/denyApproval/cancelTask
    // 的公开入口，使“取消”与“批准后执行”不可能交错——取消先落库时，批准路径的三次状态检查必然拒绝，
    // 工具执行器调用为 0。仅这四个公开入口持锁；runSteps/executeApprovedStep 等内部方法不加锁，避免死锁。
    private val mutationMutex = Mutex()

    // B2：审批参数持久化在 approval.argsJson（SQLCipher），不再依赖进程内 map，重启后可恢复。

    // ---- 计划 ----

    /** 工具风险等级单一事实源（未知工具按 R3 fail-closed）。 */
    fun riskLevelOf(toolId: String): String =
        toolRegistry.descriptorOf(toolId)?.riskLevel?.name ?: "R3"

    suspend fun planTask(goal: String): AgentOutcome {
        val clean = goal.trim()
        if (clean.isEmpty()) return AgentOutcome.Rejected("MISSING_GOAL")
        val now = System.currentTimeMillis()
        val taskId = "task-" + UUID.randomUUID()
        val task = AgentTask(
            id = taskId,
            goal = clean,
            status = TaskStatus.CREATED,
            createdAt = now,
            updatedAt = now,
        )
        taskRepository.createTask(task)
        if (!taskRepository.transition(taskId, TaskStatus.PLANNING, now)) {
            return AgentOutcome.Rejected("ILLEGAL_TRANSITION")
        }
        return when (val outcome = planner.plan(clean, modelCallsInTask = 0)) {
            is PlanOutcome.Planned -> {
                taskRepository.recordModelCall(taskId)
                val storedPlan = AgentTaskRepository.StoredPlan(
                    id = "plan-" + UUID.randomUUID(),
                    taskId = taskId,
                    version = 1,
                    status = "READY",
                    planJson = outcome.rawPlanJson,
                    createdAt = now,
                    updatedAt = now,
                )
                taskRepository.savePlan(storedPlan)
                outcome.steps.forEachIndexed { index, step ->
                    taskRepository.addStep(
                        AgentStepEntity(
                            id = stepDbId(taskId, step.stepId),
                            taskId = taskId,
                            stepId = step.stepId,
                            stepIndex = index,
                            toolId = step.toolId,
                            status = "PENDING",
                            title = step.description.ifBlank { toolDisplayName(step.toolId) },
                            inputSummary = safeArgSummary(step.args),
                            outputSummary = null,
                            errorCode = null,
                            startedAt = null,
                            finishedAt = null,
                            createdAt = now,
                        ),
                    )
                }
                if (!taskRepository.transition(taskId, TaskStatus.READY, System.currentTimeMillis())) {
                    return AgentOutcome.Rejected("ILLEGAL_TRANSITION")
                }
                AgentOutcome.Planned(taskId, outcome.summary, outcome.steps.size)
            }

            is PlanOutcome.Rejected -> {
                taskRepository.transition(taskId, TaskStatus.FAILED, System.currentTimeMillis())
                AgentOutcome.Rejected(outcome.code)
            }
        }
    }

    /**
     * P2：聊天中模型直接提出的一次写工具调用。
     *
     * 不执行副作用：创建单步任务与计划，委托给 [executeTask] 走同一条
     * PolicyEngine → ApprovalBinder → 持久化审批路径；R2 只能返回 WaitingApproval。
     */
    suspend fun requestDirectToolCall(
        toolId: String,
        args: Map<String, String>,
        goal: String,
    ): AgentOutcome {
        val descriptor = toolRegistry.descriptorOf(toolId)
            ?: return AgentOutcome.Rejected("TOOL_NOT_REGISTERED")
        if (descriptor.riskLevel != RiskLevel.R2) {
            return AgentOutcome.Rejected("TOOL_NOT_APPROVABLE")
        }
        val now = System.currentTimeMillis()
        val taskId = "task-" + UUID.randomUUID()
        val cleanGoal = goal.trim().take(200).ifEmpty { "聊天中请求：${descriptor.name}" }
        taskRepository.createTask(
            AgentTask(
                id = taskId,
                goal = cleanGoal,
                status = TaskStatus.CREATED,
                createdAt = now,
                updatedAt = now,
            ),
        )
        if (!taskRepository.transition(taskId, TaskStatus.PLANNING, now)) {
            return AgentOutcome.Rejected("ILLEGAL_TRANSITION")
        }
        val planJson = buildJsonObject {
            put("summary", "聊天中请求：${descriptor.name}")
            putJsonArray("steps") {
                addJsonObject {
                    put("toolId", toolId)
                    put("reason", descriptor.name)
                    putJsonObject("args") {
                        args.forEach { (key, value) -> put(key, value) }
                    }
                }
            }
        }.toString()
        taskRepository.savePlan(
            AgentTaskRepository.StoredPlan(
                id = "plan-" + UUID.randomUUID(),
                taskId = taskId,
                version = 1,
                status = "READY",
                planJson = planJson,
                createdAt = now,
                updatedAt = now,
            ),
        )
        taskRepository.addStep(
            AgentStepEntity(
                id = stepDbId(taskId, "s1"),
                taskId = taskId,
                stepId = "s1",
                stepIndex = 0,
                toolId = toolId,
                status = "PENDING",
                title = descriptor.name,
                inputSummary = safeArgSummary(args),
                createdAt = now,
            ),
        )
        if (!taskRepository.transition(taskId, TaskStatus.READY, System.currentTimeMillis())) {
            return AgentOutcome.Rejected("ILLEGAL_TRANSITION")
        }
        return executeTask(taskId)
    }

    // ---- 执行 ----

    suspend fun executeTask(taskId: String): AgentOutcome {
        return mutationMutex.withLock {
            val task = taskRepository.getTask(taskId) ?: return AgentOutcome.Rejected("TASK_NOT_FOUND")
            if (task.status != TaskStatus.READY) {
                return AgentOutcome.Rejected("TASK_NOT_EXECUTABLE:${task.status.name}")
            }
            if (!taskRepository.transition(taskId, TaskStatus.RUNNING, System.currentTimeMillis())) {
                return AgentOutcome.Rejected("ILLEGAL_TRANSITION")
            }
            val plan = taskRepository.listPlans(taskId).firstOrNull()
                ?: return failTask(taskId, "NO_PLAN")
            val parsed = PlanJsonParser.parse(plan.planJson, coreRegistry, AgentLimits(maxSteps = PlanJsonParser.MAX_STEPS))
            val steps = (parsed as? PlanParseResult.Parsed)?.steps
                ?: return failTask(taskId, (parsed as PlanParseResult.Rejected).code)
            runSteps(task, steps, startIndex = 0)
        }
    }

    /** 从 startIndex 起顺序执行；R2 步骤生成审批并暂停（WAITING_APPROVAL）。 */
    private suspend fun runSteps(task: AgentTask, steps: List<PlanStep>, startIndex: Int): AgentOutcome {
        var index = startIndex
        while (index < steps.size) {
            val step = steps[index]
            val descriptor = coreRegistry.resolve(step.toolId, step.toolVersion)
                ?: return failStepAndTask(task, step, "TOOL_NOT_REGISTERED")
            val decision = policyEngine.evaluate(
                ToolCallContext(
                    descriptor = descriptor,
                    args = step.args,
                    taskId = task.id,
                    stepId = step.stepId,
                    toolCallId = "tc-${UUID.randomUUID()}",
                    permissionState = permissionState,
                    taskPolicy = TaskPolicy(),
                    nowMillis = System.currentTimeMillis(),
                ),
            )
            when (decision.kind) {
                PolicyDecisionKind.ALLOW -> {
                    when (val outcome = executeApprovedStep(task, step, descriptor, approvalId = null)) {
                        is StepOutcome.Succeeded -> {
                            markStep(task.id, step.stepId, "SUCCEEDED", summary = outcome.summary)
                            taskRepository.recordToolCall(task.id)
                            index++
                        }

                        is StepOutcome.Failed -> return failStepAndTask(task, step, outcome.code ?: "EXECUTION_FAILED")
                        is StepOutcome.Unknown -> return failTask(task.id, "EXECUTION_UNKNOWN")
                        is StepOutcome.WaitingApproval -> {
                            // ALLOW 路径不会产生审批；防御性按失败处理。
                            return failStepAndTask(task, step, "UNEXPECTED_APPROVAL_REQUIRED")
                        }
                    }
                }

                PolicyDecisionKind.NEEDS_APPROVAL -> {
                    val now = System.currentTimeMillis()
                    val toolCallId = "tc-${UUID.randomUUID()}"
                    val approval = ApprovalBinder.create(
                        taskId = task.id,
                        stepId = step.stepId,
                        toolCallId = toolCallId,
                        descriptor = descriptor,
                        args = step.args,
                        policyVersion = POLICY_VERSION,
                        nowMillis = now,
                    )
                    approvalRepository.insert(approval, AgentArgsCodec.encode(step.args))
                    markStep(task.id, step.stepId, "WAITING_APPROVAL")
                    taskRepository.transition(task.id, TaskStatus.WAITING_APPROVAL, now)
                    return AgentOutcome.WaitingApproval(
                        taskId = task.id,
                        approvalId = approval.approvalId,
                        toolName = descriptor.name,
                        argSummary = safeArgSummary(step.args),
                        riskLevel = approval.riskLevel.name,
                        expiresAt = approval.expiresAt,
                    )
                }

                PolicyDecisionKind.DENY -> {
                    return failStepAndTask(task, step, decision.reason ?: "POLICY_DENIED")
                }
            }
        }
        val now = System.currentTimeMillis()
        taskRepository.transition(task.id, TaskStatus.VERIFYING, now)
        if (!taskRepository.transition(task.id, TaskStatus.COMPLETED, now)) {
            return AgentOutcome.Rejected("ILLEGAL_TRANSITION")
        }
        return AgentOutcome.Completed(task.id)
    }

    /** 批准并继续：decide(APPROVED) → 精确绑定校验 → 幂等执行该步 → 继续剩余步骤。 */
    suspend fun approveAndContinue(taskId: String, approvalId: String): AgentOutcome {
        return mutationMutex.withLock {
            val approval = approvalRepository.get(approvalId)
                ?: return AgentOutcome.Rejected("APPROVAL_NOT_FOUND")
            if (approval.taskId != taskId) return AgentOutcome.Rejected("APPROVAL_BINDING_MISMATCH")
            if (approval.status != ApprovalStatus.PENDING) {
                return AgentOutcome.Rejected(
                    if (approval.status == ApprovalStatus.EXPIRED) "APPROVAL_EXPIRED" else "APPROVAL_ALREADY_DECIDED",
                )
            }
            val rawArgs = approvalRepository.rawArgs(approvalId)
                ?: return AgentOutcome.Rejected("APPROVAL_ARGS_UNAVAILABLE")
            val args = AgentArgsCodec.decode(rawArgs)
            // B2：批准前确认任务仍可执行（未取消/未终止）。
            val preTask = taskRepository.getTask(taskId) ?: return AgentOutcome.Rejected("TASK_NOT_FOUND")
            if (preTask.status in TaskStateMachine.TERMINAL) {
                return AgentOutcome.Rejected("TASK_NOT_APPROVABLE:${preTask.status.name}")
            }
            if (!approvalRepository.decide(approvalId, ApprovalStatus.APPROVED, decidedBy = "USER")) {
                return AgentOutcome.Rejected("APPROVAL_DECIDE_FAILED")
            }
            // decide 之后重新读取：ApprovalValidator 要求状态为 APPROVED 且未消费。
            val decided = approvalRepository.get(approvalId)
                ?: return AgentOutcome.Rejected("APPROVAL_NOT_FOUND")
            val descriptor = coreRegistry.resolve(decided.toolId, decided.toolVersion)
                ?: return AgentOutcome.Rejected("TOOL_NOT_REGISTERED")
            val validation = ApprovalValidator.validate(
                ApprovalRequest(
                    taskId = taskId,
                    stepId = decided.stepId,
                    toolCallId = decided.toolCallId,
                    descriptor = descriptor,
                    args = args,
                    policyVersion = POLICY_VERSION,
                ),
                decided,
                System.currentTimeMillis(),
            )
            if (validation is ApprovalValidation.Invalid) {
                return AgentOutcome.Rejected(validation.code)
            }
            val task = taskRepository.getTask(taskId) ?: return AgentOutcome.Rejected("TASK_NOT_FOUND")
            // B2：decide 后再确认未被并发取消/终止；已取消任务绝不执行副作用。
            if (task.status in TaskStateMachine.TERMINAL) {
                return AgentOutcome.Rejected("TASK_NOT_APPROVABLE:${task.status.name}")
            }
            if (task.status == TaskStatus.WAITING_APPROVAL) {
                taskRepository.transition(taskId, TaskStatus.RUNNING, System.currentTimeMillis())
            }
            val step = PlanStep(stepId = decided.stepId, toolId = decided.toolId, args = args)
            when (val outcome = executeApprovedStep(task, step, descriptor, approvalId = approvalId)) {
                is StepOutcome.Succeeded -> {
                    markStep(task.id, decided.stepId, "SUCCEEDED", summary = outcome.summary)
                    taskRepository.recordToolCall(task.id)
                    approvalRepository.consume(approvalId)
                    return continueRemainingSteps(task, approvedStepId = decided.stepId)
                }

                is StepOutcome.Failed -> {
                    markStep(taskId, decided.stepId, "FAILED", code = outcome.code)
                    return failTask(taskId, outcome.code ?: "EXECUTION_FAILED")
                }

                is StepOutcome.Unknown -> {
                    markStep(taskId, decided.stepId, "UNKNOWN")
                    return failTask(taskId, "EXECUTION_UNKNOWN")
                }

                is StepOutcome.WaitingApproval -> return AgentOutcome.Rejected("UNEXPECTED_APPROVAL_REQUIRED")
            }
        }
    }

    /** 拒绝审批：任务转 FAILED（WAITING_APPROVAL → FAILED 合法），步骤标 DENIED。 */
    suspend fun denyApproval(taskId: String, approvalId: String): AgentOutcome {
        return mutationMutex.withLock {
            val approval = approvalRepository.get(approvalId)
                ?: return AgentOutcome.Rejected("APPROVAL_NOT_FOUND")
            if (approval.taskId != taskId) return AgentOutcome.Rejected("APPROVAL_BINDING_MISMATCH")
            if (approval.status != ApprovalStatus.PENDING) {
                return AgentOutcome.Rejected("APPROVAL_ALREADY_DECIDED")
            }
            if (!approvalRepository.decide(approvalId, ApprovalStatus.DENIED, decidedBy = "USER")) {
                return AgentOutcome.Rejected("APPROVAL_DECIDE_FAILED")
            }

            taskRepository.getTask(taskId)?.let { task ->
                if (task.status == TaskStatus.WAITING_APPROVAL) {
                    taskRepository.transition(taskId, TaskStatus.FAILED, System.currentTimeMillis())
                }
            }
            markStep(taskId, approval.stepId, "DENIED")
            return AgentOutcome.Rejected("DENIED")
        }
    }

    suspend fun cancelTask(taskId: String): AgentOutcome {
        return mutationMutex.withLock {
            val task = taskRepository.getTask(taskId) ?: return AgentOutcome.Rejected("TASK_NOT_FOUND")
            if (TaskStateMachine.TERMINAL.contains(task.status)) {
                return AgentOutcome.Rejected("TASK_TERMINAL:${task.status.name}")
            }
            if (!taskRepository.transition(taskId, TaskStatus.CANCELLED, System.currentTimeMillis())) {
                return AgentOutcome.Rejected("ILLEGAL_TRANSITION")
            }
            // B2：取消任务同时作废其所有待审批项，防止旧审批被继续执行。
            approvalRepository.cancelPendingForTask(taskId)
            return AgentOutcome.Completed(taskId)
        }
    }

    /** UI 刷新：清扫过期审批 + 任务/待审批快照（不含密钥）。 */
    suspend fun snapshot(): AgentSnapshot {
        approvalRepository.sweepExpired()
        val tasks = taskRepository.listTasks(50).map { task ->
            AgentTaskRecord(
                id = task.id,
                goal = task.goal,
                status = task.status,
                steps = taskRepository.listSteps(task.id),
                lastErrorCode = task.lastErrorCode,
            )
        }
        val approvals = approvalRepository.listPending().map { approval ->
            PendingApprovalRecord(
                approvalId = approval.approvalId,
                taskId = approval.taskId,
                stepId = approval.stepId,
                toolId = approval.toolId,
                toolName = toolDisplayName(approval.toolId),
                riskLevel = approval.riskLevel.name,
                argSummary = safeArgSummary(AgentArgsCodec.decode(approvalRepository.rawArgs(approval.approvalId))),
                expiresAt = approval.expiresAt,
            )
        }
        return AgentSnapshot(tasks, approvals)
    }

    // ---- 执行细节 ----

    private sealed interface StepOutcome {
        data class Succeeded(val summary: String) : StepOutcome
        data class Failed(val code: String?) : StepOutcome
        data object Unknown : StepOutcome
        data object WaitingApproval : StepOutcome
    }

    /**
     * 幂等执行一步：idempotencyKey = task/step/tool/version/args 哈希。
     * - 已 SUCCEEDED 的执行直接返回缓存结果，不重复副作用；
     * - 写工具抛异常（可能已有副作用）→ UNKNOWN，禁止自动重放；
     * - 只读工具异常 → FAILED。
     */
    private suspend fun executeApprovedStep(
        task: AgentTask,
        step: PlanStep,
        descriptor: ToolDescriptor,
        approvalId: String?,
    ): StepOutcome {
        val argsHash = CanonicalJson.canonicalArgsHash(step.args)
        val idempotencyKey = ToolExecutionRepository.sha256Hex(
            "${task.id}:${step.stepId}:${descriptor.toolId}:${descriptor.version}:$argsHash",
        )
        val execution = ToolExecution(
            executionId = "exe-${UUID.randomUUID()}",
            taskId = task.id,
            stepId = step.stepId,
            toolId = descriptor.toolId,
            toolVersion = descriptor.version,
            args = step.args,
            idempotencyKey = idempotencyKey,
        )
        // B2：执行副作用前再次确认任务未被取消/终止，避免已取消任务仍执行。
        val liveTask = taskRepository.getTask(task.id)
        if (liveTask == null || liveTask.status in TaskStateMachine.TERMINAL) {
            return StepOutcome.Failed("TASK_CANCELLED")
        }
        val existing = executionRepository.insertOrGet(execution, argsSha256 = argsHash)
        if (existing != null && existing.status == ExecutionStatus.SUCCEEDED.name) {
            return StepOutcome.Succeeded("该步骤此前已执行成功（幂等跳过）")
        }
        val executionId = existing?.executionId ?: execution.executionId
        // B2：崩溃残留的过期 RUNNING——写操作无法确认外部状态 → UNKNOWN，禁止盲目重放；只读可重新领取执行。
        if (existing != null && existing.status == ExecutionStatus.RUNNING.name) {
            val leaseActive = existing.leaseExpiresAt != null && existing.leaseExpiresAt!! > System.currentTimeMillis()
            if (leaseActive) return StepOutcome.Failed("EXECUTION_LEASE_BUSY")
            if (descriptor.sideEffectClass != SideEffectClass.READ_ONLY) {
                executionRepository.markUnknown(executionId, error = "LEASE_EXPIRED_UNCONFIRMED")
                return StepOutcome.Unknown
            }
        }
        if (!executionRepository.claim(executionId, owner = "agent-runtime")) {
            return StepOutcome.Failed("EXECUTION_LEASE_BUSY")
        }
        executionRepository.incrementAttempt(executionId)
        return try {
            val result = toolRegistry.execute(descriptor.toolId, step.args)
                ?: return StepOutcome.Failed("TOOL_NOT_REGISTERED")
            if (result.ok) {
                executionRepository.markSucceeded(executionId, summary = result.summary, code = null)
                StepOutcome.Succeeded(result.summary)
            } else {
                executionRepository.markFailed(executionId, error = result.code ?: "TOOL_FAILED")
                StepOutcome.Failed(result.code ?: "TOOL_FAILED")
            }
        } catch (_: Exception) {
            // 超时/异常且写工具可能已有副作用：UNKNOWN，先查询/人工，禁止自动重放。
            if (descriptor.sideEffectClass != SideEffectClass.READ_ONLY) {
                executionRepository.markUnknown(executionId, error = "EXTERNAL_STATE_UNCONFIRMED")
                StepOutcome.Unknown
            } else {
                executionRepository.markFailed(executionId, error = "EXECUTION_FAILED")
                StepOutcome.Failed("EXECUTION_FAILED")
            }
        }
    }

    /** 批准单步成功后继续剩余步骤（重新解析计划，从已批准步骤之后开始）。 */
    private suspend fun continueRemainingSteps(task: AgentTask, approvedStepId: String): AgentOutcome {
        val plan = taskRepository.listPlans(task.id).firstOrNull()
            ?: return finishTask(task.id)
        val parsed = PlanJsonParser.parse(plan.planJson, coreRegistry, AgentLimits(maxSteps = PlanJsonParser.MAX_STEPS))
        val steps = (parsed as? PlanParseResult.Parsed)?.steps ?: emptyList()
        val index = steps.indexOfFirst { it.stepId == approvedStepId }
        val start = if (index < 0) steps.size else index + 1
        return if (start >= steps.size) {
            finishTask(task.id)
        } else {
            runSteps(task, steps, startIndex = start)
        }
    }

    private suspend fun failStepAndTask(task: AgentTask, step: PlanStep, code: String): AgentOutcome {
        markStep(task.id, step.stepId, "FAILED", code = code)
        return failTask(task.id, code)
    }

    private suspend fun failTask(taskId: String, code: String): AgentOutcome {
        val task = taskRepository.getTask(taskId) ?: return AgentOutcome.Rejected("TASK_NOT_FOUND")
        if (task.status != TaskStatus.RUNNING && task.status != TaskStatus.VERIFYING &&
            task.status != TaskStatus.WAITING_APPROVAL
        ) {
            return AgentOutcome.Rejected(code)
        }
        taskRepository.transition(taskId, TaskStatus.FAILED, System.currentTimeMillis())
        return AgentOutcome.Rejected(code)
    }

    private suspend fun finishTask(taskId: String): AgentOutcome {
        val now = System.currentTimeMillis()
        taskRepository.transition(taskId, TaskStatus.VERIFYING, now)
        if (!taskRepository.transition(taskId, TaskStatus.COMPLETED, now)) {
            return AgentOutcome.Rejected("ILLEGAL_TRANSITION")
        }
        return AgentOutcome.Completed(taskId)
    }

    private suspend fun markStep(
        taskId: String,
        stepId: String,
        status: String,
        summary: String? = null,
        code: String? = null,
    ) {
        val current = taskRepository.listSteps(taskId).firstOrNull { it.stepId == stepId } ?: return
        taskRepository.addStep(
            current.copy(
                status = status,
                outputSummary = summary ?: current.outputSummary,
                errorCode = code ?: current.errorCode,
                finishedAt = if (isTerminalStep(status)) System.currentTimeMillis() else current.finishedAt,
            ),
        )
    }

    private fun isTerminalStep(status: String): Boolean = when (status) {
        "SUCCEEDED", "FAILED", "DENIED", "UNKNOWN", "SKIPPED" -> true
        else -> false
    }

    /** B2：步骤 DB 主键 = taskId:stepId，避免不同任务的 s1/s2 互相覆盖。 */
    private fun stepDbId(taskId: String, stepId: String): String = "$taskId:$stepId"

    private fun toolDisplayName(toolId: String): String = toolRegistry.descriptorOf(toolId)?.name ?: toolId

    private fun memoryRepository(): MemoryRepository = MemoryRepository(
        candidateDao = handle.database.memoryCandidateDao(),
        factDao = handle.database.memoryFactDao(),
        evidenceDao = handle.database.memoryEvidenceDao(),
        relationDao = handle.database.memoryRelationDao(),
        entityDao = handle.database.memoryEntityDao(),
        revisionDao = handle.database.memoryRevisionDao(),
        embeddingDao = handle.database.memoryEmbeddingDao(),
    )

    private fun reminderRepository(): ReminderRepository = ReminderRepository(handle.database.reminderDao())

    private inner class AndroidPermissionState : com.zhuli.assistant.core.agent.PermissionState {
        override fun isGranted(permission: String): Boolean =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

        override fun missingPermissions(required: List<String>): List<String> = required.filterNot { isGranted(it) }
    }

    companion object {
        const val POLICY_VERSION: String = "policy-1"
    }
}

/** 步骤输入摘要：只展示已知安全参数；其余显示“已绑定参数”，绝不把参数原样带进诊断/UI。 */
fun safeArgSummary(args: Map<String, String>): String {
    if (args.isEmpty()) return "（无参数）"
    val safeKeys = setOf("query", "status", "days", "title", "body", "description", "atEpochMillis", "beginEpochMillis", "endEpochMillis", "eventId")
    return args.entries.joinToString("；") { (key, value) ->
        if (key in safeKeys) {
            val shown = if (value.length > 40) value.take(40) + "…" else value
            "$key=$shown"
        } else {
            "$key=已绑定参数"
        }
    }
}
