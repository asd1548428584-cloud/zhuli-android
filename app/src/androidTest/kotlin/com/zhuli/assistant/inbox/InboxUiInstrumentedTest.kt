package com.zhuli.assistant.inbox

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.MainActivity
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.SourceInput
import com.zhuli.assistant.core.model.inbox.InboxSourceState
import com.zhuli.assistant.di.AppContainer
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P3：信息箱 UI 的真实交互（搜索过滤 → 展开详情 → 忽略 → 恢复 → 重新处理 → 删除来源）。
 * 通过真实 MainActivity + Compose 语义树验证操作入口可见、DB 状态变化与 UI 刷新。
 */
@RunWith(AndroidJUnit4::class)
class InboxUiInstrumentedTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun inboxExpandIgnoreRestoreAndDeleteRefreshesUi() {
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithTag("screen_chat").fetchSemanticsNodes().isNotEmpty()
        }
        val app = ApplicationProvider.getApplicationContext<ZhuliApplication>()
        var handle: AppContainer.Bootstrapped? = null
        composeRule.waitUntil(timeoutMillis = 60_000) {
            when (val outcome = app.container.current()) {
                is AppContainer.BootOutcome.Ready -> {
                    handle = outcome.handle
                    true
                }

                else -> false
            }
        }
        val h = handle ?: error("bootstrap not ready")
        val smsEnabledBefore = runBlocking { h.dataSourceConfig.isEnabled("SMS") }
        val smsApiBefore = runBlocking { h.dataSourceConfig.isApiAllowed("SMS") }
        val marker = System.currentTimeMillis()
        val tracking = "YTO$marker"
        val smsId = runBlocking {
            h.sources.submit(
                SourceInput(
                    sourceType = "SMS",
                    sourceRef = "inbox-ui-test",
                    sourceKey = "inbox-ui-sms-$marker",
                    capturedAt = marker,
                    contentText = "圆通快递 $tracking 已到网点，请凭取件码 3-5-6789 取件。",
                    originPackage = "com.android.mms",
                ),
            )
        } ?: error("sms insert failed")
        val notifId = runBlocking {
            h.sources.submit(
                SourceInput(
                    sourceType = "NOTIFICATION",
                    sourceRef = "inbox-ui-test",
                    sourceKey = "inbox-ui-notif-$marker",
                    capturedAt = marker + 500L,
                    contentText = "圆通速运 YTO $marker 已签收",
                    originPackage = "com.yto.express",
                    title = "圆通签收通知",
                ),
            )
        } ?: error("notification insert failed")
        app.container.notifyDataChanged()
        val itemKey = "parcel:YTO:$tracking"
        val uiRows = runBlocking { listOfNotNull(h.sources.get(smsId), h.sources.get(notifId)) }
        val projected = InboxProjection.build(
            uiRows.map { row ->
                InboxSourceSnapshot(
                    sourceId = row.id,
                    sourceType = row.sourceType,
                    sourceRef = row.sourceRef,
                    sourceKey = row.sourceKey,
                    capturedAt = row.capturedAt,
                    contentText = row.contentText,
                    title = row.title,
                    originPackage = row.originPackage,
                    metadataJson = row.metadataJson,
                    inboxState = row.inboxState,
                )
            },
        )
        check(projected.size == 1) { "projection size=${projected.size} keys=${projected.map { it.canonicalKey }}" }
        check(projected.single().evidenceSourceIds.containsAll(listOf(smsId, notifId))) {
            "projected ids=${projected.single().evidenceSourceIds} sms=$smsId notif=$notifId"
        }

        try {
            composeRule.onNodeWithTag("tab_workbench").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("screen_workbench").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(timeoutMillis = 60_000) {
                composeRule.onAllNodesWithTag("workbench_booting").fetchSemanticsNodes().isEmpty()
            }
            // LazyColumn 只组合可见项：先滚到信息箱卡片，内部条目才会有语义节点。
            composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_overview"))
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("inbox_item_$itemKey").fetchSemanticsNodes().isNotEmpty()
            }
            // 搜索：不匹配关键词时条目消失并出现空结果提示；清除后条目恢复。
            composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_search"))
            composeRule.onNodeWithTag("inbox_search").performTextInput("绝不匹配的关键词")
            composeRule.waitUntil(timeoutMillis = 20_000) {
                composeRule.onAllNodesWithTag("inbox_item_$itemKey").fetchSemanticsNodes().isEmpty() &&
                    composeRule.onAllNodesWithText("没有符合当前搜索/筛选条件的信息。")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("inbox_search").performTextClearance()
            composeRule.waitUntil(timeoutMillis = 20_000) {
                composeRule.onAllNodesWithTag("inbox_item_$itemKey").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_item_$itemKey"))
            composeRule.onNodeWithTag("inbox_item_$itemKey").performClick()

            composeRule.waitUntil(timeoutMillis = 20_000) {
                composeRule.onAllNodesWithTag("inbox_reprocess_$itemKey").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(timeoutMillis = 20_000) {
                composeRule.onAllNodesWithTag("inbox_source_$smsId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("inbox_ignore_$itemKey").assertExists()
            composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_ignore_$itemKey"))
            composeRule.onNodeWithTag("inbox_ignore_$itemKey").performClick()
            composeRule.waitUntil(timeoutMillis = 20_000) {
                runBlocking { h.sources.get(smsId)?.inboxState == InboxSourceState.IGNORED }
            }
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithTag("inbox_reprocess_$itemKey").fetchSemanticsNodes().isEmpty()) {
                composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_item_$itemKey"))
                composeRule.onNodeWithTag("inbox_item_$itemKey").performClick()
            }
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("inbox_restore_$itemKey").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_restore_$itemKey"))
            composeRule.onNodeWithTag("inbox_restore_$itemKey").performClick()
            composeRule.waitUntil(timeoutMillis = 20_000) {
                runBlocking { h.sources.get(smsId)?.inboxState == InboxSourceState.ACTIVE }
            }
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithTag("inbox_reprocess_$itemKey").fetchSemanticsNodes().isEmpty()) {
                composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_item_$itemKey"))
                composeRule.onNodeWithTag("inbox_item_$itemKey").performClick()
            }
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("inbox_ignore_$itemKey").fetchSemanticsNodes().isNotEmpty()
            }

            // 用户显式允许 SMS 云端处理后，“重新处理”应恢复 ACTIVE 并新入队一条 BATCH_ANALYZE。
            runBlocking {
                h.dataSourceConfig.setEnabled("SMS", true)
                h.dataSourceConfig.setApiAllowed("SMS", true)
            }
            composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_reprocess_$itemKey"))
            composeRule.onNodeWithTag("inbox_reprocess_$itemKey").performClick()
            composeRule.waitUntil(timeoutMillis = 20_000) {
                runBlocking {
                    BackgroundJobRepository(h.database.backgroundJobDao())
                        .recentByJobType(JobType.BATCH_ANALYZE, 500)
                        .any { it.payloadJson == smsId && it.dedupeKey?.startsWith("extract:$smsId:reprocess:") == true }
                }
            }

            composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_delete_request_$smsId"))
            composeRule.onNodeWithTag("inbox_delete_request_$smsId").performClick()
            composeRule.waitUntil(timeoutMillis = 20_000) {
                composeRule.onAllNodesWithTag("inbox_delete_confirm_$smsId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("screen_workbench").performScrollToNode(hasTestTag("inbox_delete_confirm_$smsId"))
            composeRule.onNodeWithTag("inbox_delete_confirm_$smsId").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("inbox_source_$smsId").fetchSemanticsNodes().isEmpty()
            }
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("inbox_source_$notifId").fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            runBlocking {
                BackgroundJobRepository(h.database.backgroundJobDao())
                    .recentByJobType(JobType.BATCH_ANALYZE, 500)
                    .filter { it.payloadJson == smsId || it.payloadJson == notifId }
                    .forEach { job -> runCatching { BackgroundJobRepository(h.database.backgroundJobDao()).cancel(job.id) } }
                h.dataSourceConfig.setEnabled("SMS", smsEnabledBefore)
                h.dataSourceConfig.setApiAllowed("SMS", smsApiBefore)
                h.sources.softDelete(smsId)
                h.sources.softDelete(notifId)
            }
            app.container.notifyDataChanged()
        }
    }
}
