package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.ProceduralSynthAudioEngine
import com.example.data.ai.CompanionAiRepository
import com.example.data.ai.CompanionBrainDecision
import com.example.data.glb.GlbValidatorAndStorage
import com.example.data.local.CompanionProfileEntity
import com.example.data.local.DialogueTurnEntity
import com.example.data.local.LearnedMemoryEntity
import com.example.data.local.MemoryRepository
import com.example.data.local.SimulationDatabase
import com.example.data.local.WorldObjectEntity
import com.example.domain.AiConnectionStatus
import com.example.domain.CompanionAction
import com.example.domain.CompanionMood
import com.example.domain.GlbImportResult
import com.example.domain.MemorySource
import com.example.domain.PresetObjectTemplate
import com.example.domain.WorldMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

data class SimulationUiState(
    val isReady: Boolean = false,
    val profile: CompanionProfileEntity = CompanionProfileEntity(),
    val allObjects: List<WorldObjectEntity> = emptyList(),
    val activeMapObjects: List<WorldObjectEntity> = emptyList(),
    val memories: List<LearnedMemoryEntity> = emptyList(),
    val recentDialogue: List<DialogueTurnEntity> = emptyList(),
    val companionX: Float = 0f,
    val companionZ: Float = 0.35f,
    val companionYawDeg: Float = 0f,
    val isWalking: Boolean = false,
    val isTalking: Boolean = false,
    val mood: CompanionMood = CompanionMood.CURIOUS,
    val action: CompanionAction = CompanionAction.IDLE,
    val activeTargetId: String? = null,
    val holdingObjectId: String? = null,
    val followCamera: Boolean = true,
    val subtitleFullText: String = "White... quiet.",
    val subtitleVisibleLength: Int = 15,
    val isThinking: Boolean = false,
    val aiStatus: AiConnectionStatus = AiConnectionStatus.Online,
    val customApiKey: String = "",
    val hasBuiltInApiKey: Boolean = false,
    val selectedModel: String = CompanionAiRepository.DEFAULT_PRIMARY_MODEL,
    val availableModels: List<String> = CompanionAiRepository.RECOMMENDED_MODELS,
    val isFetchingModels: Boolean = false,
    val aiConfigFeedback: String? = null,
    val glbFeedbackMessage: String? = null,
    val isImportingGlb: Boolean = false
)

class SimulationViewModel(application: Application) : AndroidViewModel(application) {

    private val db = SimulationDatabase.getInstance(application)
    private val memoryRepo = MemoryRepository(db.simulationDao())
    private val aiRepo = CompanionAiRepository(application)
    val audioEngine = ProceduralSynthAudioEngine()

    private val _uiState = MutableStateFlow(SimulationUiState())
    val uiState: StateFlow<SimulationUiState> = _uiState.asStateFlow()

    private val _headScreenOffset = MutableStateFlow<Offset?>(null)
    val headScreenOffset: StateFlow<Offset?> = _headScreenOffset.asStateFlow()

    private var targetX: Float = 0f
    private var targetZ: Float = 0.35f
    private var pendingArrivalAction: CompanionAction = CompanionAction.IDLE
    private var pendingArrivalTargetId: String? = null
    private var actionHoldSeconds: Float = 0f
    private var carrySecondsLeft: Float = 0f
    private var idleSeconds: Float = 0f
    private var autonomousCycleCounter: Int = 0

    private var typewriterJob: Job? = null

    init {
        audioEngine.start()
        viewModelScope.launch {
            memoryRepo.ensureInitialized()
            val prof = memoryRepo.getProfileOrDefault()
            syncAudioFromProfile(prof)
            _uiState.update {
                it.copy(
                    isReady = true,
                    profile = prof,
                    customApiKey = aiRepo.getCustomApiKey(),
                    hasBuiltInApiKey = aiRepo.hasBuiltInApiKey(),
                    selectedModel = aiRepo.getSelectedModel()
                )
            }
            observeDatabase()
            startSimulationTickLoop()
            revealSubtitle(
                if (prof.totalInteractions == 0) "Everything here is white and quiet."
                else "You're back.",
                CompanionMood.CURIOUS,
                playAudio = false
            )
        }
    }

    private fun observeDatabase() {
        viewModelScope.launch {
            combine(
                memoryRepo.profile,
                memoryRepo.worldObjects,
                memoryRepo.memories,
                memoryRepo.recentDialogue
            ) { profOpt, objects, memories, dialogue ->
                val prof = profOpt ?: CompanionProfileEntity()
                val mapObjects = objects.filter { it.mapId == prof.activeMap }
                QuadData(prof, objects, mapObjects, memories, dialogue)
            }.collect { data ->
                syncAudioFromProfile(data.prof)
                _uiState.update {
                    it.copy(
                        profile = data.prof,
                        allObjects = data.objects,
                        activeMapObjects = data.mapObjects,
                        memories = data.memories,
                        recentDialogue = data.dialogue
                    )
                }
            }
        }
    }

    private fun syncAudioFromProfile(profile: CompanionProfileEntity) {
        audioEngine.ambienceEnabled = profile.ambienceEnabled
        audioEngine.chirpsEnabled = profile.chirpsEnabled
        audioEngine.clicksEnabled = profile.clicksEnabled
        audioEngine.musicBoxPlaying = profile.musicBoxPlaying
        audioEngine.activeMap = profile.activeMap
    }

    /**
     * Deterministic 20Hz local simulation tick.
     * Lets her freely roam, pick up and carry portable objects, wind the music box,
     * read, sleep on the bed, and occasionally consult Gemini on her own initiative.
     */
    private fun startSimulationTickLoop() {
        viewModelScope.launch {
            val dt = 0.05f
            while (isActive) {
                delay(50L)
                val state = _uiState.value
                if (!state.isReady) continue

                // Countdown carrying duration if holding an item
                if (state.holdingObjectId != null) {
                    carrySecondsLeft -= dt
                    if (carrySecondsLeft <= 0f && !state.isWalking) {
                        placeHeldItemDown()
                    }
                }

                val dx = targetX - state.companionX
                val dz = targetZ - state.companionZ
                val dist = sqrt(dx * dx + dz * dz)

                if (dist > 0.08f) {
                    val speed = 1.25f * dt
                    val step = minOf(speed, dist)
                    val nx = state.companionX + (dx / dist) * step
                    val nz = state.companionZ + (dz / dist) * step
                    val desiredYaw = (atan2(dx, dz) * 180.0 / Math.PI).toFloat()
                    _uiState.update {
                        it.copy(
                            companionX = nx,
                            companionZ = nz,
                            companionYawDeg = desiredYaw,
                            isWalking = true
                        )
                    }
                    idleSeconds = 0f
                } else if (state.isWalking) {
                    val arrivedAction = pendingArrivalAction
                    val arrivedTarget = pendingArrivalTargetId
                    val targetObj = state.activeMapObjects.firstOrNull { it.id == arrivedTarget }

                    var pickedId = state.holdingObjectId
                    if (arrivedAction == CompanionAction.INSPECT_ITEM &&
                        targetObj != null &&
                        isPortable(targetObj.id)
                    ) {
                        pickedId = targetObj.id
                        carrySecondsLeft = 14f
                    } else if (arrivedAction == CompanionAction.SLEEP_ON_BED && pickedId != null) {
                        placeHeldItemDown()
                        pickedId = null
                    }

                    actionHoldSeconds = when (arrivedAction) {
                        CompanionAction.USE_MUSIC_BOX -> 12f
                        CompanionAction.READ_BOOK -> 10f
                        CompanionAction.SLEEP_ON_BED -> 14f
                        CompanionAction.INSPECT_ITEM -> 4.5f
                        else -> 0f
                    }
                    val moodAfterArrival = when (arrivedAction) {
                        CompanionAction.USE_MUSIC_BOX -> CompanionMood.HAPPY
                        CompanionAction.READ_BOOK -> CompanionMood.CURIOUS
                        CompanionAction.SLEEP_ON_BED -> CompanionMood.SLEEPY
                        CompanionAction.INSPECT_ITEM -> CompanionMood.CURIOUS
                        else -> state.mood
                    }
                    _uiState.update {
                        it.copy(
                            isWalking = false,
                            action = arrivedAction,
                            activeTargetId = arrivedTarget,
                            holdingObjectId = pickedId,
                            mood = moodAfterArrival
                        )
                    }
                    if (arrivedAction == CompanionAction.USE_MUSIC_BOX) {
                        setMusicBoxPlaying(true)
                    } else if (state.profile.musicBoxPlaying && arrivedAction == CompanionAction.SLEEP_ON_BED) {
                        setMusicBoxPlaying(false)
                    }
                } else if (actionHoldSeconds > 0f) {
                    actionHoldSeconds -= dt
                    if (state.action == CompanionAction.SLEEP_ON_BED) {
                        adjustProfileVitals(energyDelta = 0.002f, curiosityDelta = 0f)
                    } else if (state.action == CompanionAction.READ_BOOK) {
                        adjustProfileVitals(energyDelta = -0.0005f, curiosityDelta = 0.002f)
                    }
                    if (actionHoldSeconds <= 0f) {
                        if (state.action == CompanionAction.USE_MUSIC_BOX) {
                            setMusicBoxPlaying(false)
                        }
                        _uiState.update {
                            it.copy(
                                action = CompanionAction.IDLE,
                                activeTargetId = null,
                                mood = CompanionMood.NEUTRAL
                            )
                        }
                    }
                } else if (!state.isThinking && !state.isTalking) {
                    idleSeconds += dt
                    if (idleSeconds >= 10f) {
                        idleSeconds = 0f
                        runFreeRoamingStep()
                    }
                }
            }
        }
    }

    private fun isPortable(objectId: String): Boolean {
        return objectId != "bed" && objectId != "music_box"
    }

    private fun placeHeldItemDown() {
        val state = _uiState.value
        val heldId = state.holdingObjectId ?: return
        val yawRad = state.companionYawDeg * (Math.PI.toFloat() / 180f)
        val dropX = (state.companionX + sin(yawRad) * 0.42f).coerceIn(-2.5f, 2.5f)
        val dropZ = (state.companionZ + cos(yawRad) * 0.42f).coerceIn(-2.3f, 2.3f)
        _uiState.update { it.copy(holdingObjectId = null) }
        viewModelScope.launch {
            val obj = state.allObjects.firstOrNull { it.id == heldId } ?: return@launch
            db.simulationDao().upsertWorldObject(obj.copy(posX = dropX, posZ = dropZ))
        }
    }

    private fun runFreeRoamingStep() {
        val state = _uiState.value
        val objects = state.activeMapObjects
        autonomousCycleCounter++

        // Occasional AI imagination check (1 in 3 idle cycles, capped daily)
        if (autonomousCycleCounter % 3 == 0) {
            viewModelScope.launch {
                if (memoryRepo.canRunAutonomousCheck()) {
                    memoryRepo.recordAutonomousCheck()
                    triggerAiTurn(
                        triggerDescription = "You are roaming freely on your own. Follow whatever catches your mood—pick something up, wander, rest, or share one quiet thought.",
                        userMessage = null
                    )
                    return@launch
                } else {
                    performLocalFreeBehavior(state, objects)
                }
            }
            return
        }
        performLocalFreeBehavior(state, objects)
    }

    private fun performLocalFreeBehavior(state: SimulationUiState, objects: List<WorldObjectEntity>) {
        if (objects.isNotEmpty()) {
            val roll = Random.nextFloat()
            when {
                state.profile.energy < 0.35f && state.profile.activeMap == WorldMap.MAIN_ROOM -> {
                    objects.firstOrNull { it.id == "bed" }?.let { bed ->
                        steerToObject(bed, CompanionAction.SLEEP_ON_BED)
                        return
                    }
                }
                roll < 0.20f && state.profile.activeMap == WorldMap.MAIN_ROOM -> {
                    objects.firstOrNull { it.id == "music_box" }?.let { mb ->
                        steerToObject(mb, CompanionAction.USE_MUSIC_BOX)
                        return
                    }
                }
                roll < 0.38f && state.profile.activeMap == WorldMap.MAIN_ROOM -> {
                    objects.firstOrNull { it.id == "book" }?.let { bk ->
                        steerToObject(bk, CompanionAction.READ_BOOK)
                        return
                    }
                }
                roll < 0.65f -> {
                    val portable = objects.filter { isPortable(it.id) && it.id != state.holdingObjectId }
                    if (portable.isNotEmpty()) {
                        steerToObject(portable.random(), CompanionAction.INSPECT_ITEM)
                        return
                    }
                }
            }
        }
        // Free wandering (even while holding an item!)
        val angle = Random.nextFloat() * (2f * Math.PI.toFloat())
        val r = 0.7f + Random.nextFloat() * 1.6f
        targetX = (cos(angle) * r).coerceIn(-2.4f, 2.4f)
        targetZ = (sin(angle) * r).coerceIn(-2.2f, 2.2f)
        pendingArrivalAction = CompanionAction.IDLE
        pendingArrivalTargetId = null
        _uiState.update { it.copy(action = CompanionAction.WANDER, isWalking = true) }
    }

    fun sendUserMessage(rawInput: String) {
        val clean = MemoryRepository.sanitizeText(rawInput, MemoryRepository.MAX_DIALOGUE_LEN)
        if (clean.isBlank() || _uiState.value.isThinking) return

        targetX = _uiState.value.companionX
        targetZ = _uiState.value.companionZ
        _uiState.update {
            it.copy(
                companionYawDeg = 12f,
                isWalking = false,
                mood = CompanionMood.CURIOUS
            )
        }

        viewModelScope.launch {
            memoryRepo.recordTurn(
                speaker = "USER",
                rawText = clean,
                mood = CompanionMood.NEUTRAL,
                mapId = _uiState.value.profile.activeMap
            )
            triggerAiTurn(
                triggerDescription = "User spoke to you.",
                userMessage = clean
            )
            consolidateIfNeeded()
        }
    }

    /**
     * Spawns a preset item into the world WITHOUT forcing her to stop roaming or interact with it.
     */
    fun spawnPresetItem(template: PresetObjectTemplate) {
        viewModelScope.launch {
            memoryRepo.spawnPresetObject(template, _uiState.value.profile.activeMap)
            audioEngine.playBellChime()
        }
    }

    /**
     * Spawns a custom named item into the world WITHOUT forcing her to stop roaming or interact with it.
     */
    fun spawnCustomItem(rawName: String, rawHint: String) {
        viewModelScope.launch {
            val spawned = memoryRepo.spawnCustomObject(rawName, rawHint, _uiState.value.profile.activeMap)
            if (spawned != null) {
                audioEngine.playBellChime()
            }
        }
    }

    fun onPropTapped(objectId: String) {
        val obj = _uiState.value.activeMapObjects.firstOrNull { it.id == objectId } ?: return
        idleSeconds = 0f
        when (obj.id) {
            "music_box" -> {
                steerToObject(obj, CompanionAction.USE_MUSIC_BOX)
                viewModelScope.launch {
                    val nowPlaying = !_uiState.value.profile.musicBoxPlaying
                    setMusicBoxPlaying(nowPlaying)
                    if (nowPlaying) {
                        revealSubtitle("Soft notes...", CompanionMood.HAPPY, playAudio = true)
                    } else {
                        revealSubtitle("Quiet again.", CompanionMood.NEUTRAL, playAudio = true)
                    }
                }
            }
            "book" -> {
                steerToObject(obj, CompanionAction.READ_BOOK)
                revealSubtitle("Let me read for a bit.", CompanionMood.CURIOUS, playAudio = true)
            }
            "bed" -> {
                steerToObject(obj, CompanionAction.SLEEP_ON_BED)
                revealSubtitle("Time to lie down.", CompanionMood.SLEEPY, playAudio = true)
            }
            else -> {
                steerToObject(obj, CompanionAction.INSPECT_ITEM)
            }
        }
    }

    fun setFollowCamera(follow: Boolean) {
        _uiState.update { it.copy(followCamera = follow) }
    }

    fun switchMap(targetMap: WorldMap) {
        if (_uiState.value.profile.activeMap == targetMap) return
        placeHeldItemDown()
        viewModelScope.launch {
            memoryRepo.updateProfile {
                it.copy(
                    activeMap = targetMap,
                    musicBoxPlaying = if (targetMap == WorldMap.EMPTY_WHITE_LAND) false else it.musicBoxPlaying
                )
            }
            targetX = 0f
            targetZ = 0.25f
            pendingArrivalAction = CompanionAction.IDLE
            pendingArrivalTargetId = null
            actionHoldSeconds = 0f
            _uiState.update {
                it.copy(
                    companionX = 0f,
                    companionZ = 0.25f,
                    companionYawDeg = 0f,
                    isWalking = false,
                    holdingObjectId = null,
                    action = CompanionAction.IDLE,
                    activeTargetId = null
                )
            }
            val desc = if (targetMap == WorldMap.EMPTY_WHITE_LAND) {
                "You are now standing in an empty flat white land with no furniture and hushed silence."
            } else {
                "You returned to the Main Room with your music box, book, bed, and gentle ambient hum."
            }
            triggerAiTurn(triggerDescription = desc, userMessage = null)
        }
    }

    fun toggleAmbience(enabled: Boolean) {
        viewModelScope.launch { memoryRepo.updateProfile { it.copy(ambienceEnabled = enabled) } }
    }

    fun toggleChirps(enabled: Boolean) {
        viewModelScope.launch { memoryRepo.updateProfile { it.copy(chirpsEnabled = enabled) } }
    }

    fun toggleClicks(enabled: Boolean) {
        viewModelScope.launch { memoryRepo.updateProfile { it.copy(clicksEnabled = enabled) } }
    }

    fun toggleMusicBoxManual() {
        viewModelScope.launch {
            val next = !_uiState.value.profile.musicBoxPlaying
            setMusicBoxPlaying(next)
            if (next) {
                _uiState.value.activeMapObjects.firstOrNull { it.id == "music_box" }?.let {
                    steerToObject(it, CompanionAction.USE_MUSIC_BOX)
                }
            }
        }
    }

    fun importGlbModel(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingGlb = true, glbFeedbackMessage = null) }
            val result = withContext(Dispatchers.IO) {
                GlbValidatorAndStorage.importAndValidate(getApplication(), uri)
            }
            when (result) {
                is GlbImportResult.Success -> {
                    val summaryText = GlbValidatorAndStorage.formatSummary(result.summary)
                    memoryRepo.updateProfile {
                        it.copy(importedGlbPath = result.filePath, importedGlbSummary = summaryText)
                    }
                    _uiState.update {
                        it.copy(isImportingGlb = false, glbFeedbackMessage = "Model loaded: $summaryText")
                    }
                    revealSubtitle("I feel a little different now.", CompanionMood.EXCITED, playAudio = true)
                }
                is GlbImportResult.Rejected -> {
                    _uiState.update {
                        it.copy(isImportingGlb = false, glbFeedbackMessage = result.reason)
                    }
                }
            }
        }
    }

    fun resetToDefaultModel() {
        viewModelScope.launch {
            memoryRepo.updateProfile { it.copy(importedGlbPath = null, importedGlbSummary = null) }
            _uiState.update { it.copy(glbFeedbackMessage = "Restored built-in rigged model.") }
        }
    }

    fun clearGlbFeedback() {
        _uiState.update { it.copy(glbFeedbackMessage = null) }
    }

    fun saveAiConfig(rawKey: String, rawModel: String) {
        aiRepo.saveCustomApiKey(rawKey)
        aiRepo.saveSelectedModel(rawModel)
        val savedKey = aiRepo.getCustomApiKey()
        val savedModel = aiRepo.getSelectedModel()
        _uiState.update { state ->
            state.copy(
                customApiKey = savedKey,
                selectedModel = savedModel,
                availableModels = (listOf(savedModel) + state.availableModels).distinct(),
                aiStatus = AiConnectionStatus.Online,
                aiConfigFeedback = if (savedKey.isNotBlank()) {
                    "Saved custom key & model ($savedModel)."
                } else {
                    "Saved model ($savedModel)."
                }
            )
        }
    }

    fun clearCustomApiKey() {
        aiRepo.saveCustomApiKey("")
        _uiState.update {
            it.copy(
                customApiKey = "",
                aiConfigFeedback = "Cleared custom API key."
            )
        }
    }

    fun fetchModelsFromApi(overrideKey: String?) {
        viewModelScope.launch {
            _uiState.update { it.copy(isFetchingModels = true, aiConfigFeedback = null) }
            val result = aiRepo.fetchAvailableModels(overrideKey)
            result.fold(
                onSuccess = { models ->
                    _uiState.update {
                        it.copy(
                            isFetchingModels = false,
                            availableModels = models,
                            aiConfigFeedback = "Loaded ${models.size} available models."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isFetchingModels = false,
                            aiConfigFeedback = err.localizedMessage ?: "Failed to fetch models."
                        )
                    }
                }
            )
        }
    }

    fun clearAiConfigFeedback() {
        _uiState.update { it.copy(aiConfigFeedback = null) }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            memoryRepo.clearMemoryToBlankSlate()
            targetX = 0f
            targetZ = 0.35f
            _uiState.update {
                it.copy(
                    companionX = 0f,
                    companionZ = 0.35f,
                    companionYawDeg = 0f,
                    isWalking = false,
                    holdingObjectId = null,
                    action = CompanionAction.IDLE,
                    activeTargetId = null,
                    aiStatus = AiConnectionStatus.Online
                )
            }
            revealSubtitle("Everything feels blank and quiet again.", CompanionMood.CURIOUS, playAudio = true)
        }
    }

    fun updateHeadProjection(offset: Offset?) {
        _headScreenOffset.value = offset
    }

    private suspend fun triggerAiTurn(
        triggerDescription: String,
        userMessage: String?
    ) {
        _uiState.update { it.copy(isThinking = true) }
        val state = _uiState.value
        val activeMap = state.profile.activeMap
        val objects = memoryRepo.getObjectsForMap(activeMap)
        val queryText = userMessage ?: triggerDescription
        val memories = memoryRepo.selectRelevantMemories(queryText, objects)
        val recent = memoryRepo.getRecentDialogue(limit = 6)

        val decision: CompanionBrainDecision = aiRepo.respondToInteraction(
            triggerDescription = triggerDescription,
            userMessage = userMessage,
            activeMap = activeMap,
            nearbyObjects = objects,
            relevantMemories = memories,
            recentTurns = recent,
            energy = state.profile.energy,
            warmth = state.profile.warmth
        )

        _uiState.update {
            it.copy(
                isThinking = false,
                aiStatus = decision.status
            )
        }

        memoryRepo.recordTurn(
            speaker = "AI",
            rawText = decision.replyText,
            mood = decision.mood,
            mapId = activeMap
        )

        decision.newMemories.forEach { (key, label, summary) ->
            memoryRepo.upsertSanitizedMemory(
                rawKey = key,
                rawLabel = label,
                rawSummary = summary,
                source = MemorySource.CONVERSATION
            )
        }

        memoryRepo.updateProfile {
            it.copy(
                totalInteractions = it.totalInteractions + 1,
                warmth = (it.warmth + 0.03f).coerceAtMost(1f)
            )
        }

        applyWhitelistedAction(decision.action, decision.targetObjectId, objects)
        revealSubtitle(decision.replyText, decision.mood, playAudio = true)
    }

    private suspend fun consolidateIfNeeded() {
        val batch = memoryRepo.getUnconsolidatedTurnsForBatch(minBatchSize = 10, keepRecent = 6)
        if (batch.isEmpty()) return
        val concept = aiRepo.consolidateTurnsToConcept(batch)
        if (concept != null) {
            memoryRepo.upsertSanitizedMemory(
                rawKey = concept.first,
                rawLabel = concept.second,
                rawSummary = concept.third,
                source = MemorySource.CONSOLIDATION
            )
        }
        memoryRepo.markTurnsConsolidated(batch.map { it.id })
    }

    private fun applyWhitelistedAction(
        action: CompanionAction,
        targetObjectId: String?,
        objects: List<WorldObjectEntity>
    ) {
        when (action) {
            CompanionAction.USE_MUSIC_BOX,
            CompanionAction.READ_BOOK,
            CompanionAction.SLEEP_ON_BED,
            CompanionAction.INSPECT_ITEM -> {
                val obj = objects.firstOrNull { it.id == targetObjectId }
                if (obj != null) {
                    steerToObject(obj, action)
                }
            }
            CompanionAction.WANDER -> {
                val angle = Random.nextFloat() * (2f * Math.PI.toFloat())
                targetX = (cos(angle) * 1.4f).coerceIn(-2.4f, 2.4f)
                targetZ = (sin(angle) * 1.4f).coerceIn(-2.2f, 2.2f)
                pendingArrivalAction = CompanionAction.IDLE
                pendingArrivalTargetId = null
                _uiState.update { it.copy(action = CompanionAction.WANDER, isWalking = true) }
            }
            CompanionAction.IDLE -> Unit
        }
    }

    private fun steerToObject(obj: WorldObjectEntity, actionOnArrival: CompanionAction) {
        val offsetZ = if (obj.id == "bed") 0.85f else 0.48f
        targetX = obj.posX
        targetZ = (obj.posZ + offsetZ).coerceIn(-2.5f, 2.5f)
        pendingArrivalAction = actionOnArrival
        pendingArrivalTargetId = obj.id
        actionHoldSeconds = 0f
        _uiState.update { it.copy(action = CompanionAction.WANDER, isWalking = true) }
    }

    private suspend fun setMusicBoxPlaying(playing: Boolean) {
        memoryRepo.updateProfile { it.copy(musicBoxPlaying = playing) }
    }

    private fun adjustProfileVitals(energyDelta: Float, curiosityDelta: Float) {
        viewModelScope.launch {
            memoryRepo.updateProfile {
                it.copy(
                    energy = (it.energy + energyDelta).coerceIn(0.1f, 1f),
                    curiosity = (it.curiosity + curiosityDelta).coerceIn(0.1f, 1f)
                )
            }
        }
    }

    private fun revealSubtitle(text: String, mood: CompanionMood, playAudio: Boolean) {
        typewriterJob?.cancel()
        typewriterJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    mood = mood,
                    subtitleFullText = text,
                    subtitleVisibleLength = 0,
                    isTalking = true
                )
            }
            for (i in 1..text.length) {
                val ch = text[i - 1]
                _uiState.update { it.copy(subtitleVisibleLength = i) }
                if (playAudio && !ch.isWhitespace()) {
                    audioEngine.playTextClick()
                    if (i % 3 == 1) {
                        audioEngine.playVoiceChirp(mood, ch)
                    }
                }
                val pauseMs = when (ch) {
                    '.', '?', '!' -> 95L
                    ',' -> 55L
                    else -> 28L
                }
                delay(pauseMs)
            }
            _uiState.update { it.copy(isTalking = false) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioEngine.release()
    }

    private data class QuadData(
        val prof: CompanionProfileEntity,
        val objects: List<WorldObjectEntity>,
        val mapObjects: List<WorldObjectEntity>,
        val memories: List<LearnedMemoryEntity>,
        val dialogue: List<DialogueTurnEntity>
    )
}
