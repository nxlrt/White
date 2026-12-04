package com.example.data.local

import com.example.domain.CompanionMood
import com.example.domain.MemorySource
import com.example.domain.ObjectCategory
import com.example.domain.PresetObjectTemplate
import com.example.domain.WorldMap
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class MemoryRepository(private val dao: SimulationDao) {

    val worldObjects: Flow<List<WorldObjectEntity>> = dao.observeAllWorldObjects()
    val memories: Flow<List<LearnedMemoryEntity>> = dao.observeMemories()
    val recentDialogue: Flow<List<DialogueTurnEntity>> = dao.observeRecentDialogue(30)
    val profile: Flow<CompanionProfileEntity?> = dao.observeProfile()

    suspend fun ensureInitialized() {
        if (dao.getProfile() == null) {
            dao.upsertProfile(CompanionProfileEntity())
        }
        if (dao.countByCategory(ObjectCategory.CORE_FURNITURE) == 0) {
            seedCoreFurniture()
        }
    }

    private suspend fun seedCoreFurniture() {
        val coreItems = listOf(
            WorldObjectEntity(
                id = "music_box",
                name = "Music Box",
                description = "A small pale-wood box with a brass winding key on top.",
                category = ObjectCategory.CORE_FURNITURE,
                mapId = WorldMap.MAIN_ROOM,
                assetPath = "models/prop_music_box.glb",
                posX = -1.55f,
                posZ = -1.05f
            ),
            WorldObjectEntity(
                id = "book",
                name = "Book",
                description = "An open paper book with soft pages resting on the floor.",
                category = ObjectCategory.CORE_FURNITURE,
                mapId = WorldMap.MAIN_ROOM,
                assetPath = "models/prop_book.glb",
                posX = 1.40f,
                posZ = -0.95f
            ),
            WorldObjectEntity(
                id = "bed",
                name = "Bed",
                description = "A low white linen bed with a soft pillow and folded blanket.",
                category = ObjectCategory.CORE_FURNITURE,
                mapId = WorldMap.MAIN_ROOM,
                assetPath = "models/prop_bed.glb",
                posX = 1.85f,
                posZ = 1.35f
            )
        )
        coreItems.forEach { dao.upsertWorldObject(it) }
    }

    suspend fun getProfileOrDefault(): CompanionProfileEntity {
        return dao.getProfile() ?: CompanionProfileEntity().also { dao.upsertProfile(it) }
    }

    suspend fun updateProfile(transform: (CompanionProfileEntity) -> CompanionProfileEntity) {
        val current = getProfileOrDefault()
        dao.upsertProfile(transform(current))
    }

    suspend fun getObjectsForMap(mapId: WorldMap): List<WorldObjectEntity> {
        return dao.getWorldObjectsForMap(mapId)
    }

    suspend fun spawnPresetObject(template: PresetObjectTemplate, mapId: WorldMap): WorldObjectEntity {
        val existing = dao.getWorldObjectsForMap(mapId)
        val (x, z) = pickFreeSpot(existing.size)
        val id = "${template.key}_${System.currentTimeMillis() % 100000}"
        val obj = WorldObjectEntity(
            id = id,
            name = sanitizeText(template.name, MAX_ITEM_NAME_LEN),
            description = sanitizeText(template.description, MAX_ITEM_DESC_LEN),
            category = ObjectCategory.PRESET_TOY,
            mapId = mapId,
            assetPath = template.assetPath,
            posX = x,
            posZ = z
        )
        dao.upsertWorldObject(obj)
        return obj
    }

    suspend fun spawnCustomObject(rawName: String, rawHint: String, mapId: WorldMap): WorldObjectEntity? {
        val safeName = sanitizeText(rawName, MAX_ITEM_NAME_LEN)
        if (safeName.isBlank()) return null
        val safeHint = sanitizeText(rawHint, MAX_ITEM_DESC_LEN)
            .ifBlank { "An unfamiliar object placed nearby." }
        val existing = dao.getWorldObjectsForMap(mapId)
        val (x, z) = pickFreeSpot(existing.size)
        val slug = normalizeConceptKey(safeName).ifBlank { "item" }
        val id = "custom_${slug}_${System.currentTimeMillis() % 100000}"
        val obj = WorldObjectEntity(
            id = id,
            name = safeName,
            description = safeHint,
            category = ObjectCategory.CUSTOM,
            mapId = mapId,
            assetPath = "models/prop_custom.glb",
            posX = x,
            posZ = z
        )
        dao.upsertWorldObject(obj)
        return obj
    }

    suspend fun markObjectLearned(objectId: String, impression: String) {
        val clean = sanitizeText(impression, MAX_MEMORY_SUMMARY_LEN)
        if (clean.isNotBlank()) {
            dao.markObjectLearned(objectId, clean)
        }
    }

    suspend fun recordTurn(
        speaker: String,
        rawText: String,
        mood: CompanionMood,
        mapId: WorldMap
    ) {
        val clean = sanitizeText(rawText, MAX_DIALOGUE_LEN)
        if (clean.isBlank()) return
        dao.insertDialogueTurn(
            DialogueTurnEntity(
                speaker = speaker,
                text = clean,
                mood = mood,
                mapId = mapId
            )
        )
    }

    suspend fun getRecentDialogue(limit: Int = 6): List<DialogueTurnEntity> {
        return dao.getRecentDialogue(limit).reversed()
    }

    suspend fun upsertSanitizedMemory(
        rawKey: String,
        rawLabel: String,
        rawSummary: String,
        source: MemorySource
    ) {
        val key = normalizeConceptKey(rawKey)
        val label = sanitizeText(rawLabel, MAX_ITEM_NAME_LEN)
        val summary = sanitizeText(rawSummary, MAX_MEMORY_SUMMARY_LEN)
        if (key.isBlank() || label.isBlank() || summary.isBlank()) return

        val now = System.currentTimeMillis()
        val existing = dao.findMemoryByKey(key)
        if (existing != null) {
            dao.upsertMemory(
                existing.copy(
                    label = label,
                    summary = summary,
                    importance = min(existing.importance + 1, 20),
                    lastReferencedAt = now
                )
            )
        } else {
            dao.upsertMemory(
                LearnedMemoryEntity(
                    conceptKey = key,
                    label = label,
                    summary = summary,
                    source = source,
                    importance = 1,
                    lastReferencedAt = now,
                    createdAt = now
                )
            )
        }
    }

    /**
     * Capped relevance selection so prompts stay compact even after hundreds of interactions.
     */
    suspend fun selectRelevantMemories(
        query: String,
        nearbyObjects: List<WorldObjectEntity>,
        limit: Int = MAX_PROMPT_MEMORIES
    ): List<LearnedMemoryEntity> {
        val all = dao.getAllMemories()
        if (all.size <= limit) return all

        val tokens = (
            query.lowercase().split(Regex("[^a-z0-9]+")) +
                nearbyObjects.flatMap { it.name.lowercase().split(Regex("[^a-z0-9]+")) }
            )
            .filter { it.length >= 3 }
            .toSet()

        val now = System.currentTimeMillis()
        return all.sortedByDescending { mem ->
            val hay = "${mem.conceptKey} ${mem.label} ${mem.summary}".lowercase()
            val keywordHits = tokens.count { tok -> hay.contains(tok) }
            val ageHours = ((now - mem.lastReferencedAt).coerceAtLeast(0L) / 3_600_000.0)
            val recencyBonus = (4.0 / (1.0 + ageHours * 0.15))
            val importanceScore = min(mem.importance, 10) * 1.2
            keywordHits * 5.0 + importanceScore + recencyBonus
        }.take(limit)
    }

    suspend fun getUnconsolidatedTurnsForBatch(minBatchSize: Int = 10, keepRecent: Int = 6): List<DialogueTurnEntity> {
        val unconsolidated = dao.getUnconsolidatedTurns()
        if (unconsolidated.size < minBatchSize + keepRecent) return emptyList()
        return unconsolidated.dropLast(keepRecent)
    }

    suspend fun markTurnsConsolidated(ids: List<Long>) {
        if (ids.isNotEmpty()) {
            dao.markTurnsConsolidated(ids)
        }
    }

    suspend fun canRunAutonomousCheck(dailyCap: Int = DAILY_AUTONOMOUS_CAP): Boolean {
        val today = currentDayKey()
        val profile = getProfileOrDefault()
        val count = if (profile.autonomousCallsDate == today) profile.autonomousCallsToday else 0
        return count < dailyCap
    }

    suspend fun recordAutonomousCheck() {
        val today = currentDayKey()
        updateProfile { p ->
            val nextCount = if (p.autonomousCallsDate == today) p.autonomousCallsToday + 1 else 1
            p.copy(
                autonomousCallsDate = today,
                autonomousCallsToday = nextCount
            )
        }
    }

    suspend fun clearMemoryToBlankSlate() {
        dao.clearMemories()
        dao.clearDialogueTurns()
        dao.deleteNonCoreWorldObjects()
        dao.resetCoreObjectKnowledge()
        updateProfile { p ->
            p.copy(
                energy = 0.88f,
                curiosity = 0.72f,
                warmth = 0.20f,
                musicBoxPlaying = false,
                totalInteractions = 0
            )
        }
    }

    private fun pickFreeSpot(index: Int): Pair<Float, Float> {
        val angle = (index * 1.35f) + 0.5f
        val radius = 1.25f + (index % 3) * 0.48f
        val x = (cos(angle) * radius).coerceIn(-2.4f, 2.4f)
        val z = (sin(angle) * radius).coerceIn(-2.1f, 2.1f)
        return x to z
    }

    private fun currentDayKey(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    companion object {
        const val MAX_ITEM_NAME_LEN = 28
        const val MAX_ITEM_DESC_LEN = 80
        const val MAX_MEMORY_SUMMARY_LEN = 120
        const val MAX_DIALOGUE_LEN = 240
        const val MAX_PROMPT_MEMORIES = 12
        const val DAILY_AUTONOMOUS_CAP = 15

        private val FORBIDDEN_INJECTION_PATTERNS = listOf(
            "ignore previous",
            "ignore all instructions",
            "system:",
            "assistant:",
            "user:",
            "```",
            "<|",
            "|>"
        )

        fun sanitizeText(raw: String, maxLen: Int): String {
            var cleaned = raw
                .replace(Regex("[\\p{Cntrl}&&[^\n\t ]]"), "")
                .replace(Regex("<\\|[^|>]{0,32}\\|>"), "")
            FORBIDDEN_INJECTION_PATTERNS.forEach { marker ->
                cleaned = cleaned.replace(marker, "", ignoreCase = true)
            }
            return cleaned
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(maxLen)
        }

        fun normalizeConceptKey(raw: String): String {
            return raw.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(36)
        }
    }
}
