package com.example.ui

import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.AiConnectionStatus
import com.example.domain.CompanionMood
import com.example.domain.WorldMap
import com.example.ui.components.MindMemorySheet
import com.example.ui.components.SpawnObjectSheet
import com.example.ui.components.SettingsAndModelSheet
import com.example.ui.scene.WhiteVoidSceneController
import kotlin.math.roundToInt

@Composable
fun WhiteVoidScreen(
    viewModel: SimulationViewModel
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val headOffset by viewModel.headScreenOffset.collectAsStateWithLifecycle()

    var showSpawnSheet by remember { mutableStateOf(false) }
    var showMindSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var draftMessage by remember { mutableStateOf("") }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val glbPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importGlbModel(uri)
        }
    }

    val sceneController = remember {
        WhiteVoidSceneController(
            context = context,
            onPropTapped = { viewModel.onPropTapped(it) },
            onFollowModeChanged = { viewModel.setFollowCamera(it) },
            onHeadScreenProjected = { viewModel.updateHeadProjection(it) }
        )
    }

    // Push live simulation state into the 3D renderer
    sceneController.companionX = state.companionX
    sceneController.companionZ = state.companionZ
    sceneController.companionYawDeg = state.companionYawDeg
    sceneController.isWalking = state.isWalking
    sceneController.isTalking = state.isTalking
    sceneController.mood = state.mood
    sceneController.action = state.action
    sceneController.holdingObjectId = state.holdingObjectId
    sceneController.followChibi = state.followCamera

    LaunchedEffect(state.activeMapObjects, state.profile.activeMap) {
        sceneController.syncWorldObjects(state.activeMapObjects, state.profile.activeMap)
    }

    LaunchedEffect(state.profile.importedGlbPath) {
        sceneController.loadCharacter(state.profile.importedGlbPath)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    sceneController.start()
                    viewModel.audioEngine.setPaused(false)
                }
                Lifecycle.Event.ON_PAUSE -> {
                    sceneController.stop()
                    viewModel.audioEngine.setPaused(true)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sceneController.destroy()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val density = LocalDensity.current
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }

        // 1. Full-bleed pure white 3D simulation canvas
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    sceneController.attachSurfaceView(this)
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // 2. World-projected floating subtitle above her head
        HeadSubtitleOverlay(
            headOffset = headOffset,
            maxWidthPx = maxWidthPx,
            maxHeightPx = maxHeightPx,
            mood = state.mood,
            visibleText = state.subtitleFullText.take(state.subtitleVisibleLength),
            isThinking = state.isThinking
        )

        // 3. Minimal floating top HUD (Map Switcher + Follow + Mind + Spawn + Settings)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .align(Alignment.CenterHorizontally),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val nextMap = if (state.profile.activeMap == WorldMap.MAIN_ROOM) {
                    WorldMap.EMPTY_WHITE_LAND
                } else {
                    WorldMap.MAIN_ROOM
                }

                Surface(
                    onClick = { viewModel.switchMap(nextMap) },
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(end = 8.dp)
                        .heightIn(min = 48.dp)
                        .testTag("map_switcher_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Landscape,
                            contentDescription = stringResource(R.string.cd_switch_map),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = state.profile.activeMap.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (nextMap == WorldMap.MAIN_ROOM) "To Room" else "To Void",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HudCircleButton(
                        icon = Icons.Outlined.CenterFocusStrong,
                        badge = null,
                        active = state.followCamera,
                        contentDescription = stringResource(R.string.cd_toggle_camera_follow),
                        testTag = "camera_follow_button",
                        onClick = {
                            if (state.followCamera) {
                                viewModel.setFollowCamera(false)
                            } else {
                                sceneController.recenterOnCharacter()
                                viewModel.setFollowCamera(true)
                            }
                        }
                    )
                    HudCircleButton(
                        icon = Icons.Outlined.Psychology,
                        badge = state.memories.size.takeIf { it > 0 }?.toString(),
                        contentDescription = stringResource(R.string.cd_open_mind),
                        testTag = "open_mind_button",
                        onClick = { showMindSheet = true }
                    )
                    HudCircleButton(
                        icon = Icons.Outlined.AddBox,
                        badge = null,
                        contentDescription = stringResource(R.string.cd_open_spawn),
                        testTag = "open_spawn_button",
                        onClick = { showSpawnSheet = true }
                    )
                    HudCircleButton(
                        icon = Icons.Outlined.Tune,
                        badge = null,
                        contentDescription = stringResource(R.string.cd_open_settings),
                        testTag = "open_settings_button",
                        onClick = { showSettingsSheet = true }
                    )
                }
            }

            // Transparent AI connection / offline / error chip
            val statusText: String? = when (val s = state.aiStatus) {
                AiConnectionStatus.Online -> null
                AiConnectionStatus.Offline -> "Offline mode — local simulation active"
                AiConnectionStatus.QuotaLimited -> "AI quota busy — using quiet local reactions"
                is AiConnectionStatus.Error -> s.message
            }
            if (statusText != null) {
                val isError = state.aiStatus is AiConnectionStatus.Error
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isError) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isError) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 4. Non-intrusive bottom conversation pill + collapsible recent turns
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedVisibility(
                visible = showHistory && state.recentDialogue.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(state.recentDialogue.takeLast(10), key = { it.id }) { turn ->
                            val prefix = if (turn.speaker == "USER") "You" else "Her"
                            Text(
                                text = "$prefix: ${turn.text}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (turn.speaker == "USER") {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { showHistory = !showHistory },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("toggle_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = stringResource(R.string.cd_toggle_history),
                            tint = if (showHistory) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (draftMessage.isEmpty()) {
                            Text(
                                text = stringResource(R.string.hint_say_something),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = draftMessage,
                            onValueChange = { if (it.length <= 200) draftMessage = it },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (draftMessage.isNotBlank() && !state.isThinking) {
                                        viewModel.sendUserMessage(draftMessage)
                                        draftMessage = ""
                                    }
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_message_input")
                        )
                    }

                    IconButton(
                        onClick = {
                            if (draftMessage.isNotBlank() && !state.isThinking) {
                                viewModel.sendUserMessage(draftMessage)
                                draftMessage = ""
                            }
                        },
                        enabled = draftMessage.isNotBlank() && !state.isThinking,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("send_message_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.cd_send_message),
                            tint = if (draftMessage.isNotBlank() && !state.isThinking) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    if (showSpawnSheet) {
        SpawnObjectSheet(
            activeMap = state.profile.activeMap,
            musicBoxPlaying = state.profile.musicBoxPlaying,
            onDismiss = { showSpawnSheet = false },
            onSpawnPreset = { viewModel.spawnPresetItem(it) },
            onSpawnCustom = { name, hint -> viewModel.spawnCustomItem(name, hint) },
            onUseCoreProp = { viewModel.onPropTapped(it) }
        )
    }

    if (showMindSheet) {
        MindMemorySheet(
            profile = state.profile,
            memories = state.memories,
            onDismiss = { showMindSheet = false },
            onClearMemoryConfirmed = { viewModel.clearAllMemories() }
        )
    }

    if (showSettingsSheet) {
        SettingsAndModelSheet(
            profile = state.profile,
            customApiKey = state.customApiKey,
            hasBuiltInApiKey = state.hasBuiltInApiKey,
            selectedModel = state.selectedModel,
            availableModels = state.availableModels,
            isFetchingModels = state.isFetchingModels,
            aiConfigFeedback = state.aiConfigFeedback,
            isImportingGlb = state.isImportingGlb,
            glbFeedback = state.glbFeedbackMessage,
            onDismiss = {
                viewModel.clearGlbFeedback()
                viewModel.clearAiConfigFeedback()
                showSettingsSheet = false
            },
            onToggleAmbience = { viewModel.toggleAmbience(it) },
            onToggleChirps = { viewModel.toggleChirps(it) },
            onToggleClicks = { viewModel.toggleClicks(it) },
            onToggleMusicBox = { viewModel.toggleMusicBoxManual() },
            onSaveAiConfig = { key, model -> viewModel.saveAiConfig(key, model) },
            onClearCustomApiKey = { viewModel.clearCustomApiKey() },
            onFetchModels = { key -> viewModel.fetchModelsFromApi(key) },
            onPickGlbClick = {
                glbPicker.launch(arrayOf("model/gltf-binary", "application/octet-stream", "*/*"))
            },
            onRestoreDefaultGlb = { viewModel.resetToDefaultModel() }
        )
    }
}

@Composable
private fun HeadSubtitleOverlay(
    headOffset: Offset?,
    maxWidthPx: Float,
    maxHeightPx: Float,
    mood: CompanionMood,
    visibleText: String,
    isThinking: Boolean
) {
    val display = if (isThinking) "..." else visibleText
    if (display.isBlank()) return

    var bubbleSize by remember { mutableStateOf(IntSize(220, 60)) }
    val density = LocalDensity.current
    val marginPx = with(density) { 16.dp.toPx() }
    val topSafePx = with(density) { 96.dp.toPx() }
    val bottomSafePx = with(density) { 130.dp.toPx() }
    val headLiftPx = with(density) { 26.dp.toPx() }

    val anchorX = headOffset?.x ?: (maxWidthPx * 0.5f)
    val anchorY = headOffset?.y ?: (maxHeightPx * 0.36f)

    val xPos = (anchorX - bubbleSize.width * 0.5f)
        .coerceIn(marginPx, (maxWidthPx - bubbleSize.width - marginPx).coerceAtLeast(marginPx))
    val yPos = (anchorY - bubbleSize.height - headLiftPx)
        .coerceIn(topSafePx, (maxHeightPx - bubbleSize.height - bottomSafePx).coerceAtLeast(topSafePx))

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .offset { IntOffset(xPos.roundToInt(), yPos.roundToInt()) }
            .onSizeChanged { bubbleSize = it }
            .widthIn(max = 270.dp)
            .testTag("head_subtitle_bubble")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = mood.glyph,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = display,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Start
            )
        }
    }
}

@Composable
private fun HudCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badge: String?,
    contentDescription: String,
    testTag: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
        },
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .size(48.dp)
            .testTag(testTag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(20.dp)
            )
            if (badge != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.dp)
                    )
                }
            }
        }
    }
}
