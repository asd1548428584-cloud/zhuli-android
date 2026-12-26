package com.zhuli.assistant.core.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import com.zhuli.assistant.core.model.inbox.InboxSourceState

/**
 * 结构化诊断。表内没有正文/标题/消息列；attributes 经过白名单策略后才落库。
 */
@Entity(
    tableName = "diagnostic_event",
    indices = [
        Index(value = ["occurredAt"]),
        Index(value = ["category", "code"]),
    ],
)
data class DiagnosticEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val occurredAt: Long,
    val severity: String,
    val category: String,
    val code: String,
    val attributes: String? = null,
)

/**
 * 开放设置体系的持久化值。definition（默认值/取值范围/影响说明）由 Capability Module 注册，
 * 本表只保存用户覆盖值。
 */
@Entity(tableName = "setting_value")
data class SettingValueEntity(
    @PrimaryKey val settingId: String,
    val value: String,
    val updatedAt: Long,
    val updatedBy: String,
)

/**
 * Provider 的非敏感配置。API Key 绝不在此表：它只由 Keystore 包装后以
 * SecretStore alias `provider.<id>.api_key` 保存。
 */
@Entity(tableName = "provider_config")
data class ProviderConfigEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val baseUrl: String,
    val modelId: String,
    val enabled: Boolean,
    val inputPriceMicrosPerMillionTokens: Long,
    val outputPriceMicrosPerMillionTokens: Long,
    val updatedAt: Long,
)

/** API 用量账单。费用单位为货币微单位；不包含任何请求/响应正文或密钥。 */
@Entity(
    tableName = "api_usage",
    indices = [
        Index(value = ["requestedAt"]),
        Index(value = ["providerId", "modelId"]),
    ],
)
data class ApiUsageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val requestId: String,
    val providerId: String,
    val modelId: String,
    val purpose: String,
    val requestedAt: Long,
    val inputTokens: Long,
    val outputTokens: Long,
    val totalTokens: Long,
    val estimatedCostMicros: Long,
    val usageEstimated: Boolean,
    val success: Boolean,
    val retryCount: Int,
    val latencyMs: Long,
    val errorCode: String?,
)

/** 聊天会话（A1 起）。后续可扩展到任务/记忆来源引用。 */
@Entity(tableName = "conversation", indices = [Index(value = ["updatedAt"])])
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val providerId: String?,
    val modelId: String?,
)

/**
 * 会话消息。[status] 取 COMPLETE / STREAMING / FAILED / CANCELLED / INTERRUPTED。
 * 正文只存用户主动聊天内容；它属于本机加密数据库（D2 及以上级别，出网另行审查）。
 */
@Entity(
    tableName = "message",
    indices = [
        Index(value = ["conversationId"]),
        Index(value = ["createdAt"]),
    ],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val createdAt: Long,
    val status: String,
    val requestId: String?,
    val providerId: String?,
    val modelId: String?,
    val errorCode: String?,
)

/**
 * 出网审计摘要（A2）。只含元数据/计数/固定原因码，绝不含 Prompt、正文、密钥或原始参数。
 */
@Entity(
    tableName = "outbound_audit",
    indices = [
        Index(value = ["recordedAt"]),
        Index(value = ["allowed"]),
    ],
)
data class OutboundAuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val requestId: String,
    val providerId: String,
    val modelId: String,
    val purpose: String,
    val dataClass: String,
    val schema: String,
    val sourceIds: String?,
    val scannedStringFields: Int,
    val redactedStringFields: Int,
    val scannedBytes: Long,
    val attachmentCount: Int,
    val allowed: Boolean,
    val blockedReason: String?,
    val recordedAt: Long,
)

/**
 * 采集来源的唯一事实源（A3）。原始正文只存在本机加密数据库；出网前必须经 EgressGateway。
 * status: ACTIVE / DELETED（删除时清空 contentText，保留无正文审计/墓碑）。
 */
@Entity(
    tableName = "source_record",
    indices = [
        Index(value = ["capturedAt"]),
        Index(value = ["sourceType"]),
        Index(value = ["contentHash"]),
        Index(value = ["deletedAt"]),
        Index(value = ["sourceKey"], unique = true),
    ],
)
data class SourceRecordEntity(
    @PrimaryKey val id: String,
    val sourceType: String,
    val sourceRef: String?,
    val sourceKey: String,
    val capturedAt: Long,
    val contentType: String,
    val contentText: String,
    val contentHash: String,
    val originPackage: String?,
    val title: String?,
    val privacyLevel: String,
    val retentionPolicy: String,
    val metadataJson: String?,
    val deletedAt: Long?,
    val createdAt: Long,
    /** P3：信息箱用户状态（ACTIVE / IGNORED）；忽略只影响信息箱展示，不删除来源与记忆证据。 */
    @ColumnInfo(defaultValue = "ACTIVE")
    val inboxState: String = InboxSourceState.ACTIVE,
)

@Entity(
    tableName = "source_segment",
    primaryKeys = ["sourceId", "segmentIndex"],
    indices = [Index(value = ["sourceId"])],
    foreignKeys = [
        ForeignKey(
            entity = SourceRecordEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SourceSegmentEntity(
    val sourceId: String,
    val segmentIndex: Int,
    val messageId: String?,
    val speaker: String?,
    val startOffset: Int?,
    val endOffset: Int?,
    val textHash: String,
    val createdAt: Long,
)

@Entity(tableName = "data_source_config")
data class DataSourceConfigEntity(
    @PrimaryKey val sourceType: String,
    val enabled: Boolean,
    val retentionDays: Int,
    val allowApiProcessing: Boolean,
    val updatedAt: Long,
)

@Entity(tableName = "notification_source_rule")
data class NotificationSourceRuleEntity(
    @PrimaryKey val packageName: String,
    val appLabel: String?,
    val enabled: Boolean,
    val updatedAt: Long,
)
