package com.zhuli.assistant.platform.capture

/**
 * Cursor 安全读取小工具：缺列/空值不崩（多个 Reader 共用）。
 */
fun android.database.Cursor.getLongSafe(index: Int): Long =
    if (index >= 0) getLong(index) else 0L

fun android.database.Cursor.getStringSafe(index: Int): String? =
    if (index >= 0 && !isNull(index)) getString(index) else null

fun android.database.Cursor.getIntSafe(index: Int): Int =
    if (index >= 0) getInt(index) else 0
