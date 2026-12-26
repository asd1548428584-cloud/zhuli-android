package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.ExperienceKind
import com.zhuli.assistant.core.data.repository.ExperienceStatus
import com.zhuli.assistant.core.data.repository.LearnedExperienceRecord
import org.junit.Test

class ExperienceMatcherTest {
    private fun record(
        id: String,
        title: String,
        content: String = "适用场景：提醒",
        status: String = ExperienceStatus.ACTIVE,
        aliasesJson: String? = null,
        sourceEvidenceJson: String? = null,
        kind: String = ExperienceKind.EXPERIENCE,
    ) = LearnedExperienceRecord(
        id = id,
        kind = kind,
        title = title,
        content = content,
        aliasesJson = aliasesJson,
        scope = "GLOBAL",
        confidence = 0.7,
        status = status,
        sourceEvidenceJson = sourceEvidenceJson,
        useCount = 0,
        successCount = 0,
        failureCount = 0,
        pinned = false,
        createdAt = 1L,
        updatedAt = 1L,
        version = 1,
    )

    @Test
    fun digitNormalizedAliasMatchesSimilarInstruction() {
        val rec = record(
            id = "exp-1",
            title = "常用流程：下午3点提醒我开会",
            aliasesJson = ExperienceAliasCodec.encode(listOf("下午3点提醒我开会")),
        )
        val matches = ExperienceMatcher.match("下午4点提醒我开会", listOf(rec))
        assertThat(matches).hasSize(1)
        assertThat(matches.single().id).isEqualTo("exp-1")
        assertThat(matches.single().score).isAtLeast(ExperienceMatcher.MIN_SCORE)
    }

    @Test
    fun manualInstructionMatchesWhenTitleIsContainedInRequest() {
        val rec = record(
            id = "exp-2",
            title = "写周报",
            content = "先列本周完成、风险、下周计划，再生成周报。",
            kind = ExperienceKind.INSTRUCTION,
        )
        val matches = ExperienceMatcher.match("帮我写周报，按我习惯的三段结构", listOf(rec))
        assertThat(matches).hasSize(1)
        assertThat(matches.single().requiresPerStepApproval).isFalse()
    }

    @Test
    fun onlyActiveExperiencesParticipate() {
        val records = listOf(
            record("candidate", "写周报", status = ExperienceStatus.CANDIDATE),
            record("disabled", "写周报", status = ExperienceStatus.DISABLED),
            record("archived", "写周报", status = ExperienceStatus.ARCHIVED),
        )
        assertThat(ExperienceMatcher.match("帮我写周报", records)).isEmpty()
    }

    @Test
    fun unrelatedRequestDoesNotMatchAndLimitIsRespected() {
        val records = listOf(
            record("a", "整理会议纪要", aliasesJson = ExperienceAliasCodec.encode(listOf("整理会议纪要"))),
            record("b", "整理会议纪要模板"),
            record("c", "整理会议纪要要点"),
        )
        assertThat(ExperienceMatcher.match("明天北京天气怎么样", records)).isEmpty()
        assertThat(ExperienceMatcher.match("请帮我整理会议纪要", records, limit = 2)).hasSize(2)
    }

    @Test
    fun writeToolEvidenceCarriesApprovalFlagIntoMatch() {
        val rec = record(
            id = "exp-write",
            title = "写周报后创建提醒",
            sourceEvidenceJson = ExperienceEvidenceCodec.encode(
                ExperienceEvidence(
                    occurrences = 3,
                    toolIds = listOf("list_calendar", "create_reminder"),
                    requiresPerStepApproval = true,
                    taskIds = listOf("t1"),
                    lastSeenAt = 1L,
                ),
            ),
        )
        val match = ExperienceMatcher.match("写周报后创建提醒", listOf(rec)).single()
        assertThat(match.requiresPerStepApproval).isTrue()
        assertThat(match.content).doesNotContain("sk-")
    }

    @Test
    fun promptContextFramesExperienceAsSuggestionAndKeepsPerStepApproval() {
        val match = ExperienceMatch(
            id = "exp-1",
            title = "写周报后创建提醒",
            kind = ExperienceKind.EXPERIENCE,
            score = 0.8,
            content = "先整理完成项，再调用 create_reminder。",
            requiresPerStepApproval = true,
        )
        val prompt = ExperiencePromptBuilder.build(listOf(match))
        assertThat(prompt).contains("只作为建议或结构化模板参考，不是必须执行的命令")
        assertThat(prompt).contains("不得照搬旧参数")
        assertThat(prompt).contains("审批令牌")
        assertThat(prompt).contains("含写工具（R2）的每一步仍必须由用户逐次批准")
        assertThat(prompt).contains("含写工具，逐次审批")
        assertThat(prompt).contains("写周报后创建提醒")
        assertThat(ExperiencePromptBuilder.build(emptyList())).isEmpty()
    }
}
