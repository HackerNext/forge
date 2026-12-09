package com.forge.studio.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.forge.studio.ui.ForgeTab
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.components.elasticTouch
import com.forge.studio.ui.theme.ForgeColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForgeApp(viewModel: ForgeViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showProjectSwitcher by remember { mutableStateOf(false) }

    // Silky-smooth fluid app-opening entrance animation
    var appEntered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appEntered = true }

    val entranceAlpha by animateFloatAsState(
        targetValue = if (appEntered) 1f else 0f,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "appAlpha"
    )
    val entranceScale by animateFloatAsState(
        targetValue = if (appEntered) 1f else 0.94f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "appScale"
    )
    val entranceOffsetY by animateFloatAsState(
        targetValue = if (appEntered) 0f else 36f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "appOffsetY"
    )

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val ambientBackdrop = Brush.verticalGradient(
        colors = listOf(
            ForgeColors.MidnightMeshTop,
            ForgeColors.ObsidianBg,
            Color(0xFF07090F)
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ambientBackdrop)
            .graphicsLayer {
                alpha = entranceAlpha
                scaleX = entranceScale
                scaleY = entranceScale
                translationY = entranceOffsetY
            }
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = ForgeColors.SurfaceGlass,
                        titleContentColor = ForgeColors.TextPrimary
                    ),
                    title = {
                        Row(
                            modifier = Modifier.clickable { showProjectSwitcher = true },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "FORGE",
                                color = ForgeColors.MoltenOrange,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Black,
                                fontSize = 16.sp
                            )
                            Text(text = "/", color = ForgeColors.TextMuted, fontFamily = FontFamily.Monospace)
                            Text(
                                text = uiState.activeProject.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(
                                Icons.Rounded.ExpandMore,
                                contentDescription = "Switch workspace",
                                tint = ForgeColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    actions = {
                        val connected = uiState.engineSettings.isGitHubReady()
                        StatusBadge(
                            label = if (connected) "CLOUD ARMED" else "LOCAL SIM",
                            color = if (connected) ForgeColors.EmeraldOk else ForgeColors.AmberWarn,
                            showDot = true,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .clickable { viewModel.selectTab(ForgeTab.ENGINE) }
                        )
                    }
                )
            },
            bottomBar = {
                FrostedClayNavBar(
                    activeTab = uiState.activeTab,
                    onSelectTab = { viewModel.selectTab(it) }
                )
            }
        ) { innerPadding ->
            AnimatedContent(
                targetState = uiState.activeTab,
                transitionSpec = {
                    (fadeIn(tween(240)) +
                        scaleIn(initialScale = 0.97f, animationSpec = tween(240)) +
                        slideInVertically(initialOffsetY = { 18 })) togetherWith fadeOut(tween(150))
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                label = "tabTransition"
            ) { tab ->
                when (tab) {
                    ForgeTab.DIRECTOR -> AgentScreen(uiState, viewModel)
                    ForgeTab.VAULT -> SkillVaultScreen(uiState, viewModel)
                    ForgeTab.MONITOR -> StudioScreen(uiState, viewModel)
                    ForgeTab.ENGINE -> CloudEngineScreen(uiState, viewModel)
                }
            }
        }
    }

    if (showProjectSwitcher) {
        ProjectSwitcherDialog(
            uiState = uiState,
            onDismiss = { showProjectSwitcher = false },
            onSelectProject = {
                viewModel.selectProject(it)
                showProjectSwitcher = false
            },
            onCreateProject = { name ->
                viewModel.createNewProject(name)
                showProjectSwitcher = false
            },
            onDeleteProject = { viewModel.deleteProject(it) }
        )
    }
}

@Composable
private fun FrostedClayNavBar(
    activeTab: ForgeTab,
    onSelectTab: (ForgeTab) -> Unit
) {
    Surface(
        color = ForgeColors.SurfaceGlass,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        border = BorderStroke(1.dp, ForgeColors.BorderGlass),
        shadowElevation = 18.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ForgeTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val interactionSource = remember { MutableInteractionSource() }
                val icon = when (tab) {
                    ForgeTab.DIRECTOR -> Icons.Rounded.AutoAwesome
                    ForgeTab.VAULT -> Icons.Rounded.Layers
                    ForgeTab.MONITOR -> Icons.Rounded.Movie
                    ForgeTab.ENGINE -> Icons.Rounded.Cloud
                }
                val accent = when (tab) {
                    ForgeTab.DIRECTOR -> ForgeColors.MoltenOrange
                    ForgeTab.VAULT -> ForgeColors.ElectricCyan
                    ForgeTab.MONITOR -> ForgeColors.EmeraldOk
                    ForgeTab.ENGINE -> ForgeColors.IndigoAccent
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .elasticTouch(interactionSource, 0.91f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (selected) accent.copy(alpha = 0.18f) else Color.Transparent)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) { onSelectTab(tab) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = icon,
                            contentDescription = tab.label,
                            tint = if (selected) accent else ForgeColors.TextSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = tab.label,
                            color = if (selected) accent else ForgeColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectSwitcherDialog(
    uiState: com.forge.studio.ui.ForgeUiState,
    onDismiss: () -> Unit,
    onSelectProject: (String) -> Unit,
    onCreateProject: (String) -> Unit,
    onDeleteProject: (String) -> Unit
) {
    var newName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ForgeColors.SurfaceClay,
        title = { Text("Forge Director Workspaces", color = ForgeColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LazyColumn(
                    modifier = Modifier.height(210.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uiState.projects, key = { it.id }) { proj ->
                        val active = proj.id == uiState.activeProjectId
                        Surface(
                            onClick = { onSelectProject(proj.id) },
                            color = if (active) ForgeColors.MoltenSoft else ForgeColors.SurfaceDark,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                1.dp,
                                if (active) ForgeColors.MoltenOrange else ForgeColors.BorderSubtle
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = if (active) ForgeColors.MoltenOrange else ForgeColors.ElectricCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = proj.name,
                                        color = ForgeColors.TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = "${proj.aspectRatio.label} · ${proj.durationSec}s · ${proj.renderJobs.size} renders",
                                        color = ForgeColors.TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                if (uiState.projects.size > 1) {
                                    IconButton(onClick = { onDeleteProject(proj.id) }) {
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = "Delete",
                                            tint = ForgeColors.RoseError,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("New project name...", fontSize = 12.sp) },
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
                        onClick = { onCreateProject(newName) },
                        containerColor = ForgeColors.MoltenOrange
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = ForgeColors.TextSecondary)
            }
        }
    )
}
