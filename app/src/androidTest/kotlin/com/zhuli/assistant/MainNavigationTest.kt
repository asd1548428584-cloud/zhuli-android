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
            composeRule.onAllNodesWithTag("screen_workbench").fetchSemanticsNodes().isNotEmpty()
        }
        // 首次启动要打开 SQLCipher/Keystore，先等 booting 卡消失再滚动。
        composeRule.waitUntil(timeoutMillis = 60_000) {
            composeRule.onAllNodesWithTag("workbench_booting").fetchSemanticsNodes().isEmpty()
        }
        // 计划页把 Agent 任务/审批前置，数据库状态卡不再保证首屏可见；先滚动到目标再等待。
        composeRule.onNodeWithTag("screen_workbench")
            .performScrollToNode(hasTestTag("workbench_db_status"))
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithTag("workbench_db_status").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("screen_workbench")
            .performScrollToNode(hasTestTag("write_probe_button"))
        composeRule.onNodeWithTag("write_probe_button").performClick()
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithText("成功：LOCAL_PROBE", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("tab_memory").performClick()
        composeRule.onNodeWithTag("screen_memory").assertExists()

        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("screen_settings").assertExists()
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithTag("settings_home").fetchSemanticsNodes().isNotEmpty()
        }
        // 新设置中心按类别拆分：先进入「通用与外观」，再改主题。
        composeRule.onNodeWithTag("settings_home")
            .performScrollToNode(hasTestTag("settings_hub_general"))
        composeRule.onNodeWithTag("settings_hub_general").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("settings_page_general").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings_page_general")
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
        // 返回设置中心，再进入数据与权限、网页与搜索、隐私与 DLP 页面确认不崩溃。
        composeRule.onNodeWithTag("settings_back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("settings_home").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings_home")
            .performScrollToNode(hasTestTag("settings_hub_web"))
        composeRule.onNodeWithTag("settings_hub_web").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("web_search_settings").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings_back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("settings_home").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings_home")
            .performScrollToNode(hasTestTag("settings_hub_privacy"))
        composeRule.onNodeWithTag("settings_hub_privacy").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("privacy_dlp_info").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
