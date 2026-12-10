package com.forge.studio.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.VideoAspectRatio
import com.forge.studio.ui.ForgeTab
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.ClayGlassCard
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.components.SectionHeader
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.theme.ForgeColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProjectsScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var pendingDeleteProject by remember { mutableStateOf<ForgeProject?>(null) }
    val expandedProjectFolders = remember { mutableStateMapOf<String, Boolean>() }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Projects",
                subtitle = "${uiState.projects.size} saved workspace${if (uiState.projects.size == 1) "" else "s"}",
                trailing = {
                    ElasticClayButton(
                        onClick = { showCreateDialog = true },
                        containerColor = ForgeColors.MoltenOrange,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            )
        }

        items(uiState.projects, key = { it.id }) { proj ->
            val isActive = proj.id == uiState.activeProjectId
            val isExpanded = expandedProjectFolders[proj.id] ?: isActive
            val latestJob = proj.renderJobs.firstOrNull()
            val hasVideo = proj.activeVideoPath?.let(::File)?.exists() == true

            val (statusLabel, statusColor) = when {
                latestJob?.status == CloudRunStatus.IN_PROGRESS || latestJob?.status == CloudRunStatus.QUEUED ->
                    "RENDERING" to ForgeColors.MoltenOrange
                latestJob?.status == CloudRunStatus.COMPLETED_SUCCESS || hasVideo ->
                    "COMPLETED" to ForgeColors.EmeraldOk
                latestJob?.status == CloudRunStatus.COMPLETED_FAILURE ->
                    "FAILED" to ForgeColors.RoseError
                latestJob?.status == CloudRunStatus.CANCELLED ->
                    "CANCELLED" to ForgeColors.AmberWarn
                else ->
                    "DRAFT" to ForgeColors.ElectricCyan
            }

            val folderGroups = remember(
                proj.id,
                proj.updatedAtMs,
                proj.files.size,
                proj.attachments.size,
                proj.activeVideoPath
            ) {
                ProjectLifecycle.groupProjectFilesIntoFolders(proj)
            }

            ClayGlassCard(
                cornerRadius = 18.dp,
                highlightColor = if (isActive) ForgeColors.MoltenOrange else ForgeColors.BorderSubtle,
                contentPadding = PaddingValues(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.FolderOpen else Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = if (isActive) ForgeColors.MoltenOrange else ForgeColors.ElectricCyan,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = proj.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = ForgeColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isActive) {
                                StatusBadge(label = "ACTIVE", color = ForgeColors.MoltenOrange)
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${proj.aspectRatio.label} · ${proj.durationSec}s · ${proj.fps} FPS · ${formatProjectDate(proj.updatedAtMs)}",
                            color = ForgeColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    StatusBadge(label = statusLabel, color = statusColor, showDot = true)
                }

                if (proj.lastPrompt.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = proj.lastPrompt,
                        color = ForgeColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(12.dp))

                // Expandable folder & file tree
                Surface(
                    onClick = { expandedProjectFolders[proj.id] = !isExpanded },
                    color = ForgeColors.SurfaceDark,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ForgeColors.BorderSubtle.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val totalItems = folderGroups.sumOf { it.items.size }
                        Text(
                            text = "Folders (${folderGroups.size}) · $totalItems files",
                            color = ForgeColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Icon(
                            imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (isExpanded) "Collapse folders" else "Expand folders",
                            tint = ForgeColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = isExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        folderGroups.forEach { group ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF0A0E18))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Folder,
                                        contentDescription = null,
                                        tint = ForgeColors.MoltenOrange,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = group.folderName,
                                        color = ForgeColors.TextPrimary,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                                group.items.forEach { fileItem ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .let { mod ->
                                                if (fileItem.workspacePath != null) {
                                                    mod.clickable {
                                                        viewModel.openProjectFileInCodeEditor(
                                                            projectId = proj.id,
                                                            filePath = fileItem.workspacePath
                                                        )
                                                    }
                                                } else mod
                                            }
                                            .padding(horizontal = 6.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Description,
                                            contentDescription = null,
                                            tint = if (fileItem.workspacePath != null) {
                                                ForgeColors.ElectricCyan
                                            } else {
                                                ForgeColors.EmeraldOk
                                            },
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = fileItem.name,
                                            color = ForgeColors.TextPrimary,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = fileItem.detail,
                                            color = ForgeColors.TextMuted,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ElasticGlassOutlinedButton(
                        onClick = { viewModel.openProjectInTab(proj.id, ForgeTab.DIRECTOR) },
                        accentColor = ForgeColors.ElectricCyan,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Director", fontSize = 12.sp, maxLines = 1)
                    }

                    ElasticClayButton(
                        onClick = { viewModel.openProjectInTab(proj.id, ForgeTab.MONITOR) },
                        containerColor = if (hasVideo) ForgeColors.EmeraldOk else ForgeColors.MoltenOrange,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Movie, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Studio", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                    }

                    IconButton(onClick = { pendingDeleteProject = proj }) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = "Delete project",
                            tint = ForgeColors.RoseError
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var newName by remember { mutableStateOf("") }
        var selectedRatio by remember { mutableStateOf(VideoAspectRatio.PORTRAIT_9_16) }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = ForgeColors.SurfaceClay,
            title = { Text("New Project", color = ForgeColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Project Name") },
                        placeholder = { Text("e.g. Launch Teaser") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ForgeColors.MoltenOrange,
                            unfocusedBorderColor = ForgeColors.BorderSubtle,
                            focusedTextColor = ForgeColors.TextPrimary,
                            unfocusedTextColor = ForgeColors.TextPrimary
                        )
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoAspectRatio.entries.forEach { ratio ->
                            ElasticClayChip(
                                label = ratio.label,
                                selected = selectedRatio == ratio,
                                accentColor = ForgeColors.ElectricCyan,
                                modifier = Modifier.weight(1f),
                                onClick = { selectedRatio = ratio }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.createNewProject(name = newName, aspectRatio = selectedRatio)
                    showCreateDialog = false
                }) {
                    Text("Create", color = ForgeColors.MoltenOrange, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("Cancel", color = ForgeColors.TextSecondary)
                }
            }
        )
    }

    pendingDeleteProject?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProject = null },
            containerColor = ForgeColors.SurfaceClay,
            title = { Text("Delete Project?", color = ForgeColors.TextPrimary) },
            text = {
                Text(
                    text = "Remove \"${target.name}\" and any saved video or frames from this device?",
                    color = ForgeColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteProject(target.id)
                    pendingDeleteProject = null
                }) {
                    Text("Delete", color = ForgeColors.RoseError, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProject = null }) {
                    Text("Cancel", color = ForgeColors.TextSecondary)
                }
            }
        )
    }
}

private fun formatProjectDate(timestampMs: Long): String {
    if (timestampMs <= 0L) return "New"
    return runCatching {
        SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(timestampMs))
    }.getOrDefault("Saved")
}
