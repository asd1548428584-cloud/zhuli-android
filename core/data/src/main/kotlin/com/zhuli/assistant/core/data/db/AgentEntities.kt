package com.zhuli.assistant.core.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * v5（A6/A7/A8）Agent 持久化实体。字段与 core:agent 纯领域模型对齐：
 * - [AgentTaskEntity] ↔ AgentTask（状态机 §8.6）；
 * - [ApprovalEntity] ↔ Approval（审批绑定 §8.4，存储 args 摘要哈希，不存原文）；
 * - [ToolExecutionEntity] ↔ ToolExecution（执行幂等与 UNKNOWN §8.5，lease/idempotency 唯一约束）。
 * 所有枚举以 String 存储；时间 epoch millis。
 */

/** 任务（§8.6）。 */
@Entity(
    tableName = "agent_task",
    indices = [Index(value = ["status"]), Index(value = ["updatedAt"])],
)
data class AgentTaskEntity(
    @PrimaryKey val id: String,
    val goal: String,
    val status: String,
    val providerId: String?,
    val modelId: String?,
    val planVersion: Int?,
    val modelCallCount: Int,
    val toolCallCount: Int,
    val maxModelCalls: Int?,
    val maxToolCalls: Int?,
    val lastErrorCode: String?,
    val parentTaskId: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val finishedAt: Long?,
)

/** 计划步骤（§8.7）。只存摘要，不存工具参数原文。 */
@Entity(
    tableName = "agent_step",
    indices = [Index(value = ["taskId"])],
)
data class AgentStepEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    /** 任务内逻辑步骤键（如 s1）；与 taskId 组合形成 DB 主键 id，避免跨任务主键冲突。 */
    val stepId: String,
    val stepIndex: Int,
    val toolId: String? = null,
    val status: String,
    val title: String? = null,
    val inputSummary: String? = null,
    val outputSummary: String? = null,
    val errorCode: String? = null,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val createdAt: Long,
)

/** 计划快照（§8.7）。planJson 为结构化计划的 JSON 文本。 */
@Entity(
    tableName = "plan",
    indices = [Index(value = ["taskId"])],
)
data class PlanEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val version: Int,
    val status: String,
    val planJson: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** 审批（§8.4）。canonicalArgsSha256 绑定本次调用参数；consumedAt 非空即已一次性消费。 */
@Entity(
    tableName = "approval",
    indices = [
        Index(value = ["taskId"]),
        Index(value = ["status"]),
        Index(value = ["expiresAt"]),
    ],
)
data class ApprovalEntity(
    @PrimaryKey val approvalId: String,
    val taskId: String,
    val stepId: String,
    val toolCallId: String,
    val toolId: String,
    val toolVersion: String,
    val canonicalArgsSha256: String,
    /** 规范化参数 JSON（存于 SQLCipher 加密库）；仅用于恢复待审批动作，绝不明文外泄。 */
    val argsJson: String,
    val riskLevel: String,
    val policyVersion: String,
    val createdAt: Long,
    val expiresAt: Long,
    val status: String,
    val decidedBy: String?,
    val decidedAt: Long?,
    val consumedAt: Long?,
)

/** 工具执行（§8.5）。idempotencyKey 唯一；lease 防止并发执行器重复处理。 */
@Entity(
    tableName = "tool_execution",
    indices = [
        Index(value = ["taskId"]),
        Index(value = ["idempotencyKey"], unique = true),
    ],
)
data class ToolExecutionEntity(
    @PrimaryKey val executionId: String,
    val taskId: String,
    val stepId: String,
    val toolCallId: String,
    val toolId: String,
    val toolVersion: String,
    val idempotencyKey: String,
    val argsSha256: String?,
    val status: String,
    val sideEffectState: String,
    val externalReference: String?,
    val resultSummary: String?,
    val resultCode: String?,
    val attemptCount: Int,
    val maxRetries: Int?,
    val errorCode: String?,
    val startedAt: Long?,
    val finishedAt: Long?,
    val leaseOwner: String?,
    val leaseExpiresAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
)
