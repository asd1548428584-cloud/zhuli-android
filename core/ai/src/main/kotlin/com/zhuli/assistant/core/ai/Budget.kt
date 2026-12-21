package com.zhuli.assistant.core.ai

import java.time.Instant
import java.time.ZoneId

data class BudgetLimits(
    val dailyLimitMicros: Long,
    val monthlyLimitMicros: Long,
    val perTaskMaxCalls: Int,
)

enum class BudgetDecision {
    ALLOW,
    DAILY_LIMIT_REACHED,
    MONTHLY_LIMIT_REACHED,
    PER_TASK_LIMIT_REACHED,
}

/**
 * 预算判断纯函数。0 限额表示不限额；任何达到/超过限额都停止新的 API 请求。
 * 该检查在本地完成，模型不能修改限额或跳过。
 */
object BudgetPolicy {
    fun evaluate(
        spentTodayMicros: Long,
        spentThisMonthMicros: Long,
        callsInTask: Int,
        limits: BudgetLimits,
    ): BudgetDecision {
        if (limits.monthlyLimitMicros > 0 && spentThisMonthMicros >= limits.monthlyLimitMicros) {
            return BudgetDecision.MONTHLY_LIMIT_REACHED
        }
        if (limits.dailyLimitMicros > 0 && spentTodayMicros >= limits.dailyLimitMicros) {
            return BudgetDecision.DAILY_LIMIT_REACHED
        }
        if (limits.perTaskMaxCalls > 0 && callsInTask >= limits.perTaskMaxCalls) {
            return BudgetDecision.PER_TASK_LIMIT_REACHED
        }
        return BudgetDecision.ALLOW
    }
}

/** 本地自然日/自然月的 UTC 毫秒边界（按给定时区）。 */
object BudgetPeriods {
    fun startOfDayMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return date.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun startOfNextDayMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().plusDays(1)
        return date.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun startOfMonthMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().withDayOfMonth(1)
        return date.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun startOfNextMonthMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
            .withDayOfMonth(1).plusMonths(1)
        return date.atStartOfDay(zone).toInstant().toEpochMilli()
    }
}

object CostEstimator {
    /**
     * 按每百万 token 的微元单价估算费用（向上取整到 1 微元，避免预算被舍入漏掉）。
     * 单价为 0 时费用为 0，调用方应以 usageEstimated 标记估算性质。
     */
    fun estimate(
        inputTokens: Long,
        outputTokens: Long,
        inputPriceMicrosPerMillionTokens: Long,
        outputPriceMicrosPerMillionTokens: Long,
    ): Long {
        require(inputTokens >= 0 && outputTokens >= 0)
        require(inputPriceMicrosPerMillionTokens >= 0 && outputPriceMicrosPerMillionTokens >= 0)
        return ceilDivProduct(inputTokens, inputPriceMicrosPerMillionTokens) +
            ceilDivProduct(outputTokens, outputPriceMicrosPerMillionTokens)
    }

    private fun ceilDivProduct(tokens: Long, priceMicros: Long): Long {
        if (tokens == 0L || priceMicros == 0L) return 0L
        val product = tokens * priceMicros
        if (product < 0) throw ArithmeticException("COST_OVERFLOW")
        return (product + ONE_MILLION - 1) / ONE_MILLION
    }

    private const val ONE_MILLION = 1_000_000L
}

/** 无精确 tokenizer 时的保守估算：ASCII 空格分词 + 非 ASCII 每字符 1 token。 */
object TokenEstimator {
    fun estimate(text: String): Long {
        if (text.isEmpty()) return 0
        var asciiChars = 0
        var nonAscii = 0
        for (ch in text) {
            if (ch.code < 128) asciiChars++ else nonAscii++
        }
        return maxOf(1L, (asciiChars + 3L) / 4L + nonAscii.toLong())
    }

    fun estimateMessages(messages: List<ChatMessage>): Long =
        messages.sumOf { estimate(it.content) + 4L }
}
