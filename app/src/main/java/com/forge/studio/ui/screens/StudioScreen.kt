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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        // Sub-Tab Switcher: Live Monitor & Player vs Code & FFmpeg FX
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ElasticClayChip(
                label = "Monitor & Player",
                selected = subTab == StudioSubTab.MONITOR_AND_PLAYER,
                accentColor = ForgeColors.MoltenOrange,
                leadingIcon = { Icon(Icons.Rounded.Movie, null, modifier = Modifier.size(15.dp)) },
                modifier = Modifier.weight(1f),
                onClick = { subTab = StudioSubTab.MONITOR_AND_PLAYER }
            )
            ElasticClayChip(
                label = "Code & FFmpeg FX",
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

    var showCloudPlayer by remember(activeVideoFile?.absolutePath) {
        mutableStateOf(activeVideoFile != null)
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
        // 1. Live 6-Stage Cloud Pipeline Stepper
        item {
            ClayGlassCard(
                cornerRadius = 24.dp,
                highlightColor = ForgeColors.ElectricCyan,
                contentPadding = PaddingValues(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "LIVE PIPELINE MONITOR",
                        color = ForgeColors.TextSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (latestJob != null) {
                        val badgeColor = when (latestJob.status) {
                            CloudRunStatus.COMPLETED_SUCCESS -> ForgeColors.EmeraldOk
                            CloudRunStatus.COMPLETED_FAILURE -> ForgeColors.RoseError
                            CloudRunStatus.IN_PROGRESS -> ForgeColors.MoltenOrange
                            else -> ForgeColors.AmberWarn
                        }
                        StatusBadge(label = latestJob.status.name, color = badgeColor, showDot = true)
                    } else {
                        StatusBadge(label = "IDLE", color = ForgeColors.TextMuted)
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Planning -> Voice & B-Roll -> FFmpeg Cut -> Remotion Render -> Visual QA -> Done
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
                            color = pillColor.copy(alpha = if (active || completed) 0.18f else 0.08f),
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, pillColor.copy(alpha = if (active) 0.8f else 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (completed) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = pillColor, modifier = Modifier.size(13.dp))
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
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

                if (uiState.isDispatchingRender) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = uiState.agentStatusMessage,
                        color = ForgeColors.ElectricCyan,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }

                if (latestJob?.runId != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ElasticGlassOutlinedButton(
                            onClick = { viewModel.loadRunLogs(latestJob.runId) },
                            accentColor = ForgeColors.ElectricCyan,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.Visibility, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Job Logs", fontSize = 11.sp)
                        }
                        ElasticGlassOutlinedButton(
                            onClick = { viewModel.downloadRunArtifactManually(latestJob.runId) },
                            accentColor = ForgeColors.EmeraldOk,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Fetch Artifact", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // 2. Preview Mode Toggle (ExoPlayer vs Live Storyboard Canvas)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ElasticClayChip(
                    label = "Storyboard Preview",
                    selected = !showCloudPlayer,
                    accentColor = ForgeColors.MoltenOrange,
                    modifier = Modifier.weight(1f),
                    onClick = { showCloudPlayer = false }
                )
                ElasticClayChip(
                    label = if (activeVideoFile != null) "Cloud MP4 (ExoPlayer)" else "Cloud MP4 (Pending)",
                    selected = showCloudPlayer,
                    accentColor = ForgeColors.EmeraldOk,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (activeVideoFile != null) {
                            showCloudPlayer = true
                        } else {
                            viewModel.showMessage("Run Cloud Engine first to stream forge_final.mp4.")
                        }
                    }
                )
            }
        }

        // 3. Video Viewport
        item {
            val ratio = (project.aspectRatio.width.toFloat() / project.aspectRatio.height.toFloat())
                .coerceIn(0.5f, 1.85f)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.Black)
                    .border(1.dp, ForgeColors.BorderGlass, RoundedCornerShape(22.dp)),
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
                ClayGlassCard(cornerRadius = 18.dp, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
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

        // 4. Visual QA Frame Strip (10%, 50%, 90%) + Export to Movies/Forge/ & Share
        item {
            SectionHeader(
                title = "Visual QA Frames & Export",
                subtitle = latestJob?.qaReport?.verdict
                    ?: latestJob?.report?.let {
                        "${it.width}x${it.height} · ${String.format("%.1f", it.durationSec)}s · ${it.fileSizeBytes / 1024} KB"
                    }
                    ?: "Post-render 10% / 50% / 90% frames inspected by Gemini Vision"
            )
            Spacer(Modifier.height(8.dp))

            if (latestJob != null && latestJob.localFramePaths.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(latestJob.localFramePaths) { idx, path ->
                        val label = when (idx) {
                            0 -> "QA 10%"
                            1 -> "QA 50%"
                            2 -> "QA 90%"
                            else -> "QA #${idx + 1}"
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AsyncImage(
                                model = File(path),
                                contentDescription = label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(92.dp)
                                    .height(136.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(1.dp, ForgeColors.BorderGlass, RoundedCornerShape(14.dp))
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = label,
                                color = ForgeColors.ElectricCyan,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ElasticClayButton(
                    onClick = { viewModel.launchFullCloudPipeline(project.name) },
                    enabled = !uiState.isDispatchingRender,
                    containerColor = ForgeColors.MoltenOrange,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.RocketLaunch, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (uiState.isDispatchingRender) "Rendering..." else "Re-Render", fontWeight = FontWeight.Bold)
                }

                ElasticGlassOutlinedButton(
                    onClick = { viewModel.exportActiveVideoToGallery() },
                    enabled = activeVideoFile != null,
                    accentColor = ForgeColors.EmeraldOk,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Download, null, tint = ForgeColors.EmeraldOk, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Save MP4", fontSize = 12.sp)
                }

                ElasticGlassOutlinedButton(
                    onClick = {
                        viewModel.createShareVideoIntent()?.let { intent ->
                            context.startActivity(android.content.Intent.createChooser(intent, "Share Forge Video"))
                        } ?: viewModel.showMessage("Render forge_final.mp4 first to share.")
                    },
                    enabled = activeVideoFile != null,
                    accentColor = ForgeColors.ElectricCyan
                ) {
                    Icon(Icons.Rounded.Share, "Share", tint = ForgeColors.ElectricCyan, modifier = Modifier.size(16.dp))
                }
            }
        }

        // 5. NLE Scene Timeline
        item {
            ClayGlassCard(cornerRadius = 20.dp, contentPadding = PaddingValues(13.dp)) {
                Text(
                    text = "NLE TIMELINE TRACKS",
                    color = ForgeColors.TextMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val scenes = storyboard?.scenes.orEmpty()
                    scenes.forEach { scene ->
                        val weight = ((scene.endFrame - scene.startFrame).coerceAtLeast(1)).toFloat()
                        val accent = parseHexColor(scene.accentHex, ForgeColors.MoltenOrange)
                        Surface(
                            onClick = {
                                isPlayingStoryboard = false
                                showCloudPlayer = false
                                currentFrame = scene.startFrame
                            },
                            color = accent.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                            modifier = Modifier.weight(weight)
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    text = scene.title,
                                    color = ForgeColors.TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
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
                    Spacer(Modifier.height(8.dp))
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
                                border = BorderStroke(1.dp, ForgeColors.ElectricCyan.copy(alpha = 0.4f))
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
                .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val pulse = 1f + sin(currentFrame * 0.14f) * 0.1f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.36f), Color.Transparent),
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
