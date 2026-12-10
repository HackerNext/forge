package com.forge.studio

import com.forge.studio.data.local.RenderStorage
import com.forge.studio.data.remote.github.CloudGitHubClient
import com.forge.studio.data.remote.github.ExtractedArtifactResult
import com.forge.studio.data.remote.github.GitHubWorkflowRun
import com.forge.studio.data.remote.llm.LlmClient
import com.forge.studio.data.remote.llm.LlmClientFactory
import com.forge.studio.data.remote.llm.LlmResponse
import com.forge.studio.data.remote.llm.LlmTurnMessage
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.AgentRunCallbacks
import com.forge.studio.domain.engine.VideoAgentOrchestrator
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.AiConfig
import com.forge.studio.domain.model.CloudJobStep
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.LlmProvider
import com.forge.studio.domain.model.MediaAttachment
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.WorkspaceFile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.nio.file.Files
import java.time.Instant

class VideoAgentOrchestratorFallbackTest {

    private class FailingLlmClient(private val error: Throwable) : LlmClient {
        override suspend fun completeTurn(
            systemPrompt: String,
            history: List<LlmTurnMessage>
        ): Result<LlmResponse> = Result.failure(error)
    }

    private class FakeLlmClientFactory(private val client: LlmClient) : LlmClientFactory() {
        override fun create(
            config: AiConfig,
            width: Int,
            height: Int,
            fps: Int,
            durationSec: Int,
            hasGitHubConfigured: Boolean,
            isFfmpegOnlyMode: Boolean,
            firstAttachmentRepoPath: String?
        ): LlmClient = client
    }

    private class FakeCloudGitHubClient : CloudGitHubClient {
        val committedBundles = mutableListOf<Map<String, String>>()
        val dispatchedInputs = mutableListOf<Map<String, String>>()

        override suspend fun commitCloudBundleAtomically(
            config: GitHubConfig,
            textFiles: Map<String, String>,
            base64Files: Map<String, String>,
            attachments: List<MediaAttachment>,
            commitMessage: String
        ): Result<String> {
            committedBundles += textFiles
            return Result.success("abc1234deadbeef")
        }

        override suspend fun commitWorkspaceAtomically(
            config: GitHubConfig,
            workspaceFiles: List<WorkspaceFile>,
            attachments: List<MediaAttachment>,
            commitMessage: String
        ): Result<String> {
            committedBundles += workspaceFiles.associate { it.path to it.content }
            return Result.success("abc1234deadbeef")
        }

        override suspend fun triggerWorkflowDispatch(
            config: GitHubConfig,
            inputs: Map<String, String>
        ): Result<Unit> {
            dispatchedInputs += inputs
            return Result.success(Unit)
        }

        override suspend fun listWorkflowRuns(
            config: GitHubConfig,
            perPage: Int
        ): Result<List<GitHubWorkflowRun>> {
            val now = Instant.now().toString()
            return Result.success(
                listOf(
                    GitHubWorkflowRun(
                        id = 9001L,
                        status = "completed",
                        conclusion = "success",
                        htmlUrl = "https://github.com/forge-user/forge-render-engine/actions/runs/9001",
                        createdAt = now,
                        updatedAt = now
                    )
                )
            )
        }

        override suspend fun getRunJobs(config: GitHubConfig, runId: Long): Result<List<CloudJobStep>> {
            return Result.success(
                listOf(
                    CloudJobStep(name = "Step 5: Self-Verification QA Loop", status = "completed", conclusion = "success", number = 1)
                )
            )
        }

        override suspend fun downloadRunArtifact(
            config: GitHubConfig,
            runId: Long,
            jobId: String,
            destDir: File
        ): Result<ExtractedArtifactResult> {
            val videoFile = File(destDir, "final_reel.mp4").apply { writeText("mp4") }
            return Result.success(
                ExtractedArtifactResult(
                    videoPath = videoFile.absolutePath,
                    framePaths = emptyList(),
                    qaReportJson = """{"framesInspected":[],"needsFix":false,"verdict":"Clean render","patchApplied":false}""",
                    storyboardJson = null,
                    reportJson = """{"jobId":"$jobId","status":"completed","stage":"done","outputFile":"final_reel.mp4","durationSec":20.0,"width":1080,"height":1920,"videoCodec":"h264","hasAudio":true,"fileSizeBytes":204800,"framesExtracted":3}""",
                    probeJson = null,
                    diagnosticsJson = null,
                    logs = emptyMap()
                )
            )
        }

        override suspend fun getRunPrimaryJobLogs(config: GitHubConfig, runId: Long): Result<String> =
            Result.success("OK")
    }

    private class TempRenderStorage : RenderStorage {
        private val root = Files.createTempDirectory("forge-orchestrator-test").toFile()
        override fun getRenderDirectory(jobId: String): File =
            File(root, jobId).apply { mkdirs() }
    }

    private val configuredGitHub = GitHubConfig(
        token = "ghp_testtoken",
        owner = "forge-user",
        repo = "forge-render-engine"
    )

    private val geminiConfig = AiConfig(
        provider = LlmProvider.GEMINI,
        model = "gemini-3.8-flash",
        geminiApiKey = "AIzaTestKey"
    )

    @Test
    fun `UnknownHostException triggers automatic cloud direct-launch fallback without halting`() = runTest {
        val fakeGitHub = FakeCloudGitHubClient()
        val orchestrator = VideoAgentOrchestrator(
            gitHubClient = fakeGitHub,
            llmClientFactory = FakeLlmClientFactory(
                FailingLlmClient(UnknownHostException("""Unable to resolve host "generativelanguage.googleapis.com""""))
            ),
            projectStore = TempRenderStorage()
        )

        val starter = CloudEngineTemplates.createStarterProject("Quantum Launch")
        val prompt = "Explain why Remotion + FFmpeg beats manual editing in 20s"
        val observedPhases = mutableListOf<AgentPhase>()
        val fallbackPrompts = mutableListOf<String>()
        var observedPreserveCustomTsx: Boolean? = null

        val result = orchestrator.runAutonomousPipeline(
            initialProject = starter,
            userPrompt = prompt,
            aiConfig = geminiConfig,
            gitHubConfig = configuredGitHub,
            cloudBundleSyncProvider = { proj, jobId, preserveCustomTsx ->
                observedPreserveCustomTsx = preserveCustomTsx
                mapOf(
                    "remotion-engine/job_spec.json" to """{"job_id":"$jobId","prompt":"${proj.lastPrompt}","title":"${proj.name}","preserve_custom_tsx":$preserveCustomTsx}"""
                ) to emptyMap()
            },
            callbacks = AgentRunCallbacks(
                onProjectUpdated = {},
                onPhaseChanged = { phase, _ -> observedPhases += phase },
                onNetworkFallbackToCloud = { fallbackPrompts += it }
            )
        )

        assertEquals(false, observedPreserveCustomTsx)
        assertEquals(listOf(prompt), fallbackPrompts)
        assertEquals(1, fakeGitHub.committedBundles.size)
        assertEquals(1, fakeGitHub.dispatchedInputs.size)
        assertEquals(prompt, fakeGitHub.dispatchedInputs.first()["prompt"])
        assertEquals(AgentPhase.COMPLETED, observedPhases.last())
        assertTrue(observedPhases.contains(AgentPhase.RENDERING_CLOUD))
        assertEquals(CloudRunStatus.COMPLETED_SUCCESS, result.renderJobs.first().status)
        assertEquals(prompt, result.renderJobs.first().topic)
        assertTrue(result.messages.any { it.role == MessageRole.SYSTEM_EVENT && it.content.contains("GitHub Actions") })
    }

    @Test
    fun `wrapped IOException also triggers cloud direct-launch fallback`() = runTest {
        val fakeGitHub = FakeCloudGitHubClient()
        val orchestrator = VideoAgentOrchestrator(
            gitHubClient = fakeGitHub,
            llmClientFactory = FakeLlmClientFactory(
                FailingLlmClient(RuntimeException("transport failure", IOException("Network is unreachable")))
            ),
            projectStore = TempRenderStorage()
        )

        val observedPhases = mutableListOf<AgentPhase>()
        val prompt = "Create a fast dark-mode product teaser"

        orchestrator.runAutonomousPipeline(
            initialProject = CloudEngineTemplates.createStarterProject("Teaser"),
            userPrompt = prompt,
            aiConfig = geminiConfig,
            gitHubConfig = configuredGitHub,
            callbacks = AgentRunCallbacks(
                onProjectUpdated = {},
                onPhaseChanged = { phase, _ -> observedPhases += phase }
            )
        )

        assertEquals(1, fakeGitHub.dispatchedInputs.size)
        assertEquals(prompt, fakeGitHub.dispatchedInputs.first()["prompt"])
        assertEquals(AgentPhase.COMPLETED, observedPhases.last())
    }

    @Test
    fun `non-network LLM error halts without triggering cloud fallback`() = runTest {
        val fakeGitHub = FakeCloudGitHubClient()
        val orchestrator = VideoAgentOrchestrator(
            gitHubClient = fakeGitHub,
            llmClientFactory = FakeLlmClientFactory(
                FailingLlmClient(IllegalStateException("Gemini API 401: API key not valid"))
            ),
            projectStore = TempRenderStorage()
        )

        val observedPhases = mutableListOf<AgentPhase>()
        var fallbackCalled = false

        val result = orchestrator.runAutonomousPipeline(
            initialProject = CloudEngineTemplates.createStarterProject("Auth Fail"),
            userPrompt = "Test prompt",
            aiConfig = geminiConfig,
            gitHubConfig = configuredGitHub,
            callbacks = AgentRunCallbacks(
                onProjectUpdated = {},
                onPhaseChanged = { phase, _ -> observedPhases += phase },
                onNetworkFallbackToCloud = { fallbackCalled = true }
            )
        )

        assertFalse(fallbackCalled)
        assertTrue(fakeGitHub.dispatchedInputs.isEmpty())
        assertEquals(AgentPhase.ERROR, observedPhases.last())
        assertTrue(result.messages.last().content.contains("401"))
    }

    @Test
    fun `UnknownHostException without GitHub configured reports Engine setup hint`() = runTest {
        val fakeGitHub = FakeCloudGitHubClient()
        val orchestrator = VideoAgentOrchestrator(
            gitHubClient = fakeGitHub,
            llmClientFactory = FakeLlmClientFactory(
                FailingLlmClient(UnknownHostException("""Unable to resolve host "generativelanguage.googleapis.com""""))
            ),
            projectStore = TempRenderStorage()
        )

        val observedPhases = mutableListOf<AgentPhase>()
        val result = orchestrator.runAutonomousPipeline(
            initialProject = CloudEngineTemplates.createStarterProject("No GitHub"),
            userPrompt = "Test prompt",
            aiConfig = geminiConfig,
            gitHubConfig = GitHubConfig(),
            callbacks = AgentRunCallbacks(
                onProjectUpdated = {},
                onPhaseChanged = { phase, _ -> observedPhases += phase }
            )
        )

        assertTrue(fakeGitHub.dispatchedInputs.isEmpty())
        assertEquals(AgentPhase.ERROR, observedPhases.last())
        assertTrue(result.messages.last().content.contains("Engine"))
    }
}
