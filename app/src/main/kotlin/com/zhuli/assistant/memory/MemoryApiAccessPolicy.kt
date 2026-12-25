package com.zhuli.assistant.memory

import com.zhuli.assistant.core.data.repository.DataSourceConfigRepository
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.SourceRepository
import com.zhuli.assistant.core.memory.MemoryBasis

/**
 * 判断一条长期记忆能否进入云端 API（聊天背景、Embedding 等）。
 *
 * B1 安全修订（fail-closed）：
 * - 若证据来源可追溯到已采集来源，则其来源类型必须允许云端 API 处理（任一条允许即放行，兼容旧行为）；
 * - 若**没有**可追溯的采集来源，则不再默认放行；只有该事实 provenance 为用户本人
 *   直接陈述/确认/纠正（USER_EXPLICIT / USER_CONFIRMED / USER_CORRECTION）时才允许出网；
 * - 其余（无证据且非用户直建、事实不存在）一律拒绝，避免“证据缺失”被当成“安全可出网”。
 */
class MemoryApiAccessPolicy(
    private val memoryRepository: MemoryRepository,
    private val sourceRepository: SourceRepository,
    private val dataSourceConfig: DataSourceConfigRepository,
) {
    suspend fun isMemoryAllowed(memoryId: String): Boolean {
        val evidence = memoryRepository.evidenceFor(memoryId)
        val capturedTypes = evidence.mapNotNull { ref ->
            sourceRepository.get(ref.sourceId)?.sourceType
        }.toSet()
        if (capturedTypes.isNotEmpty()) {
            // 有可追溯采集来源：CHAT（用户本人输入）或任一允许的采集来源即放行。
            return capturedTypes.any {
                it.equals("CHAT", ignoreCase = true) || dataSourceConfig.isApiAllowed(it)
            }
        }
        // 无可追溯采集来源：fail-closed。仅用户本人的事实可出网。
        val fact = memoryRepository.getFact(memoryId) ?: return false
        return fact.basis == MemoryBasis.USER_EXPLICIT ||
            fact.basis == MemoryBasis.USER_CONFIRMED ||
            fact.basis == MemoryBasis.USER_CORRECTION
    }
}
