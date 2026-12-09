package com.forge.studio.data.remote.llm

import com.forge.studio.domain.model.AiConfig
import com.forge.studio.domain.model.LlmProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

data class LlmToolCall(
    val id: String,
    val name: String,
    val arguments: JsonObject
)

sealed class LlmTurnMessage {
    data class User(val text: String) : LlmTurnMessage()
    data class Assistant(
        val text: String,
        val thinking: String? = null,
        val toolCalls: List<LlmToolCall> = emptyList(),
        val rawGeminiParts: JsonArray? = null
    ) : LlmTurnMessage()

    data class ToolResults(
        val results: List<ToolResultItem>
    ) : LlmTurnMessage()
}

data class ToolResultItem(
    val toolCallId: String,
    val toolName: String,
    val content: String,
    val isError: Boolean = false
)

data class LlmResponse(
    val text: String,
    val thinking: String? = null,
    val toolCalls: List<LlmToolCall> = emptyList(),
    val rawGeminiParts: JsonArray? = null
)

interface LlmClient {
    suspend fun completeTurn(
        systemPrompt: String,
        history: List<LlmTurnMessage>
    ): Result<LlmResponse>
}

class LlmClientFactory(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
) {
    fun create(
        config: AiConfig,
        width: Int = 1080,
        height: Int = 1920,
        fps: Int = 30,
        durationSec: Int = 10,
        hasGitHubConfigured: Boolean = false,
        isFfmpegOnlyMode: Boolean = false,
        firstAttachmentRepoPath: String? = null
    ): LlmClient {
        return when (config.provider) {
            LlmProvider.DEMO -> DemoAutonomousLlmClient(
                width = width,
                height = height,
                fps = fps,
                durationSec = durationSec,
                hasGitHubConfigured = hasGitHubConfigured,
                isFfmpegOnlyMode = isFfmpegOnlyMode,
                firstAttachmentRepoPath = firstAttachmentRepoPath
            )
            LlmProvider.ANTHROPIC -> AnthropicLlmClient(config, httpClient)
            LlmProvider.GEMINI -> GeminiLlmClient(config, httpClient)
            LlmProvider.OPENAI -> OpenAiLlmClient(config, httpClient)
        }
    }
}

class AnthropicLlmClient(
    private val config: AiConfig,
    private val client: OkHttpClient
) : LlmClient {

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun completeTurn(
        systemPrompt: String,
        history: List<LlmTurnMessage>
    ): Result<LlmResponse> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.anthropicApiKey.isNotBlank()) { "Anthropic API key is missing." }

            val messagesJson = buildJsonArray {
                history.forEach { msg ->
                    when (msg) {
                        is LlmTurnMessage.User -> add(buildJsonObject {
                            put("role", "user")
                            put("content", msg.text)
                        })
                        is LlmTurnMessage.Assistant -> add(buildJsonObject {
                            put("role", "assistant")
                            putJsonArray("content") {
                                if (msg.text.isNotBlank()) {
                                    add(buildJsonObject {
                                        put("type", "text")
                                        put("text", msg.text)
                                    })
                                }
                                msg.toolCalls.forEach { tc ->
                                    add(buildJsonObject {
                                        put("type", "tool_use")
                                        put("id", tc.id)
                                        put("name", tc.name)
                                        put("input", tc.arguments)
                                    })
                                }
                            }
                        })
                        is LlmTurnMessage.ToolResults -> add(buildJsonObject {
                            put("role", "user")
                            putJsonArray("content") {
                                msg.results.forEach { res ->
                                    add(buildJsonObject {
                                        put("type", "tool_result")
                                        put("tool_use_id", res.toolCallId)
                                        put("content", res.content)
                                        if (res.isError) put("is_error", true)
                                    })
                                }
                            }
                        })
                    }
                }
            }

            val payload = buildJsonObject {
                put("model", config.model.ifBlank { LlmProvider.ANTHROPIC.defaultModel })
                put("max_tokens", 8192)
                put("system", systemPrompt)
                put("tools", AgentToolDefinitions.toAnthropicTools())
                put("messages", messagesJson)
            }.toString()

            val request = Request.Builder()
                .url("https://api.anthropic.com/v1/messages")
                .header("x-api-key", config.anthropicApiKey)
                .header("anthropic-version", "2023-06-01")
                .header("content-type", "application/json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("Anthropic API ${resp.code}: ${raw.take(500)}")
                }
                val root = json.parseToJsonElement(raw).jsonObject
                val blocks = root["content"]?.jsonArray ?: JsonArray(emptyList())
                val textParts = mutableListOf<String>()
                val thinkingParts = mutableListOf<String>()
                val toolCalls = mutableListOf<LlmToolCall>()

                blocks.forEach { el ->
                    val obj = el.jsonObject
                    when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                        "text" -> obj["text"]?.jsonPrimitive?.contentOrNull?.let { textParts += it }
                        "thinking" -> obj["thinking"]?.jsonPrimitive?.contentOrNull?.let { thinkingParts += it }
                        "tool_use" -> {
                            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: UUID.randomUUID().toString()
                            val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            val input = obj["input"] as? JsonObject ?: JsonObject(emptyMap())
                            if (name.isNotBlank()) {
                                toolCalls += LlmToolCall(id = id, name = name, arguments = input)
                            }
                        }
                    }
                }

                LlmResponse(
                    text = textParts.joinToString("\n").trim(),
                    thinking = thinkingParts.joinToString("\n").trim().ifBlank { null },
                    toolCalls = toolCalls
                )
            }
        }
    }
}

class GeminiLlmClient(
    private val config: AiConfig,
    private val client: OkHttpClient,
    private val apiBaseUrl: String = DEFAULT_BASE_URL
) : LlmClient {

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    @Volatile
    private var resolvedModel: String? = null

    override suspend fun completeTurn(
        systemPrompt: String,
        history: List<LlmTurnMessage>
    ): Result<LlmResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = config.geminiApiKey.trim()
            require(apiKey.isNotBlank()) { "Gemini API key is missing." }

            val contentsJson = buildJsonArray {
                history.forEach { msg ->
                    when (msg) {
                        is LlmTurnMessage.User -> add(buildJsonObject {
                            put("role", "user")
                            putJsonArray("parts") {
                                add(buildJsonObject { put("text", msg.text) })
                            }
                        })
                        is LlmTurnMessage.Assistant -> add(buildJsonObject {
                            put("role", "model")
                            if (msg.rawGeminiParts != null && msg.rawGeminiParts.isNotEmpty()) {
                                put("parts", msg.rawGeminiParts)
                            } else {
                                putJsonArray("parts") {
                                    if (msg.text.isNotBlank()) {
                                        add(buildJsonObject { put("text", msg.text) })
                                    }
                                    msg.toolCalls.forEach { tc ->
                                        add(buildJsonObject {
                                            putJsonObject("functionCall") {
                                                put("name", tc.name)
                                                put("args", tc.arguments)
                                            }
                                        })
                                    }
                                    if (msg.text.isBlank() && msg.toolCalls.isEmpty()) {
                                        add(buildJsonObject { put("text", " ") })
                                    }
                                }
                            }
                        })
                        is LlmTurnMessage.ToolResults -> add(buildJsonObject {
                            put("role", "user")
                            putJsonArray("parts") {
                                msg.results.forEach { res ->
                                    add(buildJsonObject {
                                        putJsonObject("functionResponse") {
                                            put("name", res.toolName)
                                            putJsonObject("response") {
                                                put("result", res.content)
                                                put("isError", res.isError)
                                            }
                                        }
                                    })
                                }
                            }
                        })
                    }
                }
            }

            val payload = buildJsonObject {
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") {
                        add(buildJsonObject { put("text", systemPrompt) })
                    }
                }
                put("contents", contentsJson)
                put("tools", AgentToolDefinitions.toGeminiTools())
            }.toString()

            val primaryModel = resolvedModel ?: normalizeModelId(config.model)
            val tried = LinkedHashSet<String>()
            var lastError: String? = null

            val initialAttempt = executeGenerateContent(primaryModel, apiKey, payload)
            tried += primaryModel
            if (initialAttempt.response != null) {
                resolvedModel = primaryModel
                return@runCatching initialAttempt.response
            }
            if (initialAttempt.statusCode != 404) {
                error("Gemini API ${initialAttempt.statusCode}: ${initialAttempt.errorBody.take(500)}")
            }
            lastError = "Gemini API 404 ($primaryModel): ${initialAttempt.errorBody.take(300)}"

            val discovered = discoverCompatibleModels(apiKey)
            val fallbackCandidates = (discovered + FALLBACK_MODELS)
                .map { normalizeModelId(it) }
                .distinct()
                .filter { it !in tried }

            for (candidate in fallbackCandidates) {
                tried += candidate
                val attempt = executeGenerateContent(candidate, apiKey, payload)
                if (attempt.response != null) {
                    resolvedModel = candidate
                    return@runCatching attempt.response
                }
                lastError = "Gemini API ${attempt.statusCode} ($candidate): ${attempt.errorBody.take(300)}"
                if (attempt.statusCode != 404) {
                    error("Gemini API ${attempt.statusCode}: ${attempt.errorBody.take(500)}")
                }
            }

            error(lastError ?: "No compatible Gemini generateContent model found for this API key.")
        }
    }

    private data class GenerateAttempt(
        val statusCode: Int,
        val response: LlmResponse? = null,
        val errorBody: String = ""
    )

    private fun executeGenerateContent(
        model: String,
        apiKey: String,
        payload: String
    ): GenerateAttempt {
        val base = apiBaseUrl.trimEnd('/')
        val url = "$base/models/$model:generateContent?key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .header("content-type", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        client.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return GenerateAttempt(statusCode = resp.code, errorBody = raw)
            }
            return GenerateAttempt(statusCode = resp.code, response = parseGeminiResponse(raw))
        }
    }

    private fun parseGeminiResponse(raw: String): LlmResponse {
        val root = json.parseToJsonElement(raw).jsonObject
        val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: error("Gemini returned no candidates.")
        val finishReason = candidate["finishReason"]?.jsonPrimitive?.contentOrNull
        val parts = candidate["content"]?.jsonObject?.get("parts")?.jsonArray
            ?: JsonArray(emptyList())

        val textParts = mutableListOf<String>()
        val thinkingParts = mutableListOf<String>()
        val toolCalls = mutableListOf<LlmToolCall>()

        parts.forEach { el ->
            val obj = el.jsonObject
            val isThought = obj["thought"]?.jsonPrimitive?.booleanOrNull == true
            val textVal = obj["text"]?.jsonPrimitive?.contentOrNull
            if (textVal != null) {
                if (isThought) thinkingParts += textVal else textParts += textVal
            }
            val fnCall = obj["functionCall"] as? JsonObject
            if (fnCall != null) {
                val name = fnCall["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val args = fnCall["args"] as? JsonObject ?: JsonObject(emptyMap())
                if (name.isNotBlank()) {
                    toolCalls += LlmToolCall(
                        id = UUID.randomUUID().toString().take(8),
                        name = name,
                        arguments = args
                    )
                }
            }
        }

        if (textParts.isEmpty() && toolCalls.isEmpty()) {
            error("Gemini returned an empty response (finishReason=${finishReason ?: "unknown"}).")
        }

        return LlmResponse(
            text = textParts.joinToString("\n").trim(),
            thinking = thinkingParts.joinToString("\n").trim().ifBlank { null },
            toolCalls = toolCalls,
            rawGeminiParts = parts
        )
    }

    private fun discoverCompatibleModels(apiKey: String): List<String> {
        val base = apiBaseUrl.trimEnd('/')
        val request = Request.Builder()
            .url("$base/models?key=$apiKey")
            .get()
            .build()
        return runCatching {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val modelsArr = root["models"]?.jsonArray ?: return@use emptyList()
                val available = modelsArr.mapNotNull { el ->
                    val obj = el.jsonObject
                    val rawName = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val clean = rawName.removePrefix("models/").trim()
                    val methods = obj["supportedGenerationMethods"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        .orEmpty()
                    if (clean.startsWith("gemini-", ignoreCase = true) &&
                        "generateContent" in methods &&
                        !isNonTextGenerationModel(clean)
                    ) {
                        clean
                    } else {
                        null
                    }
                }
                val prioritized = PREFERRED_MODEL_ORDER.filter { pref -> pref in available }
                val remaining = available.filterNot { it in prioritized }
                prioritized + remaining
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

        val PREFERRED_MODEL_ORDER = listOf(
            "gemini-3-flash-preview",
            "gemini-3.1-pro-preview",
            "gemini-2.5-flash-latest",
            "gemini-3.8-flash",
            "gemini-4-hydrogen",
            "gemini-4-neon",
            "gemini-4-carbon",
            "gemini-3.7-flash",
            "gemini-3.5-flash-lite",
            "gemini-3-flash"
        )

        val FALLBACK_MODELS = listOf(
            "gemini-3-flash-preview",
            "gemini-3.1-pro-preview",
            "gemini-2.5-flash-latest",
            "gemini-3.8-flash",
            "gemini-4-hydrogen",
            "gemini-4-neon",
            "gemini-3.5-flash-lite",
            "gemini-3.7-flash"
        )

        val LEGACY_MODEL_ALIASES = mapOf(
            "gemini-2.5-pro" to "gemini-3.8-flash",
            "gemini-2.5-flash" to "gemini-3.8-flash",
            "gemini-2.5-flash-lite" to "gemini-3.5-flash-lite",
            "gemini-2.0-flash" to "gemini-3.8-flash",
            "gemini-2.0-flash-exp" to "gemini-3.8-flash",
            "gemini-2.0-pro-exp" to "gemini-3.8-flash",
            "gemini-1.5-pro" to "gemini-3.8-flash",
            "gemini-1.5-pro-latest" to "gemini-3.8-flash",
            "gemini-1.5-flash" to "gemini-3.8-flash",
            "gemini-1.5-flash-latest" to "gemini-3.8-flash",
            "gemini-pro" to "gemini-3.8-flash"
        )

        fun normalizeModelId(raw: String): String {
            var cleaned = raw.trim()
            if (cleaned.startsWith("models/", ignoreCase = true)) {
                cleaned = cleaned.substring("models/".length).trim()
            }
            if (cleaned.isBlank() ||
                cleaned.contains(' ') ||
                !cleaned.startsWith("gemini-", ignoreCase = true)
            ) {
                return LlmProvider.GEMINI.defaultModel
            }
            val lower = cleaned.lowercase()
            return LEGACY_MODEL_ALIASES[lower] ?: cleaned
        }

        private fun isNonTextGenerationModel(modelId: String): Boolean {
            val lower = modelId.lowercase()
            return "embedding" in lower ||
                "imagen" in lower ||
                "veo" in lower ||
                "aqa" in lower ||
                "tts" in lower ||
                "live" in lower ||
                "native-audio" in lower ||
                "robotics" in lower ||
                "image" in lower
        }
    }
}

class OpenAiLlmClient(
    private val config: AiConfig,
    private val client: OkHttpClient
) : LlmClient {

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun completeTurn(
        systemPrompt: String,
        history: List<LlmTurnMessage>
    ): Result<LlmResponse> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.openAiApiKey.isNotBlank()) { "OpenAI-compatible API key is missing." }
            val baseUrl = config.openAiBaseUrl.trimEnd('/')
            val model = config.model.ifBlank { LlmProvider.OPENAI.defaultModel }

            val messagesJson = buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                history.forEach { msg ->
                    when (msg) {
                        is LlmTurnMessage.User -> add(buildJsonObject {
                            put("role", "user")
                            put("content", msg.text)
                        })
                        is LlmTurnMessage.Assistant -> add(buildJsonObject {
                            put("role", "assistant")
                            put("content", msg.text)
                            if (msg.toolCalls.isNotEmpty()) {
                                putJsonArray("tool_calls") {
                                    msg.toolCalls.forEach { tc ->
                                        add(buildJsonObject {
                                            put("id", tc.id)
                                            put("type", "function")
                                            putJsonObject("function") {
                                                put("name", tc.name)
                                                put("arguments", tc.arguments.toString())
                                            }
                                        })
                                    }
                                }
                            }
                        })
                        is LlmTurnMessage.ToolResults -> {
                            msg.results.forEach { res ->
                                add(buildJsonObject {
                                    put("role", "tool")
                                    put("tool_call_id", res.toolCallId)
                                    put("content", res.content)
                                })
                            }
                        }
                    }
                }
            }

            val payload = buildJsonObject {
                put("model", model)
                put("messages", messagesJson)
                put("tools", AgentToolDefinitions.toOpenAiTools())
            }.toString()

            val request = Request.Builder()
                .url("$baseUrl/chat/completions")
                .header("Authorization", "Bearer ${config.openAiApiKey}")
                .header("content-type", "application/json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("OpenAI API ${resp.code}: ${raw.take(500)}")
                }
                val root = json.parseToJsonElement(raw).jsonObject
                val message = root["choices"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("message")?.jsonObject
                    ?: error("OpenAI returned no message choice.")

                val text = message["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val calls = mutableListOf<LlmToolCall>()
                message["tool_calls"]?.jsonArray?.forEach { el ->
                    val obj = el.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: UUID.randomUUID().toString()
                    val fn = obj["function"]?.jsonObject
                    val name = fn?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val argsRaw = fn?.get("arguments")?.jsonPrimitive?.contentOrNull ?: "{}"
                    val parsedArgs = runCatching {
                        json.parseToJsonElement(argsRaw).jsonObject
                    }.getOrElse { JsonObject(emptyMap()) }
                    if (name.isNotBlank()) {
                        calls += LlmToolCall(id = id, name = name, arguments = parsedArgs)
                    }
                }

                LlmResponse(text = text.trim(), toolCalls = calls)
            }
        }
    }
}

/**
 * Deterministic multi-turn autonomous agent engine used when running without an external LLM API key
 * (or when testing the full Remotion + FFmpeg + GitHub Actions pipeline end-to-end).
 */
class DemoAutonomousLlmClient(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val durationSec: Int,
    private val hasGitHubConfigured: Boolean,
    private val isFfmpegOnlyMode: Boolean,
    private val firstAttachmentRepoPath: String?
) : LlmClient {

    override suspend fun completeTurn(
        systemPrompt: String,
        history: List<LlmTurnMessage>
    ): Result<LlmResponse> {
        delay(320)
        val userPrompt = history.firstOrNull { it is LlmTurnMessage.User }
            ?.let { (it as LlmTurnMessage.User).text }
            .orEmpty()

        val completedSteps = history.count { it is LlmTurnMessage.ToolResults }
        val totalFrames = (fps * durationSec).coerceAtLeast(90)
        val headlineWords = extractHeroHeadline(userPrompt)

        return Result.success(
            when (completedSteps) {
                0 -> LlmResponse(
                    text = "Inspecting workspace structure, aspect dimensions, and attached media assets.",
                    thinking = "Need to inspect existing src/Root.tsx, src/Composition.tsx, ffmpeg/pipeline.json, and any local clips before planning scenes.",
                    toolCalls = listOf(
                        LlmToolCall(
                            id = "demo_1",
                            name = "inspect_workspace",
                            arguments = JsonObject(emptyMap())
                        )
                    )
                )

                1 -> {
                    val f1End = totalFrames / 3
                    val f2End = (totalFrames * 2) / 3
                    LlmResponse(
                        text = "Designing a 3-act storyboard aligned with `${width}x$height` @ ${fps}fps ($durationSec s).",
                        thinking = "Breaking prompt into 3 kinetic beats: Hook (0-$f1End), Engine ($f1End-$f2End), and Master Call-to-Action ($f2End-$totalFrames).",
                        toolCalls = listOf(
                            LlmToolCall(
                                id = "demo_2",
                                name = "plan_storyboard",
                                arguments = buildJsonObject {
                                    put("title", headlineWords)
                                    put("compositionId", "Main")
                                    put("audioMood", "Crisp sub-bass pulse + ducked BGM")
                                    putJsonArray("scenes") {
                                        add(buildJsonObject {
                                            put("title", "Hook")
                                            put("headline", headlineWords)
                                            put("subheadline", "Built autonomously on Android")
                                            put("startFrame", 0)
                                            put("endFrame", f1End)
                                            put("transition", "spring-scale")
                                            put("accentHex", "#FF6B35")
                                            put("backgroundHex", "#0A0B0F")
                                        })
                                        add(buildJsonObject {
                                            put("title", "Showcase")
                                            put("headline", "REMOTION MOTION")
                                            put("subheadline", "TypeScript + Spring Physics")
                                            put("startFrame", f1End)
                                            put("endFrame", f2End)
                                            put("transition", "slide-up")
                                            put("accentHex", "#38BDF8")
                                            put("backgroundHex", "#0F172A")
                                        })
                                        add(buildJsonObject {
                                            put("title", "Finish")
                                            put("headline", "CLOUD MASTERED")
                                            put("subheadline", "FFmpeg Color • Captions • Loudnorm")
                                            put("startFrame", f2End)
                                            put("endFrame", totalFrames)
                                            put("transition", "fade-out")
                                            put("accentHex", "#10B981")
                                            put("backgroundHex", "#090E17")
                                        })
                                    }
                                }
                            )
                        )
                    )
                }

                2 -> {
                    if (isFfmpegOnlyMode) {
                        LlmResponse(
                            text = "Configuring FFmpeg filtergraph pipeline (trim, speed ramp, color EQ, captions, and loudnorm).",
                            thinking = "User selected FFmpeg Edit Only mode; authoring ffmpeg/pipeline.json directly instead of rewriting React scenes.",
                            toolCalls = listOf(
                                buildFfmpegUpdateToolCall(durationSec, firstAttachmentRepoPath, userPrompt)
                            )
                        )
                    } else {
                        LlmResponse(
                            text = "Writing Remotion `src/Root.tsx` and multi-scene kinetic `src/MainVideo.tsx`, plus FFmpeg mastering parameters.",
                            thinking = "Implementing spring-animated scene sequences with easeOutExpo, 3-property staggered entrances, and Root.tsx id=\"Main\" durationInFrames=$totalFrames.",
                            toolCalls = listOf(
                                LlmToolCall(
                                    id = "demo_3a",
                                    name = "write_file",
                                    arguments = buildJsonObject {
                                        put("path", "src/Root.tsx")
                                        put("content", buildGeneratedRootTsx(totalFrames, fps, width, height, headlineWords))
                                    }
                                ),
                                LlmToolCall(
                                    id = "demo_3b",
                                    name = "write_file",
                                    arguments = buildJsonObject {
                                        put("path", "src/MainVideo.tsx")
                                        put("content", buildGeneratedCompositionTsx(headlineWords))
                                    }
                                ),
                                buildFfmpegUpdateToolCall(durationSec, firstAttachmentRepoPath, userPrompt)
                            )
                        )
                    }
                }

                3 -> LlmResponse(
                    text = "Running on-device TSX & FFmpeg static verification before cloud commit.",
                    thinking = "Ensuring Root.tsx registers MainVideo cleanly, JSX/braces balance, and FFmpeg trim/speed/subtitle cues are within safe bounds.",
                    toolCalls = listOf(
                        LlmToolCall(
                            id = "demo_4",
                            name = "run_static_check",
                            arguments = JsonObject(emptyMap())
                        )
                    )
                )

                4 -> if (hasGitHubConfigured) {
                    LlmResponse(
                        text = "Static checks passed. Committing workspace to GitHub and dispatching Cloud Remotion + FFmpeg render.",
                        thinking = "GitHub repository is connected; pushing workspace atomically and invoking forge-render.yml.",
                        toolCalls = listOf(
                            LlmToolCall(
                                id = "demo_5a",
                                name = "commit_workspace_to_github",
                                arguments = buildJsonObject {
                                    put("commitMessage", "forge: autonomous video update - $headlineWords")
                                }
                            ),
                            LlmToolCall(
                                id = "demo_5b",
                                name = "trigger_cloud_render",
                                arguments = buildJsonObject {
                                    put("compositionId", "Main")
                                }
                            )
                        )
                    )
                } else {
                    LlmResponse(
                        text = "Static checks passed! Your Remotion TSX project, storyboard, and FFmpeg pipeline are ready in the Studio & Code tabs.\n\nConnect a GitHub repository in **Engine** whenever you're ready to execute the cloud Remotion + FFmpeg render and download the final MP4.",
                        thinking = "GitHub repository is not connected yet, so skipping cloud dispatch cleanly and surfacing the interactive storyboard preview + generated code.",
                        toolCalls = emptyList()
                    )
                }

                5 -> LlmResponse(
                    text = "Inspecting downloaded render report and verification keyframes.",
                    toolCalls = listOf(
                        LlmToolCall(
                            id = "demo_6",
                            name = "inspect_render_result",
                            arguments = JsonObject(emptyMap())
                        )
                    )
                )

                else -> LlmResponse(
                    text = "Autonomous pipeline finished! Your rendered video, verification keyframes, and FFprobe metrics are now loaded in the **Studio** tab ready for playback, export to Gallery, or iterative follow-up edits.",
                    toolCalls = emptyList()
                )
            }
        )
    }

    private fun buildFfmpegUpdateToolCall(
        durationSec: Int,
        assetPath: String?,
        prompt: String
    ): LlmToolCall {
        val speed = if (prompt.contains("1.15", ignoreCase = true) || prompt.contains("fast", ignoreCase = true)) {
            1.15
        } else {
            1.0
        }
        val useVignette = prompt.contains("vignette", ignoreCase = true) ||
            prompt.contains("film", ignoreCase = true) ||
            prompt.contains("cinematic", ignoreCase = true)

        return LlmToolCall(
            id = "demo_3c",
            name = "update_ffmpeg_pipeline",
            arguments = buildJsonObject {
                if (!assetPath.isNullOrBlank()) put("inputAssetPath", assetPath)
                put("trimStartSec", 0.0)
                put("trimEndSec", durationSec.toDouble())
                put("speedFactor", speed)
                put("normalizeAudio", true)
                put("fadeInSec", 0.35)
                put("fadeOutSec", 0.45)
                put("brightness", 0.01)
                put("contrast", 1.06)
                put("saturation", 1.1)
                put("vignette", useVignette)
                putJsonArray("subtitles") {
                    add(buildJsonObject {
                        put("startSec", 0.4)
                        put("endSec", (durationSec * 0.45).coerceAtLeast(1.5))
                        put("text", extractHeroHeadline(prompt))
                    })
                    add(buildJsonObject {
                        put("startSec", (durationSec * 0.5).coerceAtLeast(1.8))
                        put("endSec", (durationSec - 0.4).coerceAtLeast(2.5))
                        put("text", "Rendered via Remotion + FFmpeg")
                    })
                }
            }
        )
    }

    private fun extractHeroHeadline(prompt: String): String {
        val cleanPrompt = prompt.replace(Regex("\\[Armed Skills:.*?\\]", RegexOption.DOT_MATCHES_ALL), " ")
        val cleaned = cleanPrompt
            .replace(Regex("[^A-Za-z0-9 ]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.length > 2 && it.lowercase() !in STOP_WORDS }
            .take(4)
            .joinToString(" ")
            .uppercase()
        return cleaned.ifBlank { "FORGE AI VIDEO" }
    }

    private fun buildGeneratedRootTsx(
        totalFrames: Int,
        fps: Int,
        width: Int,
        height: Int,
        headline: String
    ): String {
        val escaped = headline.replace("'", "")
        return """
import React from 'react';
import { Composition } from 'remotion';
import { MainVideo, MainCompositionProps } from './MainVideo';

export const RemotionRoot: React.FC = () => {
  return (
    <>
      <Composition<MainCompositionProps>
        id="Main"
        component={MainVideo}
        durationInFrames=$totalFrames
        fps=$fps
        width=$width
        height=$height
        defaultProps={{
          headline: '$escaped',
          subheadline: 'Autonomous Remotion + FFmpeg Pipeline',
          accentColor: '#FF6B4A',
          secondaryColor: '#38BDF8',
        }}
      />
    </>
  );
};
""".trimIndent() + "\n"
    }

    private fun buildGeneratedCompositionTsx(headline: String): String {
        val d = '$'
        return """
import React from 'react';
import {
  AbsoluteFill,
  Sequence,
  interpolate,
  spring,
  useCurrentFrame,
  useVideoConfig,
} from 'remotion';

export interface MainCompositionProps {
  headline: string;
  subheadline: string;
  accentColor: string;
  secondaryColor: string;
}

const BeatCard: React.FC<{
  tag: string;
  title: string;
  subtitle: string;
  accent: string;
  bg: string;
}> = ({ tag, title, subtitle, accent, bg }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const enter = spring({ frame, fps, config: { damping: 14, stiffness: 130 } });
  const subAlpha = interpolate(frame, [10, 26], [0, 1], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  });

  return (
    <AbsoluteFill
      style={{
        backgroundColor: bg,
        justifyContent: 'center',
        alignItems: 'center',
        fontFamily: 'system-ui, -apple-system, sans-serif',
        padding: 64,
      }}
    >
      <div
        style={{
          position: 'absolute',
          width: 640,
          height: 640,
          borderRadius: '50%',
          background: `radial-gradient(circle, ${d}{accent}44 0%, transparent 70%)`,
          transform: `scale(${d}{0.85 + enter * 0.25})`,
        }}
      />
      <div
        style={{
          zIndex: 2,
          textAlign: 'center',
          transform: `translateY(${d}{(1 - enter) * 44}px)`,
          opacity: enter,
        }}
      >
        <div
          style={{
            display: 'inline-block',
            padding: '10px 22px',
            borderRadius: 999,
            border: `2px solid ${d}{accent}`,
            color: accent,
            fontSize: 22,
            fontWeight: 700,
            letterSpacing: 3,
            marginBottom: 24,
          }}
        >
          {tag}
        </div>
        <h1
          style={{
            color: '#F8FAFC',
            fontSize: 82,
            fontWeight: 900,
            lineHeight: 1.06,
            margin: 0,
          }}
        >
          {title}
        </h1>
        <p
          style={{
            color: '#CBD5E1',
            fontSize: 34,
            marginTop: 20,
            opacity: subAlpha,
          }}
        >
          {subtitle}
        </p>
      </div>
    </AbsoluteFill>
  );
};

export const MainVideo: React.FC<MainCompositionProps> = ({
  headline,
  subheadline,
  accentColor,
  secondaryColor,
}) => {
  const { durationInFrames } = useVideoConfig();
  const s1 = Math.floor(durationInFrames / 3);
  const s2 = Math.floor((durationInFrames * 2) / 3);

  return (
    <AbsoluteFill style={{ backgroundColor: '#0A0B0F' }}>
      <Sequence from={0} durationInFrames={s1}>
        <BeatCard
          tag="01 / HOOK"
          title={headline}
          subtitle={subheadline}
          accent={accentColor}
          bg="#0A0B0F"
        />
      </Sequence>
      <Sequence from={s1} durationInFrames={s2 - s1}>
        <BeatCard
          tag="02 / ENGINE"
          title="REMOTION MOTION"
          subtitle="Typed React Video Components"
          accent={secondaryColor}
          bg="#0F172A"
        />
      </Sequence>
      <Sequence from={s2} durationInFrames={durationInFrames - s2}>
        <BeatCard
          tag="03 / MASTER"
          title="CLOUD RENDERED"
          subtitle="FFmpeg Color • Captions • Loudnorm"
          accent="#10B981"
          bg="#090E17"
        />
      </Sequence>
    </AbsoluteFill>
  );
};
""".trimIndent() + "\n"
    }

    companion object {
        private val STOP_WORDS = setOf(
            "create", "make", "build", "video", "reel", "with", "for", "and", "the",
            "that", "from", "into", "this", "seconds", "second", "edit", "clip"
        )
    }
}
