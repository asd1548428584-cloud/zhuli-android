package com.zhuli.assistant.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** 技能 DAO（§9.4）。 */
@Dao
interface SkillDao {
    @Upsert
    suspend fun upsert(entity: SkillEntity)

    @Query("SELECT * FROM skill WHERE id = :id")
    suspend fun get(id: String): SkillEntity?

    @Query("SELECT * FROM skill ORDER BY updatedAt DESC")
    suspend fun all(): List<SkillEntity>
}

/** 技能版本 DAO（§9.4）。不可变；唯一 (skillId, version)。 */
@Dao
interface SkillRevisionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: SkillRevisionEntity): Long

    @Query("SELECT * FROM skill_revision WHERE skillId = :skillId ORDER BY createdAt ASC")
    suspend fun forSkill(skillId: String): List<SkillRevisionEntity>

    @Query("SELECT * FROM skill_revision WHERE skillId = :skillId AND version = :version")
    suspend fun get(skillId: String, version: String): SkillRevisionEntity?
}

/** 工作流 DAO（§9.3）。 */
@Dao
interface WorkflowDao {
    @Upsert
    suspend fun upsert(entity: WorkflowEntity)

    @Query("SELECT * FROM workflow WHERE id = :id")
    suspend fun get(id: String): WorkflowEntity?

    @Query("SELECT * FROM workflow ORDER BY updatedAt DESC")
    suspend fun all(): List<WorkflowEntity>
}

/** 工作流版本 DAO（§9.3）。 */
@Dao
interface WorkflowRevisionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: WorkflowRevisionEntity): Long

    @Query("SELECT * FROM workflow_revision WHERE workflowId = :workflowId ORDER BY createdAt ASC")
    suspend fun forWorkflow(workflowId: String): List<WorkflowRevisionEntity>

    @Query("SELECT * FROM workflow_revision WHERE workflowId = :workflowId AND version = :version")
    suspend fun get(workflowId: String, version: String): WorkflowRevisionEntity?
}

/** 进化提案 DAO（§9.1）。 */
@Dao
interface EvolutionProposalDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: EvolutionProposalEntity): Long

    @Upsert
    suspend fun upsert(entity: EvolutionProposalEntity)

    @Query("SELECT * FROM evolution_proposal WHERE id = :id")
    suspend fun get(id: String): EvolutionProposalEntity?

    @Query("SELECT * FROM evolution_proposal WHERE status = :status ORDER BY createdAt DESC")
    suspend fun byStatus(status: String): List<EvolutionProposalEntity>

    @Query("SELECT * FROM evolution_proposal ORDER BY createdAt DESC LIMIT :limit")
    suspend fun list(limit: Int): List<EvolutionProposalEntity>
}

/** 经验 DAO（§7.7）。 */
@Dao
interface LearnedExperienceDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: LearnedExperienceEntity): Long

    @Upsert
    suspend fun upsert(entity: LearnedExperienceEntity)

    @Query("SELECT * FROM learned_experience WHERE id = :id")
    suspend fun get(id: String): LearnedExperienceEntity?

    @Query("SELECT * FROM learned_experience WHERE status = :status ORDER BY updatedAt DESC")
    suspend fun byStatus(status: String): List<LearnedExperienceEntity>

    @Query("SELECT * FROM learned_experience ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun list(limit: Int): List<LearnedExperienceEntity>

    @Query("UPDATE learned_experience SET useCount = useCount + 1, lastUsedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun recordUse(id: String, now: Long): Int

    @Query("UPDATE learned_experience SET successCount = successCount + 1, updatedAt = :now WHERE id = :id")
    suspend fun recordSuccess(id: String, now: Long): Int

    @Query("UPDATE learned_experience SET failureCount = failureCount + 1, updatedAt = :now WHERE id = :id")
    suspend fun recordFailure(id: String, now: Long): Int

    @Query("DELETE FROM learned_experience WHERE id = :id")
    suspend fun deleteById(id: String): Int
}

/** 备份清单 DAO（§12.3）。 */
@Dao
interface BackupManifestDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: BackupManifestEntity): Long

    @Query("SELECT * FROM backup_manifest ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<BackupManifestEntity>
}
