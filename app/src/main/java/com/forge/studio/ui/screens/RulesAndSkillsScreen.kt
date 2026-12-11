package com.forge.studio.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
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
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.domain.model.SafeZonePreset
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.EditorialCard
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.ElasticClayChip
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.components.SectionHeader
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.components.parseHexColor
import com.forge.studio.ui.theme.ForgeTheme

private enum class VaultTab(val label: String) {
    RULES("Learned Rules"),
    SKILLS("Video Skills"),
    BRAND("Brand Kits")
}

@Composable
fun RulesAndSkillsScreen(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    var activeTab by remember { mutableStateOf(VaultTab.RULES) }
    var githubRepoInput by remember { mutableStateOf("remotion-dev/skills") }
    var editingSkill by remember { mutableStateOf<AgentSkillPack?>(null) }
    var showNewSkillDialog by remember { mutableStateOf(false) }
    var showNewRuleDialog by remember { mutableStateOf(false) }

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
            .background(palette.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            SectionHeader(
                title = "Rules & Skills",
                subtitle = "Persistent /learn rules, stack defaults, and SKILL.md packs"
            )
        }

        // Default Video Stack selector
        item {
            EditorialCard(containerColor = palette.surface) {
                Text(
                    text = "Active Video Stack",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = uiState.activeProject.renderStack.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RenderStack.entries.forEach { stack ->
                        ElasticClayChip(
                            label = stack.shortLabel,
                            selected = uiState.activeProject.renderStack == stack,
                            onClick = { viewModel.setRenderStack(stack) }
                        )
                    }
                }
            }
        }

        // Tab Switcher
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ElasticClayChip(
                    label = "Rules (${uiState.learnedRules.count { it.enabled }})",
                    selected = activeTab == VaultTab.RULES,
                    modifier = Modifier.weight(1f),
                    onClick = { activeTab = VaultTab.RULES }
                )
                ElasticClayChip(
                    label = "Skills (${uiState.skills.count { it.enabled }})",
                    selected = activeTab == VaultTab.SKILLS,
                    modifier = Modifier.weight(1f),
                    onClick = { activeTab = VaultTab.SKILLS }
                )
                ElasticClayChip(
                    label = "Brand (${uiState.brandKits.size})",
                    selected = activeTab == VaultTab.BRAND,
                    modifier = Modifier.weight(1f),
                    onClick = { activeTab = VaultTab.BRAND }
                )
            }
        }

        when (activeTab) {
            VaultTab.RULES -> {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Injected into /research, /grill-me, /plan & cloud renders",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        ElasticClayButton(
                            onClick = { showNewRuleDialog = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Rule", fontSize = 12.sp)
                        }
                    }
                }

                if (uiState.learnedRules.isEmpty()) {
                    item {
                        EditorialCard(containerColor = palette.surface) {
                            Text(
                                text = "No persistent rules saved yet",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.text
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Use /learn in any mission thread or tap Add Rule to persist preferences across every render.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted
                            )
                        }
                    }
                } else {
                    items(uiState.learnedRules, key = { it.id }) { rule ->
                        EditorialCard(containerColor = palette.surface) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = rule.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = palette.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        StatusBadge(label = rule.category, color = palette.accent)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = rule.ruleText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { viewModel.toggleRuleEnabled(rule.id, it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = palette.onAccent,
                                            checkedTrackColor = palette.accent
                                        )
                                    )
                                    IconButton(onClick = { viewModel.deleteLearnedRule(rule.id) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Delete rule",
                                            tint = palette.muted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            VaultTab.SKILLS -> {
                item {
                    EditorialCard(containerColor = palette.surface) {
                        Text(
                            text = "Import SKILL.md Packs",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.text
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ElasticClayButton(
                                onClick = { multiDocPicker.launch(arrayOf("*/*")) },
                                enabled = !uiState.isImportingSkill,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Upload .skill", fontSize = 12.sp, maxLines = 1)
                            }
                            ElasticGlassOutlinedButton(
                                onClick = { showNewSkillDialog = true }
                            ) {
                                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New", fontSize = 12.sp)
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
                                label = { Text("GitHub Repo") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = editorialFieldColors()
                            )
                            ElasticClayButton(
                                onClick = { viewModel.importSkillsFromGitHubRepo(githubRepoInput) },
                                enabled = !uiState.isImportingSkill && githubRepoInput.isNotBlank(),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
                            ) {
                                if (uiState.isImportingSkill) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.onAccent)
                                } else {
                                    Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                items(uiState.skills, key = { it.id }) { skill ->
                    EditorialCard(containerColor = palette.surface) {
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
                                        color = palette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    StatusBadge(
                                        label = if (skill.isBuiltIn) "CORE" else "CUSTOM",
                                        color = if (skill.isBuiltIn) palette.info else palette.accent
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "${skill.slug} · ${skill.files.size} file${if (skill.files.size == 1) "" else "s"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.muted
                                )
                            }
                            Switch(
                                checked = skill.enabled,
                                onCheckedChange = { viewModel.toggleSkillEnabled(skill.id, it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = palette.onAccent,
                                    checkedTrackColor = palette.accent
                                )
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = skill.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ElasticGlassOutlinedButton(
                                onClick = { editingSkill = skill },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Edit Files", fontSize = 12.sp)
                            }
                            if (!skill.isBuiltIn) {
                                IconButton(onClick = { viewModel.deleteSkill(skill.id) }) {
                                    Icon(Icons.Rounded.Delete, "Delete Skill", tint = palette.error)
                                }
                            }
                        }
                    }
                }
            }

            VaultTab.BRAND -> {
                item {
                    BrandKitEditorialSection(uiState = uiState, viewModel = viewModel)
                }
            }
        }
    }

    editingSkill?.let { skill ->
        val fresh = uiState.skills.firstOrNull { it.id == skill.id } ?: skill
        SkillEditorDialog(
            skill = fresh,
            onDismiss = { editingSkill = null },
            onSaveFile = { relPath, content -> viewModel.updateSkillFile(fresh.id, relPath, content) },
            onAddSubFile = { relPath -> viewModel.addSkillSubFile(fresh.id, relPath) }
        )
    }

    if (showNewSkillDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewSkillDialog = false },
            containerColor = palette.surface,
            title = { Text("Create Skill Pack", style = MaterialTheme.typography.titleLarge, color = palette.text) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Skill Name") },
                    singleLine = true,
                    colors = editorialFieldColors()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.createEmptySkill(name)
                    showNewSkillDialog = false
                }) {
                    Text("Create", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewSkillDialog = false }) {
                    Text("Cancel", color = palette.muted)
                }
            }
        )
    }

    if (showNewRuleDialog) {
        var title by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("Director") }
        var ruleText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewRuleDialog = false },
            containerColor = palette.surface,
            title = { Text("New Persistent Rule", style = MaterialTheme.typography.titleLarge, color = palette.text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = editorialFieldColors()
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category (Hook / Visuals / Pacing / Audio)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = editorialFieldColors()
                    )
                    OutlinedTextField(
                        value = ruleText,
                        onValueChange = { ruleText = it },
                        label = { Text("Imperative Rule") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = editorialFieldColors()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (ruleText.isNotBlank()) {
                        viewModel.addManualRule(title, category, ruleText)
                        showNewRuleDialog = false
                    }
                }) {
                    Text("Save", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewRuleDialog = false }) {
                    Text("Cancel", color = palette.muted)
                }
            }
        )
    }
}

@Composable
private fun SkillEditorDialog(
    skill: AgentSkillPack,
    onDismiss: () -> Unit,
    onSaveFile: (String, String) -> Unit,
    onAddSubFile: (String) -> Unit
) {
    val palette = ForgeTheme.palette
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
        containerColor = palette.surface,
        title = {
            Column {
                Text(skill.name, color = palette.text, style = MaterialTheme.typography.titleLarge)
                Text(skill.slug, color = palette.accent, style = MaterialTheme.typography.labelMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(skill.files, key = { it.relativePath }) { entry ->
                        ElasticClayChip(
                            label = entry.relativePath,
                            selected = entry.relativePath == selectedRel,
                            onClick = { selectedRel = entry.relativePath }
                        )
                    }
                    item {
                        ElasticClayChip(
                            label = "+ Subfile",
                            selected = false,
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
                            colors = editorialFieldColors()
                        )
                        TextButton(onClick = {
                            if (newSubPath.isNotBlank()) {
                                onAddSubFile(newSubPath)
                                selectedRel = newSubPath.trim()
                                newSubPath = ""
                                showAddSub = false
                            }
                        }) {
                            Text("Add", color = palette.accent)
                        }
                    }
                }

                if (currentEntry?.isBinaryBase64 == true) {
                    Text(
                        text = "Binary asset (${currentEntry.content.length} base64 chars).",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted
                    )
                } else {
                    BasicTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        textStyle = TextStyle(
                            color = palette.text,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        ),
                        cursorBrush = SolidColor(palette.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.codeBg)
                            .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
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
                Text("Save", color = palette.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = palette.muted)
            }
        }
    )
}

@Composable
private fun BrandKitEditorialSection(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel
) {
    val palette = ForgeTheme.palette
    val active = uiState.activeBrandKit
    var draft by remember(active.id, active.name, active.primaryHex, active.accentHex, active.watermarkLogoName) {
        mutableStateOf(active)
    }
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
                    onClick = { viewModel.selectBrandKit(kit.id) }
                )
            }
        }

        EditorialCard(containerColor = palette.surface) {
            Text(
                text = "Brand Kit",
                style = MaterialTheme.typography.titleMedium,
                color = palette.text
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = draft.name,
                onValueChange = { draft = draft.copy(name = it) },
                label = { Text("Brand Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = editorialFieldColors()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ColorHexInput(
                    label = "Primary",
                    value = draft.primaryHex,
                    onValueChange = { draft = draft.copy(primaryHex = it) },
                    modifier = Modifier.weight(1f)
                )
                ColorHexInput(
                    label = "Accent",
                    value = draft.accentHex,
                    onValueChange = { draft = draft.copy(accentHex = it) },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = draft.watermarkLabel,
                onValueChange = { draft = draft.copy(watermarkLabel = it) },
                label = { Text("Watermark") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = editorialFieldColors()
            )
            Spacer(Modifier.height(10.dp))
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
                        onClick = { draft = draft.copy(safeZonePreset = preset) }
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ElasticGlassOutlinedButton(
                    onClick = { logoPicker.launch(arrayOf("image/*")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Image, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(draft.watermarkLogoName ?: "Attach Logo", fontSize = 12.sp, maxLines = 1)
                }
                ElasticClayButton(
                    onClick = { viewModel.saveBrandKit(draft) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save Kit", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ColorHexInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    val swatch = parseHexColor(value, palette.accent)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        leadingIcon = {
            Box(
                modifier = Modifier
                    .size(15.dp)
                    .clip(CircleShape)
                    .background(swatch)
                    .border(1.dp, palette.hairline, CircleShape)
            )
        },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
        colors = editorialFieldColors()
    )
}

@Composable
private fun editorialFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ForgeTheme.palette.accent,
    unfocusedBorderColor = ForgeTheme.palette.hairline,
    focusedTextColor = ForgeTheme.palette.text,
    unfocusedTextColor = ForgeTheme.palette.text,
    focusedLabelColor = ForgeTheme.palette.accent,
    unfocusedLabelColor = ForgeTheme.palette.muted,
    focusedContainerColor = ForgeTheme.palette.elevated,
    unfocusedContainerColor = ForgeTheme.palette.elevated
)
