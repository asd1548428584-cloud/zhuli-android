package com.zhuli.assistant.core.data.db

import androidx.room.Entity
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
