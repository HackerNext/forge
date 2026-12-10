package com.forge.studio.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.data.remote.llm.GeminiLlmClient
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
    onOpenTutorial: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var engineDraft by remember(uiState.engineSettings) { mutableStateOf(uiState.engineSettings) }
    var aiDraft by remember(uiState.aiConfig) { mutableStateOf(uiState.aiConfig) }
    var showGithubToken by remember { mutableStateOf(false) }
    var showGeminiKey by remember { mutableStateOf(false) }
    var showAiKey by remember { mutableStateOf(false) }

    val connected = engineDraft.isGitHubReady()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings",
                subtitle = if (connected) {
                    "${engineDraft.githubUsername}/${engineDraft.repoName}"
                } else {
                    "Connect GitHub and API keys"
                },
                trailing = {
                    StatusBadge(
                        label = if (connected) "Connected" else "Setup Needed",
                        color = if (connected) ForgeColors.EmeraldOk else ForgeColors.AmberWarn,
                        showDot = true
                    )
                }
            )
        }

        // 1. GitHub Cloud Engine
        item {
            ClayGlassCard(
                cornerRadius = 18.dp,
                highlightColor = ForgeColors.MoltenOrange,
                contentPadding = PaddingValues(16.dp)
            ) {
                Text(
                    text = "GitHub Cloud",
                    style = MaterialTheme.typography.titleMedium,
                    color = ForgeColors.TextPrimary
                )
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = engineDraft.githubToken,
                    onValueChange = { engineDraft = engineDraft.copy(githubToken = it.trim()) },
                    label = { Text("GitHub Token") },
                    leadingIcon = {
                        Icon(Icons.Rounded.Key, null, tint = ForgeColors.MoltenOrange, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = {
                        IconButton(onClick = { showGithubToken = !showGithubToken }) {
                            Icon(
                                imageVector = if (showGithubToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showGithubToken) "Hide token" else "Show token",
                                tint = ForgeColors.TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    visualTransformation = if (showGithubToken) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsFieldColors()
                )
                Spacer(Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = engineDraft.githubUsername,
                        onValueChange = { engineDraft = engineDraft.copy(githubUsername = it.trim()) },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsFieldColors()
                    )
                    OutlinedTextField(
                        value = engineDraft.repoName,
                        onValueChange = { engineDraft = engineDraft.copy(repoName = it.trim()) },
                        label = { Text("Repository") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsFieldColors()
                    )
                }

                uiState.repoVerification?.let { info ->
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (info.repoExists) {
                            StatusBadge(label = info.repoFullName, color = ForgeColors.EmeraldOk, showDot = true)
                            StatusBadge(
                                label = if (info.hasRenderWorkflow && info.hasForgeAgentPy) "Engine Synced" else "Needs Sync",
                                color = if (info.hasRenderWorkflow && info.hasForgeAgentPy) ForgeColors.EmeraldOk else ForgeColors.AmberWarn
                            )
                            val secretCount = listOf("GEMINI_API_KEY", "PEXELS_API_KEY", "ELEVENLABS_API_KEY", "FAL_KEY")
                                .count { it in info.armedSecretNames }
                            StatusBadge(
                                label = "Secrets $secretCount/4",
                                color = if (secretCount > 0) ForgeColors.ElectricCyan else ForgeColors.TextMuted
                            )
                        } else {
                            val tokenLabel = if (info.authenticatedUser.isNotBlank()) {
                                "Token OK (@${info.authenticatedUser})"
                            } else {
                                "Token OK"
                            }
                            StatusBadge(label = tokenLabel, color = ForgeColors.EmeraldOk, showDot = true)
                            StatusBadge(label = "Repo Not Created", color = ForgeColors.AmberWarn)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        Spacer(Modifier.width(6.dp))
                        Text("Verify", fontSize = 13.sp, maxLines = 1)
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
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Engine", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
        }

        // 2. API Keys
        item {
            ClayGlassCard(
                cornerRadius = 18.dp,
                highlightColor = ForgeColors.ElectricCyan,
                contentPadding = PaddingValues(16.dp)
            ) {
                Text(
                    text = "API Keys",
                    style = MaterialTheme.typography.titleMedium,
                    color = ForgeColors.TextPrimary
                )
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = engineDraft.geminiApiKey,
                    onValueChange = { engineDraft = engineDraft.copy(geminiApiKey = it.trim()) },
                    label = { Text("Gemini API Key") },
                    trailingIcon = {
                        IconButton(onClick = { showGeminiKey = !showGeminiKey }) {
                            Icon(
                                imageVector = if (showGeminiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showGeminiKey) "Hide key" else "Show key",
                                tint = ForgeColors.TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    visualTransformation = if (showGeminiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsFieldColors()
                )
                Spacer(Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = engineDraft.pexelsApiKey,
                        onValueChange = { engineDraft = engineDraft.copy(pexelsApiKey = it.trim()) },
                        label = { Text("Pexels (Optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsFieldColors()
                    )
                    OutlinedTextField(
                        value = engineDraft.elevenLabsApiKey,
                        onValueChange = { engineDraft = engineDraft.copy(elevenLabsApiKey = it.trim()) },
                        label = { Text("ElevenLabs (Optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsFieldColors()
                    )
                }
                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = engineDraft.falApiKey,
                    onValueChange = { engineDraft = engineDraft.copy(falApiKey = it.trim()) },
                    label = { Text("fal.ai (Optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsFieldColors()
                )
                Spacer(Modifier.height(14.dp))

                ElasticClayButton(
                    onClick = { viewModel.saveEngineSettings(engineDraft) },
                    containerColor = ForgeColors.ElectricCyan,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Save, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Keys", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        // 3. Director Model
        item {
            ClayGlassCard(
                cornerRadius = 18.dp,
                highlightColor = ForgeColors.IndigoAccent,
                contentPadding = PaddingValues(16.dp)
            ) {
                Text(
                    text = "Director Model",
                    style = MaterialTheme.typography.titleMedium,
                    color = ForgeColors.TextPrimary
                )
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LlmProvider.entries.forEach { provider ->
                        ElasticClayChip(
                            label = providerShortLabel(provider),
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
                        label = { Text("Model") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsFieldColors()
                    )
                    Spacer(Modifier.height(10.dp))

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
                                    "API Key (Using Gemini key above)"
                                } else {
                                    "API Key"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        trailingIcon = {
                            IconButton(onClick = { showAiKey = !showAiKey }) {
                                Icon(
                                    imageVector = if (showAiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showAiKey) "Hide key" else "Show key",
                                    tint = ForgeColors.TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        visualTransformation = if (showAiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsFieldColors()
                    )
                }

                Spacer(Modifier.height(14.dp))
                ElasticGlassOutlinedButton(
                    onClick = { viewModel.saveAiConfig(aiDraft) },
                    accentColor = ForgeColors.IndigoAccent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Save, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Model", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }
        }

        // 4. App Tutorial
        item {
            Surface(
                color = ForgeColors.SurfaceClay,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, ForgeColors.BorderSubtle.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenTutorial)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        Icons.Rounded.MenuBook,
                        contentDescription = null,
                        tint = ForgeColors.ElectricCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "App Guide & Vault Tutorial",
                            color = ForgeColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Plain-English walkthrough",
                            color = ForgeColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = ForgeColors.TextMuted
                    )
                }
            }
        }
    }
}

private fun providerShortLabel(provider: LlmProvider): String = when (provider) {
    LlmProvider.DEMO -> "Demo"
    LlmProvider.ANTHROPIC -> "Claude"
    LlmProvider.GEMINI -> "Gemini"
    LlmProvider.OPENAI -> "OpenAI"
}

@Composable
private fun settingsFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ForgeColors.MoltenOrange,
    unfocusedBorderColor = ForgeColors.BorderSubtle,
    focusedTextColor = ForgeColors.TextPrimary,
    unfocusedTextColor = ForgeColors.TextPrimary,
    focusedLabelColor = ForgeColors.MoltenOrange,
    unfocusedLabelColor = ForgeColors.TextSecondary,
    focusedContainerColor = ForgeColors.SurfaceDark,
    unfocusedContainerColor = ForgeColors.SurfaceDark
)
