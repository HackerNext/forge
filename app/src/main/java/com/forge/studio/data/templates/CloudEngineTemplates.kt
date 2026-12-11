package com.forge.studio.data.templates

import android.content.Context
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.AgentSkillPack
import com.forge.studio.domain.model.BrandKit
import com.forge.studio.domain.model.DirectorMode
import com.forge.studio.domain.model.DirectorPlanArtifact
import com.forge.studio.domain.model.ExecutionMode
import com.forge.studio.domain.model.FfmpegPipelineSpec
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.LearnedRule
import com.forge.studio.domain.model.RenderMode
import com.forge.studio.domain.model.ResearchBriefArtifact
import com.forge.studio.domain.model.StarterTemplate
import com.forge.studio.domain.model.StoryboardPlan
import com.forge.studio.domain.model.StoryboardScene
import com.forge.studio.domain.model.VideoAspectRatio
import com.forge.studio.domain.model.WorkspaceFile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID

object CloudEngineTemplates {

    private val prettyJson = Json {
        encodeDefaults = true
        prettyPrint = true
    }

    val starterTemplates: List<StarterTemplate> = listOf(
        StarterTemplate(
            id = "autonomous-launch",
            title = "AI Product Launch Reel",
            badge = "9:16 Autonomous",
            prompt = "Create a high-craft 20-second vertical launch reel explaining why coding videos via Remotion + FFmpeg beats manual timelines, with energetic hook, B-roll contrast, and kinetic word captions.",
            aspectRatio = VideoAspectRatio.PORTRAIT_9_16,
            durationSec = 20,
            renderMode = RenderMode.REMOTION_THEN_FFMPEG
        ),
        StarterTemplate(
            id = "youtube-explainer",
            title = "Founder YouTube Deep Dive",
            badge = "16:9 Widescreen",
            prompt = "Produce a 30-second 16:9 explainer about autonomous AI video directors with neural voiceover, subtle ambient underscore ducking, Ken Burns motion, and crisp callout cards.",
            aspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
            durationSec = 30,
            renderMode = RenderMode.REMOTION_THEN_FFMPEG
        ),
        StarterTemplate(
            id = "footage-roughcut",
            title = "Camera Clip Rough-Cut",
            badge = "Footage Mode",
            prompt = "Strip dead air and awkward pauses from my uploaded raw footage, normalize audio to -16 LUFS, apply subtle punch-in zooms on key phrases, and burn kinetic captions.",
            aspectRatio = VideoAspectRatio.PORTRAIT_9_16,
            durationSec = 20,
            renderMode = RenderMode.FFMPEG_ONLY
        )
    )

    fun createStarterProject(
        name: String,
        aspectRatio: VideoAspectRatio = VideoAspectRatio.PORTRAIT_9_16,
        fps: Int = 30,
        durationSec: Int = 20,
        renderMode: RenderMode = RenderMode.REMOTION_THEN_FFMPEG
    ): ForgeProject {
        val totalFrames = fps * durationSec
        val pipeline = FfmpegPipelineSpec()
        val storyboard = StoryboardPlan(
            title = name,
            compositionId = "Main",
            fps = fps,
            width = aspectRatio.width,
            height = aspectRatio.height,
            totalFrames = totalFrames,
            scenes = listOf(
                StoryboardScene(
                    title = "Hook",
                    headline = "STOP EDITING BY HAND",
                    subheadline = "Autonomous Remotion + FFmpeg",
                    startFrame = 0,
                    endFrame = totalFrames / 3,
                    transition = "spring-expo",
                    accentHex = "#FF6B4A",
                    backgroundHex = "#090B12"
                ),
                StoryboardScene(
                    title = "Engine",
                    headline = "SKILL-DRIVEN MOTION",
                    subheadline = "Voice • B-Roll • Rough-Cut",
                    startFrame = totalFrames / 3,
                    endFrame = (totalFrames * 2) / 3,
                    transition = "ken-burns",
                    accentHex = "#38BDF8",
                    backgroundHex = "#0F172A"
                ),
                StoryboardScene(
                    title = "QA",
                    headline = "SELF-VERIFIED RENDER",
                    subheadline = "10% / 50% / 90% Gemini Vision QA",
                    startFrame = (totalFrames * 2) / 3,
                    endFrame = totalFrames,
                    transition = "fade-out",
                    accentHex = "#10D9A1",
                    backgroundHex = "#090E17"
                )
            )
        )

        val files = defaultWorkspaceFiles(
            width = aspectRatio.width,
            height = aspectRatio.height,
            fps = fps,
            totalFrames = totalFrames,
            pipeline = pipeline
        )

        return ForgeProject(
            id = UUID.randomUUID().toString().take(8),
            name = name,
            directorMode = if (renderMode == RenderMode.FFMPEG_ONLY) DirectorMode.FOOTAGE_ASSETS else DirectorMode.AUTONOMOUS,
            aspectRatio = aspectRatio,
            fps = fps,
            durationSec = durationSec,
            renderMode = renderMode,
            compositionId = "Main",
            files = files,
            storyboard = storyboard,
            ffmpegPipeline = pipeline,
            messages = emptyList()
        )
    }

    /**
     * Lightweight mission-scoped dispatch bundle committed before workflow_dispatch.
     * Preserves any custom forge-render.yml / forge_agent.py already living on HackerNext/forge-render-engine.
     */
    fun buildMissionDispatchBundle(
        workspaceDir: String,
        enabledSkills: List<AgentSkillPack>,
        brandKit: BrandKit,
        learnedRules: List<LearnedRule>,
        jobId: String,
        project: ForgeProject,
        topic: String,
        planArtifact: DirectorPlanArtifact?,
        researchBrief: ResearchBriefArtifact?,
        executionMode: ExecutionMode
    ): Pair<Map<String, String>, Map<String, String>> {
        val dir = workspaceDir.trim('/').ifBlank { "work" }
        val textFiles = linkedMapOf<String, String>()
        val base64Files = linkedMapOf<String, String>()

        val activeRules = learnedRules.filter { it.enabled }
        val activeSkillSlugs = enabledSkills.filter { it.enabled }.map { it.slug }
        val cleanTopicArg = if (topic.trimStart().startsWith("Topic:", ignoreCase = true)) "" else topic
        val exactTopic = ProjectLifecycle.resolveMissionTopic(project, cleanTopicArg).ifBlank { topic }
        val planSummary = ProjectLifecycle.buildCloudPlanSummary(project, activeRules, exactTopic)

        val jobSpecJson = prettyJson.encodeToString(
            buildJsonObject {
                put("job_id", jobId)
                put("mode", project.directorMode.cliMode)
                put("stack_mode", project.renderStack.cliValue)
                put("execution_mode", executionMode.cliValue)
                put("reference_url", project.referenceUrl.trim())
                put("model_id", project.selectedGeminiModelId)
                put("prompt", topic)
                put("topic", exactTopic)
                put("title", project.name)
                put("aspectRatio", project.aspectRatio.label)
                put("aspect_ratio", project.aspectRatio.label)
                put("width", project.aspectRatio.width)
                put("height", project.aspectRatio.height)
                put("fps", project.fps)
                put("durationSec", project.durationSec)
                put("duration_sec", project.durationSec)
                put("voice", project.voiceId)
                put("plan_summary", planSummary)
                putJsonArray("activeSkills") {
                    activeSkillSlugs.forEach { add(it) }
                }
                putJsonArray("learnedRules") {
                    activeRules.forEach { add(it.ruleText) }
                }
            }
        )
        textFiles["$dir/job_spec.json"] = jobSpecJson
        textFiles["$dir/brand_kit.json"] = prettyJson.encodeToString(brandKit)
        textFiles["$dir/learned_rules.json"] = prettyJson.encodeToString(activeRules)
        if (planArtifact != null) {
            textFiles["$dir/locked_plan.json"] = prettyJson.encodeToString(planArtifact)
        }
        if (researchBrief != null) {
            textFiles["$dir/research_brief.json"] = prettyJson.encodeToString(researchBrief)
        }

        enabledSkills.filter { it.enabled }.forEach { skill ->
            val roots = listOf(".agents/skills/${skill.slug}", ".claude/skills/${skill.slug}")
            skill.files.forEach { entry ->
                val rel = entry.relativePath.trimStart('/')
                roots.forEach { root ->
                    val repoPath = "$root/$rel"
                    if (entry.isBinaryBase64) {
                        base64Files[repoPath] = entry.content
                    } else {
                        textFiles[repoPath] = entry.content
                    }
                }
            }
        }

        return textFiles to base64Files
    }

    fun defaultWorkspaceFiles(
        width: Int = 1080,
        height: Int = 1920,
        fps: Int = 30,
        totalFrames: Int = 600,
        pipeline: FfmpegPipelineSpec = FfmpegPipelineSpec()
    ): List<WorkspaceFile> {
        return listOf(
            WorkspaceFile("package.json", packageJsonTemplate()),
            WorkspaceFile("tsconfig.json", tsconfigTemplate()),
            WorkspaceFile("remotion.config.ts", remotionConfigTemplate()),
            WorkspaceFile("src/index.ts", indexTsTemplate()),
            WorkspaceFile("src/Root.tsx", rootTsxTemplate(width, height, fps, totalFrames)),
            WorkspaceFile("src/MainVideo.tsx", mainVideoTsxTemplate()),
            WorkspaceFile("src/storyboard.json", storyboardJsonTemplate()),
            WorkspaceFile("public/captions.json", captionsJsonTemplate()),
            WorkspaceFile("public/assets_manifest.json", assetsManifestJsonTemplate()),
            WorkspaceFile("ffmpeg/pipeline.json", prettyJson.encodeToString(pipeline))
        )
    }

    fun readAssetTemplate(context: Context, assetName: String): String {
        return context.assets.open("cloud_templates/$assetName").bufferedReader().use { it.readText() }
    }

    /**
     * Generates the full file map pushed to `forge-render-engine` on GitHub:
     * - `.github/workflows/forge-render.yml`
     * - `forge_agent.py` & `requirements.txt`
     * - Enabled skills mirrored to BOTH `.agents/skills/<slug>/` AND `.claude/skills/<slug>/`
     * - `remotion-engine/` runtime files & `brand/brand_kit.json` + `job_spec.json`
     */
    fun buildFullCloudSyncBundle(
        context: Context,
        workspaceDir: String,
        enabledSkills: List<AgentSkillPack>,
        brandKit: BrandKit,
        jobId: String = "bootstrap",
        directorMode: DirectorMode = DirectorMode.AUTONOMOUS,
        topic: String = "Autonomous AI Video Creation with Forge",
        title: String = topic,
        width: Int = 1080,
        height: Int = 1920,
        aspectRatioLabel: String = inferAspectRatioLabel(width, height),
        fps: Int = 30,
        durationSec: Int = 20,
        voiceId: String = "en-US-AndrewNeural",
        ffmpegPipeline: FfmpegPipelineSpec = FfmpegPipelineSpec(),
        workspaceFiles: List<WorkspaceFile> = emptyList(),
        preserveCustomTsx: Boolean = false
    ): Pair<Map<String, String>, Map<String, String>> {
        val dir = workspaceDir.trim('/')
        val textFiles = linkedMapOf<String, String>()
        val base64Files = linkedMapOf<String, String>()

        textFiles[".github/workflows/forge-render.yml"] = readAssetTemplate(context, "forge-render.yml")
        textFiles["forge_agent.py"] = readAssetTemplate(context, "forge_agent.py")
        textFiles["requirements.txt"] = readAssetTemplate(context, "requirements.txt")

        textFiles["$dir/package.json"] = readAssetTemplate(context, "package.json")
        textFiles["$dir/tsconfig.json"] = readAssetTemplate(context, "tsconfig.json")
        textFiles["$dir/remotion.config.ts"] = remotionConfigTemplate()
        textFiles["$dir/src/index.ts"] = indexTsTemplate()
        textFiles["$dir/src/Root.tsx"] = rootTsxTemplate(width, height, fps, fps * durationSec)
        textFiles["$dir/src/MainVideo.tsx"] = readAssetTemplate(context, "MainVideo.tsx")
        textFiles["$dir/src/storyboard.json"] = readAssetTemplate(context, "storyboard.json")
        textFiles["$dir/public/captions.json"] = readAssetTemplate(context, "captions.json")
        textFiles["$dir/public/assets_manifest.json"] = readAssetTemplate(context, "assets_manifest.json")
        textFiles["$dir/ffmpeg/pipeline.json"] = prettyJson.encodeToString(ffmpegPipeline)

        if (preserveCustomTsx && workspaceFiles.isNotEmpty()) {
            workspaceFiles.forEach { file ->
                val repoPath = if (file.path.startsWith(".github/") || file.path.startsWith("$dir/")) {
                    file.path
                } else {
                    "$dir/${file.path.trimStart('/')}"
                }
                textFiles[repoPath] = file.content
            }
        }

        val brandJson = prettyJson.encodeToString(brandKit)
        textFiles["$dir/brand/brand_kit.json"] = brandJson

        val activeSkillSlugs = enabledSkills.filter { it.enabled }.map { it.slug }
        val resolvedTitle = title.trim().ifBlank { topic.take(60) }
        val jobSpecJson = prettyJson.encodeToString(
            buildJsonObject {
                put("job_id", jobId)
                put("mode", directorMode.cliMode)
                put("stack_mode", "auto")
                put("execution_mode", "review")
                put("reference_url", "")
                put("model_id", "gemini-4-hydrogen")
                put("prompt", topic)
                put("topic", topic)
                put("title", resolvedTitle)
                put("aspectRatio", aspectRatioLabel)
                put("aspect_ratio", aspectRatioLabel)
                put("width", width)
                put("height", height)
                put("fps", fps)
                put("durationSec", durationSec)
                put("duration_sec", durationSec)
                put("voice", voiceId)
                putJsonArray("activeSkills") {
                    activeSkillSlugs.forEach { add(it) }
                }
                put("preserve_custom_tsx", preserveCustomTsx)
            }
        )
        textFiles["$dir/job_spec.json"] = jobSpecJson

        // Mirror every enabled skill to BOTH .agents/skills/<slug>/ and .claude/skills/<slug>/
        enabledSkills.filter { it.enabled }.forEach { skill ->
            val roots = listOf(".agents/skills/${skill.slug}", ".claude/skills/${skill.slug}")
            skill.files.forEach { entry ->
                val rel = entry.relativePath.trimStart('/')
                roots.forEach { root ->
                    val repoPath = "$root/$rel"
                    if (entry.isBinaryBase64) {
                        base64Files[repoPath] = entry.content
                    } else {
                        textFiles[repoPath] = entry.content
                    }
                }
            }
        }

        return textFiles to base64Files
    }

    private fun inferAspectRatioLabel(width: Int, height: Int): String = when {
        width == height -> "1:1"
        height > width -> "9:16"
        else -> "16:9"
    }

    fun packageJsonTemplate(): String = """
{
  "name": "forge-render-engine",
  "version": "2.0.0",
  "private": true,
  "description": "Cloud Remotion v4 + FFmpeg autonomous video engine managed by Forge Android",
  "scripts": {
    "build": "remotion bundle src/index.ts",
    "typecheck": "tsc --noEmit",
    "render": "remotion render src/index.ts Main out/final_reel.mp4"
  },
  "dependencies": {
    "react": "^18.3.1",
    "react-dom": "^18.3.1",
    "remotion": "4.0.234",
    "@remotion/cli": "4.0.234"
  },
  "devDependencies": {
    "@types/react": "^18.3.12",
    "@types/react-dom": "^18.3.1",
    "typescript": "^5.6.3"
  }
}
""".trimIndent() + "\n"

    fun tsconfigTemplate(): String = """
{
  "compilerOptions": {
    "target": "ES2022",
    "module": "CommonJS",
    "moduleResolution": "node",
    "lib": ["dom", "es2022"],
    "jsx": "react-jsx",
    "strict": true,
    "esModuleInterop": true,
    "skipLibCheck": true,
    "forceConsistentCasingInFileNames": true,
    "resolveJsonModule": true,
    "noEmit": true
  },
  "include": ["src/**/*"]
}
""".trimIndent() + "\n"

    fun remotionConfigTemplate(): String = """
import { Config } from '@remotion/cli/config';

Config.setVideoImageFormat('jpeg');
Config.setOverwriteOutput(true);
""".trimIndent() + "\n"

    fun indexTsTemplate(): String = """
import { registerRoot } from 'remotion';
import { RemotionRoot } from './Root';

registerRoot(RemotionRoot);
""".trimIndent() + "\n"

    fun rootTsxTemplate(width: Int, height: Int, fps: Int, totalFrames: Int): String = """
import React from 'react';
import { Composition } from 'remotion';
import { MainVideo } from './MainVideo';

export const RemotionRoot: React.FC = () => {
  return (
    <>
      <Composition
        id="Main"
        component={MainVideo}
        durationInFrames=$totalFrames
        fps=$fps
        width=$width
        height=$height
      />
    </>
  );
};
""".trimIndent() + "\n"

    fun mainVideoTsxTemplate(): String {
        val d = '$'
        return """
import React from 'react';
import {
  AbsoluteFill,
  Audio,
  Easing,
  Img,
  OffthreadVideo,
  Sequence,
  interpolate,
  spring,
  staticFile,
  useCurrentFrame,
  useVideoConfig,
} from 'remotion';
import storyboardRaw from './storyboard.json';
import captionsRaw from '../public/captions.json';
import manifestRaw from '../public/assets_manifest.json';

export interface CaptionWord {
  word: string;
  startSec: number;
  endSec: number;
}

interface SeriesPoint {
  label: string;
  value: number;
}

interface VisualSpec {
  metric?: string;
  metric_label?: string;
  progress_pct?: number;
  unit?: string;
  series?: SeriesPoint[];
  diagram_label?: string;
  nodes?: string[];
  items?: string[];
  left_title?: string;
  left_points?: string[];
  right_title?: string;
  right_points?: string[];
}

interface StoryScene {
  id: string;
  start_sec: number;
  duration_sec: number;
  headline: string;
  subtext?: string;
  layout_mode?: string;
  graphic_archetype?: string;
  visual_type?: string;
  visual_spec?: VisualSpec;
  broll_focus?: string;
  camera_motion?: string;
  transition_in?: string;
  sfx_cue?: string;
  broll_file?: string;
}

interface VisualTheme {
  surface_mode?: string;
  primary_hex?: string;
  accent_hex?: string;
  bg_hex?: string;
  text_hex?: string;
  muted_hex?: string;
  typography_style?: string;
}

interface StoryboardData {
  title: string;
  mood?: string;
  has_voiceover?: boolean;
  has_bgm?: boolean;
  has_brand_logo?: boolean;
  creative_direction?: {
    genre?: string;
    tone?: string;
    visual_theme?: VisualTheme;
  };
  scenes: StoryScene[];
}

interface ManifestEntry {
  sceneId: string;
  clipPath: string;
  sfxPath?: string;
  source?: string;
  brollFocus?: string;
  mediaType?: string;
}

const DEFAULT_PRIMARY = '#FF6B4A';
const DEFAULT_ACCENT = '#38BDF8';
const DEFAULT_BG = '#090B12';
const WATERMARK = 'FORGE STUDIO';

const isImageAsset = (clipPath: string): boolean => /\.(jpe?g|png|webp|avif)$/i.test(clipPath);

const pickFontStack = (typographyStyle?: string): string => {
  switch (typographyStyle) {
    case 'editorial_serif':
      return "'Georgia', 'Liberation Serif', serif";
    case 'condensed_bold':
      return "'Arial Narrow', 'Impact', 'Liberation Sans', sans-serif";
    case 'tech_mono':
      return "'Inter', 'Liberation Sans', sans-serif";
    default:
      return "'Inter', 'Liberation Sans', system-ui, -apple-system, sans-serif";
  }
};

export const KineticCaptions: React.FC<{ captions: CaptionWord[] }> = ({ captions }) => {
  const frame = useCurrentFrame();
  const { fps, height } = useVideoConfig();
  if (!captions || captions.length === 0) return null;

  const currentSec = frame / fps;
  let activeIdx = captions.findIndex((w: CaptionWord) => currentSec >= w.startSec && currentSec <= w.endSec);
  if (activeIdx < 0) {
    for (let i = captions.length - 1; i >= 0; i--) {
      if (captions[i].startSec <= currentSec) {
        activeIdx = i;
        break;
      }
    }
  }
  if (activeIdx < 0) {
    activeIdx = 0;
  }

  const chunkSize = 3;
  const chunkStart = Math.floor(activeIdx / chunkSize) * chunkSize;
  const chunkWords = captions.slice(chunkStart, chunkStart + chunkSize);
  const bottomOffset = height >= 1400 ? 220 : 88;
  const isPortrait = height >= 1200;

  return (
    <div
      style={{
        position: 'absolute',
        bottom: bottomOffset,
        left: 0,
        right: 0,
        display: 'flex',
        justifyContent: 'center',
        pointerEvents: 'none',
        zIndex: 40,
      }}
    >
      <div
        style={{
          maxWidth: '88%',
          display: 'flex',
          flexWrap: 'wrap',
          justifyContent: 'center',
          alignItems: 'center',
          gap: '8px 12px',
          padding: '12px 22px',
          borderRadius: 20,
          backgroundColor: 'rgba(8, 10, 16, 0.72)',
          border: '1px solid rgba(255, 255, 255, 0.16)',
          boxShadow: '0 14px 36px rgba(0, 0, 0, 0.65)',
        }}
      >
        {chunkWords.map((w: CaptionWord, idx: number) => {
          const globalIdx = chunkStart + idx;
          const isCurrent = globalIdx === activeIdx;
          return (
            <span
              key={`${d}{w.startSec}-${d}{globalIdx}`}
              style={{
                display: 'inline-block',
                fontFamily: "'Arial Narrow', 'Impact', 'Inter', sans-serif",
                fontWeight: 900,
                fontSize: isPortrait ? (isCurrent ? 44 : 40) : (isCurrent ? 36 : 33),
                lineHeight: 1.12,
                letterSpacing: 0.4,
                textTransform: 'uppercase',
                color: '#FFFFFF',
                backgroundColor: isCurrent ? '#FF5500' : 'transparent',
                padding: isCurrent ? '6px 16px' : '6px 4px',
                borderRadius: 12,
                transform: isCurrent ? 'scale(1.06)' : 'scale(1)',
                boxShadow: isCurrent ? '0 6px 20px rgba(255, 85, 0, 0.55)' : 'none',
                textShadow: '0 3px 12px rgba(0, 0, 0, 0.96), 0 1px 4px rgba(0, 0, 0, 0.98)',
                wordBreak: 'break-word',
              }}
            >
              {w.word}
            </span>
          );
        })}
      </div>
    </div>
  );
};

const AnimatedChartGraphic: React.FC<{
  spec?: VisualSpec;
  primary: string;
  accent: string;
  isBar: boolean;
  index: number;
}> = ({ spec, primary, accent, isBar, index }) => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();
  const safeDur = Math.max(20, durationInFrames);
  const drawProg = interpolate(frame, [0, Math.max(12, Math.min(44, safeDur - 4))], [0, 1], {
    easing: Easing.bezier(0.22, 1, 0.36, 1),
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  });
  const pulse = 0.92 + 0.08 * Math.sin(frame * 0.14);

  const series: SeriesPoint[] =
    spec?.series && spec.series.length >= 2
      ? spec.series.slice(0, 6)
      : [
          { label: 'P1', value: 28 },
          { label: 'P2', value: 52 },
          { label: 'P3', value: 78 },
          { label: 'P4', value: 118 },
        ];
  const maxVal = Math.max(1, ...series.map((s: SeriesPoint) => Number(s.value) || 1));
  const chartW = 680;
  const chartH = 190;
  const padX = 48;
  const padY = 26;

  const points = series.map((pt: SeriesPoint, i: number) => {
    const x = padX + (i * (chartW - padX * 2)) / Math.max(1, series.length - 1);
    const y = chartH - padY - ((Number(pt.value) || 0) / maxVal) * (chartH - padY * 2 - 12);
    return { x, y, label: pt.label, value: pt.value };
  });

  const linePath = points.map((p, i) => `${d}{i === 0 ? 'M' : 'L'} ${d}{p.x.toFixed(1)} ${d}{p.y.toFixed(1)}`).join(' ');
  const areaPath = `${d}{linePath} L ${d}{points[points.length - 1].x.toFixed(1)} ${d}{chartH - padY} L ${d}{points[0].x.toFixed(1)} ${d}{chartH - padY} Z`;
  const gradId = `chartArea-${d}{index}`;

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 800,
        marginTop: 22,
        padding: '20px 24px',
        borderRadius: 24,
        backgroundColor: 'rgba(11, 15, 26, 0.78)',
        border: `1px solid ${d}{accent}55`,
        boxShadow: `0 20px 44px rgba(0, 0, 0, 0.45)`,
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 10 }}>
        <span style={{ color: accent, fontSize: 18, fontWeight: 800, letterSpacing: 2 }}>
          {spec?.metric_label || spec?.diagram_label || 'LIVE TRAJECTORY'}
        </span>
        <span style={{ color: '#F8FAFC', fontSize: 32, fontWeight: 900, transform: `scale(${d}{pulse})` }}>
          {spec?.metric || `${d}{series[series.length - 1].value}${d}{spec?.unit || '%'}`}
        </span>
      </div>
      <svg width="680" height="190" viewBox="0 0 680 190" style={{ width: '100%', height: 'auto' }}>
        <defs>
          <linearGradient id={gradId} x1="0%" y1="0%" x2="0%" y2="100%">
            <stop offset="0%" stopColor={primary} stopOpacity="0.48" />
            <stop offset="100%" stopColor={accent} stopOpacity="0.02" />
          </linearGradient>
        </defs>
        {[0.25, 0.5, 0.75].map((r: number, i: number) => (
          <line
            key={i}
            x1={padX}
            y1={padY + r * (chartH - padY * 2)}
            x2={chartW - padX}
            y2={padY + r * (chartH - padY * 2)}
            stroke="rgba(255,255,255,0.10)"
            strokeDasharray="6 6"
          />
        ))}
        {isBar ? (
          points.map((p, i: number) => {
            const barSpr = spring({ frame: Math.max(0, frame - i * 4), fps, config: { damping: 14, stiffness: 120 } });
            const targetH = Math.max(12, chartH - padY - p.y);
            const h = targetH * barSpr;
            return (
              <g key={i}>
                <rect
                  x={p.x - 24}
                  y={chartH - padY - h}
                  width="48"
                  height={h}
                  rx="10"
                  fill={i % 2 === 0 ? primary : accent}
                />
                <text x={p.x} y={chartH - 4} fill="#CBD5E1" fontSize="15" fontWeight="700" textAnchor="middle">
                  {p.label.slice(0, 8)}
                </text>
              </g>
            );
          })
        ) : (
          <>
            <path d={areaPath} fill={`url(#${d}{gradId})`} opacity={drawProg} />
            <path
              d={linePath}
              fill="none"
              stroke={primary}
              strokeWidth="5"
              strokeLinecap="round"
              strokeLinejoin="round"
              strokeDasharray="1200"
              strokeDashoffset={1200 * (1 - drawProg)}
            />
            {points.map((p, i: number) => {
              const show = spring({ frame: Math.max(0, frame - i * 5), fps, config: { damping: 14, stiffness: 130 } });
              return (
                <g key={i} opacity={show}>
                  <circle cx={p.x} cy={p.y} r="8" fill={accent} stroke="#FFFFFF" strokeWidth="2.5" />
                  <text x={p.x} y={chartH - 4} fill="#CBD5E1" fontSize="15" fontWeight="700" textAnchor="middle">
                    {p.label.slice(0, 8)}
                  </text>
                </g>
              );
            })}
          </>
        )}
      </svg>
    </div>
  );
};

const AnimatedSvgDiagram: React.FC<{ spec?: VisualSpec; primary: string; accent: string; index: number }> = ({
  spec,
  primary,
  accent,
  index,
}) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const nodes = spec?.nodes && spec.nodes.length >= 2 ? spec.nodes.slice(0, 4) : ['HOOK', 'CRAFT', 'SYNC', 'DELIVER'];
  const sweep = interpolate(frame, [0, 42], [0, 1], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' });
  const orbitDeg = (frame * 1.6) % 360;
  const gradId = `forgePipeGrad-${d}{index}`;

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 820,
        marginTop: 22,
        padding: '16px 20px',
        borderRadius: 24,
        backgroundColor: 'rgba(11, 15, 26, 0.72)',
        border: `1px solid ${d}{accent}44`,
      }}
    >
      <svg width="760" height="220" viewBox="0 0 760 220" style={{ width: '100%', height: 'auto' }}>
        <defs>
          <linearGradient id={gradId} x1="0%" y1="0%" x2="100%" y2="0%">
            <stop offset="0%" stopColor={primary} />
            <stop offset="100%" stopColor={accent} />
          </linearGradient>
        </defs>
        <line
          x1="85"
          y1="110"
          x2={85 + 590 * sweep}
          y2="110"
          stroke={`url(#${d}{gradId})`}
          strokeWidth="6"
          strokeLinecap="round"
        />
        {nodes.map((label: string, i: number) => {
          const cx = 85 + (i * 590) / Math.max(1, nodes.length - 1);
          const nodeSpring = spring({ frame: Math.max(0, frame - i * 5), fps, config: { damping: 14, stiffness: 130 } });
          const r = 42 * (0.45 + 0.55 * nodeSpring);
          const strokeDash = 2 * Math.PI * 52;
          return (
            <g key={`${d}{label}-${d}{i}`} opacity={nodeSpring}>
              <circle
                cx={cx}
                cy="110"
                r="52"
                fill="none"
                stroke={i % 2 === 0 ? primary : accent}
                strokeWidth="2.5"
                strokeDasharray={`${d}{strokeDash * 0.65} ${d}{strokeDash}`}
                transform={`rotate(${d}{orbitDeg + i * 45} ${d}{cx} 110)`}
                opacity="0.75"
              />
              <circle cx={cx} cy="110" r={r} fill="rgba(15, 23, 42, 0.92)" stroke={accent} strokeWidth="3" />
              <text
                x={cx}
                y="116"
                fill="#F8FAFC"
                fontSize="15"
                fontWeight="800"
                textAnchor="middle"
                fontFamily="Inter, system-ui, sans-serif"
              >
                {label.slice(0, 10).toUpperCase()}
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
};

const SplitComparisonGraphic: React.FC<{ spec?: VisualSpec; accent: string; isPortrait: boolean }> = ({
  spec,
  accent,
  isPortrait,
}) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const leftSpring = spring({ frame, fps, config: { damping: 15, stiffness: 120 } });
  const rightSpring = spring({ frame: Math.max(0, frame - 6), fps, config: { damping: 14, stiffness: 130 } });
  const leftTitle = spec?.left_title || 'BEFORE';
  const rightTitle = spec?.right_title || 'AFTER';
  const leftPts = spec?.left_points && spec.left_points.length > 0 ? spec.left_points.slice(0, 3) : ['Slow process', 'High friction'];
  const rightPts = spec?.right_points && spec.right_points.length > 0 ? spec.right_points.slice(0, 3) : ['Automated flow', 'Precision results'];

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 840,
        display: 'flex',
        flexDirection: isPortrait ? 'column' : 'row',
        gap: 16,
        marginTop: 22,
        justifyContent: 'center',
      }}
    >
      <div
        style={{
          flex: 1,
          padding: '18px 20px',
          borderRadius: 20,
          backgroundColor: 'rgba(15, 23, 42, 0.80)',
          border: '1px solid rgba(255,255,255,0.16)',
          opacity: leftSpring,
          transform: `translateX(${d}{(1 - leftSpring) * -28}px)`,
          textAlign: 'left',
        }}
      >
        <div style={{ color: '#94A3B8', fontSize: 18, fontWeight: 800, letterSpacing: 2, marginBottom: 8 }}>{leftTitle}</div>
        {leftPts.map((pt: string, idx: number) => (
          <div key={idx} style={{ color: '#E2E8F0', fontSize: 24, fontWeight: 600, marginBottom: 6, wordBreak: 'break-word' }}>
            ✕ {pt}
          </div>
        ))}
      </div>
      <div
        style={{
          flex: 1,
          padding: '18px 20px',
          borderRadius: 20,
          backgroundColor: 'rgba(15, 23, 42, 0.88)',
          border: `2px solid ${d}{accent}`,
          boxShadow: `0 12px 32px ${d}{accent}33`,
          opacity: rightSpring,
          transform: `translateX(${d}{(1 - rightSpring) * 28}px)`,
          textAlign: 'left',
        }}
      >
        <div style={{ color: accent, fontSize: 18, fontWeight: 800, letterSpacing: 2, marginBottom: 8 }}>{rightTitle}</div>
        {rightPts.map((pt: string, idx: number) => (
          <div key={idx} style={{ color: '#FFFFFF', fontSize: 24, fontWeight: 700, marginBottom: 6, wordBreak: 'break-word' }}>
            ✓ {pt}
          </div>
        ))}
      </div>
    </div>
  );
};

const BrollHudGraphic: React.FC<{ spec?: VisualSpec; primary: string; accent: string }> = ({ spec, primary, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const bars = [0.45, 0.82, 0.65, 0.94, 0.58, 0.88, 0.72, 0.96, 0.62, 0.78];
  const cardSpring = spring({ frame: Math.max(0, frame - 4), fps, config: { damping: 14, stiffness: 125 } });
  const metric = spec?.metric || '100%';
  const label = spec?.metric_label || 'LIVE TELEMETRY';

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 780,
        marginTop: 22,
        padding: '20px 24px',
        borderRadius: 22,
        backgroundColor: 'rgba(9, 11, 18, 0.78)',
        border: `1px solid ${d}{accent}66`,
        opacity: cardSpring,
        transform: `translateY(${d}{(1 - cardSpring) * 20}px)`,
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
        <span style={{ color: accent, fontSize: 18, fontWeight: 800, letterSpacing: 2 }}>{label}</span>
        <span style={{ color: '#F8FAFC', fontSize: 30, fontWeight: 900 }}>{metric}</span>
      </div>
      <svg width="700" height="76" viewBox="0 0 700 76" style={{ width: '100%', height: 'auto' }}>
        {bars.map((baseH: number, idx: number) => {
          const wave = 0.5 + 0.5 * Math.sin(frame * 0.22 + idx * 0.75);
          const h = Math.max(12, Math.round(68 * baseH * (0.45 + 0.55 * wave)));
          return (
            <rect
              key={idx}
              x={idx * 70 + 8}
              y={72 - h}
              width="48"
              height={h}
              rx="8"
              fill={idx % 2 === 0 ? primary : accent}
              opacity="0.92"
            />
          );
        })}
      </svg>
    </div>
  );
};

const TakeawayListGraphic: React.FC<{ spec?: VisualSpec; primary: string; accent: string }> = ({
  spec,
  primary,
  accent,
}) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const items =
    spec?.items && spec.items.length > 0
      ? spec.items.slice(0, 3)
      : ['Clear narrative structure', 'Continuous kinetic depth', 'Synchronized audio & captions'];

  return (
    <div style={{ width: '100%', maxWidth: 800, marginTop: 22, display: 'flex', flexDirection: 'column', gap: 12 }}>
      {items.map((item: string, idx: number) => {
        const s = spring({ frame: Math.max(0, frame - idx * 6), fps, config: { damping: 14, stiffness: 130 } });
        return (
          <div
            key={idx}
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: 14,
              padding: '14px 20px',
              borderRadius: 18,
              backgroundColor: 'rgba(15, 23, 42, 0.82)',
              border: `1px solid ${d}{accent}55`,
              opacity: s,
              transform: `translateY(${d}{(1 - s) * 22}px)`,
              textAlign: 'left',
            }}
          >
            <div
              style={{
                width: 32,
                height: 32,
                borderRadius: 999,
                backgroundColor: idx % 2 === 0 ? primary : accent,
                color: '#090B12',
                fontSize: 18,
                fontWeight: 900,
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                flexShrink: 0,
              }}
            >
              {idx + 1}
            </div>
            <span style={{ color: '#F8FAFC', fontSize: 25, fontWeight: 700, wordBreak: 'break-word', overflowWrap: 'anywhere' }}>
              {item}
            </span>
          </div>
        );
      })}
    </div>
  );
};

const RadialMetricBadge: React.FC<{ spec?: VisualSpec; accent: string }> = ({ spec, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const pop = spring({ frame: Math.max(0, frame - 4), fps, config: { damping: 13, stiffness: 140 } });
  const sweepDeg = interpolate(frame, [0, 60], [0, 360], { extrapolateRight: 'extend' });
  const pct = Math.min(100, Math.max(15, Number(spec?.progress_pct || 84)));
  const circ = 2 * Math.PI * 36;
  const arcLen = circ * (pct / 100) * pop;
  const metric = spec?.metric || `${d}{pct}%`;
  const label = spec?.metric_label || 'KEY INSIGHT';

  return (
    <div
      style={{
        marginTop: 22,
        display: 'flex',
        alignItems: 'center',
        gap: 20,
        padding: '16px 26px',
        borderRadius: 22,
        backgroundColor: 'rgba(9, 11, 18, 0.80)',
        border: `1px solid ${d}{accent}66`,
        opacity: pop,
        transform: `scale(${d}{0.92 + 0.08 * pop})`,
      }}
    >
      <svg width="86" height="86" viewBox="0 0 86 86">
        <circle cx="43" cy="43" r="36" fill="none" stroke="rgba(255,255,255,0.16)" strokeWidth="6" />
        <circle
          cx="43"
          cy="43"
          r="36"
          fill="none"
          stroke={accent}
          strokeWidth="6"
          strokeDasharray={`${d}{arcLen} ${d}{circ}`}
          strokeLinecap="round"
          transform={`rotate(${d}{sweepDeg * 0.45 - 90} 43 43)`}
        />
        <line
          x1="43"
          y1="43"
          x2="43"
          y2="20"
          stroke="#F8FAFC"
          strokeWidth="3.5"
          strokeLinecap="round"
          transform={`rotate(${d}{sweepDeg * 0.6} 43 43)`}
        />
      </svg>
      <div style={{ textAlign: 'left' }}>
        <div style={{ color: accent, fontSize: 38, fontWeight: 900, lineHeight: 1 }}>{metric}</div>
        <div style={{ color: '#E2E8F0', fontSize: 17, fontWeight: 700, letterSpacing: 2, marginTop: 4 }}>{label}</div>
      </div>
    </div>
  );
};

const SceneView: React.FC<{
  scene: StoryScene;
  clipPath: string;
  primary: string;
  accent: string;
  index: number;
  isPortrait: boolean;
}> = ({ scene, clipPath, primary, accent, index, isPortrait }) => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();
  const safeDur = Math.max(20, durationInFrames);

  const enterSpr = spring({ frame, fps, config: { damping: 14, stiffness: 125, mass: 0.9 } });
  const enterAlpha = index === 0 ? 1 : interpolate(frame, [0, 8], [0, 1], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' });
  const slideY = index === 0 ? 0 : (1 - enterSpr) * 32;

  const motion = scene.camera_motion || 'ken-burns-in';
  const kenBurnsScale =
    motion === 'ken-burns-out'
      ? interpolate(frame, [0, safeDur], [1.16, 1.0], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' })
      : interpolate(frame, [0, safeDur], [1.0, 1.16], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' });
  const panX = interpolate(
    frame,
    [0, safeDur],
    index % 2 === 0 ? [-20, 20] : [20, -20],
    { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }
  );
  const panY = interpolate(
    frame,
    [0, safeDur],
    motion === 'parallax-up' ? [22, -22] : [-10, 10],
    { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }
  );

  const accentColor = index % 2 === 0 ? primary : accent;
  const archetype = (scene.graphic_archetype || scene.visual_type || 'metric_counter').toLowerCase();
  const badgeText = `0${d}{index + 1} · ${d}{(scene.layout_mode || scene.visual_type || 'scene').split('_').join(' ').toUpperCase()}`;

  return (
    <AbsoluteFill style={{ opacity: enterAlpha, overflow: 'hidden' }}>
      {clipPath ? (
        <AbsoluteFill
          style={{
            transform: `scale(${d}{kenBurnsScale}) translate(${d}{panX}px, ${d}{panY}px)`,
            opacity: isImageAsset(clipPath) ? 0.92 : 0.85,
          }}
        >
          {isImageAsset(clipPath) ? (
            <Img src={staticFile(clipPath)} style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
          ) : (
            <OffthreadVideo src={staticFile(clipPath)} muted style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
          )}
        </AbsoluteFill>
      ) : null}

      <AbsoluteFill
        style={{
          background:
            'linear-gradient(180deg, rgba(8,10,16,0.72) 0%, rgba(8,10,16,0.34) 44%, rgba(8,10,16,0.88) 100%)',
          pointerEvents: 'none',
        }}
      />

      <AbsoluteFill
        style={{
          justifyContent: 'center',
          alignItems: 'center',
          paddingLeft: 52,
          paddingRight: 52,
          paddingTop: isPortrait ? 136 : 64,
          paddingBottom: isPortrait ? 330 : 175,
        }}
      >
        <div
          style={{
            width: '100%',
            maxWidth: '92%',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            textAlign: 'center',
            transform: `translateY(${d}{slideY}px) scale(${d}{0.95 + enterSpr * 0.05})`,
          }}
        >
          <div
            style={{
              display: 'inline-block',
              padding: '7px 20px',
              borderRadius: 999,
              border: `2px solid ${d}{accentColor}`,
              color: accentColor,
              fontSize: 19,
              fontWeight: 800,
              letterSpacing: 3,
              marginBottom: 16,
              backgroundColor: 'rgba(9, 11, 18, 0.78)',
            }}
          >
            {badgeText}
          </div>

          <h1
            style={{
              color: '#F8FAFC',
              fontSize: isPortrait ? 68 : 60,
              fontWeight: 900,
              lineHeight: 1.06,
              margin: 0,
              maxWidth: '92%',
              wordBreak: 'break-word',
              overflowWrap: 'anywhere',
              textShadow: '0 10px 32px rgba(0, 0, 0, 0.80)',
            }}
          >
            {scene.headline}
          </h1>

          {scene.subtext ? (
            <p
              style={{
                color: '#E2E8F0',
                fontSize: isPortrait ? 29 : 25,
                fontWeight: 500,
                lineHeight: 1.28,
                marginTop: 12,
                marginBottom: 0,
                maxWidth: '86%',
                wordBreak: 'break-word',
                overflowWrap: 'anywhere',
                textShadow: '0 4px 16px rgba(0, 0, 0, 0.85)',
              }}
            >
              {scene.subtext}
            </p>
          ) : null}

          {(archetype === 'line_chart' || archetype === 'bar_chart') && (
            <AnimatedChartGraphic spec={scene.visual_spec} primary={primary} accent={accentColor} isBar={archetype === 'bar_chart'} index={index} />
          )}
          {(archetype === 'process_nodes' || archetype === 'route_map' || archetype === 'svg_diagram') && (
            <AnimatedSvgDiagram spec={scene.visual_spec} primary={primary} accent={accentColor} index={index} />
          )}
          {(archetype === 'split_cards' || archetype === 'split_comparison') && (
            <SplitComparisonGraphic spec={scene.visual_spec} accent={accentColor} isPortrait={isPortrait} />
          )}
          {(archetype === 'waveform_pulse' || archetype === 'broll_hud') && (
            <BrollHudGraphic spec={scene.visual_spec} primary={primary} accent={accentColor} />
          )}
          {(archetype === 'checklist_cards' || archetype === 'feature_callouts' || archetype === 'timeline_milestones' || archetype === 'takeaway_list') && (
            <TakeawayListGraphic spec={scene.visual_spec} primary={primary} accent={accentColor} />
          )}
          {(archetype === 'metric_counter' || archetype === 'radial_gauge' || archetype === 'kinetic_hook' || archetype === 'typography_kinetic') && (
            <RadialMetricBadge spec={scene.visual_spec} accent={accentColor} />
          )}
        </div>
      </AbsoluteFill>
    </AbsoluteFill>
  );
};

export const MainVideo: React.FC = () => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames, width, height } = useVideoConfig();
  const isPortrait = height >= width;

  const sb = storyboardRaw as unknown as StoryboardData;
  const captions = captionsRaw as unknown as CaptionWord[];
  const manifest = manifestRaw as unknown as ManifestEntry[];
  const scenes = sb.scenes || [];

  const theme = sb.creative_direction?.visual_theme;
  const primary = theme?.primary_hex || DEFAULT_PRIMARY;
  const accent = theme?.accent_hex || DEFAULT_ACCENT;
  const bg = theme?.bg_hex || DEFAULT_BG;
  const fontStack = pickFontStack(theme?.typography_style);

  const hasVoiceover = Boolean(sb.has_voiceover);
  const hasBgm = Boolean(sb.has_bgm);
  const hasBrandLogo = Boolean(sb.has_brand_logo);

  let cursor = 0;
  const scheduled = scenes.map((scene: StoryScene, idx: number) => {
    const isLast = idx === scenes.length - 1;
    const rawFrames = Math.max(30, Math.round((scene.duration_sec || 4) * fps));
    const from = cursor;
    const durFrames = isLast ? Math.max(30, durationInFrames - from) : rawFrames;
    cursor += rawFrames;
    const m = manifest[idx];
    const clipPath = m?.clipPath || scene.broll_file || '';
    const sfxPath = m?.sfxPath || '';
    return { scene, from, durFrames, clipPath, sfxPath, isLast };
  });

  const driftX = Math.sin(frame / 26) * 22;
  const driftY = Math.cos(frame / 32) * 16;
  const grainX = (frame * 19) % 48;
  const grainY = (frame * 29) % 48;

  return (
    <AbsoluteFill style={{ backgroundColor: bg, fontFamily: fontStack, overflow: 'hidden' }}>
      {hasVoiceover ? <Audio src={staticFile('voiceover.mp3')} volume={1} /> : null}
      {hasBgm ? <Audio src={staticFile('bgm.mp3')} volume={0.68} /> : null}

      {scheduled.map((item, idx: number) => (
        <React.Fragment key={item.scene.id || idx}>
          <Sequence from={item.from} durationInFrames={item.isLast ? item.durFrames : item.durFrames + 8}>
            <SceneView
              scene={item.scene}
              clipPath={item.clipPath}
              primary={primary}
              accent={accent}
              index={idx}
              isPortrait={isPortrait}
            />
          </Sequence>
          {item.sfxPath ? (
            <Sequence from={item.from} durationInFrames={Math.min(45, Math.max(15, item.durFrames))}>
              <Audio src={staticFile(item.sfxPath)} volume={0.5} />
            </Sequence>
          ) : null}
        </React.Fragment>
      ))}

      <div
        style={{
          position: 'absolute',
          inset: -90,
          transform: `translate(${d}{driftX}px, ${d}{driftY}px)`,
          background: `radial-gradient(circle at 50% 34%, ${d}{primary}22 0%, ${d}{accent}16 45%, rgba(0,0,0,0.42) 100%)`,
          pointerEvents: 'none',
          zIndex: 12,
        }}
      />

      <div
        style={{
          position: 'absolute',
          inset: -64,
          opacity: 0.06,
          pointerEvents: 'none',
          zIndex: 14,
          transform: `translate(${d}{grainX}px, ${d}{grainY}px)`,
          backgroundImage:
            'radial-gradient(rgba(255,255,255,0.65) 1px, transparent 1px), radial-gradient(rgba(255,255,255,0.45) 1px, transparent 1px)',
          backgroundSize: '18px 18px',
          backgroundPosition: '0 0, 9px 9px',
        }}
      />

      <div
        style={{
          position: 'absolute',
          top: isPortrait ? 64 : 36,
          left: 48,
          display: 'flex',
          alignItems: 'center',
          gap: 10,
          padding: '8px 18px',
          borderRadius: 999,
          backgroundColor: 'rgba(9, 11, 18, 0.74)',
          border: '1px solid rgba(255, 255, 255, 0.22)',
          color: '#F8FAFC',
          fontSize: 19,
          fontWeight: 800,
          letterSpacing: 3,
          zIndex: 28,
        }}
      >
        {hasBrandLogo ? (
          <Img src={staticFile('brand_logo.png')} style={{ width: 24, height: 24, borderRadius: 6, objectFit: 'contain' }} />
        ) : null}
        <span>{WATERMARK}</span>
      </div>

      <KineticCaptions captions={captions} />

      <div style={{ position: 'absolute', top: 0, left: 0, right: 0, height: 8, backgroundColor: 'rgba(255,255,255,0.12)', zIndex: 45 }}>
        <div
          style={{
            width: `${d}{interpolate(frame, [0, Math.max(1, durationInFrames - 1)], [0, 100])}%`,
            height: '100%',
            background: `linear-gradient(90deg, ${d}{primary}, ${d}{accent})`,
          }}
        />
      </div>
    </AbsoluteFill>
  );
};
""".trimIndent() + "\n"
    }

    fun storyboardJsonTemplate(): String = """
{
  "title": "Autonomous AI Video Studio",
  "bgm_mood": "dark ambient synth pulse",
  "clean_narration": "Most creators spend hours wrestling manual timelines. Code-driven motion pipelines turn ideas into animated graphics, neural voiceover, and auto-ducked soundscapes in seconds. Every beat hits on cue, captions lock cleanly in the safe zone, and visual QA verifies every frame before export.",
  "has_voiceover": false,
  "has_bgm": false,
  "scenes": [
    {
      "id": "scene_1",
      "start_sec": 0.0,
      "duration_sec": 4.0,
      "headline": "STOP MANUAL TIMELINES",
      "subtext": "Autonomous AI video craft built in code",
      "visual_type": "kinetic_hook",
      "visual_spec": { "metric": "10X", "metric_label": "FASTER PRODUCTION" },
      "broll_query": "futuristic neon studio",
      "broll_style": "nebula",
      "camera_motion": "punch-in",
      "sfx_cue": "bass_drop",
      "staged_clip": "",
      "broll_file": ""
    },
    {
      "id": "scene_2",
      "start_sec": 4.0,
      "duration_sec": 4.0,
      "headline": "TWO-STAGE AI DIRECTOR",
      "subtext": "Storyboarding and custom Remotion TSX generation",
      "visual_type": "svg_diagram",
      "visual_spec": { "diagram_label": "AUTONOMOUS PIPELINE", "nodes": ["PLAN", "VOICE", "MOTION", "QA"] },
      "broll_query": "abstract digital circuit",
      "broll_style": "grid",
      "camera_motion": "ken-burns-in",
      "sfx_cue": "whoosh",
      "staged_clip": "",
      "broll_file": ""
    },
    {
      "id": "scene_3",
      "start_sec": 8.0,
      "duration_sec": 4.0,
      "headline": "OLD WAY VS FORGE",
      "subtext": "Fragile manual edits vs declarative React motion",
      "visual_type": "split_comparison",
      "visual_spec": {
        "left_title": "MANUAL EDIT",
        "left_points": ["Slow keyframing", "Static templates"],
        "right_title": "FORGE ENGINE",
        "right_points": ["Spring physics", "Ducked synth mix"]
      },
      "broll_query": "dark abstract light waves",
      "broll_style": "wave",
      "camera_motion": "ken-burns-out",
      "sfx_cue": "pop",
      "staged_clip": "",
      "broll_file": ""
    },
    {
      "id": "scene_4",
      "start_sec": 12.0,
      "duration_sec": 4.0,
      "headline": "SYNCED VOICE & B-ROLL",
      "subtext": "Word-level captions with sidechain audio ducking",
      "visual_type": "broll_hud",
      "visual_spec": { "metric": "-16 LUFS", "metric_label": "BROADCAST MASTER" },
      "broll_query": "dark cinematic studio lights",
      "broll_style": "starfield",
      "camera_motion": "parallax-up",
      "sfx_cue": "riser",
      "staged_clip": "",
      "broll_file": ""
    },
    {
      "id": "scene_5",
      "start_sec": 16.0,
      "duration_sec": 4.0,
      "headline": "VERIFIED EVERY FRAME",
      "subtext": "FORGE STUDIO",
      "visual_type": "takeaway_list",
      "visual_spec": {
        "items": [
          "Natural neural voiceover & captions",
          "Custom Remotion springs & SVG motion",
          "3-frame Vision QA before delivery"
        ]
      },
      "broll_query": "minimal dark architecture",
      "broll_style": "particles",
      "camera_motion": "ken-burns-in",
      "sfx_cue": "bass_drop",
      "staged_clip": "",
      "broll_file": ""
    }
  ]
}
""".trimIndent() + "\n"

    fun captionsJsonTemplate(): String = """
[
  { "word": "Most", "startSec": 0.1, "endSec": 0.45 },
  { "word": "creators", "startSec": 0.45, "endSec": 0.9 },
  { "word": "spend", "startSec": 0.9, "endSec": 1.3 },
  { "word": "hours", "startSec": 1.3, "endSec": 1.75 },
  { "word": "wrestling", "startSec": 1.75, "endSec": 2.3 },
  { "word": "manual", "startSec": 2.3, "endSec": 2.8 },
  { "word": "timelines.", "startSec": 2.8, "endSec": 3.5 }
]
""".trimIndent() + "\n"

    fun assetsManifestJsonTemplate(): String = """
[
  { "sceneId": "scene_1", "clipPath": "", "sfxPath": "" },
  { "sceneId": "scene_2", "clipPath": "", "sfxPath": "" },
  { "sceneId": "scene_3", "clipPath": "", "sfxPath": "" },
  { "sceneId": "scene_4", "clipPath": "", "sfxPath": "" },
  { "sceneId": "scene_5", "clipPath": "", "sfxPath": "" }
]
""".trimIndent() + "\n"
}
