package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.DiagnosticDao
import com.zhuli.assistant.core.data.db.DiagnosticEventEntity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticEvent
import com.zhuli.assistant.core.model.diagnostics.DiagnosticSeverity
import com.zhuli.assistant.core.model.diagnostics.DiagnosticTokens
import com.zhuli.assistant.core.privacy.DiagnosticAttributePolicy

/**
 * 诊断写入/读取。只接受固定 token 形态的 category/code 与白名单过滤后的属性；
 * 无正文、无异常 message、无堆栈。
 */
class DiagnosticRepository(
    private val dao: DiagnosticDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun record(
        severity: DiagnosticSeverity,
        category: String,
        code: String,
        attributes: Map<String, String> = emptyMap(),
    ): Long? {
        if (!DiagnosticTokens.isToken(category) || !DiagnosticTokens.isToken(code)) return null
        val sanitized = DiagnosticAttributePolicy.sanitize(attributes)
        val encoded = if (sanitized.isEmpty()) {
            null
        } else {
            sanitized.entries.joinToString(";") { "${it.key}=${it.value}" }
        }
        return try {
            dao.insert(
                DiagnosticEventEntity(
                    occurredAt = clock(),
                    severity = severity.name,
                    category = category,
                    code = code,
                    attributes = encoded,
                ),
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun recent(limit: Int = 20): List<DiagnosticEvent> = try {
        dao.recent(limit.coerceIn(1, 200)).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * P6：按固定 category/code 读取最近事件（仍受 200 条上限约束），
     * 供主动提醒门控统计“当日送达数 / 最近送达时间 / 同触发时刻已送达”。
     */
    suspend fun recentByCode(
        category: String,
        code: String,
        limit: Int = 200,
    ): List<DiagnosticEvent> = try {
        dao.recentByCode(category, code, limit.coerceIn(1, 200)).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun count(): Int = try {
        dao.count()
    } catch (_: Exception) {
        0
    }

    private fun DiagnosticEventEntity.toDomain(): DiagnosticEvent {
        val parsedSeverity = runCatching { DiagnosticSeverity.valueOf(severity) }
            .getOrDefault(DiagnosticSeverity.INFO)
        return DiagnosticEvent(
            occurredAt = occurredAt,
            severity = parsedSeverity,
            category = category,
            code = code,
            attributes = parseAttributes(attributes),
        )
    }

    private fun parseAttributes(encoded: String?): Map<String, String> {
        if (encoded.isNullOrEmpty()) return emptyMap()
        return encoded.split(';').mapNotNull { part ->
            val index = part.indexOf('=')
            if (index <= 0) null else part.substring(0, index) to part.substring(index + 1)
        }.toMap()
    }
}
