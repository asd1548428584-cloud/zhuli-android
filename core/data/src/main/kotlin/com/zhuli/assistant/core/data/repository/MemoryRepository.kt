package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.MemoryCandidateDao
import com.zhuli.assistant.core.data.db.MemoryCandidateEntity
import com.zhuli.assistant.core.data.db.MemoryEmbeddingDao
import com.zhuli.assistant.core.data.db.MemoryEmbeddingEntity
import com.zhuli.assistant.core.data.db.MemoryEntityDao
import com.zhuli.assistant.core.data.db.MemoryEntityEntity
import com.zhuli.assistant.core.data.db.MemoryEvidenceDao
import com.zhuli.assistant.core.data.db.MemoryEvidenceEntity
import com.zhuli.assistant.core.data.db.MemoryFactDao
import com.zhuli.assistant.core.data.db.MemoryFactEntity
import com.zhuli.assistant.core.data.db.MemoryRelationDao
import com.zhuli.assistant.core.data.db.MemoryRelationEntity
import com.zhuli.assistant.core.data.db.MemoryRevisionDao
import com.zhuli.assistant.core.data.db.MemoryRevisionEntity
import com.zhuli.assistant.core.memory.FactEvidence
import com.zhuli.assistant.core.memory.MemoryCandidate
import com.zhuli.assistant.core.memory.MemoryDeletionImpact
import com.zhuli.assistant.core.memory.MemoryDeletionPolicy
import com.zhuli.assistant.core.memory.MemoryEntity
import com.zhuli.assistant.core.memory.MemoryEvidenceCascadePolicy
import com.zhuli.assistant.core.memory.MemoryEvidenceRef
import com.zhuli.assistant.core.memory.MemoryFact
import com.zhuli.assistant.core.memory.MemoryRelation
import com.zhuli.assistant.core.memory.MemoryRevision
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 记忆持久化（A4/A5）。桥接 core:memory 纯领域模型与 Room 实体。
 * 证据/修订/墓碑/向量空间维度都在此层保证一致性；摘要只存脱敏短摘要。
 */
class MemoryRepository(
    private val candidateDao: MemoryCandidateDao,
    private val factDao: MemoryFactDao,
    private val evidenceDao: MemoryEvidenceDao,
    private val relationDao: MemoryRelationDao,
    private val entityDao: MemoryEntityDao,
    private val revisionDao: MemoryRevisionDao,
    private val embeddingDao: MemoryEmbeddingDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // ---- 候选 ----

    suspend fun insertCandidate(candidate: MemoryCandidate): String? = try {
        val now = clock()
        val entity = candidate.toEntity(now, status = "CANDIDATE")
        val rowId = candidateDao.insert(entity)
        if (rowId == -1L) null else entity.id
    } catch (_: Exception) {
        null
    }

    suspend fun listCandidates(limit: Int = 50): List<MemoryCandidateEntity> = try {
        candidateDao.list(limit.coerceIn(1, 500))
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun updateCandidateStatus(
        id: String,
        expectedStatus: String,
        status: String,
        decidedAt: Long?,
        rejectReason: String?,
    ): Boolean = try {
        candidateDao.updateStatus(id, expectedStatus, status, clock(), decidedAt, rejectReason) > 0
    } catch (_: Exception) {
        false
    }

    // ---- 事实 ----

    suspend fun getFact(id: String): MemoryFact? = try {
        factDao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun getFacts(includeInactive: Boolean = false, limit: Int = 200): List<MemoryFact> = try {
        if (includeInactive) factDao.list(limit.coerceIn(1, 1000)).map { it.toDomain() }
        else factDao.listByStatus("ACTIVE", limit.coerceIn(1, 1000)).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun findActiveBySlot(
        subjectEntityId: String?,
        subjectName: String?,
        predicate: String,
        qualifier: String? = null,
        scope: String? = null,
        scopeRef: String? = null,
    ): List<MemoryFact> = try {
        factDao.findActiveBySlot(subjectEntityId, subjectName, predicate, qualifier, scope, scopeRef)
            .map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    /** 写入事实；可选同时写入一条修订（changeKind 由调用方决定）。 */
    suspend fun upsertFact(fact: MemoryFact, sourceId: String? = null, revision: MemoryRevision? = null) {
        val entity = fact.toEntity(sourceId)
        factDao.upsert(entity)
        if (revision != null) {
            revisionDao.insert(revision.toEntity())
        }
    }

    /** 墓碑：置 DELETED 并记录原因，保留 revision 链。 */
    suspend fun tombstone(id: String, reason: String): Boolean = try {
        factDao.tombstone(id, clock(), reason, clock()) > 0
    } catch (_: Exception) {
        false
    }

    /**
     * A20：来源失效级联。当 [goneSourceIds] 中的来源已失效时，对活跃事实判定：
     * 若某事实的证据来源非空且全部落在 [goneSourceIds] 内，且其依据非用户本人
     * （USER_EXPLICIT/USER_CONFIRMED/USER_CORRECTION），则打墓碑（软删除，保留修订链）。
     * 墓碑成功后同步删除该事实的 Embedding，避免软删事实留下可检索向量。
     *
     * @return 本次成功墓碑的事实数量；出现异常时返回已处理数量。
     */
    suspend fun tombstoneFactsWithGoneEvidence(goneSourceIds: Set<String>): Int {
        if (goneSourceIds.isEmpty()) return 0
        var tombstoned = 0
        return try {
            val facts = getFacts(includeInactive = false, limit = 5000)
            val factEvidences = facts.map { fact ->
                FactEvidence(
                    factId = fact.id,
                    basis = fact.basis,
                    evidenceSourceIds = evidenceFor(fact.id).map { it.sourceId }.toSet(),
                )
            }
            val toTombstone = MemoryEvidenceCascadePolicy.selectFactsToTombstone(factEvidences, goneSourceIds)
            for (id in toTombstone) {
                if (tombstone(id, "SOURCE_GONE")) {
                    // 墓碑事实必须同步删除向量索引，否则仍可被检索命中。
                    deleteEmbeddings(id)
                    tombstoned++
                }
            }
            tombstoned
        } catch (_: Exception) {
            tombstoned
        }
    }

    /**
     * 来源失效级联：把 [sourceId] 派生且仍为 CANDIDATE 的候选标记为 REJECTED，
     * rejectReason=SOURCE_GONE。条件更新保证幂等（已决定的候选不再被覆盖），
     * 且只影响该来源的候选，其他来源候选不受影响。
     *
     * @return 本次被作废的候选数量。
     */
    suspend fun rejectCandidatesFromSource(sourceId: String): Int = try {
        if (sourceId.isBlank()) return 0
        candidateDao.rejectCandidatesFromSource(sourceId, clock(), clock())
    } catch (_: Exception) {
        0
    }

    /** 物理删除前的影响预览：该事实关联的证据、修订、向量索引数量（按全部空间统计）。 */
    suspend fun deletionImpact(id: String): MemoryDeletionImpact {
        return MemoryDeletionImpact(
            evidenceCount = evidenceDao.countFor(id),
            revisionCount = revisionDao.forMemory(id).size,
            embeddingCount = embeddingDao.forMemory(id).size,
        )
    }

    /**
     * 物理删除事实及其证据/修订/向量索引（仅允许已软删除的墓碑，需用户二次确认）。
     *
     * 数据层再次校验状态，防止绕过 UI 直接清理 ACTIVE/CANDIDATE 事实；不可清理时不做任何删除，
     * 返回 false。成功时四项（ embedding/证据/修订/事实）全部清理并返回 true。
     */
    suspend fun deleteFactPhysically(id: String): Boolean {
        val fact = getFact(id) ?: return false
        if (!MemoryDeletionPolicy.canPurge(fact.status)) return false
        // A20：删除记忆必须同步清理 Embedding/证据/修订，避免残留索引可被检索复活。
        embeddingDao.deleteForMemory(id)
        evidenceDao.deleteForMemory(id)
        revisionDao.deleteForMemory(id)
        return factDao.delete(id) > 0
    }

    // ---- 证据 ----

    suspend fun addEvidence(memoryId: String, ref: MemoryEvidenceRef) {
        evidenceDao.upsert(
            MemoryEvidenceEntity(
                memoryId = memoryId,
                sourceId = ref.sourceId,
                sourceSegmentId = ref.sourceSegmentId,
                role = ref.role.name,
                excerpt = ref.excerpt?.takeIf { it.isNotBlank() },
                independentKey = null,
                firstSeenAt = clock(),
                lastSeenAt = clock(),
                seenCount = 1,
            ),
        )
    }

    suspend fun addEvidenceAll(memoryId: String, refs: List<MemoryEvidenceRef>) {
        refs.forEach { addEvidence(memoryId, it) }
    }

    suspend fun evidenceFor(memoryId: String): List<MemoryEvidenceRef> = try {
        evidenceDao.forMemory(memoryId).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    // ---- 修订 ----

    suspend fun addRevision(revision: MemoryRevision) {
        revisionDao.insert(revision.toEntity())
    }

    suspend fun revisionsFor(memoryId: String): List<MemoryRevision> = try {
        revisionDao.forMemory(memoryId).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    // ---- 实体 ----

    suspend fun upsertEntity(entity: MemoryEntity) {
        entityDao.upsert(entity.toEntity())
    }

    suspend fun getEntity(id: String): MemoryEntity? = try {
        entityDao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun findEntities(type: String? = null): List<MemoryEntity> = try {
        val rows = if (type == null) entityDao.all() else entityDao.byType(type)
        rows.map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    // ---- 关系 ----

    suspend fun upsertRelation(relation: MemoryRelation) {
        relationDao.upsert(relation.toEntity())
    }

    suspend fun relationsFrom(entityId: String): List<MemoryRelation> = try {
        relationDao.outgoing(entityId).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun relationsTo(entityId: String): List<MemoryRelation> = try {
        relationDao.incoming(entityId).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    // ---- 向量 ----

    suspend fun putEmbedding(memoryId: String, space: String, vector: FloatArray) {
        require(vector.isNotEmpty()) { "EMPTY_VECTOR" }
        embeddingDao.put(
            MemoryEmbeddingEntity(
                memoryId = memoryId,
                space = space,
                vector = encodeFloats(vector),
                dimension = vector.size,
                createdAt = clock(),
                updatedAt = clock(),
            ),
        )
    }

    suspend fun getEmbeddings(space: String): List<Embedding> = try {
        embeddingDao.bySpace(space).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    /** P4：已存向量空间列表（只返回 space key，不返回向量）。 */
    suspend fun embeddingSpaces(): List<String> = try {
        embeddingDao.distinctSpaces()
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun getEmbeddingsFor(memoryId: String): List<Embedding> = try {
        embeddingDao.forMemory(memoryId).map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun deleteEmbeddings(memoryId: String) {
        embeddingDao.deleteForMemory(memoryId)
    }

    /** P4 维护：统计非 ACTIVE / 孤儿事实的残留向量。 */
    suspend fun staleEmbeddingCount(): Int = embeddingDao.countEmbeddingsForNonActiveFacts()

    /** P4 维护：删除非 ACTIVE / 孤儿事实的残留向量，返回删除条数。 */
    suspend fun purgeStaleEmbeddings(): Int = embeddingDao.deleteEmbeddingsForNonActiveFacts()

    /** P4 维护：ACTIVE 事实向量在各空间的条数（用于按当前 Provider/模型选择保留空间）。 */
    suspend fun activeVectorCountBySpace(): Map<String, Int> =
        embeddingDao.activeEmbeddingSpaces().groupingBy { it }.eachCount()

    /** P4 维护：删除 ACTIVE 事实在 [keepSpace] 之外空间的旧向量，返回删除条数。 */
    suspend fun purgeActiveEmbeddingsOutsideSpace(keepSpace: String): Int =
        embeddingDao.deleteActiveEmbeddingsOutsideSpace(keepSpace)

    data class Embedding(
        val memoryId: String,
        val space: String,
        val vector: FloatArray,
        val dimension: Int,
    )

    private fun MemoryEmbeddingEntity.toDomain(): Embedding = Embedding(
        memoryId = memoryId,
        space = space,
        vector = decodeFloats(vector, dimension),
        dimension = dimension,
    )

    companion object {
        fun encodeFloats(values: FloatArray): ByteArray {
            val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            buffer.asFloatBuffer().put(values)
            return buffer.array()
        }

        fun decodeFloats(bytes: ByteArray, dimension: Int): FloatArray {
            require(bytes.size == dimension * 4) { "EMBEDING_DIMENSION_MISMATCH" }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val floats = buffer.asFloatBuffer()
            val result = FloatArray(floats.remaining())
            floats.get(result)
            return result
        }
    }
}

private fun MemoryCandidate.toEntity(now: Long, status: String) = MemoryCandidateEntity(
    id = candidateId,
    candidateType = "EXTRACTION",
    action = action.name,
    memoryType = memoryType.name,
    subjectEntityId = subjectEntityId,
    subjectName = subjectName,
    predicate = predicate,
    value = value,
    qualifier = qualifier,
    scope = scope.name,
    scopeRef = scopeRef,
    confidence = confidence,
    evidenceRefsJson = MiniJson.encodeEvidenceRefs(evidenceRefs),
    proposedBy = proposedBy.name,
    rawSourceId = rawSourceId,
    status = status,
    createdAt = createdAt.takeIf { it > 0 } ?: now,
    updatedAt = now,
    decidedAt = null,
    rejectReason = null,
)

private fun MemoryFact.toEntity(sourceId: String?) = MemoryFactEntity(
    id = id,
    memoryType = memoryType.name,
    subjectEntityId = subjectEntityId,
    subjectName = subjectName,
    predicate = predicate,
    qualifier = qualifier,
    value = value,
    scope = scope.name,
    scopeRef = scopeRef,
    status = status.name,
    confidence = confidence,
    basis = basis.name,
    validFrom = validFrom,
    validUntil = validUntil,
    observedAt = observedAt,
    updatedAt = updatedAt,
    revision = revision,
    sourceId = sourceId,
    tombstoneAt = null,
    tombstoneReason = null,
    ruleVersion = ruleVersion,
    ruleReason = ruleReason,
)

private fun MemoryFactEntity.toDomain() = MemoryFact(
    id = id,
    memoryType = runCatching { com.zhuli.assistant.core.memory.MemoryType.valueOf(memoryType) }
        .getOrDefault(com.zhuli.assistant.core.memory.MemoryType.FACT),
    subjectEntityId = subjectEntityId,
    subjectName = subjectName,
    predicate = predicate,
    qualifier = qualifier,
    value = value,
    scope = runCatching { com.zhuli.assistant.core.memory.MemoryScope.valueOf(scope) }
        .getOrDefault(com.zhuli.assistant.core.memory.MemoryScope.GLOBAL),
    scopeRef = scopeRef,
    status = runCatching { com.zhuli.assistant.core.memory.MemoryStatus.valueOf(status) }
        .getOrDefault(com.zhuli.assistant.core.memory.MemoryStatus.ACTIVE),
    confidence = confidence,
    basis = runCatching { com.zhuli.assistant.core.memory.MemoryBasis.valueOf(basis) }
        .getOrDefault(com.zhuli.assistant.core.memory.MemoryBasis.RULE_EXTRACTION),
    validFrom = validFrom,
    validUntil = validUntil,
    observedAt = observedAt,
    updatedAt = updatedAt,
    revision = revision,
    ruleVersion = ruleVersion,
    ruleReason = ruleReason,
)

private fun MemoryEvidenceEntity.toDomain() = MemoryEvidenceRef(
    sourceId = sourceId,
    sourceSegmentId = sourceSegmentId,
    role = runCatching { com.zhuli.assistant.core.memory.MemoryEvidenceRole.valueOf(role) }
        .getOrDefault(com.zhuli.assistant.core.memory.MemoryEvidenceRole.RULE_EXTRACTION),
    excerpt = excerpt,
)

private fun MemoryEntityEntity.toDomain() = MemoryEntity(
    id = id,
    entityType = entityType,
    canonicalName = canonicalName,
    aliases = MiniJson.decodeStringList(aliasesJson),
    scope = scope?.let { runCatching { com.zhuli.assistant.core.memory.MemoryScope.valueOf(it) }.getOrNull() }
        ?: com.zhuli.assistant.core.memory.MemoryScope.GLOBAL,
    scopeRef = null,
    sensitivity = sensitivity?.let {
        runCatching { com.zhuli.assistant.core.model.policy.DataClass.valueOf(it) }.getOrNull()
    } ?: com.zhuli.assistant.core.model.policy.DataClass.D1_NORMAL_PERSONAL,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun MemoryEntity.toEntity() = MemoryEntityEntity(
    id = id,
    entityType = entityType,
    canonicalName = canonicalName,
    aliasesJson = MiniJson.encodeStringList(aliases),
    scope = scope.name,
    sensitivity = sensitivity.name,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun MemoryRelation.toEntity() = MemoryRelationEntity(
    id = 0L,
    fromEntityId = fromEntityId,
    toEntityId = toEntityId,
    relationType = relationType,
    evidenceRefsJson = MiniJson.encodeEvidenceRefs(evidenceRefs),
    confidence = confidence,
    status = status.name,
    createdAt = createdAt,
    updatedAt = createdAt,
)

private fun MemoryRelationEntity.toDomain() = MemoryRelation(
    id = id.toString(),
    fromEntityId = fromEntityId,
    toEntityId = toEntityId,
    relationType = relationType,
    evidenceRefs = MiniJson.decodeEvidenceRefs(evidenceRefsJson),
    confidence = confidence,
    inferred = false,
    status = runCatching { com.zhuli.assistant.core.memory.MemoryStatus.valueOf(status) }
        .getOrDefault(com.zhuli.assistant.core.memory.MemoryStatus.ACTIVE),
    createdAt = createdAt,
)

private fun MemoryRevision.toEntity() = MemoryRevisionEntity(
    id = 0L,
    memoryId = memoryId,
    revisionNo = revisionNo,
    changeKind = changeKind.name,
    beforeSummary = beforeSummary,
    afterSummary = afterSummary,
    reason = reason,
    actor = actor.name,
    sourceId = sourceId,
    createdAt = createdAt,
)

private fun MemoryRevisionEntity.toDomain() = MemoryRevision(
    memoryId = memoryId,
    revisionNo = revisionNo,
    changeKind = runCatching { com.zhuli.assistant.core.memory.MemoryChangeKind.valueOf(changeKind) }
        .getOrDefault(com.zhuli.assistant.core.memory.MemoryChangeKind.NO_CHANGE),
    beforeSummary = beforeSummary ?: "",
    afterSummary = afterSummary ?: "",
    reason = reason ?: "",
    actor = actor?.let {
        runCatching { com.zhuli.assistant.core.memory.SourceTrust.valueOf(it) }.getOrNull()
    } ?: com.zhuli.assistant.core.memory.SourceTrust.MODEL_INFERENCE,
    sourceId = sourceId,
    createdAt = createdAt,
)

/** 极简 JSON 编码/解码：仅覆盖本模块需要的数组/对象/字符串，避免引入新依赖。 */
private object MiniJson {
    fun encodeEvidenceRefs(refs: List<MemoryEvidenceRef>): String {
        if (refs.isEmpty()) return "[]"
        val sb = StringBuilder("[")
        refs.forEachIndexed { index, ref ->
            if (index > 0) sb.append(',')
            sb.append('{')
            sb.append("\"sourceId\":").append(quote(ref.sourceId))
            sb.append(",\"role\":").append(quote(ref.role.name))
            val segmentId = ref.sourceSegmentId
            if (segmentId != null) sb.append(",\"sourceSegmentId\":").append(quote(segmentId))
            val excerpt = ref.excerpt
            if (excerpt != null) sb.append(",\"excerpt\":").append(quote(excerpt))
            sb.append('}')
        }
        return sb.append(']').toString()
    }

    fun decodeEvidenceRefs(json: String?): List<MemoryEvidenceRef> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { parseArray(json).map { obj -> evidenceFrom(obj) } }.getOrDefault(emptyList())
    }

    fun encodeStringList(values: List<String>): String {
        if (values.isEmpty()) return "[]"
        return values.joinToString(prefix = "[", postfix = "]") { quote(it) }
    }

    fun decodeStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { parseArray(json).mapNotNull { it.asStringOrNull() } }.getOrDefault(emptyList())
    }

    private fun evidenceFrom(obj: Map<String, Any?>): MemoryEvidenceRef {
        val sourceId = obj["sourceId"] as? String ?: ""
        require(sourceId.isNotBlank()) { "evidence sourceId 不能为空" }
        val role = (obj["role"] as? String)?.let {
            runCatching { com.zhuli.assistant.core.memory.MemoryEvidenceRole.valueOf(it) }.getOrNull()
        } ?: com.zhuli.assistant.core.memory.MemoryEvidenceRole.RULE_EXTRACTION
        return MemoryEvidenceRef(
            sourceId = sourceId,
            sourceSegmentId = obj["sourceSegmentId"] as? String,
            role = role,
            excerpt = obj["excerpt"] as? String,
        )
    }

    private fun quote(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun Any?.asStringOrNull(): String? = this as? String

    private fun parseArray(text: String): List<Map<String, Any?>> {
        val parser = Parser(text)
        parser.skipWhitespace()
        parser.expect('[')
        val result = ArrayList<Map<String, Any?>>()
        parser.skipWhitespace()
        if (parser.peek() == ']') {
            parser.read()
            return result
        }
        while (true) {
            parser.skipWhitespace()
            result += parser.parseObject()
            parser.skipWhitespace()
            when (parser.read()) {
                ',' -> continue
                ']' -> return result
                else -> error("MALFORMED_JSON")
            }
        }
    }

    private fun Parser.parseObject(): Map<String, Any?> {
        expect('{')
        val result = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (peek() == '}') {
            read()
            return result
        }
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            expect(':')
            skipWhitespace()
            result[key] = readValue()
            skipWhitespace()
            when (read()) {
                ',' -> continue
                '}' -> return result
                else -> error("MALFORMED_JSON")
            }
        }
    }

    private fun Parser.readValue(): Any? = when (peek()) {
        '"' -> readString()
        '[' -> readList()
        '{' -> parseObject()
        't' -> { read(); true }
        'f' -> { read(); false }
        'n' -> { read(); null }
        else -> readNumber()
    }

    private fun Parser.readList(): List<Any?> {
        expect('[')
        val result = ArrayList<Any?>()
        skipWhitespace()
        if (peek() == ']') {
            read()
            return result
        }
        while (true) {
            skipWhitespace()
            result += readValue()
            skipWhitespace()
            when (read()) {
                ',' -> continue
                ']' -> return result
                else -> error("MALFORMED_JSON")
            }
        }
    }

    private fun Parser.readNumber(): String {
        val start = position
        while (position < text.length && text[position] !in ",]} \t\r\n") position++
        return text.substring(start, position)
    }

    private fun Parser.readString(): String {
        expect('"')
        val sb = StringBuilder()
        while (true) {
            val ch = read()
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    val escaped = read()
                    when (escaped) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val hex = text.substring(position, position + 4)
                            position += 4
                            sb.append(hex.toInt(16).toChar())
                        }
                        else -> sb.append(escaped)
                    }
                }
                else -> sb.append(ch)
            }
        }
    }

    private class Parser(val text: String) {
        var position = 0

        fun peek(): Char = if (position >= text.length) '\u0000' else text[position]

        fun read(): Char {
            if (position >= text.length) error("UNEXPECTED_END")
            return text[position++]
        }

        fun skipWhitespace() {
            while (position < text.length && text[position].isWhitespace()) position++
        }

        fun expect(expected: Char) {
            if (read() != expected) error("EXPECTED_$expected")
        }
    }
}
