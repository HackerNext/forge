package com.forge.studio.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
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
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.forge.studio.ui.ForgeDestination
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.ElasticGlassOutlinedButton
import com.forge.studio.ui.theme.ForgeTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForgeApp(viewModel: ForgeViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val palette = ForgeTheme.palette
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    var showRenameForkDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }
    BackHandler(enabled = !drawerState.isOpen && uiState.destination != ForgeDestination.MISSION) {
        viewModel.openDestination(ForgeDestination.MISSION)
    }

    val activeMission = uiState.activeProject
    val artifactCount = activeMission.artifactCount()

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            MissionDrawerContent(
                uiState = uiState,
                viewModel = viewModel,
                onCloseDrawer = { scope.launch { drawerState.close() } }
            )
        }
    ) {
        Scaffold(
            containerColor = palette.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = palette.background,
                            titleContentColor = palette.text
                        ),
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(
                                    imageVector = Icons.Rounded.Menu,
                                    contentDescription = "Open Mission Control drawer",
                                    tint = palette.text
                                )
                            }
                        },
                        title = {
                            when (uiState.destination) {
                                ForgeDestination.MISSION -> {
                                    Text(
                                        text = activeMission.name,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = palette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { showRenameForkDialog = true }
                                            .padding(horizontal = 6.dp, vertical = 4.dp)
                                    )
                                }
                                ForgeDestination.RULES_SKILLS -> {
                                    Text(
                                        text = "Rules & Skills",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = palette.text
                                    )
                                }
                                ForgeDestination.SETTINGS -> {
                                    Text(
                                        text = "Settings",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = palette.text
                                    )
                                }
                            }
                        },
                        actions = {
                            if (uiState.destination == ForgeDestination.MISSION) {
                                Surface(
                                    onClick = { viewModel.openArtifactsSheet() },
                                    color = palette.surface,
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(1.dp, palette.hairline),
                                    modifier = Modifier.padding(end = 12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Description,
                                            contentDescription = "Open Artifacts",
                                            tint = if (artifactCount > 0) palette.accent else palette.muted,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "Artifacts",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = palette.text
                                        )
                                        if (artifactCount > 0) {
                                            Box(
                                                modifier = Modifier
                                                    .size(18.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.accent),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = artifactCount.toString(),
                                                    color = palette.onAccent,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    )
                    HorizontalDivider(color = palette.hairline, thickness = 0.75.dp)
                }
            }
        ) { innerPadding ->
            AnimatedContent(
                targetState = uiState.destination,
                transitionSpec = {
                    fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                label = "missionControlContent"
            ) { dest ->
                when (dest) {
                    ForgeDestination.MISSION -> MissionThreadScreen(uiState = uiState, viewModel = viewModel)
                    ForgeDestination.RULES_SKILLS -> RulesAndSkillsScreen(uiState = uiState, viewModel = viewModel)
                    ForgeDestination.SETTINGS -> SettingsScreen(uiState = uiState, viewModel = viewModel)
                }
            }
        }
    }

    if (uiState.showArtifactsSheet) {
        ArtifactsBottomSheet(
            uiState = uiState,
            viewModel = viewModel,
            onDismiss = { viewModel.closeArtifactsSheet() }
        )
    }

    if (showRenameForkDialog) {
        var draftTitle by remember(activeMission.id) { mutableStateOf(activeMission.name) }
        AlertDialog(
            onDismissRequest = { showRenameForkDialog = false },
            containerColor = palette.surface,
            title = {
                Text(
                    text = "Mission Title",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = draftTitle,
                        onValueChange = { draftTitle = it },
                        label = { Text("Rename mission") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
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
                    ElasticGlassOutlinedButton(
                        onClick = {
                            showRenameForkDialog = false
                            viewModel.forkMission(activeMission.id)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.CallSplit, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Fork Mission to New Thread", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameActiveMission(draftTitle)
                    showRenameForkDialog = false
                }) {
                    Text("Save", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameForkDialog = false }) {
                    Text("Cancel", color = palette.muted)
                }
            }
        )
    }

    if (uiState.activeLogTitle != null) {
        AlertDialog(
            onDismissRequest = { viewModel.closeLogViewer() },
            containerColor = palette.surface,
            title = {
                Text(
                    text = uiState.activeLogTitle.orEmpty(),
                    color = palette.text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                ) {
                    Text(
                        text = uiState.activeLogContent.orEmpty(),
                        color = palette.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.closeLogViewer() }) {
                    Text("Close", color = palette.accent)
                }
            }
        )
    }
}
