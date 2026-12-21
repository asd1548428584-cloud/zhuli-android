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
