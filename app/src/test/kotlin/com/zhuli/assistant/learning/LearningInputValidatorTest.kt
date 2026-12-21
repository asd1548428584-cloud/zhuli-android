package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LearningInputValidatorTest {
    @Test
    fun validInstructionPasses() {
        assertThat(LearningInputValidator.validate("总结今天", "把今天的通知按项目归类", "INSTRUCTION")).isNull()
    }

    @Test
    fun emptyTitleIsRejected() {
        assertThat(LearningInputValidator.validate("   ", "内容", "INSTRUCTION"))
            .isEqualTo(LearningInputValidator.CODE_EMPTY_TITLE)
    }

    @Test
    fun emptyContentIsRejected() {
        assertThat(LearningInputValidator.validate("标题", "   ", "EXPERIENCE"))
            .isEqualTo(LearningInputValidator.CODE_EMPTY_CONTENT)
    }

    @Test
    fun tooLongTitleIsRejected() {
        val title = "a".repeat(LearningInputValidator.MAX_TITLE_LENGTH + 1)
        assertThat(LearningInputValidator.validate(title, "内容", "INSTRUCTION"))
            .isEqualTo(LearningInputValidator.CODE_TITLE_TOO_LONG)
    }

    @Test
    fun tooLongContentIsRejected() {
        val content = "a".repeat(LearningInputValidator.MAX_CONTENT_LENGTH + 1)
        assertThat(LearningInputValidator.validate("标题", content, "INSTRUCTION"))
            .isEqualTo(LearningInputValidator.CODE_CONTENT_TOO_LONG)
    }

    @Test
    fun secretContentIsRejected() {
        val fakeKey = "sk-" + "proj-" + "abcdefghijklmnopqrstuvwxyz"
        assertThat(
            LearningInputValidator.validate("标题", "api_key=$fakeKey", "INSTRUCTION"),
        ).isEqualTo(LearningInputValidator.CODE_SECRET_DETECTED)
    }

    @Test
    fun invalidKindIsRejected() {
        assertThat(LearningInputValidator.validate("标题", "内容", "COMMAND"))
            .isEqualTo(LearningInputValidator.CODE_INVALID_KIND)
    }
}
