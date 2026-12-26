package com.zhuli.assistant.agent

import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.core.ai.BudgetLimits
import com.zhuli.assistant.core.ai.BudgetDecision
import com.zhuli.assistant.core.ai.BudgetPeriods
import com.zhuli.assistant.core.ai.BudgetPolicy
import com.zhuli.assistant.core.ai.ChatMessage
import com.zhuli.assistant.core.ai.ChatRequest
import com.zhuli.assistant.core.ai.ChatRole
import com.zhuli.assistant.core.ai.ChatUsage
import com.zhuli.assistant.core.ai.CostEstimator
import com.zhuli.assistant.core.ai.ProviderConfig
import com.zhuli.assistant.core.ai.ProviderException
import com.zhuli.assistant.core.ai.TokenEstimator
import com.zhuli.assistant.core.agent.AgentLimits
import com.zhuli.assistant.core.agent.PlanStep
import com.zhuli.assistant.core.data.repository.DiagnosticRepository
import com.zhuli.assistant.core.data.repository.ProviderRepository
import com.zhuli.assistant.core.data.repository.UsageRepository
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticTokens
import com.zhuli.assistant.core.model.policy.DataClass
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import com.zhuli.assistant.core.privacy.egress.EgressConsent
import com.zhuli.assistant.core.privacy.egress.EgressPurpose
import com.zhuli.assistant.core.privacy.egress.EgressRequestOptions
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

sealed interface PlanOutcome {
    data class Planned(val summary: String, val steps: List<PlanStep>, val rawPlanJson: String) : PlanOutcome

    data class Rejected(val code: String) : PlanOutcome
}

/**
 * A7 Planner：模型调用 + 计划解析。
 *
 * - 出网仅 PLAN 用途（D2、显式授权），经唯一 chatClient（内部 EgressGateway）；
 * - 无 Provider/密钥/预算不足 → 固定码拒绝，不发起调用；
 * - 解析严格 JSON；失败 → 固定码，不执行未校验计划；
 * - 用量按 PLAN 记录（费用本地估算）。
 */
class AgentPlanner(
    private val chatClient: com.zhuli.assistant.core.ai.ChatModelClient,
    private val providerRepository: ProviderRepository,
    private val usageRepository: UsageRepository,
    private val diagnostics: DiagnosticRepository,
    private val settings: com.zhuli.assistant.core.data.repository.SettingsRepository,
    private val toolCatalogText: () -> String,
    private val coreToolRegistry: com.zhuli.assistant.core.agent.ToolRegistry,
    private val limits: AgentLimits = AgentLimits(maxSteps = PlanJsonParser.MAX_STEPS),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun plan(goal: String, modelCallsInTask: Int = 0): PlanOutcome {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return PlanOutcome.Rejected("MISSING_GOAL")

        val config = providerRepository.active()
            ?: return PlanOutcome.Rejected("PROVIDER_NOT_CONFIGURED")
        val apiKey = when (val key = providerRepository.apiKey(config.id)) {
            is SecretStoreOutcome.Ok -> key.value
            is SecretStoreOutcome.Failed -> null
        }
        if (apiKey.isNullOrBlank()) return PlanOutcome.Rejected("API_KEY_MISSING")

        val budgetDecision = budgetCheck(modelCallsInTask)
        if (budgetDecision != BudgetDecision.ALLOW) {
            return PlanOutcome.Rejected(budgetDecision.name)
        }

        val request = ChatRequest(
            requestId = UUID.randomUUID().toString(),
            providerId = config.id,
            modelId = config.modelId,
            baseUrl = config.baseUrl,
            messages = listOf(
                ChatMessage(ChatRole.SYSTEM, AgentPromptBuilder.buildSystemMessage(toolCatalogText(), clock(), ZoneId.systemDefault())),
                ChatMessage(ChatRole.USER, cleanGoal),
            ),
            temperature = 0.2,
            maxOutputTokens = 1024,
            timeoutMillis = 60_000,
            purpose = "PLAN",
            egress = EgressRequestOptions(
                purpose = EgressPurpose.PLAN,
                consent = EgressConsent(allowedPurposes = setOf(EgressPurpose.PLAN)),
                dataClass = DataClass.D2_SENSITIVE_PERSONAL,
            ),
        )

        val startedAt = clock()
        var usage: ChatUsage? = null
        var errorCode: String? = null
        val content = try {
            val response = chatClient.complete(request, apiKey)
            usage = response.usage
            response.content
        } catch (e: ProviderException) {
            errorCode = "PLAN_MODEL_ERROR:${e.kind.name}"
            null
        } catch (_: Exception) {
            errorCode = "PLAN_MODEL_ERROR:INVALID_RESPONSE"
            null
        }

        val result: PlanOutcome = content?.let { raw ->
            when (val parsed = PlanJsonParser.parse(raw, coreToolRegistry, limits)) {
                is PlanParseResult.Parsed -> PlanOutcome.Planned(parsed.summary, parsed.steps, raw)
                is PlanParseResult.Rejected -> PlanOutcome.Rejected(parsed.code)
            }
        } ?: PlanOutcome.Rejected(errorCode ?: "PLAN_MODEL_ERROR:UNKNOWN")

        recordUsage(
            request = request,
            config = config,
            usage = usage,
            success = result is PlanOutcome.Planned,
            errorCode = (result as? PlanOutcome.Rejected)?.code,
            startedAt = startedAt,
        )
        diagnostics.record(
            severity = if (result is PlanOutcome.Planned) DiagnosticSeverity.INFO else DiagnosticSeverity.WARN,
            category = DiagnosticTokens.Category.AI,
            code = "PLAN_REQUEST",
            attributes = mapOf(
                "outcome" to (if (result is PlanOutcome.Planned) "PLANNED" else "REJECTED"),
                "error" to ((result as? PlanOutcome.Rejected)?.code ?: "NONE"),
                "provider" to config.id,
            ),
        )
        return result
    }

    private suspend fun budgetCheck(modelCallsInTask: Int): BudgetDecision {
        val now = clock()
        val zone = ZoneId.systemDefault()
        val dayStart = BudgetPeriods.startOfDayMillis(now, zone)
        val dayEnd = BudgetPeriods.startOfNextDayMillis(now, zone)
        val monthStart = BudgetPeriods.startOfMonthMillis(now, zone)
        val monthEnd = BudgetPeriods.startOfNextMonthMillis(now, zone)
        val daily = settings.read(AiCapabilityProvider.DAILY_LIMIT_ID)?.toLongOrNull() ?: 0L
        val monthly = settings.read(AiCapabilityProvider.MONTHLY_LIMIT_ID)?.toLongOrNull() ?: 0L
        val perTask = settings.read(AiCapabilityProvider.PER_TASK_MAX_CALLS_ID)?.toIntOrNull()
            ?: AiCapabilityProvider.DEFAULT_PER_TASK_MAX_CALLS
        val decision = BudgetPolicy.evaluate(
            spentTodayMicros = usageRepository.spentBetween(dayStart, dayEnd),
            spentThisMonthMicros = usageRepository.spentBetween(monthStart, monthEnd),
            callsInTask = modelCallsInTask,
            limits = BudgetLimits(daily, monthly, perTask),
        )
        return decision
    }

    private suspend fun recordUsage(
        request: ChatRequest,
        config: ProviderConfig,
        usage: ChatUsage?,
        success: Boolean,
        errorCode: String?,
        startedAt: Long,
    ) {
        val inputTokens = usage?.inputTokens ?: TokenEstimator.estimateMessages(request.messages)
        val outputTokens = usage?.outputTokens ?: TokenEstimator.estimate(request.messages.last().content)
        val totalTokens = usage?.totalTokens ?: (inputTokens + outputTokens)
        val cost = CostEstimator.estimate(
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            inputPriceMicrosPerMillionTokens = config.inputPriceMicrosPerMillionTokens,
            outputPriceMicrosPerMillionTokens = config.outputPriceMicrosPerMillionTokens,
        )
        usageRepository.record(
            requestId = request.requestId,
            providerId = request.providerId,
            modelId = request.modelId,
            purpose = "PLAN",
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            totalTokens = totalTokens,
            estimatedCostMicros = cost,
            usageEstimated = usage == null,
            success = success,
            retryCount = 0,
            latencyMs = (clock() - startedAt).coerceAtLeast(0),
            errorCode = errorCode,
            requestedAt = startedAt,
        )
    }
}

/** Planner system prompt：工具清单 + 输出 JSON 结构 + 硬约束（不得编造工具/改预算/权限）。 */
object AgentPromptBuilder {
    private val TIME_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm EEEE", Locale.SIMPLIFIED_CHINESE)

    fun formatNow(nowMillis: Long, zone: ZoneId): String =
        TIME_FORMAT.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone))

    fun buildSystemMessage(
        toolCatalog: String,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        append("你是 zhuli 的任务规划器。只输出一个 JSON 对象，不要输出任何解释文字或 markdown 之外的内容。\n\n")
        append("可用工具（只能从中选择，不得编造其他工具）：\n")
        append(toolCatalog)
        append("\n当前时间基准：")
        append(formatNow(nowMillis, zone))
        append("（时区 ").append(zone.id).append("，Unix 秒=").append(nowMillis / 1000).append("；毫秒=Unix 秒×1000）。\n")
        append("计算“今天/明天/本周/下午三点/几分钟后”等相对时间时，必须以上述当前时间为基准换算为绝对时间，")
        append("再换算为 epoch 毫秒（Unix 秒×1000）数字字符串；绝不能把时间算到过去或凭空假设年份/日期。\n\n")
        append(
            "\n输出格式（严格 JSON；args 中所有值必须是字符串）：\n" +
                "{\"summary\":\"一句话计划概要\",\"steps\":[{\"toolId\":\"工具id\",\"args\":{\"参数名\":\"值\"},\"reason\":\"选择理由\"}]}\n\n",
        )
        append("硬约束：\n")
        append("- 最多 $MAX_STEPS 步，每步只能调用一个已列出的工具；\n")
        append("- 不得修改预算、权限、安全设置或任何系统配置；\n")
        append("- 不得使用未列出的工具（如 payment、shell、send_message）；\n")
        append("- 时间参数一律用 epoch 毫秒的数字字符串；\n")
        append("- 只读工具（search_memory/list_reminders/list_calendar）可自由安排；写日历/提醒类工具会触发用户审批。\n")
    }

    const val MAX_STEPS: Int = PlanJsonParser.MAX_STEPS
}
