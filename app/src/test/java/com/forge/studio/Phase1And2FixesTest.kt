package com.forge.studio

import com.forge.studio.data.local.RenderStorage
import com.forge.studio.data.remote.github.CloudGitHubClient
import com.forge.studio.data.remote.github.ExtractedArtifactResult
import com.forge.studio.data.remote.github.GitHubWorkflowRun
import com.forge.studio.data.remote.llm.LlmClientFactory
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.HumanErrorFormatter
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.engine.VideoAgentOrchestrator
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.CloudJobStep
import com.forge.studio.domain.model.CloudRenderJob
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.DirectorPlanArtifact
import com.forge.studio.domain.model.ExecutionMode
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.GrillQaEntry
import com.forge.studio.domain.model.GrillSession
import com.forge.studio.domain.model.LearnedRule
import com.forge.studio.domain.model.MediaAttachment
import com.forge.studio.domain.model.MessageKind
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.MissionStatus
import com.forge.studio.domain.model.PlanBeat
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.domain.model.WorkspaceFile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant

class Phase1And2FixesTest {

    @Test
    fun `clearMissingGeminiKeyErrors removes only missing Gemini API key error cards`() {
        val missingErr = HumanErrorFormatter.formatRawMessage("Gemini API key is missing.")
        val invalidErr = HumanErrorFormatter.formatRawMessage("Gemini API 401: API key not valid")

        val project = CloudEngineTemplates.createStarterProject("Mughal Empire").copy(
            missionStatus = MissionStatus.FAILED,
            messages = listOf(
                AgentMessage(role = MessageRole.USER, content = "/grill-me how the Mughal empire fell"),
                AgentMessage(
                    role = MessageRole.ASSISTANT,
                    kind = MessageKind.ERROR_CARD,
                    content = missingErr.message,
                    errorTitle = missingErr.title,
                    errorSuggestion = missingErr.suggestion
                ),
                AgentMessage(
                    role = MessageRole.ASSISTANT,
                    kind = MessageKind.ERROR_CARD,
                    content = invalidErr.message,
                    errorTitle = invalidErr.title,
                    errorSuggestion = invalidErr.suggestion
                )
            )
        )

        val cleaned = ProjectLifecycle.clearMissingGeminiKeyErrors(project)
        assertEquals(2, cleaned.messages.size)
        assertFalse(cleaned.messages.any { it.errorTitle == "Gemini API key needed" })
        assertTrue(cleaned.messages.any { it.errorTitle == "Gemini API key invalid" })

        val onlyMissing = project.copy(messages = project.messages.take(2))
        val clearedOnlyMissing = ProjectLifecycle.clearMissingGeminiKeyErrors(onlyMissing)
        assertEquals(1, clearedOnlyMissing.messages.size)
        assertEquals(MissionStatus.IDLE, clearedOnlyMissing.missionStatus)
    }

    @Test
    fun `grill-me preserves exact user topic and answered QnA in plan_summary and prompt`() {
        val qa = listOf(
            GrillQaEntry("Hook", "How should it open?", "Aurangzeb's final regret", skipped = false),
            GrillQaEntry("Visual Style", "Which palette?", "Dark Mughal miniature with warm embers", skipped = false),
            GrillQaEntry("Pacing", "Cut speed?", "Skipped", skipped = true)
        )
        val project = CloudEngineTemplates.createStarterProject("Forge Launch Reel").copy(
            originalTopic = "how the Mughal empire fell",
            lastPrompt = "Apply the pending inline beat comments.",
            grillHistory = qa,
            grillAlignmentSummary = "Focus on succession wars and crumbling treasury.",
            grillSession = GrillSession(
                topic = "how the Mughal empire fell",
                history = qa,
                isAligned = true,
                alignmentSummary = "Focus on succession wars and crumbling treasury."
            ),
            planArtifact = DirectorPlanArtifact(
                title = "Fall of the Mughals",
                logline = "How an empire fractured from within.",
                selectedStack = RenderStack.COMIC_2D,
                beats = listOf(
                    PlanBeat(0, "Hook", "In 1707, an empire began to crack.", shotFraming = "wide")
                ),
                isLocked = true
            )
        )
        val rules = listOf(
            LearnedRule(title = "Short captions", ruleText = "Keep captions under 4 words", enabled = true)
        )

        val topic = ProjectLifecycle.resolveMissionTopic(project)
        assertEquals("how the Mughal empire fell", topic)

        val planSummary = ProjectLifecycle.buildCloudPlanSummary(project, rules)
        val prompt = ProjectLifecycle.buildCloudDispatchPrompt(project, "", planSummary)

        assertTrue(planSummary.contains("how the Mughal empire fell"))
        assertTrue(planSummary.contains("Aurangzeb's final regret"))
        assertTrue(planSummary.contains("Dark Mughal miniature with warm embers"))
        assertFalse(planSummary.contains("Skipped"))
        assertTrue(planSummary.contains("Keep captions under 4 words"))

        assertTrue(prompt.contains("how the Mughal empire fell"))
        assertTrue(prompt.contains("Aurangzeb's final regret"))
        assertTrue(prompt.contains("Dark Mughal miniature with warm embers"))
        assertFalse(prompt.contains("Apply the pending inline beat comments."))
    }

    @Test
    fun `video resolution scopes strictly by missionId and runId and blocks stale videos on failed or forked missions`() {
        val tempFile = Files.createTempFile("forge_test_vid_", ".mp4").toFile().apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            deleteOnExit()
        }

        val missionA = CloudEngineTemplates.createStarterProject("Mission A").copy(
            id = "mission_a",
            missionStatus = MissionStatus.DONE,
            activeVideoPath = tempFile.absolutePath,
            renderJobs = listOf(
                CloudRenderJob(
                    jobId = "fg_a1",
                    projectId = "mission_a",
                    runId = 101L,
                    status = CloudRunStatus.COMPLETED_SUCCESS,
                    localVideoPath = tempFile.absolutePath
                )
            ),
            messages = listOf(
                AgentMessage(
                    role = MessageRole.ASSISTANT,
                    kind = MessageKind.VIDEO_ARTIFACT,
                    content = "Ready",
                    runId = 101L
                )
            )
        )
        assertEquals(tempFile.absolutePath, ProjectLifecycle.resolvedVideoPathForMission(missionA))
        assertEquals(1, missionA.artifactCount())

        // Forked mission must NOT inherit VIDEO_ARTIFACT messages or activeVideoPath
        val forked = ProjectLifecycle.forkMission(missionA, targetStack = RenderStack.HYPERFRAMES)
        assertNull(forked.activeVideoPath)
        assertTrue(forked.renderJobs.isEmpty())
        assertFalse(forked.messages.any { it.kind == MessageKind.VIDEO_ARTIFACT })
        assertNull(ProjectLifecycle.resolvedVideoPathForMission(forked))
        assertEquals(0, forked.artifactCount())

        // Failed mission must NOT expose stale activeVideoPath or earlier run's video
        val failedMission = missionA.copy(
            missionStatus = MissionStatus.FAILED,
            renderJobs = listOf(
                CloudRenderJob(
                    jobId = "fg_a2",
                    projectId = "mission_a",
                    runId = 102L,
                    status = CloudRunStatus.COMPLETED_FAILURE,
                    localVideoPath = null
                )
            ) + missionA.renderJobs
        )
        assertNull(ProjectLifecycle.resolvedVideoPathForMission(failedMission))
        assertNull(ProjectLifecycle.resolvedSuccessfulJobForMission(failedMission))
        assertEquals(0, failedMission.artifactCount())
    }

    @Test
    fun `render stack cliValues match Phase 2 backend stacks`() {
        assertEquals("auto", RenderStack.AUTO.cliValue)
        assertEquals("comic-2d", RenderStack.COMIC_2D.cliValue)
        assertEquals("threejs-3d", RenderStack.THREEJS_3D.cliValue)
        assertEquals("hyperframes", RenderStack.HYPERFRAMES.cliValue)
        assertEquals("i2v-gpu", RenderStack.AI_GPU.cliValue)
    }

    @Test
    fun `orchestrator scopes download dir by missionId and runId and discards video when run fails`() = runTest {
        val tempRoot = Files.createTempDirectory("forge_orch_test_").toFile().apply { deleteOnExit() }
        val staleVideo = File(tempRoot, "stale.mp4").apply {
            writeBytes(byteArrayOf(9, 9, 9))
            deleteOnExit()
        }
        val recordedDirs = mutableListOf<String>()
        var capturedDispatchInputs: Map<String, String> = emptyMap()

        val fakeStorage = object : RenderStorage {
            override fun getRenderDirectory(jobId: String): File = File(tempRoot, jobId).apply { mkdirs() }
            override fun getRenderDirectory(missionId: String, runId: Long?, jobId: String): File {
                val dir = File(tempRoot, "mission_$missionId/run_${runId ?: "pending"}_$jobId").apply { mkdirs() }
                recordedDirs += dir.absolutePath
                return dir
            }
        }

        val fakeGitHub = object : CloudGitHubClient {
            override suspend fun commitCloudBundleAtomically(
                config: GitHubConfig,
                textFiles: Map<String, String>,
                base64Files: Map<String, String>,
                attachments: List<MediaAttachment>,
                commitMessage: String
            ): Result<String> = Result.success("abc1234")

            override suspend fun commitWorkspaceAtomically(
                config: GitHubConfig,
                workspaceFiles: List<WorkspaceFile>,
                attachments: List<MediaAttachment>,
                commitMessage: String
            ): Result<String> = Result.success("abc1234")

            override suspend fun triggerWorkflowDispatch(
                config: GitHubConfig,
                inputs: Map<String, String>
            ): Result<Unit> {
                capturedDispatchInputs = inputs
                return Result.success(Unit)
            }

            override suspend fun listWorkflowRuns(config: GitHubConfig, perPage: Int): Result<List<GitHubWorkflowRun>> {
                return Result.success(
                    listOf(
                        // Earlier run from a different mission within 20s must be ignored via allKnownRunIds
                        GitHubWorkflowRun(
                            id = 5001L,
                            displayTitle = "Forge comic-2d · fg_other",
                            status = "completed",
                            conclusion = "success",
                            createdAt = Instant.now().toString()
                        ),
                        GitHubWorkflowRun(
                            id = 5002L,
                            displayTitle = "Forge comic-2d · fg_testjob",
                            status = "completed",
                            conclusion = "failure",
                            createdAt = Instant.now().toString()
                        )
                    )
                )
            }

            override suspend fun getRunJobs(config: GitHubConfig, runId: Long): Result<List<CloudJobStep>> =
                Result.success(emptyList())

            override suspend fun downloadRunArtifact(
                config: GitHubConfig,
                runId: Long,
                jobId: String,
                destDir: File
            ): Result<ExtractedArtifactResult> = Result.success(
                ExtractedArtifactResult(
                    videoPath = staleVideo.absolutePath,
                    framePaths = emptyList(),
                    qaReportJson = null,
                    storyboardJson = null,
                    reportJson = null,
                    probeJson = null,
                    diagnosticsJson = "Stage 3 error",
                    logs = emptyMap()
                )
            )

            override suspend fun getRunPrimaryJobLogs(config: GitHubConfig, runId: Long): Result<String> =
                Result.success("logs")
        }

        val orchestrator = VideoAgentOrchestrator(fakeGitHub, LlmClientFactory(), fakeStorage)
        val project = CloudEngineTemplates.createStarterProject("Mughal Test").copy(
            id = "m_mughal",
            renderStack = RenderStack.COMIC_2D,
            executionMode = ExecutionMode.FAST,
            originalTopic = "how the Mughal empire fell"
        )
        val cfg = GitHubConfig(token = "ghp_test", owner = "HackerNext", repo = "forge-render-engine")

        val res = orchestrator.dispatchDirectorCloudBundle(
            project = project,
            gitHubConfig = cfg,
            textFiles = mapOf("work/job_spec.json" to "{}"),
            base64Files = emptyMap(),
            jobId = "fg_testjob",
            topic = "how the Mughal empire fell",
            dispatchExtras = mapOf("plan_summary" to "Topic: how the Mughal empire fell"),
            allKnownRunIds = setOf(5001L),
            onProjectUpdated = {},
            onStatus = {}
        )

        assertTrue(res.isFailure)
        assertEquals("9:16", capturedDispatchInputs["aspect_ratio"])
        assertEquals("comic-2d", capturedDispatchInputs["stack_mode"])
        assertNotNull(recordedDirs.firstOrNull())
        assertTrue(recordedDirs.first().contains("mission_m_mughal${File.separator}run_5002_fg_testjob"))
    }
}
