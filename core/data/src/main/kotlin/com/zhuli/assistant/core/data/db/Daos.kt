package com.zhuli.assistant.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface DiagnosticDao {
    @Insert
    suspend fun insert(entity: DiagnosticEventEntity): Long

    @Query("SELECT * FROM diagnostic_event ORDER BY id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<DiagnosticEventEntity>

    @Query("SELECT * FROM diagnostic_event WHERE id = :id")
    suspend fun getById(id: Long): DiagnosticEventEntity?

    @Query("SELECT COUNT(*) FROM diagnostic_event")
    suspend fun count(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM diagnostic_event WHERE category = :category AND code = :code)")
    suspend fun exists(category: String, code: String): Boolean
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM setting_value WHERE settingId = :id")
    suspend fun get(id: String): SettingValueEntity?

    @Query("SELECT * FROM setting_value")
    suspend fun all(): List<SettingValueEntity>

    @Upsert
    suspend fun upsert(entity: SettingValueEntity)

    @Query("DELETE FROM setting_value WHERE settingId = :id")
    suspend fun delete(id: String)
}

@Dao
interface ProviderDao {
    @Query("SELECT * FROM provider_config WHERE id = :id")
    suspend fun get(id: String): ProviderConfigEntity?

    @Query("SELECT * FROM provider_config ORDER BY updatedAt DESC")
    suspend fun all(): List<ProviderConfigEntity>

    @Query("SELECT * FROM provider_config WHERE enabled = 1 ORDER BY updatedAt DESC LIMIT 1")
    suspend fun active(): ProviderConfigEntity?

    @Upsert
    suspend fun upsert(entity: ProviderConfigEntity)

    @Query("DELETE FROM provider_config WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface ApiUsageDao {
    @Insert
    suspend fun insert(entity: ApiUsageEntity): Long

    @Query("SELECT COALESCE(SUM(estimatedCostMicros), 0) FROM api_usage WHERE requestedAt >= :fromMillis AND requestedAt < :toMillis")
    suspend fun sumCostBetween(fromMillis: Long, toMillis: Long): Long

    @Query("SELECT COUNT(*) FROM api_usage WHERE requestedAt >= :fromMillis AND requestedAt < :toMillis")
    suspend fun countBetween(fromMillis: Long, toMillis: Long): Int

    @Query("SELECT COUNT(*) FROM api_usage")
    suspend fun countAll(): Int

    @Query("SELECT * FROM api_usage ORDER BY requestedAt DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ApiUsageEntity>
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversation ORDER BY updatedAt DESC, id DESC LIMIT 1")
    suspend fun latest(): ConversationEntity?

    @Query("SELECT * FROM conversation WHERE id = :id")
    suspend fun get(id: String): ConversationEntity?

    @Upsert
    suspend fun upsert(entity: ConversationEntity)

    @Query("SELECT * FROM message WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    suspend fun messages(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM message WHERE id = :id")
    suspend fun getMessage(id: String): MessageEntity?

    @Upsert
    suspend fun upsertMessage(entity: MessageEntity)

    @Query("UPDATE message SET status = :status, errorCode = :errorCode WHERE status = 'STREAMING'")
    suspend fun markStreamingAs(status: String, errorCode: String): Int
}
