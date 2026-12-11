package com.forge.studio.domain.engine

import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.CloudRenderJob
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.GrillQaEntry
import com.forge.studio.domain.model.LearnedRule
import com.forge.studio.domain.model.MessageKind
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
    private val GENERIC_PLACEHOLDER_TOPICS = setOf(
        "short-form vertical video story",
        "new mission",
        "forge launch reel",
        "new reel",
        "untitled video",
        "apply the pending inline beat comments."
    )

    fun isMissingGeminiKeyErrorCard(message: AgentMessage): Boolean {
        if (message.kind != MessageKind.ERROR_CARD) return false
        if (message.errorTitle.equals("Gemini API key needed", ignoreCase = true)) return true
        val lower = message.content.lowercase()
        return lower.contains("add your gemini api key") ||
            lower.contains("gemini api key is missing")
    }

    fun clearMissingGeminiKeyErrors(project: ForgeProject): ForgeProject {
        val filtered = project.messages.filterNot { isMissingGeminiKeyErrorCard(it) }
        if (filtered.size == project.messages.size) return project
        val nextStatus = if (
            project.missionStatus == MissionStatus.FAILED &&
            filtered.none { it.kind == MessageKind.ERROR_CARD } &&
            project.renderJobs.firstOrNull()?.status != CloudRunStatus.COMPLETED_FAILURE
        ) {
            when {
                project.planArtifact != null -> MissionStatus.NEEDS_REVIEW
                project.grillSession != null && !project.grillSession.isAligned -> MissionStatus.GRILLING
                else -> MissionStatus.IDLE
            }
        } else {
            project.missionStatus
        }
        return project.copy(messages = filtered, missionStatus = nextStatus)
    }

    fun isGenericTopicPlaceholder(raw: String): Boolean {
        val clean = raw.trim()
        if (clean.isBlank()) return true
        val lower = clean.lowercase()
        return lower in GENERIC_PLACEHOLDER_TOPICS || isRefinementInstruction(clean)
    }

    fun isRefinementInstruction(raw: String): Boolean {
        val lower = raw.trim().lowercase()
        return lower == "apply the pending inline beat comments." ||
            lower.startsWith("use opening hook:") ||
            lower.startsWith("apply the pending inline")
    }

    fun resolveMissionTopic(project: ForgeProject, explicitInput: String = ""): String {
        val candidates = listOf(
            explicitInput.trim(),
            project.grillSession?.topic.orEmpty().trim(),
            project.originalTopic.trim(),
            project.researchBrief?.topic.orEmpty().trim(),
            project.lastPrompt.trim(),
            project.name.trim()
        )
        return candidates.firstOrNull { !isGenericTopicPlaceholder(it) }.orEmpty()
    }

    fun resolveEffectiveGrillHistory(project: ForgeProject): List<GrillQaEntry> {
        val sessionHistory = project.grillSession?.history.orEmpty()
        return if (sessionHistory.isNotEmpty()) sessionHistory else project.grillHistory
    }

    fun buildCombinedGrillBrief(
        topic: String,
        history: List<GrillQaEntry>,
        alignmentSummary: String = ""
    ): String {
        val cleanTopic = topic.trim()
        val answered = history.filter { !it.skipped && it.answer.isNotBlank() }
        return buildString {
            if (cleanTopic.isNotBlank()) {
                append("Topic: ").append(cleanTopic)
            }
            if (answered.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("Creative Direction (/grill-me Q&A):")
                answered.forEach { entry ->
                    append("\n- ").append(entry.category.ifBlank { "Decision" })
                    if (entry.question.isNotBlank()) {
                        append(" (").append(entry.question.trim()).append(")")
                    }
                    append(": ").append(entry.answer.trim())
                }
            }
            if (alignmentSummary.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append("Alignment Summary: ").append(alignmentSummary.trim())
            }
        }.trim()
    }

    fun buildCloudPlanSummary(
        project: ForgeProject,
        activeRules: List<LearnedRule>,
        explicitTopic: String = "",
        maxChars: Int = 3500
    ): String {
        val exactTopic = resolveMissionTopic(project, explicitTopic)
        val grillHistory = resolveEffectiveGrillHistory(project)
        val alignment = project.grillSession?.alignmentSummary?.ifBlank { null }
            ?: project.grillAlignmentSummary
        val grillBrief = buildCombinedGrillBrief(exactTopic, grillHistory, alignment)
        val planSummary = project.planArtifact?.toCompactSummary(activeRules)
            ?: buildString {
                val enabledRules = activeRules.filter { it.enabled }
                if (enabledRules.isNotEmpty()) {
                    appendLine("Active Rules: " + enabledRules.joinToString(" | ") { it.ruleText.take(100) })
                }
            }.trim()

        return buildString {
            if (grillBrief.isNotBlank()) {
                append(grillBrief)
            } else if (exactTopic.isNotBlank()) {
                append("Topic: ").append(exactTopic)
            }
            if (planSummary.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(planSummary)
            }
        }.trim().take(maxChars)
    }

    fun buildCloudDispatchPrompt(
        project: ForgeProject,
        explicitTopic: String = "",
        planSummary: String = "",
        maxChars: Int = 3500
    ): String {
        val exactTopic = resolveMissionTopic(project, explicitTopic)
        val grillHistory = resolveEffectiveGrillHistory(project)
        val alignment = project.grillSession?.alignmentSummary?.ifBlank { null }
            ?: project.grillAlignmentSummary
        val grillBrief = buildCombinedGrillBrief(exactTopic, grillHistory, alignment)
        val head = grillBrief.ifBlank { exactTopic }.ifBlank { project.name }
        return buildString {
            append(head)
            val planBody = project.planArtifact?.toCompactSummary(emptyList()).orEmpty()
            if (planBody.isNotBlank()) {
                append("\n\n=== LOCKED PLAN ===\n")
                append(planBody)
            } else if (planSummary.isNotBlank()) {
                val remainder = if (grillBrief.isNotBlank() && planSummary.startsWith(grillBrief)) {
                    planSummary.removePrefix(grillBrief).trim()
                } else if (planSummary == head || head.contains(planSummary)) {
                    ""
                } else {
                    planSummary.trim()
                }
                if (remainder.isNotBlank()) {
                    append("\n\n=== PLAN & RULES ===\n")
                    append(remainder)
                }
            }
        }.trim().take(maxChars)
    }

    fun resolvedSuccessfulJobForMission(project: ForgeProject): CloudRenderJob? {
        if (project.missionStatus == MissionStatus.FAILED) return null
        val latest = project.renderJobs.firstOrNull { it.projectId == project.id }
        if (latest != null && (latest.status == CloudRunStatus.COMPLETED_FAILURE || latest.status == CloudRunStatus.CANCELLED)) {
            return null
        }
        return project.renderJobs.firstOrNull {
            it.projectId == project.id &&
                it.status == CloudRunStatus.COMPLETED_SUCCESS &&
                !it.localVideoPath.isNullOrBlank() &&
                File(it.localVideoPath).exists()
        }
    }

    fun resolvedVideoPathForMission(project: ForgeProject): String? {
        if (project.missionStatus == MissionStatus.FAILED) return null
        val matchedJob = resolvedSuccessfulJobForMission(project)
        if (matchedJob != null) return matchedJob.localVideoPath
        if (project.renderJobs.isEmpty() && project.missionStatus == MissionStatus.DONE) {
            return project.activeVideoPath?.takeIf { File(it).exists() }
        }
        return null
    }

    fun isReelCompletedOrFailed(project: ForgeProject, agentPhase: AgentPhase): Boolean {
        if (agentPhase == AgentPhase.COMPLETED || agentPhase == AgentPhase.ERROR) return true
        val latestStatus = project.renderJobs.firstOrNull { it.projectId == project.id }?.status
        if (latestStatus == CloudRunStatus.IN_PROGRESS || latestStatus == CloudRunStatus.QUEUED) {
            return false
        }
        if (resolvedVideoPathForMission(project) != null) return true
        if (project.missionStatus == MissionStatus.DONE || project.missionStatus == MissionStatus.FAILED) {
            return true
        }
        return latestStatus == CloudRunStatus.COMPLETED_SUCCESS ||
            latestStatus == CloudRunStatus.COMPLETED_FAILURE ||
            latestStatus == CloudRunStatus.CANCELLED
    }

    fun deriveAgentPhaseForProject(project: ForgeProject): Pair<AgentPhase, String> {
        val latestJob = project.renderJobs.firstOrNull { it.projectId == project.id }
        return when {
            latestJob?.status == CloudRunStatus.COMPLETED_FAILURE || project.missionStatus == MissionStatus.FAILED ->
                AgentPhase.ERROR to (
                    latestJob?.diagnosticsMessage
                        ?.lineSequence()
                        ?.firstOrNull { it.isNotBlank() }
                        ?.take(90)
                        ?: "Previous render failed"
                    )
            latestJob?.status == CloudRunStatus.CANCELLED ->
                AgentPhase.ERROR to "Render cancelled"
            latestJob?.status == CloudRunStatus.COMPLETED_SUCCESS || resolvedVideoPathForMission(project) != null ->
                AgentPhase.COMPLETED to "Reel ready"
            else -> AgentPhase.IDLE to "Ready"
        }
    }

    fun deriveMissionStatus(
        project: ForgeProject,
        isActiveMission: Boolean,
        agentPhase: AgentPhase,
        isResearching: Boolean = false
    ): MissionStatus {
        val latestJob = project.renderJobs.firstOrNull { it.projectId == project.id }
        return when {
            isActiveMission && isResearching -> MissionStatus.RESEARCHING
            isActiveMission && agentPhase == AgentPhase.RENDERING_CLOUD -> MissionStatus.RENDERING
            isActiveMission && project.grillSession != null && !project.grillSession.isAligned -> MissionStatus.GRILLING
            latestJob?.status == CloudRunStatus.IN_PROGRESS || latestJob?.status == CloudRunStatus.QUEUED -> MissionStatus.RENDERING
            latestJob?.status == CloudRunStatus.COMPLETED_FAILURE || latestJob?.status == CloudRunStatus.CANCELLED -> MissionStatus.FAILED
            isActiveMission && agentPhase == AgentPhase.ERROR -> MissionStatus.FAILED
            resolvedVideoPathForMission(project) != null || latestJob?.status == CloudRunStatus.COMPLETED_SUCCESS -> MissionStatus.DONE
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
        val inheritedMessages = source.messages
            .filterNot { it.kind == MessageKind.VIDEO_ARTIFACT }
            .map { it.copy(id = UUID.randomUUID().toString().take(10)) }

        return source.copy(
            id = UUID.randomUUID().toString().take(8),
            name = resolvedTitle,
            renderStack = chosenStack,
            missionStatus = nextStatus,
            researchBrief = clonedResearch,
            planArtifact = clonedPlan,
            grillSession = source.grillSession,
            originalTopic = resolveMissionTopic(source),
            grillHistory = resolveEffectiveGrillHistory(source),
            grillAlignmentSummary = source.grillSession?.alignmentSummary?.ifBlank { null }
                ?: source.grillAlignmentSummary,
            pendingPlanComments = source.pendingPlanComments,
            forkedFromTitle = source.name,
            messages = inheritedMessages + forkEvent,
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
        val videoPath = resolvedVideoPathForMission(project)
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
        val frameSourceJob = if (project.missionStatus == MissionStatus.FAILED) {
            null
        } else {
            resolvedSuccessfulJobForMission(project)
                ?: project.renderJobs.firstOrNull {
                    it.projectId == project.id &&
                        it.status != CloudRunStatus.COMPLETED_FAILURE &&
                        it.status != CloudRunStatus.CANCELLED
                }
        }
        frameSourceJob?.localFramePaths.orEmpty().forEach { framePath ->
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
