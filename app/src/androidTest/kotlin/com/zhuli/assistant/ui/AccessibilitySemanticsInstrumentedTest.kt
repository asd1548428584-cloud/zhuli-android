package com.zhuli.assistant.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.ui.screens.MemoryScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P7：无数据库/无网络的 Compose 语义契约测试。
 * 覆盖页面标题 heading 与操作结果文本的 Polite live region。
 */
@RunWith(AndroidJUnit4::class)
class AccessibilitySemanticsInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun memoryTitleAndStatusExposeHeadingAndLiveRegionSemantics() {
        composeRule.setContent {
            MaterialTheme {
                MemoryScreen(
                    state = MemoryUiState(
                        loading = false,
                        message = "已删除 1 条事实（墓碑保留修订历史）",
                    ),
                    onQueryChange = {},
                    onSearch = {},
                    onExtractLatest = {},
                    onRebuildEmbeddings = {},
                    onAcceptCandidate = {},
                    onRejectCandidate = {},
                    onCorrectFact = { _, _ -> },
                    onDeleteFact = {},
                    onDeleteFacts = {},
                    onRequestBatchPurge = {},
                    onConfirmBatchPurge = {},
                    onCancelBatchPurge = {},
                    onPurgeFact = {},
                    onConfirmPurge = {},
                    onCancelPurge = {},
                    onClearMessage = {},
                )
            }
        }

        composeRule.onNodeWithTag("memory_title")
            .assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithTag("memory_message")
            .assertExists()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}
