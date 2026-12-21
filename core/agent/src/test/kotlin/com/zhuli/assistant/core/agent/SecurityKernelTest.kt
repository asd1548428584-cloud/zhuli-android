package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.model.policy.RiskLevel
import org.junit.Test

class SecurityKernelTest {
    private fun request(
        domain: SecurityDomain = SecurityDomain.RISK_POLICY,
        level: AutomationLevel = AutomationLevel.E2,
    ) = KernelChangeRequest(
        domain = domain,
        requestedBy = "skill.demo",
        reason = "技能希望放宽风险策略",
        automationLevel = level,
    )

    @Test
    fun allSecurityDomainsAreProtected() {
        SecurityDomain.entries.filter { it != SecurityDomain.SKILL_PARAMETER_TUNING }.forEach { domain ->
            assertThat(ProtectedCapabilitySet.isProtected(domain)).isTrue()
        }
        assertThat(ProtectedCapabilitySet.isProtected(SecurityDomain.SKILL_PARAMETER_TUNING)).isFalse()
        assertThat(ProtectedCapabilitySet.PROTECTED).containsAtLeast(
            SecurityDomain.PERMISSION_CHECK,
            SecurityDomain.EGRESS_GATEWAY,
            SecurityDomain.APPROVAL_BINDING,
            SecurityDomain.RISK_POLICY,
            SecurityDomain.CREDENTIALS,
            SecurityDomain.BUDGET,
            SecurityDomain.AUDIT,
            SecurityDomain.TASK_STATE_MACHINE,
            SecurityDomain.IDEMPOTENCY,
            SecurityDomain.SIGNING,
            SecurityDomain.CAPABILITY_REGISTRY,
        )
    }

    @Test
    fun skillsAndAutoLearningCannotModifyKernel() {
        val guard = SecurityKernelGuard()
        listOf(AutomationLevel.E0, AutomationLevel.E1, AutomationLevel.E2, AutomationLevel.E3).forEach { level ->
            val result = guard.authorizeChange(request(level = level))
            assertThat(result).isEqualTo(KernelGuardResult.Rejected("KERNEL_PROTECTED:${SecurityDomain.RISK_POLICY}"))
        }
    }

    @Test
    fun e4KernelChangeOnlyEscalatesToProposal() {
        val guard = SecurityKernelGuard()
        val result = guard.authorizeChange(request(level = AutomationLevel.E4))
        assertThat(result).isEqualTo(KernelGuardResult.Allowed(requiresApproval = true))
        // 手机端不能把提案当成已生效
        assertThat((result as KernelGuardResult.Allowed).requiresApproval).isTrue()
    }

    @Test
    fun permissionAndEgressDomainsAreHardProtected() {
        val guard = SecurityKernelGuard()
        listOf(SecurityDomain.PERMISSION_CHECK, SecurityDomain.EGRESS_GATEWAY, SecurityDomain.CREDENTIALS).forEach {
            domain ->
            val result = guard.authorizeChange(request(domain = domain, level = AutomationLevel.E2))
            assertThat(result).isEqualTo(KernelGuardResult.Rejected("KERNEL_PROTECTED:$domain"))
        }
        assertThat(ProtectedCapabilitySet.describe(SecurityDomain.EGRESS_GATEWAY)).contains("EgressGateway")
    }

    @Test
    fun autoEnableAllowsOnlyLowRiskNoNewSourceNoHighRiskAndTestsPassed() {
        val policy = AutoEnablePolicy()
        val safe = AutoEnableRequest(
            change = KernelChangeRequest(
                domain = SecurityDomain.RISK_POLICY,
                requestedBy = "auto-learning",
                reason = "自动调参",
                automationLevel = AutomationLevel.E1,
            ),
            risk = RiskLevel.R1,
            introducesNewDataSource = false,
            highRiskSideEffect = false,
            testsPassed = true,
        )
        // RISK_POLICY 受保护，即使条件全部满足也拒绝
        assertThat(policy.evaluate(safe)).isEqualTo(AutoEnableDecision.Rejected("KERNEL_PROTECTED"))
    }

    @Test
    fun autoEnableMatrix() {
        val policy = AutoEnablePolicy()
        fun request(level: AutomationLevel, risk: RiskLevel, newSource: Boolean, sideEffect: Boolean, tests: Boolean) =
            AutoEnableRequest(
                change = KernelChangeRequest(
                    domain = SecurityDomain.SKILL_PARAMETER_TUNING,
                    requestedBy = "auto-learning",
                    reason = "test",
                    automationLevel = level,
                ),
                risk = risk,
                introducesNewDataSource = newSource,
                highRiskSideEffect = sideEffect,
                testsPassed = tests,
            )
        // 受保护域 → 拒绝
        assertThat(
            policy.evaluate(
                request(AutomationLevel.E1, RiskLevel.R0, false, false, true)
                    .copy(change = request(AutomationLevel.E1, RiskLevel.R0, false, false, true).change.copy(domain = SecurityDomain.RISK_POLICY)),
            ),
        ).isEqualTo(AutoEnableDecision.Rejected("KERNEL_PROTECTED"))
        // E0–E3 非内核域 + 低风险 + 无新数据源 + 无高风险副作用 + 测试通过 → 自动启用
        listOf(AutomationLevel.E0, AutomationLevel.E1, AutomationLevel.E2, AutomationLevel.E3).forEach { level ->
            assertThat(policy.evaluate(request(level, RiskLevel.R0, false, false, true)))
                .isEqualTo(AutoEnableDecision.AutoEnable(level))
        }
        // R2 影响外部系统 → 需要审批
        assertThat(policy.evaluate(request(AutomationLevel.E2, RiskLevel.R2, false, false, true)))
            .isEqualTo(AutoEnableDecision.RequireApproval("R2_REQUIRES_APPROVAL"))
        // R3 拒绝
        assertThat(policy.evaluate(request(AutomationLevel.E2, RiskLevel.R3, false, false, true)))
            .isEqualTo(AutoEnableDecision.Rejected("R3_NOT_AUTOENABLEABLE"))
        // 新数据源 → 需要审批
        assertThat(policy.evaluate(request(AutomationLevel.E2, RiskLevel.R0, true, false, true)))
            .isEqualTo(AutoEnableDecision.RequireApproval("NEW_DATA_SOURCE_REQUIRES_APPROVAL"))
        // 测试未通过 → 需要审批
        assertThat(policy.evaluate(request(AutomationLevel.E2, RiskLevel.R0, false, false, false)))
            .isEqualTo(AutoEnableDecision.RequireApproval("TESTS_NOT_PASSED"))
        // E4 → 需要 PC/CI
        assertThat(policy.evaluate(request(AutomationLevel.E4, RiskLevel.R0, false, false, true)))
            .isEqualTo(AutoEnableDecision.RequireApproval("E4_REQUIRES_PC_CI"))
    }

    @Test
    fun e0ThroughE4CoveredByPolicy() {
        // 编译期保证五级都在
        assertThat(AutomationLevel.entries).hasSize(5)
    }
}
