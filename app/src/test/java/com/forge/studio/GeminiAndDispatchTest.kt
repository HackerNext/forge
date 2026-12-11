package com.forge.studio

import com.forge.studio.data.local.RenderStorage
import com.forge.studio.data.remote.github.GitHubActionsClient
import com.forge.studio.data.remote.llm.AgentToolDefinitions
import com.forge.studio.data.remote.llm.GeminiLlmClient
import com.forge.studio.data.remote.llm.LlmClientFactory
import com.forge.studio.data.remote.llm.LlmTurnMessage
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.AgentRunCallbacks
import com.forge.studio.domain.engine.VideoAgentOrchestrator
import com.forge.studio.domain.model.AiConfig
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.LlmProvider
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.RenderMode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GeminiAndDispatchTest {

    @Test
    fun `normalizeModelId maps legacy and prefixed gemini ids to active model`() {
        assertEquals("gemini-3.8-flash", GeminiLlmClient.normalizeModelId("gemini-2.5-pro"))
        assertEquals("gemini-3.8-flash", GeminiLlmClient.normalizeModelId("models/gemini-2.5-flash"))
        assertEquals("gemini-3.5-flash-lite", GeminiLlmClient.normalizeModelId("gemini-2.5-flash-lite"))
        assertEquals("gemini-4-hydrogen", GeminiLlmClient.normalizeModelId("forge-autonomous-sim-v1"))
        assertEquals("gemini-4-hydrogen", GeminiLlmClient.normalizeModelId("  models/gemini-4-hydrogen  "))
    }

    @Test
    fun `toGeminiTools omits parameters for zero-arg tool declarations`() {
        val decls = AgentToolDefinitions.toGeminiTools()
            .first()
            .jsonObject["functionDeclarations"]!!
            .jsonArray
            .associateBy { it.jsonObject["name"]!!.jsonPrimitive.content }

        assertFalse(decls.getValue("inspect_workspace").jsonObject.containsKey("parameters"))
        assertFalse(decls.getValue("run_static_check").jsonObject.containsKey("parameters"))
        assertFalse(decls.getValue("inspect_render_result").jsonObject.containsKey("parameters"))
        assertTrue(decls.getValue("write_file").jsonObject.containsKey("parameters"))
        assertTrue(decls.getValue("plan_storyboard").jsonObject.containsKey("parameters"))
    }

    @Test
    fun `gemini client recovers from 404 via ListModels discovery and caches resolved model`() = runTest {
        val requestedUrls = mutableListOf<String>()
        val jsonType = "application/json; charset=utf-8".toMediaType()

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            requestedUrls += url

            val (code, body) = when {
                url.contains("/models/gemini-custom-missing:generateContent") -> {
                    404 to """{"error":{"code":404,"message":"models/gemini-custom-missing is not found","status":"NOT_FOUND"}}"""
                }
                url.contains("/models?key=") -> {
                    200 to """{"models":[{"name":"models/gemini-4-hydrogen","supportedGenerationMethods":["generateContent"]}]}"""
                }
                url.contains("/models/gemini-4-hydrogen:generateContent") -> {
                    200 to """{"candidates":[{"content":{"parts":[{"text":"Storyboard ready."}]}}]}"""
                }
                else -> 500 to """{"error":"unexpected url: $url"}"""
            }

            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Error")
                .body(body.toResponseBody(jsonType))
                .build()
        }

        val okHttp = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val client = GeminiLlmClient(
            config = AiConfig(
                provider = LlmProvider.GEMINI,
                model = "gemini-custom-missing",
                geminiApiKey = "test-key"
            ),
            client = okHttp,
            apiBaseUrl = "https://mock.gemini.local/v1beta"
        )

        val turn1 = client.completeTurn("system", listOf(LlmTurnMessage.User("hello")))
        assertTrue("Expected turn1 to succeed after 404 recovery, got ${turn1.exceptionOrNull()}", turn1.isSuccess)
        assertEquals("Storyboard ready.", turn1.getOrThrow().text)

        val turn2 = client.completeTurn("system", listOf(LlmTurnMessage.User("follow up")))
        assertTrue(turn2.isSuccess)
        // Turn 2 should hit the cached gemini-4-hydrogen model directly without re-hitting 404
        assertTrue(requestedUrls.last().contains("/models/gemini-4-hydrogen:generateContent"))
        assertEquals(1, requestedUrls.count { it.contains("gemini-custom-missing") })
    }

    @Test
    fun `autonomous prompt dispatch keeps clean lastPrompt and preserves ffmpeg-only mode`() = runTest {
        val tempDir = Files.createTempDirectory("forge_test_renders").toFile()
        val storage = object : RenderStorage {
            override fun getRenderDirectory(jobId: String): File = File(tempDir, jobId).apply { mkdirs() }
        }
        val orchestrator = VideoAgentOrchestrator(
            gitHubClient = GitHubActionsClient(),
            llmClientFactory = LlmClientFactory(),
            projectStore = storage
        )
        val project = CloudEngineTemplates.createStarterProject(
            name = "Starter",
            renderMode = RenderMode.FFMPEG_ONLY
        )
        val cleanPrompt = "Cut pauses from my raw clip and add kinetic captions"

        val finalProject = orchestrator.runAutonomousPipeline(
            initialProject = project,
            userPrompt = cleanPrompt,
            aiConfig = AiConfig(provider = LlmProvider.DEMO),
            gitHubConfig = GitHubConfig(),
            directorContextNote = "[Armed Skills: ffmpeg-roughcut-audio]",
            callbacks = AgentRunCallbacks(
                onProjectUpdated = {},
                onPhaseChanged = { _, _ -> }
            )
        )

        assertEquals(cleanPrompt, finalProject.lastPrompt)
        val userMsg = finalProject.messages.last { it.role == MessageRole.USER }
        assertEquals(cleanPrompt, userMsg.content)
        // Because RenderMode.FFMPEG_ONLY has cliValue = "footage", DemoAutonomousLlmClient should take the FFmpeg-only path
        assertTrue(
            finalProject.messages.any {
                it.role == MessageRole.ASSISTANT && it.content.contains("FFmpeg filtergraph pipeline")
            }
        )
        tempDir.deleteRecursively()
    }

    @Test
    fun `gemini discovery prefers gemini-4-hydrogen ahead of other discovered models`() = runTest {
        val requestedUrls = mutableListOf<String>()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url.toString()
                requestedUrls += url
                val (code, body) = when {
                    url.contains("models?") -> 200 to """
                        {
                          "models": [
                            {"name": "models/gemini-3.8-flash", "supportedGenerationMethods": ["generateContent"]},
                            {"name": "models/gemini-2.5-flash-latest", "supportedGenerationMethods": ["generateContent"]},
                            {"name": "models/gemini-3.1-pro-preview", "supportedGenerationMethods": ["generateContent"]},
                            {"name": "models/gemini-3-flash-preview", "supportedGenerationMethods": ["generateContent"]},
                            {"name": "models/gemini-4-hydrogen", "supportedGenerationMethods": ["generateContent"]},
                            {"name": "models/text-embedding-004", "supportedGenerationMethods": ["embedContent"]}
                          ]
                        }
                    """.trimIndent()
                    url.contains("/models/gemini-4-hydrogen:generateContent") -> 200 to """
                        {
                          "candidates": [
                            {
                              "finishReason": "STOP",
                              "content": {
                                "role": "model",
                                "parts": [{"text": "Hydrogen model selected."}]
                              }
                            }
                          ]
                        }
                    """.trimIndent()
                    else -> 404 to """{"error":{"code":404,"message":"Model not found","status":"NOT_FOUND"}}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Not Found")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val client = GeminiLlmClient(
            config = AiConfig(
                provider = LlmProvider.GEMINI,
                model = "gemini-custom-missing",
                geminiApiKey = "test-key"
            ),
            client = okHttp,
            apiBaseUrl = "https://mock.gemini.local/v1beta"
        )

        val result = client.completeTurn("system", listOf(LlmTurnMessage.User("hello")))
        assertTrue("Expected recovery with preferred free-tier model, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals("Hydrogen model selected.", result.getOrThrow().text)
        assertTrue(requestedUrls.any { it.contains("/models/gemini-4-hydrogen:generateContent") })
        assertFalse(requestedUrls.any { it.contains("/models/gemini-3-flash-preview:generateContent") })
        assertFalse(requestedUrls.any { it.contains("/models/gemini-3.8-flash:generateContent") })
        assertEquals("gemini-4-hydrogen", GeminiLlmClient.FALLBACK_MODELS.first())
    }
}
