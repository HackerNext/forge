package com.forge.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.ForgeThemeMode
import com.forge.studio.ui.ForgeDestination
import com.forge.studio.ui.ForgeUiState
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.components.ElasticClayButton
import com.forge.studio.ui.components.MissionStatusDot
import com.forge.studio.ui.theme.ForgeTheme

@Composable
fun MissionDrawerContent(
    uiState: ForgeUiState,
    viewModel: ForgeViewModel,
    onCloseDrawer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    val enabledRulesCount = uiState.learnedRules.count { it.enabled }
    val enabledSkillsCount = uiState.skills.count { it.enabled }

    ModalDrawerSheet(
        drawerContainerColor = palette.surface,
        drawerContentColor = palette.text,
        modifier = modifier.width(304.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Drawer Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Forge",
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.text
                    )
                    Text(
                        text = "Mission Control",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted
                    )
                }
                IconButton(
                    onClick = {
                        val next = if (palette.isDark) ForgeThemeMode.LIGHT else ForgeThemeMode.DARK
                        viewModel.setThemeMode(next)
                    }
                ) {
                    Icon(
                        imageVector = if (palette.isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        contentDescription = "Toggle Light/Dark theme",
                        tint = palette.muted,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // + New Mission Button
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                ElasticClayButton(
                    onClick = {
                        viewModel.createNewMission()
                        onCloseDrawer()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("New Mission", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = "INBOX",
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )

            // Inbox: Active & Past Missions with subtle status dots
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(uiState.projects, key = { it.id }) { proj ->
                    val isSelected = proj.id == uiState.activeProjectId &&
                        uiState.destination == ForgeDestination.MISSION
                    val status = ProjectLifecycle.deriveMissionStatus(
                        project = proj,
                        isActiveMission = proj.id == uiState.activeProjectId,
                        agentPhase = uiState.agentPhase,
                        isResearching = uiState.isLocalWorkflowRunning &&
                            uiState.localWorkflowLabel.contains("Research", ignoreCase = true)
                    )
                    DrawerMissionRow(
                        project = proj,
                        status = status,
                        selected = isSelected,
                        canDelete = uiState.projects.size > 1,
                        onClick = {
                            viewModel.selectMission(proj.id)
                            onCloseDrawer()
                        },
                        onDelete = { viewModel.deleteMission(proj.id) }
                    )
                }
            }

            HorizontalDivider(color = palette.hairline, thickness = 1.dp)

            // Rules & Skills
            DrawerNavigationRow(
                icon = Icons.Rounded.Layers,
                title = "Rules & Skills",
                subtitle = "$enabledRulesCount rule${if (enabledRulesCount == 1) "" else "s"} · $enabledSkillsCount skill${if (enabledSkillsCount == 1) "" else "s"}",
                selected = uiState.destination == ForgeDestination.RULES_SKILLS,
                onClick = {
                    viewModel.openDestination(ForgeDestination.RULES_SKILLS)
                    onCloseDrawer()
                }
            )

            // Settings at the bottom
            val ghReady = uiState.engineSettings.isGitHubReady()
            DrawerNavigationRow(
                icon = Icons.Rounded.Settings,
                title = "Settings",
                subtitle = if (ghReady) uiState.engineSettings.toGitHubConfig().repoSlug() else "Keys & Engine Sync",
                selected = uiState.destination == ForgeDestination.SETTINGS,
                onClick = {
                    viewModel.openDestination(ForgeDestination.SETTINGS)
                    onCloseDrawer()
                }
            )

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun DrawerMissionRow(
    project: ForgeProject,
    status: com.forge.studio.domain.model.MissionStatus,
    selected: Boolean,
    canDelete: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = ForgeTheme.palette
    Surface(
        onClick = onClick,
        color = if (selected) palette.elevated else palette.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MissionStatusDot(status = status, size = 8.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${status.label} · ${project.renderStack.shortLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                    maxLines = 1
                )
            }
            if (canDelete) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "Delete mission",
                    tint = palette.muted.copy(alpha = 0.7f),
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onDelete() }
                )
            }
        }
    }
}

@Composable
private fun DrawerNavigationRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = ForgeTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) palette.elevated else palette.surface)
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) palette.accent else palette.muted,
            modifier = Modifier.size(19.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = palette.text
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
