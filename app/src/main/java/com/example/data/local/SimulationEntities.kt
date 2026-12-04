package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.CompanionMood
import com.example.domain.MemorySource
import com.example.domain.ObjectCategory
import com.example.domain.WorldMap

@Entity(tableName = "world_objects")
data class WorldObjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val category: ObjectCategory,
    val mapId: WorldMap,
    val assetPath: String,
    val posX: Float,
    val posZ: Float,
    val learnedByAi: Boolean = false,
    val aiImpression: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "learned_memories",
    indices = [Index(value = ["conceptKey"], unique = true)]
)
data class LearnedMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conceptKey: String,
    val label: String,
    val summary: String,
    val source: MemorySource,
    val importance: Int = 1,
    val lastReferencedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "dialogue_turns")
data class DialogueTurnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val speaker: String, // "USER" or "AI"
    val text: String,
    val mood: CompanionMood,
    val mapId: WorldMap,
    val consolidated: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "companion_profile")
data class CompanionProfileEntity(
    @PrimaryKey val id: Int = 1,
    val activeMap: WorldMap = WorldMap.MAIN_ROOM,
    val energy: Float = 0.88f,
    val curiosity: Float = 0.72f,
    val warmth: Float = 0.25f,
    val importedGlbPath: String? = null,
    val importedGlbSummary: String? = null,
    val ambienceEnabled: Boolean = true,
    val chirpsEnabled: Boolean = true,
    val clicksEnabled: Boolean = true,
    val musicBoxPlaying: Boolean = false,
    val autonomousCallsDate: String = "",
    val autonomousCallsToday: Int = 0,
    val totalInteractions: Int = 0
)
