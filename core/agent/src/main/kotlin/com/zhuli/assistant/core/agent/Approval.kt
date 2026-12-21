package com.zhuli.assistant.core.agent

import com.zhuli.assistant.core.model.policy.RiskLevel

/**
 * V1.4 §8.4 审批绑定：approvalId/taskId/stepId/toolCallId/toolId/toolVersion/
 * canonicalized args SHA-256/riskLevel/policyVersion/createdAt/expiresAt。
 * 任一绑定项变化即失效；不得只按 taskId 复用；支持一次性语义。
 */
enum class ApprovalStatus {
    PENDING,
    APPROVED,
    DENIED,
    CANCELLED,
    EXPIRED,
}

data class Approval(
    val approvalId: String,
    val taskId: String,
    val stepId: String,
    val toolCallId: String,
    val toolId: String,
    val toolVersion: String,
    val canonicalArgsSha256: String,
    val riskLevel: RiskLevel,
    val policyVersion: String,
    val createdAt: Long,
    val expiresAt: Long,
    val status: ApprovalStatus = ApprovalStatus.PENDING,
    val decidedBy: String? = null,
    val decidedAt: Long? = null,
    /** 一次性语义：校验通过后必须 consume，再次校验拒绝。 */
    val consumed: Boolean = false,
) {
    init {
        require(approvalId.isNotBlank()) { "MISSING_APPROVAL_ID" }
        require(taskId.isNotBlank()) { "MISSING_TASK_ID" }
        require(expiresAt > createdAt) { "INVALID_APPROVAL_TTL" }
    }
}

object ApprovalBinder {
    fun create(
        taskId: String,
        stepId: String,
        toolCallId: String,
        descriptor: ToolDescriptor,
        args: Map<String, String>,
        policyVersion: String,
        nowMillis: Long,
        ttlMillis: Long = 300_000L,
        riskLevel: RiskLevel? = null,
    ): Approval = Approval(
        approvalId = "apv-" +
            CanonicalJson.sha256Hex("$taskId:$stepId:$toolCallId:${descriptor.toolId}:${descriptor.version}").take(16),
        taskId = taskId,
        stepId = stepId,
        toolCallId = toolCallId,
        toolId = descriptor.toolId,
        toolVersion = descriptor.version,
        canonicalArgsSha256 = CanonicalJson.canonicalArgsHash(args),
        riskLevel = riskLevel ?: RiskPolicy.computeRisk(descriptor, args),
        policyVersion = policyVersion,
        createdAt = nowMillis,
        expiresAt = nowMillis + ttlMillis,
    )
}

data class ApprovalRequest(
    val taskId: String,
    val stepId: String,
    val toolCallId: String,
    val descriptor: ToolDescriptor,
    val args: Map<String, String>,
    val policyVersion: String,
)

sealed interface ApprovalValidation {
    data class Valid(val approval: Approval) : ApprovalValidation

    data class Invalid(val code: String, val field: String) : ApprovalValidation
}

object ApprovalValidator {
    /**
     * 校验审批与本次调用是否精确绑定：
     * taskId/stepId/toolCallId/toolId/toolVersion/args hash/risk/policyVersion + 未过期 + APPROVED + 未消费。
     * 参数/目标/时间/工具版本/风险任一变化即失效。
     */
    fun validate(request: ApprovalRequest, approval: Approval, nowMillis: Long): ApprovalValidation {
        fun invalid(code: String, field: String) = ApprovalValidation.Invalid(code, field)

        if (approval.status != ApprovalStatus.APPROVED) return invalid("NOT_APPROVED", "status")
        if (approval.consumed) return invalid("APPROVAL_ALREADY_CONSUMED", "consumed")
        if (approval.taskId != request.taskId) return invalid("BINDING_MISMATCH", "taskId")
        if (approval.stepId != request.stepId) return invalid("BINDING_MISMATCH", "stepId")
        if (approval.toolCallId != request.toolCallId) return invalid("BINDING_MISMATCH", "toolCallId")
        if (approval.toolId != request.descriptor.toolId) return invalid("BINDING_MISMATCH", "toolId")
        if (approval.toolVersion != request.descriptor.version) return invalid("TOOL_VERSION_CHANGED", "toolVersion")
        if (approval.canonicalArgsSha256 != CanonicalJson.canonicalArgsHash(request.args)) {
            return invalid("ARGUMENTS_CHANGED", "canonicalArgsSha256")
        }
        if (approval.riskLevel != RiskPolicy.computeRisk(request.descriptor, request.args)) {
            return invalid("RISK_CHANGED", "riskLevel")
        }
        if (approval.policyVersion != request.policyVersion) return invalid("POLICY_CHANGED", "policyVersion")
        if (nowMillis > approval.expiresAt) return invalid("APPROVAL_EXPIRED", "expiresAt")
        return ApprovalValidation.Valid(approval)
    }
}

sealed interface ApprovalDecision {
    data class Accepted(val approval: Approval) : ApprovalDecision

    data class Rejected(val code: String) : ApprovalDecision
}

class ApprovalBook {
    private val items = LinkedHashMap<String, Approval>()

    fun add(approval: Approval): ApprovalDecision {
        if (items.containsKey(approval.approvalId)) return ApprovalDecision.Rejected("DUPLICATE_APPROVAL_ID")
        items[approval.approvalId] = approval
        return ApprovalDecision.Accepted(approval)
    }

    fun find(approvalId: String): Approval? = items[approvalId]

    fun approve(approvalId: String, decidedBy: String, nowMillis: Long): ApprovalDecision = decide(
        approvalId, decidedBy, nowMillis,
    ) { current -> current.copy(status = ApprovalStatus.APPROVED, decidedBy = decidedBy, decidedAt = nowMillis) }

    fun deny(approvalId: String, decidedBy: String, nowMillis: Long): ApprovalDecision = decide(
        approvalId, decidedBy, nowMillis,
    ) { current -> current.copy(status = ApprovalStatus.DENIED, decidedBy = decidedBy, decidedAt = nowMillis) }

    fun cancel(approvalId: String, decidedBy: String, nowMillis: Long): ApprovalDecision = decide(
        approvalId, decidedBy, nowMillis,
    ) { current -> current.copy(status = ApprovalStatus.CANCELLED, decidedBy = decidedBy, decidedAt = nowMillis) }

    /** 一次性消费：成功后再次校验/消费被拒绝。 */
    fun consume(approvalId: String): ApprovalDecision {
        val current = items[approvalId] ?: return ApprovalDecision.Rejected("APPROVAL_NOT_FOUND")
        if (current.consumed) return ApprovalDecision.Rejected("APPROVAL_ALREADY_CONSUMED")
        val updated = current.copy(consumed = true)
        items[approvalId] = updated
        return ApprovalDecision.Accepted(updated)
    }

    /** 过期处理：把未决策且已过期的 PENDING 标记为 EXPIRED。 */
    fun sweepExpired(nowMillis: Long): List<Approval> {
        val expired = items.values.filter {
            it.status == ApprovalStatus.PENDING && nowMillis > it.expiresAt
        }
        val updated = expired.map { it.copy(status = ApprovalStatus.EXPIRED) }
        updated.forEach { items[it.approvalId] = it }
        return updated
    }

    private fun decide(
        approvalId: String,
        decidedBy: String,
        nowMillis: Long,
        transform: (Approval) -> Approval,
    ): ApprovalDecision {
        val current = items[approvalId] ?: return ApprovalDecision.Rejected("APPROVAL_NOT_FOUND")
        if (current.status != ApprovalStatus.PENDING) {
            return ApprovalDecision.Rejected("APPROVAL_ALREADY_DECIDED")
        }
        if (nowMillis > current.expiresAt) {
            items[approvalId] = current.copy(status = ApprovalStatus.EXPIRED)
            return ApprovalDecision.Rejected("APPROVAL_EXPIRED")
        }
        val updated = transform(current)
        items[approvalId] = updated
        return ApprovalDecision.Accepted(updated)
    }
}
