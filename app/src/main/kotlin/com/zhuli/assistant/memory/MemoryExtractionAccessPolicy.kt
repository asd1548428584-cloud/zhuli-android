package com.zhuli.assistant.memory

import com.zhuli.assistant.core.data.db.SourceRecordEntity
import com.zhuli.assistant.core.data.repository.DataSourceConfigRepository

/**
 * B1：记忆抽取的“来源云端处理授权”唯一判定点。
 *
 * 所有进入模型请求的抽取入口（extractFromSource / extractLatest / 后台 handler / 未来自动触发）
 * 都必须经过本策略，避免某条路径绕过来源授权（fail-closed）：
 * - 来源不存在或已软删除 → 拒绝；
 * - 来源类型未开启“允许云端处理” → 拒绝。
 *
 * 授权必须在真正发出模型请求前、以当前时刻为准重新判定，不能只在采集时或 UI 层检查一次。
 */
class MemoryExtractionAccessPolicy(
    private val dataSourceConfig: DataSourceConfigRepository,
) {
    suspend fun canProcess(source: SourceRecordEntity?): Boolean {
        if (source == null || source.deletedAt != null) return false
        // 用户在应用内直接输入的对话内容已随聊天发往云端模型，其自动记忆抽取与聊天同等授权。
        if (source.sourceType.equals("CHAT", ignoreCase = true)) return true
        // 来源采集开关关闭后，即使历史任务已入队，也不得继续把该来源数据送出云端。
        return dataSourceConfig.isEnabled(source.sourceType) &&
            dataSourceConfig.isApiAllowed(source.sourceType)
    }
}
