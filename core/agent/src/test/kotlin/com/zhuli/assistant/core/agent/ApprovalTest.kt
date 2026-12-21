package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.RiskLevel
import org.junit.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ApprovalTest {
    private fun descriptor(toolId: String = "calendar.write", version: String = "1.0.0") = ToolDescriptor(
        toolId = toolId,
        version = version,
        name = "Tool $toolId",
        description = "测试工具",
        inputJsonSchema = buildJsonObject { put("type", "object") },
        riskLevel = RiskLevel.R2,
        sideEffectClass = SideEffectClass.SYSTEM_DATA_WRITE,
        idempotencyStrategy = IdempotencyStrategy.RETRY_ALLOWED,
        timeoutMillis = 5_000L,
    )

    private fun binderArgs() = mapOf("title" to "站会", "start" to "2026-12-22T09:00")

    private fun bind(
        descriptor: ToolDescriptor = descriptor(),
        args: Map<String, String> = binderArgs(),
        toolCallId: String = "call-1",
        now: Long = 10_000L,
        ttl: Long = 300_000L,
    ): Approval = ApprovalBinder.create(
        taskId = "task-1",
        stepId = "step-1",
        toolCallId = toolCallId,
        descriptor = descriptor,
        args = args,
        policyVersion = "policy-1",
        nowMillis = now,
        ttlMillis = ttl,
    )

    private fun request(
        descriptor: ToolDescriptor = descriptor(),
        args: Map<String, String> = binderArgs(),
        toolCallId: String = "call-1",
    ) = ApprovalRequest(
        taskId = "task-1",
        stepId = "step-1",
        toolCallId = toolCallId,
        descriptor = descriptor,
        args = args,
        policyVersion = "policy-1",
    )

    @Test
    fun boundApprovalIsValidBeforeDecision() {
        val book = ApprovalBook()
        val created = bind()
        assertThat(book.add(created)).isEqualTo(ApprovalDecision.Accepted(created))
        val approved = book.approve(created.approvalId, "user-1", 11_000L)
        assertThat(approved).isEqualTo(ApprovalDecision.Accepted(created.copy(
            status = ApprovalStatus.APPROVED,
            decidedBy = "user-1",
            decidedAt = 11_000L,
        )))
        val validation = ApprovalValidator.validate(
            request(),
            (approved as ApprovalDecision.Accepted).approval,
            12_000L,
        )
        assertThat(validation).isInstanceOf(ApprovalValidation.Valid::class.java)
    }

    @Test
    fun changedArgumentsInvalidateApproval() {
        val created = bind(args = mapOf("title" to "站会", "start" to "2026-12-22T09:00"))
        val approval = created.copy(
            status = ApprovalStatus.APPROVED,
            decidedBy = "user-1",
            decidedAt = 11_000L,
        )
        val changed = ApprovalValidator.validate(
            request(args = mapOf("title" to "站会", "start" to "2026-12-22T10:00")),
            approval,
            12_000L,
        )
        assertThat(changed).isEqualTo(ApprovalValidation.Invalid("ARGUMENTS_CHANGED", "canonicalArgsSha256"))
    }

    @Test
    fun changedToolVersionInvalidatesApproval() {
        val created = bind(descriptor = descriptor(version = "1.0.0"))
        val approval = created.copy(
            status = ApprovalStatus.APPROVED,
            decidedBy = "user-1",
            decidedAt = 11_000L,
        )
        val changed = ApprovalValidator.validate(
            request(descriptor = descriptor(version = "1.1.0")),
            approval,
            12_000L,
        )
        assertThat(changed).isEqualTo(ApprovalValidation.Invalid("TOOL_VERSION_CHANGED", "toolVersion"))
    }

    @Test
    fun expiredApprovalIsRejected() {
        val created = bind(now = 10_000L, ttl = 1_000L)
        val approval = created.copy(
            status = ApprovalStatus.APPROVED,
            decidedBy = "user-1",
            decidedAt = 10_500L,
        )
        val expired = ApprovalValidator.validate(request(), approval, 12_000L)
        assertThat(expired).isEqualTo(ApprovalValidation.Invalid("APPROVAL_EXPIRED", "expiresAt"))
        val swept = ApprovalBook().apply { add(created) }.sweepExpired(12_000L)
        assertThat(swept).hasSize(1)
        assertThat(swept.single().status).isEqualTo(ApprovalStatus.EXPIRED)
    }

    @Test
    fun differentToolCallCannotReuseSameTaskApproval() {
        val created = bind(toolCallId = "call-1")
        val approval = created.copy(
            status = ApprovalStatus.APPROVED,
            decidedBy = "user-1",
            decidedAt = 11_000L,
        )
        val reused = ApprovalValidator.validate(request(toolCallId = "call-2"), approval, 12_000L)
        assertThat(reused).isEqualTo(ApprovalValidation.Invalid("BINDING_MISMATCH", "toolCallId"))
    }

    @Test
    fun sameTaskMultipleCallsAreDistinctApprovals() {
        val first = bind(toolCallId = "call-1")
        val second = bind(toolCallId = "call-2")
        assertThat(first.approvalId).isNotEqualTo(second.approvalId)
        assertThat(first.canonicalArgsSha256).isEqualTo(second.canonicalArgsSha256)
        val book = ApprovalBook().apply { add(first); add(second) }
        assertThat(book.approve(first.approvalId, "user-1", 11_000L)).isInstanceOf(ApprovalDecision.Accepted::class.java)
        assertThat(book.approve(second.approvalId, "user-1", 11_000L)).isInstanceOf(ApprovalDecision.Accepted::class.java)
    }

    @Test
    fun oneTimeSemanticsConsumesAfterUse() {
        val created = bind()
        val book = ApprovalBook()
        book.add(created)
        book.approve(created.approvalId, "user-1", 11_000L)
        val approved = book.find(created.approvalId)!!
        assertThat(ApprovalValidator.validate(request(), approved, 12_000L)).isInstanceOf(ApprovalValidation.Valid::class.java)
        book.consume(created.approvalId)
        val consumed = book.find(created.approvalId)!!
        assertThat(consumed.consumed).isTrue()
        val again = ApprovalValidator.validate(request(), consumed, 12_000L)
        assertThat(again).isEqualTo(ApprovalValidation.Invalid("APPROVAL_ALREADY_CONSUMED", "consumed"))
        val doubleConsume = book.consume(created.approvalId)
        assertThat(doubleConsume).isEqualTo(ApprovalDecision.Rejected("APPROVAL_ALREADY_CONSUMED"))
    }

    @Test
    fun deniedAndCancelledApprovalsAreRejected() {
        val book = ApprovalBook()
        val created = bind()
        book.add(created)
        assertThat(book.deny(created.approvalId, "user-1", 11_000L)).isInstanceOf(ApprovalDecision.Accepted::class.java)
        assertThat(book.cancel(created.approvalId, "user-1", 12_000L))
            .isEqualTo(ApprovalDecision.Rejected("APPROVAL_ALREADY_DECIDED"))
        val denied = ApprovalValidator.validate(request(), created, 12_000L)
        assertThat(denied).isEqualTo(ApprovalValidation.Invalid("NOT_APPROVED", "status"))
    }

    @Test
    fun pendingApprovalCannotBeExecuted() {
        val created = bind()
        assertThat(ApprovalValidator.validate(request(), created, 11_000L))
            .isEqualTo(ApprovalValidation.Invalid("NOT_APPROVED", "status"))
    }
}
