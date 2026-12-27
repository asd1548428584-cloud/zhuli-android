package com.zhuli.assistant.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.ui.screens.MemoryScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P4：记忆删除 UI 契约（无数据库/无网络，仅验证界面状态与回调）。
 *
 * - DELETED 事实只提供「彻底删除」入口；
 * - 首次点击只回调 onPurgeFact，由 ViewModel 加载影响预览；
 * - 预览对话框展示证据/修订/向量计数，确认与取消分别走独立回调。
 */
@RunWith(AndroidJUnit4::class)
class MemoryDeletionUiInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun fact(id: String, status: String) = MemoryFactUi(
        id = id,
        memoryType = "FACT",
        subjectName = "用户",
        predicate = "偏好",
        value = "美式咖啡",
        qualifier = null,
        scope = "GLOBAL",
        confidence = 0.9,
        status = status,
        basis = "USER_EXPLICIT",
        evidenceCount = 2,
        revisionCount = 3,
        updatedAt = 1L,
    )

    @Test
    fun deletedFactOpensImpactPreviewAndConfirmCancelCallbacks() {
        var purgedId: String? = null
        var confirmed = 0
        var cancelled = 0
        val state = mutableStateOf(
            MemoryUiState(
                loading = false,
                facts = listOf(fact("f-1", "DELETED")),
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                MemoryScreen(
                    state = state.value,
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
                    onPurgeFact = { purgedId = it },
                    onConfirmPurge = { confirmed++ },
                    onCancelPurge = { cancelled++ },
                    onClearMessage = {},
                )
            }
        }

        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_fact_f-1_purge"))
        composeRule.onNodeWithTag("memory_fact_f-1_purge").assertExists().performClick()
        assertEquals("f-1", purgedId)
        assertNull(state.value.pendingPurge)

        // ViewModel 加载影响预览后更新状态；不确认前不得触发确认回调。
        state.value = state.value.copy(
            pendingPurge = MemoryPurgePreviewUi(
                factId = "f-1",
                evidenceCount = 2,
                revisionCount = 3,
                embeddingCount = 1,
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("彻底删除这条记忆？").assertExists()
        composeRule.onNodeWithText("2 条证据", substring = true).assertExists()
        assertEquals(0, confirmed)

        composeRule.onNodeWithTag("memory_purge_confirm").performClick()
        assertEquals(1, confirmed)
        composeRule.onNodeWithTag("memory_purge_cancel").performClick()
        assertEquals(1, cancelled)
    }

    @Test
    fun activeFactOffersSoftDeleteButNoPurgeEntry() {
        val state = MemoryUiState(
            loading = false,
            facts = listOf(fact("f-2", "ACTIVE")),
        )
        composeRule.setContent {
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

        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_fact_f-2_delete"))
        composeRule.onNodeWithTag("memory_fact_f-2_delete").assertExists().assertIsEnabled()
        composeRule.onNodeWithTag("memory_fact_f-2_purge").assertDoesNotExist()
    }

    @Test
    fun batchSoftDeleteSelectsActiveFactsAndConfirmsIds() {
        var deletedIds: Set<String>? = null
        val state = MemoryUiState(
            loading = false,
            facts = listOf(
                fact("f-10", "ACTIVE"),
                fact("f-11", "ACTIVE"),
                fact("f-12", "DELETED"),
            ),
        )
        composeRule.setContent {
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
                    onDeleteFacts = { deletedIds = it },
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

        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_batch_toggle"))
        composeRule.onNodeWithTag("memory_batch_toggle").performClick()
        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_fact_f-10_select"))
        composeRule.onNodeWithTag("memory_fact_f-10_select").performClick()
        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_fact_f-11_select"))
        composeRule.onNodeWithTag("memory_fact_f-11_select").performClick()
        // DELETED 事实不进入批量软删除选择（只可逐条走彻底删除确认）。
        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_fact_f-12"))
        composeRule.onNodeWithTag("memory_fact_f-12_select").assertDoesNotExist()

        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_batch_delete"))
        composeRule.onNodeWithTag("memory_batch_delete").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("批量删除所选记忆？").assertExists()
        composeRule.onNodeWithText("2 条有效记忆", substring = true).assertExists()
        assertEquals(null, deletedIds)
        composeRule.onNodeWithTag("memory_batch_confirm").performClick()
        assertEquals(setOf("f-10", "f-11"), deletedIds)
        composeRule.onNodeWithText("批量删除所选记忆？").assertDoesNotExist()
    }

    @Test
    fun batchPurgeOnlySelectsDeletedFactsAndConfirmsCallbacks() {
        var requestedIds: Set<String>? = null
        var confirmed = 0
        var cancelled = 0
        val state = mutableStateOf(
            MemoryUiState(
                loading = false,
                facts = listOf(
                    fact("f-20", "ACTIVE"),
                    fact("f-21", "DELETED"),
                    fact("f-22", "DELETED"),
                ),
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                MemoryScreen(
                    state = state.value,
                    onQueryChange = {},
                    onSearch = {},
                    onExtractLatest = {},
                    onRebuildEmbeddings = {},
                    onAcceptCandidate = {},
                    onRejectCandidate = {},
                    onCorrectFact = { _, _ -> },
                    onDeleteFact = {},
                    onDeleteFacts = {},
                    onRequestBatchPurge = { requestedIds = it },
                    onConfirmBatchPurge = { confirmed++ },
                    onCancelBatchPurge = { cancelled++ },
                    onPurgeFact = {},
                    onConfirmPurge = {},
                    onCancelPurge = {},
                    onClearMessage = {},
                )
            }
        }

        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_batch_purge_toggle"))
        composeRule.onNodeWithTag("memory_batch_purge_toggle").performClick()
        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_fact_f-21_select"))
        composeRule.onNodeWithTag("memory_fact_f-21_select").performClick()
        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_fact_f-22_select"))
        composeRule.onNodeWithTag("memory_fact_f-22_select").performClick()
        // 批量彻底清理只允许选择 DELETED 事实，ACTIVE 不出现选择框。
        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_fact_f-20"))
        composeRule.onNodeWithTag("memory_fact_f-20_select").assertDoesNotExist()

        composeRule.onNodeWithTag("screen_memory")
            .performScrollToNode(hasTestTag("memory_batch_purge_request"))
        composeRule.onNodeWithTag("memory_batch_purge_request").performClick()
        assertEquals(setOf("f-21", "f-22"), requestedIds)
        assertNull(state.value.pendingBatchPurge)

        // ViewModel 聚合影响预览后更新状态；确认前不触发确认回调。
        state.value = state.value.copy(
            pendingBatchPurge = MemoryBatchPurgePreviewUi(
                factIds = setOf("f-21", "f-22"),
                evidenceCount = 5,
                revisionCount = 4,
                embeddingCount = 2,
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("彻底清理所选记忆？").assertExists()
        composeRule.onNodeWithText("2 条已删除记忆", substring = true).assertExists()
        assertEquals(0, confirmed)

        composeRule.onNodeWithTag("memory_batch_purge_confirm").performClick()
        assertEquals(1, confirmed)
        composeRule.onNodeWithTag("memory_batch_purge_cancel").performClick()
        assertEquals(1, cancelled)
    }
}
