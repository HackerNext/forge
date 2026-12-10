package com.forge.studio.domain.engine

import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.ForgeProject
import java.io.File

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

    private val STARTER_NAMES = setOf("Forge Launch Reel", "Untitled Video", "New Reel")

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
                        ?: "Previous reel failed"
                    )
            latestJob?.status == CloudRunStatus.CANCELLED ->
                AgentPhase.ERROR to "Previous reel cancelled"
            else -> AgentPhase.IDLE to "Ready"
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
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return "New Reel"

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
            executionMode = source.executionMode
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
