package com.zhuli.assistant.core.agent

import com.zhuli.assistant.core.model.policy.RiskLevel

/**
 * V1.4 §8.3 风险判定与 §8.1 策略门。
 *
 * 规则：
 * - R0 只读无副作用：策略允许时可自主（ALLOW）；
 * - R1 低风险可撤销内部操作：策略允许内可 ALLOW 并记录/可撤销，否则 NEEDS_APPROVAL；
 * - R2 影响他人/外部系统：每次 MUST NEEDS_APPROVAL（即使之前同类批准过，除非同一 approvalId 精确绑定且未失效）；
 * - R3 财产/不可逆/安全：1.0 默认 DENY，不提供执行能力；
 * - 硬禁止工具/危险参数词（shell/root/SQL DROP/system credentials 等）直接 DENY；
 * - 模型自报风险不可信：风险由工具元数据 + 参数计算。
 * - 权限声明不等于系统已授权：未授予 → DENY。
 */
enum class PolicyDecisionKind {
    ALLOW,
    NEEDS_APPROVAL,
    DENY,
}

data class PolicyDecision(
    val kind: PolicyDecisionKind,
    val reason: String? = null,
    val riskLevel: RiskLevel,
) {
    val isAllowed: Boolean get() = kind == PolicyDecisionKind.ALLOW
}

/** 系统实际授权状态的抽象（声明 ≠ 已授权）。 */
interface PermissionState {
    fun isGranted(permission: String): Boolean

    fun missingPermissions(required: List<String>): List<String>
}

class SetPermissionState(private val granted: Set<String>) : PermissionState {
    override fun isGranted(permission: String): Boolean = permission in granted

    override fun missingPermissions(required: List<String>): List<String> = required.filterNot { it in granted }
}

data class TaskPolicy(
    val allowInternalWrites: Boolean = false,
    val allowExternalActions: Boolean = false,
    val authorizedScopes: Set<String> = emptySet(),
    val policyVersion: String = "policy-1",
)

data class ToolCallContext(
    val descriptor: ToolDescriptor,
    val args: Map<String, String>,
    val taskId: String,
    val stepId: String,
    val toolCallId: String,
    val permissionState: PermissionState,
    val taskPolicy: TaskPolicy,
    val nowMillis: Long,
    /** 模型自报风险：只记录，绝不作为决策依据。 */
    val modelReportedRiskLevel: RiskLevel? = null,
)

object HardDenyRules {
    private val FORBIDDEN_TOOL_PATTERNS = listOf(
        "shell", "exec", "eval", "root", "adb", "drop", "truncate", "credential", "credentialstore",
    )
    private val FORBIDDEN_ARG_PATTERNS = listOf(
        "shell:", "exec(", "eval(", "rm -rf", "drop table", "truncate table", "chmod 777",
        ":root", "su ", "credentials", "passwd", "private key", "ssh-rsa", "api key", "password=",
    )

    /** 返回违规原因（工具名或参数中的硬禁止词）；null 表示未命中。 */
    fun violatedBy(toolId: String, args: Map<String, String>): String? {
        val toolLower = toolId.lowercase()
        FORBIDDEN_TOOL_PATTERNS.firstOrNull { toolLower.contains(it) }?.let { return "HARD_DENIED_TOOL:$it" }
        args.forEach { (key, value) ->
            val keyLower = key.lowercase()
            val valueLower = value.lowercase()
            val normalizedKey = keyLower.replace("_", "").replace("-", "")
            if (normalizedKey.contains("secret") || normalizedKey.contains("apikey") ||
                normalizedKey.contains("password") || normalizedKey.contains("token")
            ) {
                return "HARD_DENIED_ARG:credential_key"
            }
            FORBIDDEN_ARG_PATTERNS.firstOrNull { keyLower.contains(it) || valueLower.contains(it) }?.let {
                return "HARD_DENIED_ARG:$it"
            }
        }
        return null
    }
}

object RiskPolicy {
    private val ESCALATION_ARG_PATTERNS = listOf(
        "force", "delete", "remove", "permanent", "overwrite", "bypass", "silent",
        "删除", "强制", "永久", "覆盖", "绕过",
    )

    /** 风险等级由本地策略根据工具元数据 + 参数计算，模型自报不参与。 */
    fun computeRisk(descriptor: ToolDescriptor, args: Map<String, String>): RiskLevel {
        var risk: RiskLevel = descriptor.riskLevel
        args.forEach { (key, value) ->
            val keyLower = key.lowercase()
            val valueLower = value.lowercase()
            if (ESCALATION_ARG_PATTERNS.any { keyLower.contains(it) || valueLower.contains(it) }) {
                risk = escalate(risk)
            }
        }
        return risk
    }

    private fun escalate(risk: RiskLevel): RiskLevel = when (risk) {
        RiskLevel.R0 -> RiskLevel.R1
        RiskLevel.R1 -> RiskLevel.R2
        RiskLevel.R2 -> RiskLevel.R3
        RiskLevel.R3 -> RiskLevel.R3
    }
}

class PolicyEngine(private val policyVersion: String = "policy-1") {
    fun evaluate(context: ToolCallContext): PolicyDecision {
        val violated = HardDenyRules.violatedBy(context.descriptor.toolId, context.args)
        if (violated != null) {
            return PolicyDecision(PolicyDecisionKind.DENY, violated, RiskLevel.R3)
        }

        val risk = RiskPolicy.computeRisk(context.descriptor, context.args)
        val base = context.descriptor.riskLevel

        // 权限声明不等于系统已授权
        val missing = context.permissionState.missingPermissions(context.descriptor.permissions)
        if (missing.isNotEmpty()) {
            return PolicyDecision(PolicyDecisionKind.DENY, "PERMISSION_NOT_GRANTED:${missing.joinToString()}", risk)
        }

        return when (base) {
            RiskLevel.R0 -> PolicyDecision(PolicyDecisionKind.ALLOW, null, risk)
            RiskLevel.R1 -> {
                val inScope = context.descriptor.allowlistedFor.isEmpty() ||
                    context.descriptor.allowlistedFor.any { it in context.taskPolicy.authorizedScopes }
                val allowed = context.taskPolicy.allowInternalWrites && inScope
                if (allowed) {
                    PolicyDecision(PolicyDecisionKind.ALLOW, "RECORDED_REVERSIBLE", risk)
                } else {
                    PolicyDecision(PolicyDecisionKind.NEEDS_APPROVAL, "R1_OUTSIDE_TASK_POLICY", risk)
                }
            }
            // R2：每次操作前明确确认；即使之前同类批准过，也必须重新绑定本次 toolCall
            RiskLevel.R2 -> PolicyDecision(PolicyDecisionKind.NEEDS_APPROVAL, "R2_REQUIRES_PER_CALL_APPROVAL", risk)
            // R3：1.0 默认不提供执行能力
            RiskLevel.R3 -> PolicyDecision(PolicyDecisionKind.DENY, "R3_NOT_EXECUTABLE_IN_V1", risk)
        }
    }
}
