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
 * v3（A1）：Provider 配置、API 用量、会话与消息表。
 */
@Database(
    entities = [
        DiagnosticEventEntity::class,
        SettingValueEntity::class,
        ProviderConfigEntity::class,
        ApiUsageEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
    ],
    version = ZhuliDatabase.VERSION,
    exportSchema = true,
)
abstract class ZhuliDatabase : RoomDatabase() {
    abstract fun diagnosticsDao(): DiagnosticDao

    abstract fun settingsDao(): SettingsDao

    abstract fun providerDao(): ProviderDao

    abstract fun apiUsageDao(): ApiUsageDao

    abstract fun conversationDao(): ConversationDao

    companion object {
        const val NAME: String = "zhuli.db"
        const val VERSION: Int = 3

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

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `provider_config` (" +
                        "`id` TEXT NOT NULL, `displayName` TEXT NOT NULL, `baseUrl` TEXT NOT NULL, " +
                        "`modelId` TEXT NOT NULL, `enabled` INTEGER NOT NULL, " +
                        "`inputPriceMicrosPerMillionTokens` INTEGER NOT NULL, " +
                        "`outputPriceMicrosPerMillionTokens` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `api_usage` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `requestId` TEXT NOT NULL, " +
                        "`providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `purpose` TEXT NOT NULL, " +
                        "`requestedAt` INTEGER NOT NULL, `inputTokens` INTEGER NOT NULL, " +
                        "`outputTokens` INTEGER NOT NULL, `totalTokens` INTEGER NOT NULL, " +
                        "`estimatedCostMicros` INTEGER NOT NULL, `usageEstimated` INTEGER NOT NULL, " +
                        "`success` INTEGER NOT NULL, `retryCount` INTEGER NOT NULL, `latencyMs` INTEGER NOT NULL, " +
                        "`errorCode` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_api_usage_requestedAt` ON `api_usage` (`requestedAt`)")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_api_usage_providerId_modelId` ON `api_usage` (`providerId`, `modelId`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `conversation` (" +
                        "`id` TEXT NOT NULL, `title` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, `providerId` TEXT, `modelId` TEXT, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversation_updatedAt` ON `conversation` (`updatedAt`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `message` (" +
                        "`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `role` TEXT NOT NULL, " +
                        "`content` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                        "`requestId` TEXT, `providerId` TEXT, `modelId` TEXT, `errorCode` TEXT, " +
                        "PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`conversationId`) REFERENCES `conversation`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_message_conversationId` ON `message` (`conversationId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_message_createdAt` ON `message` (`createdAt`)")
            }
        }
    }
}
