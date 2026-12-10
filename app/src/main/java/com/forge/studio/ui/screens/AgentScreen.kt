package com.forge.studio.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.AttachmentKind
import com.forge.studio.domain.model.DirectorMode
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.NeuralVoices
import com.forge.studio.domain.model.ToolCallRecord
import com.forge.studio.domain.model.ToolCallStatus
import com.forge.studio.domain.model.VideoAspectRatio
import com.forge.studio.ui.ForgeTab
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.ClayGlassCard
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.components.UnifiedDiffBlock
import com.forge.studio.ui.components.parseHexColor
import com.forge.studio.ui.theme.ForgeColors

@Composable
fun AgentScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    val project = uiState.activeProject
    val armedSkills = uiState.skills.filter { it.enabled }
    val brandKit = uiState.activeBrandKit
    var promptText by rememberSaveable(project.id) { mutableStateOf("") }
    var showVoicePicker by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { uri -> viewModel.importAttachment(uri) }
    }

    LaunchedEffect(project.messages.size) {
        if (project.messages.isNotEmpty()) {
            listState.animateScrollToItem(project.messages.lastIndex)
        }
    }

    val isRunning = uiState.agentPhase in setOf(
        AgentPhase.THINKING,
        AgentPhase.EXECUTING_TOOL,
        AgentPhase.RENDERING_CLOUD,
        AgentPhase.SELF_HEALING
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        // Scrollable Director Controls + Execution Feed
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Active Skills & Brand Kit Selector Bar
            item {
                ClayGlassCard(
                    cornerRadius = 22.dp,
                    highlightColor = ForgeColors.ElectricCyan,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ARMED SKILLS & BRAND KIT",
                            color = ForgeColors.TextSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Manage in Vault →",
                            color = ForgeColors.ElectricCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { viewModel.selectTab(ForgeTab.VAULT) }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val primaryColor = parseHexColor(brandKit.primaryHex, ForgeColors.MoltenOrange)
                        ElasticClayChip(
                            label = "Brand: ${brandKit.name}",
                            selected = true,
                            accentColor = primaryColor,
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Palette,
                                    contentDescription = null,
                                    tint = primaryColor,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            onClick = { viewModel.selectTab(ForgeTab.VAULT) }
                        )
                        armedSkills.forEach { skill ->
                            StatusBadge(
                                label = skill.slug,
                                color = ForgeColors.EmeraldOk,
                                showDot = true
                            )
                        }
                        if (armedSkills.isEmpty()) {
                            StatusBadge(label = "No SKILL.md armed", color = ForgeColors.AmberWarn)
                        }
                    }
                }
            }

            // 2. Director Mode + Format & Neural Voice Deck
            item {
                ClayGlassCard(
                    cornerRadius = 24.dp,
                    highlightColor = ForgeColors.MoltenOrange,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    // Mode Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DirectorMode.entries.forEach { mode ->
                            val selected = project.directorMode == mode
                            ElasticClayChip(
                                label = mode.label,
                                selected = selected,
                                accentColor = if (mode == DirectorMode.AUTONOMOUS) ForgeColors.MoltenOrange else ForgeColors.ElectricCyan,
                                modifier = Modifier.weight(1f),
                                onClick = { viewModel.updateProjectSpecs(directorMode = mode) }
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = project.directorMode.subtitle,
                        color = ForgeColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))

                    // Aspect Ratio, FPS, Voice, Attach
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VideoAspectRatio.entries.forEach { ar ->
                            ElasticClayChip(
                                label = ar.label,
                                selected = project.aspectRatio == ar,
                                accentColor = ForgeColors.ElectricCyan,
                                onClick = { viewModel.updateProjectSpecs(aspectRatio = ar) }
                            )
                        }

                        ElasticClayChip(
                            label = "${project.fps} FPS",
                            selected = project.fps == 60,
                            accentColor = ForgeColors.IndigoAccent,
                            onClick = {
                                viewModel.updateProjectSpecs(fps = if (project.fps == 30) 60 else 30)
                            }
                        )

                        val voiceOption = NeuralVoices.presets.firstOrNull { it.id == project.voiceId }
                        ElasticClayChip(
                            label = voiceOption?.displayName ?: project.voiceId,
                            selected = true,
                            accentColor = ForgeColors.VioletThink,
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.RecordVoiceOver,
                                    null,
                                    tint = ForgeColors.VioletThink,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            onClick = { showVoicePicker = !showVoicePicker }
                        )

                        ElasticClayChip(
                            label = if (project.directorMode == DirectorMode.AUTONOMOUS) "Add Ref Media" else "Stage Clips/Audio",
                            selected = project.attachments.isNotEmpty(),
                            accentColor = ForgeColors.EmeraldOk,
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.AttachFile,
                                    null,
                                    tint = ForgeColors.EmeraldOk,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            onClick = { mediaPicker.launch(arrayOf("video/*", "image/*", "audio/*")) }
                        )
                    }

                    AnimatedVisibility(visible = showVoicePicker) {
                        Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "NEURAL VOICE ENGINE",
                                color = ForgeColors.TextMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                NeuralVoices.presets.forEach { voice ->
                                    ElasticClayChip(
                                        label = "${voice.displayName} (${voice.engineLabel})",
                                        selected = project.voiceId == voice.id,
                                        accentColor = ForgeColors.VioletThink,
                                        onClick = {
                                            viewModel.updateProjectSpecs(voiceId = voice.id)
                                            showVoicePicker = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Target Duration",
                            color = ForgeColors.TextSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = "${project.durationSec}s",
                            color = ForgeColors.MoltenOrange,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                    Slider(
                        value = project.durationSec.toFloat(),
                        onValueChange = { viewModel.updateProjectSpecs(durationSec = it.toInt()) },
                        valueRange = 15f..90f,
                        steps = 14,
                        colors = SliderDefaults.colors(
                            thumbColor = ForgeColors.MoltenOrange,
                            activeTrackColor = ForgeColors.MoltenOrange,
                            inactiveTrackColor = ForgeColors.BorderSubtle
                        )
                    )

                    if (project.attachments.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            items(project.attachments, key = { it.id }) { att ->
                                Surface(
                                    color = ForgeColors.SurfaceGlass,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, ForgeColors.BorderGlass)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = when (att.kind) {
                                                AttachmentKind.VIDEO -> Icons.Rounded.VideoFile
                                                AttachmentKind.AUDIO -> Icons.Rounded.AudioFile
                                                AttachmentKind.IMAGE -> Icons.Rounded.Image
                                            },
                                            contentDescription = null,
                                            tint = ForgeColors.ElectricCyan,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = att.displayName,
                                            color = ForgeColors.TextPrimary,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Remove",
                                            tint = ForgeColors.TextMuted,
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clickable { viewModel.removeAttachment(att.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ElasticClayButton(
                            onClick = {
                                val toLaunch = promptText
                                if (promptText.isNotBlank()) {
                                    promptText = ""
                                }
                                viewModel.triggerCloudRender(toLaunch)
                            },
                            enabled = !uiState.isDispatchingRender && !isRunning,
                            containerColor = ForgeColors.MoltenOrange,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.RocketLaunch, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (uiState.isDispatchingRender) "Launching..." else "Launch Cloud Engine",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }

                        if (project.messages.size > 1) {
                            ElasticGlassOutlinedButton(
                                onClick = { viewModel.clearConversationHistory() },
                                accentColor = ForgeColors.TextMuted,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            if (project.messages.size <= 1) {
                item {
                    StarterTemplateStrip(
                        onSelectTemplate = { tpl ->
                            viewModel.applyStarterTemplate(tpl)
                            promptText = tpl.prompt
                        }
                    )
                }
            }

            items(project.messages, key = { it.id }) { msg ->
                AgentMessageCard(message = msg)
            }
        }

        // Live Agent Working Banner
        AnimatedVisibility(visible = isRunning || uiState.agentPhase == AgentPhase.AWAITING_APPROVAL) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ForgeColors.SurfaceGlass)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = ForgeColors.MoltenOrange
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = ForgeColors.AmberWarn,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = uiState.agentStatusMessage,
                        color = ForgeColors.TextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (isRunning) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = ForgeColors.MoltenOrange,
                        trackColor = ForgeColors.BorderSubtle
                    )
                }
            }
        }

        // Pre-render Review Gate Bar
        AnimatedVisibility(visible = uiState.agentPhase == AgentPhase.AWAITING_APPROVAL) {
            ClayGlassCard(
                cornerRadius = 18.dp,
                highlightColor = ForgeColors.AmberWarn,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentPadding = PaddingValues(12.dp)
            ) {
                Text(
                    text = "Review Gate: Approve commit & GitHub Actions render?",
                    color = ForgeColors.AmberWarn,
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ElasticClayButton(
                        onClick = { viewModel.resolvePendingApproval(true) },
                        containerColor = ForgeColors.EmeraldOk,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Approve & Render", fontWeight = FontWeight.Bold)
                    }
                    ElasticGlassOutlinedButton(
                        onClick = { viewModel.resolvePendingApproval(false) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Pause & Edit")
                    }
                }
            }
        }

        // Bottom Frosted Prompt Composer & One-Tap Cloud Director Bar
        Surface(
            color = ForgeColors.SurfaceGlass,
            border = BorderStroke(1.dp, ForgeColors.BorderGlass),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        placeholder = {
                            Text(
                                text = if (project.lastPrompt.isNotBlank()) {
                                    "Follow-up edit or new topic (${project.lastPrompt})"
                                } else if (project.directorMode == DirectorMode.AUTONOMOUS) {
                                    "Topic, hook idea, or style brief..."
                                } else {
                                    "Describe cuts, punch-ins, captions & pacing..."
                                },
                                color = ForgeColors.TextMuted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        maxLines = 4,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ForgeColors.MoltenOrange,
                            unfocusedBorderColor = ForgeColors.BorderSubtle,
                            focusedContainerColor = ForgeColors.SurfaceClay,
                            unfocusedContainerColor = ForgeColors.SurfaceClay,
                            focusedTextColor = ForgeColors.TextPrimary,
                            unfocusedTextColor = ForgeColors.TextPrimary
                        )
                    )

                    ElasticClayButton(
                        onClick = {
                            if (isRunning) {
                                viewModel.cancelAgentRun()
                            } else if (!uiState.isDispatchingRender && promptText.isNotBlank()) {
                                val toRun = promptText
                                promptText = ""
                                viewModel.submitAgentPrompt(toRun)
                            }
                        },
                        enabled = isRunning || (!uiState.isDispatchingRender && promptText.isNotBlank()),
                        containerColor = if (isRunning) ForgeColors.RoseError else ForgeColors.ElectricCyan,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(
                            imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.Send,
                            contentDescription = if (isRunning) "Stop" else "Run AI Director"
                        )
                    }
                }

                ElasticClayButton(
                    onClick = {
                        val toLaunch = promptText
                        if (promptText.isNotBlank()) {
                            promptText = ""
                        }
                        viewModel.triggerCloudRender(toLaunch)
                    },
                    enabled = !uiState.isDispatchingRender && !isRunning,
                    containerColor = ForgeColors.MoltenOrange,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (uiState.isDispatchingRender) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.Black
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.RocketLaunch,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (uiState.isDispatchingRender) {
                            "Dispatching Cloud Render..."
                        } else {
                            "Cloud Autonomous Render"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun StarterTemplateStrip(
    onSelectTemplate: (com.forge.studio.domain.model.StarterTemplate) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = ForgeColors.MoltenOrange,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "DIRECTOR PRESETS",
                color = ForgeColors.TextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(CloudEngineTemplates.starterTemplates, key = { it.id }) { tpl ->
                ClayGlassCard(
                    onClick = { onSelectTemplate(tpl) },
                    cornerRadius = 20.dp,
                    highlightColor = ForgeColors.ElectricCyan,
                    modifier = Modifier.width(230.dp),
                    contentPadding = PaddingValues(13.dp)
                ) {
                    StatusBadge(label = tpl.badge, color = ForgeColors.ElectricCyan)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = tpl.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = ForgeColors.TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = tpl.prompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = ForgeColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentMessageCard(message: AgentMessage) {
    when (message.role) {
        MessageRole.SYSTEM_EVENT -> {
            ClayGlassCard(
                cornerRadius = 16.dp,
                highlightColor = ForgeColors.ElectricCyan,
                contentPadding = PaddingValues(11.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = ForgeColors.ElectricCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = message.content,
                        color = ForgeColors.TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        MessageRole.USER -> {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    color = ForgeColors.MoltenSoft,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, ForgeColors.MoltenOrange.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(0.88f)
                ) {
                    Text(
                        text = message.content,
                        color = ForgeColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(13.dp)
                    )
                }
            }
        }

        MessageRole.ASSISTANT -> {
            var showThinking by remember { mutableStateOf(false) }
            ClayGlassCard(
                cornerRadius = 20.dp,
                highlightColor = ForgeColors.IndigoAccent,
                contentPadding = PaddingValues(13.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StatusBadge(
                        label = "FORGE DIRECTOR",
                        color = ForgeColors.ElectricCyan,
                        showDot = true
                    )
                    if (!message.thinking.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showThinking = !showThinking }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (showThinking) "Hide Thinking" else "Thinking",
                                color = ForgeColors.VioletThink,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Icon(
                                imageVector = if (showThinking) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = ForgeColors.VioletThink,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = showThinking && !message.thinking.isNullOrBlank()) {
                    Surface(
                        color = ForgeColors.VioletSoft,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, ForgeColors.VioletThink.copy(alpha = 0.35f)),
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        Text(
                            text = message.thinking.orEmpty(),
                            color = Color(0xFFDDD6FE),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (message.content.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message.content,
                        color = ForgeColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                message.toolCalls.forEach { tc ->
                    Spacer(Modifier.height(8.dp))
                    ToolCallCard(toolCall = tc)
                }
            }
        }
    }
}

@Composable
private fun ToolCallCard(toolCall: ToolCallRecord) {
    var expandedDiff by remember { mutableStateOf(false) }

    val (statusColor, statusIcon) = when (toolCall.status) {
        ToolCallStatus.RUNNING -> ForgeColors.MoltenOrange to Icons.Rounded.PlayArrow
        ToolCallStatus.SUCCEEDED -> ForgeColors.EmeraldOk to Icons.Rounded.CheckCircle
        ToolCallStatus.FAILED -> ForgeColors.RoseError to Icons.Rounded.Error
        ToolCallStatus.AWAITING_APPROVAL -> ForgeColors.AmberWarn to Icons.Rounded.Warning
    }

    Surface(
        color = ForgeColors.SurfaceGlass,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.38f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (toolCall.status == ToolCallStatus.RUNNING) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = statusColor
                    )
                } else {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = toolCall.toolName,
                    color = ForgeColors.TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                if (toolCall.durationMs > 0) {
                    Text(
                        text = "${toolCall.durationMs}ms",
                        color = ForgeColors.TextMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                }
            }

            if (toolCall.inputSummary.isNotBlank()) {
                Text(
                    text = toolCall.inputSummary,
                    color = ForgeColors.ElectricCyan,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (toolCall.outputSummary.isNotBlank()) {
                Text(
                    text = toolCall.outputSummary,
                    color = if (toolCall.status == ToolCallStatus.FAILED) ForgeColors.RoseError else ForgeColors.TextSecondary,
                    fontSize = 12.sp
                )
            }

            if (!toolCall.diffPreview.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { expandedDiff = !expandedDiff }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (expandedDiff) "Hide Code Diff" else "View Code Diff",
                        color = ForgeColors.MoltenOrange,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = if (expandedDiff) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = ForgeColors.MoltenOrange,
                        modifier = Modifier.size(14.dp)
                    )
                }
                AnimatedVisibility(visible = expandedDiff) {
                    UnifiedDiffBlock(diffText = toolCall.diffPreview)
                }
            }
        }
    }
}
