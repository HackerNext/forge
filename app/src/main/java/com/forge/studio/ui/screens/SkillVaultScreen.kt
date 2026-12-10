package com.forge.studio.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.domain.model.AgentSkillPack
import com.forge.studio.domain.model.BrandKit
import com.forge.studio.domain.model.SafeZonePreset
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

@Composable
fun SkillVaultScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    onOpenTutorial: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showBrandVault by remember { mutableStateOf(false) }
    var githubRepoInput by remember { mutableStateOf("remotion-dev/skills") }
    var editingSkill by remember { mutableStateOf<AgentSkillPack?>(null) }
    var showNewSkillDialog by remember { mutableStateOf(false) }

    val multiDocPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importSkillDocuments(uris)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Vault Quick Guide Banner
        item {
            Surface(
                color = ForgeColors.CyanSoft,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, ForgeColors.ElectricCyan.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenTutorial)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.MenuBook,
                        contentDescription = null,
                        tint = ForgeColors.ElectricCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "How Vault Works",
                            color = ForgeColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Learn Skills, Brand Kits & Safe Zones in plain English",
                            color = ForgeColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = ForgeColors.ElectricCyan
                    )
                }
            }
        }

        // Sub-mode switcher: Skills vs Brand Kits
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ElasticClayChip(
                    label = "Skills (${uiState.skills.count { it.enabled }}/${uiState.skills.size})",
                    selected = !showBrandVault,
                    accentColor = ForgeColors.MoltenOrange,
                    leadingIcon = { Icon(Icons.Rounded.Code, null, modifier = Modifier.size(15.dp)) },
                    modifier = Modifier.weight(1f),
                    onClick = { showBrandVault = false }
                )
                ElasticClayChip(
                    label = "Brand Kits (${uiState.brandKits.size})",
                    selected = showBrandVault,
                    accentColor = ForgeColors.ElectricCyan,
                    leadingIcon = { Icon(Icons.Rounded.Palette, null, modifier = Modifier.size(15.dp)) },
                    modifier = Modifier.weight(1f),
                    onClick = { showBrandVault = true }
                )
            }
        }

        if (!showBrandVault) {
            item {
                ClayGlassCard(
                    cornerRadius = 18.dp,
                    highlightColor = ForgeColors.ElectricCyan,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    SectionHeader(
                        title = "Add Skills",
                        subtitle = "Upload .skill / .zip / files, import from GitHub, or create your own"
                    )
                    Spacer(Modifier.height(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ElasticClayButton(
                            onClick = { multiDocPicker.launch(arrayOf("*/*")) },
                            enabled = !uiState.isImportingSkill,
                            containerColor = ForgeColors.MoltenOrange,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Upload Files", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                        }

                        ElasticGlassOutlinedButton(
                            onClick = { showNewSkillDialog = true },
                            accentColor = ForgeColors.ElectricCyan
                        ) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New", fontSize = 12.sp, maxLines = 1)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = githubRepoInput,
                            onValueChange = { githubRepoInput = it },
                            label = { Text("GitHub Repo (owner/repo)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = vaultFieldColors()
                        )
                        ElasticClayButton(
                            onClick = { viewModel.importSkillsFromGitHubRepo(githubRepoInput) },
                            enabled = !uiState.isImportingSkill && githubRepoInput.isNotBlank(),
                            containerColor = ForgeColors.ElectricCyan,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
                        ) {
                            if (uiState.isImportingSkill) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                            } else {
                                Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("remotion-dev/skills", "haidrrrry/claude-remotion-skill").forEach { preset ->
                            ElasticClayChip(
                                label = preset,
                                selected = githubRepoInput == preset,
                                accentColor = ForgeColors.IndigoAccent,
                                onClick = { githubRepoInput = preset }
                            )
                        }
                    }
                }
            }

            items(uiState.skills, key = { it.id }) { skill ->
                ClayGlassCard(
                    cornerRadius = 18.dp,
                    highlightColor = if (skill.enabled) ForgeColors.EmeraldOk else ForgeColors.BorderSubtle,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = skill.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ForgeColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                StatusBadge(
                                    label = if (skill.isBuiltIn) "CORE" else "CUSTOM",
                                    color = if (skill.isBuiltIn) ForgeColors.IndigoAccent else ForgeColors.ElectricCyan
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "${skill.slug} · ${skill.files.size} file${if (skill.files.size == 1) "" else "s"}",
                                color = ForgeColors.TextMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }

                        Switch(
                            checked = skill.enabled,
                            onCheckedChange = { viewModel.toggleSkillEnabled(skill.id, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ForgeColors.EmeraldOk,
                                checkedTrackColor = ForgeColors.EmeraldSoft
                            )
                        )
                    }

                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = skill.description,
                        color = ForgeColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )

                    Spacer(Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ElasticGlassOutlinedButton(
                            onClick = { editingSkill = skill },
                            accentColor = ForgeColors.ElectricCyan,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Edit Rules & Files", fontSize = 12.sp, maxLines = 1)
                        }

                        if (!skill.isBuiltIn) {
                            IconButton(onClick = { viewModel.deleteSkill(skill.id) }) {
                                Icon(Icons.Rounded.Delete, "Delete Skill", tint = ForgeColors.RoseError)
                            }
                        }
                    }
                }
            }
        } else {
            item {
                BrandKitVaultSection(uiState = uiState, viewModel = viewModel)
            }
        }
    }

    editingSkill?.let { skill ->
        val fresh = uiState.skills.firstOrNull { it.id == skill.id } ?: skill
        SkillMarkdownEditorDialog(
            skill = fresh,
            onDismiss = { editingSkill = null },
            onSaveFile = { relPath, content ->
                viewModel.updateSkillFile(fresh.id, relPath, content)
            },
            onAddSubFile = { relPath ->
                viewModel.addSkillSubFile(fresh.id, relPath)
            }
        )
    }

    if (showNewSkillDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewSkillDialog = false },
            containerColor = ForgeColors.SurfaceClay,
            title = { Text("Create Skill Pack", color = ForgeColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Skill Name (e.g. Kinetic Charts)") },
                    singleLine = true,
                    colors = vaultFieldColors()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.createEmptySkill(name)
                    showNewSkillDialog = false
                }) {
                    Text("Create", color = ForgeColors.MoltenOrange, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewSkillDialog = false }) {
                    Text("Cancel", color = ForgeColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun SkillMarkdownEditorDialog(
    skill: AgentSkillPack,
    onDismiss: () -> Unit,
    onSaveFile: (String, String) -> Unit,
    onAddSubFile: (String) -> Unit
) {
    var selectedRel by remember(skill.id) {
        mutableStateOf(skill.files.firstOrNull()?.relativePath ?: "SKILL.md")
    }
    val currentEntry = skill.files.firstOrNull { it.relativePath == selectedRel }
    var draftText by remember(skill.id, selectedRel) {
        mutableStateOf(currentEntry?.content.orEmpty())
    }
    var newSubPath by remember { mutableStateOf("") }
    var showAddSub by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ForgeColors.SurfaceDark,
        title = {
            Column {
                Text(skill.name, color = ForgeColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Text(skill.slug, color = ForgeColors.MoltenOrange, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(skill.files, key = { it.relativePath }) { entry ->
                        ElasticClayChip(
                            label = entry.relativePath,
                            selected = entry.relativePath == selectedRel,
                            accentColor = ForgeColors.ElectricCyan,
                            onClick = { selectedRel = entry.relativePath }
                        )
                    }
                    item {
                        ElasticClayChip(
                            label = "+ Subfile",
                            selected = false,
                            accentColor = ForgeColors.EmeraldOk,
                            onClick = { showAddSub = !showAddSub }
                        )
                    }
                }

                AnimatedVisibility(visible = showAddSub) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newSubPath,
                            onValueChange = { newSubPath = it },
                            placeholder = { Text("scripts/helper.py", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = vaultFieldColors()
                        )
                        TextButton(onClick = {
                            if (newSubPath.isNotBlank()) {
                                onAddSubFile(newSubPath)
                                selectedRel = newSubPath.trim()
                                newSubPath = ""
                                showAddSub = false
                            }
                        }) {
                            Text("Add", color = ForgeColors.EmeraldOk)
                        }
                    }
                }

                if (currentEntry?.isBinaryBase64 == true) {
                    Text(
                        text = "Binary asset (${currentEntry.content.length} base64 chars).",
                        color = ForgeColors.TextSecondary,
                        fontSize = 12.sp
                    )
                } else {
                    BasicTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        textStyle = TextStyle(
                            color = ForgeColors.TextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        ),
                        cursorBrush = SolidColor(ForgeColors.MoltenOrange),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF06080E))
                            .border(1.dp, ForgeColors.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (currentEntry?.isBinaryBase64 != true) {
                    onSaveFile(selectedRel, draftText)
                }
                onDismiss()
            }) {
                Text("Save", color = ForgeColors.MoltenOrange, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = ForgeColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun BrandKitVaultSection(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel
) {
    val active = uiState.activeBrandKit
    var draft by remember(active.id, active.updatedSafeKey()) { mutableStateOf(active) }

    val logoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importWatermarkLogo(draft.id, uri)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            uiState.brandKits.forEach { kit ->
                ElasticClayChip(
                    label = kit.name,
                    selected = kit.id == uiState.activeBrandKitId,
                    accentColor = parseHexColor(kit.primaryHex, ForgeColors.MoltenOrange),
                    onClick = { viewModel.selectBrandKit(kit.id) }
                )
            }
        }

        ClayGlassCard(
            cornerRadius = 18.dp,
            highlightColor = parseHexColor(draft.primaryHex, ForgeColors.MoltenOrange),
            contentPadding = PaddingValues(14.dp)
        ) {
            SectionHeader(
                title = "Brand Kit",
                subtitle = "Colors, font, logo & safe-zone framing"
            )
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = draft.name,
                onValueChange = { draft = draft.copy(name = it) },
                label = { Text("Brand Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = vaultFieldColors()
            )
            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ColorHexField(
                    label = "Primary",
                    value = draft.primaryHex,
                    onValueChange = { draft = draft.copy(primaryHex = it) },
                    modifier = Modifier.weight(1f)
                )
                ColorHexField(
                    label = "Accent",
                    value = draft.accentHex,
                    onValueChange = { draft = draft.copy(accentHex = it) },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ColorHexField(
                    label = "Background",
                    value = draft.backgroundHex,
                    onValueChange = { draft = draft.copy(backgroundHex = it) },
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = draft.fontFamily,
                    onValueChange = { draft = draft.copy(fontFamily = it) },
                    label = { Text("Font") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = vaultFieldColors()
                )
            }
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.watermarkLabel,
                onValueChange = { draft = draft.copy(watermarkLabel = it) },
                label = { Text("Watermark Label") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = vaultFieldColors()
            )
            Spacer(Modifier.height(10.dp))

            Text(
                text = "Safe Zone",
                color = ForgeColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SafeZonePreset.entries.forEach { preset ->
                    ElasticClayChip(
                        label = preset.label,
                        selected = draft.safeZonePreset == preset,
                        accentColor = ForgeColors.ElectricCyan,
                        onClick = { draft = draft.copy(safeZonePreset = preset) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ElasticGlassOutlinedButton(
                    onClick = { logoPicker.launch(arrayOf("image/*")) },
                    accentColor = ForgeColors.ElectricCyan,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Image, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(draft.watermarkLogoName ?: "Attach Logo", fontSize = 12.sp, maxLines = 1)
                }

                ElasticClayButton(
                    onClick = { viewModel.saveBrandKit(draft) },
                    containerColor = ForgeColors.MoltenOrange,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save Brand Kit", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

private fun BrandKit.updatedSafeKey(): String =
    "$name-$primaryHex-$accentHex-$watermarkLogoName"

@Composable
private fun ColorHexField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val swatch = parseHexColor(value, ForgeColors.MoltenOrange)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        leadingIcon = {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(swatch)
                    .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
            )
        },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
        colors = vaultFieldColors()
    )
}

@Composable
private fun vaultFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ForgeColors.MoltenOrange,
    unfocusedBorderColor = ForgeColors.BorderSubtle,
    focusedTextColor = ForgeColors.TextPrimary,
    unfocusedTextColor = ForgeColors.TextPrimary,
    focusedLabelColor = ForgeColors.MoltenOrange,
    unfocusedLabelColor = ForgeColors.TextSecondary,
    focusedContainerColor = ForgeColors.SurfaceDark,
    unfocusedContainerColor = ForgeColors.SurfaceDark
)
