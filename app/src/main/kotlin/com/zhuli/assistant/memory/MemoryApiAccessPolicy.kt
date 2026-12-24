package com.zhuli.assistant.memory

import com.zhuli.assistant.core.data.repository.DataSourceConfigRepository
import com.zhuli.assistant.core.data.repository.MemoryRepository
import com.zhuli.assistant.core.data.repository.SourceRepository

/**
 * 判断一条长期记忆能否进入云端 API（聊天背景、Embedding 等）。
 *
 * 规则：
 * - 若证据来源可追溯到已采集来源，则其来源类型必须允许云端 API 处理；
 * - 用户直接创建/纠正、没有对应采集来源的记忆（证据 sourceId 不是 source_record）视为用户本人数据，
 *   可随聊天用途授权使用；
 * - 多条证据中只要有一条来源允许即放行（保守程度与旧版记忆库兼容）。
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
        if (capturedTypes.isEmpty()) return true
        return capturedTypes.any { dataSourceConfig.isApiAllowed(it) }
    }
}
