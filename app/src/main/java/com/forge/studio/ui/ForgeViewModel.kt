package com.forge.studio.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.forge.studio.data.local.MediaExporter
import com.forge.studio.data.local.ProjectStore
import com.forge.studio.data.local.SettingsDataStore
import com.forge.studio.data.local.SkillVaultRepository
import com.forge.studio.data.remote.github.GitHubActionsClient
import com.forge.studio.data.remote.github.GitHubWorkflowRun
import com.forge.studio.data.remote.github.RepoVerificationResult
import com.forge.studio.data.remote.llm.GeminiLlmClient
import com.forge.studio.data.remote.llm.LlmClientFactory
import com.forge.studio.data.remote.llm.OnDeviceGeminiService
import com.forge.studio.data.templates.BuiltInSkills
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.DiffGenerator
import com.forge.studio.domain.engine.FormattedUserError
import com.forge.studio.domain.engine.HumanErrorFormatter
import com.forge.studio.domain.engine.ParsedComposerInput
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.engine.SlashCommandKind
import com.forge.studio.domain.engine.SlashCommandParser
import com.forge.studio.domain.engine.ValidationReport
import com.forge.studio.domain.engine.VideoAgentOrchestrator
import com.forge.studio.domain.engine.WorkspaceValidator
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.AgentSkillPack
import com.forge.studio.domain.model.AiConfig
import com.forge.studio.domain.model.BrandKit
import com.forge.studio.domain.model.CloudEngineSettings
import com.forge.studio.domain.model.CloudRenderJob
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.DirectorGeminiModel
import com.forge.studio.domain.model.DirectorMode
import com.forge.studio.domain.model.DirectorPlanArtifact
import com.forge.studio.domain.model.ExecutionMode
import com.forge.studio.domain.model.FfmpegPipelineSpec
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.ForgeThemeMode
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.GrillQaEntry
import com.forge.studio.domain.model.GrillSession
import com.forge.studio.domain.model.LearnedRule
import com.forge.studio.domain.model.LlmProvider
import com.forge.studio.domain.model.MessageKind
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.MissionStatus
import com.forge.studio.domain.model.PipelineStage
import com.forge.studio.domain.model.PlanComment
import com.forge.studio.domain.model.ProposalStatus
import com.forge.studio.domain.model.QaReport
import com.forge.studio.domain.model.RenderCodec
import com.forge.studio.domain.model.RenderMode
import com.forge.studio.domain.model.RenderReport
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.domain.model.RuleProposal
import com.forge.studio.domain.model.SkillFileEntry
import com.forge.studio.domain.model.StoryboardPlan
import com.forge.studio.domain.model.StoryboardScene
import com.forge.studio.domain.model.VideoAspectRatio
import com.forge.studio.domain.model.WorkspaceFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

enum class ForgeDestination(val label: String) {
    MISSION("Mission"),
    RULES_SKILLS("Rules & Skills"),
    SETTINGS("Settings")
}

enum class ArtifactTab(val label: String) {
    PLAN("Plan"),
    RESEARCH("Research"),
    VIDEO("Video"),
    WORKSPACE("Workspace")
}

data class BtwOverlayState(
    val question: String,
    val answer: String = "",
    val isLoading: Boolean = true,
    val error: FormattedUserError? = null
)

data class ForgeUiState(
    val projects: List<ForgeProject> = emptyList(),
    val activeProjectId: String = "",
    val destination: ForgeDestination = ForgeDestination.MISSION,
    val showArtifactsSheet: Boolean = false,
    val activeArtifactTab: ArtifactTab = ArtifactTab.PLAN,
    val skills: List<AgentSkillPack> = emptyList(),
    val brandKits: List<BrandKit> = emptyList(),
    val activeBrandKitId: String = "forge-obsidian",
    val learnedRules: List<LearnedRule> = emptyList(),
    val engineSettings: CloudEngineSettings = CloudEngineSettings(),
    val aiConfig: AiConfig = AiConfig(),
    val agentPhase: AgentPhase = AgentPhase.IDLE,
    val agentStatusMessage: String = "Ready",
    val isLocalWorkflowRunning: Boolean = false,
    val localWorkflowLabel: String = "",
    val btwOverlay: BtwOverlayState? = null,
    val selectedCodeFilePath: String = "src/MainVideo.tsx",
    val validationReport: ValidationReport? = null,
    val repoVerification: RepoVerificationResult? = null,
    val isVerifyingRepo: Boolean = false,
    val isBootstrappingRepo: Boolean = false,
    val isImportingSkill: Boolean = false,
    val isDispatchingRender: Boolean = false,
    val remoteRuns: List<GitHubWorkflowRun> = emptyList(),
    val activeLogTitle: String? = null,
    val activeLogContent: String? = null,
    val snackbarMessage: String? = null
) {
    val activeProject: ForgeProject
        get() = projects.firstOrNull { it.id == activeProjectId }
            ?: projects.firstOrNull()
            ?: CloudEngineTemplates.createStarterProject("New Mission")

    val activeBrandKit: BrandKit
        get() = brandKits.firstOrNull { it.id == activeBrandKitId }
            ?: brandKits.firstOrNull()
            ?: BuiltInSkills.defaultBrandKits().first()
}

class ForgeViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = SettingsDataStore(application)
    private val projectStore = ProjectStore(application)
    private val skillVaultRepo = SkillVaultRepository(application)
    private val gitHubClient = GitHubActionsClient()
    private val geminiService = OnDeviceGeminiService()
    private val orchestrator = VideoAgentOrchestrator(
        gitHubClient = gitHubClient,
        llmClientFactory = LlmClientFactory(),
        projectStore = projectStore
    )

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val _uiState = MutableStateFlow(ForgeUiState())
    val uiState: StateFlow<ForgeUiState> = _uiState.asStateFlow()

    private var activeLocalWorkflowJob: Job? = null
    private var activeLocalWorkflowToken: Any? = null
    private var activeRenderJob: Job? = null
    private var activeBtwJob: Job? = null
    private var hasSyncedRemoteRunsOnBoot = false

    init {
        val loadedProjects = projectStore.loadAllProjects()
        val loadedSkills = skillVaultRepo.loadSkills()
        val loadedBrands = skillVaultRepo.loadBrandKits()
        val firstProj = loadedProjects.first()
        val (initialPhase, initialStatus) = ProjectLifecycle.deriveAgentPhaseForProject(firstProj)

        _uiState.value = ForgeUiState(
            projects = loadedProjects,
            activeProjectId = firstProj.id,
            skills = loadedSkills,
            brandKits = loadedBrands,
            activeBrandKitId = loadedBrands.first().id,
            agentPhase = initialPhase,
            agentStatusMessage = initialStatus,
            selectedCodeFilePath = firstProj.files.firstOrNull { it.path == "src/MainVideo.tsx" }?.path
                ?: firstProj.files.firstOrNull()?.path.orEmpty()
        )

        viewModelScope.launch {
            combine(
                settingsStore.engineSettingsFlow,
                settingsStore.aiConfigFlow,
                settingsStore.learnedRulesFlow
            ) { engineCfg, rawAiCfg, rules ->
                Triple(engineCfg, resolveAgentAiConfig(rawAiCfg, engineCfg), rules)
            }.collect { (engineCfg, aiCfg, rules) ->
                val hasGeminiKey = engineCfg.geminiApiKey.isNotBlank() || aiCfg.geminiApiKey.isNotBlank()
                if (hasGeminiKey) {
                    clearMissingGeminiKeyErrorsAcrossProjects()
                }
                _uiState.update { state ->
                    val nextBtw = if (
                        hasGeminiKey &&
                        state.btwOverlay?.error?.title.equals("Gemini API key needed", ignoreCase = true)
                    ) {
                        null
                    } else {
                        state.btwOverlay
                    }
                    state.copy(
                        engineSettings = engineCfg,
                        aiConfig = aiCfg,
                        learnedRules = rules,
                        btwOverlay = nextBtw
                    )
                }
                if (engineCfg.isGitHubReady() && !hasSyncedRemoteRunsOnBoot) {
                    hasSyncedRemoteRunsOnBoot = true
                    refreshRemoteRuns()
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Navigation, Drawer & Artifacts Sheet
    // -----------------------------------------------------------------------
    fun openDestination(destination: ForgeDestination) {
        _uiState.update { it.copy(destination = destination) }
    }

    fun openArtifactsSheet(tab: ArtifactTab? = null) {
        val proj = _uiState.value.activeProject
        val resolvedTab = tab ?: when {
            proj.planArtifact != null -> ArtifactTab.PLAN
            ProjectLifecycle.resolvedVideoPathForMission(proj) != null ->
                ArtifactTab.VIDEO
            proj.researchBrief != null -> ArtifactTab.RESEARCH
            else -> ArtifactTab.WORKSPACE
        }
        _uiState.update { it.copy(showArtifactsSheet = true, activeArtifactTab = resolvedTab) }
    }

    fun selectArtifactTab(tab: ArtifactTab) {
        _uiState.update { it.copy(activeArtifactTab = tab) }
    }

    fun closeArtifactsSheet() {
        _uiState.update { it.copy(showArtifactsSheet = false) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun showMessage(msg: String) {
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    fun setThemeMode(mode: ForgeThemeMode) {
        val updated = _uiState.value.engineSettings.copy(themeMode = mode)
        saveEngineSettings(updated, showSavedSnackbar = false)
    }

    // -----------------------------------------------------------------------
    // Mission Inbox Operations (+ New, Select, Rename, Fork, Delete)
    // -----------------------------------------------------------------------
    fun createNewMission(title: String = "") {
        val cleanTitle = title.trim().ifBlank { "New Mission" }
        val active = _uiState.value.activeProject
        val created = CloudEngineTemplates.createStarterProject(
            name = cleanTitle,
            aspectRatio = active.aspectRatio,
            fps = active.fps,
            durationSec = active.durationSec,
            renderMode = active.renderMode
        ).copy(
            renderStack = active.renderStack,
            selectedGeminiModelId = active.selectedGeminiModelId,
            executionMode = active.executionMode,
            voiceId = active.voiceId
        )
        projectStore.saveProject(created)
        _uiState.update { state ->
            state.copy(
                projects = listOf(created) + state.projects,
                activeProjectId = created.id,
                destination = ForgeDestination.MISSION,
                showArtifactsSheet = false,
                agentPhase = AgentPhase.IDLE,
                agentStatusMessage = "Ready",
                selectedCodeFilePath = "src/MainVideo.tsx",
                validationReport = null
            )
        }
    }

    fun selectMission(projectId: String) {
        val target = _uiState.value.projects.firstOrNull { it.id == projectId } ?: return
        val isRenderingThis = _uiState.value.isDispatchingRender && _uiState.value.activeProjectId == projectId
        val (phase, status) = if (isRenderingThis) {
            _uiState.value.agentPhase to _uiState.value.agentStatusMessage
        } else {
            ProjectLifecycle.deriveAgentPhaseForProject(target)
        }
        _uiState.update { state ->
            state.copy(
                activeProjectId = projectId,
                destination = ForgeDestination.MISSION,
                showArtifactsSheet = false,
                agentPhase = phase,
                agentStatusMessage = status,
                selectedCodeFilePath = target.files.firstOrNull { it.path == "src/MainVideo.tsx" }?.path
                    ?: target.files.firstOrNull()?.path.orEmpty(),
                validationReport = null
            )
        }
    }

    fun renameActiveMission(newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isBlank()) return
        val curr = _uiState.value.activeProject
        saveAndUpdateProject(curr.copy(name = cleaned))
    }

    fun forkMission(
        sourceId: String = _uiState.value.activeProjectId,
        targetStack: RenderStack? = null,
        newTitle: String? = null
    ) {
        val source = _uiState.value.projects.firstOrNull { it.id == sourceId }
            ?: _uiState.value.activeProject
        val forked = ProjectLifecycle.forkMission(
            source = source,
            targetStack = targetStack,
            newTitle = newTitle
        )
        projectStore.saveProject(forked)
        val (phase, status) = ProjectLifecycle.deriveAgentPhaseForProject(forked)
        _uiState.update { state ->
            state.copy(
                projects = listOf(forked) + state.projects,
                activeProjectId = forked.id,
                destination = ForgeDestination.MISSION,
                showArtifactsSheet = false,
                agentPhase = phase,
                agentStatusMessage = status,
                snackbarMessage = "Forked \"${source.name}\" to ${forked.renderStack.shortLabel}"
            )
        }
    }

    fun deleteMission(projectId: String) {
        val state = _uiState.value
        val target = state.projects.firstOrNull { it.id == projectId } ?: return
        val deletingActive = state.activeProjectId == projectId
        if (deletingActive) {
            activeLocalWorkflowJob?.cancel()
            activeRenderJob?.cancel()
            orchestrator.resolvePendingApproval(false)
        }
        projectStore.deleteProject(target)
        val outcome = ProjectLifecycle.deleteProjectFromList(
            projects = state.projects,
            activeProjectId = state.activeProjectId,
            deleteId = projectId
        )
        if (outcome.createdFallbackStarter) {
            projectStore.saveProject(outcome.nextActiveProject)
        }
        _uiState.update { curr ->
            val nextActive = outcome.nextActiveProject
            val (nextPhase, nextStatus) = if (deletingActive) {
                ProjectLifecycle.deriveAgentPhaseForProject(nextActive)
            } else {
                curr.agentPhase to curr.agentStatusMessage
            }
            curr.copy(
                projects = outcome.remainingProjects,
                activeProjectId = nextActive.id,
                agentPhase = nextPhase,
                agentStatusMessage = nextStatus,
                isLocalWorkflowRunning = if (deletingActive) false else curr.isLocalWorkflowRunning,
                isDispatchingRender = if (deletingActive) false else curr.isDispatchingRender,
                snackbarMessage = "Deleted \"${target.name}\""
            )
        }
    }

    // -----------------------------------------------------------------------
    // Composer Pill Selectors & Attachments
    // -----------------------------------------------------------------------
    fun setRenderStack(stack: RenderStack) {
        val curr = _uiState.value.activeProject
        val updatedPlan = curr.planArtifact?.copy(selectedStack = stack)
        saveAndUpdateProject(curr.copy(renderStack = stack, planArtifact = updatedPlan))
    }

    fun setSelectedGeminiModel(model: DirectorGeminiModel) {
        val curr = _uiState.value.activeProject
        saveAndUpdateProject(curr.copy(selectedGeminiModelId = model.modelId))
    }

    fun setExecutionMode(mode: ExecutionMode) {
        val curr = _uiState.value.activeProject
        saveAndUpdateProject(curr.copy(executionMode = mode))
    }

    fun setReferenceUrl(url: String) {
        val curr = _uiState.value.activeProject
        val clean = url.trim()
        saveAndUpdateProject(curr.copy(referenceUrl = clean))
        if (clean.isNotBlank()) {
            showMessage("Attached reference URL")
        }
    }

    fun updateProjectSpecs(
        directorMode: DirectorMode? = null,
        aspectRatio: VideoAspectRatio? = null,
        fps: Int? = null,
        durationSec: Int? = null,
        voiceId: String? = null,
        codec: RenderCodec? = null,
        renderMode: RenderMode? = null,
        executionMode: ExecutionMode? = null
    ) {
        val curr = _uiState.value.activeProject
        val nextDirector = directorMode ?: curr.directorMode
        val derivedRenderMode = renderMode ?: when (nextDirector) {
            DirectorMode.AUTONOMOUS -> RenderMode.REMOTION_THEN_FFMPEG
            DirectorMode.FOOTAGE_ASSETS -> RenderMode.FFMPEG_ONLY
        }
        saveAndUpdateProject(
            curr.copy(
                directorMode = nextDirector,
                aspectRatio = aspectRatio ?: curr.aspectRatio,
                fps = fps ?: curr.fps,
                durationSec = durationSec ?: curr.durationSec,
                voiceId = voiceId ?: curr.voiceId,
                codec = codec ?: curr.codec,
                renderMode = derivedRenderMode,
                executionMode = executionMode ?: curr.executionMode
            )
        )
    }

    fun importAttachment(uri: Uri) {
        viewModelScope.launch {
            val curr = _uiState.value.activeProject
            val att = projectStore.importAttachment(curr.id, uri)
            if (att == null) {
                showMessage("Could not import the selected media file.")
                return@launch
            }
            var updated = curr.copy(attachments = curr.attachments + att)
            if (updated.ffmpegPipeline.inputAssetPath.isBlank() && att.kind.name == "VIDEO") {
                val nextPipeline = updated.ffmpegPipeline.copy(inputAssetPath = att.repoRelativePath)
                val pipelineJson = prettyJson.encodeToString(nextPipeline)
                val nextFiles = updated.files.filterNot { it.path == "ffmpeg/pipeline.json" } +
                    WorkspaceFile("ffmpeg/pipeline.json", pipelineJson)
                updated = updated.copy(ffmpegPipeline = nextPipeline, files = nextFiles.sortedBy { it.path })
            }
            saveAndUpdateProject(updated)
            showMessage("Attached ${att.displayName}")
        }
    }

    fun removeAttachment(attachmentId: String) {
        val curr = _uiState.value.activeProject
        saveAndUpdateProject(curr.copy(attachments = curr.attachments.filterNot { it.id == attachmentId }))
    }

    // -----------------------------------------------------------------------
    // Composer Entrypoint & Slash Commands (/grill-me, /research, /plan, /btw, /learn, /fork, /fast, /goal)
    // -----------------------------------------------------------------------
    fun submitComposerInput(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return

        when (val parsed = SlashCommandParser.parse(trimmed)) {
            is ParsedComposerInput.Slash -> handleSlashCommand(parsed.kind, parsed.argument)
            is ParsedComposerInput.PlainPrompt -> handlePlainPrompt(parsed.text)
        }
    }

    private fun handleSlashCommand(kind: SlashCommandKind, argument: String) {
        when (kind) {
            SlashCommandKind.GRILL_ME -> startGrillMe(argument)
            SlashCommandKind.RESEARCH -> runResearch(argument)
            SlashCommandKind.PLAN -> runPlanDraftOrRefine(argument)
            SlashCommandKind.BTW -> askBtwQuestion(argument)
            SlashCommandKind.LEARN -> proposeLearnedRule(argument)
            SlashCommandKind.FORK -> forkMission(newTitle = argument.ifBlank { null })
            SlashCommandKind.FAST -> runFastMode(argument)
            SlashCommandKind.GOAL -> runGoalMode(argument)
        }
    }

    private fun handlePlainPrompt(text: String) {
        val curr = _uiState.value.activeProject
        var updated = ensureMissionInitialized(curr, text)
        updated = appendMessage(
            updated,
            AgentMessage(role = MessageRole.USER, content = text)
        )
        saveAndUpdateProject(updated)

        if (updated.pendingPlanComments.isNotEmpty() && updated.planArtifact != null) {
            refinePlanWithPendingComments(text)
            return
        }

        when (updated.executionMode) {
            ExecutionMode.FAST -> dispatchCloudWorkflow(updated, ExecutionMode.FAST, text)
            ExecutionMode.GOAL -> runGoalPipeline(updated, text)
            ExecutionMode.REVIEW -> runPlanDraftOrRefine(text, skipAppendUserMessage = true)
        }
    }

    fun cancelLocalWorkflow() {
        activeLocalWorkflowToken = null
        activeLocalWorkflowJob?.cancel()
        activeLocalWorkflowJob = null
        _uiState.update { it.copy(isLocalWorkflowRunning = false, localWorkflowLabel = "") }
    }

    private fun launchLocalWorkflow(
        label: String,
        block: suspend () -> Unit
    ) {
        val runToken = Any()
        activeLocalWorkflowToken = runToken
        activeLocalWorkflowJob?.cancel()
        _uiState.update {
            it.copy(isLocalWorkflowRunning = true, localWorkflowLabel = label)
        }
        activeLocalWorkflowJob = viewModelScope.launch {
            try {
                block()
            } finally {
                if (activeLocalWorkflowToken === runToken) {
                    activeLocalWorkflowToken = null
                    _uiState.update { it.copy(isLocalWorkflowRunning = false, localWorkflowLabel = "") }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // /grill-me Interactive Interview Workflow
    // -----------------------------------------------------------------------
    fun startGrillMe(topicInput: String = "") {
        val apiKey = resolveGeminiApiKey()
        if (apiKey.isBlank()) {
            appendMissingGeminiKeyError(_uiState.value.activeProject)
            return
        }
        val curr = _uiState.value.activeProject
        val explicitTopic = topicInput.trim()
        val resolvedTopic = if (explicitTopic.isNotBlank()) {
            explicitTopic
        } else {
            ProjectLifecycle.resolveMissionTopic(curr)
        }
        if (resolvedTopic.isBlank()) {
            showMessage("Enter a topic after /grill-me (e.g. /grill-me how the Mughal empire fell).")
            return
        }

        val isNewTopicInThread = explicitTopic.isNotBlank() &&
            curr.originalTopic.isNotBlank() &&
            !explicitTopic.equals(curr.originalTopic, ignoreCase = true)

        var updated = ensureMissionInitialized(curr, resolvedTopic, preserveExistingTopic = false)
        if (explicitTopic.isNotBlank()) {
            updated = appendMessage(
                updated,
                AgentMessage(role = MessageRole.USER, content = "/grill-me $explicitTopic")
            )
        }
        updated = updated.copy(
            missionStatus = MissionStatus.GRILLING,
            originalTopic = resolvedTopic,
            grillHistory = if (isNewTopicInThread) emptyList() else curr.grillHistory,
            grillAlignmentSummary = if (isNewTopicInThread) "" else curr.grillAlignmentSummary,
            researchBrief = if (isNewTopicInThread) null else curr.researchBrief,
            planArtifact = if (isNewTopicInThread) null else curr.planArtifact,
            pendingPlanComments = if (isNewTopicInThread) emptyList() else curr.pendingPlanComments,
            grillSession = GrillSession(
                topic = resolvedTopic,
                isLoadingNext = true
            )
        )
        saveAndUpdateProject(updated)
        fetchNextGrillStep(updated.id)
    }

    fun answerGrillQuestion(answer: String) {
        val clean = answer.trim()
        if (clean.isBlank()) return
        val curr = _uiState.value.activeProject
        val session = curr.grillSession ?: return
        val q = session.currentQuestion ?: return

        val entry = GrillQaEntry(
            category = q.category,
            question = q.prompt,
            answer = clean,
            skipped = false
        )
        val nextHistory = session.history + entry
        val updatedSession = session.copy(
            history = nextHistory,
            isLoadingNext = true
        )
        val exactTopic = ProjectLifecycle.resolveMissionTopic(curr, session.topic)
        val updated = curr.copy(
            grillSession = updatedSession,
            originalTopic = exactTopic.ifBlank { curr.originalTopic },
            grillHistory = nextHistory,
            missionStatus = MissionStatus.GRILLING
        )
        saveAndUpdateProject(updated)
        fetchNextGrillStep(updated.id)
    }

    fun skipGrillQuestion() {
        val curr = _uiState.value.activeProject
        val session = curr.grillSession ?: return
        val q = session.currentQuestion ?: return

        val entry = GrillQaEntry(
            category = q.category,
            question = q.prompt,
            answer = "Skipped",
            skipped = true
        )
        val nextHistory = session.history + entry
        val updatedSession = session.copy(
            history = nextHistory,
            isLoadingNext = true
        )
        val updated = curr.copy(
            grillSession = updatedSession,
            grillHistory = nextHistory
        )
        saveAndUpdateProject(updated)
        fetchNextGrillStep(updated.id)
    }

    fun dismissGrillSession() {
        val curr = _uiState.value.activeProject
        val nextStatus = if (curr.planArtifact != null) MissionStatus.NEEDS_REVIEW else MissionStatus.IDLE
        saveAndUpdateProject(
            curr.copy(
                grillSession = null,
                originalTopic = ProjectLifecycle.resolveMissionTopic(curr).ifBlank { curr.originalTopic },
                grillHistory = ProjectLifecycle.resolveEffectiveGrillHistory(curr),
                grillAlignmentSummary = curr.grillSession?.alignmentSummary?.ifBlank { null }
                    ?: curr.grillAlignmentSummary,
                missionStatus = nextStatus
            )
        )
    }

    fun draftPlanFromGrill() {
        val curr = _uiState.value.activeProject
        val session = curr.grillSession
        val exactTopic = ProjectLifecycle.resolveMissionTopic(curr, session?.topic.orEmpty())
            .ifBlank { session?.topic.orEmpty().trim() }
        val history = ProjectLifecycle.resolveEffectiveGrillHistory(curr)
        val alignment = session?.alignmentSummary?.ifBlank { null } ?: curr.grillAlignmentSummary
        val combinedBrief = ProjectLifecycle.buildCombinedGrillBrief(
            topic = exactTopic,
            history = history,
            alignmentSummary = alignment
        )
        val cleared = curr.copy(
            originalTopic = exactTopic.ifBlank { curr.originalTopic },
            lastPrompt = exactTopic.ifBlank { curr.lastPrompt },
            grillHistory = history,
            grillAlignmentSummary = alignment,
            grillSession = null,
            missionStatus = if (curr.planArtifact != null) MissionStatus.NEEDS_REVIEW else MissionStatus.IDLE
        )
        saveAndUpdateProject(cleared)

        if (exactTopic.isBlank() && combinedBrief.isBlank()) {
            val err = HumanErrorFormatter.formatRawMessage("Enter a topic for /grill-me before drafting a plan.")
            saveAndUpdateProject(appendErrorCard(cleared.copy(missionStatus = MissionStatus.FAILED), err))
            return
        }

        runPlanDraftOrRefine(
            instructions = combinedBrief.ifBlank { exactTopic },
            skipAppendUserMessage = true,
            preserveOriginalTopic = exactTopic
        )
    }

    fun renderNowFromGrill() {
        val curr = _uiState.value.activeProject
        val session = curr.grillSession
        val exactTopic = ProjectLifecycle.resolveMissionTopic(curr, session?.topic.orEmpty())
            .ifBlank { session?.topic.orEmpty().trim() }
        val history = ProjectLifecycle.resolveEffectiveGrillHistory(curr)
        val alignment = session?.alignmentSummary?.ifBlank { null } ?: curr.grillAlignmentSummary
        val combinedBrief = ProjectLifecycle.buildCombinedGrillBrief(
            topic = exactTopic,
            history = history,
            alignmentSummary = alignment
        )
        if (exactTopic.isBlank() && combinedBrief.isBlank()) {
            showMessage("Enter a topic for /grill-me before rendering.")
            return
        }
        if (_uiState.value.isDispatchingRender || activeRenderJob?.isActive == true) {
            showMessage("A cloud render is already running. Use /btw for side questions.")
            return
        }
        val cleared = curr.copy(
            originalTopic = exactTopic.ifBlank { curr.originalTopic },
            lastPrompt = exactTopic.ifBlank { curr.lastPrompt },
            grillHistory = history,
            grillAlignmentSummary = alignment,
            grillSession = null,
            missionStatus = if (curr.planArtifact != null) MissionStatus.NEEDS_REVIEW else MissionStatus.IDLE
        )
        saveAndUpdateProject(cleared)
        dispatchCloudWorkflow(cleared, ExecutionMode.FAST, exactTopic)
    }

    private fun fetchNextGrillStep(projectId: String) {
        val apiKey = resolveGeminiApiKey()
        if (apiKey.isBlank()) {
            appendMissingGeminiKeyError(_uiState.value.activeProject)
            return
        }
        launchLocalWorkflow("Preparing next question...") {
            val proj = _uiState.value.projects.firstOrNull { it.id == projectId } ?: return@launchLocalWorkflow
            val session = proj.grillSession ?: return@launchLocalWorkflow
            val res = geminiService.runNextGrillQuestion(
                apiKey = apiKey,
                preferredModel = proj.selectedGeminiModelId,
                topic = session.topic,
                history = session.history,
                researchBrief = proj.researchBrief,
                selectedStack = proj.renderStack,
                referenceUrl = proj.referenceUrl,
                learnedRules = _uiState.value.learnedRules
            )
            res.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val liveProj = _uiState.value.projects.firstOrNull { it.id == projectId } ?: return@launchLocalWorkflow
            val liveSession = liveProj.grillSession ?: return@launchLocalWorkflow

            if (res.isSuccess) {
                val step = res.getOrThrow()
                val nextSession = liveSession.copy(
                    currentQuestion = step.nextQuestion,
                    isAligned = step.isAligned,
                    alignmentSummary = step.alignmentSummary,
                    isLoadingNext = false
                )
                var nextProj = liveProj.copy(
                    grillSession = nextSession,
                    originalTopic = ProjectLifecycle.resolveMissionTopic(liveProj, liveSession.topic)
                        .ifBlank { liveProj.originalTopic },
                    grillHistory = nextSession.history,
                    grillAlignmentSummary = step.alignmentSummary.ifBlank { liveProj.grillAlignmentSummary }
                )
                if (step.isAligned) {
                    val answeredCount = nextSession.history.count { !it.skipped }
                    nextProj = appendMessage(
                        nextProj,
                        AgentMessage(
                            role = MessageRole.SYSTEM_EVENT,
                            kind = MessageKind.STEP_LOG,
                            content = "Creative direction aligned",
                            stepSummary = "Grilled · $answeredCount answers",
                            stepDetails = nextSession.history.map {
                                "${it.category}: ${if (it.skipped) "Skipped" else it.answer}"
                            }
                        )
                    )
                }
                saveAndUpdateProject(nextProj)
            } else {
                val err = HumanErrorFormatter.format(res.exceptionOrNull())
                val resetProj = liveProj.copy(
                    grillSession = liveSession.copy(isLoadingNext = false),
                    missionStatus = MissionStatus.IDLE
                )
                saveAndUpdateProject(appendErrorCard(resetProj, err))
            }
        }
    }

    // -----------------------------------------------------------------------
    // /research Mode (Google Search Grounding + Graceful Fallback)
    // -----------------------------------------------------------------------
    fun runResearch(topicInput: String = "", skipAppendUserMessage: Boolean = false) {
        val apiKey = resolveGeminiApiKey()
        if (apiKey.isBlank()) {
            appendMissingGeminiKeyError(_uiState.value.activeProject)
            return
        }
        val curr = _uiState.value.activeProject
        val topic = topicInput.trim()
            .ifBlank { curr.lastPrompt.trim() }
            .ifBlank { curr.name.takeIf { it != "New Mission" && it != "Forge Launch Reel" }.orEmpty() }
        if (topic.isBlank()) {
            showMessage("Enter a topic after /research (e.g. /research Nikola Tesla's lost tower).")
            return
        }

        var updated = ensureMissionInitialized(curr, topic, preserveExistingTopic = topicInput.isBlank())
        if (!skipAppendUserMessage) {
            updated = appendMessage(
                updated,
                AgentMessage(role = MessageRole.USER, content = "/research $topic")
            )
        }
        updated = updated.copy(missionStatus = MissionStatus.RESEARCHING)
        saveAndUpdateProject(updated)

        launchLocalWorkflow("Researching with Search grounding...") {
            val proj = _uiState.value.projects.firstOrNull { it.id == updated.id } ?: return@launchLocalWorkflow
            val res = geminiService.runResearch(
                apiKey = apiKey,
                preferredModel = proj.selectedGeminiModelId,
                topic = topic,
                referenceUrl = proj.referenceUrl,
                learnedRules = _uiState.value.learnedRules
            )
            res.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val live = _uiState.value.projects.firstOrNull { it.id == updated.id } ?: return@launchLocalWorkflow
            if (res.isSuccess) {
                val brief = res.getOrThrow()
                val stepDetails = buildList {
                    add(if (brief.groundedWithSearch) "Grounded with Google Search" else "Standard Gemini knowledge pass")
                    if (brief.searchQueries.isNotEmpty()) add("Queries: ${brief.searchQueries.joinToString(", ")}")
                    brief.facts.forEach { add("${it.title}: ${it.detail}") }
                }
                var next = live.copy(
                    researchBrief = brief,
                    missionStatus = if (live.planArtifact != null) MissionStatus.NEEDS_REVIEW else MissionStatus.IDLE
                )
                next = appendMessage(
                    next,
                    AgentMessage(
                        role = MessageRole.SYSTEM_EVENT,
                        kind = MessageKind.STEP_LOG,
                        content = brief.summary,
                        stepSummary = "Researched · ${brief.facts.size} facts",
                        stepDetails = stepDetails
                    )
                )
                next = appendMessage(
                    next,
                    AgentMessage(
                        role = MessageRole.ASSISTANT,
                        kind = MessageKind.RESEARCH_ARTIFACT,
                        content = brief.summary
                    )
                )
                saveAndUpdateProject(next)
            } else {
                val err = HumanErrorFormatter.format(res.exceptionOrNull())
                saveAndUpdateProject(
                    appendErrorCard(live.copy(missionStatus = MissionStatus.FAILED), err)
                )
            }
        }
    }

    // -----------------------------------------------------------------------
    // /plan & Inline Artifact Comments
    // -----------------------------------------------------------------------
    fun runPlanDraftOrRefine(
        instructions: String = "",
        skipAppendUserMessage: Boolean = false,
        preserveOriginalTopic: String? = null
    ) {
        val apiKey = resolveGeminiApiKey()
        if (apiKey.isBlank()) {
            appendMissingGeminiKeyError(_uiState.value.activeProject)
            return
        }
        val curr = _uiState.value.activeProject
        val cleanInst = instructions.trim()
        val isMetaInstruction = ProjectLifecycle.isRefinementInstruction(cleanInst)
        val exactTopic = preserveOriginalTopic?.trim()?.takeIf { it.isNotBlank() }
            ?: ProjectLifecycle.resolveMissionTopic(
                curr,
                if (isMetaInstruction || cleanInst.startsWith("Topic:", ignoreCase = true)) "" else cleanInst
            )
        val effectiveInstructions = cleanInst.ifBlank { exactTopic }
        if (effectiveInstructions.isBlank() && curr.planArtifact == null) {
            showMessage("Describe your video concept or run /research first.")
            return
        }

        var updated = if (exactTopic.isNotBlank()) {
            ensureMissionInitialized(curr, exactTopic, preserveExistingTopic = true)
        } else {
            curr
        }
        if (!skipAppendUserMessage && cleanInst.isNotBlank()) {
            updated = appendMessage(
                updated,
                AgentMessage(role = MessageRole.USER, content = "/plan $cleanInst")
            )
        }
        saveAndUpdateProject(updated)

        launchLocalWorkflow("Drafting shot-by-shot Plan Artifact...") {
            val proj = _uiState.value.projects.firstOrNull { it.id == updated.id } ?: return@launchLocalWorkflow
            val res = geminiService.runPlanDraftOrRefine(
                apiKey = apiKey,
                preferredModel = proj.selectedGeminiModelId,
                project = proj,
                instructions = effectiveInstructions,
                learnedRules = _uiState.value.learnedRules,
                existingPlan = proj.planArtifact,
                pendingComments = proj.pendingPlanComments
            )
            res.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val live = _uiState.value.projects.firstOrNull { it.id == updated.id } ?: return@launchLocalWorkflow
            if (res.isSuccess) {
                val plan = res.getOrThrow()
                val syncedStoryboard = syncPlanToStoryboard(plan, live)
                var next = live.copy(
                    name = if (ProjectLifecycle.shouldAutoRenameStarter(live)) plan.title else live.name,
                    planArtifact = plan,
                    storyboard = syncedStoryboard,
                    pendingPlanComments = emptyList(),
                    missionStatus = MissionStatus.NEEDS_REVIEW
                )
                next = appendMessage(
                    next,
                    AgentMessage(
                        role = MessageRole.SYSTEM_EVENT,
                        kind = MessageKind.STEP_LOG,
                        content = "Plan Artifact rev ${plan.revision}",
                        stepSummary = "Planned · ${plan.beats.size} beats",
                        stepDetails = listOf(
                            "Stack: ${plan.selectedStack.label}",
                            "Characters: ${plan.characters.size}",
                            plan.logline
                        ).filter { it.isNotBlank() }
                    )
                )
                next = appendMessage(
                    next,
                    AgentMessage(
                        role = MessageRole.ASSISTANT,
                        kind = MessageKind.PLAN_ARTIFACT,
                        content = plan.logline.ifBlank { plan.title }
                    )
                )
                saveAndUpdateProject(next)
            } else {
                val err = HumanErrorFormatter.format(res.exceptionOrNull())
                saveAndUpdateProject(appendErrorCard(live.copy(missionStatus = MissionStatus.FAILED), err))
            }
        }
    }

    fun addPlanComment(beatIndex: Int?, targetLabel: String, commentText: String) {
        val clean = commentText.trim()
        if (clean.isBlank()) return
        val curr = _uiState.value.activeProject
        val newComment = PlanComment(
            beatIndex = beatIndex,
            targetLabel = targetLabel,
            commentText = clean
        )
        saveAndUpdateProject(curr.copy(pendingPlanComments = curr.pendingPlanComments + newComment))
    }

    fun removePlanComment(commentId: String) {
        val curr = _uiState.value.activeProject
        saveAndUpdateProject(
            curr.copy(pendingPlanComments = curr.pendingPlanComments.filterNot { it.id == commentId })
        )
    }

    fun clearPendingPlanComments() {
        val curr = _uiState.value.activeProject
        saveAndUpdateProject(curr.copy(pendingPlanComments = emptyList()))
    }

    fun refinePlanWithPendingComments(extraInstruction: String = "") {
        val curr = _uiState.value.activeProject
        if (curr.pendingPlanComments.isEmpty() && extraInstruction.isBlank()) return
        val note = if (extraInstruction.isNotBlank()) extraInstruction else "Apply the pending inline beat comments."
        runPlanDraftOrRefine(instructions = note, skipAppendUserMessage = true)
    }

    fun proceedWithPlanArtifact() {
        val curr = _uiState.value.activeProject
        val locked = curr.planArtifact?.copy(isLocked = true)
        val exactTopic = ProjectLifecycle.resolveMissionTopic(curr)
            .ifBlank { locked?.title.orEmpty() }
            .ifBlank { curr.name }
        val preservedHistory = ProjectLifecycle.resolveEffectiveGrillHistory(curr)
        val preservedAlignment = curr.grillSession?.alignmentSummary?.ifBlank { null }
            ?: curr.grillAlignmentSummary
        val updated = curr.copy(
            planArtifact = locked,
            pendingPlanComments = emptyList(),
            originalTopic = exactTopic.ifBlank { curr.originalTopic },
            grillHistory = preservedHistory,
            grillAlignmentSummary = preservedAlignment,
            grillSession = null
        )
        saveAndUpdateProject(updated)
        closeArtifactsSheet()

        dispatchCloudWorkflow(
            project = updated,
            mode = updated.executionMode,
            topicInput = exactTopic
        )
    }

    // -----------------------------------------------------------------------
    // /btw Lightweight Side Questions (Isolated from thread & active render)
    // -----------------------------------------------------------------------
    fun askBtwQuestion(questionInput: String) {
        val question = questionInput.trim()
        if (question.isBlank()) {
            showMessage("Type a question after /btw (e.g. /btw how long should this hook be?).")
            return
        }
        val apiKey = resolveGeminiApiKey()
        if (apiKey.isBlank()) {
            _uiState.update {
                it.copy(
                    btwOverlay = BtwOverlayState(
                        question = question,
                        isLoading = false,
                        error = HumanErrorFormatter.formatRawMessage("Gemini API key is missing.")
                    )
                )
            }
            return
        }

        val snapshotProject = _uiState.value.activeProject
        activeBtwJob?.cancel()
        _uiState.update {
            it.copy(btwOverlay = BtwOverlayState(question = question, isLoading = true))
        }

        activeBtwJob = viewModelScope.launch {
            val res = geminiService.runBtwQuestion(
                apiKey = apiKey,
                preferredModel = snapshotProject.selectedGeminiModelId,
                question = question,
                project = snapshotProject
            )
            _uiState.update { state ->
                if (res.isSuccess) {
                    state.copy(
                        btwOverlay = BtwOverlayState(
                            question = question,
                            answer = res.getOrThrow(),
                            isLoading = false
                        )
                    )
                } else {
                    state.copy(
                        btwOverlay = BtwOverlayState(
                            question = question,
                            isLoading = false,
                            error = HumanErrorFormatter.format(res.exceptionOrNull())
                        )
                    )
                }
            }
        }
    }

    fun dismissBtwOverlay() {
        activeBtwJob?.cancel()
        _uiState.update { it.copy(btwOverlay = null) }
    }

    // -----------------------------------------------------------------------
    // /learn Persistent Rules
    // -----------------------------------------------------------------------
    fun proposeLearnedRule(feedbackInput: String) {
        val curr = _uiState.value.activeProject
        val feedback = feedbackInput.trim()
            .ifBlank {
                curr.pendingPlanComments.joinToString("; ") { "${it.targetLabel}: ${it.commentText}" }
            }
            .ifBlank {
                curr.messages.lastOrNull { it.role == MessageRole.USER }?.content.orEmpty()
            }
        if (feedback.isBlank()) {
            showMessage("Share feedback after /learn (e.g. /learn keep captions under 4 words).")
            return
        }

        val apiKey = resolveGeminiApiKey()
        var updated = appendMessage(
            curr,
            AgentMessage(role = MessageRole.USER, content = "/learn $feedback")
        )
        saveAndUpdateProject(updated)

        if (apiKey.isBlank()) {
            val fallbackProposal = RuleProposal(
                title = feedback.split(" ").take(5).joinToString(" "),
                ruleText = feedback,
                category = "Director",
                sourceFeedback = feedback
            )
            updated = updated.copy(ruleProposals = updated.ruleProposals + fallbackProposal)
            updated = appendMessage(
                updated,
                AgentMessage(
                    role = MessageRole.ASSISTANT,
                    kind = MessageKind.RULE_PROPOSAL,
                    content = fallbackProposal.ruleText,
                    ruleProposalId = fallbackProposal.id
                )
            )
            saveAndUpdateProject(updated)
            return
        }

        launchLocalWorkflow("Distilling persistent /learn rule...") {
            val res = geminiService.runLearnRuleExtraction(
                apiKey = apiKey,
                preferredModel = updated.selectedGeminiModelId,
                feedback = feedback,
                project = updated
            )
            res.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val live = _uiState.value.projects.firstOrNull { it.id == updated.id } ?: return@launchLocalWorkflow
            if (res.isSuccess) {
                val proposal = res.getOrThrow()
                var next = live.copy(ruleProposals = live.ruleProposals + proposal)
                next = appendMessage(
                    next,
                    AgentMessage(
                        role = MessageRole.ASSISTANT,
                        kind = MessageKind.RULE_PROPOSAL,
                        content = proposal.ruleText,
                        ruleProposalId = proposal.id
                    )
                )
                saveAndUpdateProject(next)
            } else {
                val err = HumanErrorFormatter.format(res.exceptionOrNull())
                saveAndUpdateProject(appendErrorCard(live, err))
            }
        }
    }

    fun acceptRuleProposal(proposalId: String, editedRuleText: String? = null) {
        val curr = _uiState.value.activeProject
        val proposal = curr.ruleProposals.firstOrNull { it.id == proposalId } ?: return
        val ruleBody = editedRuleText?.trim()?.takeIf { it.isNotBlank() } ?: proposal.ruleText

        val newRule = LearnedRule(
            title = proposal.title,
            ruleText = ruleBody,
            category = proposal.category,
            enabled = true
        )
        val nextRules = listOf(newRule) + _uiState.value.learnedRules
        persistLearnedRules(nextRules)

        val updatedProposals = curr.ruleProposals.map {
            if (it.id == proposalId) it.copy(ruleText = ruleBody, status = ProposalStatus.SAVED) else it
        }
        saveAndUpdateProject(curr.copy(ruleProposals = updatedProposals))
        showMessage("Saved persistent rule \"${newRule.title}\"")
    }

    fun dismissRuleProposal(proposalId: String) {
        val curr = _uiState.value.activeProject
        val updatedProposals = curr.ruleProposals.map {
            if (it.id == proposalId) it.copy(status = ProposalStatus.DISMISSED) else it
        }
        saveAndUpdateProject(curr.copy(ruleProposals = updatedProposals))
    }

    fun addManualRule(title: String, category: String, ruleText: String) {
        val cleanText = ruleText.trim()
        if (cleanText.isBlank()) return
        val cleanTitle = title.trim().ifBlank {
            cleanText.split(" ").take(4).joinToString(" ")
        }
        val rule = LearnedRule(
            title = cleanTitle,
            ruleText = cleanText,
            category = category.ifBlank { "Director" },
            enabled = true
        )
        persistLearnedRules(listOf(rule) + _uiState.value.learnedRules)
        showMessage("Rule added")
    }

    fun toggleRuleEnabled(ruleId: String, enabled: Boolean) {
        val next = _uiState.value.learnedRules.map {
            if (it.id == ruleId) it.copy(enabled = enabled) else it
        }
        persistLearnedRules(next)
    }

    fun deleteLearnedRule(ruleId: String) {
        val next = _uiState.value.learnedRules.filterNot { it.id == ruleId }
        persistLearnedRules(next)
    }

    private fun persistLearnedRules(rules: List<LearnedRule>) {
        _uiState.update { it.copy(learnedRules = rules) }
        viewModelScope.launch {
            settingsStore.saveLearnedRules(rules)
        }
    }

    // -----------------------------------------------------------------------
    // /fast, /goal & Cloud Workflow Dispatch (HackerNext/forge-render-engine)
    // -----------------------------------------------------------------------
    private fun runFastMode(promptArg: String) {
        val curr = _uiState.value.activeProject
        val topic = ProjectLifecycle.resolveMissionTopic(curr, promptArg)
        if (topic.isBlank()) {
            showMessage("Add a prompt after /fast (e.g. /fast dark noir detective story).")
            return
        }
        var updated = ensureMissionInitialized(curr, topic, preserveExistingTopic = promptArg.isBlank())
            .copy(executionMode = ExecutionMode.FAST)
        if (promptArg.isNotBlank()) {
            updated = appendMessage(updated, AgentMessage(role = MessageRole.USER, content = "/fast $topic"))
        }
        saveAndUpdateProject(updated)
        dispatchCloudWorkflow(updated, ExecutionMode.FAST, topic)
    }

    private fun runGoalMode(promptArg: String) {
        val curr = _uiState.value.activeProject
        val topic = ProjectLifecycle.resolveMissionTopic(curr, promptArg)
        if (topic.isBlank()) {
            showMessage("Add a goal prompt after /goal.")
            return
        }
        var updated = ensureMissionInitialized(curr, topic, preserveExistingTopic = promptArg.isBlank())
            .copy(executionMode = ExecutionMode.GOAL)
        if (promptArg.isNotBlank()) {
            updated = appendMessage(updated, AgentMessage(role = MessageRole.USER, content = "/goal $topic"))
        }
        saveAndUpdateProject(updated)
        runGoalPipeline(updated, topic)
    }

    private fun runGoalPipeline(initialProject: ForgeProject, topic: String) {
        val apiKey = resolveGeminiApiKey()
        if (apiKey.isBlank()) {
            // If Gemini key isn't set on-device, dispatch directly to cloud so cloud engine handles everything.
            dispatchCloudWorkflow(initialProject, ExecutionMode.GOAL, topic)
            return
        }

        launchLocalWorkflow("Goal mode: Researching & planning...") {
            var working = initialProject.copy(missionStatus = MissionStatus.RESEARCHING)
            saveAndUpdateProject(working)
            // Step 1: /research
            val researchRes = geminiService.runResearch(
                apiKey = apiKey,
                preferredModel = working.selectedGeminiModelId,
                topic = topic,
                referenceUrl = working.referenceUrl,
                learnedRules = _uiState.value.learnedRules
            )
            researchRes.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            if (researchRes.isSuccess) {
                val brief = researchRes.getOrThrow()
                working = working.copy(researchBrief = brief)
                working = appendMessage(
                    working,
                    AgentMessage(
                        role = MessageRole.SYSTEM_EVENT,
                        kind = MessageKind.STEP_LOG,
                        content = brief.summary,
                        stepSummary = "Researched · ${brief.facts.size} facts",
                        stepDetails = brief.facts.map { "${it.title}: ${it.detail}" }
                    )
                )
                working = appendMessage(
                    working,
                    AgentMessage(
                        role = MessageRole.ASSISTANT,
                        kind = MessageKind.RESEARCH_ARTIFACT,
                        content = brief.summary
                    )
                )
                saveAndUpdateProject(working)
            }

            // Step 2: /plan
            _uiState.update { it.copy(localWorkflowLabel = "Goal mode: Locking shot-by-shot plan...") }
            val planRes = geminiService.runPlanDraftOrRefine(
                apiKey = apiKey,
                preferredModel = working.selectedGeminiModelId,
                project = working,
                instructions = topic,
                learnedRules = _uiState.value.learnedRules,
                existingPlan = working.planArtifact,
                pendingComments = working.pendingPlanComments
            )
            planRes.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            if (planRes.isSuccess) {
                val plan = planRes.getOrThrow().copy(isLocked = true)
                working = working.copy(
                    planArtifact = plan,
                    storyboard = syncPlanToStoryboard(plan, working),
                    pendingPlanComments = emptyList()
                )
                working = appendMessage(
                    working,
                    AgentMessage(
                        role = MessageRole.SYSTEM_EVENT,
                        kind = MessageKind.STEP_LOG,
                        content = "Locked Plan Artifact rev ${plan.revision}",
                        stepSummary = "Planned · ${plan.beats.size} beats",
                        stepDetails = listOf("Stack: ${plan.selectedStack.label}", plan.logline).filter { it.isNotBlank() }
                    )
                )
                working = appendMessage(
                    working,
                    AgentMessage(
                        role = MessageRole.ASSISTANT,
                        kind = MessageKind.PLAN_ARTIFACT,
                        content = plan.logline.ifBlank { plan.title }
                    )
                )
                saveAndUpdateProject(working)
            } else {
                val err = HumanErrorFormatter.format(planRes.exceptionOrNull())
                saveAndUpdateProject(appendErrorCard(working.copy(missionStatus = MissionStatus.FAILED), err))
                return@launchLocalWorkflow
            }

            // Step 3: Auto-dispatch to Cloud Workflow
            activeLocalWorkflowToken = null
            _uiState.update { it.copy(isLocalWorkflowRunning = false, localWorkflowLabel = "") }
            dispatchCloudWorkflow(working, ExecutionMode.GOAL, topic)
        }
    }

    fun triggerCloudRender(topicInput: String = "", preserveWorkspace: Boolean = false) {
        val curr = _uiState.value.activeProject
        val topic = topicInput.trim()
            .ifBlank { curr.lastPrompt.trim() }
            .ifBlank { curr.planArtifact?.title.orEmpty() }
            .ifBlank { curr.name }
        dispatchCloudWorkflow(curr, curr.executionMode, topic)
    }

    fun launchFullCloudPipeline(topicInput: String = "", preserveWorkspace: Boolean = false) {
        triggerCloudRender(topicInput = topicInput, preserveWorkspace = preserveWorkspace)
    }

    private fun dispatchCloudWorkflow(
        project: ForgeProject,
        mode: ExecutionMode,
        topicInput: String
    ) {
        val state = _uiState.value
        if (state.isDispatchingRender || activeRenderJob?.isActive == true) {
            showMessage("A cloud render is already running. Use /btw for side questions.")
            return
        }

        val gh = state.engineSettings.toGitHubConfig()
        if (!gh.isConfigured()) {
            val err = HumanErrorFormatter.formatRawMessage("GitHub configuration incomplete. Token required.")
            saveAndUpdateProject(appendErrorCard(project.copy(missionStatus = MissionStatus.FAILED), err))
            return
        }

        val activeRules = state.learnedRules.filter { it.enabled }
        val plan = project.planArtifact
        val exactTopic = ProjectLifecycle.resolveMissionTopic(project, topicInput)
            .ifBlank { topicInput.trim() }
            .ifBlank { plan?.title.orEmpty().trim() }
            .ifBlank { project.name.takeIf { !ProjectLifecycle.isGenericTopicPlaceholder(it) }.orEmpty() }
        if (exactTopic.isBlank()) {
            showMessage("Describe your video topic before dispatching a cloud render.")
            return
        }
        val preDispatchProject = project.copy(
            originalTopic = exactTopic.ifBlank { project.originalTopic },
            lastPrompt = exactTopic.ifBlank { project.lastPrompt },
            grillHistory = ProjectLifecycle.resolveEffectiveGrillHistory(project),
            grillAlignmentSummary = project.grillSession?.alignmentSummary?.ifBlank { null }
                ?: project.grillAlignmentSummary,
            executionMode = mode,
            missionStatus = MissionStatus.RENDERING,
            activeVideoPath = null
        )
        val compactPlanSummary = ProjectLifecycle.buildCloudPlanSummary(preDispatchProject, activeRules, exactTopic)
        val enrichedPrompt = ProjectLifecycle.buildCloudDispatchPrompt(preDispatchProject, exactTopic, compactPlanSummary)

        val jobId = "fg_${System.currentTimeMillis().toString().takeLast(7)}_${UUID.randomUUID().toString().take(4)}"
        val dispatchExtras = linkedMapOf(
            "stack_mode" to preDispatchProject.renderStack.cliValue,
            "execution_mode" to mode.cliValue,
            "reference_url" to preDispatchProject.referenceUrl.trim(),
            "model_id" to GeminiLlmClient.normalizeModelId(preDispatchProject.selectedGeminiModelId),
            "aspect_ratio" to preDispatchProject.aspectRatio.label,
            "plan_summary" to compactPlanSummary
        )
        val allKnownRunIds = state.projects
            .flatMap { p -> p.renderJobs.mapNotNull { it.runId } }
            .toSet()

        saveAndUpdateProject(preDispatchProject)

        activeRenderJob = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        isDispatchingRender = true,
                        agentPhase = AgentPhase.RENDERING_CLOUD,
                        agentStatusMessage = "Dispatching ${preDispatchProject.renderStack.shortLabel} to ${gh.repoSlug()}..."
                    )
                }

                val (textFiles, base64Files) = CloudEngineTemplates.buildMissionDispatchBundle(
                    workspaceDir = gh.workspaceDir,
                    enabledSkills = state.skills,
                    brandKit = state.activeBrandKit,
                    learnedRules = state.learnedRules,
                    jobId = jobId,
                    project = preDispatchProject,
                    topic = enrichedPrompt,
                    planArtifact = plan,
                    researchBrief = preDispatchProject.researchBrief,
                    executionMode = mode
                )

                val result = orchestrator.dispatchDirectorCloudBundle(
                    project = preDispatchProject,
                    gitHubConfig = gh,
                    textFiles = textFiles,
                    base64Files = base64Files,
                    jobId = jobId,
                    topic = enrichedPrompt,
                    dispatchExtras = dispatchExtras,
                    allKnownRunIds = allKnownRunIds,
                    onProjectUpdated = { updated -> saveAndUpdateProject(updated) },
                    onStatus = { status ->
                        _uiState.update {
                            it.copy(
                                agentPhase = AgentPhase.RENDERING_CLOUD,
                                agentStatusMessage = status
                            )
                        }
                    }
                )

                result.exceptionOrNull()?.let { err ->
                    if (err is CancellationException) throw err
                }

                val latestProj = _uiState.value.projects.firstOrNull { it.id == preDispatchProject.id }
                    ?: preDispatchProject

                if (result.isSuccess) {
                    val finishedProj = result.getOrThrow()
                    val latestJob = finishedProj.renderJobs.firstOrNull { it.jobId == jobId }
                        ?: finishedProj.renderJobs.firstOrNull { it.status == CloudRunStatus.COMPLETED_SUCCESS }
                    val stepDetails = latestJob?.steps?.map { st ->
                        val mark = if (st.conclusion == "success") "done" else st.status
                        "${st.number}. ${st.name} ($mark)"
                    }.orEmpty()

                    var finalized = finishedProj.copy(missionStatus = MissionStatus.DONE)
                    finalized = appendMessage(
                        finalized,
                        AgentMessage(
                            role = MessageRole.SYSTEM_EVENT,
                            kind = MessageKind.STEP_LOG,
                            content = "Cloud render completed",
                            stepSummary = "Rendering · ${finalized.renderStack.shortLabel}",
                            stepDetails = stepDetails,
                            runId = latestJob?.runId
                        )
                    )
                    if (latestJob != null && !latestJob.localVideoPath.isNullOrBlank()) {
                        finalized = appendMessage(
                            finalized,
                            AgentMessage(
                                role = MessageRole.ASSISTANT,
                                kind = MessageKind.VIDEO_ARTIFACT,
                                content = latestJob.qaReport?.verdict?.ifBlank { null }
                                    ?: "Render ready for review and export.",
                                runId = latestJob.runId
                            )
                        )
                    }
                    saveAndUpdateProject(finalized)
                    _uiState.update {
                        it.copy(
                            agentPhase = AgentPhase.COMPLETED,
                            agentStatusMessage = "Video ready",
                            snackbarMessage = "Render complete!"
                        )
                    }
                } else {
                    val formatted = HumanErrorFormatter.format(result.exceptionOrNull())
                    val failedProj = appendErrorCard(
                        latestProj.copy(
                            missionStatus = MissionStatus.FAILED,
                            activeVideoPath = null
                        ),
                        formatted
                    )
                    saveAndUpdateProject(failedProj)
                    _uiState.update {
                        it.copy(
                            agentPhase = AgentPhase.ERROR,
                            agentStatusMessage = formatted.title
                        )
                    }
                }
                refreshRemoteRuns()
            } finally {
                _uiState.update { it.copy(isDispatchingRender = false) }
            }
        }
    }

    fun cancelActiveRender() {
        activeRenderJob?.cancel()
        activeRenderJob = null
        orchestrator.resolvePendingApproval(false)
        val curr = _uiState.value.activeProject
        saveAndUpdateProject(curr.copy(missionStatus = MissionStatus.IDLE))
        _uiState.update {
            it.copy(
                agentPhase = AgentPhase.IDLE,
                agentStatusMessage = "Cancelled",
                isDispatchingRender = false
            )
        }
    }

    // -----------------------------------------------------------------------
    // Skill & Brand Vault Operations (Rules & Skills Screen)
    // -----------------------------------------------------------------------
    fun toggleSkillEnabled(skillId: String, enabled: Boolean) {
        val next = _uiState.value.skills.map {
            if (it.id == skillId) it.copy(enabled = enabled, updatedAtMs = System.currentTimeMillis()) else it
        }
        skillVaultRepo.saveSkills(next)
        _uiState.update { it.copy(skills = next) }
    }

    fun updateSkillFile(skillId: String, relativePath: String, content: String) {
        val next = _uiState.value.skills.map { skill ->
            if (skill.id != skillId) skill
            else {
                val updatedFiles = skill.files.filterNot { it.relativePath == relativePath } +
                    SkillFileEntry(relativePath, content, isBinaryBase64 = false)
                val md = updatedFiles.firstOrNull { it.relativePath.equals("SKILL.md", ignoreCase = true) }?.content
                val (fmName, fmDesc) = if (md != null) BuiltInSkills.parseYamlFrontmatter(md) else (null to null)
                skill.copy(
                    name = fmName ?: skill.name,
                    description = fmDesc ?: skill.description,
                    files = updatedFiles.sortedBy { it.relativePath },
                    updatedAtMs = System.currentTimeMillis()
                )
            }
        }
        skillVaultRepo.saveSkills(next)
        _uiState.update { it.copy(skills = next) }
    }

    fun addSkillSubFile(skillId: String, relativePath: String) {
        val clean = relativePath.trim().trimStart('/')
        if (clean.isBlank()) return
        val skill = _uiState.value.skills.firstOrNull { it.id == skillId } ?: return
        if (skill.files.any { it.relativePath == clean }) return
        val starter = when {
            clean.endsWith(".py") -> "#!/usr/bin/env python3\nprint('Forge skill script')\n"
            clean.endsWith(".sh") -> "#!/usr/bin/env bash\nset -euo pipefail\n"
            clean.endsWith(".tsx") -> "import React from 'react';\nexport const Helper: React.FC = () => null;\n"
            else -> "# ${clean.substringAfterLast('/')}\n"
        }
        updateSkillFile(skillId, clean, starter)
    }

    fun createEmptySkill(name: String) {
        val cleanName = name.trim().ifBlank { "Custom Skill" }
        val slug = SkillVaultRepository.sanitizeSlug(cleanName)
        val newPack = AgentSkillPack(
            slug = slug,
            name = cleanName,
            description = "Custom authored SKILL.md pack",
            enabled = true,
            isBuiltIn = false,
            sourceLabel = "In-App Editor",
            files = listOf(
                SkillFileEntry(
                    relativePath = "SKILL.md",
                    content = "---\nname: $slug\ndescription: Custom director rules for $cleanName\n---\n\n# $cleanName\n\n1. Add your director rules here.\n"
                )
            )
        )
        val next = listOf(newPack) + _uiState.value.skills
        skillVaultRepo.saveSkills(next)
        _uiState.update { it.copy(skills = next, snackbarMessage = "Created skill '$cleanName'") }
    }

    fun deleteSkill(skillId: String) {
        val target = _uiState.value.skills.firstOrNull { it.id == skillId } ?: return
        if (target.isBuiltIn) {
            showMessage("Built-in skills can be switched off instead of deleted.")
            return
        }
        val next = _uiState.value.skills.filterNot { it.id == skillId }
        skillVaultRepo.saveSkills(next)
        _uiState.update { it.copy(skills = next, snackbarMessage = "Removed '${target.name}'") }
    }

    fun importSkillDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingSkill = true) }
            val result = skillVaultRepo.importDocuments(uris)
            _uiState.update { state ->
                if (result.isSuccess) {
                    val imported = result.getOrThrow()
                    val existingBySlug = state.skills.associateBy { it.slug }.toMutableMap()
                    imported.forEach { pack -> existingBySlug[pack.slug] = pack }
                    val merged = existingBySlug.values.sortedByDescending { it.updatedAtMs }
                    skillVaultRepo.saveSkills(merged)
                    state.copy(
                        isImportingSkill = false,
                        skills = merged,
                        snackbarMessage = "Imported ${imported.size} skill pack(s)"
                    )
                } else {
                    val err = HumanErrorFormatter.format(result.exceptionOrNull())
                    state.copy(isImportingSkill = false, snackbarMessage = err.message)
                }
            }
        }
    }

    fun importSkillsFromGitHubRepo(repoInput: String) {
        if (repoInput.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingSkill = true) }
            val res = gitHubClient.fetchSkillsFromGitHubRepo(
                repoInput = repoInput,
                tokenOptional = _uiState.value.engineSettings.githubToken
            )
            _uiState.update { state ->
                if (res.isSuccess) {
                    val imported = res.getOrThrow()
                    val bySlug = state.skills.associateBy { it.slug }.toMutableMap()
                    imported.forEach { bySlug[it.slug] = it }
                    val merged = bySlug.values.sortedByDescending { it.updatedAtMs }
                    skillVaultRepo.saveSkills(merged)
                    state.copy(
                        isImportingSkill = false,
                        skills = merged,
                        snackbarMessage = "Imported ${imported.size} skill(s) from $repoInput"
                    )
                } else {
                    val err = HumanErrorFormatter.format(res.exceptionOrNull())
                    state.copy(isImportingSkill = false, snackbarMessage = err.message)
                }
            }
        }
    }

    fun selectBrandKit(brandKitId: String) {
        _uiState.update { it.copy(activeBrandKitId = brandKitId) }
    }

    fun saveBrandKit(brandKit: BrandKit) {
        val exists = _uiState.value.brandKits.any { it.id == brandKit.id }
        val next = if (exists) {
            _uiState.value.brandKits.map { if (it.id == brandKit.id) brandKit else it }
        } else {
            listOf(brandKit) + _uiState.value.brandKits
        }
        skillVaultRepo.saveBrandKits(next)
        _uiState.update {
            it.copy(
                brandKits = next,
                activeBrandKitId = brandKit.id,
                snackbarMessage = "Saved Brand Kit '${brandKit.name}'"
            )
        }
    }

    fun importWatermarkLogo(brandKitId: String, uri: Uri) {
        viewModelScope.launch {
            val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@launch
            if (bytes.size > 1_500_000) {
                showMessage("Logo image must be under 1.5 MB.")
                return@launch
            }
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val current = _uiState.value.brandKits.firstOrNull { it.id == brandKitId } ?: return@launch
            saveBrandKit(current.copy(watermarkLogoBase64 = b64, watermarkLogoName = "logo.png"))
        }
    }

    // -----------------------------------------------------------------------
    // Workspace Code & FFmpeg Editor (Artifacts Sheet -> Workspace)
    // -----------------------------------------------------------------------
    fun selectCodeFile(path: String) {
        _uiState.update { it.copy(selectedCodeFilePath = path) }
    }

    fun updateCodeFileContent(path: String, newContent: String) {
        val curr = _uiState.value.activeProject
        val existing = curr.findFile(path)
        val diff = DiffGenerator.unifiedDiff(path, existing?.content, newContent)
        val updatedFile = WorkspaceFile(path = path, content = newContent, lastDiff = diff)
        val nextFiles = curr.files.filterNot { it.path == path } + updatedFile
        var nextProj = curr.copy(files = nextFiles.sortedBy { it.path })
        if (path == "ffmpeg/pipeline.json") {
            runCatching { prettyJson.decodeFromString<FfmpegPipelineSpec>(newContent) }
                .onSuccess { nextProj = nextProj.copy(ffmpegPipeline = it) }
        }
        saveAndUpdateProject(nextProj)
    }

    fun createCodeFile(path: String) {
        val clean = path.trim().trimStart('/')
        if (clean.isBlank()) return
        val curr = _uiState.value.activeProject
        if (curr.findFile(clean) != null) {
            selectCodeFile(clean)
            return
        }
        val starter = if (clean.endsWith(".tsx")) {
            "import React from 'react';\nimport { AbsoluteFill } from 'remotion';\n\nexport const SceneComponent: React.FC = () => {\n  return <AbsoluteFill style={{ backgroundColor: '#141413' }} />;\n};\n"
        } else {
            "// $clean\n"
        }
        saveAndUpdateProject(curr.copy(files = (curr.files + WorkspaceFile(clean, starter)).sortedBy { it.path }))
        selectCodeFile(clean)
    }

    fun updateFfmpegPipelineVisual(spec: FfmpegPipelineSpec) {
        val curr = _uiState.value.activeProject
        val serialized = prettyJson.encodeToString(spec)
        val old = curr.findFile("ffmpeg/pipeline.json")
        val diff = DiffGenerator.unifiedDiff("ffmpeg/pipeline.json", old?.content, serialized)
        val nextFiles = (curr.files.filterNot { it.path == "ffmpeg/pipeline.json" } +
            WorkspaceFile("ffmpeg/pipeline.json", serialized, lastDiff = diff)).sortedBy { it.path }
        saveAndUpdateProject(curr.copy(ffmpegPipeline = spec, files = nextFiles))
    }

    fun runStaticValidation() {
        val report = WorkspaceValidator.validate(_uiState.value.activeProject)
        _uiState.update {
            it.copy(
                validationReport = report,
                snackbarMessage = if (report.passed) "Static check passed" else "Static check found errors"
            )
        }
    }

    // -----------------------------------------------------------------------
    // Settings, DataStore & Engine Sync
    // -----------------------------------------------------------------------
    fun dismissErrorCard(messageId: String) {
        val curr = _uiState.value.activeProject
        val nextMessages = curr.messages.filterNot { it.id == messageId }
        if (nextMessages.size == curr.messages.size) return
        val nextStatus = if (
            curr.missionStatus == MissionStatus.FAILED &&
            nextMessages.none { it.kind == MessageKind.ERROR_CARD } &&
            curr.renderJobs.firstOrNull()?.status != CloudRunStatus.COMPLETED_FAILURE
        ) {
            when {
                curr.planArtifact != null -> MissionStatus.NEEDS_REVIEW
                curr.grillSession != null && !curr.grillSession.isAligned -> MissionStatus.GRILLING
                else -> MissionStatus.IDLE
            }
        } else {
            curr.missionStatus
        }
        saveAndUpdateProject(curr.copy(messages = nextMessages, missionStatus = nextStatus))
    }

    private fun clearMissingGeminiKeyErrorsAcrossProjects() {
        val currentProjects = _uiState.value.projects
        var anyChanged = false
        val cleaned = currentProjects.map { proj ->
            val updated = ProjectLifecycle.clearMissingGeminiKeyErrors(proj)
            if (updated !== proj && updated != proj) {
                anyChanged = true
                projectStore.saveProject(updated)
            }
            updated
        }
        if (anyChanged) {
            _uiState.update { it.copy(projects = cleaned) }
        }
    }

    fun saveEngineSettings(settings: CloudEngineSettings, showSavedSnackbar: Boolean = true) {
        _uiState.update { it.copy(engineSettings = settings) }
        if (settings.geminiApiKey.isNotBlank()) {
            clearMissingGeminiKeyErrorsAcrossProjects()
        }
        viewModelScope.launch {
            settingsStore.saveEngineSettings(settings)
            maybeSyncEngineGeminiToAiConfig(settings)
            if (showSavedSnackbar) {
                _uiState.update { it.copy(snackbarMessage = "Settings saved") }
            }
        }
    }

    fun saveAiConfig(config: AiConfig) {
        val normalized = if (config.provider == LlmProvider.GEMINI) {
            config.copy(
                model = GeminiLlmClient.normalizeModelId(config.model),
                hasExplicitProviderChoice = true
            )
        } else {
            config.copy(hasExplicitProviderChoice = true)
        }
        if (normalized.geminiApiKey.isNotBlank()) {
            clearMissingGeminiKeyErrorsAcrossProjects()
        }
        viewModelScope.launch {
            settingsStore.saveAiConfig(normalized)
            _uiState.update {
                it.copy(
                    aiConfig = normalized,
                    snackbarMessage = "Saved ${normalized.provider.displayName}"
                )
            }
        }
    }

    fun saveAndVerifyGitHubRepo(settings: CloudEngineSettings) {
        if (_uiState.value.isVerifyingRepo) return
        _uiState.update { it.copy(engineSettings = settings) }
        if (settings.geminiApiKey.isNotBlank()) {
            clearMissingGeminiKeyErrorsAcrossProjects()
        }
        val gh = settings.toGitHubConfig()
        if (!gh.isConfigured()) {
            viewModelScope.launch {
                settingsStore.saveEngineSettings(settings)
                maybeSyncEngineGeminiToAiConfig(settings)
            }
            showMessage("Enter GitHub Token, Username, and Repository first.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isVerifyingRepo = true) }
            settingsStore.saveEngineSettings(settings)
            maybeSyncEngineGeminiToAiConfig(settings)
            verifyGitHubConfig(gh)
        }
    }

    private suspend fun verifyGitHubConfig(gh: GitHubConfig, showSnackbar: Boolean = true) {
        val res = gitHubClient.verifyRepository(gh)
        _uiState.update { state ->
            if (res.isSuccess) {
                val info = res.getOrThrow()
                state.copy(
                    isVerifyingRepo = false,
                    repoVerification = info,
                    snackbarMessage = if (showSnackbar) {
                        if (info.repoExists) "Connected to ${info.repoFullName}" else "Token verified"
                    } else {
                        state.snackbarMessage
                    }
                )
            } else {
                val err = HumanErrorFormatter.format(res.exceptionOrNull())
                state.copy(
                    isVerifyingRepo = false,
                    repoVerification = null,
                    snackbarMessage = if (showSnackbar) err.message else state.snackbarMessage
                )
            }
        }
        if (res.getOrNull()?.repoExists == true) {
            refreshRemoteRuns()
        }
    }

    fun saveAndBootstrapForgeEngine(settings: CloudEngineSettings) {
        if (_uiState.value.isBootstrappingRepo) return
        _uiState.update { it.copy(engineSettings = settings) }
        if (settings.geminiApiKey.isNotBlank()) {
            clearMissingGeminiKeyErrorsAcrossProjects()
        }
        val gh = settings.toGitHubConfig()
        if (!gh.isConfigured()) {
            viewModelScope.launch {
                settingsStore.saveEngineSettings(settings)
                maybeSyncEngineGeminiToAiConfig(settings)
            }
            showMessage("Enter GitHub Token, Username, and Repository first.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBootstrappingRepo = true) }
            settingsStore.saveEngineSettings(settings)
            maybeSyncEngineGeminiToAiConfig(settings)
            bootstrapAndSyncConfig(gh)
        }
    }

    private suspend fun bootstrapAndSyncConfig(gh: GitHubConfig) {
        val state = _uiState.value
        val bundleRes = runCatching {
            CloudEngineTemplates.buildFullCloudSyncBundle(
                context = getApplication(),
                workspaceDir = gh.workspaceDir,
                enabledSkills = state.skills,
                brandKit = state.activeBrandKit,
                jobId = "sync",
                directorMode = state.activeProject.directorMode,
                topic = state.activeProject.lastPrompt.ifBlank { state.activeProject.name },
                title = state.activeProject.name,
                aspectRatioLabel = state.activeProject.aspectRatio.label,
                width = state.activeProject.aspectRatio.width,
                height = state.activeProject.aspectRatio.height,
                fps = state.activeProject.fps,
                durationSec = state.activeProject.durationSec,
                voiceId = state.activeProject.voiceId,
                ffmpegPipeline = state.activeProject.ffmpegPipeline,
                workspaceFiles = emptyList(),
                preserveCustomTsx = false
            )
        }
        if (bundleRes.isFailure) {
            _uiState.update {
                it.copy(
                    isBootstrappingRepo = false,
                    snackbarMessage = HumanErrorFormatter.format(bundleRes.exceptionOrNull()).message
                )
            }
            return
        }

        val ensureRes = gitHubClient.ensureRepositoryExists(gh)
        if (ensureRes.isFailure) {
            _uiState.update {
                it.copy(
                    isBootstrappingRepo = false,
                    snackbarMessage = HumanErrorFormatter.format(ensureRes.exceptionOrNull()).message
                )
            }
            return
        }

        val (textFiles, base64Files) = bundleRes.getOrThrow()
        val commitRes = gitHubClient.commitCloudBundleAtomically(
            config = gh,
            textFiles = textFiles,
            base64Files = base64Files,
            attachments = emptyList(),
            commitMessage = "chore(forge): sync skills, forge_agent.py & cloud render workflow"
        )
        _uiState.update {
            it.copy(
                isBootstrappingRepo = false,
                snackbarMessage = if (commitRes.isSuccess) {
                    "Synced engine & skills to ${gh.repoSlug()}"
                } else {
                    HumanErrorFormatter.format(commitRes.exceptionOrNull()).message
                }
            )
        }
        if (commitRes.isSuccess) {
            verifyGitHubConfig(gh, showSnackbar = false)
        }
    }

    fun refreshRemoteRuns() {
        val gh = _uiState.value.engineSettings.toGitHubConfig()
        if (!gh.isConfigured()) return
        viewModelScope.launch {
            gitHubClient.listWorkflowRuns(gh, perPage = 12).onSuccess { runs ->
                _uiState.update { it.copy(remoteRuns = runs) }
            }
        }
    }

    fun downloadRunArtifactManually(runId: Long) {
        val state = _uiState.value
        val gh = state.engineSettings.toGitHubConfig()
        if (!gh.isConfigured()) return
        val missionId = state.activeProject.id
        viewModelScope.launch {
            showMessage("Downloading render artifact #$runId...")
            val existingJob = state.activeProject.renderJobs.firstOrNull {
                it.runId == runId && it.projectId == missionId
            }
            val jobId = existingJob?.jobId ?: "manual_$runId"
            val dir = projectStore.getRenderDirectory(missionId, runId, jobId)
            val res = gitHubClient.downloadRunArtifact(gh, runId, jobId, dir)
            if (res.isSuccess) {
                val extracted = res.getOrThrow()
                val report = extracted.reportJson?.let { raw ->
                    runCatching { prettyJson.decodeFromString<RenderReport>(raw) }.getOrNull()
                }
                val qaReport = extracted.qaReportJson?.let { raw ->
                    runCatching { prettyJson.decodeFromString<QaReport>(raw) }.getOrNull()
                }
                val newJob = (existingJob ?: CloudRenderJob(
                    jobId = jobId,
                    projectId = missionId,
                    runId = runId,
                    status = CloudRunStatus.COMPLETED_SUCCESS,
                    currentStage = PipelineStage.DONE
                )).copy(
                    status = CloudRunStatus.COMPLETED_SUCCESS,
                    currentStage = PipelineStage.DONE,
                    localVideoPath = extracted.videoPath,
                    localFramePaths = extracted.framePaths,
                    qaReport = qaReport,
                    report = report,
                    updatedAtMs = System.currentTimeMillis()
                )
                val curr = _uiState.value.projects.firstOrNull { it.id == missionId } ?: return@launch
                val nextJobs = listOf(newJob) + curr.renderJobs.filterNot { it.jobId == newJob.jobId }
                saveAndUpdateProject(
                    curr.copy(
                        renderJobs = nextJobs,
                        activeVideoPath = extracted.videoPath,
                        missionStatus = MissionStatus.DONE
                    )
                )
                showMessage("Artifact downloaded")
            } else {
                showMessage(HumanErrorFormatter.format(res.exceptionOrNull()).message)
            }
        }
    }

    fun loadRunLogs(runId: Long) {
        val gh = _uiState.value.engineSettings.toGitHubConfig()
        if (!gh.isConfigured()) return
        viewModelScope.launch {
            _uiState.update { it.copy(activeLogTitle = "Run #$runId Logs", activeLogContent = "Fetching logs...") }
            val res = gitHubClient.getRunPrimaryJobLogs(gh, runId)
            _uiState.update {
                it.copy(
                    activeLogContent = res.getOrElse { err -> HumanErrorFormatter.format(err).message }
                        .takeLast(14_000)
                )
            }
        }
    }

    fun closeLogViewer() {
        _uiState.update { it.copy(activeLogTitle = null, activeLogContent = null) }
    }

    fun exportActiveVideoToGallery() {
        val proj = _uiState.value.activeProject
        val path = ProjectLifecycle.resolvedVideoPathForMission(proj)
        if (path.isNullOrBlank()) {
            showMessage("No rendered video file downloaded yet.")
            return
        }
        viewModelScope.launch {
            val res = MediaExporter.saveVideoToGallery(getApplication(), path, proj.name)
            showMessage(res.getOrElse { HumanErrorFormatter.format(it).message })
        }
    }

    fun createShareVideoIntent(): Intent? {
        val proj = _uiState.value.activeProject
        val path = ProjectLifecycle.resolvedVideoPathForMission(proj) ?: return null
        return MediaExporter.createShareIntent(getApplication(), path)
    }

    // -----------------------------------------------------------------------
    // Internal Helpers
    // -----------------------------------------------------------------------
    private fun resolveGeminiApiKey(): String {
        val state = _uiState.value
        return state.engineSettings.geminiApiKey.trim()
            .ifBlank { state.aiConfig.geminiApiKey.trim() }
    }

    private fun resolveAgentAiConfig(aiConfig: AiConfig, engineSettings: CloudEngineSettings): AiConfig {
        val engineGeminiKey = engineSettings.geminiApiKey.trim()
        return if (aiConfig.provider == LlmProvider.GEMINI || !aiConfig.hasExplicitProviderChoice) {
            aiConfig.copy(
                provider = LlmProvider.GEMINI,
                model = GeminiLlmClient.normalizeModelId(aiConfig.model),
                geminiApiKey = aiConfig.geminiApiKey.ifBlank { engineGeminiKey }
            )
        } else {
            aiConfig
        }
    }

    private suspend fun maybeSyncEngineGeminiToAiConfig(settings: CloudEngineSettings) {
        val currentAi = _uiState.value.aiConfig
        val key = settings.geminiApiKey.trim()
        if (key.isNotBlank() && currentAi.geminiApiKey != key) {
            val upgraded = currentAi.copy(
                provider = LlmProvider.GEMINI,
                model = GeminiLlmClient.normalizeModelId(currentAi.model),
                geminiApiKey = key
            )
            settingsStore.saveAiConfig(upgraded)
            _uiState.update { it.copy(aiConfig = upgraded) }
        }
    }

    private fun ensureMissionInitialized(
        project: ForgeProject,
        prompt: String,
        preserveExistingTopic: Boolean = true
    ): ForgeProject {
        val clean = prompt.trim()
        var updated = project
        if (ProjectLifecycle.shouldAutoRenameStarter(updated) && clean.isNotBlank()) {
            updated = updated.copy(name = ProjectLifecycle.deriveProjectTitleFromPrompt(clean))
        }
        if (clean.isNotBlank() && !ProjectLifecycle.isGenericTopicPlaceholder(clean)) {
            val resolvedOriginal = if (preserveExistingTopic && updated.originalTopic.isNotBlank()) {
                updated.originalTopic
            } else {
                clean
            }
            updated = updated.copy(
                originalTopic = resolvedOriginal,
                lastPrompt = clean
            )
        }
        return updated
    }

    private fun appendMessage(project: ForgeProject, msg: AgentMessage): ForgeProject =
        project.copy(messages = project.messages + msg)

    private fun appendErrorCard(project: ForgeProject, err: FormattedUserError): ForgeProject =
        appendMessage(
            project,
            AgentMessage(
                role = MessageRole.ASSISTANT,
                kind = MessageKind.ERROR_CARD,
                content = err.message,
                errorTitle = err.title,
                errorSuggestion = err.suggestion
            )
        )

    private fun appendMissingGeminiKeyError(project: ForgeProject) {
        val err = HumanErrorFormatter.formatRawMessage("Gemini API key is missing.")
        saveAndUpdateProject(appendErrorCard(project, err))
    }

    private fun syncPlanToStoryboard(plan: DirectorPlanArtifact, project: ForgeProject): StoryboardPlan {
        val fps = project.fps.coerceAtLeast(24)
        var cursorFrame = 0
        val scenes = plan.beats.mapIndexed { idx, beat ->
            val durFrames = (beat.durationSec * fps).toInt().coerceAtLeast(24)
            val start = cursorFrame
            val end = start + durFrames
            cursorFrame = end
            StoryboardScene(
                title = beat.title.ifBlank { "Beat ${idx + 1}" },
                headline = beat.narrationOrDialogue,
                subheadline = "${beat.shotFraming} · ${beat.cameraMotion}",
                startFrame = start,
                endFrame = end,
                transition = beat.cameraMotion,
                accentHex = "#D97757",
                backgroundHex = "#141413",
                visualNotes = beat.visualPrompt
            )
        }
        return StoryboardPlan(
            title = plan.title,
            compositionId = project.compositionId,
            fps = fps,
            width = project.aspectRatio.width,
            height = project.aspectRatio.height,
            totalFrames = cursorFrame.coerceAtLeast(fps * 10),
            scenes = scenes,
            audioMood = plan.audioDirection.ifBlank { "Warm editorial atmosphere" }
        )
    }

    private fun saveAndUpdateProject(updated: ForgeProject) {
        projectStore.saveProject(updated)
        _uiState.update { state ->
            val exists = state.projects.any { it.id == updated.id }
            val nextList = if (exists) {
                state.projects.map { if (it.id == updated.id) updated else it }
            } else {
                listOf(updated) + state.projects
            }
            state.copy(projects = nextList)
        }
    }
}
