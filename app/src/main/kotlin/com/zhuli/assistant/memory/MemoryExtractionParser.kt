package com.zhuli.assistant.memory

import com.zhuli.assistant.core.memory.MemoryAction
import com.zhuli.assistant.core.memory.MemoryCandidate
import com.zhuli.assistant.core.memory.MemoryEvidenceRef
import com.zhuli.assistant.core.memory.MemoryEvidenceRole
import com.zhuli.assistant.core.memory.MemoryExtractionSchema
import com.zhuli.assistant.core.memory.MemoryScope
import com.zhuli.assistant.core.memory.MemoryType
import com.zhuli.assistant.core.memory.SourceTrust
import java.util.UUID

/**
 * 模型抽取输出的解析与候选映射（纯函数）。
 *
 * 容错规则：
 * - 去除 markdown code fence（```json … ```）；
 * - 任何结构/字段/取值非法 → [CODE_INVALID_MODEL_OUTPUT]，绝不把自然语言猜成候选；
 * - 未知 action、未知 memoryType/scope/role 一律拒绝；
 * - 证据只保留指向被抽取来源（[sourceId]）的引用；其它来源的引用不可回溯，直接丢弃。
 */
object MemoryExtractionParser {

    const val CODE_INVALID_MODEL_OUTPUT: String = "INVALID_MODEL_OUTPUT"

    /** 模型输出的原始证据引用（字段名与 JSON Schema 对齐）。 */
    data class RawEvidenceRef(
        val sourceId: String?,
        val sourceSegmentId: String?,
        val role: String?,
        val excerpt: String?,
    )

    /** 模型输出的原始候选。 */
    data class RawCandidate(
        val action: String,
        val memoryType: String,
        val subjectEntityId: String?,
        val subjectName: String?,
        val predicate: String,
        val value: String,
        val qualifier: String?,
        val scope: String,
        val scopeRef: String?,
        val confidence: Double,
        val evidenceRefs: List<RawEvidenceRef>,
        val proposedBy: String?,
    )

    sealed class ParseResult {
        data class Ok(val candidates: List<RawCandidate>) : ParseResult()

        data class Failed(val code: String = CODE_INVALID_MODEL_OUTPUT) : ParseResult()
    }

    fun parse(content: String): ParseResult {
        val json = stripCodeFence(content) ?: return ParseResult.Failed()
        val root = MemoryJson.parse(json) as? Map<String, Any?> ?: return ParseResult.Failed()
        val rawCandidates = root["candidates"] as? List<Any?> ?: return ParseResult.Failed()
        if (rawCandidates.isEmpty()) return ParseResult.Failed()
        val out = ArrayList<RawCandidate>(rawCandidates.size)
        for (item in rawCandidates) {
            val obj = item as? Map<String, Any?> ?: return ParseResult.Failed()
            out += rawFrom(obj) ?: return ParseResult.Failed()
        }
        return ParseResult.Ok(out)
    }

    /** 去掉 ```json / ``` 包裹；无合法 JSON 时返回 null。 */
    fun stripCodeFence(content: String): String? {
        val trimmed = content.trim()
        if (trimmed.startsWith("```")) {
            val firstNewline = trimmed.indexOf('\n')
            val body = if (firstNewline >= 0) trimmed.substring(firstNewline + 1) else trimmed
            val end = body.lastIndexOf("```")
            val inner = if (end >= 0) body.substring(0, end) else body
            return inner.trim().takeIf { it.isNotEmpty() }
        }
        return trimmed.takeIf { it.isNotEmpty() }
    }

    /** 解析候选表里的 evidenceRefsJson（core:data 编码格式）；失败返回空。 */
    fun parseEvidenceRefs(json: String?): List<MemoryEvidenceRef> {
        if (json.isNullOrBlank()) return emptyList()
        val parsed = MemoryJson.parse(json) as? List<Any?> ?: return emptyList()
        return parsed.mapNotNull { item ->
            val obj = item as? Map<String, Any?> ?: return@mapNotNull null
            val sourceId = obj["sourceId"] as? String ?: return@mapNotNull null
            if (sourceId.isBlank()) return@mapNotNull null
            MemoryEvidenceRef(
                sourceId = sourceId,
                sourceSegmentId = (obj["sourceSegmentId"] as? String)?.takeIf { it.isNotBlank() },
                role = (obj["role"] as? String)
                    ?.let { runCatching { MemoryEvidenceRole.valueOf(it) }.getOrNull() }
                    ?: MemoryEvidenceRole.RULE_EXTRACTION,
                excerpt = (obj["excerpt"] as? String)?.takeIf { it.isNotBlank() },
            )
        }
    }

    private fun rawFrom(obj: Map<String, Any?>): RawCandidate? {
        val action = obj["action"] as? String ?: return null
        if (!MemoryExtractionSchema.isValidAction(action)) return null
        val memoryType = obj["memoryType"] as? String ?: return null
        if (!MemoryExtractionSchema.isValidMemoryType(memoryType)) return null
        val predicate = obj["predicate"] as? String ?: return null
        if (predicate.isBlank()) return null
        val value = obj["value"] as? String ?: return null
        if (value.isBlank()) return null
        val scope = (obj["scope"] as? String) ?: "GLOBAL"
        if (!MemoryExtractionSchema.isValidScope(scope)) return null
        val confidence = (obj["confidence"] as? Number)?.toDouble() ?: return null
        if (confidence < 0.0 || confidence > 1.0) return null
        val rawRefs = obj["evidenceRefs"] as? List<Any?> ?: emptyList()
        val evidence = ArrayList<RawEvidenceRef>(rawRefs.size)
        for (item in rawRefs) {
            val ref = item as? Map<String, Any?> ?: return null
            val role = ref["role"] as? String
            if (role != null && !MemoryExtractionSchema.isValidEvidenceRole(role)) return null
            val sourceId = ref["sourceId"] as? String ?: return null
            if (sourceId.isBlank()) return null
            evidence += RawEvidenceRef(
                sourceId = sourceId,
                sourceSegmentId = (ref["sourceSegmentId"] as? String)?.takeIf { it.isNotBlank() },
                role = role,
                excerpt = (ref["excerpt"] as? String)?.takeIf { it.isNotBlank() },
            )
        }
        return RawCandidate(
            action = action,
            memoryType = memoryType,
            subjectEntityId = (obj["subjectEntityId"] as? String)?.takeIf { it.isNotBlank() },
            subjectName = (obj["subjectName"] as? String)?.takeIf { it.isNotBlank() },
            predicate = predicate,
            value = value,
            qualifier = (obj["qualifier"] as? String)?.takeIf { it.isNotBlank() },
            scope = scope,
            scopeRef = (obj["scopeRef"] as? String)?.takeIf { it.isNotBlank() },
            confidence = confidence,
            evidenceRefs = evidence,
            proposedBy = obj["proposedBy"] as? String,
        )
    }
}

/**
 * 原始候选 → 领域候选（纯函数）。证据只保留指向被抽取来源的引用；
 * 摘录截断；proposedBy 非法时按证据角色回退。
 */
object MemoryCandidateMapper {

    fun toCandidate(
        raw: MemoryExtractionParser.RawCandidate,
        sourceId: String,
        sourceTrust: SourceTrust,
        now: Long,
    ): MemoryCandidate {
        val roleFallback = MemoryPromptBuilder.evidenceRoleFor(sourceTrust)
        val evidenceRefs = raw.evidenceRefs.mapNotNull { ref ->
            if (ref.sourceId != sourceId) return@mapNotNull null
            MemoryEvidenceRef(
                sourceId = sourceId,
                sourceSegmentId = ref.sourceSegmentId,
                role = parseRole(ref.role) ?: roleFallback,
        excerpt = ref.excerpt?.takeIf { it.isNotBlank() }?.let { text ->
            if (text.length <= MemoryPromptBuilder.EXCERPT_MAX_CHARS) {
                text
            } else {
                text.take(MemoryPromptBuilder.EXCERPT_MAX_CHARS - 1) + "…"
            }
        },
            )
        }
        val proposedBy = parseTrust(raw.proposedBy) ?: inferProposedBy(evidenceRefs, sourceTrust)
        return MemoryCandidate(
            candidateId = UUID.randomUUID().toString(),
            action = MemoryAction.valueOf(raw.action),
            memoryType = MemoryType.valueOf(raw.memoryType),
            subjectEntityId = raw.subjectEntityId,
            subjectName = raw.subjectName,
            predicate = raw.predicate,
            value = raw.value,
            qualifier = raw.qualifier,
            scope = MemoryScope.valueOf(raw.scope),
            scopeRef = raw.scopeRef,
            confidence = raw.confidence,
            evidenceRefs = evidenceRefs,
            proposedBy = proposedBy,
            rawSourceId = sourceId,
            createdAt = now,
        )
    }

    private fun parseRole(name: String?): MemoryEvidenceRole? =
        name?.let { runCatching { MemoryEvidenceRole.valueOf(it) }.getOrNull() }

    private fun parseTrust(name: String?): SourceTrust? =
        name?.let { runCatching { SourceTrust.valueOf(it) }.getOrNull() }

    private fun inferProposedBy(refs: List<MemoryEvidenceRef>, sourceTrust: SourceTrust): SourceTrust =
        when (sourceTrust) {
            SourceTrust.USER_EXPLICIT -> SourceTrust.USER_EXPLICIT
            SourceTrust.USER_CONFIRMED -> SourceTrust.USER_CONFIRMED
            else -> if (refs.any { it.role == MemoryEvidenceRole.USER_STATEMENT }) {
                SourceTrust.USER_EXPLICIT
            } else {
                SourceTrust.MODEL_INFERENCE
            }
        }
}
