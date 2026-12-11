package com.forge.studio.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Comment
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.model.DirectorPlanArtifact
import com.forge.studio.domain.model.PlanBeat
import com.forge.studio.domain.model.PlanComment
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.domain.model.ResearchBriefArtifact
import com.forge.studio.ui.ArtifactTab
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.EditorialCard
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.components.InlineExoPlayer
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.theme.ForgeTheme
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtifactsBottomSheet(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    onDismiss: () -> Unit
) {
    val palette = ForgeTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val project = uiState.activeProject

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.background,
        contentColor = palette.text
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Artifacts",
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.text
                    )
                    Text(
                        text = project.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = palette.muted)
                }
            }

            Spacer(Modifier.height(8.dp))

            // Artifact Tab Switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ArtifactTab.entries.forEach { tab ->
                    val countSuffix = when (tab) {
                        ArtifactTab.PLAN -> project.planArtifact?.let { " (${it.beats.size})" }.orEmpty()
                        ArtifactTab.RESEARCH -> project.researchBrief?.let { " (${it.facts.size})" }.orEmpty()
                        ArtifactTab.VIDEO -> if (ProjectLifecycle.resolvedVideoPathForMission(project) != null) " · 1" else ""
                        ArtifactTab.WORKSPACE -> ""
                    }
                    ElasticClayChip(
                        label = "${tab.label}$countSuffix",
                        selected = uiState.activeArtifactTab == tab,
                        onClick = { viewModel.selectArtifactTab(tab) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = palette.hairline, thickness = 1.dp)

            when (uiState.activeArtifactTab) {
                ArtifactTab.PLAN -> PlanArtifactSheetContent(
                    plan = project.planArtifact,
                    pendingComments = project.pendingPlanComments,
                    isRendering = uiState.isDispatchingRender,
                    onAddComment = { beatIdx, label, comment ->
                        viewModel.addPlanComment(beatIdx, label, comment)
                    },
                    onRemoveComment = { viewModel.removePlanComment(it) },
                    onRefinePlan = {
                        viewModel.refinePlanWithPendingComments()
                        onDismiss()
                    },
                    onProceed = { viewModel.proceedWithPlanArtifact() },
                    onDraftPlan = {
                        viewModel.runPlanDraftOrRefine()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )

                ArtifactTab.RESEARCH -> ResearchBriefSheetContent(
                    brief = project.researchBrief,
                    onRunResearch = {
                        viewModel.runResearch()
                        onDismiss()
                    },
                    onDraftPlanWithHook = { hook ->
                        viewModel.runPlanDraftOrRefine("Use opening hook: $hook")
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )

                ArtifactTab.VIDEO -> VideoArtifactSheetContent(
                    uiState = uiState,
                    viewModel = viewModel,
                    modifier = Modifier.weight(1f)
                )

                ArtifactTab.WORKSPACE -> CodeIdeScreen(
                    uiState = uiState,
                    viewModel = viewModel,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun PlanArtifactSheetContent(
    plan: DirectorPlanArtifact?,
    pendingComments: List<PlanComment>,
    isRendering: Boolean,
    onAddComment: (Int?, String, String) -> Unit,
    onRemoveComment: (String) -> Unit,
    onRefinePlan: () -> Unit,
    onProceed: () -> Unit,
    onDraftPlan: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    var activeCommentBeatIdx by remember { mutableStateOf<Int?>(null) }

    if (plan == null) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "No Plan Artifact yet",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
                Text(
                    text = "Run /plan or submit a prompt to generate the Character Bible and shot-by-shot beats.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted
                )
                ElasticClayButton(onClick = onDraftPlan) {
                    Text("Draft Plan")
                }
            }
        }
        return
    }

    Column(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                EditorialCard(containerColor = palette.surface) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = plan.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.text,
                            modifier = Modifier.weight(1f)
                        )
                        StatusBadge(
                            label = plan.selectedStack.label,
                            color = palette.accent
                        )
                    }
                    if (plan.logline.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = plan.logline,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary
                        )
                    }
                    if (plan.audioDirection.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Audio · ${plan.audioDirection}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.muted
                        )
                    }
                }
            }

            if (plan.characters.isNotEmpty()) {
                item {
                    Text(
                        text = "Character Bible",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                itemsIndexed(plan.characters, key = { idx, ch -> "${idx}_${ch.name}" }) { _, ch ->
                    EditorialCard(containerColor = palette.surface) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = ch.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.text
                            )
                            StatusBadge(label = ch.role, color = palette.info)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = ch.appearance,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        if (ch.voiceTone.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Voice: ${ch.voiceTone}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Shot-by-Shot Beats (${plan.beats.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text
                    )
                    Text(
                        text = "Tap beat to comment",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted
                    )
                }
            }

            items(plan.beats, key = { it.index }) { beat ->
                val beatComments = pendingComments.filter { it.beatIndex == beat.index }
                PlanBeatRowCard(
                    beat = beat,
                    comments = beatComments,
                    isCommenting = activeCommentBeatIdx == beat.index,
                    onToggleCommentBox = {
                        activeCommentBeatIdx = if (activeCommentBeatIdx == beat.index) null else beat.index
                    },
                    onSaveComment = { commentText ->
                        onAddComment(beat.index, "Beat %02d".format(beat.index + 1), commentText)
                        activeCommentBeatIdx = null
                    },
                    onRemoveComment = onRemoveComment
                )
            }
        }

        // Bottom Sticky CTA Bar inside Plan Sheet
        Surface(
            color = palette.surface,
            border = BorderStroke(1.dp, palette.hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (pendingComments.isNotEmpty()) {
                    ElasticGlassOutlinedButton(
                        onClick = onRefinePlan,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Refine (${pendingComments.size})", fontSize = 13.sp, maxLines = 1)
                    }
                }
                ElasticClayButton(
                    onClick = onProceed,
                    enabled = !isRendering,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (isRendering) "Rendering..." else "Proceed",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanBeatRowCard(
    beat: PlanBeat,
    comments: List<PlanComment>,
    isCommenting: Boolean,
    onToggleCommentBox: () -> Unit,
    onSaveComment: (String) -> Unit,
    onRemoveComment: (String) -> Unit
) {
    val palette = ForgeTheme.palette
    var draftComment by remember(beat.index, isCommenting) { mutableStateOf("") }

    EditorialCard(
        onClick = onToggleCommentBox,
        containerColor = palette.surface,
        showHairline = true,
        hairlineColor = if (comments.isNotEmpty() || isCommenting) palette.accent.copy(alpha = 0.5f) else palette.hairline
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
                Text(
                    text = "%02d".format(beat.index + 1),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.accent
                )
                Text(
                    text = beat.title.ifBlank { "Beat ${beat.index + 1}" },
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${beat.speaker} · ${String.format("%.1fs", beat.durationSec)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted
                )
                Icon(
                    imageVector = Icons.Rounded.Comment,
                    contentDescription = "Add inline comment",
                    tint = if (comments.isNotEmpty() || isCommenting) palette.accent else palette.muted,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = beat.narrationOrDialogue,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.text
        )

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Framing: ${beat.shotFraming} · Camera: ${beat.cameraMotion} · SFX: ${beat.sfxCue}",
            style = MaterialTheme.typography.labelSmall,
            color = palette.muted
        )

        comments.forEach { c ->
            Spacer(Modifier.height(8.dp))
            Surface(
                color = palette.accentSoft,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = c.commentText,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Delete comment",
                        tint = palette.muted,
                        modifier = Modifier
                            .size(15.dp)
                            .clickable { onRemoveComment(c.id) }
                    )
                }
            }
        }

        AnimatedVisibility(visible = isCommenting) {
            Column(
                modifier = Modifier.padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draftComment,
                    onValueChange = { draftComment = it },
                    placeholder = { Text("Add note for Beat %02d...".format(beat.index + 1), fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.hairline,
                        focusedContainerColor = palette.elevated,
                        unfocusedContainerColor = palette.elevated,
                        focusedTextColor = palette.text,
                        unfocusedTextColor = palette.text
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onToggleCommentBox) {
                        Text("Cancel", color = palette.muted)
                    }
                    Spacer(Modifier.width(6.dp))
                    ElasticClayButton(
                        onClick = {
                            if (draftComment.isNotBlank()) {
                                onSaveComment(draftComment)
                                draftComment = ""
                            }
                        },
                        enabled = draftComment.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text("Save Comment", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResearchBriefSheetContent(
    brief: ResearchBriefArtifact?,
    onRunResearch: () -> Unit,
    onDraftPlanWithHook: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    if (brief == null) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "No Research Brief yet",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
                Text(
                    text = "Use /research to gather verified facts, timelines, and visual era references.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted
                )
                ElasticClayButton(onClick = onRunResearch) {
                    Text("Run Research")
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            EditorialCard(containerColor = palette.surface) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = brief.topic,
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    StatusBadge(
                        label = if (brief.groundedWithSearch) "Google Search" else "Standard",
                        color = palette.info
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = brief.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
            }
        }

        if (brief.viralHooks.isNotEmpty()) {
            item {
                Text(
                    text = "Opening Hooks",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
            }
            itemsIndexed(brief.viralHooks, key = { idx, _ -> "hook_$idx" }) { _, hook ->
                EditorialCard(
                    onClick = { onDraftPlanWithHook(hook) },
                    containerColor = palette.surface
                ) {
                    Text(
                        text = "“$hook”",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.text
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Tap to draft Plan Artifact with this hook",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent
                    )
                }
            }
        }

        if (brief.facts.isNotEmpty()) {
            item {
                Text(
                    text = "Verified Facts (${brief.facts.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
            }
            itemsIndexed(brief.facts, key = { idx, fact -> "fact_${idx}_${fact.title}" }) { _, fact ->
                EditorialCard(containerColor = palette.surface) {
                    Text(
                        text = fact.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.text
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = fact.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    if (fact.sourceUrl.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = fact.sourceUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.info,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (brief.timeline.isNotEmpty()) {
            item {
                Text(
                    text = "Timeline",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
            }
            item {
                EditorialCard(containerColor = palette.surface) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        brief.timeline.forEach { ev ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = ev.eraOrDate,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.accent,
                                    modifier = Modifier.widthIn(min = 64.dp, max = 100.dp)
                                )
                                Text(
                                    text = ev.event,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (brief.visualEraReferences.isNotEmpty()) {
            item {
                Text(
                    text = "Visual Era References",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
            }
            item {
                EditorialCard(containerColor = palette.surface) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        brief.visualEraReferences.forEach { ref ->
                            Text(
                                text = "• $ref",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoArtifactSheetContent(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    val context = LocalContext.current
    val project = uiState.activeProject
    val latestJob = ProjectLifecycle.resolvedSuccessfulJobForMission(project)
        ?: project.renderJobs.firstOrNull { it.projectId == project.id }
    val videoPath = ProjectLifecycle.resolvedVideoPathForMission(project)
    val validFile = videoPath?.let(::File)?.takeIf { it.exists() }
    var showForkMenu by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (validFile != null) {
            item {
                val ratio = (project.aspectRatio.width.toFloat() / project.aspectRatio.height.toFloat())
                    .coerceIn(9f / 16f, 16f / 9f)
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    InlineExoPlayer(
                        videoPath = validFile.absolutePath,
                        ratio = ratio,
                        modifier = if (ratio < 1f) {
                            Modifier
                                .widthIn(max = 260.dp)
                                .fillMaxWidth(0.76f)
                                .aspectRatio(ratio)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio)
                        }
                    )
                }
            }
        } else {
            item {
                EditorialCard(containerColor = palette.surface) {
                    Text(
                        text = "No rendered MP4 yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Approve your Plan Artifact with Proceed or run /fast to render in the cloud.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted
                    )
                }
            }
        }

        if (latestJob != null && latestJob.localFramePaths.isNotEmpty()) {
            item {
                Text(
                    text = "QA Keyframes",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    latestJob.localFramePaths.take(3).forEachIndexed { idx, path ->
                        AsyncImage(
                            model = File(path),
                            contentDescription = "QA frame ${idx + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .height(110.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ElasticClayButton(
                    onClick = { viewModel.exportActiveVideoToGallery() },
                    enabled = validFile != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save MP4", fontSize = 13.sp)
                }
                ElasticGlassOutlinedButton(
                    onClick = {
                        viewModel.createShareVideoIntent()?.let { intent ->
                            context.startActivity(Intent.createChooser(intent, "Share Forge Video"))
                        } ?: viewModel.showMessage("No video ready to share.")
                    },
                    enabled = validFile != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Share, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share", fontSize = 13.sp)
                }
            }
        }

        item {
            Box(modifier = Modifier.fillMaxWidth()) {
                ElasticGlassOutlinedButton(
                    onClick = { showForkMenu = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.CallSplit, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Fork to Another Stack", fontSize = 13.sp)
                }
                DropdownMenu(
                    expanded = showForkMenu,
                    onDismissRequest = { showForkMenu = false },
                    containerColor = palette.surface
                ) {
                    RenderStack.entries.filter { it != RenderStack.AUTO }.forEach { stack ->
                        DropdownMenuItem(
                            text = { Text(stack.label, color = palette.text) },
                            onClick = {
                                showForkMenu = false
                                viewModel.forkMission(targetStack = stack)
                            }
                        )
                    }
                }
            }
        }

        latestJob?.runId?.let { runId ->
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ElasticGlassOutlinedButton(
                        onClick = { viewModel.loadRunLogs(runId) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Visibility, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Run Logs", fontSize = 12.sp)
                    }
                    ElasticGlassOutlinedButton(
                        onClick = { viewModel.downloadRunArtifactManually(runId) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Re-Fetch", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
