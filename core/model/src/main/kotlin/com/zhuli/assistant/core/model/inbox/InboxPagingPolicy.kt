package com.zhuli.assistant.core.model.inbox

/**
 * P3：信息箱“显示更多”分页策略（纯函数）。
 *
 * 每次多展示一页（50 项），不会超过当前筛选后的总数；已到末尾时保持总数。
 */
object InboxPagingPolicy {
    const val PAGE_SIZE: Int = 50

    fun nextLimit(currentLimit: Int, total: Int): Int {
        val safeTotal = total.coerceAtLeast(0)
        val safeCurrent = currentLimit.coerceAtLeast(0)
        if (safeCurrent >= safeTotal) return safeTotal
        return (safeCurrent + PAGE_SIZE).coerceAtMost(safeTotal)
    }
}
