package com.zhuli.assistant.learning

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.brief.BriefKind
import com.zhuli.assistant.core.data.repository.SourceSummary
import com.zhuli.assistant.core.data.repository.UsageSummary
import org.junit.Test
import java.util.regex.Pattern

/**
 * 简报 AI 链路纯函数测试：提示词内容、降级决策（无 Provider/Key/预算/空数据）、结果形态。
 * 不发起真实网络请求。
 */
class BriefAiServiceTest {

    private fun data(
        source: SourceSummary = SourceSummary(2, mapOf("NOTIFICATION" to 2), null),
        pending: Int = 1,
        due: Int = 0,
        facts: Int = 3,
        samples: List<String> = listOf("小明 · 邮箱: a@example.com"),
        usage: UsageSummary = UsageSummary(todayRequests = 4, todayCostMicros = 800_000, totalRequests = 20),
        weekCost: Long = 2_000_000,
        weekRequests: Int = 9,
        recentSources: Int = 2,
        recentTitles: List<String> = listOf("周会纪要"),
    ) = BriefData(
        source = source,
        pendingReminders = pending,
        dueReminders = due,
        memoryFactCount = facts,
        memoryFactSamples = samples,
        usage = usage,
        nowMillis = 1_700_000_000_000L,
        weekCostMicros = weekCost,
        weekRequests = weekRequests,
        recentSourceCount = recentSources,
        recentSourceTitles = recentTitles,
    )

    @Test
    fun systemMessageStatesRoleAndHardRules() {
        val system = BriefPromptBuilder.buildSystemMessage()
        assertThat(system).contains("中文个人助理")
        assertThat(system).contains("200–500 字")
        assertThat(system).contains("不得编造")
        assertThat(system).contains("不要泄露")
        assertThat(system).contains("不得执行")
    }

    @Test
    fun userMessageContainsLocalFactsAndCounts() {
        val user = BriefPromptBuilder.buildUserMessage(BriefKind.WEEKLY, data())
        assertThat(user).contains("本周简报统计")
        assertThat(user).contains("有效来源：2")
        assertThat(user).contains("NOTIFICATION 2")
        assertThat(user).contains("待处理提醒：1")
        assertThat(user).contains("ACTIVE 记忆事实：3")
        assertThat(user).contains("记忆样本：小明 · 邮箱: a@example.com")
        assertThat(user).contains("本周 API 请求：9 次")
        assertThat(user).contains("本周预估成本：2 元")
        assertThat(user).contains("最近来源标题：周会纪要")
        assertThat(user).contains("今日 API 请求：4 次")
        assertThat(user).contains("累计请求：20 次")
    }

    @Test
    fun dailyUserMessageUsesTodayHeader() {
        val user = BriefPromptBuilder.buildUserMessage(BriefKind.DAILY, data())
        assertThat(user).contains("今日简报统计")
        assertThat(user).doesNotContain("本周 API 请求")
    }

    @Test
    fun promptContainsNoKeyShapedMaterial() {
        val messages = BriefPromptBuilder.buildMessages(BriefKind.DAILY, data())
        val combined = messages.joinToString("\n") { it.content }
        // 输入统计里不含任何密钥；提示词也不得引入密钥形态。
        val keyShape = Pattern.compile("sk-[A-Za-z0-9]{16,}|api[_-]?key|bearer\\s+[A-Za-z0-9]{8,}")
        assertThat(keyShape.matcher(combined).find()).isFalse()
        assertThat(combined).doesNotContain("password")
    }

    @Test
    fun userStatsAreTruncatedBeyondLimit() {
        val huge = data(samples = List(500) { idx -> "样本$idx · 谓词: ${"x".repeat(50)}" })
        val user = BriefPromptBuilder.buildUserMessage(BriefKind.DAILY, huge)
        assertThat(user.length).isAtMost(BriefPromptBuilder.USER_STATS_MAX_CHARS + 64)
        assertThat(user).endsWith("…（统计已截断）")
    }

    @Test
    fun decidePreApiFallsBackWhenProviderMissing() {
        assertThat(
            BriefAiPolicy.decidePreApi(
                localDataEmpty = false,
                providerConfigured = false,
                apiKeyPresent = true,
                budgetCode = null,
            ),
        ).isEqualTo(BriefAiPolicy.CODE_PROVIDER_NOT_CONFIGURED)
    }

    @Test
    fun decidePreApiFallsBackWhenKeyMissing() {
        assertThat(
            BriefAiPolicy.decidePreApi(
                localDataEmpty = false,
                providerConfigured = true,
                apiKeyPresent = false,
                budgetCode = null,
            ),
        ).isEqualTo(BriefAiPolicy.CODE_API_KEY_MISSING)
    }

    @Test
    fun decidePreApiFallsBackOnBudgetCode() {
        assertThat(
            BriefAiPolicy.decidePreApi(
                localDataEmpty = false,
                providerConfigured = true,
                apiKeyPresent = true,
                budgetCode = BriefAiPolicy.CODE_DAILY_LIMIT_REACHED,
            ),
        ).isEqualTo(BriefAiPolicy.CODE_DAILY_LIMIT_REACHED)
    }

    @Test
    fun decidePreApiEmptyLocalDataSkipsApiEvenWhenConfigured() {
        assertThat(
            BriefAiPolicy.decidePreApi(
                localDataEmpty = true,
                providerConfigured = true,
                apiKeyPresent = true,
                budgetCode = null,
            ),
        ).isEqualTo(BriefAiPolicy.CODE_NO_LOCAL_DATA)
    }

    @Test
    fun decidePreApiAllowsWhenEverythingReady() {
        assertThat(
            BriefAiPolicy.decidePreApi(
                localDataEmpty = false,
                providerConfigured = true,
                apiKeyPresent = true,
                budgetCode = null,
            ),
        ).isNull()
    }

    @Test
    fun fallbackReasonMapsKnownCodes() {
        assertThat(BriefAiPolicy.fallbackReason(BriefAiPolicy.CODE_PROVIDER_NOT_CONFIGURED)).contains("未配置 API")
        assertThat(BriefAiPolicy.fallbackReason(BriefAiPolicy.CODE_API_KEY_MISSING)).contains("密钥")
        assertThat(BriefAiPolicy.fallbackReason(BriefAiPolicy.CODE_DAILY_LIMIT_REACHED)).contains("每日预算")
        assertThat(BriefAiPolicy.fallbackReason(BriefAiPolicy.CODE_MONTHLY_LIMIT_REACHED)).contains("每月预算")
        assertThat(BriefAiPolicy.fallbackReason(BriefAiPolicy.CODE_PER_TASK_LIMIT_REACHED)).contains("单任务")
        assertThat(BriefAiPolicy.fallbackReason(BriefAiPolicy.CODE_PRIVACY_BLOCKED)).contains("隐私")
    }

    @Test
    fun fallbackResultShapeIsLocalWithReason() {
        val code = BriefAiPolicy.CODE_API_KEY_MISSING
        val localText = "zhuli 今日简报 · 2026-12-24"
        val result = BriefGenerationResult(
            text = localText,
            source = BriefSource.LOCAL_FALLBACK,
            errorCode = code,
            label = "本地模板（原因：${BriefAiPolicy.fallbackReason(code)}）",
            createdAt = 1_700_000_000_000L,
            kind = BriefKind.DAILY,
        )
        assertThat(result.source).isEqualTo(BriefSource.LOCAL_FALLBACK)
        assertThat(result.errorCode).isEqualTo(code)
        assertThat(result.label).contains("本地模板")
        assertThat(result.kind).isEqualTo(BriefKind.DAILY)
        assertThat(result.text).isEqualTo(localText)
    }

    @Test
    fun aiResultShapeHasNoErrorCode() {
        val result = BriefGenerationResult(
            text = "AI 写的一段简报",
            source = BriefSource.AI,
            errorCode = null,
            label = BriefAiService.LABEL_AI,
            createdAt = 1_700_000_000_000L,
            kind = BriefKind.WEEKLY,
        )
        assertThat(result.source).isEqualTo(BriefSource.AI)
        assertThat(result.errorCode).isNull()
        assertThat(result.label).isEqualTo("AI 生成")
    }
}
