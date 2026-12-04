package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bed
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.CompanionProfileEntity
import com.example.data.local.LearnedMemoryEntity
import com.example.data.local.MemoryRepository
import com.example.domain.PresetCatalog
import com.example.domain.PresetObjectTemplate
import com.example.domain.WorldMap

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SpawnObjectSheet(
    activeMap: WorldMap,
    musicBoxPlaying: Boolean,
    onDismiss: () -> Unit,
    onSpawnPreset: (PresetObjectTemplate) -> Unit,
    onSpawnCustom: (String, String) -> Unit,
    onUseCoreProp: (String) -> Unit
) {
    var customName by remember { mutableStateOf("") }
    var customHint by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Spawn Object",
                style = MaterialTheme.typography.titleMedium
            )

            if (activeMap == WorldMap.MAIN_ROOM) {
                Text(
                    text = "ROOM OBJECTS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RoomShortcutChip(
                        label = if (musicBoxPlaying) "Stop Music" else "Music Box",
                        icon = Icons.Outlined.MusicNote,
                        modifier = Modifier.weight(1f).testTag("prop_shortcut_music_box"),
                        onClick = {
                            onUseCoreProp("music_box")
                            onDismiss()
                        }
                    )
                    RoomShortcutChip(
                        label = "Read Book",
                        icon = Icons.Outlined.MenuBook,
                        modifier = Modifier.weight(1f).testTag("prop_shortcut_book"),
                        onClick = {
                            onUseCoreProp("book")
                            onDismiss()
                        }
                    )
                    RoomShortcutChip(
                        label = "Rest Bed",
                        icon = Icons.Outlined.Bed,
                        modifier = Modifier.weight(1f).testTag("prop_shortcut_bed"),
                        onClick = {
                            onUseCoreProp("bed")
                            onDismiss()
                        }
                    )
                }
            }

            Text(
                text = "PRESET ITEMS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PresetCatalog.presets.forEach { preset ->
                    OutlinedButton(
                        onClick = {
                            onSpawnPreset(preset)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.testTag("spawn_preset_${preset.key}")
                    ) {
                        Text(
                            text = preset.name,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            Text(
                text = "CUSTOM ITEM",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = customName,
                onValueChange = { if (it.length <= MemoryRepository.MAX_ITEM_NAME_LEN) customName = it },
                label = { Text("Item name") },
                placeholder = { Text("e.g. Paper Crane") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_item_name_input")
            )

            OutlinedTextField(
                value = customHint,
                onValueChange = { if (it.length <= MemoryRepository.MAX_ITEM_DESC_LEN) customHint = it },
                label = { Text("Short description (optional)") },
                placeholder = { Text("e.g. Folded white paper bird") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_item_hint_input")
            )

            Button(
                onClick = {
                    onSpawnCustom(customName, customHint)
                    onDismiss()
                },
                enabled = customName.isNotBlank(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("spawn_custom_button")
            ) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Place in World")
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun RoomShortcutChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.height(48.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MindMemorySheet(
    profile: CompanionProfileEntity,
    memories: List<LearnedMemoryEntity>,
    onDismiss: () -> Unit,
    onClearMemoryConfirmed: () -> Unit
) {
    var showConfirmReset by remember { mutableStateOf(false) }

    if (showConfirmReset) {
        AlertDialog(
            onDismissRequest = { showConfirmReset = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(stringResource(R.string.confirm_clear_title)) },
            text = { Text(stringResource(R.string.confirm_clear_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmReset = false
                        onClearMemoryConfirmed()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("confirm_clear_memory_button")
                ) {
                    Text(stringResource(R.string.action_reset), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmReset = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Her Learned Mind",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "${memories.size} concepts • ${profile.totalInteractions} turns",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = { showConfirmReset = true },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.testTag("clear_memory_button")
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_clear_memory), style = MaterialTheme.typography.labelMedium)
                }
            }

            Text(
                text = stringResource(R.string.gemini_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                VitalMeter("Energy", profile.energy, Modifier.weight(1f))
                VitalMeter("Curiosity", profile.curiosity, Modifier.weight(1f))
                VitalMeter("Warmth", profile.warmth, Modifier.weight(1f))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            if (memories.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Blank slate — teach her words, objects, or ideas by talking or giving gifts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(memories, key = { it.id }) { mem ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = mem.label,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Text(
                                        text = "×${mem.importance}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = mem.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun VitalMeter(label: String, value: Float, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LinearProgressIndicator(
            progress = { value.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAndModelSheet(
    profile: CompanionProfileEntity,
    customApiKey: String,
    hasBuiltInApiKey: Boolean,
    selectedModel: String,
    availableModels: List<String>,
    isFetchingModels: Boolean,
    aiConfigFeedback: String?,
    isImportingGlb: Boolean,
    glbFeedback: String?,
    onDismiss: () -> Unit,
    onToggleAmbience: (Boolean) -> Unit,
    onToggleChirps: (Boolean) -> Unit,
    onToggleClicks: (Boolean) -> Unit,
    onToggleMusicBox: () -> Unit,
    onSaveAiConfig: (String, String) -> Unit,
    onClearCustomApiKey: () -> Unit,
    onFetchModels: (String?) -> Unit,
    onPickGlbClick: () -> Unit,
    onRestoreDefaultGlb: () -> Unit
) {
    var apiKeyDraft by remember(customApiKey) { mutableStateOf(customApiKey) }
    var modelDraft by remember(selectedModel) { mutableStateOf(selectedModel) }
    var showKeyPlain by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Simulation, AI & 3D Model",
                style = MaterialTheme.typography.titleMedium
            )

            AudioToggleRow("Ambient Sound", profile.ambienceEnabled, onToggleAmbience, "toggle_ambience")
            AudioToggleRow("Talking Voice Chirps", profile.chirpsEnabled, onToggleChirps, "toggle_chirps")
            AudioToggleRow("Text Typing Clicks", profile.clicksEnabled, onToggleClicks, "toggle_clicks")

            if (profile.activeMap == WorldMap.MAIN_ROOM) {
                Surface(
                    onClick = onToggleMusicBox,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("toggle_music_box_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Music Box Lullaby", style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(
                            text = if (profile.musicBoxPlaying) "PLAYING" else "OFF",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            Text(
                text = "GEMINI API KEY & MODEL",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = { Text("Gemini API Key") },
                placeholder = {
                    Text(
                        if (hasBuiltInApiKey) "Using built-in key (optional override)"
                        else "Paste AIza... key"
                    )
                },
                leadingIcon = { Icon(Icons.Outlined.Key, contentDescription = null) },
                trailingIcon = {
                    IconButton(onClick = { showKeyPlain = !showKeyPlain }) {
                        Icon(
                            imageVector = if (showKeyPlain) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (showKeyPlain) "Hide API key" else "Show API key"
                        )
                    }
                },
                visualTransformation = if (showKeyPlain) VisualTransformation.None else PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("api_key_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = modelDraft,
                    onValueChange = { modelDraft = it },
                    label = { Text("Model ID") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("model_id_input")
                )
                OutlinedButton(
                    onClick = { onFetchModels(apiKeyDraft) },
                    enabled = !isFetchingModels,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .height(54.dp)
                        .testTag("fetch_models_button")
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Fetch available models", modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Fetch")
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(availableModels) { modelId ->
                    val isSelected = modelDraft.trim().equals(modelId, ignoreCase = true)
                    FilterChip(
                        selected = isSelected,
                        onClick = { modelDraft = modelId },
                        label = { Text(modelId, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            if (isFetchingModels) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (!aiConfigFeedback.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = aiConfigFeedback,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onSaveAiConfig(apiKeyDraft, modelDraft) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("save_ai_config_button")
                ) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save AI")
                }

                if (customApiKey.isNotBlank() || apiKeyDraft.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            apiKeyDraft = ""
                            onClearCustomApiKey()
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("clear_api_key_button")
                    ) {
                        Text("Clear Key")
                    }
                }
            }

            Text(
                text = "Stored privately on this device only. Tap Fetch to list models your key can access.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            Text(
                text = "3D CHARACTER MODEL (.GLB)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = if (profile.importedGlbPath != null) {
                    "Imported model (${profile.importedGlbSummary ?: "validated"})"
                } else {
                    "Built-in rigged humanoid model"
                },
                style = MaterialTheme.typography.bodySmall
            )

            if (isImportingGlb) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (!glbFeedback.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = glbFeedback,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPickGlbClick,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("import_glb_button")
                ) {
                    Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import .glb")
                }

                if (profile.importedGlbPath != null) {
                    OutlinedButton(
                        onClick = onRestoreDefaultGlb,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("restore_default_glb_button")
                    ) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Default")
                    }
                }
            }

            Text(
                text = "Validates <= 25 MB, <= 150k tris, and <= 2048px textures before loading.\nCamera: 1-finger orbit • 2-finger pan & pinch zoom.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun AudioToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
