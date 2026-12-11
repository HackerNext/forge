package com.forge.studio.domain.engine

import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.MissionStatus
import com.forge.studio.domain.model.RenderStack
import java.io.File
import java.util.UUID

data class ProjectFileItem(
    val name: String,
    val fullPath: String,
    val detail: String,
    val workspacePath: String? = null
)

data class ProjectFolderGroup(
    val folderName: String,
    val items: List<ProjectFileItem>
)

data class DeleteProjectOutcome(
    val remainingProjects: List<ForgeProject>,
    val nextActiveProject: ForgeProject,
    val createdFallbackStarter: Boolean
)

object ProjectLifecycle {

    private val STARTER_NAMES = setOf("Forge Launch Reel", "Untitled Video", "New Reel", "New Mission")

    fun isReelCompletedOrFailed(project: ForgeProject, agentPhase: AgentPhase): Boolean {
        if (agentPhase == AgentPhase.COMPLETED || agentPhase == AgentPhase.ERROR) return true
        if (!project.activeVideoPath.isNullOrBlank()) return true
        val latestStatus = project.renderJobs.firstOrNull()?.status
        return latestStatus == CloudRunStatus.COMPLETED_SUCCESS ||
            latestStatus == CloudRunStatus.COMPLETED_FAILURE ||
            latestStatus == CloudRunStatus.CANCELLED
    }

    fun deriveAgentPhaseForProject(project: ForgeProject): Pair<AgentPhase, String> {
        val latestJob = project.renderJobs.firstOrNull()
        return when {
            latestJob?.status == CloudRunStatus.COMPLETED_SUCCESS || !project.activeVideoPath.isNullOrBlank() ->
                AgentPhase.COMPLETED to "Reel ready"
            latestJob?.status == CloudRunStatus.COMPLETED_FAILURE ->
                AgentPhase.ERROR to (
                    latestJob.diagnosticsMessage
                        ?.lineSequence()
                        ?.firstOrNull { it.isNotBlank() }
                        ?.take(90)
                        ?: "Previous render failed"
                    )
            latestJob?.status == CloudRunStatus.CANCELLED ->
                AgentPhase.ERROR to "Render cancelled"
            else -> AgentPhase.IDLE to "Ready"
        }
    }

    fun deriveMissionStatus(
        project: ForgeProject,
        isActiveMission: Boolean,
        agentPhase: AgentPhase,
        isResearching: Boolean = false
    ): MissionStatus {
        val latestJob = project.renderJobs.firstOrNull()
        return when {
            isActiveMission && isResearching -> MissionStatus.RESEARCHING
            isActiveMission && agentPhase == AgentPhase.RENDERING_CLOUD -> MissionStatus.RENDERING
            isActiveMission && project.grillSession != null && !project.grillSession.isAligned -> MissionStatus.GRILLING
            latestJob?.status == CloudRunStatus.IN_PROGRESS || latestJob?.status == CloudRunStatus.QUEUED -> MissionStatus.RENDERING
            !project.activeVideoPath.isNullOrBlank() || latestJob?.status == CloudRunStatus.COMPLETED_SUCCESS -> MissionStatus.DONE
            latestJob?.status == CloudRunStatus.COMPLETED_FAILURE || latestJob?.status == CloudRunStatus.CANCELLED -> MissionStatus.FAILED
            isActiveMission && agentPhase == AgentPhase.ERROR -> MissionStatus.FAILED
            project.planArtifact != null && !project.planArtifact.isLocked -> MissionStatus.NEEDS_REVIEW
            project.grillSession != null && !project.grillSession.isAligned -> MissionStatus.GRILLING
            else -> project.missionStatus
        }
    }

    fun shouldAutoRenameStarter(project: ForgeProject): Boolean {
        return project.lastPrompt.isBlank() &&
            project.renderJobs.isEmpty() &&
            project.activeVideoPath.isNullOrBlank() &&
            project.name in STARTER_NAMES
    }

    fun deriveProjectTitleFromPrompt(prompt: String): String {
        val cleaned = prompt
            .replace(Regex("^/(?:grill-me|research|plan|btw|learn|fork|fast|goal)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return "New Mission"

        val words = cleaned.split(" ")
        val builder = StringBuilder()
        for (word in words) {
            val nextLen = if (builder.isEmpty()) word.length else builder.length + 1 + word.length
            if (nextLen > 36 && builder.isNotEmpty()) break
            if (builder.isNotEmpty()) builder.append(' ')
            builder.append(word)
        }
        val title = builder.toString()
            .trimEnd('.', ',', ';', ':', '-', '!', '?')
            .ifBlank { cleaned.take(36) }
        return title.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    fun createProjectFromCurrentSpecs(source: ForgeProject, prompt: String): ForgeProject {
        val starter = CloudEngineTemplates.createStarterProject(
            name = deriveProjectTitleFromPrompt(prompt),
            aspectRatio = source.aspectRatio,
            fps = source.fps,
            durationSec = source.durationSec,
            renderMode = source.renderMode
        )
        return starter.copy(
            directorMode = source.directorMode,
            voiceId = source.voiceId,
            codec = source.codec,
            crf = source.crf,
            executionMode = source.executionMode,
            renderStack = source.renderStack,
            selectedGeminiModelId = source.selectedGeminiModelId
        )
    }

    fun forkMission(
        source: ForgeProject,
        targetStack: RenderStack? = null,
        newTitle: String? = null
    ): ForgeProject {
        val chosenStack = targetStack ?: source.renderStack
        val baseTitle = source.name.removeSuffix(" (Fork)").trim()
        val resolvedTitle = newTitle?.trim()?.takeIf { it.isNotBlank() }
            ?: if (targetStack != null && targetStack != source.renderStack) {
                "$baseTitle · ${targetStack.shortLabel}"
            } else {
                "$baseTitle (Fork)"
            }

        val clonedPlan = source.planArtifact?.copy(
            id = UUID.randomUUID().toString().take(8),
            selectedStack = chosenStack,
            isLocked = false,
            createdAtMs = System.currentTimeMillis()
        )
        val clonedResearch = source.researchBrief?.copy(
            id = UUID.randomUUID().toString().take(8)
        )
        val forkEvent = AgentMessage(
            role = MessageRole.SYSTEM_EVENT,
            content = "Forked from \"${source.name}\" onto ${chosenStack.label}."
        )
        val nextStatus = when {
            clonedPlan != null -> MissionStatus.NEEDS_REVIEW
            source.grillSession != null && !source.grillSession.isAligned -> MissionStatus.GRILLING
            else -> MissionStatus.IDLE
        }

        return source.copy(
            id = UUID.randomUUID().toString().take(8),
            name = resolvedTitle,
            renderStack = chosenStack,
            missionStatus = nextStatus,
            researchBrief = clonedResearch,
            planArtifact = clonedPlan,
            grillSession = source.grillSession,
            pendingPlanComments = source.pendingPlanComments,
            forkedFromTitle = source.name,
            messages = source.messages + forkEvent,
            renderJobs = emptyList(),
            activeVideoPath = null,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    fun deleteProjectFromList(
        projects: List<ForgeProject>,
        activeProjectId: String,
        deleteId: String
    ): DeleteProjectOutcome {
        val filtered = projects.filterNot { it.id == deleteId }
        if (filtered.isEmpty()) {
            val fresh = CloudEngineTemplates.createStarterProject("New Reel")
            return DeleteProjectOutcome(
                remainingProjects = listOf(fresh),
                nextActiveProject = fresh,
                createdFallbackStarter = true
            )
        }
        val nextActive = if (activeProjectId == deleteId) {
            filtered.first()
        } else {
            filtered.firstOrNull { it.id == activeProjectId } ?: filtered.first()
        }
        return DeleteProjectOutcome(
            remainingProjects = filtered,
            nextActiveProject = nextActive,
            createdFallbackStarter = false
        )
    }

    fun groupProjectFilesIntoFolders(project: ForgeProject): List<ProjectFolderGroup> {
        val srcItems = mutableListOf<ProjectFileItem>()
        val publicItems = mutableListOf<ProjectFileItem>()
        val ffmpegItems = mutableListOf<ProjectFileItem>()
        val rootItems = mutableListOf<ProjectFileItem>()

        project.files.sortedBy { it.path }.forEach { file ->
            val lineCount = file.content.lines().size
            val detail = "$lineCount lines"
            when {
                file.path.startsWith("src/") -> srcItems += ProjectFileItem(
                    name = file.path.removePrefix("src/"),
                    fullPath = file.path,
                    detail = detail,
                    workspacePath = file.path
                )
                file.path.startsWith("public/") -> publicItems += ProjectFileItem(
                    name = file.path.removePrefix("public/"),
                    fullPath = file.path,
                    detail = detail,
                    workspacePath = file.path
                )
                file.path.startsWith("ffmpeg/") -> ffmpegItems += ProjectFileItem(
                    name = file.path.removePrefix("ffmpeg/"),
                    fullPath = file.path,
                    detail = detail,
                    workspacePath = file.path
                )
                else -> rootItems += ProjectFileItem(
                    name = file.path,
                    fullPath = file.path,
                    detail = detail,
                    workspacePath = file.path
                )
            }
        }

        project.attachments.forEach { att ->
            val relName = att.repoRelativePath.removePrefix("public/").ifBlank { att.displayName }
            publicItems += ProjectFileItem(
                name = relName,
                fullPath = att.repoRelativePath,
                detail = "${att.kind.name.lowercase()} · ${formatSize(att.sizeBytes)}",
                workspacePath = null
            )
        }

        val renderItems = mutableListOf<ProjectFileItem>()
        val seenRenderPaths = mutableSetOf<String>()
        val videoPath = project.activeVideoPath ?: project.renderJobs.firstOrNull()?.localVideoPath
        if (!videoPath.isNullOrBlank()) {
            val file = File(videoPath)
            seenRenderPaths += videoPath
            val detail = if (file.exists()) formatSize(file.length()) else "Video"
            renderItems += ProjectFileItem(
                name = file.name.ifBlank { "final_reel.mp4" },
                fullPath = "renders/${file.name.ifBlank { "final_reel.mp4" }}",
                detail = detail,
                workspacePath = null
            )
        }
        project.renderJobs.firstOrNull()?.localFramePaths.orEmpty().forEach { framePath ->
            if (seenRenderPaths.add(framePath)) {
                val file = File(framePath)
                renderItems += ProjectFileItem(
                    name = file.name,
                    fullPath = "renders/${file.name}",
                    detail = "QA snapshot",
                    workspacePath = null
                )
            }
        }

        return buildList {
            if (srcItems.isNotEmpty()) add(ProjectFolderGroup("src/", srcItems))
            if (publicItems.isNotEmpty()) add(ProjectFolderGroup("public/", publicItems))
            if (ffmpegItems.isNotEmpty()) add(ProjectFolderGroup("ffmpeg/", ffmpegItems))
            if (renderItems.isNotEmpty()) add(ProjectFolderGroup("renders/", renderItems))
            if (rootItems.isNotEmpty()) add(ProjectFolderGroup("config/", rootItems))
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format("%.1f MB", bytes / (1024f * 1024f))
    }
}
