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
import com.forge.studio.data.templates.BuiltInSkills
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.AgentRunCallbacks
import com.forge.studio.domain.engine.DiffGenerator
import com.forge.studio.domain.engine.ProjectLifecycle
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
import com.forge.studio.domain.model.DirectorMode
import com.forge.studio.domain.model.ExecutionMode
import com.forge.studio.domain.model.FfmpegPipelineSpec
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.LlmProvider
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.RenderCodec
import com.forge.studio.domain.model.RenderMode
import com.forge.studio.domain.model.RenderReport
import com.forge.studio.domain.model.SkillFileEntry
import com.forge.studio.domain.model.StarterTemplate
import com.forge.studio.domain.model.VideoAspectRatio
import com.forge.studio.domain.model.WorkspaceFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

enum class ForgeTab(val label: String) {
    DIRECTOR("Director"),
    MONITOR("Studio"),
    PROJECTS("Projects"),
    VAULT("Vault"),
    ENGINE("Settings")
}

data class ForgeUiState(
    val projects: List<ForgeProject> = emptyList(),
    val activeProjectId: String = "",
    val activeTab: ForgeTab = ForgeTab.DIRECTOR,
    val openStudioCodeTabRequest: Int = 0,
    val skills: List<AgentSkillPack> = emptyList(),
    val brandKits: List<BrandKit> = emptyList(),
    val activeBrandKitId: String = "forge-obsidian",
    val engineSettings: CloudEngineSettings = CloudEngineSettings(),
    val aiConfig: AiConfig = AiConfig(),
    val agentPhase: AgentPhase = AgentPhase.IDLE,
    val agentStatusMessage: String = "Ready",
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
            ?: CloudEngineTemplates.createStarterProject("Forge Launch Reel")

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

    private var activeAgentJob: Job? = null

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
            val engineCfg = settingsStore.loadEngineSettings()
            val aiCfg = resolveAgentAiConfig(settingsStore.loadAiConfig(), engineCfg)
            _uiState.update {
                it.copy(
                    engineSettings = engineCfg,
                    aiConfig = aiCfg
                )
            }
            if (engineCfg.isGitHubReady()) {
                refreshRemoteRuns()
            }
        }
    }

    fun selectTab(tab: ForgeTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun showMessage(msg: String) {
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    // -----------------------------------------------------------------------
    // Skill & Brand Vault Operations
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
                    content = "---\nname: $slug\ndescription: Custom motion & editing rules for $cleanName\n---\n\n# $cleanName\n\n1. Add your director rules here.\n"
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
            showMessage("Built-in production skills can be toggled OFF rather than deleted.")
            return
        }
        val next = _uiState.value.skills.filterNot { it.id == skillId }
        skillVaultRepo.saveSkills(next)
        _uiState.update { it.copy(skills = next, snackbarMessage = "Removed skill '${target.name}'") }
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
                        snackbarMessage = "Imported ${imported.size} skill pack(s) into Vault!"
                    )
                } else {
                    state.copy(
                        isImportingSkill = false,
                        snackbarMessage = "Import error: ${result.exceptionOrNull()?.message}"
                    )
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
                        snackbarMessage = "Fetched ${imported.size} skill(s) from $repoInput"
                    )
                } else {
                    state.copy(
                        isImportingSkill = false,
                        snackbarMessage = "GitHub skill import failed: ${res.exceptionOrNull()?.message?.take(120)}"
                    )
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
                showMessage("Logo image too large (keep under 1.5 MB).")
                return@launch
            }
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val current = _uiState.value.brandKits.firstOrNull { it.id == brandKitId } ?: return@launch
            saveBrandKit(current.copy(watermarkLogoBase64 = b64, watermarkLogoName = "logo.png"))
        }
    }

    // -----------------------------------------------------------------------
    // Project & Director Controls
    // -----------------------------------------------------------------------
    fun selectProject(projectId: String) {
        val currentState = _uiState.value
        if (currentState.activeProjectId != projectId &&
            (activeAgentJob?.isActive == true || currentState.isDispatchingRender)
        ) {
            showMessage("Wait for the current reel render to finish before switching projects.")
            return
        }
        _uiState.update { state ->
            val target = state.projects.firstOrNull { it.id == projectId } ?: return@update state
            val (phase, status) = if (state.activeProjectId == projectId &&
                (activeAgentJob?.isActive == true || state.isDispatchingRender)
            ) {
                state.agentPhase to state.agentStatusMessage
            } else {
                ProjectLifecycle.deriveAgentPhaseForProject(target)
            }
            state.copy(
                activeProjectId = projectId,
                agentPhase = phase,
                agentStatusMessage = status,
                selectedCodeFilePath = target.files.firstOrNull { it.path == "src/MainVideo.tsx" }?.path
                    ?: target.files.firstOrNull()?.path.orEmpty(),
                validationReport = null
            )
        }
    }

    fun openProjectInTab(projectId: String, tab: ForgeTab) {
        val currentState = _uiState.value
        if (currentState.activeProjectId != projectId &&
            (activeAgentJob?.isActive == true || currentState.isDispatchingRender)
        ) {
            showMessage("Wait for the current reel render to finish before switching projects.")
            return
        }
        selectProject(projectId)
        selectTab(tab)
    }

    fun openProjectFileInCodeEditor(projectId: String, filePath: String) {
        val currentState = _uiState.value
        if (currentState.activeProjectId != projectId &&
            (activeAgentJob?.isActive == true || currentState.isDispatchingRender)
        ) {
            showMessage("Wait for the current reel render to finish before switching projects.")
            return
        }
        selectProject(projectId)
        _uiState.update { state ->
            state.copy(
                selectedCodeFilePath = filePath,
                activeTab = ForgeTab.MONITOR,
                openStudioCodeTabRequest = state.openStudioCodeTabRequest + 1
            )
        }
    }

    fun createNewProject(
        name: String,
        aspectRatio: VideoAspectRatio = VideoAspectRatio.PORTRAIT_9_16,
        durationSec: Int = 20,
        renderMode: RenderMode = RenderMode.REMOTION_THEN_FFMPEG
    ) {
        if (activeAgentJob?.isActive == true || _uiState.value.isDispatchingRender) {
            showMessage("Wait for the current reel render to finish first.")
            return
        }
        val cleanName = name.trim().ifBlank { "New Reel" }
        val newProj = CloudEngineTemplates.createStarterProject(
            name = cleanName,
            aspectRatio = aspectRatio,
            durationSec = durationSec,
            renderMode = renderMode
        )
        projectStore.saveProject(newProj)
        _uiState.update { state ->
            state.copy(
                projects = listOf(newProj) + state.projects,
                activeProjectId = newProj.id,
                agentPhase = AgentPhase.IDLE,
                agentStatusMessage = "Ready",
                selectedCodeFilePath = "src/MainVideo.tsx",
                validationReport = null,
                snackbarMessage = "Created project '$cleanName'"
            )
        }
    }

    fun deleteProject(projectId: String) {
        val state = _uiState.value
        val target = state.projects.firstOrNull { it.id == projectId } ?: return
        val deletingActive = state.activeProjectId == projectId
        if (deletingActive && (activeAgentJob?.isActive == true || state.isDispatchingRender)) {
            activeAgentJob?.cancel()
            activeAgentJob = null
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

        _uiState.update { current ->
            val nextActive = outcome.nextActiveProject
            val (nextPhase, nextStatus) = if (deletingActive) {
                ProjectLifecycle.deriveAgentPhaseForProject(nextActive)
            } else {
                current.agentPhase to current.agentStatusMessage
            }
            current.copy(
                projects = outcome.remainingProjects,
                activeProjectId = nextActive.id,
                agentPhase = nextPhase,
                agentStatusMessage = nextStatus,
                isDispatchingRender = if (deletingActive) false else current.isDispatchingRender,
                selectedCodeFilePath = if (deletingActive) {
                    nextActive.files.firstOrNull { it.path == "src/MainVideo.tsx" }?.path
                        ?: nextActive.files.firstOrNull()?.path.orEmpty()
                } else {
                    current.selectedCodeFilePath
                },
                validationReport = if (deletingActive) null else current.validationReport,
                snackbarMessage = "Deleted '${target.name}'"
            )
        }
    }

    fun applyStarterTemplate(template: StarterTemplate) {
        val curr = _uiState.value.activeProject
        val mode = if (template.renderMode == RenderMode.FFMPEG_ONLY) {
            DirectorMode.FOOTAGE_ASSETS
        } else {
            DirectorMode.AUTONOMOUS
        }
        saveAndUpdateProject(
            curr.copy(
                directorMode = mode,
                aspectRatio = template.aspectRatio,
                durationSec = template.durationSec,
                renderMode = template.renderMode
            )
        )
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
                showMessage("Failed to import selected media file.")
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
            showMessage("Staged ${att.displayName} -> public/staging/")
        }
    }

    fun removeAttachment(attachmentId: String) {
        val curr = _uiState.value.activeProject
        saveAndUpdateProject(curr.copy(attachments = curr.attachments.filterNot { it.id == attachmentId }))
    }

    // -----------------------------------------------------------------------
    // Autonomous Agent & 5-Stage Cloud Pipeline Launch
    // -----------------------------------------------------------------------
    private fun prepareProjectForNewPrompt(prompt: String, preserveWorkspace: Boolean): ForgeProject {
        val state = _uiState.value
        val current = state.activeProject
        val cleanPrompt = prompt.trim()

        if (!preserveWorkspace && cleanPrompt.isNotBlank() &&
            ProjectLifecycle.isReelCompletedOrFailed(current, state.agentPhase)
        ) {
            val freshProj = ProjectLifecycle.createProjectFromCurrentSpecs(current, cleanPrompt)
            projectStore.saveProject(freshProj)
            _uiState.update { currentUi ->
                currentUi.copy(
                    projects = listOf(freshProj) + currentUi.projects,
                    activeProjectId = freshProj.id,
                    agentPhase = AgentPhase.IDLE,
                    agentStatusMessage = "Ready",
                    selectedCodeFilePath = freshProj.files.firstOrNull { it.path == "src/MainVideo.tsx" }?.path
                        ?: freshProj.files.firstOrNull()?.path.orEmpty(),
                    validationReport = null
                )
            }
            return freshProj
        }

        if (!preserveWorkspace && cleanPrompt.isNotBlank()) {
            var updated = current
            if (ProjectLifecycle.shouldAutoRenameStarter(updated)) {
                updated = updated.copy(name = ProjectLifecycle.deriveProjectTitleFromPrompt(cleanPrompt))
            }
            if (!updated.activeVideoPath.isNullOrBlank()) {
                updated = updated.copy(activeVideoPath = null)
            }
            if (updated != current) {
                saveAndUpdateProject(updated)
            }
            return updated
        }

        return current
    }

    fun submitAgentPrompt(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isBlank()) return
        val state = _uiState.value
        if (activeAgentJob?.isActive == true || state.isDispatchingRender) {
            showMessage("A Director or Cloud Engine run is already active.")
            return
        }

        val targetProject = prepareProjectForNewPrompt(prompt = trimmed, preserveWorkspace = false)
        val armedSkillsSummary = state.skills.filter { it.enabled }.joinToString(", ") { it.slug }
        val directorContextNote = "[Armed Skills: $armedSkillsSummary | BrandKit: ${state.activeBrandKit.name} (${state.activeBrandKit.primaryHex}/${state.activeBrandKit.accentHex}) | Mode: ${targetProject.directorMode.label} | Voice: ${targetProject.voiceId}]"

        activeAgentJob = viewModelScope.launch {
            var fallbackTriggered = false
            try {
                _uiState.update {
                    it.copy(
                        agentPhase = AgentPhase.THINKING,
                        agentStatusMessage = "Running Director Agent..."
                    )
                }

                val aiConfigResolved = resolveAgentAiConfig(state.aiConfig, state.engineSettings)
                val gh = state.engineSettings.toGitHubConfig()

                val finalProject = orchestrator.runAutonomousPipeline(
                    initialProject = targetProject,
                    userPrompt = trimmed,
                    aiConfig = aiConfigResolved,
                    gitHubConfig = gh,
                    directorContextNote = directorContextNote,
                    cloudBundleSyncProvider = { liveProj, jobId, preserveCustomTsx ->
                        buildCloudSyncBundleResult(
                            project = liveProj,
                            gh = gh,
                            jobId = jobId,
                            topic = liveProj.lastPrompt.ifBlank { trimmed },
                            preserveCustomTsx = preserveCustomTsx
                        ).getOrNull()
                    },
                    callbacks = AgentRunCallbacks(
                        onProjectUpdated = { proj -> saveAndUpdateProject(proj) },
                        onPhaseChanged = { phase, status ->
                            _uiState.update { it.copy(agentPhase = phase, agentStatusMessage = status) }
                        },
                        onNetworkFallbackToCloud = { fallbackPrompt ->
                            fallbackTriggered = true
                            _uiState.update {
                                it.copy(
                                    isDispatchingRender = true,
                                    activeTab = ForgeTab.MONITOR,
                                    snackbarMessage = "Local Gemini network/DNS failed — dispatched \"${fallbackPrompt.take(48)}\" directly to Cloud Engine!"
                                )
                            }
                        }
                    )
                )
                saveAndUpdateProject(finalProject)
                if (fallbackTriggered) {
                    val latestPhase = _uiState.value.agentPhase
                    _uiState.update {
                        it.copy(
                            snackbarMessage = if (latestPhase == AgentPhase.COMPLETED) {
                                "5-Stage Cloud Pipeline complete! Video ready in Studio."
                            } else {
                                "Cloud fallback failed: ${it.agentStatusMessage.take(100)}"
                            }
                        )
                    }
                }
                if (gh.isConfigured()) {
                    refreshRemoteRuns()
                }
            } finally {
                _uiState.update { it.copy(isDispatchingRender = false) }
            }
        }
    }

    fun triggerCloudRender(topicInput: String = "", preserveWorkspace: Boolean = false) {
        val state = _uiState.value
        if (state.isDispatchingRender || activeAgentJob?.isActive == true) {
            showMessage("Wait for the current run to finish before launching Cloud Engine.")
            return
        }
        val gh = state.engineSettings.toGitHubConfig()
        if (!gh.isConfigured()) {
            showMessage("Add your GitHub Token & Username in Settings first.")
            selectTab(ForgeTab.ENGINE)
            return
        }

        val explicitInput = topicInput.trim()
        val proj = prepareProjectForNewPrompt(prompt = explicitInput, preserveWorkspace = preserveWorkspace)
        val topic = explicitInput
            .ifBlank { proj.lastPrompt.trim() }
            .ifBlank { proj.messages.lastOrNull { it.role == MessageRole.USER }?.content?.trim().orEmpty() }
            .ifBlank { proj.storyboard?.title ?: proj.name }

        val updatedMessages = if (explicitInput.isNotBlank() &&
            proj.messages.lastOrNull { it.role == MessageRole.USER }?.content?.trim() != explicitInput
        ) {
            proj.messages + AgentMessage(role = MessageRole.USER, content = explicitInput)
        } else {
            proj.messages
        }
        val updatedProj = proj.copy(
            lastPrompt = topic,
            messages = updatedMessages,
            activeVideoPath = if (explicitInput.isNotBlank() && !preserveWorkspace) null else proj.activeVideoPath
        )
        saveAndUpdateProject(updatedProj)

        val jobId = "fg_${System.currentTimeMillis().toString().takeLast(7)}_${UUID.randomUUID().toString().take(4)}"

        activeAgentJob = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        isDispatchingRender = true,
                        activeTab = ForgeTab.MONITOR,
                        agentPhase = AgentPhase.RENDERING_CLOUD,
                        agentStatusMessage = "Syncing skills, Brand Kit & staging media to ${gh.repoSlug()}..."
                    )
                }

                val bundleResult = buildCloudSyncBundleResult(
                    project = updatedProj,
                    gh = gh,
                    jobId = jobId,
                    topic = topic,
                    preserveCustomTsx = preserveWorkspace
                )

                if (bundleResult.isFailure) {
                    val errMsg = "Failed packaging cloud bundle: ${bundleResult.exceptionOrNull()?.message}"
                    _uiState.update {
                        it.copy(
                            agentPhase = AgentPhase.ERROR,
                            agentStatusMessage = errMsg,
                            snackbarMessage = errMsg
                        )
                    }
                    return@launch
                }

                val (textFiles, base64Files) = bundleResult.getOrThrow()
                val result = orchestrator.dispatchDirectorCloudBundle(
                    project = updatedProj,
                    gitHubConfig = gh,
                    textFiles = textFiles,
                    base64Files = base64Files,
                    jobId = jobId,
                    topic = topic,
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

                _uiState.update {
                    if (result.isSuccess) {
                        it.copy(
                            agentPhase = AgentPhase.COMPLETED,
                            agentStatusMessage = "5-Stage Cloud Pipeline complete! forge_final.mp4 loaded.",
                            snackbarMessage = "5-Stage Cloud Pipeline complete! forge_final.mp4 loaded."
                        )
                    } else {
                        val errMsg = result.exceptionOrNull()?.message?.take(100) ?: "Unknown cloud error"
                        it.copy(
                            agentPhase = AgentPhase.ERROR,
                            agentStatusMessage = "Cloud Pipeline failed: $errMsg",
                            snackbarMessage = "Cloud Pipeline failed: $errMsg"
                        )
                    }
                }
                refreshRemoteRuns()
            } finally {
                _uiState.update { it.copy(isDispatchingRender = false) }
            }
        }
    }

    fun launchFullCloudPipeline(topicInput: String, preserveWorkspace: Boolean = false) {
        triggerCloudRender(topicInput = topicInput, preserveWorkspace = preserveWorkspace)
    }

    private fun buildCloudSyncBundleResult(
        project: ForgeProject,
        gh: GitHubConfig,
        jobId: String,
        topic: String,
        preserveCustomTsx: Boolean,
        workspaceFiles: List<WorkspaceFile> = project.files
    ): Result<Pair<Map<String, String>, Map<String, String>>> {
        val state = _uiState.value
        return runCatching {
            CloudEngineTemplates.buildFullCloudSyncBundle(
                context = getApplication(),
                workspaceDir = gh.workspaceDir,
                enabledSkills = state.skills,
                brandKit = state.activeBrandKit,
                jobId = jobId,
                directorMode = project.directorMode,
                topic = topic,
                title = project.name,
                aspectRatioLabel = project.aspectRatio.label,
                width = project.aspectRatio.width,
                height = project.aspectRatio.height,
                fps = project.fps,
                durationSec = project.durationSec,
                voiceId = project.voiceId,
                ffmpegPipeline = project.ffmpegPipeline,
                workspaceFiles = workspaceFiles,
                preserveCustomTsx = preserveCustomTsx
            )
        }
    }

    private fun resolveAgentAiConfig(aiConfig: AiConfig, engineSettings: CloudEngineSettings): AiConfig {
        val engineGeminiKey = engineSettings.geminiApiKey.trim()
        if (!aiConfig.hasExplicitProviderChoice &&
            aiConfig.provider == LlmProvider.DEMO &&
            aiConfig.geminiApiKey.isBlank() &&
            engineGeminiKey.isNotBlank()
        ) {
            return aiConfig.copy(
                provider = LlmProvider.GEMINI,
                model = LlmProvider.GEMINI.defaultModel,
                geminiApiKey = engineGeminiKey
            )
        }
        return when (aiConfig.provider) {
            LlmProvider.GEMINI -> aiConfig.copy(
                model = GeminiLlmClient.normalizeModelId(aiConfig.model),
                geminiApiKey = aiConfig.geminiApiKey.ifBlank { engineGeminiKey }
            )
            else -> aiConfig
        }
    }

    fun cancelAgentRun() {
        activeAgentJob?.cancel()
        activeAgentJob = null
        orchestrator.resolvePendingApproval(false)
        _uiState.update {
            it.copy(
                agentPhase = AgentPhase.IDLE,
                agentStatusMessage = "Cancelled by user",
                isDispatchingRender = false
            )
        }
    }

    fun resolvePendingApproval(approved: Boolean) {
        orchestrator.resolvePendingApproval(approved)
    }

    // -----------------------------------------------------------------------
    // Code & FFmpeg Visual Editor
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
            "import React from 'react';\nimport { AbsoluteFill } from 'remotion';\n\nexport const SceneComponent: React.FC = () => {\n  return <AbsoluteFill style={{ backgroundColor: '#090B12' }} />;\n};\n"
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
                snackbarMessage = if (report.passed) "Static check passed!" else "Static check found errors"
            )
        }
    }

    // -----------------------------------------------------------------------
    // Engine Settings, DataStore & GitHub Bootstrap / Sync
    // -----------------------------------------------------------------------
    fun saveEngineSettings(settings: CloudEngineSettings, showSavedSnackbar: Boolean = true) {
        _uiState.update { it.copy(engineSettings = settings) }
        viewModelScope.launch {
            settingsStore.saveEngineSettings(settings)
            maybeSyncEngineGeminiToAiConfig(settings)
            if (showSavedSnackbar) {
                _uiState.update {
                    it.copy(snackbarMessage = "Settings saved")
                }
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

    fun verifyGitHubRepo() {
        if (_uiState.value.isVerifyingRepo) return
        val gh = _uiState.value.engineSettings.toGitHubConfig()
        if (!gh.isConfigured()) {
            showMessage("Enter GitHub Token, Username, and Repository first.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isVerifyingRepo = true) }
            verifyGitHubConfig(gh)
        }
    }

    private suspend fun verifyGitHubConfig(gh: GitHubConfig, showSnackbar: Boolean = true) {
        val res = gitHubClient.verifyRepository(gh)
        _uiState.update { state ->
            if (res.isSuccess) {
                val info = res.getOrThrow()
                if (!info.repoExists) {
                    state.copy(
                        isVerifyingRepo = false,
                        repoVerification = info,
                        remoteRuns = emptyList(),
                        snackbarMessage = if (showSnackbar) {
                            "Token verified! Tap Bootstrap / Sync Engine to create the repo"
                        } else {
                            state.snackbarMessage
                        }
                    )
                } else {
                    state.copy(
                        isVerifyingRepo = false,
                        repoVerification = info,
                        snackbarMessage = if (showSnackbar) {
                            "Connected to ${info.repoFullName} (${info.defaultBranch})"
                        } else {
                            state.snackbarMessage
                        }
                    )
                }
            } else {
                state.copy(
                    isVerifyingRepo = false,
                    repoVerification = null,
                    snackbarMessage = if (showSnackbar) {
                        "Verify failed: ${res.exceptionOrNull()?.message?.take(120)}"
                    } else {
                        state.snackbarMessage
                    }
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

    private suspend fun maybeSyncEngineGeminiToAiConfig(settings: CloudEngineSettings) {
        val currentAi = _uiState.value.aiConfig
        val key = settings.geminiApiKey.trim()
        if (!currentAi.hasExplicitProviderChoice &&
            currentAi.provider == LlmProvider.DEMO &&
            currentAi.geminiApiKey.isBlank() &&
            key.isNotBlank()
        ) {
            val upgraded = currentAi.copy(
                provider = LlmProvider.GEMINI,
                model = LlmProvider.GEMINI.defaultModel,
                geminiApiKey = key
            )
            settingsStore.saveAiConfig(upgraded)
            _uiState.update { it.copy(aiConfig = upgraded) }
        }
    }

    fun bootstrapAndSyncForgeEngine() {
        if (_uiState.value.isBootstrappingRepo) return
        val gh = _uiState.value.engineSettings.toGitHubConfig()
        if (!gh.isConfigured()) {
            showMessage("Enter GitHub Token, Username, and Repository first.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBootstrappingRepo = true) }
            bootstrapAndSyncConfig(gh)
        }
    }

    private suspend fun bootstrapAndSyncConfig(gh: GitHubConfig) {
        val state = _uiState.value
        val bundleRes = buildCloudSyncBundleResult(
            project = state.activeProject,
            gh = gh,
            jobId = "sync",
            topic = state.activeProject.lastPrompt.ifBlank { state.activeProject.name },
            preserveCustomTsx = false,
            workspaceFiles = emptyList()
        )
        if (bundleRes.isFailure) {
            _uiState.update {
                it.copy(
                    isBootstrappingRepo = false,
                    snackbarMessage = "Template error: ${bundleRes.exceptionOrNull()?.message}"
                )
            }
            return
        }

        val ensureRes = gitHubClient.ensureRepositoryExists(gh)
        if (ensureRes.isFailure) {
            _uiState.update {
                it.copy(
                    isBootstrappingRepo = false,
                    snackbarMessage = "Bootstrap failed: ${ensureRes.exceptionOrNull()?.message?.take(120)}"
                )
            }
            return
        }
        val repoCreated = ensureRes.getOrDefault(false)

        val (textFiles, base64Files) = bundleRes.getOrThrow()
        val commitRes = gitHubClient.commitCloudBundleAtomically(
            config = gh,
            textFiles = textFiles,
            base64Files = base64Files,
            attachments = emptyList(),
            commitMessage = "chore(forge): sync skills, forge_agent.py & cloud render workflow"
        )
        val armedCount = state.skills.count { s -> s.enabled }
        _uiState.update {
            it.copy(
                isBootstrappingRepo = false,
                snackbarMessage = if (commitRes.isSuccess) {
                    if (repoCreated) {
                        "Created ${gh.repoSlug()} & synced $armedCount skills + engine!"
                    } else {
                        "Synced $armedCount skills + forge_agent.py + workflow to ${gh.repoSlug()}!"
                    }
                } else {
                    "Sync failed: ${commitRes.exceptionOrNull()?.message?.take(120)}"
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
        viewModelScope.launch {
            showMessage("Downloading forge_final.mp4 & QA frames from run #$runId...")
            val existingJob = state.activeProject.renderJobs.firstOrNull { it.runId == runId }
            val jobId = existingJob?.jobId ?: "manual_$runId"
            val dir = projectStore.getRenderDirectory(jobId)
            val res = gitHubClient.downloadRunArtifact(gh, runId, jobId, dir)
            if (res.isSuccess) {
                val extracted = res.getOrThrow()
                val report = extracted.reportJson?.let { raw ->
                    runCatching { prettyJson.decodeFromString<RenderReport>(raw) }.getOrNull()
                }
                val qaReport = extracted.qaReportJson?.let { raw ->
                    runCatching { prettyJson.decodeFromString<com.forge.studio.domain.model.QaReport>(raw) }.getOrNull()
                }
                val newJob = (existingJob ?: CloudRenderJob(
                    jobId = jobId,
                    projectId = state.activeProject.id,
                    runId = runId,
                    status = CloudRunStatus.COMPLETED_SUCCESS,
                    currentStage = com.forge.studio.domain.model.PipelineStage.DONE
                )).copy(
                    currentStage = com.forge.studio.domain.model.PipelineStage.DONE,
                    localVideoPath = extracted.videoPath,
                    localFramePaths = extracted.framePaths,
                    qaReport = qaReport,
                    report = report,
                    updatedAtMs = System.currentTimeMillis()
                )
                val curr = state.activeProject
                val nextJobs = listOf(newJob) + curr.renderJobs.filterNot { it.jobId == newJob.jobId }
                saveAndUpdateProject(
                    curr.copy(renderJobs = nextJobs, activeVideoPath = extracted.videoPath ?: curr.activeVideoPath)
                )
                showMessage("Artifact downloaded & ready in Studio!")
            } else {
                showMessage("Download failed: ${res.exceptionOrNull()?.message?.take(100)}")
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
                    activeLogContent = res.getOrElse { err -> "Failed fetching logs: ${err.message}" }
                        .takeLast(14_000)
                )
            }
        }
    }

    fun closeLogViewer() {
        _uiState.update { it.copy(activeLogTitle = null, activeLogContent = null) }
    }

    fun cancelRemoteRun(runId: Long) {
        val gh = _uiState.value.engineSettings.toGitHubConfig()
        if (!gh.isConfigured()) return
        viewModelScope.launch {
            gitHubClient.cancelWorkflowRun(gh, runId).onSuccess {
                showMessage("Requested cancellation for run #$runId")
                refreshRemoteRuns()
            }.onFailure { err -> showMessage("Cancel failed: ${err.message}") }
        }
    }

    fun exportActiveVideoToGallery() {
        val proj = _uiState.value.activeProject
        val path = proj.activeVideoPath ?: proj.renderJobs.firstOrNull()?.localVideoPath
        if (path.isNullOrBlank()) {
            showMessage("No rendered video file downloaded yet.")
            return
        }
        viewModelScope.launch {
            val res = MediaExporter.saveVideoToGallery(getApplication(), path, proj.name)
            showMessage(res.getOrElse { "Export failed: ${it.message}" })
        }
    }

    fun createShareVideoIntent(): Intent? {
        val proj = _uiState.value.activeProject
        val path = proj.activeVideoPath ?: proj.renderJobs.firstOrNull()?.localVideoPath ?: return null
        return MediaExporter.createShareIntent(getApplication(), path)
    }

    fun clearConversationHistory() {
        val curr = _uiState.value.activeProject
        val resetMsg = AgentMessage(
            id = UUID.randomUUID().toString().take(8),
            role = MessageRole.SYSTEM_EVENT,
            content = "Agent conversation cleared. Armed skills & workspace preserved."
        )
        saveAndUpdateProject(curr.copy(messages = listOf(resetMsg)))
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
