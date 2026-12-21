package com.zhuli.assistant.core.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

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
