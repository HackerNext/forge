package com.forge.studio.data.remote.llm

import com.forge.studio.data.remote.NetworkModule
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.model.DirectorPlanArtifact
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.GrillOption
import com.forge.studio.domain.model.GrillQaEntry
import com.forge.studio.domain.model.GrillQuestion
import com.forge.studio.domain.model.LearnedRule
import com.forge.studio.domain.model.PlanBeat
import com.forge.studio.domain.model.PlanCharacter
import com.forge.studio.domain.model.PlanComment
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.domain.model.ResearchBriefArtifact
import com.forge.studio.domain.model.ResearchFact
import com.forge.studio.domain.model.ResearchTimelineEvent
import com.forge.studio.domain.model.RuleProposal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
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

data class GrillNextStepResult(
    val isAligned: Boolean,
    val alignmentSummary: String,
    val nextQuestion: GrillQuestion?
)

/**
 * Instant on-device Gemini REST service supporting:
 * - Free-tier fallback sequence: gemini-4-hydrogen -> gemini-3.8-flash -> gemini-3.6-flash -> gemini-3.5-flash-lite
 * - /research with Google Search grounding + graceful fallback to standard generation
 * - /grill-me adaptive dependency-ordered question generation
 * - /plan Character Bible + shot-by-shot beats + inline comment refinement
 * - /btw lightweight side questions
 * - /learn persistent rule extraction
 */
class OnDeviceGeminiService(
    private val httpClient: OkHttpClient = NetworkModule.llmHttpClient,
    private val apiBaseUrl: String = GeminiLlmClient.DEFAULT_BASE_URL
) {

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private data class RawCallOutput(
        val text: String,
        val modelUsed: String,
        val groundingSources: List<Pair<String, String>>,
        val webSearchQueries: List<String>,
        val usedSearchGrounding: Boolean
    )

    suspend fun runResearch(
        apiKey: String,
        preferredModel: String,
        topic: String,
        referenceUrl: String,
        learnedRules: List<LearnedRule>
    ): Result<ResearchBriefArtifact> = withContext(Dispatchers.IO) {
        runCatching {
            val rulesBlock = formatLearnedRules(learnedRules)
            val refLine = if (referenceUrl.isNotBlank()) "\nReference URL: $referenceUrl" else ""
            val prompt = """
You are a meticulous documentary and short-form video researcher.
Investigate this video topic and produce verified facts, chronological timeline, visual era references, and viral hooks.

Topic: $topic$refLine
$rulesBlock

Return ONLY a valid JSON object (no surrounding prose) matching this exact schema:
{
  "summary": "2-3 sentence concise editorial synthesis of the story angle",
  "facts": [
    { "title": "Short headline", "detail": "Verified factual detail with dates/numbers", "sourceUrl": "optional url" }
  ],
  "timeline": [
    { "eraOrDate": "Year or phase", "event": "What happened" }
  ],
  "visualEraReferences": [
    "Specific period aesthetics, lighting, wardrobe, architecture, color palette or film stock cues"
  ],
  "viralHooks": [
    "First-2-second pattern-interrupt hook line 1",
    "First-2-second pattern-interrupt hook line 2",
    "First-2-second pattern-interrupt hook line 3"
  ]
}
Include 5-7 verified facts, 4-6 timeline events, 4-5 visual era references, and 3 viral hooks.
            """.trimIndent()

            // First try with Google Search grounding enabled, gracefully falling back to standard generation if rejected.
            val searchAttempt = runCatching {
                executeWithFallbackModels(
                    apiKey = apiKey,
                    preferredModel = preferredModel,
                    prompt = prompt,
                    useGoogleSearch = true,
                    expectJsonMime = false,
                    temperature = 0.35
                )
            }

            val output = if (searchAttempt.isSuccess) {
                searchAttempt.getOrThrow()
            } else {
                executeWithFallbackModels(
                    apiKey = apiKey,
                    preferredModel = preferredModel,
                    prompt = prompt,
                    useGoogleSearch = false,
                    expectJsonMime = true,
                    temperature = 0.35
                )
            }

            val parsed = extractJsonObject(output.text)
                ?: error("Could not structure the research brief response.")

            val facts = (parsed["facts"] as? JsonArray).orEmpty().mapIndexedNotNull { idx, el ->
                val obj = el as? JsonObject ?: return@mapIndexedNotNull null
                val title = obj.str("title").ifBlank { "Fact ${idx + 1}" }
                val detail = obj.str("detail")
                if (detail.isBlank()) return@mapIndexedNotNull null
                val fallbackSource = output.groundingSources.getOrNull(idx)?.second.orEmpty()
                ResearchFact(
                    title = title,
                    detail = detail,
                    sourceUrl = obj.str("sourceUrl").ifBlank { fallbackSource }
                )
            }.ifEmpty {
                output.groundingSources.take(5).map { (title, url) ->
                    ResearchFact(title = title.ifBlank { "Source" }, detail = url, sourceUrl = url)
                }
            }

            val timeline = (parsed["timeline"] as? JsonArray).orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val era = obj.str("eraOrDate")
                val ev = obj.str("event")
                if (era.isBlank() && ev.isBlank()) null else ResearchTimelineEvent(era.ifBlank { "Beat" }, ev)
            }

            val eraRefs = (parsed["visualEraReferences"] as? JsonArray).orEmpty()
                .mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                .filter { it.isNotBlank() }

            val hooks = (parsed["viralHooks"] as? JsonArray).orEmpty()
                .mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                .filter { it.isNotBlank() }

            ResearchBriefArtifact(
                topic = topic,
                summary = parsed.str("summary").ifBlank { "Research brief compiled for \"$topic\"." },
                facts = facts,
                timeline = timeline,
                visualEraReferences = eraRefs,
                viralHooks = hooks,
                groundedWithSearch = output.usedSearchGrounding && (output.groundingSources.isNotEmpty() || output.webSearchQueries.isNotEmpty()),
                searchQueries = output.webSearchQueries
            )
        }
    }

    suspend fun runNextGrillQuestion(
        apiKey: String,
        preferredModel: String,
        topic: String,
        history: List<GrillQaEntry>,
        researchBrief: ResearchBriefArtifact?,
        selectedStack: RenderStack,
        referenceUrl: String,
        learnedRules: List<LearnedRule>
    ): Result<GrillNextStepResult> = withContext(Dispatchers.IO) {
        runCatching {
            val askedCount = history.size
            val categories = listOf("Hook", "Visual Style", "Character Look", "Pacing", "Voice Tone", "Stack")
            val nextDefaultCategory = categories.getOrElse(askedCount) { "Stack" }

            val historyText = if (history.isEmpty()) {
                "None yet — this is question 1."
            } else {
                history.joinToString("\n") { entry ->
                    val status = if (entry.skipped) "(skipped)" else entry.answer
                    "- [${entry.category}] ${entry.question} -> $status"
                }
            }

            val researchNote = researchBrief?.let {
                "\nResearch Summary: ${it.summary}\nTop Hooks: ${it.viralHooks.joinToString(" | ")}"
            }.orEmpty()

            val rulesBlock = formatLearnedRules(learnedRules)
            val refNote = if (referenceUrl.isNotBlank()) "\nReference URL: $referenceUrl" else ""

            val prompt = """
You are an interactive Creative Director running `/grill-me` before video production.
Ask ONE dependency-ordered clarifying question at a time until we have aligned on Hook, Visual Style, Character Look, Pacing, Voice Tone, and Stack (typically 4 to 5 questions total; we have asked $askedCount so far).

Topic: $topic
Selected Stack Pill: ${selectedStack.label}$refNote$researchNote
$rulesBlock

Previous Q&A:
$historyText

INSTRUCTIONS:
- If $askedCount >= 4 AND all essential creative decisions are clear, return `"isAligned": true` with a crisp 1-2 sentence `"alignmentSummary"` and `"question": null`.
- Otherwise, generate the NEXT single highest-leverage question (suggested category: "$nextDefaultCategory").
- Provide 2 to 4 crisp, mutually-exclusive choices in `"options"`.
- Put YOUR best recommendation FIRST in `"options"` and set `"isRecommended": true` ONLY on that first option.

Return ONLY valid JSON matching this schema:
{
  "isAligned": false,
  "alignmentSummary": "",
  "question": {
    "stepIndex": ${askedCount + 1},
    "totalEstimatedSteps": 5,
    "category": "$nextDefaultCategory",
    "prompt": "One clear question sentence?",
    "options": [
      { "label": "Best choice", "detail": "Short why", "isRecommended": true },
      { "label": "Alternative choice", "detail": "Short contrast", "isRecommended": false },
      { "label": "Third choice", "detail": "Short contrast", "isRecommended": false }
    ]
  }
}
            """.trimIndent()

            val output = executeWithFallbackModels(
                apiKey = apiKey,
                preferredModel = preferredModel,
                prompt = prompt,
                useGoogleSearch = false,
                expectJsonMime = true,
                temperature = 0.45
            )
            val parsed = extractJsonObject(output.text)
                ?: error("Could not parse the next interview question.")

            val isAligned = parsed["isAligned"]?.jsonPrimitive?.booleanOrNull == true
            val alignmentSummary = parsed.str("alignmentSummary")
            val qObj = parsed["question"] as? JsonObject

            if (isAligned || qObj == null) {
                return@runCatching GrillNextStepResult(
                    isAligned = true,
                    alignmentSummary = alignmentSummary.ifBlank {
                        "Direction locked across ${history.count { !it.skipped }} decisions. Ready to draft the Plan Artifact or render immediately."
                    },
                    nextQuestion = null
                )
            }

            val rawOptions = (qObj["options"] as? JsonArray).orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val label = obj.str("label")
                if (label.isBlank()) return@mapNotNull null
                GrillOption(
                    label = label,
                    detail = obj.str("detail"),
                    isRecommended = obj["isRecommended"]?.jsonPrimitive?.booleanOrNull == true
                )
            }.take(4)

            val orderedOptions = if (rawOptions.isEmpty()) {
                listOf(
                    GrillOption("High-contrast cinematic", "Bold lighting & dramatic framing", isRecommended = true),
                    GrillOption("Minimalist editorial", "Clean muted palette & calm pacing", isRecommended = false)
                )
            } else {
                val recIdx = rawOptions.indexOfFirst { it.isRecommended }.let { if (it >= 0) it else 0 }
                val rec = rawOptions[recIdx].copy(isRecommended = true)
                val rest = rawOptions.filterIndexed { idx, _ -> idx != recIdx }.map { it.copy(isRecommended = false) }
                listOf(rec) + rest
            }

            GrillNextStepResult(
                isAligned = false,
                alignmentSummary = "",
                nextQuestion = GrillQuestion(
                    stepIndex = qObj["stepIndex"]?.jsonPrimitive?.intOrNull ?: (askedCount + 1),
                    totalEstimatedSteps = qObj["totalEstimatedSteps"]?.jsonPrimitive?.intOrNull ?: 5,
                    category = qObj.str("category").ifBlank { nextDefaultCategory },
                    prompt = qObj.str("prompt").ifBlank { "How should we shape the $nextDefaultCategory?" },
                    options = orderedOptions
                )
            )
        }
    }

    suspend fun runPlanDraftOrRefine(
        apiKey: String,
        preferredModel: String,
        project: ForgeProject,
        instructions: String,
        learnedRules: List<LearnedRule>,
        existingPlan: DirectorPlanArtifact?,
        pendingComments: List<PlanComment>
    ): Result<DirectorPlanArtifact> = withContext(Dispatchers.IO) {
        runCatching {
            val rulesBlock = formatLearnedRules(learnedRules)
            val researchSection = project.researchBrief?.let { rb ->
                buildString {
                    appendLine("Research Brief (${rb.topic}): ${rb.summary}")
                    if (rb.facts.isNotEmpty()) {
                        appendLine("Key Facts: " + rb.facts.take(6).joinToString(" | ") { "${it.title}: ${it.detail}" })
                    }
                    if (rb.visualEraReferences.isNotEmpty()) {
                        appendLine("Era Visuals: " + rb.visualEraReferences.joinToString("; "))
                    }
                    if (rb.viralHooks.isNotEmpty()) {
                        appendLine("Hooks: " + rb.viralHooks.joinToString(" / "))
                    }
                }
            }.orEmpty()

            val effectiveGrillHistory = ProjectLifecycle.resolveEffectiveGrillHistory(project)
            val answeredGrill = effectiveGrillHistory.filter { !it.skipped && it.answer.isNotBlank() }
            val grillSection = answeredGrill
                .takeIf { it.isNotEmpty() }
                ?.joinToString("\n") { "- ${it.category}: ${it.answer}" }
                ?.let { "Creative Alignment Q&A:\n$it" }
                .orEmpty()

            val existingSection = existingPlan?.let { plan ->
                "Current Plan (rev ${plan.revision}) to update:\n${plan.toCompactSummary(emptyList())}"
            }.orEmpty()

            val commentsSection = if (pendingComments.isNotEmpty()) {
                "Inline Beat Comments to apply:\n" + pendingComments.joinToString("\n") { c ->
                    "- [${c.targetLabel}] ${c.commentText}"
                }
            } else {
                ""
            }

            val refLine = if (project.referenceUrl.isNotBlank()) "\nReference URL: ${project.referenceUrl}" else ""
            val cleanInstructions = instructions.trim()
            val isStructuredOrMeta = ProjectLifecycle.isRefinementInstruction(cleanInstructions) ||
                cleanInstructions.startsWith("Topic:", ignoreCase = true)
            val originalTopic = ProjectLifecycle.resolveMissionTopic(
                project,
                if (isStructuredOrMeta) "" else cleanInstructions
            ).ifBlank { project.name }
            val extraDirection = cleanInstructions.takeIf {
                it.isNotBlank() && it != originalTopic
            }?.let { "\nAdditional Direction:\n$it" }.orEmpty()

            val prompt = """
You are an elite Video Director & Showrunner creating a production Plan Artifact for Forge (${project.aspectRatio.label}, ${project.durationSec}s target, Stack: ${project.renderStack.label}).

Exact User Topic: $originalTopic$refLine$extraDirection
$rulesBlock
$researchSection
$grillSection
$existingSection
$commentsSection

REQUIREMENTS:
1. Stay 100% faithful to the Exact User Topic ("$originalTopic") and every Creative Alignment Q&A decision above.
2. Author a cohesive `characters` Character Bible with concrete visual traits (build, hair, wardrobe, lighting, voice tone).
3. Author 10 to 18 crisp shot-by-shot `beats` (each 2.0–3.5s, spoken line 5–12 words, clean spoken prose without stage tags).
4. Include specific Shot Director framing (`shotFraming`: vary dynamically across `wide`, `over_the_shoulder`, `low_angle`, `profile`, `close_up`, `hands_detail` — never repeat front-facing mugshots), `cameraMotion` (`zoom_in`, `zoom_out`, `pan_left`, `pan_right`, `impact_shake`), and `sfxCue` (`impact`, `whoosh`, `heartbeat`, `none`).
5. Respect every inline Beat Comment and every active learned rule strictly.

Return ONLY valid JSON matching this schema:
{
  "title": "Concise Mission Title",
  "logline": "1-2 sentence dramatic logline",
  "styleBible": "Cohesive visual style & lighting direction",
  "audioDirection": "Narrator pacing, music mood, SFX cadence",
  "characters": [
    { "name": "Name", "role": "Protagonist", "appearance": "Specific physical & wardrobe details", "voiceTone": "Measured baritone" }
  ],
  "beats": [
    {
      "index": 0,
      "title": "Hook",
      "narrationOrDialogue": "Pure spoken line for this beat.",
      "speaker": "narrator",
      "shotFraming": "Extreme close-up",
      "cameraMotion": "zoom_in",
      "sfxCue": "impact",
      "visualPrompt": "Detailed scene prompt for renderer",
      "durationSec": 2.6
    }
  ]
}
            """.trimIndent()

            val output = executeWithFallbackModels(
                apiKey = apiKey,
                preferredModel = preferredModel,
                prompt = prompt,
                useGoogleSearch = false,
                expectJsonMime = true,
                temperature = 0.5
            )
            val parsed = extractJsonObject(output.text)
                ?: error("Could not structure the Plan Artifact.")

            val characters = (parsed["characters"] as? JsonArray).orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val name = obj.str("name")
                val appearance = obj.str("appearance")
                if (name.isBlank() || appearance.isBlank()) null
                else PlanCharacter(
                    name = name,
                    role = obj.str("role").ifBlank { "Cast" },
                    appearance = appearance,
                    voiceTone = obj.str("voiceTone")
                )
            }

            val beats = (parsed["beats"] as? JsonArray).orEmpty().mapIndexedNotNull { idx, el ->
                val obj = el as? JsonObject ?: return@mapIndexedNotNull null
                val line = obj.str("narrationOrDialogue").ifBlank { obj.str("text") }
                if (line.isBlank()) return@mapIndexedNotNull null
                PlanBeat(
                    index = idx,
                    title = obj.str("title").ifBlank { "Beat ${idx + 1}" },
                    narrationOrDialogue = line,
                    speaker = obj.str("speaker").ifBlank { "narrator" },
                    shotFraming = obj.str("shotFraming").ifBlank { "Medium shot" },
                    cameraMotion = obj.str("cameraMotion").ifBlank { "zoom_in" },
                    sfxCue = obj.str("sfxCue").ifBlank { "none" },
                    visualPrompt = obj.str("visualPrompt"),
                    durationSec = obj["durationSec"]?.jsonPrimitive?.doubleOrNull?.toFloat()?.coerceIn(1.5f, 8.0f) ?: 2.8f
                )
            }

            require(beats.isNotEmpty()) { "Plan Artifact returned 0 beats." }

            DirectorPlanArtifact(
                title = parsed.str("title").ifBlank { project.name },
                logline = parsed.str("logline"),
                selectedStack = project.renderStack,
                styleBible = parsed.str("styleBible"),
                characters = characters,
                beats = beats,
                audioDirection = parsed.str("audioDirection"),
                isLocked = false,
                revision = (existingPlan?.revision ?: 0) + 1
            )
        }
    }

    suspend fun runBtwQuestion(
        apiKey: String,
        preferredModel: String,
        question: String,
        project: ForgeProject
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val contextHint = buildString {
                appendLine("Mission: ${project.name} (${project.renderStack.label}, ${project.aspectRatio.label}, ${project.durationSec}s)")
                project.planArtifact?.let { appendLine("Plan: ${it.title} (${it.beats.size} beats)") }
                project.researchBrief?.let { appendLine("Research: ${it.summary}") }
            }.trim()

            val prompt = """
You are answering a quick `/btw` side question from the creator.
Keep your answer concise, direct, practical, and under 120 words. Do not output JSON.

Read-only mission context:
$contextHint

Side question:
$question
            """.trimIndent()

            val output = executeWithFallbackModels(
                apiKey = apiKey,
                preferredModel = preferredModel,
                prompt = prompt,
                useGoogleSearch = false,
                expectJsonMime = false,
                temperature = 0.4
            )
            output.text.trim().ifBlank { "No answer returned." }
        }
    }

    suspend fun runLearnRuleExtraction(
        apiKey: String,
        preferredModel: String,
        feedback: String,
        project: ForgeProject
    ): Result<RuleProposal> = withContext(Dispatchers.IO) {
        runCatching {
            val recentContext = project.messages.takeLast(6)
                .filter { it.content.isNotBlank() }
                .joinToString("\n") { "${it.role}: ${it.content.take(180)}" }

            val prompt = """
Distill the user's feedback into a concise, reusable persistent director rule for future videos (`/research`, `/grill-me`, `/plan`, and cloud rendering).

Feedback: $feedback
Recent context:
$recentContext

Return ONLY valid JSON matching this schema:
{
  "title": "3-5 word rule title",
  "category": "Hook | Visuals | Pacing | Audio | Stack",
  "ruleText": "One clear imperative rule sentence that future agents must follow."
}
            """.trimIndent()

            val output = executeWithFallbackModels(
                apiKey = apiKey,
                preferredModel = preferredModel,
                prompt = prompt,
                useGoogleSearch = false,
                expectJsonMime = true,
                temperature = 0.3
            )
            val parsed = extractJsonObject(output.text)
            RuleProposal(
                title = parsed?.str("title").orEmpty().ifBlank {
                    feedback.trim().split(" ").take(5).joinToString(" ").ifBlank { "Director Rule" }
                },
                ruleText = parsed?.str("ruleText").orEmpty().ifBlank { feedback.trim() },
                category = parsed?.str("category").orEmpty().ifBlank { "Director" },
                sourceFeedback = feedback.trim()
            )
        }
    }

    private fun executeWithFallbackModels(
        apiKey: String,
        preferredModel: String,
        prompt: String,
        useGoogleSearch: Boolean,
        expectJsonMime: Boolean,
        temperature: Double
    ): RawCallOutput {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotBlank()) { "Gemini API key is missing." }

        val candidates = (listOf(GeminiLlmClient.normalizeModelId(preferredModel)) + FREE_TIER_FALLBACK_MODELS)
            .map { GeminiLlmClient.normalizeModelId(it) }
            .distinct()

        val base = apiBaseUrl.trimEnd('/')
        var lastError: String? = null

        for (candidate in candidates) {
            val payload = buildJsonObject {
                putJsonArray("contents") {
                    add(buildJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            add(buildJsonObject { put("text", prompt) })
                        }
                    })
                }
                putJsonObject("generationConfig") {
                    if ("flash-lite" !in candidate.lowercase()) {
                        put("temperature", temperature)
                    }
                    put("maxOutputTokens", 8192)
                    if (expectJsonMime && !useGoogleSearch) {
                        put("responseMimeType", "application/json")
                    }
                }
                if (useGoogleSearch) {
                    putJsonArray("tools") {
                        add(buildJsonObject {
                            putJsonObject("google_search") {}
                        })
                    }
                }
            }.toString()

            val request = Request.Builder()
                .url("$base/models/$candidate:generateContent?key=$cleanKey")
                .header("content-type", "application/json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    lastError = "Gemini API ${resp.code}: $raw"
                    val lowerErr = raw.lowercase()
                    if ("api key not valid" in lowerErr || "api_key_invalid" in lowerErr) {
                        error(lastError!!)
                    }
                    if (resp.code in setOf(404, 429, 500, 502, 503, 504)) {
                        return@use
                    }
                    if (resp.code == 400 && useGoogleSearch) {
                        error(lastError!!)
                    }
                    error(lastError!!)
                }

                val root = json.parseToJsonElement(raw).jsonObject
                val firstCandidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?: error("Gemini returned no candidates.")
                val parts = firstCandidate["content"]?.jsonObject?.get("parts")?.jsonArray
                    ?: JsonArray(emptyList())
                val text = parts.mapNotNull { el ->
                    val obj = el.jsonObject
                    val isThought = obj["thought"]?.jsonPrimitive?.booleanOrNull == true
                    if (!isThought) obj["text"]?.jsonPrimitive?.contentOrNull else null
                }.joinToString("\n").trim()

                if (text.isBlank()) {
                    lastError = "Gemini returned an empty response for $candidate."
                    return@use
                }

                val groundingMeta = firstCandidate["groundingMetadata"] as? JsonObject
                val searchQueries = (groundingMeta?.get("webSearchQueries") as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    .orEmpty()
                val sources = (groundingMeta?.get("groundingChunks") as? JsonArray)
                    ?.mapNotNull { chunk ->
                        val web = (chunk as? JsonObject)?.get("web") as? JsonObject ?: return@mapNotNull null
                        val uri = web.str("uri")
                        val title = web.str("title")
                        if (uri.isBlank()) null else (title to uri)
                    }
                    .orEmpty()

                return RawCallOutput(
                    text = text,
                    modelUsed = candidate,
                    groundingSources = sources,
                    webSearchQueries = searchQueries,
                    usedSearchGrounding = useGoogleSearch
                )
            }
        }

        error(lastError ?: "All free-tier Gemini models failed.")
    }

    private fun extractJsonObject(raw: String): JsonObject? {
        var cleaned = raw.trim()
        val fenceRegex = Regex("```(?:json|JSON)?\\s*\\n([\\s\\S]*?)\\n?```")
        val fenced = fenceRegex.find(cleaned)
        if (fenced != null) {
            val inner = fenced.groupValues[1].trim()
            if (inner.startsWith("{")) cleaned = inner
        }
        cleaned = cleaned
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        runCatching {
            val el = json.parseToJsonElement(cleaned)
            if (el is JsonObject) return el
        }
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return runCatching {
                json.parseToJsonElement(cleaned.substring(start, end + 1)) as? JsonObject
            }.getOrNull()
        }
        return null
    }

    private fun formatLearnedRules(rules: List<LearnedRule>): String {
        val active = rules.filter { it.enabled }
        if (active.isEmpty()) return ""
        return "Persistent /learn Director Rules (MUST OBEY):\n" +
            active.joinToString("\n") { "- [${it.category}] ${it.ruleText}" }
    }

    private fun JsonObject.str(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

    companion object {
        val FREE_TIER_FALLBACK_MODELS = listOf(
            "gemini-4-hydrogen",
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash-lite"
        )
    }
}
