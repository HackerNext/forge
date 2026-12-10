package com.forge.studio.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.PipelineStage
import com.forge.studio.domain.model.StoryboardPlan
import com.forge.studio.domain.model.StoryboardScene
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.ClayGlassCard
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.components.SectionHeader
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.components.parseHexColor
import com.forge.studio.ui.theme.ForgeColors
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.sin

private enum class StudioSubTab { MONITOR_AND_PLAYER, CODE_AND_FX }

@Composable
fun StudioScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    var subTab by remember { mutableStateOf(StudioSubTab.MONITOR_AND_PLAYER) }

    LaunchedEffect(uiState.openStudioCodeTabRequest) {
        if (uiState.openStudioCodeTabRequest > 0) {
            subTab = StudioSubTab.CODE_AND_FX
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ElasticClayChip(
                label = "Player & Monitor",
                selected = subTab == StudioSubTab.MONITOR_AND_PLAYER,
                accentColor = ForgeColors.MoltenOrange,
                leadingIcon = { Icon(Icons.Rounded.Movie, null, modifier = Modifier.size(15.dp)) },
                modifier = Modifier.weight(1f),
                onClick = { subTab = StudioSubTab.MONITOR_AND_PLAYER }
            )
            ElasticClayChip(
                label = "Code & FX",
                selected = subTab == StudioSubTab.CODE_AND_FX,
                accentColor = ForgeColors.ElectricCyan,
                leadingIcon = { Icon(Icons.Rounded.Code, null, modifier = Modifier.size(15.dp)) },
                modifier = Modifier.weight(1f),
                onClick = { subTab = StudioSubTab.CODE_AND_FX }
            )
        }

        if (subTab == StudioSubTab.CODE_AND_FX) {
            CodeIdeScreen(uiState = uiState, viewModel = viewModel, modifier = Modifier.weight(1f))
            return
        }

        MonitorAndPlayerContent(
            uiState = uiState,
            viewModel = viewModel,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MonitorAndPlayerContent(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val project = uiState.activeProject
    val storyboard = project.storyboard
    val activeVideoFile = project.activeVideoPath?.let(::File)?.takeIf { it.exists() }
    val latestJob = project.renderJobs.firstOrNull()
    val isRenderActive = uiState.isDispatchingRender ||
        latestJob?.status == CloudRunStatus.IN_PROGRESS ||
        latestJob?.status == CloudRunStatus.QUEUED
    val isCompleted = activeVideoFile != null || latestJob?.status == CloudRunStatus.COMPLETED_SUCCESS
    val isFailed = latestJob?.status == CloudRunStatus.COMPLETED_FAILURE ||
        latestJob?.status == CloudRunStatus.CANCELLED

    var showDeleteConfirm by remember { mutableStateOf(false) }

    var showCloudPlayer by remember(project.id, activeVideoFile?.absolutePath) {
        mutableStateOf(activeVideoFile != null && !isRenderActive)
    }

    LaunchedEffect(project.id, latestJob?.jobId, latestJob?.status, activeVideoFile?.absolutePath, uiState.isDispatchingRender) {
        showCloudPlayer = when {
            isRenderActive -> false
            activeVideoFile != null -> true
            else -> false
        }
    }

    val totalFrames = (storyboard?.totalFrames ?: (project.fps * project.durationSec)).coerceAtLeast(30)
    var currentFrame by remember(project.id, totalFrames) { mutableIntStateOf(0) }
    var isPlayingStoryboard by remember { mutableStateOf(false) }

    LaunchedEffect(isPlayingStoryboard, showCloudPlayer, totalFrames, project.fps) {
        if (isPlayingStoryboard && !showCloudPlayer) {
            val frameDelayMs = (1000L / project.fps.coerceIn(12, 60))
            while (isPlayingStoryboard) {
                delay(frameDelayMs)
                currentFrame = if (currentFrame + 1 >= totalFrames) 0 else currentFrame + 1
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Active Project Header + Delete Option
        item {
            ClayGlassCard(
                cornerRadius = 18.dp,
                highlightColor = when {
                    isRenderActive -> ForgeColors.MoltenOrange
                    isCompleted -> ForgeColors.EmeraldOk
                    isFailed -> ForgeColors.RoseError
                    else -> ForgeColors.BorderSubtle
                },
                contentPadding = PaddingValues(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = project.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = ForgeColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${project.aspectRatio.label} · ${project.durationSec}s · ${project.fps} FPS",
                            color = ForgeColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val (badgeLabel, badgeColor) = when {
                            isRenderActive -> "RENDERING" to ForgeColors.MoltenOrange
                            isCompleted -> "COMPLETED" to ForgeColors.EmeraldOk
                            isFailed -> "FAILED" to ForgeColors.RoseError
                            else -> "DRAFT" to ForgeColors.TextMuted
                        }
                        StatusBadge(label = badgeLabel, color = badgeColor, showDot = true)
                        if (isCompleted || isFailed || project.lastPrompt.isNotBlank()) {
                            IconButton(
                                onClick = { showDeleteConfirm = true },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Delete project",
                                    tint = ForgeColors.RoseError,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Live 6-Stage Cloud Pipeline Stepper
        item {
            ClayGlassCard(
                cornerRadius = 18.dp,
                highlightColor = ForgeColors.ElectricCyan,
                contentPadding = PaddingValues(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Pipeline Progress",
                        style = MaterialTheme.typography.titleSmall,
                        color = ForgeColors.TextPrimary
                    )
                    if (latestJob != null) {
                        val badgeColor = when (latestJob.status) {
                            CloudRunStatus.COMPLETED_SUCCESS -> ForgeColors.EmeraldOk
                            CloudRunStatus.COMPLETED_FAILURE -> ForgeColors.RoseError
                            CloudRunStatus.IN_PROGRESS -> ForgeColors.MoltenOrange
                            else -> ForgeColors.AmberWarn
                        }
                        StatusBadge(
                            label = latestJob.status.name.replace('_', ' '),
                            color = badgeColor,
                            showDot = true
                        )
                    } else {
                        StatusBadge(label = "IDLE", color = ForgeColors.TextMuted)
                    }
                }

                Spacer(Modifier.height(10.dp))

                val activeStageIdx = when {
                    latestJob == null -> -1
                    latestJob.status == CloudRunStatus.COMPLETED_SUCCESS -> PipelineStage.DONE.index
                    else -> latestJob.currentStage.index
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PipelineStage.entries.forEach { stage ->
                        val completed = activeStageIdx > stage.index ||
                            (latestJob?.status == CloudRunStatus.COMPLETED_SUCCESS && stage == PipelineStage.DONE)
                        val active = activeStageIdx == stage.index &&
                            latestJob?.status == CloudRunStatus.IN_PROGRESS
                        val pillColor = when {
                            completed -> ForgeColors.EmeraldOk
                            active -> ForgeColors.MoltenOrange
                            else -> ForgeColors.TextMuted
                        }

                        Surface(
                            color = pillColor.copy(alpha = if (active || completed) 0.16f else 0.06f),
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, pillColor.copy(alpha = if (active) 0.7f else 0.28f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (completed) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = pillColor, modifier = Modifier.size(13.dp))
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(pillColor)
                                    )
                                }
                                Text(
                                    text = stage.label,
                                    color = if (active || completed) ForgeColors.TextPrimary else ForgeColors.TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                if (isRenderActive) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = uiState.agentStatusMessage,
                        color = ForgeColors.ElectricCyan,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                } else if (isFailed && !latestJob?.diagnosticsMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = latestJob?.diagnosticsMessage?.take(180).orEmpty(),
                        color = ForgeColors.RoseError,
                        fontSize = 11.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (latestJob?.runId != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ElasticGlassOutlinedButton(
                            onClick = { viewModel.loadRunLogs(latestJob.runId) },
                            accentColor = ForgeColors.ElectricCyan,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Visibility, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Job Logs", fontSize = 11.sp, maxLines = 1)
                        }
                        ElasticGlassOutlinedButton(
                            onClick = { viewModel.downloadRunArtifactManually(latestJob.runId) },
                            accentColor = ForgeColors.EmeraldOk,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Fetch Video", fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        // 3. Preview Toggle + Video Viewport
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ElasticClayChip(
                    label = "Storyboard",
                    selected = !showCloudPlayer,
                    accentColor = ForgeColors.MoltenOrange,
                    modifier = Modifier.weight(1f),
                    onClick = { showCloudPlayer = false }
                )
                ElasticClayChip(
                    label = if (activeVideoFile != null) "Cloud Video" else "Video Pending",
                    selected = showCloudPlayer,
                    accentColor = ForgeColors.EmeraldOk,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (activeVideoFile != null) {
                            showCloudPlayer = true
                        } else {
                            viewModel.showMessage("Render a reel first to play the finished video.")
                        }
                    }
                )
            }

            Spacer(Modifier.height(10.dp))

            val ratio = (project.aspectRatio.width.toFloat() / project.aspectRatio.height.toFloat())
                .coerceIn(0.5f, 1.85f)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black)
                    .border(1.dp, ForgeColors.BorderSubtle, RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (showCloudPlayer && activeVideoFile != null) {
                    ExoVideoPlayerBox(videoPath = activeVideoFile.absolutePath)
                } else {
                    StoryboardPreviewCanvas(
                        storyboard = storyboard,
                        currentFrame = currentFrame,
                        totalFrames = totalFrames,
                        fps = project.fps,
                        aspectRatio = ratio,
                        activeSubtitle = findActiveSubtitle(
                            currentSec = currentFrame.toFloat() / project.fps.coerceAtLeast(1),
                            subtitles = project.ffmpegPipeline.subtitles
                        )
                    )
                }
            }
        }

        if (!showCloudPlayer) {
            item {
                ClayGlassCard(cornerRadius = 16.dp, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { isPlayingStoryboard = !isPlayingStoryboard }) {
                                Icon(
                                    imageVector = if (isPlayingStoryboard) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = "Play/Pause",
                                    tint = ForgeColors.MoltenOrange
                                )
                            }
                            IconButton(onClick = {
                                isPlayingStoryboard = false
                                currentFrame = 0
                            }) {
                                Icon(Icons.Rounded.Replay, "Restart", tint = ForgeColors.TextSecondary)
                            }
                        }
                        Text(
                            text = "F${currentFrame.toString().padStart(3, '0')}/$totalFrames · ${formatTimecode(currentFrame, project.fps)}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = ForgeColors.ElectricCyan
                        )
                    }
                    Slider(
                        value = currentFrame.toFloat(),
                        onValueChange = {
                            isPlayingStoryboard = false
                            currentFrame = it.toInt().coerceIn(0, totalFrames - 1)
                        },
                        valueRange = 0f..(totalFrames - 1).coerceAtLeast(1).toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = ForgeColors.MoltenOrange,
                            activeTrackColor = ForgeColors.MoltenOrange,
                            inactiveTrackColor = ForgeColors.BorderSubtle
                        )
                    )
                }
            }
        }

        // 4. QA Snapshots + Clean Action Buttons
        item {
            SectionHeader(
                title = "Export & Actions",
                subtitle = latestJob?.qaReport?.verdict?.ifBlank { null }
                    ?: latestJob?.report?.let {
                        "${it.width}x${it.height} · ${String.format("%.1f", it.durationSec)}s · ${it.fileSizeBytes / 1024} KB"
                    }
            )
            Spacer(Modifier.height(10.dp))

            if (latestJob != null && latestJob.localFramePaths.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    latestJob.localFramePaths.take(3).forEachIndexed { idx, path ->
                        val label = when (idx) {
                            0 -> "10%"
                            1 -> "50%"
                            2 -> "90%"
                            else -> "#${idx + 1}"
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AsyncImage(
                                model = File(path),
                                contentDescription = "QA $label",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(126.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, ForgeColors.BorderSubtle, RoundedCornerShape(12.dp))
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "QA $label",
                                color = ForgeColors.ElectricCyan,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            if (activeVideoFile != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ElasticClayButton(
                        onClick = { viewModel.exportActiveVideoToGallery() },
                        containerColor = ForgeColors.EmeraldOk,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save MP4", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                    }

                    ElasticGlassOutlinedButton(
                        onClick = {
                            viewModel.createShareVideoIntent()?.let { intent ->
                                context.startActivity(android.content.Intent.createChooser(intent, "Share Forge Video"))
                            } ?: viewModel.showMessage("Render video first to share.")
                        },
                        accentColor = ForgeColors.ElectricCyan,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Share, "Share", tint = ForgeColors.ElectricCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share", fontSize = 13.sp, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ElasticGlassOutlinedButton(
                        onClick = { viewModel.launchFullCloudPipeline("") },
                        enabled = !isRenderActive,
                        accentColor = ForgeColors.MoltenOrange,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.RocketLaunch, null, tint = ForgeColors.MoltenOrange, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Re-Render", fontSize = 12.sp, maxLines = 1)
                    }

                    ElasticGlassOutlinedButton(
                        onClick = { showDeleteConfirm = true },
                        accentColor = ForgeColors.RoseError,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Delete, null, tint = ForgeColors.RoseError, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Delete Project", color = ForgeColors.RoseError, fontSize = 12.sp, maxLines = 1)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ElasticClayButton(
                        onClick = { viewModel.launchFullCloudPipeline("") },
                        enabled = !isRenderActive,
                        containerColor = ForgeColors.MoltenOrange,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.RocketLaunch, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isRenderActive) "Rendering..." else "Render Video",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }

                    if (isCompleted || isFailed || project.lastPrompt.isNotBlank()) {
                        ElasticGlassOutlinedButton(
                            onClick = { showDeleteConfirm = true },
                            accentColor = ForgeColors.RoseError,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Delete, null, tint = ForgeColors.RoseError, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Delete Project", color = ForgeColors.RoseError, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        // 5. Scene Timeline
        item {
            ClayGlassCard(cornerRadius = 18.dp, contentPadding = PaddingValues(14.dp)) {
                Text(
                    text = "Scene Timeline",
                    style = MaterialTheme.typography.titleSmall,
                    color = ForgeColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))

                val scenes = storyboard?.scenes.orEmpty()
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(scenes, key = { idx, scene -> "${scene.id}_$idx" }) { _, scene ->
                        val accent = parseHexColor(scene.accentHex, ForgeColors.MoltenOrange)
                        Surface(
                            onClick = {
                                isPlayingStoryboard = false
                                showCloudPlayer = false
                                currentFrame = scene.startFrame
                            },
                            color = accent.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                            modifier = Modifier.width(120.dp)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = scene.title,
                                    color = ForgeColors.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "${scene.startFrame}-${scene.endFrame}f",
                                    color = ForgeColors.TextSecondary,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }

                if (project.ffmpegPipeline.subtitles.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        project.ffmpegPipeline.subtitles.forEach { cue ->
                            Surface(
                                color = ForgeColors.CyanSoft,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, ForgeColors.ElectricCyan.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.Subtitles, null, tint = ForgeColors.ElectricCyan, modifier = Modifier.size(12.dp))
                                    Text("${cue.startSec}s: ${cue.text}", color = ForgeColors.TextPrimary, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = ForgeColors.SurfaceClay,
            title = { Text("Delete Completed Project?", color = ForgeColors.TextPrimary) },
            text = {
                Text(
                    text = "This removes \"${project.name}\" and its saved video and QA frames from this device.",
                    color = ForgeColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.deleteProject(project.id)
                }) {
                    Text("Delete", color = ForgeColors.RoseError, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = ForgeColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun ExoVideoPlayerBox(videoPath: String) {
    val context = LocalContext.current
    val exoPlayer = remember(videoPath) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(videoPath))))
            repeatMode = Player.REPEAT_MODE_ALL
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose { exoPlayer.release() }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                player = exoPlayer
                useController = true
            }
        },
        update = { view -> view.player = exoPlayer },
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
    )
}

@Composable
private fun StoryboardPreviewCanvas(
    storyboard: StoryboardPlan?,
    currentFrame: Int,
    totalFrames: Int,
    fps: Int,
    aspectRatio: Float,
    activeSubtitle: String?
) {
    val scene: StoryboardScene? = storyboard?.scenes?.firstOrNull {
        currentFrame in it.startFrame..it.endFrame
    } ?: storyboard?.scenes?.lastOrNull()

    val accent = parseHexColor(scene?.accentHex ?: "#FF6B4A", ForgeColors.MoltenOrange)
    val bg = parseHexColor(scene?.backgroundHex ?: "#090B12", ForgeColors.ObsidianBg)
    val sceneStart = scene?.startFrame ?: 0
    val localFrame = (currentFrame - sceneStart).coerceAtLeast(0)
    val enterProgress = (localFrame / (fps * 0.45f)).coerceIn(0f, 1f)
    val overallProgress = (currentFrame.toFloat() / totalFrames.coerceAtLeast(1)).coerceIn(0f, 1f)

    val frameModifier = if (aspectRatio >= 1f) {
        Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
    } else {
        Modifier
            .height(276.dp)
            .aspectRatio(aspectRatio, matchHeightConstraintsFirst = true)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = frameModifier
                .clip(RoundedCornerShape(14.dp))
                .background(bg)
                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val pulse = 1f + sin(currentFrame * 0.14f) * 0.1f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.34f), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.42f),
                        radius = size.minDimension * 0.55f * pulse
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.42f),
                    radius = size.minDimension * 0.55f * pulse
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                StatusBadge(label = scene?.title?.uppercase() ?: "SCENE", color = accent)
                Spacer(Modifier.height(10.dp))
                Text(
                    text = scene?.headline ?: storyboard?.title ?: "FORGE STUDIO",
                    color = ForgeColors.TextPrimary.copy(alpha = 0.35f + 0.65f * enterProgress),
                    fontWeight = FontWeight.Black,
                    fontSize = 20.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 24.sp
                )
                if (!scene?.subheadline.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = scene?.subheadline.orEmpty(),
                        color = ForgeColors.TextSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }

            if (!activeSubtitle.isNullOrBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 20.dp, start = 12.dp, end = 12.dp)
                ) {
                    Text(
                        text = activeSubtitle,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(overallProgress)
                        .height(4.dp)
                        .background(accent)
                )
            }
        }
    }
}

private fun findActiveSubtitle(
    currentSec: Float,
    subtitles: List<com.forge.studio.domain.model.SubtitleCue>
): String? = subtitles.firstOrNull { currentSec in it.startSec..it.endSec }?.text

private fun formatTimecode(frame: Int, fps: Int): String {
    val safeFps = fps.coerceAtLeast(1)
    val totalSec = frame / safeFps
    val remFrames = frame % safeFps
    val mins = totalSec / 60
    val secs = totalSec % 60
    return "%02d:%02d:%02d".format(mins, secs, remFrames)
}
