package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.ParcelDao
import com.zhuli.assistant.core.data.db.ParcelEntity
import com.zhuli.assistant.core.model.parcel.ParcelAssembler
import com.zhuli.assistant.core.model.parcel.ParcelKeys

/**
 * 快递采集归并（A38 数据接线）。从来源文本解析运单号并 upsert 到 parcel 表；
 * 以 canonicalKey（承运商 + 规整运单号）去重合并：eventCount 累加、latestStatus/updatedAt 更新、
 * lastSourceId 记录最近来源。解析纯本地，不触发模型/网络调用。
 */
class ParcelRepository(
    private val dao: ParcelDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /** 从来源文本解析运单号并 upsert（同 canonicalKey 合并：eventCount 累加、latestStatus/updatedAt 更新、lastSourceId 记录）。返回处理到的运单数。 */
    suspend fun upsertFromText(sourceId: String, text: String): Int {
        val nums = ParcelAssembler.extractTrackingNumbers(text)
        var n = 0
        for (raw in nums) {
            val carrier = ParcelKeys.detectCarrier(raw)
            val normalized = ParcelKeys.normalize(raw)
            val key = carrier.name + ":" + normalized
            val existing = dao.get(key)
            val count = (existing?.eventCount ?: 0) + 1
            dao.upsert(
                ParcelEntity(
                    canonicalKey = key,
                    trackingNumber = normalized,
                    carrier = carrier.name,
                    latestStatus = existing?.latestStatus ?: "已采集",
                    eventCount = count,
                    lastSourceId = sourceId,
                    updatedAt = clock(),
                ),
            )
            n++
        }
        return n
    }

    suspend fun recent(limit: Int = 50): List<ParcelEntity> = dao.recent(limit.coerceIn(1, 200))
}