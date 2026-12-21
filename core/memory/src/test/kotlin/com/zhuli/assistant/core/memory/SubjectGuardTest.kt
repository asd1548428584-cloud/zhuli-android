package com.zhuli.assistant.core.memory

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SubjectGuardTest {

    @Test
    fun rejectsBrotherOccupationRecordedAsUser() {
        val verdict = SubjectGuard.validate(
            subjectName = MEMORY_USER_SUBJECT,
            predicate = "职业",
            value = "律师",
            originalText = "我哥哥是律师",
        )
        assertThat(verdict.status).isEqualTo(SubjectGuard.SubjectStatus.SUBJECT_IS_OTHER_PERSON)
        assertThat(verdict.detectedSubjectName).isEqualTo("我哥哥")
        assertThat(verdict.message).contains("我哥哥")
    }

    @Test
    fun acceptsUserOwnStatement() {
        val verdict = SubjectGuard.validate(
            subjectName = MEMORY_USER_SUBJECT,
            predicate = "职业",
            value = "工程师",
            originalText = "我是工程师",
        )
        assertThat(verdict.status).isEqualTo(SubjectGuard.SubjectStatus.OK)
    }

    @Test
    fun acceptsFactAboutBrotherWhenSubjectIsBrother() {
        val verdict = SubjectGuard.validate(
            subjectName = "哥哥",
            predicate = "职业",
            value = "律师",
            originalText = "我哥哥是律师",
        )
        assertThat(verdict.status).isEqualTo(SubjectGuard.SubjectStatus.OK)
    }

    @Test
    fun detectsOtherSubjectInTextForCorrectionUi() {
        assertThat(SubjectGuard.detectOtherSubject("我姐姐在银行工作")).isEqualTo("我姐姐")
        assertThat(SubjectGuard.detectOtherSubject("我是产品经理")).isNull()
    }

    @Test
    fun treatsBlankSubjectAsUserAndChecksText() {
        val verdict = SubjectGuard.validate(
            subjectName = "  ",
            predicate = "公司",
            value = "某公司",
            originalText = "我朋友的公司搬到上海了",
        )
        assertThat(verdict.status).isEqualTo(SubjectGuard.SubjectStatus.SUBJECT_IS_OTHER_PERSON)
    }

    @Test
    fun doesNotFlagUserMentioningOtherPeopleWithoutAttributeClaim() {
        val verdict = SubjectGuard.validate(
            subjectName = MEMORY_USER_SUBJECT,
            predicate = "偏好",
            value = "美式咖啡",
            originalText = "我同事也喜欢美式咖啡",
        )
        assertThat(verdict.status).isEqualTo(SubjectGuard.SubjectStatus.OK)
    }
}
