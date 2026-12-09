package com.forge.studio.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.data.remote.github.GitHubActionsClient
import com.forge.studio.data.remote.llm.GeminiLlmClient
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.LlmProvider
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.ClayGlassCard
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.components.SectionHeader
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.theme.ForgeColors

@Composable
fun CloudEngineScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    var engineDraft by remember(uiState.engineSettings) { mutableStateOf(uiState.engineSettings) }
    var aiDraft by remember(uiState.aiConfig) { mutableStateOf(uiState.aiConfig) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Section 1: GitHub Cloud Engine (Jetpack DataStore + One-Tap Bootstrap/Sync)
        item {
            SectionHeader(
                title = "Forge Cloud Engine (DataStore)",
                subtitle = "GitHub repository `forge-render-engine` + optional Pexels/ElevenLabs/fal.ai keys"
            )
            Spacer(Modifier.height(8.dp))
            ClayGlassCard(
                cornerRadius = 24.dp,
                highlightColor = ForgeColors.MoltenOrange,
                contentPadding = PaddingValues(14.dp)
            ) {
                OutlinedTextField(
                    value = engineDraft.githubToken,
                    onValueChange = { engineDraft = engineDraft.copy(githubToken = it.trim()) },
                    label = { Text("GitHub Token (repo + workflow scopes)") },
                    leadingIcon = { Icon(Icons.Rounded.Key, null, tint = ForgeColors.MoltenOrange) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )
                Spacer(Modifier.height(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = engineDraft.githubUsername,
                        onValueChange = { engineDraft = engineDraft.copy(githubUsername = it.trim()) },
                        label = { Text("GitHub Username") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = fieldColors()
                    )
                    OutlinedTextField(
                        value = engineDraft.repoName,
                        onValueChange = { engineDraft = engineDraft.copy(repoName = it.trim()) },
                        label = { Text("Engine Repo") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = fieldColors()
                    )
                }
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = engineDraft.geminiApiKey,
                    onValueChange = { engineDraft = engineDraft.copy(geminiApiKey = it.trim()) },
                    label = { Text("Gemini API Key (Multimodal Vision + Codegen + QA)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )
                Spacer(Modifier.height(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = engineDraft.pexelsApiKey,
                        onValueChange = { engineDraft = engineDraft.copy(pexelsApiKey = it.trim()) },
                        label = { Text("Pexels Key (Optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = fieldColors()
                    )
                    OutlinedTextField(
                        value = engineDraft.elevenLabsApiKey,
                        onValueChange = { engineDraft = engineDraft.copy(elevenLabsApiKey = it.trim()) },
                        label = { Text("ElevenLabs (Optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = fieldColors()
                    )
                }
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = engineDraft.falApiKey,
                    onValueChange = { engineDraft = engineDraft.copy(falApiKey = it.trim()) },
                    label = { Text("fal.ai Key for Veo/AI B-Roll (Optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )

                uiState.repoVerification?.let { info ->
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (info.repoExists) {
                            StatusBadge(label = info.repoFullName, color = ForgeColors.EmeraldOk, showDot = true)
                            StatusBadge(
                                label = if (info.hasRenderWorkflow) "forge-render.yml OK" else "Needs Sync",
                                color = if (info.hasRenderWorkflow) ForgeColors.EmeraldOk else ForgeColors.AmberWarn
                            )
                            StatusBadge(
                                label = if (info.hasForgeAgentPy) "forge_agent.py OK" else "Needs Sync",
                                color = if (info.hasForgeAgentPy) ForgeColors.EmeraldOk else ForgeColors.AmberWarn
                            )
                            listOf("GEMINI_API_KEY", "PEXELS_API_KEY", "ELEVENLABS_API_KEY", "FAL_KEY").forEach { sec ->
                                val armed = sec in info.armedSecretNames
                                StatusBadge(
                                    label = if (armed) "Secret:$sec" else "Missing:$sec",
                                    color = if (armed) ForgeColors.ElectricCyan else ForgeColors.TextMuted
                                )
                            }
                        } else {
                            val tokenLabel = if (info.authenticatedUser.isNotBlank()) {
                                "Token Verified (@${info.authenticatedUser})"
                            } else {
                                "Token Verified"
                            }
                            StatusBadge(label = tokenLabel, color = ForgeColors.EmeraldOk, showDot = true)
                            StatusBadge(
                                label = "${info.repoFullName} (Not Bootstrapped)",
                                color = ForgeColors.AmberWarn
                            )
                            StatusBadge(
                                label = "Tap Bootstrap / Sync Engine",
                                color = ForgeColors.ElectricCyan
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ElasticGlassOutlinedButton(
                        onClick = { viewModel.saveAndVerifyGitHubRepo(engineDraft) },
                        enabled = !uiState.isVerifyingRepo,
                        accentColor = ForgeColors.ElectricCyan,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (uiState.isVerifyingRepo) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.CloudDone, null, tint = ForgeColors.ElectricCyan, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(5.dp))
                        Text("Save & Verify", fontSize = 12.sp)
                    }

                    ElasticClayButton(
                        onClick = { viewModel.saveAndBootstrapForgeEngine(engineDraft) },
                        enabled = !uiState.isBootstrappingRepo,
                        containerColor = ForgeColors.MoltenOrange,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (uiState.isBootstrappingRepo) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.Black)
                        } else {
                            Icon(Icons.Rounded.Build, null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(5.dp))
                        Text("Bootstrap / Sync Engine", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Bootstrap / Sync commits enabled skills to .agents/skills/ & .claude/skills/, forge_agent.py, Brand Kit, and .github/workflows/forge-render.yml.",
                    color = ForgeColors.TextMuted,
                    fontSize = 11.sp
                )
            }
        }

        // Section 2: On-Device AI Agent Brain
        item {
            SectionHeader(
                title = "Local Agent Reasoning Provider",
                subtitle = "Used in Director chat for live TSX diffs & interactive editing"
            )
            Spacer(Modifier.height(8.dp))
            ClayGlassCard(
                cornerRadius = 22.dp,
                highlightColor = ForgeColors.IndigoAccent,
                contentPadding = PaddingValues(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LlmProvider.entries.forEach { provider ->
                        ElasticClayChip(
                            label = provider.displayName,
                            selected = aiDraft.provider == provider,
                            accentColor = ForgeColors.IndigoAccent,
                            onClick = { aiDraft = aiDraft.copy(provider = provider, model = provider.defaultModel) }
                        )
                    }
                }

                if (aiDraft.provider != LlmProvider.DEMO) {
                    if (aiDraft.provider == LlmProvider.GEMINI) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            GeminiLlmClient.FALLBACK_MODELS.take(4).forEach { presetModel ->
                                val normalized = GeminiLlmClient.normalizeModelId(aiDraft.model)
                                ElasticClayChip(
                                    label = presetModel,
                                    selected = normalized == presetModel,
                                    accentColor = ForgeColors.ElectricCyan,
                                    onClick = { aiDraft = aiDraft.copy(model = presetModel) }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = aiDraft.model,
                        onValueChange = { aiDraft = aiDraft.copy(model = it) },
                        label = { Text("Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                    Spacer(Modifier.height(8.dp))

                    val keyVal = when (aiDraft.provider) {
                        LlmProvider.ANTHROPIC -> aiDraft.anthropicApiKey
                        LlmProvider.GEMINI -> aiDraft.geminiApiKey
                        LlmProvider.OPENAI -> aiDraft.openAiApiKey
                        LlmProvider.DEMO -> ""
                    }
                    OutlinedTextField(
                        value = keyVal,
                        onValueChange = { newVal ->
                            aiDraft = when (aiDraft.provider) {
                                LlmProvider.ANTHROPIC -> aiDraft.copy(anthropicApiKey = newVal.trim())
                                LlmProvider.GEMINI -> aiDraft.copy(geminiApiKey = newVal.trim())
                                LlmProvider.OPENAI -> aiDraft.copy(openAiApiKey = newVal.trim())
                                LlmProvider.DEMO -> aiDraft
                            }
                        },
                        label = {
                            Text(
                                if (aiDraft.provider == LlmProvider.GEMINI &&
                                    aiDraft.geminiApiKey.isBlank() &&
                                    engineDraft.geminiApiKey.isNotBlank()
                                ) {
                                    "Gemini API Key (Optional — using Cloud Engine key)"
                                } else {
                                    "${aiDraft.provider.displayName} API Key"
                                }
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                }

                Spacer(Modifier.height(10.dp))
                ElasticClayButton(
                    onClick = { viewModel.saveAiConfig(aiDraft) },
                    containerColor = ForgeColors.ElectricCyan,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Save, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Agent Provider", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Section 3: Remote GitHub Actions Queue
        item {
            SectionHeader(
                title = "GitHub Actions Render History",
                subtitle = "Monitor remote runs, download forge_final.mp4, or cancel active jobs",
                trailing = {
                    IconButton(onClick = { viewModel.refreshRemoteRuns() }) {
                        Icon(Icons.Rounded.Refresh, "Refresh", tint = ForgeColors.ElectricCyan)
                    }
                }
            )
        }

        if (uiState.remoteRuns.isNotEmpty()) {
            items(uiState.remoteRuns, key = { it.id }) { run ->
                val mapped = GitHubActionsClient.mapRunStatus(run.status, run.conclusion)
                val color = when (mapped) {
                    CloudRunStatus.COMPLETED_SUCCESS -> ForgeColors.EmeraldOk
                    CloudRunStatus.COMPLETED_FAILURE -> ForgeColors.RoseError
                    CloudRunStatus.IN_PROGRESS -> ForgeColors.MoltenOrange
                    else -> ForgeColors.AmberWarn
                }
                ClayGlassCard(
                    cornerRadius = 18.dp,
                    highlightColor = color,
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Run #${run.id}",
                                color = ForgeColors.TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(text = run.createdAt, color = ForgeColors.TextMuted, fontSize = 11.sp)
                        }
                        StatusBadge(label = mapped.name, color = color)
                        IconButton(onClick = { viewModel.loadRunLogs(run.id) }) {
                            Icon(Icons.Rounded.Visibility, "Logs", tint = ForgeColors.ElectricCyan)
                        }
                        if (mapped == CloudRunStatus.COMPLETED_SUCCESS) {
                            IconButton(onClick = { viewModel.downloadRunArtifactManually(run.id) }) {
                                Icon(Icons.Rounded.Download, "Download", tint = ForgeColors.EmeraldOk)
                            }
                        } else if (mapped == CloudRunStatus.IN_PROGRESS || mapped == CloudRunStatus.QUEUED) {
                            IconButton(onClick = { viewModel.cancelRemoteRun(run.id) }) {
                                Icon(Icons.Rounded.Stop, "Cancel", tint = ForgeColors.RoseError)
                            }
                        }
                    }
                }
            }
        } else {
            item {
                ClayGlassCard(cornerRadius = 18.dp, contentPadding = PaddingValues(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.CloudUpload, null, tint = ForgeColors.TextMuted)
                        Text(
                            text = "No workflow runs recorded yet on ${engineDraft.repoName}.",
                            color = ForgeColors.TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }

    if (uiState.activeLogTitle != null) {
        AlertDialog(
            onDismissRequest = { viewModel.closeLogViewer() },
            containerColor = ForgeColors.SurfaceDark,
            title = {
                Text(
                    text = uiState.activeLogTitle,
                    color = ForgeColors.TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                ) {
                    Text(
                        text = uiState.activeLogContent.orEmpty(),
                        color = ForgeColors.TextSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.closeLogViewer() }) {
                    Text("Close", color = ForgeColors.MoltenOrange)
                }
            }
        )
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ForgeColors.MoltenOrange,
    unfocusedBorderColor = ForgeColors.BorderSubtle,
    focusedTextColor = ForgeColors.TextPrimary,
    unfocusedTextColor = ForgeColors.TextPrimary,
    focusedLabelColor = ForgeColors.MoltenOrange,
    unfocusedLabelColor = ForgeColors.TextSecondary,
    focusedContainerColor = ForgeColors.SurfaceDark,
    unfocusedContainerColor = ForgeColors.SurfaceDark
)
