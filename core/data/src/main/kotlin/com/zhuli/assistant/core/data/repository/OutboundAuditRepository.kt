package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.OutboundAuditDao
import com.zhuli.assistant.core.data.db.OutboundAuditEntity
import com.zhuli.assistant.core.privacy.egress.EgressAuditSummary

/** 出网审计（A2）。仅保存 EgressAuditSummary 的元数据字段；不含任何正文/密钥。 */
class OutboundAuditRepository(
    private val dao: OutboundAuditDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 直接持久化 EgressGateway 产出的无正文审计摘要。 */
    suspend fun recordSummary(summary: EgressAuditSummary): Long? = record(
        requestId = summary.requestId,
        providerId = summary.providerId,
        modelId = summary.modelId,
        purpose = summary.purpose.name,
        dataClass = summary.dataClass.name,
        schema = summary.schema.name,
        sourceIds = summary.sourceIds,
        scannedStringFields = summary.scannedStringFields,
        redactedStringFields = summary.redactedStringFields,
        scannedBytes = summary.scannedBytes,
        attachmentCount = summary.attachmentCount,
        allowed = summary.allowed,
        blockedReason = summary.blockedReason,
    )

    suspend fun record(
        requestId: String,
        providerId: String,
        modelId: String,
        purpose: String,
        dataClass: String,
        schema: String,
        sourceIds: Set<String>,
        scannedStringFields: Int,
        redactedStringFields: Int,
        scannedBytes: Long,
        attachmentCount: Int,
        allowed: Boolean,
        blockedReason: String?,
    ): Long? = try {
        dao.insert(
            OutboundAuditEntity(
                requestId = requestId,
                providerId = providerId,
                modelId = modelId,
                purpose = purpose,
                dataClass = dataClass,
                schema = schema,
                sourceIds = sourceIds.take(32).joinToString(",").takeIf { it.isNotEmpty() },
                scannedStringFields = scannedStringFields,
                redactedStringFields = redactedStringFields,
                scannedBytes = scannedBytes,
                attachmentCount = attachmentCount,
                allowed = allowed,
                blockedReason = blockedReason,
                recordedAt = clock(),
            ),
        )
    } catch (_: Exception) {
        null
    }

    suspend fun recent(limit: Int = 20): List<OutboundAuditEntity> = try {
        dao.recent(limit.coerceIn(1, 200))
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun count(): Int = try {
        dao.count()
    } catch (_: Exception) {
        0
    }

    suspend fun blockedCount(): Int = try {
        dao.blockedCount()
    } catch (_: Exception) {
        0
    }
}
