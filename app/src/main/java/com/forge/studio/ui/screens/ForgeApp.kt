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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.forge.studio.ui.components.StatusBadge
import com.forge.studio.ui.components.elasticTouch
import com.forge.studio.ui.theme.ForgeColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForgeApp(viewModel: ForgeViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var tutorialTopic by remember { mutableStateOf<TutorialTopic?>(null) }

    var appEntered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appEntered = true }

    val entranceAlpha by animateFloatAsState(
        targetValue = if (appEntered) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "appAlpha"
    )
    val entranceScale by animateFloatAsState(
        targetValue = if (appEntered) 1f else 0.96f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "appScale"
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
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { viewModel.selectTab(ForgeTab.PROJECTS) }
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "FORGE",
                                color = ForgeColors.MoltenOrange,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Black,
                                fontSize = 15.sp
                            )
                            Text(text = "/", color = ForgeColors.TextMuted, fontFamily = FontFamily.Monospace)
                            Text(
                                text = uiState.activeProject.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                tutorialTopic = when (uiState.activeTab) {
                                    ForgeTab.DIRECTOR -> TutorialTopic.DIRECTOR
                                    ForgeTab.MONITOR -> TutorialTopic.STUDIO
                                    ForgeTab.PROJECTS -> TutorialTopic.PROJECTS
                                    ForgeTab.VAULT -> TutorialTopic.VAULT
                                    ForgeTab.ENGINE -> TutorialTopic.SETTINGS
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                                contentDescription = "Tutorial",
                                tint = ForgeColors.ElectricCyan,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        val connected = uiState.engineSettings.isGitHubReady()
                        StatusBadge(
                            label = if (connected) "CLOUD" else "LOCAL",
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
                    (fadeIn(tween(200)) +
                        scaleIn(initialScale = 0.98f, animationSpec = tween(200)) +
                        slideInVertically(initialOffsetY = { 12 })) togetherWith fadeOut(tween(140))
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                label = "tabTransition"
            ) { tab ->
                when (tab) {
                    ForgeTab.DIRECTOR -> AgentScreen(uiState, viewModel)
                    ForgeTab.MONITOR -> StudioScreen(uiState, viewModel)
                    ForgeTab.PROJECTS -> ProjectsScreen(uiState, viewModel)
                    ForgeTab.VAULT -> SkillVaultScreen(
                        uiState = uiState,
                        viewModel = viewModel,
                        onOpenTutorial = { tutorialTopic = TutorialTopic.VAULT }
                    )
                    ForgeTab.ENGINE -> CloudEngineScreen(
                        uiState = uiState,
                        viewModel = viewModel,
                        onOpenTutorial = { tutorialTopic = TutorialTopic.VAULT }
                    )
                }
            }
        }
    }

    tutorialTopic?.let { topic ->
        TutorialDialog(
            initialTopic = topic,
            onDismiss = { tutorialTopic = null }
        )
    }

    if (uiState.activeLogTitle != null) {
        AlertDialog(
            onDismissRequest = { viewModel.closeLogViewer() },
            containerColor = ForgeColors.SurfaceDark,
            title = {
                Text(
                    text = uiState.activeLogTitle.orEmpty(),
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
private fun FrostedClayNavBar(
    activeTab: ForgeTab,
    onSelectTab: (ForgeTab) -> Unit
) {
    Surface(
        color = ForgeColors.SurfaceGlass,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        border = BorderStroke(1.dp, ForgeColors.BorderSubtle.copy(alpha = 0.65f)),
        shadowElevation = 10.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ForgeTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val interactionSource = remember { MutableInteractionSource() }
                val icon = when (tab) {
                    ForgeTab.DIRECTOR -> Icons.Rounded.AutoAwesome
                    ForgeTab.MONITOR -> Icons.Rounded.Movie
                    ForgeTab.PROJECTS -> Icons.Rounded.FolderOpen
                    ForgeTab.VAULT -> Icons.Rounded.Layers
                    ForgeTab.ENGINE -> Icons.Rounded.Settings
                }
                val accent = when (tab) {
                    ForgeTab.DIRECTOR -> ForgeColors.MoltenOrange
                    ForgeTab.MONITOR -> ForgeColors.EmeraldOk
                    ForgeTab.PROJECTS -> ForgeColors.AmberWarn
                    ForgeTab.VAULT -> ForgeColors.ElectricCyan
                    ForgeTab.ENGINE -> ForgeColors.IndigoAccent
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .elasticTouch(interactionSource, 0.93f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) accent.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) { onSelectTab(tab) }
                        .padding(vertical = 8.dp, horizontal = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = icon,
                            contentDescription = tab.label,
                            tint = if (selected) accent else ForgeColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = tab.label,
                            color = if (selected) accent else ForgeColors.TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
