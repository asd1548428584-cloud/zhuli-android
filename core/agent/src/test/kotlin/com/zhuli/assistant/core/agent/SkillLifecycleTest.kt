package com.zhuli.assistant.core.agent

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SkillLifecycleTest {
    @Test
    fun lifecycleAdvancesThroughApproval() {
        assertThat(SkillLifecycle.transition(SkillState.DRAFT, SkillState.VALIDATED)).isEqualTo(SkillTransition.Accepted(SkillState.DRAFT, SkillState.VALIDATED))
        assertThat(SkillLifecycle.transition(SkillState.VALIDATED, SkillState.DRY_RUN_PASSED))
            .isEqualTo(SkillTransition.Accepted(SkillState.VALIDATED, SkillState.DRY_RUN_PASSED))
        assertThat(SkillLifecycle.transition(SkillState.DRY_RUN_PASSED, SkillState.APPROVED))
            .isEqualTo(SkillTransition.Accepted(SkillState.DRY_RUN_PASSED, SkillState.APPROVED))
        assertThat(SkillLifecycle.transition(SkillState.APPROVED, SkillState.ACTIVE))
            .isEqualTo(SkillTransition.Accepted(SkillState.APPROVED, SkillState.ACTIVE))
        assertThat(SkillLifecycle.transition(SkillState.ACTIVE, SkillState.ARCHIVED))
            .isEqualTo(SkillTransition.Accepted(SkillState.ACTIVE, SkillState.ARCHIVED))
    }

    @Test
    fun illegalTransitionsAreRejected() {
        assertThat(SkillLifecycle.transition(SkillState.DRAFT, SkillState.ACTIVE))
            .isEqualTo(SkillTransition.Rejected("ILLEGAL_SKILL_TRANSITION:DRAFT->ACTIVE"))
        assertThat(SkillLifecycle.transition(SkillState.ARCHIVED, SkillState.DRAFT))
            .isEqualTo(SkillTransition.Rejected("ILLEGAL_SKILL_TRANSITION:ARCHIVED->DRAFT"))
        assertThat(SkillLifecycle.transition(SkillState.ACTIVE, SkillState.ACTIVE))
            .isEqualTo(SkillTransition.Rejected("NO_OP_TRANSITION"))
    }

    @Test
    fun rejectedSkillCanBeRevisedAsNewDraft() {
        assertThat(SkillLifecycle.transition(SkillState.VALIDATED, SkillState.REJECTED))
            .isEqualTo(SkillTransition.Accepted(SkillState.VALIDATED, SkillState.REJECTED))
        assertThat(SkillLifecycle.transition(SkillState.REJECTED, SkillState.DRAFT))
            .isEqualTo(SkillTransition.Accepted(SkillState.REJECTED, SkillState.DRAFT))
    }

    @Test
    fun versionsAreImmutableSnapshotsWithRetention() {
        val store = SkillVersionStore(retentionLimit = 3)
        val skill = ValidatedSkill(SoleSkill.skill("1.0.0"), validatedAt = 1_000L)
        val saved1 = store.save(skill, approvedBy = "user-1", approvedAt = 2_000L, testSummary = "ok")
        assertThat(saved1).isInstanceOf(VersionStoreResult.Saved::class.java)
        store.save(ValidatedSkill(SoleSkill.skill("1.1.0"), validatedAt = 1_000L), "user-1", 2_000L, "ok")
        store.save(ValidatedSkill(SoleSkill.skill("1.2.0"), validatedAt = 1_000L), "user-1", 2_000L, "ok")
        store.save(ValidatedSkill(SoleSkill.skill("1.3.0"), validatedAt = 1_000L), "user-1", 2_000L, "ok")
        assertThat(store.versions("demo.skill")).hasSize(3)
        assertThat(store.versions("demo.skill").map { it.skill.version }).containsExactly("1.1.0", "1.2.0", "1.3.0")
        assertThat(store.canRollback("demo.skill", "1.0.0")).isFalse()
    }

    @Test
    fun rollbackRequiresExistingTargetAndApproval() {
        val store = SkillVersionStore()
        store.save(ValidatedSkill(SoleSkill.skill("1.0.0"), validatedAt = 1_000L), "user-1", 2_000L, "ok")
        store.save(ValidatedSkill(SoleSkill.skill("1.1.0"), validatedAt = 1_000L), "user-1", 2_000L, "ok")

        val noApproval = store.rollback("demo.skill", "1.0.0", approvedBy = "")
        assertThat(noApproval).isEqualTo(RollbackResult.Rejected("ROLLBACK_REQUIRES_APPROVAL"))
        val missing = store.rollback("demo.skill", "0.9.9", approvedBy = "user-1")
        assertThat(missing).isEqualTo(RollbackResult.Rejected("ROLLBACK_TARGET_PRUNED_OR_MISSING"))
        val ok = store.rollback("demo.skill", "1.0.0", approvedBy = "user-1")
        assertThat(ok).isInstanceOf(RollbackResult.Accepted::class.java)
        assertThat((ok as RollbackResult.Accepted).snapshot.skill.version).isEqualTo("1.0.0")
    }

    @Test
    fun duplicateVersionSaveIsRejected() {
        val store = SkillVersionStore()
        val skill = ValidatedSkill(SoleSkill.skill("1.0.0"), validatedAt = 1_000L)
        store.save(skill, "user-1", 2_000L, "ok")
        val again = store.save(skill, "user-1", 2_000L, "ok")
        assertThat(again).isEqualTo(VersionStoreResult.Rejected("DUPLICATE_SKILL_VERSION"))
    }
}

private object SoleSkill {
    fun skill(version: String) = SkillDsl(
        skillId = "demo.skill",
        name = "示例技能",
        description = "用于测试",
        version = version,
        scope = "personal",
        requiredTools = emptyList(),
        inputSchema = kotlinx.serialization.json.JsonNull,
        steps = emptyList(),
        createdBy = "user-1",
        source = "experience",
        createdAt = 1_000L,
        updatedAt = 1_000L,
    )
}
