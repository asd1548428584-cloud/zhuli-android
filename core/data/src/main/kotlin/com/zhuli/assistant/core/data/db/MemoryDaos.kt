package com.zhuli.assistant.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** 记忆候选 DAO（A4）。 */
@Dao
interface MemoryCandidateDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: MemoryCandidateEntity): Long

    @Upsert
    suspend fun upsert(entity: MemoryCandidateEntity)

    @Query("SELECT * FROM memory_candidate WHERE id = :id")
    suspend fun get(id: String): MemoryCandidateEntity?

    @Query("SELECT * FROM memory_candidate WHERE status = :status ORDER BY createdAt DESC LIMIT :limit")
    suspend fun listByStatus(status: String, limit: Int): List<MemoryCandidateEntity>

    @Query("SELECT * FROM memory_candidate ORDER BY createdAt DESC LIMIT :limit")
    suspend fun list(limit: Int): List<MemoryCandidateEntity>

    @Query("SELECT COUNT(*) FROM memory_candidate WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    /** 原子更新候选状态：仅当当前状态匹配时才写入，返回影响行数。 */
    @Query(
        "UPDATE memory_candidate SET status = :status, updatedAt = :updatedAt, " +
            "decidedAt = :decidedAt, rejectReason = :rejectReason " +
            "WHERE id = :id AND status = :expectedStatus",
    )
    suspend fun updateStatus(
        id: String,
        expectedStatus: String,
        status: String,
        updatedAt: Long,
        decidedAt: Long?,
        rejectReason: String?,
    ): Int

    /**
     * 来源失效级联：把 [rawSourceId] 派生且仍为 CANDIDATE 的候选标记为 REJECTED，
     * rejectReason=SOURCE_GONE，并记录 updatedAt/decidedAt。
     * 条件更新保证幂等：已 REJECTED/ACCEPTED 的候选不再被覆盖，其他来源候选不受影响。
     */
    @Query(
        "UPDATE memory_candidate SET status = 'REJECTED', updatedAt = :now, " +
            "decidedAt = :decidedAt, rejectReason = 'SOURCE_GONE' " +
            "WHERE rawSourceId = :rawSourceId AND status = 'CANDIDATE'",
    )
    suspend fun rejectCandidatesFromSource(rawSourceId: String, now: Long, decidedAt: Long): Int
}

/** 长期事实 DAO（A4/A5）。 */
@Dao
interface MemoryFactDao {
    @Upsert
    suspend fun upsert(entity: MemoryFactEntity)

    @Query("SELECT * FROM memory_fact WHERE id = :id")
    suspend fun get(id: String): MemoryFactEntity?

    @Query("SELECT * FROM memory_fact WHERE status = :status ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun listByStatus(status: String, limit: Int): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_fact ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun list(limit: Int): List<MemoryFactEntity>

    /** 按槽位查找有效事实：主体/谓词/限定/作用域匹配且状态为 ACTIVE。 */
    @Query(
        "SELECT * FROM memory_fact WHERE status = 'ACTIVE' " +
            "AND (:subjectEntityId IS NULL OR subjectEntityId = :subjectEntityId) " +
            "AND (:subjectName IS NULL OR subjectName = :subjectName) " +
            "AND predicate = :predicate " +
            "AND (:qualifier IS NULL OR qualifier = :qualifier) " +
            "AND (:scope IS NULL OR scope = :scope) " +
            "AND (:scopeRef IS NULL OR scopeRef = :scopeRef) " +
            "ORDER BY updatedAt DESC",
    )
    suspend fun findActiveBySlot(
        subjectEntityId: String?,
        subjectName: String?,
        predicate: String,
        qualifier: String?,
        scope: String?,
        scopeRef: String?,
    ): List<MemoryFactEntity>

    /** 墓碑：置为 DELETED 并记录时间/原因，保留行与 revision 链。 */
    @Query(
        "UPDATE memory_fact SET status = 'DELETED', tombstoneAt = :tombstoneAt, " +
            "tombstoneReason = :reason, updatedAt = :now WHERE id = :id AND status != 'DELETED'",
    )
    suspend fun tombstone(id: String, tombstoneAt: Long, reason: String, now: Long): Int

    @Query("SELECT COUNT(*) FROM memory_fact WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    @Query("DELETE FROM memory_fact WHERE id = :id")
    suspend fun delete(id: String): Int
}

/** 证据 DAO（A4）。 */
@Dao
interface MemoryEvidenceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MemoryEvidenceEntity): Long

    @Query("SELECT * FROM memory_evidence WHERE memoryId = :memoryId ORDER BY firstSeenAt ASC")
    suspend fun forMemory(memoryId: String): List<MemoryEvidenceEntity>

    @Query("SELECT COUNT(*) FROM memory_evidence WHERE memoryId = :memoryId")
    suspend fun countFor(memoryId: String): Int

    /** 物理删除某事实的全部证据（仅在物理删除事实时调用）。 */
    @Query("DELETE FROM memory_evidence WHERE memoryId = :memoryId")
    suspend fun deleteForMemory(memoryId: String): Int
}

/** 关系 DAO（A4）。 */
@Dao
interface MemoryRelationDao {
    @Upsert
    suspend fun upsert(entity: MemoryRelationEntity)

    @Query("SELECT * FROM memory_relation WHERE fromEntityId = :entityId ORDER BY createdAt DESC")
    suspend fun outgoing(entityId: String): List<MemoryRelationEntity>

    @Query("SELECT * FROM memory_relation WHERE toEntityId = :entityId ORDER BY createdAt DESC")
    suspend fun incoming(entityId: String): List<MemoryRelationEntity>

    @Query("SELECT * FROM memory_relation WHERE status = :status ORDER BY createdAt DESC LIMIT :limit")
    suspend fun list(status: String, limit: Int): List<MemoryRelationEntity>
}

/** 实体 DAO（A4）。 */
@Dao
interface MemoryEntityDao {
    @Upsert
    suspend fun upsert(entity: MemoryEntityEntity)

    @Query("SELECT * FROM memory_entity WHERE id = :id")
    suspend fun get(id: String): MemoryEntityEntity?

    @Query("SELECT * FROM memory_entity ORDER BY canonicalName ASC")
    suspend fun all(): List<MemoryEntityEntity>

    @Query("SELECT * FROM memory_entity WHERE entityType = :type ORDER BY canonicalName ASC")
    suspend fun byType(type: String): List<MemoryEntityEntity>
}

/** 修订 DAO（A5）。 */
@Dao
interface MemoryRevisionDao {
    @Insert
    suspend fun insert(entity: MemoryRevisionEntity): Long

    @Query("SELECT * FROM memory_revision WHERE memoryId = :memoryId ORDER BY revisionNo ASC")
    suspend fun forMemory(memoryId: String): List<MemoryRevisionEntity>

    @Query("SELECT revisionNo FROM memory_revision WHERE memoryId = :memoryId ORDER BY revisionNo DESC LIMIT 1")
    suspend fun latestRevisionNo(memoryId: String): Int?

    @Query("DELETE FROM memory_revision WHERE memoryId = :memoryId")
    suspend fun deleteForMemory(memoryId: String): Int
}

/** 向量 DAO（A5）。space 隔离不同 embedding 模型/维度。 */
@Dao
interface MemoryEmbeddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: MemoryEmbeddingEntity): Long

    @Query("SELECT * FROM memory_embedding WHERE space = :space ORDER BY memoryId ASC")
    suspend fun bySpace(space: String): List<MemoryEmbeddingEntity>

    @Query("SELECT * FROM memory_embedding WHERE memoryId = :memoryId")
    suspend fun forMemory(memoryId: String): List<MemoryEmbeddingEntity>

    @Query("DELETE FROM memory_embedding WHERE memoryId = :memoryId")
    suspend fun deleteForMemory(memoryId: String): Int

    @Query("DELETE FROM memory_embedding WHERE space = :space")
    suspend fun deleteBySpace(space: String): Int

    @Query("SELECT DISTINCT space FROM memory_embedding ORDER BY space ASC")
    suspend fun distinctSpaces(): List<String>

    /** P4 维护：非 ACTIVE 事实或已不存在事实的残留向量数量（只读统计，不返回向量内容）。 */
    @Query(
        "SELECT COUNT(*) FROM memory_embedding " +
            "WHERE memoryId NOT IN (SELECT id FROM memory_fact WHERE status = 'ACTIVE')",
    )
    suspend fun countEmbeddingsForNonActiveFacts(): Int

    /** P4 维护：只清理非 ACTIVE / 无对应事实的向量；墓碑、证据、修订与 ACTIVE 向量不动。 */
    @Query(
        "DELETE FROM memory_embedding " +
            "WHERE memoryId NOT IN (SELECT id FROM memory_fact WHERE status = 'ACTIVE')",
    )
    suspend fun deleteEmbeddingsForNonActiveFacts(): Int

    /** P4 维护：返回 ACTIVE 事实的向量所在空间（仅 space 列，用于确定性选当前空间与统计支撑数）。 */
    @Query(
        "SELECT space FROM memory_embedding " +
            "WHERE memoryId IN (SELECT id FROM memory_fact WHERE status = 'ACTIVE') ORDER BY space ASC",
    )
    suspend fun activeEmbeddingSpaces(): List<String>

    /** P4 维护：删除 ACTIVE 事实在非当前空间的旧向量；当前空间向量与所有墓碑数据不动。 */
    @Query(
        "DELETE FROM memory_embedding WHERE space != :keepSpace " +
            "AND memoryId IN (SELECT id FROM memory_fact WHERE status = 'ACTIVE')",
    )
    suspend fun deleteActiveEmbeddingsOutsideSpace(keepSpace: String): Int
}
