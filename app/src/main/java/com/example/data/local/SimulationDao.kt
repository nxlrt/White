package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.domain.ObjectCategory
import com.example.domain.WorldMap
import kotlinx.coroutines.flow.Flow

@Dao
interface SimulationDao {
    @Query("SELECT * FROM world_objects ORDER BY createdAt ASC")
    fun observeAllWorldObjects(): Flow<List<WorldObjectEntity>>

    @Query("SELECT * FROM world_objects WHERE mapId = :mapId ORDER BY createdAt ASC")
    suspend fun getWorldObjectsForMap(mapId: WorldMap): List<WorldObjectEntity>

    @Query("SELECT COUNT(*) FROM world_objects WHERE category = :category")
    suspend fun countByCategory(category: ObjectCategory): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorldObject(obj: WorldObjectEntity)

    @Query("UPDATE world_objects SET learnedByAi = 1, aiImpression = :impression WHERE id = :id")
    suspend fun markObjectLearned(id: String, impression: String)

    @Query("DELETE FROM world_objects WHERE category != :coreCategory")
    suspend fun deleteNonCoreWorldObjects(coreCategory: ObjectCategory = ObjectCategory.CORE_FURNITURE)

    @Query("UPDATE world_objects SET learnedByAi = 0, aiImpression = '' WHERE category = :coreCategory")
    suspend fun resetCoreObjectKnowledge(coreCategory: ObjectCategory = ObjectCategory.CORE_FURNITURE)

    @Query("SELECT * FROM learned_memories ORDER BY importance DESC, lastReferencedAt DESC")
    fun observeMemories(): Flow<List<LearnedMemoryEntity>>

    @Query("SELECT * FROM learned_memories")
    suspend fun getAllMemories(): List<LearnedMemoryEntity>

    @Query("SELECT * FROM learned_memories WHERE conceptKey = :key LIMIT 1")
    suspend fun findMemoryByKey(key: String): LearnedMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(memory: LearnedMemoryEntity)

    @Query("DELETE FROM learned_memories")
    suspend fun clearMemories()

    @Query("SELECT * FROM dialogue_turns ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecentDialogue(limit: Int = 30): Flow<List<DialogueTurnEntity>>

    @Query("SELECT * FROM dialogue_turns ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentDialogue(limit: Int = 6): List<DialogueTurnEntity>

    @Query("SELECT * FROM dialogue_turns WHERE consolidated = 0 ORDER BY timestamp ASC")
    suspend fun getUnconsolidatedTurns(): List<DialogueTurnEntity>

    @Insert
    suspend fun insertDialogueTurn(turn: DialogueTurnEntity)

    @Query("UPDATE dialogue_turns SET consolidated = 1 WHERE id IN (:ids)")
    suspend fun markTurnsConsolidated(ids: List<Long>)

    @Query("DELETE FROM dialogue_turns")
    suspend fun clearDialogueTurns()

    @Query("SELECT * FROM companion_profile WHERE id = 1")
    fun observeProfile(): Flow<CompanionProfileEntity?>

    @Query("SELECT * FROM companion_profile WHERE id = 1")
    suspend fun getProfile(): CompanionProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: CompanionProfileEntity)
}
