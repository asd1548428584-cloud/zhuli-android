package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExperienceCandidateProducerTest {
    private val now = 1_800_000_000_000L

    private fun task(
        id: String,
        goal: String,
        tools: List<String> = listOf("list_calendar", "create_reminder"),
        at: Long = now,
    ) = ExperienceHistoryTask(taskId = id, goal = goal, updatedAt = at, toolIds = tools)

    @Test
    fun threeCompletedOccurrencesFormOneCandidate() {
        val history = (1..3).map { task("t$it", "提醒我周五下午复盘项目") }
        val drafts = ExperienceCandidateProducer.build(history, now)
        assertThat(drafts).hasSize(1)
        val draft = drafts.single()
        assertThat(draft.occurrences).isEqualTo(3)
        assertThat(draft.confidence).isWithin(0.0001).of(0.6)
        assertThat(draft.title).startsWith(ExperienceCandidateProducer.TITLE_PREFIX)
        assertThat(draft.toolIds).containsExactly("list_calendar", "create_reminder").inOrder()
        // create_reminder 为写工具：候选必须标记逐次审批。
        assertThat(draft.requiresPerStepApproval).isTrue()
        assertThat(draft.content).contains("逐次审批")
        assertThat(draft.taskIds).containsExactly("t1", "t2", "t3").inOrder()
        assertThat(draft.id).startsWith("exp-cand-")
        assertThat(ExperienceCandidateProducer.stableId(draft.intentKey, draft.toolIds)).isEqualTo(draft.id)
    }

    @Test
    fun belowThresholdOrDifferentToolOrderDoesNotForm() {
        assertThat(
            ExperienceCandidateProducer.build(
                (1..2).map { task("t$it", "提醒我周五下午复盘项目") },
                now,
            ),
        ).isEmpty()
        val mixedTools = listOf(
            task("a", "提醒我周五下午复盘项目", listOf("list_calendar", "create_reminder")),
            task("b", "提醒我周五下午复盘项目", listOf("create_reminder")),
            task("c", "提醒我周五下午复盘项目", listOf("list_reminders", "create_reminder")),
        )
        assertThat(ExperienceCandidateProducer.build(mixedTools, now)).isEmpty()
    }

    @Test
    fun digitDifferencesShareIntentAndRaiseConfidenceSmoothly() {
        val history = listOf(
            task("a", "下午3点提醒我开会"),
            task("b", "下午4点提醒我开会"),
            task("c", "下午5点提醒我开会"),
            task("d", "下午6点提醒我开会"),
        )
        val draft = ExperienceCandidateProducer.build(history, now).single()
        assertThat(draft.occurrences).isEqualTo(4)
        assertThat(draft.confidence).isWithin(0.0001).of(0.65)
        assertThat(draft.aliases).isNotEmpty()
        assertThat(ExperienceCandidateProducer.normalizeIntent("下午3点提醒我开会"))
            .isEqualTo(ExperienceCandidateProducer.normalizeIntent("下午6点，提醒我开会！"))
    }

    @Test
    fun readOnlyPatternDoesNotClaimApprovalRequired() {
        val draft = ExperienceCandidateProducer.build(
            (1..3).map { task("t$it", "查询今天有哪些日程", listOf("list_calendar")) },
            now,
        ).single()
        assertThat(draft.requiresPerStepApproval).isFalse()
        assertThat(draft.content).doesNotContain("逐次审批；")
    }

    @Test
    fun tasksWithSecretShapedGoalAreNeverLearned() {
        val secretGoal = "请帮我保存 " + "sk-" + "proj-" + "a".repeat(24) + " 到配置"
        val drafts = ExperienceCandidateProducer.build(
            (1..3).map { task("t$it", secretGoal) },
            now,
        )
        assertThat(drafts).isEmpty()
    }

    @Test
    fun evidenceRoundTripIsLosslessAndMarkerIsDeterministic() {
        val draft = ExperienceCandidateProducer.build((1..3).map { task("t$it", "查询今天有哪些日程", listOf("list_calendar")) }, now).single()
        val evidence = ExperienceEvidence(
            occurrences = draft.occurrences,
            toolIds = draft.toolIds,
            requiresPerStepApproval = draft.requiresPerStepApproval,
            taskIds = draft.taskIds,
            lastSeenAt = draft.lastSeenAt,
        )
        assertThat(ExperienceEvidenceCodec.decode(ExperienceEvidenceCodec.encode(evidence))).isEqualTo(evidence)
        assertThat(ExperienceEvidenceCodec.decode(null)).isNull()
        assertThat(ExperienceEvidenceCodec.decode("not-json")).isNull()
        assertThat(ExperienceAliasCodec.decode(ExperienceAliasCodec.encode(draft.aliases))).containsExactlyElementsIn(draft.aliases)
    }
}
