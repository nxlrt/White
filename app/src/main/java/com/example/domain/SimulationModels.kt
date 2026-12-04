package com.example.domain

enum class WorldMap(val displayName: String, val subtitle: String) {
    MAIN_ROOM("Main Room", "Music box, book, bed & gentle ambience"),
    EMPTY_WHITE_LAND("White Expanse", "Empty flat white land & stillness")
}

enum class CompanionMood(val glyph: String, val label: String) {
    NEUTRAL("· ·", "Calm"),
    CURIOUS("?", "Curious"),
    HAPPY("♪", "Happy"),
    EXCITED("✦", "Excited"),
    CONFUSED("? ?", "Puzzled"),
    SLEEPY("zZ", "Sleepy"),
    SHY("♡", "Shy"),
    SAD("...", "Quiet")
}

enum class CompanionAction {
    IDLE,
    WANDER,
    USE_MUSIC_BOX,
    READ_BOOK,
    SLEEP_ON_BED,
    INSPECT_ITEM
}

enum class ObjectCategory {
    CORE_FURNITURE,
    PRESET_TOY,
    CUSTOM
}

enum class MemorySource {
    CONVERSATION,
    GIFT,
    CONSOLIDATION
}

data class PresetObjectTemplate(
    val key: String,
    val name: String,
    val description: String,
    val assetPath: String
)

object PresetCatalog {
    val presets: List<PresetObjectTemplate> = listOf(
        PresetObjectTemplate(
            key = "apple",
            name = "Apple",
            description = "A small smooth red sphere with a short stem.",
            assetPath = "models/prop_apple.glb"
        ),
        PresetObjectTemplate(
            key = "lantern",
            name = "Paper Lantern",
            description = "A pale paper lantern giving off a soft warm glow.",
            assetPath = "models/prop_lantern.glb"
        ),
        PresetObjectTemplate(
            key = "bear",
            name = "Plush Bear",
            description = "A small soft stuffed bear resting upright.",
            assetPath = "models/prop_bear.glb"
        ),
        PresetObjectTemplate(
            key = "sprout",
            name = "Potted Sprout",
            description = "Two tiny green leaves rising from a white pot.",
            assetPath = "models/prop_sprout.glb"
        ),
        PresetObjectTemplate(
            key = "bell",
            name = "Silver Bell",
            description = "A small shiny silver bell.",
            assetPath = "models/prop_bell.glb"
        ),
        PresetObjectTemplate(
            key = "sketchbook",
            name = "Sketchbook",
            description = "Blank white pages beside a dark pencil.",
            assetPath = "models/prop_sketchbook.glb"
        )
    )
}

sealed interface AiConnectionStatus {
    data object Online : AiConnectionStatus
    data object Offline : AiConnectionStatus
    data object QuotaLimited : AiConnectionStatus
    data class Error(val message: String) : AiConnectionStatus
}

data class GlbInspectionSummary(
    val fileSizeBytes: Long,
    val triangleCount: Int,
    val maxTextureDimension: Int,
    val estimatedTextureBytes: Long,
    val hasNamedChibiNodes: Boolean
)

sealed interface GlbImportResult {
    data class Success(
        val filePath: String,
        val summary: GlbInspectionSummary
    ) : GlbImportResult

    data class Rejected(val reason: String) : GlbImportResult
}
