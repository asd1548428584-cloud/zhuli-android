package com.zhuli.assistant.core.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * v5（A9/A10）后台任务与提醒持久化实体。
 * BackgroundJob 是任务事实源（§10.2）：WorkManager 只负责调度，DB 记录才是事实源；
 * 领取必须是原子操作（Repository 用条件 UPDATE 保证唯一执行器）。
 */

/** 后台任务（§10.2）。dedupeKey 幂等；lease 防并发；payload 仅安全索引参数，不含正文。 */
@Entity(
    tableName = "background_job",
    indices = [
        Index(value = ["status"]),
        Index(value = ["notBefore"]),
        Index(value = ["dedupeKey"], unique = true),
    ],
)
data class BackgroundJobEntity(
    @PrimaryKey val id: String,
    val jobType: String,
    val scopeId: String?,
    val sourceRange: String?,
    val status: String,
    val priority: Int,
    val createdAt: Long,
    val notBefore: Long,
    val lastAttemptAt: Long?,
    val attemptCount: Int,
    val maxAttempts: Int,
    val leaseOwner: String?,
    val leaseExpiresAt: Long?,
    val progressCurrent: Int,
    val progressTotal: Int,
    val nextCursor: String?,
    val lastErrorCode: String?,
    val lastErrorAt: Long?,
    val finishedAt: Long?,
    val estimatedTokens: Long?,
    val estimatedCostMicros: Long?,
    val budgetPeriod: String?,
    val dedupeKey: String?,
    val payloadJson: String?,
    val pausedReason: String?,
)

/** 提醒（§11.2）。最小字段集：标题/正文/触发时间/状态/来源/重复规则。 */
@Entity(tableName = "reminder")
data class ReminderEntity(
    @PrimaryKey val id: String,
    val title: String,
    val body: String?,
    val triggerAt: Long,
    val status: String,
    val sourceId: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val firedAt: Long?,
    val repeatRule: String?,
    val externalRef: String?,
)
