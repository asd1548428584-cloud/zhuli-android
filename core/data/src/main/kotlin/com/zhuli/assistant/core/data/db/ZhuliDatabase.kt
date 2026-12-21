package com.zhuli.assistant.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * zhuli 新工程的本地数据库。
 *
 * v1：仅诊断表（A0 第一版）。
 * v2：新增开放设置值表；给后续设置注册契约提供持久化。
 */
@Database(
    entities = [DiagnosticEventEntity::class, SettingValueEntity::class],
    version = ZhuliDatabase.VERSION,
    exportSchema = true,
)
abstract class ZhuliDatabase : RoomDatabase() {
    abstract fun diagnosticsDao(): DiagnosticDao

    abstract fun settingsDao(): SettingsDao

    companion object {
        const val NAME: String = "zhuli.db"
        const val VERSION: Int = 2

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `setting_value` (" +
                        "`settingId` TEXT NOT NULL, " +
                        "`value` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "`updatedBy` TEXT NOT NULL, " +
                        "PRIMARY KEY(`settingId`))",
                )
            }
        }
    }
}
