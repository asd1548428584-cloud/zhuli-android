package com.zhuli.assistant.memory

import kotlinx.coroutines.CancellationException

/**
 * P1-B / R-06：聊天记忆注入的 fail-closed 过滤。
 *
 * - 没有策略对象（null）时绝不注入任何记忆；
 * - 策略判断抛异常时按拒绝处理；
 * - 只有策略明确返回 true 的记忆才允许进入云端请求。
 */
object MemoryInjectionPolicy {
    suspend fun filterForCloud(
        rawMemories: List<MemoryRetrievalService.RetrievedMemory>,
        isAllowed: (suspend (String) -> Boolean)?,
    ): List<MemoryRetrievalService.RetrievedMemory> {
        if (isAllowed == null || rawMemories.isEmpty()) return emptyList()
        val allowed = ArrayList<MemoryRetrievalService.RetrievedMemory>(rawMemories.size)
        for (memory in rawMemories) {
            val ok = try {
                isAllowed(memory.memoryId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (ok) allowed += memory
        }
        return allowed
    }
}
