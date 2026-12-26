package com.zhuli.assistant.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface DiagnosticDao {
    @Insert
    suspend fun insert(entity: DiagnosticEventEntity): Long

    @Query("SELECT * FROM diagnostic_event ORDER BY id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<DiagnosticEventEntity>

    @Query("SELECT * FROM diagnostic_event WHERE category = :category AND code = :code ORDER BY id DESC LIMIT :limit")
    suspend fun recentByCode(category: String, code: String, limit: Int): List<DiagnosticEventEntity>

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

    @Query("SELECT * FROM conversation ORDER BY updatedAt DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ConversationEntity>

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

@Dao
interface OutboundAuditDao {
    @Insert
    suspend fun insert(entity: OutboundAuditEntity): Long

    @Query("SELECT * FROM outbound_audit ORDER BY recordedAt DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<OutboundAuditEntity>

    @Query("SELECT COUNT(*) FROM outbound_audit")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM outbound_audit WHERE allowed = 0")
    suspend fun blockedCount(): Int
}

@Dao
interface SourceDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: SourceRecordEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SourceRecordEntity)

    @Query("SELECT * FROM source_record WHERE id = :id")
    suspend fun get(id: String): SourceRecordEntity?

    @Query("SELECT * FROM source_record WHERE deletedAt IS NULL ORDER BY capturedAt DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<SourceRecordEntity>

    @Query("SELECT * FROM source_record WHERE deletedAt IS NULL AND sourceType = :sourceType ORDER BY capturedAt DESC, id DESC LIMIT :limit")
    suspend fun recentByType(sourceType: String, limit: Int): List<SourceRecordEntity>

    @Query("SELECT COUNT(*) FROM source_record WHERE deletedAt IS NULL")
    suspend fun countActive(): Int

    @Query("SELECT COUNT(*) FROM source_record WHERE deletedAt IS NULL AND sourceType = :sourceType")
    suspend fun countActiveByType(sourceType: String): Int

    @Query("SELECT * FROM source_record WHERE deletedAt IS NULL AND sourceType = :sourceType AND capturedAt < :beforeMillis ORDER BY capturedAt ASC")
    suspend fun expiredCandidates(sourceType: String, beforeMillis: Long): List<SourceRecordEntity>

    @Query("UPDATE source_record SET deletedAt = :deletedAt, contentText = '', title = NULL, metadataJson = NULL WHERE id = :id AND deletedAt IS NULL")
    suspend fun markDeleted(id: String, deletedAt: Long): Int

    @Query("UPDATE source_record SET inboxState = :state WHERE id IN (:ids) AND deletedAt IS NULL")
    suspend fun setInboxState(ids: List<String>, state: String): Int

    @Query("SELECT id FROM source_record WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC LIMIT :limit")
    suspend fun deletedSourceIds(limit: Int): List<String>

    @Query("DELETE FROM source_record WHERE deletedAt IS NOT NULL AND deletedAt < :beforeMillis")
    suspend fun purgeDeletedBefore(beforeMillis: Long): Int
}

@Dao
interface DataSourceConfigDao {
    @Query("SELECT * FROM data_source_config WHERE sourceType = :sourceType")
    suspend fun get(sourceType: String): DataSourceConfigEntity?

    @Query("SELECT * FROM data_source_config ORDER BY sourceType ASC")
    suspend fun all(): List<DataSourceConfigEntity>

    @Upsert
    suspend fun upsert(entity: DataSourceConfigEntity)
}

@Dao
interface NotificationSourceRuleDao {
    @Query("SELECT * FROM notification_source_rule ORDER BY packageName ASC")
    suspend fun all(): List<NotificationSourceRuleEntity>

    @Query("SELECT * FROM notification_source_rule WHERE packageName = :packageName")
    suspend fun get(packageName: String): NotificationSourceRuleEntity?

    @Upsert
    suspend fun upsert(entity: NotificationSourceRuleEntity)

    @Query("DELETE FROM notification_source_rule WHERE packageName = :packageName")
    suspend fun delete(packageName: String)
}
@Dao
interface ParcelDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: ParcelEntity)

    @Query("SELECT * FROM parcel WHERE canonicalKey = :key LIMIT 1")
    suspend fun get(key: String): ParcelEntity?

    @Query("SELECT * FROM parcel ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ParcelEntity>
}
