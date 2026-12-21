package com.zhuli.assistant

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainNavigationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun fourTabsNavigateAndLocalProbeWritesThenReadsBack() {
        composeRule.onNodeWithTag("screen_chat").assertExists()

        composeRule.onNodeWithTag("tab_workbench").performClick()
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithTag("workbench_db_status").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("write_probe_button").performClick()
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithText("成功：LOCAL_PROBE", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("tab_memory").performClick()
        composeRule.onNodeWithTag("screen_memory").assertExists()

        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("screen_settings").assertExists()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("provider_settings").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("screen_settings")
            .performScrollToNode(hasTestTag("setting_appearance.theme"))
        composeRule.onNodeWithTag("setting_appearance.theme_DARK").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("当前值：DARK", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("setting_reset_appearance.theme").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("当前值：SYSTEM", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }
}
