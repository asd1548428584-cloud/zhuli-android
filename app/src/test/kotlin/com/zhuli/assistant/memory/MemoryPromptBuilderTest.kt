package com.zhuli.assistant.memory

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.memory.SourceTrust
import org.junit.Test

class MemoryPromptBuilderTest {

    @Test
    fun systemMessageContainsExtractionRulesAndJsonSchema() {
        val system = MemoryPromptBuilder.buildSystemMessage()
        assertThat(system).contains("记忆抽取器")
        assertThat(system).contains("JSON Schema")
        assertThat(system).contains("\"candidates\"")
        assertThat(system).contains("CONFLICT")
    }

    @Test
    fun userMessageCarriesSourceMetadataAndText() {
        val message = MemoryPromptBuilder.buildUserMessage(
            MemoryPromptBuilder.SourcePayload(
                sourceId = "src-1",
                sourceType = "SMS",
                title = "取件通知",
                text = "您的快递已到达",
            ),
        )
        assertThat(message).contains("src-1")
        assertThat(message).contains("SMS")
        assertThat(message).contains("取件通知")
        assertThat(message).contains("您的快递已到达")
    }

    @Test
    fun userMessageOmitsBlankTitle() {
        val message = MemoryPromptBuilder.buildUserMessage(
            MemoryPromptBuilder.SourcePayload(
                sourceId = "src-2",
                sourceType = "SHARE",
                title = "  ",
                text = "正文",
            ),
        )
        assertThat(message).doesNotContain("标题")
    }

    @Test
    fun truncateMarksTruncationOnlyWhenOverLimit() {
        assertThat(MemoryPromptBuilder.truncate("短文本")).isEqualTo("短文本")
        val long = "x".repeat(20_000)
        val truncated = MemoryPromptBuilder.truncate(long)
        assertThat(truncated.length).isLessThan(long.length)
        assertThat(truncated).endsWith("…（已截断）")
    }

    @Test
    fun sourceTrustMapsChatAsUserButSharedAndExternalAsExternal() {
        // B1：只有本应用内直接输入(CHAT)才是用户陈述；用户从其它应用分享的内容属外部未验证资料。
        assertThat(MemoryPromptBuilder.sourceTrustForSourceType("CHAT")).isEqualTo(SourceTrust.USER_EXPLICIT)
        assertThat(MemoryPromptBuilder.sourceTrustForSourceType("SHARE")).isEqualTo(SourceTrust.EXTERNAL_DATA)
        assertThat(MemoryPromptBuilder.sourceTrustForSourceType("share")).isEqualTo(SourceTrust.EXTERNAL_DATA)
        assertThat(MemoryPromptBuilder.sourceTrustForSourceType("SMS")).isEqualTo(SourceTrust.EXTERNAL_DATA)
        assertThat(MemoryPromptBuilder.sourceTrustForSourceType("NOTIFICATION")).isEqualTo(SourceTrust.EXTERNAL_DATA)
    }

    @Test
    fun evidenceRoleMapsTrustLevels() {
        assertThat(MemoryPromptBuilder.evidenceRoleFor(SourceTrust.USER_EXPLICIT))
            .isEqualTo(com.zhuli.assistant.core.memory.MemoryEvidenceRole.USER_STATEMENT)
        assertThat(MemoryPromptBuilder.evidenceRoleFor(SourceTrust.EXTERNAL_DATA))
            .isEqualTo(com.zhuli.assistant.core.memory.MemoryEvidenceRole.EXTERNAL_SOURCE)
    }
}
