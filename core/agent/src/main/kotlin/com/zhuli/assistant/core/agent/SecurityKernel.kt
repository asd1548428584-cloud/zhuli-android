package com.zhuli.assistant.core.agent

import com.zhuli.assistant.core.model.policy.RiskLevel

/**
 * V1.4 §9.2 安全内核边界：权限检查、Egress、审批、风险、密钥、预算、
 * 审计、状态机、幂等与签名等能力不可被 E0–E3 的普通记忆/技能/工作流/参数自适应修改。
 */
enum class SecurityDomain {
    PERMISSION_CHECK,
    EGRESS_GATEWAY,
    DATA_CLASSIFICATION,
    APPROVAL_BINDING,
    RISK_POLICY,
    CREDENTIALS,
    BUDGET,
    AUDIT,
    TASK_STATE_MACHINE,
    IDEMPOTENCY,
    SIGNING,
    CAPABILITY_REGISTRY,
    /** 技能/工作流自身的参数与模板调优：不属于安全内核。 */
    SKILL_PARAMETER_TUNING,
}

object ProtectedCapabilitySet {
    /** 安全内核全部域受保护（技能参数调优除外）；技能/自动学习一律不能改写。 */
    /** 技能参数调优不是安全内核；其余域均为硬保护，技能/自动学习不能修改。 */
    val PROTECTED: Set<SecurityDomain> = SecurityDomain.entries.toSet() - SecurityDomain.SKILL_PARAMETER_TUNING

    fun isProtected(domain: SecurityDomain): Boolean = domain in PROTECTED

    fun describe(domain: SecurityDomain): String = when (domain) {
        SecurityDomain.PERMISSION_CHECK -> "Android 权限检查"
        SecurityDomain.EGRESS_GATEWAY -> "EgressGateway 与敏感数据分类硬红线"
        SecurityDomain.DATA_CLASSIFICATION -> "数据分级"
        SecurityDomain.APPROVAL_BINDING -> "审批绑定与风险等级"
        SecurityDomain.RISK_POLICY -> "RiskPolicy"
        SecurityDomain.CREDENTIALS -> "API/数据库密钥"
        SecurityDomain.BUDGET -> "预算限制"
        SecurityDomain.AUDIT -> "审计"
        SecurityDomain.TASK_STATE_MACHINE -> "任务状态机与幂等/回滚"
        SecurityDomain.IDEMPOTENCY -> "执行幂等"
        SecurityDomain.SIGNING -> "系统安装/签名流程"
        SecurityDomain.CAPABILITY_REGISTRY -> "Capability 注册与集成"
        SecurityDomain.SKILL_PARAMETER_TUNING -> "技能参数调优（非内核）"
    }
}

data class KernelChangeRequest(
    val domain: SecurityDomain,
    val requestedBy: String,
    val reason: String,
    val automationLevel: AutomationLevel,
)

sealed interface KernelGuardResult {
    data class Rejected(val code: String) : KernelGuardResult

    /** requiresApproval=true 表示只能升级为提案（用户审批 + PC/CI），不能在手机端直接生效。 */
    data class Allowed(val requiresApproval: Boolean) : KernelGuardResult
}

class SecurityKernelGuard {
    fun authorizeChange(request: KernelChangeRequest): KernelGuardResult {
        if (!ProtectedCapabilitySet.isProtected(request.domain)) {
            return KernelGuardResult.Allowed(requiresApproval = false)
        }
        // 安全内核：E0–E3 永远拒绝；E4 也只能升级为提案，不能在运行时直接修改
        return if (request.automationLevel == AutomationLevel.E4) {
            KernelGuardResult.Allowed(requiresApproval = true)
        } else {
            KernelGuardResult.Rejected("KERNEL_PROTECTED:${request.domain}")
        }
    }
}

/** V1.4 §9.1 自进化五级。 */
enum class AutomationLevel {
    E0,
    E1,
    E2,
    E3,
    E4,
}

data class AutoEnableRequest(
    val change: KernelChangeRequest,
    val risk: RiskLevel,
    val introducesNewDataSource: Boolean,
    val highRiskSideEffect: Boolean,
    val testsPassed: Boolean,
)

sealed interface AutoEnableDecision {
    data class AutoEnable(val level: AutomationLevel) : AutoEnableDecision

    data class RequireApproval(val code: String) : AutoEnableDecision

    data class Rejected(val code: String) : AutoEnableDecision
}

/**
 * 自动启用纯逻辑：低风险、不扩权、不引入新数据源、不触发高风险副作用且测试通过，
 * 才能按配置自动启用；否则需要审批。安全内核变更一律拒绝自动启用。
 */
class AutoEnablePolicy {
    fun evaluate(request: AutoEnableRequest): AutoEnableDecision {
        if (ProtectedCapabilitySet.isProtected(request.change.domain)) {
            return AutoEnableDecision.Rejected("KERNEL_PROTECTED")
        }
        if (request.risk == RiskLevel.R3) return AutoEnableDecision.Rejected("R3_NOT_AUTOENABLEABLE")
        if (request.risk.ordinal >= RiskLevel.R2.ordinal) {
            return AutoEnableDecision.RequireApproval("R2_REQUIRES_APPROVAL")
        }
        if (request.introducesNewDataSource) {
            return AutoEnableDecision.RequireApproval("NEW_DATA_SOURCE_REQUIRES_APPROVAL")
        }
        if (request.highRiskSideEffect) {
            return AutoEnableDecision.RequireApproval("HIGH_RISK_SIDE_EFFECT_REQUIRES_APPROVAL")
        }
        if (!request.testsPassed) return AutoEnableDecision.RequireApproval("TESTS_NOT_PASSED")
        if (request.change.automationLevel == AutomationLevel.E4) {
            return AutoEnableDecision.RequireApproval("E4_REQUIRES_PC_CI")
        }
        return AutoEnableDecision.AutoEnable(request.change.automationLevel)
    }
}
