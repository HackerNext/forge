package com.forge.studio.domain.engine

import com.forge.studio.data.local.RenderStorage
import com.forge.studio.data.remote.github.CloudGitHubClient
import com.forge.studio.data.remote.github.GitHubActionsClient
import com.forge.studio.data.remote.llm.LlmClientFactory
import com.forge.studio.data.remote.llm.LlmToolCall
import com.forge.studio.data.remote.llm.LlmTurnMessage
import com.forge.studio.data.remote.llm.ToolResultItem
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.AiConfig
import com.forge.studio.domain.model.CloudRenderJob
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.ColorGradeSpec
import com.forge.studio.domain.model.ExecutionMode
import com.forge.studio.domain.model.FfmpegPipelineSpec
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.PipelineStage
import com.forge.studio.domain.model.QaReport
import com.forge.studio.domain.model.RenderMode
import com.forge.studio.domain.model.RenderReport
import com.forge.studio.domain.model.StoryboardPlan
import com.forge.studio.domain.model.StoryboardScene
import com.forge.studio.domain.model.SubtitleCue
import com.forge.studio.domain.model.ToolCallRecord
import com.forge.studio.domain.model.ToolCallStatus
import com.forge.studio.domain.model.WorkspaceFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.UnknownHostException
import java.time.Instant
import java.util.UUID

data class AgentRunCallbacks(
    val onProjectUpdated: (ForgeProject) -> Unit,
    val onPhaseChanged: (AgentPhase, String) -> Unit,
    val onNetworkFallbackToCloud: (String) -> Unit = {}
)

class VideoAgentOrchestrator(
    private val gitHubClient: CloudGitHubClient,
    private val llmClientFactory: LlmClientFactory,
    private val projectStore: RenderStorage
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private var approvalDeferred: CompletableDeferred<Boolean>? = null

    fun resolvePendingApproval(approved: Boolean) {
        approvalDeferred?.complete(approved)
    }

    suspend fun runAutonomousPipeline(
        initialProject: ForgeProject,
        userPrompt: String,
        aiConfig: AiConfig,
        gitHubConfig: GitHubConfig,
        callbacks: AgentRunCallbacks,
        directorContextNote: String = "",
        cloudBundleSyncProvider: ((ForgeProject, String, Boolean) -> Pair<Map<String, String>, Map<String, String>>?)? = null
    ): ForgeProject {
        val cleanPrompt = userPrompt.trim()
        var project = initialProject.copy(
            lastPrompt = cleanPrompt.ifBlank { initialProject.lastPrompt }
        )
        val userMsg = AgentMessage(role = MessageRole.USER, content = cleanPrompt)
        project = project.copy(messages = project.messages + userMsg)
        callbacks.onProjectUpdated(project)

        val llmClient = llmClientFactory.create(
            config = aiConfig,
            width = project.aspectRatio.width,
            height = project.aspectRatio.height,
            fps = project.fps,
            durationSec = project.durationSec,
            hasGitHubConfigured = gitHubConfig.isConfigured(),
            isFfmpegOnlyMode = project.renderMode == RenderMode.FFMPEG_ONLY,
            firstAttachmentRepoPath = project.attachments.firstOrNull()?.repoRelativePath
        )

        val systemPrompt = buildSystemPrompt(project, gitHubConfig)
        val conversation = buildInitialConversation(
            priorMessages = initialProject.messages,
            currentPrompt = buildContextualUserPrompt(project, cleanPrompt, directorContextNote)
        )

        var cloudApprovalGrantedForRun = false
        var hasCommittedInRun = false
        var hasLocalTsxEdits = false

        for (turn in 1..MAX_TURNS) {
            callbacks.onPhaseChanged(AgentPhase.THINKING, "Agent turn $turn/$MAX_TURNS · Reasoning...")

            val responseResult = llmClient.completeTurn(systemPrompt, conversation)
            if (responseResult.isFailure) {
                val err = responseResult.exceptionOrNull()
                if (err is CancellationException) throw err

                val errMsg = err?.message ?: "LLM request failed"
                if (isNetworkOrDnsFailure(err) && gitHubConfig.isConfigured()) {
                    val fallbackTopic = cleanPrompt.ifBlank {
                        project.lastPrompt.ifBlank { project.storyboard?.title ?: project.name }
                    }
                    val fallbackNotice = AgentMessage(
                        role = MessageRole.SYSTEM_EVENT,
                        content = "Local AI network/DNS error ($errMsg). Automatically falling back to GitHub Actions (${gitHubConfig.repoSlug()}) for remote Stage A + Stage B Cloud Render."
                    )
                    project = project.copy(messages = project.messages + fallbackNotice)
                    callbacks.onProjectUpdated(project)
                    callbacks.onPhaseChanged(
                        AgentPhase.RENDERING_CLOUD,
                        "Local Gemini unreachable — dispatching prompt to GitHub Actions..."
                    )
                    callbacks.onNetworkFallbackToCloud(fallbackTopic)

                    return executeDirectCloudFallback(
                        project = project,
                        topic = fallbackTopic,
                        gitHubConfig = gitHubConfig,
                        preserveCustomTsx = hasLocalTsxEdits,
                        cloudBundleSyncProvider = cloudBundleSyncProvider,
                        callbacks = callbacks
                    )
                }

                val finalErrMsg = if (isNetworkOrDnsFailure(err) && !gitHubConfig.isConfigured()) {
                    "Local AI network/DNS error ($errMsg). Configure GitHub Token & Username in Engine to enable automatic Cloud Autonomous Render fallback."
                } else {
                    errMsg
                }
                val sysErr = AgentMessage(
                    role = MessageRole.SYSTEM_EVENT,
                    content = "Agent halted: $finalErrMsg"
                )
                project = project.copy(messages = project.messages + sysErr)
                callbacks.onProjectUpdated(project)
                callbacks.onPhaseChanged(AgentPhase.ERROR, finalErrMsg)
                return project
            }

            val llmResp = responseResult.getOrThrow()
            val initialToolRecords = llmResp.toolCalls.map { tc ->
                ToolCallRecord(
                    id = tc.id,
                    toolName = tc.name,
                    inputSummary = summarizeToolInput(tc),
                    status = ToolCallStatus.RUNNING
                )
            }

            var assistantMsg = AgentMessage(
                role = MessageRole.ASSISTANT,
                content = llmResp.text,
                thinking = llmResp.thinking,
                toolCalls = initialToolRecords
            )
            project = project.copy(messages = project.messages + assistantMsg)
            callbacks.onProjectUpdated(project)

            conversation += LlmTurnMessage.Assistant(
                text = llmResp.text,
                thinking = llmResp.thinking,
                toolCalls = llmResp.toolCalls,
                rawGeminiParts = llmResp.rawGeminiParts
            )

            if (llmResp.toolCalls.isEmpty()) {
                callbacks.onPhaseChanged(AgentPhase.COMPLETED, "Autonomous pipeline finished")
                return project
            }

            val toolResults = mutableListOf<ToolResultItem>()
            val updatedRecords = initialToolRecords.toMutableList()

            for (idx in llmResp.toolCalls.indices) {
                val tc = llmResp.toolCalls[idx]
                val isCloudMutation = tc.name in CLOUD_TOOLS

                if (isCloudMutation &&
                    project.executionMode == ExecutionMode.REVIEW &&
                    !cloudApprovalGrantedForRun
                ) {
                    updatedRecords[idx] = updatedRecords[idx].copy(status = ToolCallStatus.AWAITING_APPROVAL)
                    assistantMsg = assistantMsg.copy(toolCalls = updatedRecords.toList())
                    project = replaceLastAssistantMessage(project, assistantMsg)
                    callbacks.onProjectUpdated(project)
                    callbacks.onPhaseChanged(
                        AgentPhase.AWAITING_APPROVAL,
                        "Review code & FFmpeg pipeline before committing & cloud rendering"
                    )

                    val gate = CompletableDeferred<Boolean>()
                    approvalDeferred = gate
                    val approved = gate.await()
                    approvalDeferred = null

                    if (!approved) {
                        updatedRecords[idx] = updatedRecords[idx].copy(
                            status = ToolCallStatus.FAILED,
                            outputSummary = "Cancelled by user during pre-render review."
                        )
                        assistantMsg = assistantMsg.copy(toolCalls = updatedRecords.toList())
                        project = replaceLastAssistantMessage(project, assistantMsg)
                        callbacks.onProjectUpdated(project)
                        callbacks.onPhaseChanged(AgentPhase.IDLE, "Render paused by user for edits")
                        return project
                    }
                    cloudApprovalGrantedForRun = true
                }

                val activePhase = when (tc.name) {
                    "trigger_cloud_render", "commit_workspace_to_github" -> AgentPhase.RENDERING_CLOUD
                    else -> AgentPhase.EXECUTING_TOOL
                }
                callbacks.onPhaseChanged(activePhase, "Running tool: ${tc.name}")

                val startNs = System.nanoTime()
                val execResult = executeSingleTool(
                    project = project,
                    toolCall = tc,
                    gitHubConfig = gitHubConfig,
                    hasCommittedInRun = hasCommittedInRun,
                    cloudBundleSyncProvider = cloudBundleSyncProvider,
                    onCommitted = { hasCommittedInRun = true },
                    onLiveProjectUpdate = { liveProj ->
                        project = liveProj
                        callbacks.onProjectUpdated(project)
                    },
                    onStatusUpdate = { statusMsg ->
                        callbacks.onPhaseChanged(AgentPhase.RENDERING_CLOUD, statusMsg)
                    }
                )
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

                project = execResult.updatedProject
                if (!execResult.isError &&
                    tc.name in setOf("write_file", "edit_file") &&
                    tc.arguments.str("path")?.startsWith("src/") == true
                ) {
                    hasLocalTsxEdits = true
                }
                updatedRecords[idx] = updatedRecords[idx].copy(
                    status = if (execResult.isError) ToolCallStatus.FAILED else ToolCallStatus.SUCCEEDED,
                    outputSummary = execResult.summary,
                    diffPreview = execResult.diffPreview,
                    durationMs = elapsedMs
                )
                assistantMsg = assistantMsg.copy(toolCalls = updatedRecords.toList())
                project = replaceLastAssistantMessage(project, assistantMsg)
                callbacks.onProjectUpdated(project)

                if (execResult.isError && tc.name == "trigger_cloud_render") {
                    callbacks.onPhaseChanged(
                        AgentPhase.SELF_HEALING,
                        "Cloud render failed — feeding diagnostics back to agent to auto-fix..."
                    )
                }

                toolResults += ToolResultItem(
                    toolCallId = tc.id,
                    toolName = tc.name,
                    content = execResult.toolOutputForLlm,
                    isError = execResult.isError
                )
            }

            conversation += LlmTurnMessage.ToolResults(toolResults)
        }

        callbacks.onPhaseChanged(AgentPhase.COMPLETED, "Reached max turns ($MAX_TURNS)")
        return project
    }

    suspend fun dispatchDirectorCloudBundle(
        project: ForgeProject,
        gitHubConfig: GitHubConfig,
        textFiles: Map<String, String>,
        base64Files: Map<String, String>,
        jobId: String,
        topic: String,
        dispatchExtras: Map<String, String> = emptyMap(),
        allKnownRunIds: Set<Long> = emptySet(),
        onProjectUpdated: (ForgeProject) -> Unit,
        onStatus: (String) -> Unit
    ): Result<ForgeProject> = runCatching {
        require(gitHubConfig.isConfigured()) { "Connect GitHub in Settings first." }
        var current = project

        onStatus("Syncing mission bundle, Plan Artifact & active rules...")
        gitHubClient.commitCloudBundleAtomically(
            config = gitHubConfig,
            textFiles = textFiles,
            base64Files = base64Files,
            attachments = current.attachments,
            commitMessage = "forge: dispatch mission ($jobId)"
        ).getOrThrow()

        val outcome = executeCloudRenderAndPoll(
            project = current,
            compositionId = current.compositionId.ifBlank { "Main" },
            gitHubConfig = gitHubConfig,
            presetJobId = jobId,
            topic = topic,
            dispatchExtras = dispatchExtras,
            allKnownRunIds = allKnownRunIds,
            onProjectUpdated = {
                current = it
                onProjectUpdated(it)
            },
            onStatus = onStatus
        )
        current = outcome.first
        val job = outcome.second
        if (job.status == CloudRunStatus.COMPLETED_FAILURE || job.status == CloudRunStatus.CANCELLED) {
            error(job.diagnosticsMessage ?: "Cloud pipeline failed (${job.status}). Inspect run logs.")
        }
        current
    }

    suspend fun dispatchDirectCloudRender(
        project: ForgeProject,
        gitHubConfig: GitHubConfig,
        commitMessage: String = "forge: manual workspace sync & render",
        onProjectUpdated: (ForgeProject) -> Unit,
        onStatus: (String) -> Unit
    ): Result<ForgeProject> = runCatching {
        require(gitHubConfig.isConfigured()) { "Connect a GitHub repository in Engine first." }
        var current = project

        onStatus("Validating Remotion TSX & FFmpeg pipeline...")
        val validation = WorkspaceValidator.validate(current)
        if (!validation.passed) {
            error(validation.formatSummary())
        }

        onStatus("Committing workspace atomically to ${gitHubConfig.repoSlug()}...")
        gitHubClient.commitWorkspaceAtomically(
            config = gitHubConfig,
            workspaceFiles = current.files,
            attachments = current.attachments,
            commitMessage = commitMessage
        ).getOrThrow()

        val outcome = executeCloudRenderAndPoll(
            project = current,
            compositionId = current.compositionId,
            gitHubConfig = gitHubConfig,
            topic = current.lastPrompt.ifBlank { current.storyboard?.title ?: current.name },
            onProjectUpdated = {
                current = it
                onProjectUpdated(it)
            },
            onStatus = onStatus
        )
        current = outcome.first
        val job = outcome.second
        if (job.status == CloudRunStatus.COMPLETED_FAILURE) {
            error(job.diagnosticsMessage ?: "Cloud render job failed. Inspect run logs in Engine.")
        }
        current
    }

    private suspend fun executeDirectCloudFallback(
        project: ForgeProject,
        topic: String,
        gitHubConfig: GitHubConfig,
        preserveCustomTsx: Boolean,
        cloudBundleSyncProvider: ((ForgeProject, String, Boolean) -> Pair<Map<String, String>, Map<String, String>>?)?,
        callbacks: AgentRunCallbacks
    ): ForgeProject {
        var current = project
        val jobId = "fg_${System.currentTimeMillis().toString().takeLast(7)}_${UUID.randomUUID().toString().take(4)}"

        val bundle = cloudBundleSyncProvider?.invoke(current, jobId, preserveCustomTsx)
        val commitRes = if (bundle != null) {
            gitHubClient.commitCloudBundleAtomically(
                config = gitHubConfig,
                textFiles = bundle.first,
                base64Files = bundle.second,
                attachments = current.attachments,
                commitMessage = "forge: cloud direct-launch fallback ($jobId)"
            )
        } else {
            gitHubClient.commitWorkspaceAtomically(
                config = gitHubConfig,
                workspaceFiles = current.files,
                attachments = current.attachments,
                commitMessage = "forge: cloud direct-launch fallback ($jobId)"
            )
        }

        if (commitRes.isFailure) {
            val commitErr = commitRes.exceptionOrNull()
            if (commitErr is CancellationException) throw commitErr
            val msg = "Cloud fallback commit failed: ${commitErr?.message ?: "Unknown GitHub error"}"
            current = current.copy(
                messages = current.messages + AgentMessage(role = MessageRole.SYSTEM_EVENT, content = msg)
            )
            callbacks.onProjectUpdated(current)
            callbacks.onPhaseChanged(AgentPhase.ERROR, msg)
            return current
        }

        val (updatedProj, finalJob) = executeCloudRenderAndPoll(
            project = current,
            compositionId = current.compositionId,
            gitHubConfig = gitHubConfig,
            presetJobId = jobId,
            topic = topic,
            onProjectUpdated = { liveProj ->
                current = liveProj
                callbacks.onProjectUpdated(liveProj)
            },
            onStatus = { statusMsg ->
                callbacks.onPhaseChanged(AgentPhase.RENDERING_CLOUD, statusMsg)
            }
        )
        current = updatedProj

        return if (finalJob.status == CloudRunStatus.COMPLETED_SUCCESS) {
            val summary = finalJob.report?.let { r ->
                "Cloud Autonomous Render complete! Rendered ${r.outputFile} (${r.width}x${r.height}, ${String.format("%.1f", r.durationSec)}s, ${r.fileSizeBytes / 1024} KB, ${r.framesExtracted} QA keyframes)."
            } ?: "Cloud Autonomous Render completed and downloaded to Studio."
            current = current.copy(
                messages = current.messages + AgentMessage(role = MessageRole.ASSISTANT, content = summary)
            )
            callbacks.onProjectUpdated(current)
            callbacks.onPhaseChanged(AgentPhase.COMPLETED, "Cloud Autonomous Render finished! forge_final.mp4 loaded.")
            current
        } else {
            val diag = finalJob.diagnosticsMessage ?: "Cloud pipeline ended with status ${finalJob.status}."
            val failMsg = AgentMessage(
                role = MessageRole.SYSTEM_EVENT,
                content = "Cloud Autonomous Render failed: $diag"
            )
            current = current.copy(messages = current.messages + failMsg)
            callbacks.onProjectUpdated(current)
            callbacks.onPhaseChanged(AgentPhase.ERROR, diag)
            current
        }
    }

    private data class ToolExecOutput(
        val updatedProject: ForgeProject,
        val toolOutputForLlm: String,
        val summary: String,
        val diffPreview: String? = null,
        val isError: Boolean = false
    )

    private suspend fun executeSingleTool(
        project: ForgeProject,
        toolCall: LlmToolCall,
        gitHubConfig: GitHubConfig,
        hasCommittedInRun: Boolean = false,
        cloudBundleSyncProvider: ((ForgeProject, String, Boolean) -> Pair<Map<String, String>, Map<String, String>>?)? = null,
        onCommitted: () -> Unit = {},
        onLiveProjectUpdate: (ForgeProject) -> Unit,
        onStatusUpdate: (String) -> Unit
    ): ToolExecOutput {
        val args = toolCall.arguments
        return when (toolCall.name) {
            "inspect_workspace" -> {
                val filesList = project.files.joinToString("\n") {
                    "- ${it.path} (${it.content.lines().size} lines)"
                }
                val assetsList = if (project.attachments.isEmpty()) {
                    "None"
                } else {
                    project.attachments.joinToString("\n") {
                        "- ${it.repoRelativePath} (${it.kind}, ${it.sizeBytes / 1024} KB)"
                    }
                }
                val info = """
                    |Project: ${project.name}
                    |Target: ${project.aspectRatio.width}x${project.aspectRatio.height} (${project.aspectRatio.label}) @ ${project.fps}fps, ${project.durationSec}s (${project.fps * project.durationSec} frames)
                    |RenderMode: ${project.renderMode.cliValue}, Codec: ${project.codec.cliValue}, CompositionId: ${project.compositionId}
                    |GitHubConnected: ${gitHubConfig.isConfigured()} (${gitHubConfig.repoSlug()})
                    |Files:
                    |$filesList
                    |Attachments:
                    |$assetsList
                """.trimMargin()
                ToolExecOutput(
                    updatedProject = project,
                    toolOutputForLlm = info,
                    summary = "${project.files.size} workspace files, ${project.attachments.size} attached clips"
                )
            }

            "read_file" -> {
                val path = args.str("path").orEmpty()
                val file = project.findFile(path)
                if (file == null) {
                    ToolExecOutput(
                        updatedProject = project,
                        toolOutputForLlm = "Error: File '$path' does not exist in workspace.",
                        summary = "Missing file: $path",
                        isError = true
                    )
                } else {
                    val numbered = file.content.lines().mapIndexed { idx, line ->
                        "${idx + 1}: $line"
                    }.joinToString("\n")
                    ToolExecOutput(
                        updatedProject = project,
                        toolOutputForLlm = numbered,
                        summary = "Read $path (${file.content.lines().size} lines)"
                    )
                }
            }

            "write_file" -> {
                val path = args.str("path").orEmpty()
                val content = args.str("content").orEmpty()
                if (path.isBlank()) {
                    return ToolExecOutput(project, "Error: 'path' is required.", "Invalid path", isError = true)
                }
                val existing = project.findFile(path)
                val diff = DiffGenerator.unifiedDiff(path, existing?.content, content)
                val newFile = WorkspaceFile(path = path, content = content, lastDiff = diff)
                val nextFiles = project.files.filterNot { it.path == path } + newFile
                var updated = project.copy(files = nextFiles.sortedBy { it.path })

                if (path == "ffmpeg/pipeline.json") {
                    runCatching { json.decodeFromString<FfmpegPipelineSpec>(content) }
                        .onSuccess { updated = updated.copy(ffmpegPipeline = it) }
                }

                ToolExecOutput(
                    updatedProject = updated,
                    toolOutputForLlm = "Wrote $path (${content.lines().size} lines).\n$diff",
                    summary = if (existing == null) "Created $path" else "Updated $path",
                    diffPreview = diff
                )
            }

            "edit_file" -> {
                val path = args.str("path").orEmpty()
                val target = args.str("target").orEmpty()
                val replacement = args.str("replacement").orEmpty()
                val existing = project.findFile(path)
                if (existing == null) {
                    return ToolExecOutput(
                        project,
                        "Error: File '$path' not found.",
                        "File not found: $path",
                        isError = true
                    )
                }
                if (target.isBlank() || !existing.content.contains(target)) {
                    return ToolExecOutput(
                        project,
                        "Error: Target snippet not found in '$path'. Use read_file first.",
                        "Target mismatch in $path",
                        isError = true
                    )
                }
                val updatedContent = existing.content.replaceFirst(target, replacement)
                val diff = DiffGenerator.unifiedDiff(path, existing.content, updatedContent)
                val updatedFile = existing.copy(
                    content = updatedContent,
                    lastModifiedMs = System.currentTimeMillis(),
                    lastDiff = diff
                )
                val nextFiles = project.files.map { if (it.path == path) updatedFile else it }
                var updated = project.copy(files = nextFiles)
                if (path == "ffmpeg/pipeline.json") {
                    runCatching { json.decodeFromString<FfmpegPipelineSpec>(updatedContent) }
                        .onSuccess { updated = updated.copy(ffmpegPipeline = it) }
                }
                ToolExecOutput(
                    updatedProject = updated,
                    toolOutputForLlm = "Edited $path successfully.\n$diff",
                    summary = "Patched $path",
                    diffPreview = diff
                )
            }

            "plan_storyboard" -> {
                val title = args.str("title") ?: project.name
                val compId = args.str("compositionId") ?: project.compositionId
                val audioMood = args.str("audioMood") ?: "Modern electronic pulse"
                val scenesArr = args["scenes"] as? JsonArray ?: JsonArray(emptyList())
                val scenes = scenesArr.mapIndexed { idx, el ->
                    val obj = el.jsonObject
                    StoryboardScene(
                        title = obj.str("title") ?: "Scene ${idx + 1}",
                        headline = obj.str("headline") ?: "SCENE ${idx + 1}",
                        subheadline = obj.str("subheadline").orEmpty(),
                        startFrame = obj["startFrame"]?.jsonPrimitive?.intOrNull ?: (idx * 90),
                        endFrame = obj["endFrame"]?.jsonPrimitive?.intOrNull ?: ((idx + 1) * 90),
                        transition = obj.str("transition") ?: "spring-slide",
                        accentHex = obj.str("accentHex") ?: "#FF6B35",
                        backgroundHex = obj.str("backgroundHex") ?: "#0A0B0F"
                    )
                }
                val totalFrames = (scenes.maxOfOrNull { it.endFrame } ?: (project.fps * project.durationSec))
                    .coerceAtLeast(30)
                val plan = StoryboardPlan(
                    title = title,
                    compositionId = compId,
                    fps = project.fps,
                    width = project.aspectRatio.width,
                    height = project.aspectRatio.height,
                    totalFrames = totalFrames,
                    scenes = scenes,
                    audioMood = audioMood
                )
                val updated = project.copy(
                    compositionId = compId,
                    storyboard = plan
                )
                ToolExecOutput(
                    updatedProject = updated,
                    toolOutputForLlm = "Published storyboard '$title' with ${scenes.size} scenes ($totalFrames frames).",
                    summary = "Planned ${scenes.size} scenes ($totalFrames frames)"
                )
            }

            "update_ffmpeg_pipeline" -> {
                val existing = project.ffmpegPipeline
                val subtitlesArr = args["subtitles"] as? JsonArray
                val parsedSubs = subtitlesArr?.map { el ->
                    val obj = el.jsonObject
                    SubtitleCue(
                        startSec = obj["startSec"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: 0f,
                        endSec = obj["endSec"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: 2f,
                        text = obj.str("text").orEmpty()
                    )
                } ?: existing.subtitles

                val nextSpec = FfmpegPipelineSpec(
                    inputAssetPath = args.str("inputAssetPath") ?: existing.inputAssetPath,
                    trimStartSec = args["trimStartSec"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: existing.trimStartSec,
                    trimEndSec = args["trimEndSec"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: existing.trimEndSec,
                    speedFactor = args["speedFactor"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: existing.speedFactor,
                    normalizeAudio = args["normalizeAudio"]?.jsonPrimitive?.booleanOrNull ?: existing.normalizeAudio,
                    fadeInSec = args["fadeInSec"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: existing.fadeInSec,
                    fadeOutSec = args["fadeOutSec"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: existing.fadeOutSec,
                    colorGrade = ColorGradeSpec(
                        brightness = args["brightness"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: existing.colorGrade.brightness,
                        contrast = args["contrast"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: existing.colorGrade.contrast,
                        saturation = args["saturation"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: existing.colorGrade.saturation,
                        vignette = args["vignette"]?.jsonPrimitive?.booleanOrNull ?: existing.colorGrade.vignette
                    ),
                    subtitles = parsedSubs
                )
                val serialized = json.encodeToString(nextSpec)
                val oldFile = project.findFile("ffmpeg/pipeline.json")
                val diff = DiffGenerator.unifiedDiff("ffmpeg/pipeline.json", oldFile?.content, serialized)
                val newFile = WorkspaceFile("ffmpeg/pipeline.json", serialized, lastDiff = diff)
                val nextFiles = project.files.filterNot { it.path == "ffmpeg/pipeline.json" } + newFile
                val updated = project.copy(
                    ffmpegPipeline = nextSpec,
                    files = nextFiles.sortedBy { it.path }
                )
                ToolExecOutput(
                    updatedProject = updated,
                    toolOutputForLlm = "Updated ffmpeg/pipeline.json.\n$diff",
                    summary = "Updated FFmpeg filtergraph (${parsedSubs.size} captions, ${nextSpec.speedFactor}x speed)",
                    diffPreview = diff
                )
            }

            "run_static_check" -> {
                val report = WorkspaceValidator.validate(project)
                ToolExecOutput(
                    updatedProject = project,
                    toolOutputForLlm = report.formatSummary(),
                    summary = if (report.passed) "Static check passed" else "${report.issues.size} validation issue(s)",
                    isError = !report.passed
                )
            }

            "commit_workspace_to_github" -> {
                if (!gitHubConfig.isConfigured()) {
                    return ToolExecOutput(
                        project,
                        "GitHub repository is not configured. Ask the user to add GitHub PAT + owner/repo in Engine.",
                        "GitHub not configured",
                        isError = true
                    )
                }
                val msg = args.str("commitMessage") ?: "forge: autonomous video update"
                val runJobId = "fg_${System.currentTimeMillis().toString().takeLast(7)}_${UUID.randomUUID().toString().take(4)}"
                val bundle = cloudBundleSyncProvider?.invoke(project, runJobId, true)
                val commitRes = if (bundle != null) {
                    gitHubClient.commitCloudBundleAtomically(
                        config = gitHubConfig,
                        textFiles = bundle.first,
                        base64Files = bundle.second,
                        attachments = project.attachments,
                        commitMessage = msg
                    )
                } else {
                    gitHubClient.commitWorkspaceAtomically(
                        config = gitHubConfig,
                        workspaceFiles = project.files,
                        attachments = project.attachments,
                        commitMessage = msg
                    )
                }
                if (commitRes.isFailure) {
                    val err = commitRes.exceptionOrNull()?.message ?: "Commit failed"
                    ToolExecOutput(project, "GitHub commit error: $err", "Commit failed", isError = true)
                } else {
                    onCommitted()
                    val sha = commitRes.getOrThrow()
                    ToolExecOutput(
                        updatedProject = project,
                        toolOutputForLlm = "Committed ${project.files.size} files + ${project.attachments.size} assets (+ job_spec/skills) to ${gitHubConfig.repoSlug()}@${gitHubConfig.branch} (commit ${sha.take(7)}).",
                        summary = "Committed ${sha.take(7)} to ${gitHubConfig.branch}"
                    )
                }
            }

            "trigger_cloud_render" -> {
                if (!gitHubConfig.isConfigured()) {
                    return ToolExecOutput(
                        project,
                        "Cannot dispatch cloud render: GitHub repository is not configured.",
                        "GitHub not configured",
                        isError = true
                    )
                }
                val jobId = "fg_${System.currentTimeMillis().toString().takeLast(7)}_${UUID.randomUUID().toString().take(4)}"
                if (!hasCommittedInRun && cloudBundleSyncProvider != null) {
                    val bundle = cloudBundleSyncProvider.invoke(project, jobId, true)
                    if (bundle != null) {
                        val autoCommitRes = gitHubClient.commitCloudBundleAtomically(
                            config = gitHubConfig,
                            textFiles = bundle.first,
                            base64Files = bundle.second,
                            attachments = project.attachments,
                            commitMessage = "forge: sync prompt & workspace before render ($jobId)"
                        )
                        if (autoCommitRes.isFailure) {
                            val err = autoCommitRes.exceptionOrNull()?.message ?: "Auto-sync commit failed"
                            return ToolExecOutput(project, "GitHub commit error before render: $err", "Sync failed", isError = true)
                        }
                        onCommitted()
                    }
                }
                val compId = args.str("compositionId") ?: project.compositionId
                val resolvedTopic = project.lastPrompt.ifBlank { project.storyboard?.title ?: project.name }
                val (updatedProj, finalJob) = executeCloudRenderAndPoll(
                    project = project,
                    compositionId = compId,
                    gitHubConfig = gitHubConfig,
                    presetJobId = jobId,
                    topic = resolvedTopic,
                    onProjectUpdated = onLiveProjectUpdate,
                    onStatus = onStatusUpdate
                )

                if (finalJob.status == CloudRunStatus.COMPLETED_SUCCESS) {
                    val reportSummary = finalJob.report?.let {
                        "Rendered ${it.outputFile} (${it.width}x${it.height}, ${String.format("%.1f", it.durationSec)}s, ${it.fileSizeBytes / 1024} KB, ${it.framesExtracted} keyframes verified)"
                    } ?: "Cloud render completed and downloaded."
                    ToolExecOutput(
                        updatedProject = updatedProj,
                        toolOutputForLlm = "SUCCESS: $reportSummary. Local video path: ${finalJob.localVideoPath}",
                        summary = reportSummary
                    )
                } else {
                    val diag = finalJob.diagnosticsMessage ?: "Cloud render failed without diagnostics."
                    ToolExecOutput(
                        updatedProject = updatedProj,
                        toolOutputForLlm = "CLOUD RENDER FAILED:\n$diag\nInspect the TypeScript or FFmpeg error above, patch the workspace files, run_static_check, recommit, and retry.",
                        summary = "Cloud render failed — diagnostics captured",
                        isError = true
                    )
                }
            }

            "inspect_render_result" -> {
                val latest = project.renderJobs.firstOrNull()
                if (latest == null) {
                    ToolExecOutput(
                        project,
                        "No cloud render jobs executed yet for this project.",
                        "No render jobs yet"
                    )
                } else {
                    val text = buildString {
                        appendLine("Job ${latest.jobId}: ${latest.status}")
                        latest.report?.let { r ->
                            appendLine("Output: ${r.outputFile} | ${r.width}x${r.height} | ${r.durationSec}s | codec=${r.videoCodec} | audio=${r.hasAudio} | frames=${r.framesExtracted}")
                        }
                        latest.diagnosticsMessage?.let {
                            appendLine("Diagnostics: ${it.take(1500)}")
                        }
                    }.trim()
                    ToolExecOutput(
                        updatedProject = project,
                        toolOutputForLlm = text,
                        summary = "Inspected job ${latest.jobId} (${latest.status})"
                    )
                }
            }

            else -> ToolExecOutput(
                updatedProject = project,
                toolOutputForLlm = "Unknown tool '${toolCall.name}'.",
                summary = "Unknown tool: ${toolCall.name}",
                isError = true
            )
        }
    }

    private suspend fun executeCloudRenderAndPoll(
        project: ForgeProject,
        compositionId: String,
        gitHubConfig: GitHubConfig,
        presetJobId: String? = null,
        topic: String = "",
        dispatchExtras: Map<String, String> = emptyMap(),
        allKnownRunIds: Set<Long> = emptySet(),
        onProjectUpdated: (ForgeProject) -> Unit,
        onStatus: (String) -> Unit
    ): Pair<ForgeProject, CloudRenderJob> {
        val jobId = presetJobId
            ?: "fg_${System.currentTimeMillis().toString().takeLast(7)}_${UUID.randomUUID().toString().take(4)}"
        var current = project
        var job = CloudRenderJob(
            jobId = jobId,
            projectId = project.id,
            status = CloudRunStatus.QUEUED,
            currentStage = PipelineStage.PLANNING,
            directorMode = project.directorMode,
            topic = topic,
            voiceId = project.voiceId,
            compositionId = compositionId,
            renderMode = project.renderMode,
            renderStack = project.renderStack,
            codec = project.codec,
            crf = project.crf,
            fps = project.fps,
            width = project.aspectRatio.width,
            height = project.aspectRatio.height
        )
        current = upsertJob(current, job)
        onProjectUpdated(current)

        val resolvedPrompt = topic.trim()
            .ifBlank { ProjectLifecycle.resolveMissionTopic(project) }
            .ifBlank { project.name }
        val dispatchInputs = linkedMapOf(
            "job_id" to jobId,
            "workspace_dir" to gitHubConfig.workspaceDir.trim('/'),
            "composition_id" to compositionId,
            "render_mode" to project.renderMode.cliValue,
            "stack_mode" to project.renderStack.cliValue,
            "execution_mode" to project.executionMode.cliValue,
            "reference_url" to project.referenceUrl.trim(),
            "model_id" to project.selectedGeminiModelId,
            "codec" to project.codec.cliValue,
            "crf" to project.crf.toString(),
            "fps" to project.fps.toString(),
            "width" to project.aspectRatio.width.toString(),
            "height" to project.aspectRatio.height.toString(),
            "aspect_ratio" to project.aspectRatio.label,
            "prompt" to resolvedPrompt,
            "duration_sec" to project.durationSec.toString()
        ).apply {
            putAll(dispatchExtras)
        }

        val dispatchTimeMs = System.currentTimeMillis()
        onStatus("Dispatching ${gitHubConfig.workflowFile} (job $jobId)...")
        val dispatchRes = gitHubClient.triggerWorkflowDispatch(gitHubConfig, dispatchInputs)
        if (dispatchRes.isFailure) {
            job = job.copy(
                status = CloudRunStatus.COMPLETED_FAILURE,
                localVideoPath = null,
                diagnosticsMessage = dispatchRes.exceptionOrNull()?.message
            )
            current = upsertJob(current.copy(activeVideoPath = null), job)
            onProjectUpdated(current)
            return current to job
        }

        // Wait briefly for GitHub to register the workflow run
        val knownRunIds = project.renderJobs.mapNotNull { it.runId }.toSet() + allKnownRunIds
        var matchedRunId: Long? = null
        for (attempt in 1..15) {
            delay(3000)
            onStatus("Waiting for GitHub Actions runner assignment ($attempt/15)...")
            val runs = gitHubClient.listWorkflowRuns(gitHubConfig, perPage = 12).getOrDefault(emptyList())
            val freshRuns = runs.filter { run ->
                val createdMs = runCatching { Instant.parse(run.createdAt).toEpochMilli() }.getOrDefault(0L)
                run.id !in knownRunIds && createdMs >= dispatchTimeMs - 10_000L
            }
            val candidate = freshRuns.firstOrNull {
                it.displayTitle?.contains(jobId, ignoreCase = true) == true
            } ?: freshRuns.firstOrNull()
            if (candidate != null) {
                matchedRunId = candidate.id
                job = job.copy(
                    runId = candidate.id,
                    htmlUrl = candidate.htmlUrl,
                    status = GitHubActionsClient.mapRunStatus(candidate.status, candidate.conclusion),
                    updatedAtMs = System.currentTimeMillis()
                )
                current = upsertJob(current, job)
                onProjectUpdated(current)
                break
            }
        }

        if (matchedRunId == null) {
            job = job.copy(
                status = CloudRunStatus.COMPLETED_FAILURE,
                localVideoPath = null,
                diagnosticsMessage = "Timed out locating dispatched GitHub Actions run. Check Actions tab in ${gitHubConfig.repoSlug()}."
            )
            current = upsertJob(current.copy(activeVideoPath = null), job)
            onProjectUpdated(current)
            return current to job
        }

        // Poll run & steps until completion (up to ~18 minutes)
        for (pollIdx in 1..270) {
            val runs = gitHubClient.listWorkflowRuns(gitHubConfig, perPage = 15).getOrDefault(emptyList())
            val run = runs.firstOrNull { it.id == matchedRunId }
            val steps = gitHubClient.getRunJobs(gitHubConfig, matchedRunId).getOrDefault(job.steps)

            if (run != null) {
                val mappedStatus = GitHubActionsClient.mapRunStatus(run.status, run.conclusion)
                val activeStep = steps.firstOrNull { it.status == "in_progress" }?.name
                    ?: steps.lastOrNull { it.status == "completed" }?.name
                    ?: run.status
                val activeStage = PipelineStage.fromStepName(activeStep, mappedStatus)
                onStatus("Cloud Render ($jobId): ${activeStage.label} · $activeStep")

                job = job.copy(
                    status = mappedStatus,
                    currentStage = activeStage,
                    steps = steps,
                    htmlUrl = run.htmlUrl,
                    updatedAtMs = System.currentTimeMillis()
                )
                current = upsertJob(current, job)
                onProjectUpdated(current)

                if (mappedStatus == CloudRunStatus.COMPLETED_SUCCESS ||
                    mappedStatus == CloudRunStatus.COMPLETED_FAILURE ||
                    mappedStatus == CloudRunStatus.CANCELLED
                ) {
                    break
                }
            }
            delay(4000)
        }

        // Download artifact (even on failure, so diagnostics.json / logs are retrieved!)
        onStatus("Downloading cloud render artifact & verification frames...")
        val renderDir = projectStore.getRenderDirectory(
            missionId = current.id,
            runId = matchedRunId,
            jobId = jobId
        )
        val artifactRes = gitHubClient.downloadRunArtifact(gitHubConfig, matchedRunId, jobId, renderDir)

        if (artifactRes.isSuccess) {
            val extracted = artifactRes.getOrThrow()
            val parsedReport = extracted.reportJson?.let { raw ->
                runCatching { json.decodeFromString<RenderReport>(raw) }.getOrNull()
            }
            val parsedQa = extracted.qaReportJson?.let { raw ->
                runCatching { json.decodeFromString<QaReport>(raw) }.getOrNull()
            }
            val diagText = extracted.diagnosticsJson
                ?: extracted.logs.entries.joinToString("\n") { "=== ${it.key} ===\n${it.value.takeLast(3000)}" }
                    .ifBlank { null }

            val isSuccess = job.status == CloudRunStatus.COMPLETED_SUCCESS
            val scopedVideo = if (isSuccess) extracted.videoPath else null

            job = job.copy(
                currentStage = if (isSuccess) PipelineStage.DONE else job.currentStage,
                localVideoPath = scopedVideo,
                localFramePaths = extracted.framePaths,
                qaReport = parsedQa,
                report = parsedReport,
                diagnosticsMessage = if (!isSuccess) diagText else null,
                updatedAtMs = System.currentTimeMillis()
            )
            current = if (isSuccess && scopedVideo != null) {
                current.copy(activeVideoPath = scopedVideo)
            } else {
                current.copy(activeVideoPath = null)
            }
        } else if (job.status != CloudRunStatus.COMPLETED_SUCCESS) {
            val logTail = gitHubClient.getRunPrimaryJobLogs(gitHubConfig, matchedRunId)
                .getOrNull()?.takeLast(3500)
                ?: artifactRes.exceptionOrNull()?.message
            job = job.copy(
                localVideoPath = null,
                diagnosticsMessage = logTail
            )
            current = current.copy(activeVideoPath = null)
        }

        current = upsertJob(current, job)
        onProjectUpdated(current)
        return current to job
    }

    private fun upsertJob(project: ForgeProject, job: CloudRenderJob): ForgeProject {
        val nextJobs = listOf(job) + project.renderJobs.filterNot { it.jobId == job.jobId }
        return project.copy(renderJobs = nextJobs)
    }

    private fun replaceLastAssistantMessage(project: ForgeProject, msg: AgentMessage): ForgeProject {
        val idx = project.messages.indexOfLast { it.id == msg.id }
        if (idx < 0) return project
        val mutable = project.messages.toMutableList()
        mutable[idx] = msg
        return project.copy(messages = mutable)
    }

    private fun buildSystemPrompt(project: ForgeProject, gitHubConfig: GitHubConfig): String = """
You are Forge, an autonomous AI video engineering agent running natively on Android, modeled after Claude Code and Antigravity.
You create and edit videos using Remotion (React + TypeScript) and FFmpeg, executed in the cloud via GitHub Actions.

Workflow rules:
1. Inspect workspace files first if unsure of current code (`inspect_workspace` / `read_file`).
2. Plan a concise multi-scene storyboard (`plan_storyboard`) early so the user sees live visual timeline previews immediately.
3. Write clean, strictly typed Remotion v4 TSX (`src/Root.tsx`, `src/MainVideo.tsx`, or modular `src/scenes/*.tsx`).
   - Use ONLY browser-safe Remotion APIs (`AbsoluteFill`, `Sequence`, `Series`, `useCurrentFrame`, `useVideoConfig`, `spring`, `interpolate`, `Img`, `OffthreadVideo`, `Video`, `Audio`, `staticFile`).
   - Never import Node-only modules (`fs`, `child_process`, `path`) inside `src/`.
   - Ensure `src/Root.tsx` registers `<Composition id="${project.compositionId}" ... durationInFrames={...} fps={${project.fps}} width={${project.aspectRatio.width}} height={${project.aspectRatio.height}} />`.
4. Configure post-processing or clip edits via `update_ffmpeg_pipeline` (trimming, speed ramping, color grading, fade in/out, loudnorm, SRT burned-in captions).
5. Always run `run_static_check` after editing files and fix any errors before committing.
6. ${if (gitHubConfig.isConfigured()) "GitHub is connected (${gitHubConfig.repoSlug()}). Call `commit_workspace_to_github`, then `trigger_cloud_render`, then `inspect_render_result`. If `trigger_cloud_render` returns TypeScript/Remotion/FFmpeg diagnostics, diagnose the root cause, fix the file, re-validate, recommit, and re-render." else "GitHub is NOT connected yet. Do NOT fail; complete steps 1-5 cleanly and inform the user they can connect GitHub in Engine to execute the cloud render."}
""".trimIndent()

    private fun buildInitialConversation(
        priorMessages: List<AgentMessage>,
        currentPrompt: String
    ): MutableList<LlmTurnMessage> {
        val turns = mutableListOf<LlmTurnMessage>()
        val recent = priorMessages
            .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
            .filter { it.content.isNotBlank() }
            .takeLast(6)

        recent.forEach { msg ->
            when (msg.role) {
                MessageRole.USER -> {
                    val last = turns.lastOrNull()
                    if (last is LlmTurnMessage.User) {
                        turns[turns.lastIndex] = LlmTurnMessage.User("${last.text}\n${msg.content}")
                    } else {
                        turns += LlmTurnMessage.User(msg.content)
                    }
                }
                MessageRole.ASSISTANT -> {
                    // Gemini requires user/model alternation starting with a user turn.
                    if (turns.isNotEmpty()) {
                        val last = turns.lastOrNull()
                        if (last is LlmTurnMessage.Assistant) {
                            turns[turns.lastIndex] = last.copy(text = "${last.text}\n${msg.content}")
                        } else {
                            turns += LlmTurnMessage.Assistant(text = msg.content)
                        }
                    }
                }
                MessageRole.SYSTEM_EVENT -> Unit
            }
        }

        val last = turns.lastOrNull()
        if (last is LlmTurnMessage.User) {
            turns[turns.lastIndex] = LlmTurnMessage.User("${last.text}\n\n$currentPrompt")
        } else {
            turns += LlmTurnMessage.User(currentPrompt)
        }
        return turns
    }

    private fun buildContextualUserPrompt(
        project: ForgeProject,
        prompt: String,
        directorContextNote: String = ""
    ): String {
        val attached = if (project.attachments.isEmpty()) {
            "No local media files attached."
        } else {
            "Attached media assets (accessible via repo path): " +
                project.attachments.joinToString { "${it.displayName} -> ${it.repoRelativePath} (${it.kind})" }
        }
        val contextSection = if (directorContextNote.isNotBlank()) "\n$directorContextNote" else ""
        return """
            |User request: $prompt$contextSection
            |
            |Target spec: ${project.aspectRatio.width}x${project.aspectRatio.height} (${project.aspectRatio.label}), ${project.fps}fps, ${project.durationSec}s, mode=${project.renderMode.cliValue}, codec=${project.codec.cliValue}.
            |$attached
        """.trimMargin()
    }

    private fun summarizeToolInput(tc: LlmToolCall): String {
        val args = tc.arguments
        return when (tc.name) {
            "read_file", "write_file", "edit_file" -> args.str("path") ?: tc.name
            "plan_storyboard" -> {
                val count = (args["scenes"] as? JsonArray)?.size ?: 0
                "${args.str("title") ?: "Storyboard"} ($count scenes)"
            }
            "commit_workspace_to_github" -> args.str("commitMessage") ?: "Commit workspace"
            "trigger_cloud_render" -> "Composition: ${args.str("compositionId") ?: "Main"}"
            else -> tc.name
        }
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    companion object {
        private const val MAX_TURNS = 14
        private val CLOUD_TOOLS = setOf("commit_workspace_to_github", "trigger_cloud_render")

        fun isNetworkOrDnsFailure(throwable: Throwable?): Boolean {
            var current = throwable
            var depth = 0
            while (current != null && depth < 12) {
                if (current is UnknownHostException || current is IOException) {
                    return true
                }
                current = current.cause
                depth++
            }
            val msg = throwable?.message.orEmpty()
            return msg.contains("UnknownHostException", ignoreCase = true) ||
                msg.contains("Unable to resolve host", ignoreCase = true)
        }
    }
}
