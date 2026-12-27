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
 * v4（A2/A3）：出网审计、来源/分段、数据源配置、通知来源规则。
 * v5（A4–A11）：记忆、Agent/审批/计划/执行、后台任务/提醒、技能/工作流/进化/经验、备份清单。
 */
@Database(
    entities = [
        DiagnosticEventEntity::class,
        SettingValueEntity::class,
        ProviderConfigEntity::class,
        ApiUsageEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        OutboundAuditEntity::class,
        SourceRecordEntity::class,
        SourceSegmentEntity::class,
        DataSourceConfigEntity::class,
        NotificationSourceRuleEntity::class,
        MemoryCandidateEntity::class,
        MemoryFactEntity::class,
        MemoryEvidenceEntity::class,
        MemoryRelationEntity::class,
        MemoryEntityEntity::class,
        MemoryRevisionEntity::class,
        MemoryEmbeddingEntity::class,
        AgentTaskEntity::class,
        AgentStepEntity::class,
        PlanEntity::class,
        ApprovalEntity::class,
        ToolExecutionEntity::class,
        BackgroundJobEntity::class,
        ReminderEntity::class,
        SkillEntity::class,
        SkillRevisionEntity::class,
        WorkflowEntity::class,
        WorkflowRevisionEntity::class,
        EvolutionProposalEntity::class,
        LearnedExperienceEntity::class,
        BackupManifestEntity::class,
        ParcelEntity::class,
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

    abstract fun outboundAuditDao(): OutboundAuditDao

    abstract fun sourceDao(): SourceDao

    abstract fun dataSourceConfigDao(): DataSourceConfigDao

    abstract fun notificationSourceRuleDao(): NotificationSourceRuleDao

    abstract fun memoryCandidateDao(): MemoryCandidateDao

    abstract fun memoryFactDao(): MemoryFactDao

    abstract fun memoryEvidenceDao(): MemoryEvidenceDao

    abstract fun memoryRelationDao(): MemoryRelationDao

    abstract fun memoryEntityDao(): MemoryEntityDao

    abstract fun memoryRevisionDao(): MemoryRevisionDao

    abstract fun memoryEmbeddingDao(): MemoryEmbeddingDao

    abstract fun agentTaskDao(): AgentTaskDao

    abstract fun agentStepDao(): AgentStepDao

    abstract fun planDao(): PlanDao

    abstract fun approvalDao(): ApprovalDao

    abstract fun toolExecutionDao(): ToolExecutionDao

    abstract fun backgroundJobDao(): BackgroundJobDao

    abstract fun reminderDao(): ReminderDao

    abstract fun skillDao(): SkillDao

    abstract fun skillRevisionDao(): SkillRevisionDao

    abstract fun workflowDao(): WorkflowDao

    abstract fun workflowRevisionDao(): WorkflowRevisionDao

    abstract fun evolutionProposalDao(): EvolutionProposalDao

    abstract fun learnedExperienceDao(): LearnedExperienceDao

    abstract fun backupManifestDao(): BackupManifestDao

    abstract fun parcelDao(): ParcelDao

    companion object {
        const val NAME: String = "zhuli.db"
        const val VERSION: Int = 9

        /** v8 → v9（P4-C2）：记忆事实增加规则版本与可信理由（可空，旧数据保持 NULL 不猜值）。 */
        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `memory_fact` ADD COLUMN `ruleVersion` TEXT")
                db.execSQL("ALTER TABLE `memory_fact` ADD COLUMN `ruleReason` TEXT")
                // P4-1：历史事实无法追溯当时规则，统一回填为“迁移前遗留”标记，避免与 mem-rule-v1 混淆。
                db.execSQL("UPDATE `memory_fact` SET `ruleVersion` = 'pre-v1' WHERE `ruleVersion` IS NULL")
            }
        }

        /** v7 → v8（P3）：来源增加信息箱用户状态（忽略只影响展示，不删正文/证据）。 */
        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `source_record` ADD COLUMN `inboxState` TEXT NOT NULL DEFAULT 'ACTIVE'",
                )
            }
        }

        /** v5 → v6（B2）：审批参数持久化（加密库内）+ 步骤逻辑键（避免跨任务主键冲突）。 */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `approval` ADD COLUMN `argsJson` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `agent_step` ADD COLUMN `stepId` TEXT NOT NULL DEFAULT ''")
                // 旧数据 id 即逻辑步骤键，回填 stepId 后新写入改用复合主键。
                db.execSQL("UPDATE `agent_step` SET `stepId` = `id` WHERE `stepId` = ''")
            }
        }

        /** v6 → v7（A38）：快递入采集管线，新增 parcel 表（canonicalKey 跨渠道去重合并）。 */
        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `parcel` (" +
                        "`canonicalKey` TEXT NOT NULL PRIMARY KEY, `trackingNumber` TEXT NOT NULL, " +
                        "`carrier` TEXT NOT NULL, `latestStatus` TEXT NOT NULL, `eventCount` INTEGER NOT NULL, " +
                        "`lastSourceId` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL)",
                )
            }
        }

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

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `outbound_audit` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `requestId` TEXT NOT NULL, " +
                        "`providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `purpose` TEXT NOT NULL, " +
                        "`dataClass` TEXT NOT NULL, `schema` TEXT NOT NULL, `sourceIds` TEXT, " +
                        "`scannedStringFields` INTEGER NOT NULL, `redactedStringFields` INTEGER NOT NULL, " +
                        "`scannedBytes` INTEGER NOT NULL, `attachmentCount` INTEGER NOT NULL, " +
                        "`allowed` INTEGER NOT NULL, `blockedReason` TEXT, `recordedAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_outbound_audit_recordedAt` ON `outbound_audit` (`recordedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_outbound_audit_allowed` ON `outbound_audit` (`allowed`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `source_record` (" +
                        "`id` TEXT NOT NULL, `sourceType` TEXT NOT NULL, `sourceRef` TEXT, `sourceKey` TEXT NOT NULL, " +
                        "`capturedAt` INTEGER NOT NULL, `contentType` TEXT NOT NULL, `contentText` TEXT NOT NULL, " +
                        "`contentHash` TEXT NOT NULL, `originPackage` TEXT, `title` TEXT, `privacyLevel` TEXT NOT NULL, " +
                        "`retentionPolicy` TEXT NOT NULL, `metadataJson` TEXT, `deletedAt` INTEGER, `createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_source_record_capturedAt` ON `source_record` (`capturedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_source_record_sourceType` ON `source_record` (`sourceType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_source_record_contentHash` ON `source_record` (`contentHash`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_source_record_deletedAt` ON `source_record` (`deletedAt`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_source_record_sourceKey` ON `source_record` (`sourceKey`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `source_segment` (" +
                        "`sourceId` TEXT NOT NULL, `segmentIndex` INTEGER NOT NULL, `messageId` TEXT, `speaker` TEXT, " +
                        "`startOffset` INTEGER, `endOffset` INTEGER, `textHash` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `segmentIndex`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `source_record`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_source_segment_sourceId` ON `source_segment` (`sourceId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `data_source_config` (" +
                        "`sourceType` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `retentionDays` INTEGER NOT NULL, " +
                        "`allowApiProcessing` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`sourceType`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notification_source_rule` (" +
                "`packageName` TEXT NOT NULL, `appLabel` TEXT, `enabled` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`packageName`))",
            )
        }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createMemoryTables(db)
                createAgentTables(db)
                createBackgroundTables(db)
                createSkillTables(db)
            }

            private fun createMemoryTables(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_candidate` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `candidateType` TEXT NOT NULL, `action` TEXT NOT NULL, " +
                        "`memoryType` TEXT NOT NULL, `subjectEntityId` TEXT, `subjectName` TEXT, " +
                        "`predicate` TEXT NOT NULL, `value` TEXT NOT NULL, `qualifier` TEXT, " +
                        "`scope` TEXT NOT NULL, `scopeRef` TEXT, `confidence` REAL NOT NULL, " +
                        "`evidenceRefsJson` TEXT, `proposedBy` TEXT, `rawSourceId` TEXT, " +
                        "`status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, `decidedAt` INTEGER, `rejectReason` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_candidate_status` ON `memory_candidate` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_candidate_createdAt` ON `memory_candidate` (`createdAt`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_fact` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `memoryType` TEXT NOT NULL, `subjectEntityId` TEXT, " +
                        "`subjectName` TEXT, `predicate` TEXT NOT NULL, `qualifier` TEXT, `value` TEXT NOT NULL, " +
                        "`scope` TEXT NOT NULL, `scopeRef` TEXT, `status` TEXT NOT NULL, `confidence` REAL NOT NULL, " +
                        "`basis` TEXT NOT NULL, `validFrom` INTEGER, `validUntil` INTEGER, " +
                        "`observedAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `revision` INTEGER NOT NULL, " +
                        "`sourceId` TEXT, `tombstoneAt` INTEGER, `tombstoneReason` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_fact_status` ON `memory_fact` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_fact_memoryType` ON `memory_fact` (`memoryType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_fact_subjectEntityId` ON `memory_fact` (`subjectEntityId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_fact_scope_scopeRef` ON `memory_fact` (`scope`, `scopeRef`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_evidence` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `memoryId` TEXT NOT NULL, " +
                        "`sourceId` TEXT NOT NULL, `sourceSegmentId` TEXT, `role` TEXT NOT NULL, " +
                        "`excerpt` TEXT, `independentKey` TEXT, `firstSeenAt` INTEGER NOT NULL, " +
                        "`lastSeenAt` INTEGER NOT NULL, `seenCount` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_evidence_memoryId` ON `memory_evidence` (`memoryId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_evidence_sourceId` ON `memory_evidence` (`sourceId`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_relation` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fromEntityId` TEXT NOT NULL, " +
                        "`toEntityId` TEXT NOT NULL, `relationType` TEXT NOT NULL, `evidenceRefsJson` TEXT, " +
                        "`confidence` REAL NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_relation_fromEntityId` ON `memory_relation` (`fromEntityId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_relation_toEntityId` ON `memory_relation` (`toEntityId`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_entity` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `entityType` TEXT NOT NULL, " +
                        "`canonicalName` TEXT NOT NULL, `aliasesJson` TEXT, `scope` TEXT, " +
                        "`sensitivity` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_revision` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `memoryId` TEXT NOT NULL, " +
                        "`revisionNo` INTEGER NOT NULL, `changeKind` TEXT NOT NULL, `beforeSummary` TEXT, " +
                        "`afterSummary` TEXT, `reason` TEXT, `actor` TEXT, `sourceId` TEXT, " +
                        "`createdAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_revision_memoryId` ON `memory_revision` (`memoryId`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_embedding` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `memoryId` TEXT NOT NULL, " +
                        "`space` TEXT NOT NULL, `vector` BLOB NOT NULL, `dimension` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_embedding_space` ON `memory_embedding` (`space`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_embedding_memoryId` ON `memory_embedding` (`memoryId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_memory_embedding_memoryId_space` ON `memory_embedding` (`memoryId`, `space`)")
            }

            private fun createAgentTables(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_task` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `goal` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                        "`providerId` TEXT, `modelId` TEXT, `planVersion` INTEGER, " +
                        "`modelCallCount` INTEGER NOT NULL, `toolCallCount` INTEGER NOT NULL, " +
                        "`maxModelCalls` INTEGER, `maxToolCalls` INTEGER, `lastErrorCode` TEXT, " +
                        "`parentTaskId` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "`finishedAt` INTEGER)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_task_status` ON `agent_task` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_task_updatedAt` ON `agent_task` (`updatedAt`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_step` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `taskId` TEXT NOT NULL, `stepIndex` INTEGER NOT NULL, " +
                        "`toolId` TEXT, `status` TEXT NOT NULL, `title` TEXT, `inputSummary` TEXT, " +
                        "`outputSummary` TEXT, `errorCode` TEXT, `startedAt` INTEGER, `finishedAt` INTEGER, " +
                        "`createdAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_step_taskId` ON `agent_step` (`taskId`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `plan` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `taskId` TEXT NOT NULL, `version` INTEGER NOT NULL, " +
                        "`status` TEXT NOT NULL, `planJson` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_plan_taskId` ON `plan` (`taskId`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `approval` (" +
                        "`approvalId` TEXT NOT NULL PRIMARY KEY, `taskId` TEXT NOT NULL, `stepId` TEXT NOT NULL, " +
                        "`toolCallId` TEXT NOT NULL, `toolId` TEXT NOT NULL, `toolVersion` TEXT NOT NULL, " +
                        "`canonicalArgsSha256` TEXT NOT NULL, `riskLevel` TEXT NOT NULL, " +
                        "`policyVersion` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, " +
                        "`status` TEXT NOT NULL, `decidedBy` TEXT, `decidedAt` INTEGER, `consumedAt` INTEGER)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_approval_taskId` ON `approval` (`taskId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_approval_status` ON `approval` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_approval_expiresAt` ON `approval` (`expiresAt`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tool_execution` (" +
                        "`executionId` TEXT NOT NULL PRIMARY KEY, `taskId` TEXT NOT NULL, `stepId` TEXT NOT NULL, " +
                        "`toolCallId` TEXT NOT NULL, `toolId` TEXT NOT NULL, `toolVersion` TEXT NOT NULL, " +
                        "`idempotencyKey` TEXT NOT NULL, `argsSha256` TEXT, `status` TEXT NOT NULL, " +
                        "`sideEffectState` TEXT NOT NULL, `externalReference` TEXT, `resultSummary` TEXT, " +
                        "`resultCode` TEXT, `attemptCount` INTEGER NOT NULL, `maxRetries` INTEGER, " +
                        "`errorCode` TEXT, `startedAt` INTEGER, `finishedAt` INTEGER, `leaseOwner` TEXT, " +
                        "`leaseExpiresAt` INTEGER, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tool_execution_taskId` ON `tool_execution` (`taskId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tool_execution_idempotencyKey` ON `tool_execution` (`idempotencyKey`)")
            }

            private fun createBackgroundTables(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `background_job` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `jobType` TEXT NOT NULL, `scopeId` TEXT, " +
                        "`sourceRange` TEXT, `status` TEXT NOT NULL, `priority` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `notBefore` INTEGER NOT NULL, `lastAttemptAt` INTEGER, " +
                        "`attemptCount` INTEGER NOT NULL, `maxAttempts` INTEGER NOT NULL, `leaseOwner` TEXT, " +
                        "`leaseExpiresAt` INTEGER, `progressCurrent` INTEGER NOT NULL, " +
                        "`progressTotal` INTEGER NOT NULL, `nextCursor` TEXT, `lastErrorCode` TEXT, " +
                        "`lastErrorAt` INTEGER, `finishedAt` INTEGER, `estimatedTokens` INTEGER, " +
                        "`estimatedCostMicros` INTEGER, `budgetPeriod` TEXT, `dedupeKey` TEXT, " +
                        "`payloadJson` TEXT, `pausedReason` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_background_job_status` ON `background_job` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_background_job_notBefore` ON `background_job` (`notBefore`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_background_job_dedupeKey` ON `background_job` (`dedupeKey`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `reminder` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `title` TEXT NOT NULL, `body` TEXT, " +
                        "`triggerAt` INTEGER NOT NULL, `status` TEXT NOT NULL, `sourceId` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `firedAt` INTEGER, " +
                        "`repeatRule` TEXT, `externalRef` TEXT)",
                )
            }

            private fun createSkillTables(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `skill` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL, `description` TEXT NOT NULL, " +
                        "`currentVersion` TEXT NOT NULL, `scope` TEXT NOT NULL, `state` TEXT NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, `riskLevel` TEXT NOT NULL, `source` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `skill_revision` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `skillId` TEXT NOT NULL, " +
                        "`version` TEXT NOT NULL, `dslJson` TEXT NOT NULL, `state` TEXT NOT NULL, " +
                        "`createdBy` TEXT, `approvedBy` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "`approvedAt` INTEGER, `testReportJson` TEXT, `changeReason` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_skill_revision_skillId` ON `skill_revision` (`skillId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_skill_revision_skillId_version` ON `skill_revision` (`skillId`, `version`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `workflow` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL, `description` TEXT NOT NULL, " +
                        "`currentVersion` TEXT NOT NULL, `scope` TEXT NOT NULL, `state` TEXT NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, `riskLevel` TEXT NOT NULL, `source` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `workflow_revision` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `workflowId` TEXT NOT NULL, " +
                        "`version` TEXT NOT NULL, `dslJson` TEXT NOT NULL, `state` TEXT NOT NULL, " +
                        "`createdBy` TEXT, `approvedBy` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "`approvedAt` INTEGER, `testReportJson` TEXT, `changeReason` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_workflow_revision_workflowId` ON `workflow_revision` (`workflowId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_workflow_revision_workflowId_version` ON `workflow_revision` (`workflowId`, `version`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `evolution_proposal` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `title` TEXT NOT NULL, `goal` TEXT, `problem` TEXT, " +
                        "`scope` TEXT, `affectedModulesJson` TEXT, `testRequirements` TEXT, `risks` TEXT, " +
                        "`status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "`approvedAt` INTEGER, `decidedBy` TEXT, `resultSummary` TEXT)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `learned_experience` (" +
                        "`id` TEXT NOT NULL PRIMARY KEY, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`content` TEXT NOT NULL, `aliasesJson` TEXT, `scope` TEXT NOT NULL, " +
                        "`confidence` REAL NOT NULL, `status` TEXT NOT NULL, `sourceEvidenceJson` TEXT, " +
                        "`useCount` INTEGER NOT NULL, `successCount` INTEGER NOT NULL, " +
                        "`failureCount` INTEGER NOT NULL, `lastUsedAt` INTEGER, `pinned` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `version` INTEGER NOT NULL, " +
                        "`previousVersionId` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_learned_experience_kind` ON `learned_experience` (`kind`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_learned_experience_status` ON `learned_experience` (`status`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `backup_manifest` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fileName` TEXT, " +
                        "`kind` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, " +
                        "`sizeBytes` INTEGER NOT NULL, `sha256` TEXT NOT NULL, `formatVersion` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, `notes` TEXT)",
                )
            }
        }
    }
}
