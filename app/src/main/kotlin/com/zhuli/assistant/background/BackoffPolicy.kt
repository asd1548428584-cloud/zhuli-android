package com.zhuli.assistant.background

/**
 * 重试退避（§10.3：网络断开/配额耗尽后按退避再试）。
 *
 * 纯 JVM 逻辑，指数退避 + 上限 + 抖动，溢出安全；不依赖 Android。
 * `random` 注入便于单元测试确定性断言；默认使用 Math.random。
 */
object BackoffPolicy {
    const val DEFAULT_BASE_MILLIS: Long = 30_000L
    const val DEFAULT_MAX_MILLIS: Long = 21_600_000L // 6 小时

    /**
     * 第 [attempt] 次尝试失败后的等待时长（毫秒）。
     *
     * - attempt <= 1 视为首次失败：[baseMillis, baseMillis] 的抖动区间；
     * - 之后每 fail 一次翻倍，上限 [maxMillis]；
     * - 抖动取 0.5x–1.0x，避免多 worker 同时重试惊群；
     * - 全程溢出保护：翻倍前判断，结果恒在 [1, maxMillis]。
     */
    fun nextDelayMillis(
        attempt: Int,
        baseMillis: Long = DEFAULT_BASE_MILLIS,
        maxMillis: Long = DEFAULT_MAX_MILLIS,
        random: () -> Double = { Math.random() },
    ): Long {
        val base = baseMillis.coerceAtLeast(1L)
        val cap = maxMillis.coerceAtLeast(base)
        val doublings = (attempt - 1).coerceAtLeast(0)

        var delay = base
        var remaining = doublings
        while (remaining > 0) {
            // 翻倍前判断：再翻一次必然超上限（或溢出）时直接封顶。
            if (delay > cap / 2) {
                delay = cap
                remaining = 0
            } else {
                delay *= 2
                remaining--
            }
        }
        delay = delay.coerceAtMost(cap)

        val jittered = delay * (0.5 + random() * 0.5)
        return jittered.toLong().coerceIn(1L, cap)
    }

    /** 相对 [now] 的最早可再试时间戳（供“计划处理时间”展示与 notBefore 复用）。 */
    fun nextNotBeforeMillis(
        now: Long,
        attempt: Int,
        baseMillis: Long = DEFAULT_BASE_MILLIS,
        maxMillis: Long = DEFAULT_MAX_MILLIS,
        random: () -> Double = { Math.random() },
    ): Long = now + nextDelayMillis(attempt, baseMillis, maxMillis, random)
}

/**
 * 分块让出策略（§10.3：一次 Worker 只处理有限片段，不跑 1–2 小时长 Worker）。
 *
 * 纯 JVM 逻辑：处理条数或运行时间任一达到上限即让出，
 * 剩余任务交给下一个周期/立即调度，进度已落库所以不会重跑已完成内容。
 */
object ChunkPolicy {
    const val DEFAULT_MAX_ITEMS: Int = 25
    const val DEFAULT_MAX_RUN_MILLIS: Long = 25_000L

    /**
     * @param processed 已处理条数
     * @param maxItems 单次最多处理条数；<= 0 表示不按条数限制
     * @param elapsedMillis 本次运行已耗时
     * @param maxRunMillis 单次运行时间预算；<= 0 表示不按时间限制
     */
    fun shouldYield(
        processed: Int,
        maxItems: Int = DEFAULT_MAX_ITEMS,
        elapsedMillis: Long = 0L,
        maxRunMillis: Long = DEFAULT_MAX_RUN_MILLIS,
    ): Boolean {
        val itemLimit = maxItems > 0 && processed >= maxItems
        val timeLimit = maxRunMillis > 0 && elapsedMillis >= maxRunMillis
        return itemLimit || timeLimit
    }
}
