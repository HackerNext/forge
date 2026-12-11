package com.forge.studio.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.engine.SlashCommandKind
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.DirectorGeminiModel
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.MessageKind
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.MissionStatus
import com.forge.studio.domain.model.ProposalStatus
import com.forge.studio.ui.ArtifactTab
import com.forge.studio.ui.ForgeDestination
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.CollapsibleStepRow
import com.forge.studio.ui.components.FloatingComposerDock
import com.forge.studio.ui.components.HumanErrorCard
import com.forge.studio.ui.components.PlanArtifactTimelineCard
import com.forge.studio.ui.components.ResearchBriefTimelineCard
import com.forge.studio.ui.components.RuleProposalTimelineCard
import com.forge.studio.ui.components.VideoArtifactTimelineCard
import com.forge.studio.ui.theme.ForgeTheme

@Composable
fun MissionThreadScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    val context = LocalContext.current
    val project = uiState.activeProject

    var composerText by rememberSaveable(project.id) { mutableStateOf("") }
    var forceShowSlashMenu by remember { mutableStateOf(false) }
    var showYouTubeDialog by remember { mutableStateOf(false) }
    var youtubeDraft by remember { mutableStateOf("") }

    val listState = rememberLazyListState()
    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { uri -> viewModel.importAttachment(uri) }
    }

    val hasGeminiKey = uiState.engineSettings.geminiApiKey.isNotBlank() ||
        uiState.aiConfig.geminiApiKey.isNotBlank()
    val visibleMessages = remember(project.messages, hasGeminiKey) {
        if (hasGeminiKey) {
            project.messages.filterNot { ProjectLifecycle.isMissingGeminiKeyErrorCard(it) }
        } else {
            project.messages
        }
    }

    LaunchedEffect(visibleMessages.size, uiState.isLocalWorkflowRunning, uiState.isDispatchingRender) {
        val totalItems = listState.layoutInfo.totalItemsCount
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        } else if (visibleMessages.isNotEmpty()) {
            listState.animateScrollToItem(visibleMessages.lastIndex)
        }
    }

    val isEmptyThread = visibleMessages.isEmpty() &&
        project.researchBrief == null &&
        project.planArtifact == null &&
        ProjectLifecycle.resolvedVideoPathForMission(project) == null &&
        !uiState.isDispatchingRender &&
        !uiState.isLocalWorkflowRunning

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        if (isEmptyThread) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                EmptyMissionEditorialHero(
                    hasActiveRules = uiState.learnedRules.count { it.enabled },
                    onQuickAction = { prompt ->
                        viewModel.submitComposerInput(prompt)
                    },
                    onOpenYouTubeClone = {
                        youtubeDraft = project.referenceUrl
                        showYouTubeDialog = true
                    }
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (!project.forkedFromTitle.isNullOrBlank()) {
                    item(key = "fork_origin") {
                        Text(
                            text = "Forked from ${project.forkedFromTitle} · ${project.renderStack.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.muted,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }

                items(visibleMessages, key = { "${project.id}_${it.id}" }) { msg ->
                    TimelineItemView(
                        message = msg,
                        project = project,
                        uiState = uiState,
                        viewModel = viewModel,
                        onShareVideo = {
                            viewModel.createShareVideoIntent()?.let { intent ->
                                context.startActivity(Intent.createChooser(intent, "Share Forge Video"))
                            } ?: viewModel.showMessage("No video available to share yet.")
                        }
                    )
                }

                // Live local workflow or cloud render progress indicator at bottom of thread
                if (uiState.isLocalWorkflowRunning || uiState.isDispatchingRender) {
                    item(key = "live_progress") {
                        LivePipelineStatusBanner(
                            isCloud = uiState.isDispatchingRender,
                            label = if (uiState.isDispatchingRender) {
                                uiState.agentStatusMessage
                            } else {
                                uiState.localWorkflowLabel.ifBlank { "Working..." }
                            },
                            onCancel = {
                                if (uiState.isDispatchingRender) viewModel.cancelActiveRender()
                                else viewModel.cancelLocalWorkflow()
                            }
                        )
                    }
                }
            }
        }

        // Docked /btw, slash menu, /grill-me card, pending comments chip, and floating composer
        FloatingComposerDock(
            inputText = composerText,
            onInputTextChange = { composerText = it },
            forceShowSlashMenu = forceShowSlashMenu,
            onToggleSlashMenu = { forceShowSlashMenu = it },
            grillSession = project.grillSession,
            btwOverlay = uiState.btwOverlay,
            pendingComments = project.pendingPlanComments,
            selectedStack = project.renderStack,
            selectedModel = DirectorGeminiModel.fromModelId(project.selectedGeminiModelId),
            executionMode = project.executionMode,
            referenceUrl = project.referenceUrl,
            attachments = project.attachments,
            isLocalWorkflowRunning = uiState.isLocalWorkflowRunning,
            onSelectStack = { viewModel.setRenderStack(it) },
            onSelectModel = { viewModel.setSelectedGeminiModel(it) },
            onSelectMode = { viewModel.setExecutionMode(it) },
            onOpenAttachYouTube = {
                youtubeDraft = project.referenceUrl
                showYouTubeDialog = true
            },
            onOpenAttachMedia = {
                mediaPicker.launch(arrayOf("video/*", "image/*", "audio/*"))
            },
            onClearReferenceUrl = { viewModel.setReferenceUrl("") },
            onRemoveAttachment = { viewModel.removeAttachment(it) },
            onSelectSlashCommand = { cmd ->
                when (cmd) {
                    SlashCommandKind.FORK -> {
                        composerText = ""
                        viewModel.forkMission()
                    }
                    else -> {
                        composerText = "${cmd.command} "
                    }
                }
            },
            onAnswerGrill = { viewModel.answerGrillQuestion(it) },
            onSkipGrill = { viewModel.skipGrillQuestion() },
            onDismissGrill = { viewModel.dismissGrillSession() },
            onDraftPlanFromGrill = { viewModel.draftPlanFromGrill() },
            onRenderNowFromGrill = { viewModel.renderNowFromGrill() },
            onDismissBtw = { viewModel.dismissBtwOverlay() },
            onRefineWithComments = { viewModel.refinePlanWithPendingComments() },
            onClearComments = { viewModel.clearPendingPlanComments() },
            onStopLocalWorkflow = { viewModel.cancelLocalWorkflow() },
            onSubmit = {
                val toSend = composerText
                composerText = ""
                forceShowSlashMenu = false
                viewModel.submitComposerInput(toSend)
            }
        )
    }

    if (showYouTubeDialog) {
        AlertDialog(
            onDismissRequest = { showYouTubeDialog = false },
            containerColor = palette.surface,
            title = {
                Text(
                    text = "Attach YouTube Reference",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Paste a YouTube video or Short URL to clone pacing, tone, or reference style.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted
                    )
                    OutlinedTextField(
                        value = youtubeDraft,
                        onValueChange = { youtubeDraft = it },
                        placeholder = { Text("https://youtube.com/shorts/...") },
                        singleLine = true,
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
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setReferenceUrl(youtubeDraft)
                    showYouTubeDialog = false
                    if (youtubeDraft.isNotBlank() && composerText.isBlank()) {
                        composerText = "/plan Clone structure & energy from this reference"
                    }
                }) {
                    Text("Attach", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showYouTubeDialog = false }) {
                    Text("Cancel", color = palette.muted)
                }
            }
        )
    }
}

@Composable
private fun EmptyMissionEditorialHero(
    hasActiveRules: Int,
    onQuickAction: (String) -> Unit,
    onOpenYouTubeClone: () -> Unit
) {
    val palette = ForgeTheme.palette
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.widthIn(max = 420.dp)
    ) {
        Text(
            text = "What story are we directing?",
            style = MaterialTheme.typography.displaySmall,
            color = palette.text,
            textAlign = TextAlign.Center
        )
        Text(
            text = "Research verified facts, align on visual direction, review beat-by-beat plans, and dispatch to the cloud.",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
            textAlign = TextAlign.Center
        )

        if (hasActiveRules > 0) {
            Text(
                text = "$hasActiveRules active /learn rule${if (hasActiveRules == 1) "" else "s"} armed",
                style = MaterialTheme.typography.labelMedium,
                color = palette.accent
            )
        }

        Spacer(Modifier.height(4.dp))

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            QuickActionEditorialPill(
                icon = Icons.Rounded.AutoAwesome,
                text = "/grill-me a dark history Short",
                onClick = { onQuickAction("/grill-me a dark history Short") }
            )
            QuickActionEditorialPill(
                icon = Icons.Rounded.Search,
                text = "/research a true crime story",
                onClick = { onQuickAction("/research a true crime story") }
            )
            QuickActionEditorialPill(
                icon = Icons.Rounded.Link,
                text = "Clone a YouTube reference",
                onClick = onOpenYouTubeClone
            )
        }
    }
}

@Composable
private fun QuickActionEditorialPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    onClick: () -> Unit
) {
    val palette = ForgeTheme.palette
    Surface(
        onClick = onClick,
        color = palette.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TimelineItemView(
    message: AgentMessage,
    project: ForgeProject,
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    onShareVideo: () -> Unit
) {
    val palette = ForgeTheme.palette

    when (message.kind) {
        MessageKind.STEP_LOG -> {
            CollapsibleStepRow(
                summary = message.stepSummary.ifBlank { message.content },
                details = message.stepDetails
            )
        }

        MessageKind.ERROR_CARD -> {
            HumanErrorCard(
                title = message.errorTitle,
                message = message.content,
                suggestion = message.errorSuggestion,
                onOpenSettings = { viewModel.openDestination(ForgeDestination.SETTINGS) },
                onDismiss = { viewModel.dismissErrorCard(message.id) }
            )
        }

        MessageKind.RESEARCH_ARTIFACT -> {
            val brief = project.researchBrief
            if (brief != null) {
                ResearchBriefTimelineCard(
                    brief = brief,
                    onOpenBrief = { viewModel.openArtifactsSheet(ArtifactTab.RESEARCH) }
                )
            }
        }

        MessageKind.PLAN_ARTIFACT -> {
            val plan = project.planArtifact
            if (plan != null) {
                PlanArtifactTimelineCard(
                    plan = plan,
                    pendingCommentCount = project.pendingPlanComments.size,
                    isRendering = uiState.isDispatchingRender,
                    onOpenPlanSheet = { viewModel.openArtifactsSheet(ArtifactTab.PLAN) },
                    onProceed = { viewModel.proceedWithPlanArtifact() }
                )
            }
        }

        MessageKind.RULE_PROPOSAL -> {
            val proposal = project.ruleProposals.firstOrNull { it.id == message.ruleProposalId }
                ?: project.ruleProposals.lastOrNull()
            if (proposal != null) {
                RuleProposalTimelineCard(
                    proposal = proposal,
                    onSave = { edited -> viewModel.acceptRuleProposal(proposal.id, edited) },
                    onDismiss = { viewModel.dismissRuleProposal(proposal.id) }
                )
            }
        }

        MessageKind.VIDEO_ARTIFACT -> {
            val matchingJob = message.runId?.let { id ->
                project.renderJobs.firstOrNull {
                    it.runId == id &&
                        it.projectId == project.id &&
                        it.status == CloudRunStatus.COMPLETED_SUCCESS
                }
            }
            val scopedVideoPath = matchingJob?.localVideoPath?.takeIf {
                project.missionStatus != MissionStatus.FAILED && java.io.File(it).exists()
            }
            if (matchingJob != null && scopedVideoPath != null) {
                VideoArtifactTimelineCard(
                    videoPath = scopedVideoPath,
                    aspectRatio = project.aspectRatio,
                    latestJob = matchingJob,
                    currentStack = project.renderStack,
                    onSaveToGallery = { viewModel.exportActiveVideoToGallery() },
                    onShare = onShareVideo,
                    onForkToStack = { stack -> viewModel.forkMission(targetStack = stack) },
                    onOpenArtifactsSheet = { viewModel.openArtifactsSheet(ArtifactTab.VIDEO) }
                )
            }
        }

        MessageKind.TEXT -> {
            when (message.role) {
                MessageRole.USER -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Surface(
                            color = palette.elevated,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, palette.hairline),
                            modifier = Modifier.widthIn(max = 310.dp)
                        ) {
                            Text(
                                text = message.content,
                                style = MaterialTheme.typography.bodyLarge,
                                color = palette.text,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
                MessageRole.ASSISTANT -> {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.text,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                    )
                }
                MessageRole.SYSTEM_EVENT -> {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.muted,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LivePipelineStatusBanner(
    isCloud: Boolean,
    label: String,
    onCancel: () -> Unit
) {
    val palette = ForgeTheme.palette
    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = palette.accent
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = if (isCloud) "Cancel render" else "Stop",
                        tint = palette.muted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = palette.accent,
                trackColor = palette.hairline
            )
        }
    }
}
