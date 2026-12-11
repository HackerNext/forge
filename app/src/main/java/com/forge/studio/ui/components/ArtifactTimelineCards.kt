package com.forge.studio.ui.components

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Comment
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.forge.studio.domain.model.CloudRenderJob
import com.forge.studio.domain.model.DirectorPlanArtifact
import com.forge.studio.domain.model.ProposalStatus
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.domain.model.ResearchBriefArtifact
import com.forge.studio.domain.model.RuleProposal
import com.forge.studio.domain.model.VideoAspectRatio
import com.forge.studio.ui.theme.ForgeTheme
import java.io.File

@Composable
fun ResearchBriefTimelineCard(
    brief: ResearchBriefArtifact,
    onOpenBrief: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    EditorialCard(
        onClick = onOpenBrief,
        containerColor = palette.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = palette.info,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Research Brief",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
            }
            StatusBadge(
                label = if (brief.groundedWithSearch) "Google Search" else "Brief",
                color = palette.info
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = brief.summary,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )

        if (brief.viralHooks.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Surface(
                color = palette.elevated,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Suggested opening hook",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted
                    )
                    Text(
                        text = "“${brief.viralHooks.first()}”",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${brief.facts.size} facts · ${brief.timeline.size} timeline beats · ${brief.visualEraReferences.size} visual refs",
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = "Open Research Brief",
                tint = palette.accent,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun PlanArtifactTimelineCard(
    plan: DirectorPlanArtifact,
    pendingCommentCount: Int,
    isRendering: Boolean,
    onOpenPlanSheet: () -> Unit,
    onProceed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    EditorialCard(
        onClick = onOpenPlanSheet,
        containerColor = palette.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Description,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = plan.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusBadge(
                label = if (plan.isLocked) "Locked · ${plan.selectedStack.shortLabel}" else plan.selectedStack.shortLabel,
                color = if (plan.isLocked) palette.success else palette.accent
            )
        }

        if (plan.logline.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = plan.logline,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = "${plan.characters.size} characters · ${plan.beats.size} beats · Rev ${plan.revision}",
            style = MaterialTheme.typography.labelMedium,
            color = palette.muted
        )

        if (plan.beats.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.elevated)
                    .clickable { onOpenPlanSheet() }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                plan.beats.take(3).forEach { beat ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "%02d".format(beat.index + 1),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent
                        )
                        Text(
                            text = beat.narrationOrDialogue,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                if (plan.beats.size > 3) {
                    Text(
                        text = "+${plan.beats.size - 3} more beats · Tap to inspect & comment",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted
                    )
                }
            }
        }

        if (pendingCommentCount > 0) {
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Comment,
                    contentDescription = null,
                    tint = palette.warning,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "$pendingCommentCount pending inline comment${if (pendingCommentCount == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.warning
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ElasticGlassOutlinedButton(
                onClick = onOpenPlanSheet,
                modifier = Modifier.weight(1f)
            ) {
                Text("Review Beats", fontSize = 13.sp, maxLines = 1)
            }
            ElasticClayButton(
                onClick = onProceed,
                enabled = !isRendering,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = if (isRendering) "Rendering..." else "Proceed",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun RuleProposalTimelineCard(
    proposal: RuleProposal,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    var draftRule by remember(proposal.id, proposal.ruleText) { mutableStateOf(proposal.ruleText) }

    EditorialCard(
        onClick = onOpenPlanSheet,
        containerColor = palette.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.BookmarkAdd,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Rule Proposal",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
            }
            StatusBadge(
                label = proposal.category,
                color = when (proposal.status) {
                    ProposalStatus.SAVED -> palette.success
                    ProposalStatus.DISMISSED -> palette.muted
                    ProposalStatus.PENDING -> palette.accent
                }
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = proposal.title,
            style = MaterialTheme.typography.titleSmall,
            color = palette.text
        )
        Spacer(Modifier.height(6.dp))

        when (proposal.status) {
            ProposalStatus.PENDING -> {
                OutlinedTextField(
                    value = draftRule,
                    onValueChange = { draftRule = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.hairline,
                        focusedContainerColor = palette.elevated,
                        unfocusedContainerColor = palette.elevated,
                        focusedTextColor = palette.text,
                        unfocusedTextColor = palette.text
                    )
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Dismiss", color = palette.muted)
                    }
                    Spacer(Modifier.width(8.dp))
                    ElasticClayButton(
                        onClick = { onSave(draftRule) },
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                    ) {
                        Text("Save", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }
            ProposalStatus.SAVED -> {
                Text(
                    text = proposal.ruleText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = palette.success,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Saved to persistent rules",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.success
                    )
                }
            }
            ProposalStatus.DISMISSED -> {
                Text(
                    text = "Proposal dismissed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted
                )
            }
        }
    }
}

@Composable
fun VideoArtifactTimelineCard(
    videoPath: String?,
    aspectRatio: VideoAspectRatio,
    latestJob: CloudRenderJob?,
    currentStack: RenderStack,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
    onForkToStack: (RenderStack) -> Unit,
    onOpenArtifactsSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    val validFile = videoPath?.let(::File)?.takeIf { it.exists() }
    var showStackMenu by remember { mutableStateOf(false) }

    EditorialCard(
        onClick = onOpenPlanSheet,
        containerColor = palette.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Video Artifact",
                style = MaterialTheme.typography.titleLarge,
                color = palette.text
            )
            StatusBadge(
                label = latestJob?.renderStack?.shortLabel ?: currentStack.shortLabel,
                color = palette.success,
                showDot = true
            )
        }

        Spacer(Modifier.height(12.dp))

        if (validFile != null) {
            val playerRatio = (aspectRatio.width.toFloat() / aspectRatio.height.toFloat()).coerceIn(9f / 16f, 16f / 9f)
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                InlineExoPlayer(
                    videoPath = validFile.absolutePath,
                    ratio = playerRatio,
                    modifier = if (playerRatio < 1f) {
                        Modifier
                            .widthIn(max = 240.dp)
                            .fillMaxWidth(0.72f)
                            .aspectRatio(playerRatio)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(playerRatio)
                    }
                )
            }
        } else {
            Surface(
                color = palette.elevated,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenArtifactsSheet() }
            ) {
                Text(
                    text = "Video artifact queued or awaiting download. Tap to open Artifacts sheet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }

        if (latestJob != null && latestJob.localFramePaths.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                latestJob.localFramePaths.take(3).forEachIndexed { idx, framePath ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AsyncImage(
                            model = File(framePath),
                            contentDescription = "QA frame ${idx + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(88.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when (idx) {
                                0 -> "15%"
                                1 -> "50%"
                                else -> "85%"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted
                        )
                    }
                }
            }
        }

        latestJob?.report?.let { r ->
            Spacer(Modifier.height(10.dp))
            Text(
                text = "${r.width}x${r.height} · ${String.format("%.1f", r.durationSec)}s · ${r.fileSizeBytes / 1024} KB",
                style = MaterialTheme.typography.labelMedium,
                color = palette.muted
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ElasticClayButton(
                onClick = onSaveToGallery,
                enabled = validFile != null,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Download", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            ElasticGlassOutlinedButton(
                onClick = onShare,
                enabled = validFile != null,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Icon(Icons.Rounded.Share, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Share", fontSize = 12.sp, maxLines = 1)
            }
        }

        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.fillMaxWidth()) {
            ElasticGlassOutlinedButton(
                onClick = { showStackMenu = true },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Icon(Icons.Rounded.CallSplit, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Fork to Another Stack", fontSize = 12.sp, maxLines = 1)
            }

            DropdownMenu(
                expanded = showStackMenu,
                onDismissRequest = { showStackMenu = false },
                containerColor = palette.elevated
            ) {
                RenderStack.entries
                    .filter { it != RenderStack.AUTO }
                    .forEach { stack ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = stack.label,
                                        color = palette.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = stack.description,
                                        color = palette.muted,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            },
                            onClick = {
                                showStackMenu = false
                                onForkToStack(stack)
                            }
                        )
                    }
            }
        }
    }
}

@Composable
fun InlineExoPlayer(
    videoPath: String,
    ratio: Float,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = ForgeTheme.palette

    key(videoPath) {
        val exoPlayer = remember(videoPath) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(File(videoPath))))
                repeatMode = Player.REPEAT_MODE_ALL
                prepare()
                playWhenReady = false
            }
        }

        DisposableEffect(exoPlayer) {
            onDispose { exoPlayer.release() }
        }

        Box(
            modifier = modifier
                .clip(RoundedCornerShape(16.dp))
                .background(palette.codeBg)
                .border(1.dp, palette.hairline, RoundedCornerShape(16.dp))
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                    }
                },
                update = { view -> view.player = exoPlayer },
                modifier = Modifier.matchParentSize()
            )
        }
    }
}
