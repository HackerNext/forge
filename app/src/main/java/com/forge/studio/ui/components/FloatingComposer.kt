package com.forge.studio.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Comment
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.domain.engine.SlashCommandKind
import com.forge.studio.domain.engine.SlashCommandParser
import com.forge.studio.domain.model.DirectorGeminiModel
import com.forge.studio.domain.model.ExecutionMode
import com.forge.studio.domain.model.GrillSession
import com.forge.studio.domain.model.MediaAttachment
import com.forge.studio.domain.model.PlanComment
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.ui.BtwOverlayState
import com.forge.studio.ui.theme.ForgeTheme

@Composable
fun FloatingComposerDock(
    inputText: String,
    onInputTextChange: (String) -> Unit,
    forceShowSlashMenu: Boolean,
    onToggleSlashMenu: (Boolean) -> Unit,
    grillSession: GrillSession?,
    btwOverlay: BtwOverlayState?,
    pendingComments: List<PlanComment>,
    selectedStack: RenderStack,
    selectedModel: DirectorGeminiModel,
    executionMode: ExecutionMode,
    referenceUrl: String,
    attachments: List<MediaAttachment>,
    isLocalWorkflowRunning: Boolean,
    onSelectStack: (RenderStack) -> Unit,
    onSelectModel: (DirectorGeminiModel) -> Unit,
    onSelectMode: (ExecutionMode) -> Unit,
    onOpenAttachYouTube: () -> Unit,
    onOpenAttachMedia: () -> Unit,
    onClearReferenceUrl: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSelectSlashCommand: (SlashCommandKind) -> Unit,
    onAnswerGrill: (String) -> Unit,
    onSkipGrill: () -> Unit,
    onDismissGrill: () -> Unit,
    onDraftPlanFromGrill: () -> Unit,
    onRenderNowFromGrill: () -> Unit,
    onDismissBtw: () -> Unit,
    onRefineWithComments: () -> Unit,
    onClearComments: () -> Unit,
    onStopLocalWorkflow: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    val autoSlashMatches = remember(inputText) {
        if (SlashCommandParser.shouldShowPalette(inputText)) {
            SlashCommandParser.matchingCommands(inputText)
        } else {
            emptyList()
        }
    }
    val visibleSlashCommands = when {
        autoSlashMatches.isNotEmpty() -> autoSlashMatches
        forceShowSlashMenu -> SlashCommandParser.allCommands()
        else -> emptyList()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Lightweight /btw Side-Question Overlay Card (never interrupts cloud render)
        AnimatedVisibility(
            visible = btwOverlay != null,
            enter = fadeIn() + slideInVertically { it / 4 },
            exit = fadeOut() + slideOutVertically { it / 4 }
        ) {
            btwOverlay?.let { btw ->
                BtwSideAnswerCard(
                    state = btw,
                    onDismiss = onDismissBtw
                )
            }
        }

        // 2. Floating Slash-Command Menu
        AnimatedVisibility(
            visible = visibleSlashCommands.isNotEmpty(),
            enter = fadeIn() + slideInVertically { it / 4 },
            exit = fadeOut() + slideOutVertically { it / 4 }
        ) {
            SlashCommandMenuCard(
                commands = visibleSlashCommands,
                onSelect = { cmd ->
                    onToggleSlashMenu(false)
                    onSelectSlashCommand(cmd)
                }
            )
        }

        // 3. Antigravity /grill-me Question Card docked directly above composer
        AnimatedVisibility(
            visible = grillSession != null,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 }
        ) {
            grillSession?.let { session ->
                GrillQuestionDockCard(
                    session = session,
                    onAnswer = onAnswerGrill,
                    onSkip = onSkipGrill,
                    onDismiss = onDismissGrill,
                    onDraftPlan = onDraftPlanFromGrill,
                    onRenderNow = onRenderNowFromGrill
                )
            }
        }

        // 4. Dismissible "N Comments" chip directly above composer (Antigravity UX)
        AnimatedVisibility(visible = pendingComments.isNotEmpty()) {
            PendingCommentsChip(
                count = pendingComments.size,
                onRefine = onRefineWithComments,
                onClear = onClearComments
            )
        }

        // 5. Single Floating Composer Container (rounded 24dp, inset horizontally)
        Surface(
            color = palette.elevated,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, palette.hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (referenceUrl.isNotBlank() || attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (referenceUrl.isNotBlank()) {
                            ContextAttachmentChip(
                                label = referenceUrl.removePrefix("https://").removePrefix("http://").take(32),
                                onRemove = onClearReferenceUrl
                            )
                        }
                        attachments.forEach { att ->
                            ContextAttachmentChip(
                                label = att.displayName.take(24),
                                onRemove = { onRemoveAttachment(att.id) }
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 38.dp, max = 120.dp)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (inputText.isEmpty()) {
                        Text(
                            text = "Describe your video, or type / for commands...",
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = inputText,
                        onValueChange = { next ->
                            if (!next.startsWith("/") && forceShowSlashMenu) {
                                onToggleSlashMenu(false)
                            }
                            onInputTextChange(next)
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.text),
                        cursorBrush = SolidColor(palette.accent),
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Compact inline pill row + single terracotta send button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ComposerPillButton(
                            label = "/",
                            highlighted = forceShowSlashMenu || visibleSlashCommands.isNotEmpty(),
                            onClick = { onToggleSlashMenu(!forceShowSlashMenu) }
                        )

                        AttachMenuPill(
                            onAttachYouTube = onOpenAttachYouTube,
                            onAttachMedia = onOpenAttachMedia
                        )

                        StackSelectorPill(
                            selectedStack = selectedStack,
                            onSelectStack = onSelectStack
                        )

                        ModelSelectorPill(
                            selectedModel = selectedModel,
                            onSelectModel = onSelectModel
                        )

                        ModeSelectorPill(
                            selectedMode = executionMode,
                            onSelectMode = onSelectMode
                        )
                    }

                    Spacer(Modifier.width(8.dp))

                    val canSend = inputText.isNotBlank() && !isLocalWorkflowRunning
                    Surface(
                        onClick = {
                            if (isLocalWorkflowRunning) onStopLocalWorkflow()
                            else if (canSend) onSubmit()
                        },
                        enabled = isLocalWorkflowRunning || canSend,
                        color = if (isLocalWorkflowRunning || canSend) palette.accent else palette.surface,
                        shape = CircleShape,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isLocalWorkflowRunning) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                                contentDescription = if (isLocalWorkflowRunning) "Stop" else "Send",
                                tint = if (isLocalWorkflowRunning || canSend) palette.onAccent else palette.muted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlashCommandMenuCard(
    commands: List<SlashCommandKind>,
    onSelect: (SlashCommandKind) -> Unit
) {
    val palette = ForgeTheme.palette
    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, palette.hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            commands.forEachIndexed { idx, cmd ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(cmd) }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = cmd.command,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = palette.accent,
                        modifier = Modifier.width(82.dp)
                    )
                    Text(
                        text = cmd.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (idx < commands.lastIndex) {
                    HorizontalDivider(color = palette.hairline, thickness = 0.5.dp)
                }
            }
        }
    }
}

@Composable
private fun GrillQuestionDockCard(
    session: GrillSession,
    onAnswer: (String) -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
    onDraftPlan: () -> Unit,
    onRenderNow: () -> Unit
) {
    val palette = ForgeTheme.palette
    var showOtherInput by remember(session.currentQuestion?.id) { mutableStateOf(false) }
    var otherText by remember(session.currentQuestion?.id) { mutableStateOf("") }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, palette.hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val badgeText = when {
                    session.isLoadingNext -> "Preparing question..."
                    session.isAligned -> "Aligned · Ready"
                    session.currentQuestion != null ->
                        "Q${session.currentQuestion.stepIndex} of ${session.currentQuestion.totalEstimatedSteps} · ${session.currentQuestion.category}"
                    else -> "/grill-me"
                }
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.accent
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close grill card",
                        tint = palette.muted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            when {
                session.isLoadingNext -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = palette.accent
                        )
                        Text(
                            text = "Evaluating your concept...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary
                        )
                    }
                }

                session.isAligned -> {
                    Text(
                        text = "Direction aligned",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text
                    )
                    if (session.alignmentSummary.isNotBlank()) {
                        Text(
                            text = session.alignmentSummary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ElasticGlassOutlinedButton(
                            onClick = onRenderNow,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Render Now", fontSize = 13.sp, maxLines = 1)
                        }
                        ElasticClayButton(
                            onClick = onDraftPlan,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Draft Plan", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }

                session.currentQuestion != null -> {
                    val q = session.currentQuestion
                    Text(
                        text = q.prompt,
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        q.options.forEach { option ->
                            Surface(
                                onClick = { onAnswer(option.label) },
                                color = if (option.isRecommended) palette.accentSoft else palette.elevated,
                                shape = RoundedCornerShape(12.dp),
                                border = if (option.isRecommended) {
                                    BorderStroke(1.dp, palette.accent.copy(alpha = 0.45f))
                                } else {
                                    null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = option.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = palette.text,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (option.isRecommended) {
                                            Text(
                                                text = "(Recommended)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.accent
                                            )
                                        }
                                    }
                                    if (option.detail.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = option.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.muted
                                        )
                                    }
                                }
                            }
                        }

                        if (!showOtherInput) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    onClick = { showOtherInput = true },
                                    color = palette.elevated,
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = "Other (write your answer)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                                TextButton(onClick = onSkip) {
                                    Text("Skip", color = palette.muted, fontSize = 12.sp)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = otherText,
                                    onValueChange = { otherText = it },
                                    placeholder = { Text("Write your answer...", fontSize = 13.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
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
                                Surface(
                                    onClick = {
                                        if (otherText.isNotBlank()) {
                                            val ans = otherText
                                            otherText = ""
                                            onAnswer(ans)
                                        }
                                    },
                                    enabled = otherText.isNotBlank(),
                                    color = if (otherText.isNotBlank()) palette.accent else palette.elevated,
                                    shape = CircleShape,
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = "Submit answer",
                                            tint = if (otherText.isNotBlank()) palette.onAccent else palette.muted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = onSkip) {
                                    Text("Skip", color = palette.muted, fontSize = 12.sp)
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
private fun BtwSideAnswerCard(
    state: BtwOverlayState,
    onDismiss: () -> Unit
) {
    val palette = ForgeTheme.palette
    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, palette.hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "/btw · Side answer (off-record)",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.info
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss /btw",
                        tint = palette.muted,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Text(
                text = state.question,
                style = MaterialTheme.typography.titleSmall,
                color = palette.text
            )
            when {
                state.isLoading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = palette.accent
                        )
                        Text(
                            text = "Thinking...",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted
                        )
                    }
                }
                state.error != null -> {
                    Text(
                        text = state.error.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.error
                    )
                }
                else -> {
                    Text(
                        text = state.answer,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingCommentsChip(
    count: Int,
    onRefine: () -> Unit,
    onClear: () -> Unit
) {
    val palette = ForgeTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Surface(
            color = palette.accentSoft,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.4f))
        ) {
            Row(
                modifier = Modifier
                    .clickable { onRefine() }
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Comment,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "$count Comment${if (count == 1) "" else "s"} · Apply to plan",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent
                )
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable { onClear() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear comments",
                        tint = palette.accent,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposerPillButton(
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    val palette = ForgeTheme.palette
    Surface(
        onClick = onClick,
        color = if (highlighted) palette.accentSoft else palette.surface,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(
            1.dp,
            if (highlighted) palette.accent.copy(alpha = 0.5f) else palette.hairline
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (highlighted) palette.accent else palette.textSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun AttachMenuPill(
    onAttachYouTube: () -> Unit,
    onAttachMedia: () -> Unit
) {
    val palette = ForgeTheme.palette
    var expanded by remember { mutableStateOf(false) }

    Box {
        Surface(
            onClick = { expanded = true },
            color = palette.surface,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, palette.hairline)
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Attach YouTube URL or media",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = palette.surface
        ) {
            DropdownMenuItem(
                text = { Text("Attach YouTube Reference URL", color = palette.text) },
                leadingIcon = { Icon(Icons.Rounded.Link, null, tint = palette.accent) },
                onClick = {
                    expanded = false
                    onAttachYouTube()
                }
            )
            DropdownMenuItem(
                text = { Text("Attach Video / Image / Audio", color = palette.text) },
                onClick = {
                    expanded = false
                    onAttachMedia()
                }
            )
        }
    }
}

@Composable
private fun StackSelectorPill(
    selectedStack: RenderStack,
    onSelectStack: (RenderStack) -> Unit
) {
    val palette = ForgeTheme.palette
    var expanded by remember { mutableStateOf(false) }

    Box {
        ComposerPillButton(
            label = selectedStack.shortLabel,
            highlighted = selectedStack != RenderStack.AUTO,
            onClick = { expanded = true }
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = palette.surface
        ) {
            RenderStack.entries.forEach { stack ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = stack.label,
                                color = if (stack == selectedStack) palette.accent else palette.text,
                                fontWeight = if (stack == selectedStack) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Text(
                                text = stack.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectStack(stack)
                    }
                )
            }
        }
    }
}

@Composable
private fun ModelSelectorPill(
    selectedModel: DirectorGeminiModel,
    onSelectModel: (DirectorGeminiModel) -> Unit
) {
    val palette = ForgeTheme.palette
    var expanded by remember { mutableStateOf(false) }

    Box {
        ComposerPillButton(
            label = selectedModel.shortLabel,
            highlighted = false,
            onClick = { expanded = true }
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = palette.surface
        ) {
            DirectorGeminiModel.entries.forEach { model ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = model.shortLabel,
                                color = if (model == selectedModel) palette.accent else palette.text,
                                fontWeight = if (model == selectedModel) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Text(
                                text = model.modelId,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectModel(model)
                    }
                )
            }
        }
    }
}

@Composable
private fun ModeSelectorPill(
    selectedMode: ExecutionMode,
    onSelectMode: (ExecutionMode) -> Unit
) {
    val palette = ForgeTheme.palette
    var expanded by remember { mutableStateOf(false) }

    Box {
        ComposerPillButton(
            label = selectedMode.label,
            highlighted = selectedMode != ExecutionMode.REVIEW,
            onClick = { expanded = true }
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = palette.surface
        ) {
            ExecutionMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = mode.label,
                                color = if (mode == selectedMode) palette.accent else palette.text,
                                fontWeight = if (mode == selectedMode) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectMode(mode)
                    }
                )
            }
        }
    }
}

@Composable
private fun ContextAttachmentChip(
    label: String,
    onRemove: () -> Unit
) {
    val palette = ForgeTheme.palette
    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, palette.hairline)
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Remove",
                tint = palette.muted,
                modifier = Modifier
                    .size(13.dp)
                    .clickable { onRemove() }
            )
        }
    }
}
