package com.zhuli.assistant.core.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * v7（A38）快递入采集管线实体。以 canonicalKey（承运商 + 规整运单号）为主键，
 * 跨渠道（短信/邮件/分享/通知）合并同一运单：eventCount 累加、latestStatus/updatedAt 更新、
 * lastSourceId 记录最近来源。所有字段非空；时间 epoch millis。
 */
@Entity(tableName = "parcel")
data class ParcelEntity(
    @PrimaryKey val canonicalKey: String,
    val trackingNumber: String,
    val carrier: String,
    val latestStatus: String,
    val eventCount: Int,
    val lastSourceId: String,
    val updatedAt: Long,
)