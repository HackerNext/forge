package com.forge.studio.domain.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class LlmProvider(val displayName: String, val defaultModel: String) {
    DEMO("Autonomous Demo Engine (No Key)", "forge-autonomous-sim-v1"),
    ANTHROPIC("Anthropic Claude", "claude-sonnet-4-5-20250929"),
    GEMINI("Google Gemini", "gemini-3.8-flash"),
    OPENAI("OpenAI / Compatible", "gpt-4o")
}

@Serializable
enum class VideoAspectRatio(
    val label: String,
    val width: Int,
    val height: Int,
    val description: String
) {
    PORTRAIT_9_16("9:16", 1080, 1920, "Reels / Shorts / TikTok"),
    LANDSCAPE_16_9("16:9", 1920, 1080, "YouTube / Widescreen"),
    SQUARE_1_1("1:1", 1080, 1080, "Feed / Carousel")
}

@Serializable
enum class RenderCodec(val cliValue: String, val label: String, val extension: String) {
    H264("h264", "H.264 MP4", "mp4"),
    H265("h265", "H.265 HEVC", "mp4"),
    VP8("vp8", "VP8 WebM", "webm"),
    GIF("gif", "Animated GIF", "gif")
}

@Serializable
enum class RenderMode(val cliValue: String, val label: String, val description: String) {
    REMOTION_THEN_FFMPEG(
        "autonomous",
        "Autonomous 5-Stage",
        "Gemini Vision Plan -> Voice & B-Roll -> FFmpeg Cut -> Remotion Render -> Visual QA"
    ),
    REMOTION_ONLY(
        "remotion_only",
        "Remotion Motion",
        "Render React/TypeScript motion graphics composition directly"
    ),
    FFMPEG_ONLY(
        "footage",
        "Footage & Rough-Cut",
        "FFmpeg silence removal, punch-in zooms, kinetic captions & audio mix on raw footage"
    )
}

@Serializable
enum class DirectorMode(val label: String, val subtitle: String, val cliMode: String) {
    AUTONOMOUS(
        "100% Autonomous Mode",
        "Enter a topic or attach reference style — Forge scripts, voices, sources B-roll & edits",
        "autonomous"
    ),
    FOOTAGE_ASSETS(
        "Footage & Assets Mode",
        "Stage raw clips, screen recordings, logos or audio into public/staging/ for cutting & motion",
        "footage"
    )
}

@Serializable
enum class ExecutionMode(val label: String, val description: String) {
    AUTONOMOUS("Autonomous", "Plans, writes code, validates, pushes & triggers cloud render automatically"),
    REVIEW_BEFORE_RENDER("Review First", "Pauses before committing to GitHub & dispatching cloud render")
}

@Serializable
enum class SafeZonePreset(val label: String, val topPx: Int, val bottomPx: Int, val sidePx: Int) {
    REELS_9_16("Reels / Shorts Safe Zone", 120, 220, 56),
    YOUTUBE_16_9("YouTube 16:9 Safe Zone", 56, 110, 72),
    SQUARE_1_1("Square 1:1 Balanced", 64, 130, 56)
}

@Serializable
data class NeuralVoiceOption(
    val id: String,
    val displayName: String,
    val engineLabel: String
)

object NeuralVoices {
    val presets: List<NeuralVoiceOption> = listOf(
        NeuralVoiceOption("en-US-AndrewNeural", "Andrew (Warm US)", "Edge Neural"),
        NeuralVoiceOption("en-US-AvaNeural", "Ava (Crisp US)", "Edge Neural"),
        NeuralVoiceOption("en-US-BrianNeural", "Brian (Narrator US)", "Edge Neural"),
        NeuralVoiceOption("en-GB-SoniaNeural", "Sonia (UK Studio)", "Edge Neural"),
        NeuralVoiceOption("en-AU-NatashaNeural", "Natasha (AU Bright)", "Edge Neural"),
        NeuralVoiceOption("eleven:21m00Tcm4TlvDq8ikWAM", "Rachel (Pro Studio)", "ElevenLabs"),
        NeuralVoiceOption("eleven:pNInz6obpgDQGcFmaJgB", "Adam (Deep Trailer)", "ElevenLabs")
    )
}

@Serializable
data class SkillFileEntry(
    val relativePath: String,
    val content: String,
    val isBinaryBase64: Boolean = false
)

@Serializable
data class AgentSkillPack(
    val id: String = UUID.randomUUID().toString().take(8),
    val slug: String,
    val name: String,
    val description: String,
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = false,
    val sourceLabel: String = "Local",
    val files: List<SkillFileEntry> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun skillMarkdown(): String =
        files.firstOrNull { it.relativePath.equals("SKILL.md", ignoreCase = true) }?.content.orEmpty()
}

@Serializable
data class BrandKit(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String = "Forge Obsidian",
    val primaryHex: String = "#FF6B4A",
    val accentHex: String = "#38BDF8",
    val backgroundHex: String = "#090B12",
    val fontFamily: String = "Inter",
    val watermarkLabel: String = "FORGE STUDIO",
    val watermarkLogoName: String? = null,
    val watermarkLogoBase64: String? = null,
    val safeZonePreset: SafeZonePreset = SafeZonePreset.REELS_9_16
)

@Serializable
data class CloudEngineSettings(
    val githubToken: String = "",
    val githubUsername: String = "",
    val repoName: String = "forge-render-engine",
    val branch: String = "main",
    val workflowFile: String = "forge-render.yml",
    val workspaceDir: String = "remotion-engine",
    val geminiApiKey: String = "",
    val pexelsApiKey: String = "",
    val elevenLabsApiKey: String = "",
    val falApiKey: String = ""
) {
    fun toGitHubConfig(): GitHubConfig = GitHubConfig(
        token = githubToken,
        owner = githubUsername,
        repo = repoName.ifBlank { "forge-render-engine" },
        branch = branch.ifBlank { "main" },
        workflowFile = workflowFile.ifBlank { "forge-render.yml" },
        workspaceDir = workspaceDir.ifBlank { "remotion-engine" }
    )

    fun isGitHubReady(): Boolean =
        githubToken.isNotBlank() && githubUsername.isNotBlank() && repoName.isNotBlank()
}

@Serializable
data class AiConfig(
    val provider: LlmProvider = LlmProvider.DEMO,
    val model: String = LlmProvider.DEMO.defaultModel,
    val anthropicApiKey: String = "",
    val geminiApiKey: String = "",
    val openAiApiKey: String = "",
    val openAiBaseUrl: String = "https://api.openai.com/v1",
    val hasExplicitProviderChoice: Boolean = false
) {
    fun activeApiKey(): String = when (provider) {
        LlmProvider.DEMO -> "demo"
        LlmProvider.ANTHROPIC -> anthropicApiKey
        LlmProvider.GEMINI -> geminiApiKey
        LlmProvider.OPENAI -> openAiApiKey
    }

    fun isConfigured(): Boolean = provider == LlmProvider.DEMO || activeApiKey().isNotBlank()
}

@Serializable
data class GitHubConfig(
    val token: String = "",
    val owner: String = "",
    val repo: String = "forge-render-engine",
    val branch: String = "main",
    val workflowFile: String = "forge-render.yml",
    val workspaceDir: String = "remotion-engine"
) {
    fun isConfigured(): Boolean =
        token.isNotBlank() && owner.isNotBlank() && repo.isNotBlank()

    fun repoSlug(): String = if (owner.isNotBlank() && repo.isNotBlank()) "$owner/$repo" else "Not connected"
}

@Serializable
data class WorkspaceFile(
    val path: String,
    val content: String,
    val language: String = inferLanguage(path),
    val lastModifiedMs: Long = System.currentTimeMillis(),
    val lastDiff: String? = null
) {
    companion object {
        fun inferLanguage(path: String): String = when {
            path.endsWith(".tsx") || path.endsWith(".ts") -> "typescript"
            path.endsWith(".json") -> "json"
            path.endsWith(".py") -> "python"
            path.endsWith(".sh") -> "bash"
            path.endsWith(".md") -> "markdown"
            path.endsWith(".mjs") || path.endsWith(".js") -> "javascript"
            path.endsWith(".yml") || path.endsWith(".yaml") -> "yaml"
            else -> "text"
        }
    }
}

@Serializable
enum class AttachmentKind { VIDEO, IMAGE, AUDIO }

@Serializable
data class MediaAttachment(
    val id: String = UUID.randomUUID().toString().take(8),
    val displayName: String,
    val repoRelativePath: String,
    val localFilePath: String,
    val mimeType: String,
    val kind: AttachmentKind,
    val sizeBytes: Long = 0L
)

@Serializable
data class ColorGradeSpec(
    val brightness: Float = 0.0f,
    val contrast: Float = 1.04f,
    val saturation: Float = 1.08f,
    val vignette: Boolean = false
)

@Serializable
data class SubtitleCue(
    val startSec: Float,
    val endSec: Float,
    val text: String
)

@Serializable
data class FfmpegPipelineSpec(
    val inputAssetPath: String = "",
    val trimStartSec: Float = 0.0f,
    val trimEndSec: Float? = null,
    val speedFactor: Float = 1.0f,
    val normalizeAudio: Boolean = true,
    val fadeInSec: Float = 0.35f,
    val fadeOutSec: Float = 0.45f,
    val colorGrade: ColorGradeSpec = ColorGradeSpec(),
    val subtitles: List<SubtitleCue> = emptyList()
)

@Serializable
data class StoryboardScene(
    val id: String = UUID.randomUUID().toString().take(6),
    val title: String,
    val headline: String,
    val subheadline: String = "",
    val startFrame: Int,
    val endFrame: Int,
    val transition: String = "spring-slide",
    val accentHex: String = "#FF6B4A",
    val backgroundHex: String = "#090B12",
    val visualNotes: String = ""
)

@Serializable
data class StoryboardPlan(
    val title: String,
    val compositionId: String = "Main",
    val fps: Int = 30,
    val width: Int = 1080,
    val height: Int = 1920,
    val totalFrames: Int = 600,
    val scenes: List<StoryboardScene> = emptyList(),
    val audioMood: String = "Warm synth pulse + ducked voiceover"
)

@Serializable
enum class ToolCallStatus { RUNNING, SUCCEEDED, FAILED, AWAITING_APPROVAL }

@Serializable
data class ToolCallRecord(
    val id: String = UUID.randomUUID().toString().take(8),
    val toolName: String,
    val inputSummary: String,
    val outputSummary: String = "",
    val diffPreview: String? = null,
    val status: ToolCallStatus = ToolCallStatus.RUNNING,
    val durationMs: Long = 0L
)

@Serializable
enum class MessageRole { USER, ASSISTANT, SYSTEM_EVENT }

@Serializable
data class AgentMessage(
    val id: String = UUID.randomUUID().toString().take(10),
    val role: MessageRole,
    val content: String,
    val thinking: String? = null,
    val toolCalls: List<ToolCallRecord> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
enum class CloudRunStatus {
    QUEUED,
    IN_PROGRESS,
    COMPLETED_SUCCESS,
    COMPLETED_FAILURE,
    CANCELLED
}

@Serializable
enum class PipelineStage(val label: String, val index: Int) {
    PLANNING("Planning", 0),
    VOICE_BROLL("Voice & B-Roll", 1),
    FFMPEG_CUT("FFmpeg Cut", 2),
    REMOTION_RENDER("Remotion Render", 3),
    VISUAL_QA("Visual QA", 4),
    DONE("Done", 5);

    companion object {
        fun fromStepName(stepName: String?, runStatus: CloudRunStatus): PipelineStage {
            if (runStatus == CloudRunStatus.COMPLETED_SUCCESS) return DONE
            val lower = stepName?.lowercase().orEmpty()
            return when {
                "visual qa" in lower || "verification" in lower -> VISUAL_QA
                "remotion" in lower || "codegen" in lower -> REMOTION_RENDER
                "ffmpeg" in lower || "rough-cut" in lower -> FFMPEG_CUT
                "voice" in lower || "assets" in lower -> VOICE_BROLL
                else -> PLANNING
            }
        }
    }
}

@Serializable
data class CloudJobStep(
    val name: String,
    val status: String,
    val conclusion: String? = null,
    val number: Int = 0
)

@Serializable
data class QaReport(
    val framesInspected: List<String> = emptyList(),
    val needsFix: Boolean = false,
    val verdict: String = "",
    val patchApplied: Boolean = false
)

@Serializable
data class RenderReport(
    val jobId: String = "",
    val status: String = "",
    val stage: String = "",
    val outputFile: String = "",
    val durationSec: Double = 0.0,
    val width: Int = 0,
    val height: Int = 0,
    val videoCodec: String = "",
    val hasAudio: Boolean = false,
    val fileSizeBytes: Long = 0L,
    val framesExtracted: Int = 0,
    val error: String? = null
)

@Serializable
data class CloudRenderJob(
    val jobId: String,
    val projectId: String,
    val runId: Long? = null,
    val htmlUrl: String? = null,
    val status: CloudRunStatus = CloudRunStatus.QUEUED,
    val currentStage: PipelineStage = PipelineStage.PLANNING,
    val directorMode: DirectorMode = DirectorMode.AUTONOMOUS,
    val topic: String = "",
    val voiceId: String = "en-US-AndrewNeural",
    val compositionId: String = "Main",
    val renderMode: RenderMode = RenderMode.REMOTION_THEN_FFMPEG,
    val codec: RenderCodec = RenderCodec.H264,
    val crf: Int = 18,
    val fps: Int = 30,
    val width: Int = 1080,
    val height: Int = 1920,
    val steps: List<CloudJobStep> = emptyList(),
    val localVideoPath: String? = null,
    val localFramePaths: List<String> = emptyList(),
    val qaReport: QaReport? = null,
    val report: RenderReport? = null,
    val diagnosticsMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
enum class AgentPhase {
    IDLE,
    THINKING,
    EXECUTING_TOOL,
    AWAITING_APPROVAL,
    RENDERING_CLOUD,
    SELF_HEALING,
    COMPLETED,
    ERROR
}

@Serializable
data class ForgeProject(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val directorMode: DirectorMode = DirectorMode.AUTONOMOUS,
    val aspectRatio: VideoAspectRatio = VideoAspectRatio.PORTRAIT_9_16,
    val fps: Int = 30,
    val durationSec: Int = 20,
    val voiceId: String = "en-US-AndrewNeural",
    val codec: RenderCodec = RenderCodec.H264,
    val crf: Int = 18,
    val renderMode: RenderMode = RenderMode.REMOTION_THEN_FFMPEG,
    val executionMode: ExecutionMode = ExecutionMode.AUTONOMOUS,
    val compositionId: String = "Main",
    val files: List<WorkspaceFile> = emptyList(),
    val attachments: List<MediaAttachment> = emptyList(),
    val storyboard: StoryboardPlan? = null,
    val ffmpegPipeline: FfmpegPipelineSpec = FfmpegPipelineSpec(),
    val messages: List<AgentMessage> = emptyList(),
    val renderJobs: List<CloudRenderJob> = emptyList(),
    val activeVideoPath: String? = null,
    val lastPrompt: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun findFile(path: String): WorkspaceFile? =
        files.firstOrNull { it.path == path }
}

data class StarterTemplate(
    val id: String,
    val title: String,
    val badge: String,
    val prompt: String,
    val aspectRatio: VideoAspectRatio,
    val durationSec: Int,
    val renderMode: RenderMode
)
