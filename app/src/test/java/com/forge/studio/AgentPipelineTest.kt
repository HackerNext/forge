package com.forge.studio

import com.forge.studio.data.local.RenderStorage
import com.forge.studio.data.remote.github.GitHubActionsClient
import com.forge.studio.data.remote.llm.LlmClientFactory
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.AgentRunCallbacks
import com.forge.studio.domain.engine.VideoAgentOrchestrator
import com.forge.studio.domain.engine.WorkspaceValidator
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.AiConfig
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.LlmProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AgentPipelineTest {

    @Test
    fun `autonomous demo pipeline plans storyboard writes valid TSX and passes checks`() = runTest {
        val tempRoot = Files.createTempDirectory("forge_test").toFile()
        try {
            val orchestrator = VideoAgentOrchestrator(
                gitHubClient = GitHubActionsClient(),
                llmClientFactory = LlmClientFactory(),
                projectStore = object : RenderStorage {
                    override fun getRenderDirectory(jobId: String): File = File(tempRoot, jobId).apply { mkdirs() }
                }
            )

            val starter = CloudEngineTemplates.createStarterProject("Unit Test Reel")
            val phases = mutableListOf<AgentPhase>()

            val result = orchestrator.runAutonomousPipeline(
                initialProject = starter,
                userPrompt = "Create a vibrant launch reel for Forge AI Studio with kinetic titles",
                aiConfig = AiConfig(provider = LlmProvider.DEMO),
                gitHubConfig = GitHubConfig(), // No GitHub token -> completes local generation cleanly
                callbacks = AgentRunCallbacks(
                    onProjectUpdated = {},
                    onPhaseChanged = { phase, _ -> phases += phase }
                )
            )

            assertEquals(AgentPhase.COMPLETED, phases.lastOrNull())
            assertNotNull(result.storyboard)
            assertTrue((result.storyboard?.scenes?.size ?: 0) >= 3)
            assertTrue(result.messages.any { it.toolCalls.any { tc -> tc.toolName == "write_file" } })
            assertTrue(result.messages.any { it.toolCalls.any { tc -> tc.toolName == "run_static_check" } })
            assertTrue(WorkspaceValidator.validate(result).passed)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
