package com.forge.studio.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.domain.model.SubtitleCue
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.ClayGlassCard
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.components.SectionHeader
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.components.UnifiedDiffBlock
import com.forge.studio.ui.theme.ForgeColors

@Composable
fun CodeIdeScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    val project = uiState.activeProject
    var showVisualFfmpeg by remember { mutableStateOf(false) }
    var showDiffMode by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }

    val selectedFile = project.findFile(uiState.selectedCodeFilePath) ?: project.files.firstOrNull()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ElasticClayChip(
                label = "Files",
                selected = !showVisualFfmpeg,
                accentColor = ForgeColors.ElectricCyan,
                leadingIcon = { Icon(Icons.Rounded.Code, null, Modifier.size(15.dp)) },
                onClick = { showVisualFfmpeg = false }
            )
            ElasticClayChip(
                label = "FFmpeg FX",
                selected = showVisualFfmpeg,
                accentColor = ForgeColors.MoltenOrange,
                leadingIcon = { Icon(Icons.Rounded.Tune, null, Modifier.size(15.dp)) },
                onClick = { showVisualFfmpeg = true }
            )
            Spacer(Modifier.weight(1f))
            ElasticGlassOutlinedButton(
                onClick = { viewModel.runStaticValidation() },
                accentColor = ForgeColors.EmeraldOk,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Rounded.Verified, null, tint = ForgeColors.EmeraldOk, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Check", fontSize = 12.sp, maxLines = 1)
            }
        }

        uiState.validationReport?.let { report ->
            val ok = report.passed
            Surface(
                color = if (ok) ForgeColors.EmeraldSoft else ForgeColors.RoseSoft,
                border = BorderStroke(1.dp, if (ok) ForgeColors.EmeraldOk else ForgeColors.RoseError),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                        contentDescription = null,
                        tint = if (ok) ForgeColors.EmeraldOk else ForgeColors.RoseError,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = report.formatSummary(),
                        color = ForgeColors.TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }
        }

        if (!showVisualFfmpeg) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(project.files, key = { it.path }) { file ->
                    ElasticClayChip(
                        label = file.path,
                        selected = file.path == selectedFile?.path,
                        accentColor = ForgeColors.MoltenOrange,
                        onClick = { viewModel.selectCodeFile(file.path) }
                    )
                }
                item {
                    IconButton(onClick = { showNewFileDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = "New File", tint = ForgeColors.ElectricCyan)
                    }
                }
            }

            if (selectedFile != null) {
                val lastDiff = selectedFile.lastDiff
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadge(
                        label = "${selectedFile.language.uppercase()} · ${selectedFile.content.lines().size} LINES",
                        color = ForgeColors.TextSecondary
                    )
                    if (!lastDiff.isNullOrBlank()) {
                        TextButton(onClick = { showDiffMode = !showDiffMode }) {
                            Text(
                                text = if (showDiffMode) "Edit File" else "Last Diff",
                                color = ForgeColors.MoltenOrange,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                if (showDiffMode && !lastDiff.isNullOrBlank()) {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        item { UnifiedDiffBlock(diffText = lastDiff.orEmpty()) }
                    }
                } else {
                    val horizontalScroll = rememberScrollState()
                    val verticalScroll = rememberScrollState()
                    BasicTextField(
                        value = selectedFile.content,
                        onValueChange = { updated ->
                            viewModel.updateCodeFileContent(selectedFile.path, updated)
                        },
                        textStyle = TextStyle(
                            color = ForgeColors.TextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        ),
                        cursorBrush = SolidColor(ForgeColors.MoltenOrange),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF06080E))
                            .border(1.dp, ForgeColors.BorderGlass, RoundedCornerShape(16.dp))
                            .verticalScroll(verticalScroll)
                            .horizontalScroll(horizontalScroll)
                            .padding(14.dp)
                    )
                }
            }
        } else {
            VisualFfmpegEditor(
                uiState = uiState,
                viewModel = viewModel,
                modifier = Modifier.weight(1f)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            ElasticClayButton(
                onClick = { viewModel.launchFullCloudPipeline("", preserveWorkspace = true) },
                enabled = !uiState.isDispatchingRender,
                containerColor = ForgeColors.MoltenOrange,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (uiState.isDispatchingRender) {
                        uiState.agentStatusMessage
                    } else {
                        "Sync & Render in Cloud"
                    },
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }

    if (showNewFileDialog) {
        var newPath by remember { mutableStateOf("src/scenes/FeatureScene.tsx") }
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            containerColor = ForgeColors.SurfaceClay,
            title = { Text("New Workspace File", color = ForgeColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    label = { Text("Relative path") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ForgeColors.MoltenOrange,
                        unfocusedBorderColor = ForgeColors.BorderSubtle,
                        focusedTextColor = ForgeColors.TextPrimary,
                        unfocusedTextColor = ForgeColors.TextPrimary
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.createCodeFile(newPath)
                    showNewFileDialog = false
                }) {
                    Text("Create", color = ForgeColors.MoltenOrange)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) {
                    Text("Cancel", color = ForgeColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun VisualFfmpegEditor(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    val spec = uiState.activeProject.ffmpegPipeline
    var newSubText by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "FFmpeg Mastering Pipeline",
                subtitle = "Updates ffmpeg/pipeline.json in real time"
            )
        }

        item {
            ClayGlassCard(cornerRadius = 20.dp, contentPadding = PaddingValues(14.dp)) {
                Text(
                    text = "Speed Ramp: ${String.format("%.2f", spec.speedFactor)}x",
                    color = ForgeColors.TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
                Slider(
                    value = spec.speedFactor,
                    onValueChange = { viewModel.updateFfmpegPipelineVisual(spec.copy(speedFactor = it)) },
                    valueRange = 0.5f..2.0f,
                    colors = SliderDefaults.colors(thumbColor = ForgeColors.MoltenOrange, activeTrackColor = ForgeColors.MoltenOrange)
                )

                Text(
                    text = "Contrast: ${String.format("%.2f", spec.colorGrade.contrast)} · Saturation: ${String.format("%.2f", spec.colorGrade.saturation)}",
                    color = ForgeColors.TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
                Slider(
                    value = spec.colorGrade.contrast,
                    onValueChange = {
                        viewModel.updateFfmpegPipelineVisual(
                            spec.copy(colorGrade = spec.colorGrade.copy(contrast = it))
                        )
                    },
                    valueRange = 0.7f..1.5f,
                    colors = SliderDefaults.colors(thumbColor = ForgeColors.ElectricCyan, activeTrackColor = ForgeColors.ElectricCyan)
                )
                Slider(
                    value = spec.colorGrade.saturation,
                    onValueChange = {
                        viewModel.updateFfmpegPipelineVisual(
                            spec.copy(colorGrade = spec.colorGrade.copy(saturation = it))
                        )
                    },
                    valueRange = 0.2f..1.8f,
                    colors = SliderDefaults.colors(thumbColor = ForgeColors.ElectricCyan, activeTrackColor = ForgeColors.ElectricCyan)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Audio Loudnorm (-16 LUFS)", color = ForgeColors.TextPrimary, fontSize = 13.sp)
                    Switch(
                        checked = spec.normalizeAudio,
                        onCheckedChange = { viewModel.updateFfmpegPipelineVisual(spec.copy(normalizeAudio = it)) },
                        colors = SwitchDefaults.colors(checkedThumbColor = ForgeColors.EmeraldOk)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Cinematic Vignette", color = ForgeColors.TextPrimary, fontSize = 13.sp)
                    Switch(
                        checked = spec.colorGrade.vignette,
                        onCheckedChange = {
                            viewModel.updateFfmpegPipelineVisual(
                                spec.copy(colorGrade = spec.colorGrade.copy(vignette = it))
                            )
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = ForgeColors.MoltenOrange)
                    )
                }
            }
        }

        item {
            ClayGlassCard(cornerRadius = 20.dp, contentPadding = PaddingValues(14.dp)) {
                Text(
                    text = "Burned-In Captions (${spec.subtitles.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = ForgeColors.TextPrimary
                )
                spec.subtitles.forEachIndexed { idx, cue ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ForgeColors.SurfaceDark)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${cue.startSec}s → ${cue.endSec}s",
                                color = ForgeColors.ElectricCyan,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                            Text(text = cue.text, color = ForgeColors.TextPrimary, fontSize = 12.sp)
                        }
                        IconButton(onClick = {
                            val next = spec.subtitles.filterIndexed { i, _ -> i != idx }
                            viewModel.updateFfmpegPipelineVisual(spec.copy(subtitles = next))
                        }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = ForgeColors.RoseError)
                        }
                    }
                }

                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newSubText,
                        onValueChange = { newSubText = it },
                        placeholder = { Text("Add caption text...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ForgeColors.MoltenOrange,
                            unfocusedBorderColor = ForgeColors.BorderSubtle,
                            focusedTextColor = ForgeColors.TextPrimary,
                            unfocusedTextColor = ForgeColors.TextPrimary
                        )
                    )
                    ElasticClayButton(
                        onClick = {
                            if (newSubText.isNotBlank()) {
                                val start = (spec.subtitles.lastOrNull()?.endSec ?: 0f) + 0.2f
                                val nextCue = SubtitleCue(start, start + 2.5f, newSubText.trim())
                                viewModel.updateFfmpegPipelineVisual(spec.copy(subtitles = spec.subtitles + nextCue))
                                newSubText = ""
                            }
                        },
                        containerColor = ForgeColors.ElectricCyan
                    ) {
                        Text("Add", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
