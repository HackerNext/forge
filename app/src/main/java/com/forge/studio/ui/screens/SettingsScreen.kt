package com.forge.studio.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.domain.model.ForgeThemeMode
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.EditorialCard
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.components.SectionHeader
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.theme.ForgeTheme

@Composable
fun SettingsScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    var draft by remember(uiState.engineSettings) { mutableStateOf(uiState.engineSettings) }
    var showGitHubToken by remember { mutableStateOf(false) }
    var showGeminiKey by remember { mutableStateOf(false) }
    var showCloudflareToken by remember { mutableStateOf(false) }
    var showKaggleKey by remember { mutableStateOf(false) }

    val connected = draft.isGitHubReady()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings",
                subtitle = draft.toGitHubConfig().repoSlug(),
                trailing = {
                    StatusBadge(
                        label = if (connected) "Connected" else "Setup Needed",
                        color = if (connected) palette.success else palette.warning,
                        showDot = true
                    )
                }
            )
        }

        // 1. Appearance (Dark default + Light)
        item {
            EditorialCard(containerColor = palette.surface) {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ForgeThemeMode.entries.forEach { mode ->
                        ElasticClayChip(
                            label = mode.label,
                            selected = draft.themeMode == mode,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                draft = draft.copy(themeMode = mode)
                                viewModel.setThemeMode(mode)
                            }
                        )
                    }
                }
            }
        }

        // 2. GitHub Cloud Dispatch + Engine Sync
        item {
            EditorialCard(containerColor = palette.surface) {
                Text(
                    text = "GitHub Cloud Dispatch",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Dispatches locked plans to your render workflow.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted
                )
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = draft.githubToken,
                    onValueChange = { draft = draft.copy(githubToken = it.trim()) },
                    label = { Text("GitHub Token (PAT)") },
                    leadingIcon = { Icon(Icons.Rounded.Key, null, tint = palette.accent, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        IconButton(onClick = { showGitHubToken = !showGitHubToken }) {
                            Icon(
                                imageVector = if (showGitHubToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = palette.muted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    visualTransformation = if (showGitHubToken) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsInputColors()
                )
                Spacer(Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = draft.githubUsername,
                        onValueChange = { draft = draft.copy(githubUsername = it.trim()) },
                        label = { Text("Owner") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsInputColors()
                    )
                    OutlinedTextField(
                        value = draft.repoName,
                        onValueChange = { draft = draft.copy(repoName = it.trim()) },
                        label = { Text("Repository") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsInputColors()
                    )
                }

                uiState.repoVerification?.let { info ->
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusBadge(
                            label = if (info.repoExists) info.repoFullName else "Repo missing",
                            color = if (info.repoExists) palette.success else palette.warning,
                            showDot = true
                        )
                        if (info.repoExists) {
                            StatusBadge(
                                label = if (info.hasRenderWorkflow) "Workflow OK" else "Needs Sync",
                                color = if (info.hasRenderWorkflow) palette.success else palette.warning
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ElasticGlassOutlinedButton(
                        onClick = { viewModel.saveAndVerifyGitHubRepo(draft) },
                        enabled = !uiState.isVerifyingRepo,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (uiState.isVerifyingRepo) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = palette.accent)
                        } else {
                            Icon(Icons.Rounded.CloudDone, null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Verify", fontSize = 13.sp)
                    }
                    ElasticClayButton(
                        onClick = { viewModel.saveAndBootstrapForgeEngine(draft) },
                        enabled = !uiState.isBootstrappingRepo,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (uiState.isBootstrappingRepo) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = palette.onAccent)
                        } else {
                            Icon(Icons.Rounded.Build, null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Engine Sync", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 3. Gemini API Key (On-Device /grill-me, /research, /plan, /btw, /learn)
        item {
            EditorialCard(containerColor = palette.surface) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Gemini API",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text
                    )
                    if (draft.geminiApiKey.isNotBlank()) {
                        StatusBadge(label = "Saved", color = palette.success)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Fallback chain: gemini-4-hydrogen -> 3.8-flash -> 3.6-flash -> 3.5-flash-lite",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft.geminiApiKey,
                    onValueChange = { draft = draft.copy(geminiApiKey = it.trim()) },
                    label = { Text("Gemini API Key") },
                    trailingIcon = {
                        IconButton(onClick = { showGeminiKey = !showGeminiKey }) {
                            Icon(
                                imageVector = if (showGeminiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = palette.muted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    visualTransformation = if (showGeminiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsInputColors()
                )
                Spacer(Modifier.height(10.dp))
                ElasticGlassOutlinedButton(
                    onClick = { viewModel.saveEngineSettings(draft) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Save, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Gemini Key", fontSize = 13.sp)
                }
            }
        }

        // 4. Cloudflare Workers AI Credentials
        item {
            EditorialCard(containerColor = palette.surface) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Cloudflare Workers AI",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text
                    )
                    if (draft.isCloudflareReady()) {
                        StatusBadge(label = "Saved", color = palette.success)
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft.cloudflareAccountId,
                    onValueChange = { draft = draft.copy(cloudflareAccountId = it.trim()) },
                    label = { Text("Cloudflare Account ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsInputColors()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft.cloudflareApiToken,
                    onValueChange = { draft = draft.copy(cloudflareApiToken = it.trim()) },
                    label = { Text("Cloudflare API Token") },
                    trailingIcon = {
                        IconButton(onClick = { showCloudflareToken = !showCloudflareToken }) {
                            Icon(
                                imageVector = if (showCloudflareToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = palette.muted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    visualTransformation = if (showCloudflareToken) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsInputColors()
                )
            }
        }

        // 5. Kaggle GPU Credentials
        item {
            EditorialCard(containerColor = palette.surface) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Kaggle GPU Credentials",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text
                    )
                    if (draft.isKaggleReady()) {
                        StatusBadge(label = "Saved", color = palette.success)
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft.kaggleUsername,
                    onValueChange = { draft = draft.copy(kaggleUsername = it.trim()) },
                    label = { Text("Kaggle Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsInputColors()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft.kaggleApiKey,
                    onValueChange = { draft = draft.copy(kaggleApiKey = it.trim()) },
                    label = { Text("Kaggle API Key") },
                    trailingIcon = {
                        IconButton(onClick = { showKaggleKey = !showKaggleKey }) {
                            Icon(
                                imageVector = if (showKaggleKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = palette.muted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    visualTransformation = if (showKaggleKey) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsInputColors()
                )
            }
        }

        // 6. Optional Media Keys & Save Button
        item {
            EditorialCard(containerColor = palette.surface) {
                Text(
                    text = "Optional Media Providers",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draft.pexelsApiKey,
                        onValueChange = { draft = draft.copy(pexelsApiKey = it.trim()) },
                        label = { Text("Pexels") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsInputColors()
                    )
                    OutlinedTextField(
                        value = draft.elevenLabsApiKey,
                        onValueChange = { draft = draft.copy(elevenLabsApiKey = it.trim()) },
                        label = { Text("ElevenLabs") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = settingsInputColors()
                    )
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft.falApiKey,
                    onValueChange = { draft = draft.copy(falApiKey = it.trim()) },
                    label = { Text("fal.ai") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = settingsInputColors()
                )
                Spacer(Modifier.height(14.dp))
                ElasticClayButton(
                    onClick = { viewModel.saveEngineSettings(draft) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Save, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Save All Settings", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun settingsInputColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ForgeTheme.palette.accent,
    unfocusedBorderColor = ForgeTheme.palette.hairline,
    focusedTextColor = ForgeTheme.palette.text,
    unfocusedTextColor = ForgeTheme.palette.text,
    focusedLabelColor = ForgeTheme.palette.accent,
    unfocusedLabelColor = ForgeTheme.palette.muted,
    focusedContainerColor = ForgeTheme.palette.elevated,
    unfocusedContainerColor = ForgeTheme.palette.elevated
)
