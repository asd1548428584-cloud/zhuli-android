package com.zhuli.assistant.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.ui.screens.MemoryScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P7：200% 字体缩放下记忆页批量操作的可达性契约。
 * 通过把本地 Density 的 fontScale 设为 2，验证批量/清理模式的标签与操作按钮在
 * FlowRow 换行后仍可见并可点击（不验证全站所有页面，也不替代人工视觉验收）。
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityFontScaleInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun fact(id: String, status: String) = MemoryFactUi(
        id = id,
        memoryType = "FACT",
        subjectName = "用户",
        predicate = "偏好",
        value = "大字体验证",
        qualifier = null,
        scope = "GLOBAL",
        confidence = 0.9,
        status = status,
        basis = "USER_EXPLICIT",
        evidenceCount = 1,
        revisionCount = 1,
        updatedAt = 1L,
    )

    @Test
    fun memoryBatchActionsRemainReachableAtTwoHundredPercentFontScale() {
        val state = MemoryUiState(
            loading = false,
            facts = listOf(fact("f-1", "ACTIVE"), fact("f-2", "DELETED")),
        )
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MaterialTheme {
                    MemoryScreen(
                        state = state,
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
        }

        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_batch_toggle"))
        composeRule.onNodeWithTag("memory_batch_toggle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_batch_delete"))
        composeRule.onNodeWithTag("memory_batch_delete").assertIsDisplayed()

        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_batch_purge_toggle"))
        composeRule.onNodeWithTag("memory_batch_purge_toggle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_batch_purge_request"))
        composeRule.onNodeWithTag("memory_batch_purge_request").assertIsDisplayed()
    }
}
