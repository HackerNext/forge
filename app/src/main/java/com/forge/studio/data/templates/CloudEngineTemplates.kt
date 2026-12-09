package com.forge.studio.data.templates

import android.content.Context
import com.forge.studio.domain.model.AgentMessage
import com.forge.studio.domain.model.AgentSkillPack
import com.forge.studio.domain.model.BrandKit
import com.forge.studio.domain.model.DirectorMode
import com.forge.studio.domain.model.FfmpegPipelineSpec
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.MessageRole
import com.forge.studio.domain.model.RenderMode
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
            messages = listOf(
                AgentMessage(
                    role = MessageRole.SYSTEM_EVENT,
                    content = "Forge Director workspace armed (${aspectRatio.width}x${aspectRatio.height} @ ${fps}fps). Active SKILL.md packs and Brand Kit will govern planning, voiceover, Remotion TSX, and Visual QA."
                )
            )
        )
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
        aspectRatioLabel: String = inferAspectRatioLabel(width, height),
        width: Int = 1080,
        height: Int = 1920,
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
                put("prompt", topic)
                put("topic", topic)
                put("title", resolvedTitle)
                put("aspectRatio", aspectRatioLabel)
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

interface CaptionWord {
  word: string;
  startSec: number;
  endSec: number;
}

interface VisualSpec {
  metric?: string;
  metric_label?: string;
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
  visual_type?: string;
  visual_spec?: VisualSpec;
  camera_motion?: string;
  sfx_cue?: string;
  broll_file?: string;
}

interface StoryboardData {
  title: string;
  has_voiceover?: boolean;
  has_bgm?: boolean;
  scenes: StoryScene[];
}

interface ManifestEntry {
  sceneId: string;
  clipPath: string;
  sfxPath?: string;
}

const PRIMARY = '#FF6B4A';
const ACCENT = '#38BDF8';
const BG = '#090B12';
const WATERMARK = 'FORGE STUDIO';
const FONT_STACK = "'Inter', system-ui, -apple-system, sans-serif";

const easeOutExpo = (x: number): number => (x >= 1 ? 1 : 1 - Math.pow(2, -10 * x));

const KineticCaptions: React.FC<{ isPortrait: boolean }> = ({ isPortrait }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const currentSec = frame / fps;
  const words = captionsRaw as CaptionWord[];
  if (!words || words.length === 0) return null;

  let activeIdx = words.findIndex((w) => currentSec >= w.startSec && currentSec <= w.endSec + 0.16);
  if (activeIdx < 0) {
    for (let i = words.length - 1; i >= 0; i--) {
      if (words[i].startSec <= currentSec) {
        activeIdx = i;
        break;
      }
    }
  }
  if (activeIdx < 0) return null;

  const chunkSize = 4;
  const chunkStart = Math.floor(activeIdx / chunkSize) * chunkSize;
  const chunkWords = words.slice(chunkStart, chunkStart + chunkSize);

  return (
    <div
      style={{
        position: 'absolute',
        bottom: isPortrait ? 168 : 72,
        left: 0,
        right: 0,
        display: 'flex',
        justifyContent: 'center',
        pointerEvents: 'none',
        zIndex: 20,
      }}
    >
      <div
        style={{
          maxWidth: '86%',
          display: 'flex',
          flexWrap: 'wrap',
          justifyContent: 'center',
          alignItems: 'center',
          gap: '8px 14px',
          padding: '16px 26px',
          borderRadius: 24,
          backgroundColor: 'rgba(9, 11, 18, 0.80)',
          border: '1px solid rgba(255, 255, 255, 0.18)',
          boxShadow: '0 16px 40px rgba(0, 0, 0, 0.55)',
        }}
      >
        {chunkWords.map((w, idx) => {
          const globalIdx = chunkStart + idx;
          const isCurrent = globalIdx === activeIdx;
          const spoken = globalIdx <= activeIdx;
          return (
            <span
              key={`${d}{w.startSec}-${d}{idx}`}
              style={{
                color: isCurrent ? PRIMARY : spoken ? '#F8FAFC' : '#94A3B8',
                fontSize: isPortrait ? (isCurrent ? 44 : 38) : (isCurrent ? 38 : 34),
                fontWeight: 900,
                lineHeight: 1.15,
                letterSpacing: -0.4,
                wordBreak: 'break-word',
                overflowWrap: 'anywhere',
                textAlign: 'center',
                transform: isCurrent ? 'scale(1.07)' : 'scale(1)',
                textShadow: isCurrent ? `0 0 24px ${d}{PRIMARY}66` : 'none',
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

const AnimatedSvgDiagram: React.FC<{ spec?: VisualSpec; accent: string; index: number }> = ({ spec, accent, index }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const nodes = spec?.nodes && spec.nodes.length >= 2 ? spec.nodes.slice(0, 4) : ['PLAN', 'VOICE', 'MOTION', 'QA'];
  const sweep = interpolate(frame, [0, 48], [0, 1], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' });
  const orbitDeg = (frame * 1.4) % 360;
  const gradId = `forgePipeGrad-${d}{index}`;

  return (
    <div style={{ width: '100%', maxWidth: 820, marginTop: 28, display: 'flex', flexDirection: 'column', alignItems: 'center' }}>
      <svg width="780" height="280" viewBox="0 0 780 280" style={{ maxWidth: '100%', height: 'auto' }}>
        <defs>
          <linearGradient id={gradId} x1="0%" y1="0%" x2="100%" y2="0%">
            <stop offset="0%" stopColor={PRIMARY} />
            <stop offset="100%" stopColor={ACCENT} />
          </linearGradient>
        </defs>
        <line
          x1="90"
          y1="140"
          x2={90 + 600 * sweep}
          y2="140"
          stroke={`url(#${d}{gradId})`}
          strokeWidth="6"
          strokeLinecap="round"
        />
        {nodes.map((label, i) => {
          const cx = 90 + (i * 600) / Math.max(1, nodes.length - 1);
          const nodeSpring = spring({ frame: Math.max(0, frame - i * 6), fps, config: { damping: 14, stiffness: 130 } });
          const r = 46 * (0.4 + 0.6 * nodeSpring);
          const strokeDash = 2 * Math.PI * 56;
          return (
            <g key={label} opacity={nodeSpring}>
              <circle
                cx={cx}
                cy="140"
                r="56"
                fill="none"
                stroke={i % 2 === 0 ? PRIMARY : ACCENT}
                strokeWidth="2.5"
                strokeDasharray={`${d}{strokeDash * 0.65} ${d}{strokeDash}`}
                transform={`rotate(${d}{orbitDeg + i * 45} ${d}{cx} 140)`}
                opacity="0.7"
              />
              <circle cx={cx} cy="140" r={r} fill="rgba(15, 23, 42, 0.92)" stroke={accent} strokeWidth="3" />
              <text
                x={cx}
                y="146"
                fill="#F8FAFC"
                fontSize="16"
                fontWeight="800"
                textAnchor="middle"
                fontFamily="Inter, system-ui, sans-serif"
              >
                {label.slice(0, 9).toUpperCase()}
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
};

const SplitComparisonGraphic: React.FC<{ spec?: VisualSpec }> = ({ spec }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const leftSpring = spring({ frame, fps, config: { damping: 15, stiffness: 120 } });
  const rightSpring = spring({ frame: Math.max(0, frame - 8), fps, config: { damping: 14, stiffness: 130 } });
  const leftTitle = spec?.left_title || 'MANUAL EDIT';
  const rightTitle = spec?.right_title || 'FORGE AI';
  const leftPts = spec?.left_points && spec.left_points.length > 0 ? spec.left_points.slice(0, 3) : ['Slow timelines', 'Static templates'];
  const rightPts = spec?.right_points && spec.right_points.length > 0 ? spec.right_points.slice(0, 3) : ['Spring physics', 'Ducked mix + QA'];

  return (
    <div style={{ width: '100%', maxWidth: 860, display: 'flex', gap: 20, marginTop: 28, justifyContent: 'center' }}>
      <div
        style={{
          flex: 1,
          padding: '24px 22px',
          borderRadius: 24,
          backgroundColor: 'rgba(15, 23, 42, 0.78)',
          border: '1px solid rgba(255,255,255,0.14)',
          opacity: leftSpring,
          transform: `translateX(${d}{(1 - leftSpring) * -32}px)`,
          textAlign: 'left',
        }}
      >
        <div style={{ color: '#94A3B8', fontSize: 20, fontWeight: 800, letterSpacing: 2, marginBottom: 12 }}>{leftTitle}</div>
        {leftPts.map((pt, idx) => (
          <div key={idx} style={{ color: '#CBD5E1', fontSize: 26, fontWeight: 600, marginBottom: 8, wordBreak: 'break-word' }}>
            ✕ {pt}
          </div>
        ))}
      </div>
      <div
        style={{
          flex: 1,
          padding: '24px 22px',
          borderRadius: 24,
          backgroundColor: 'rgba(15, 23, 42, 0.88)',
          border: `2px solid ${d}{ACCENT}`,
          boxShadow: `0 12px 32px ${d}{ACCENT}28`,
          opacity: rightSpring,
          transform: `translateX(${d}{(1 - rightSpring) * 32}px)`,
          textAlign: 'left',
        }}
      >
        <div style={{ color: ACCENT, fontSize: 20, fontWeight: 800, letterSpacing: 2, marginBottom: 12 }}>{rightTitle}</div>
        {rightPts.map((pt, idx) => (
          <div key={idx} style={{ color: '#F8FAFC', fontSize: 26, fontWeight: 700, marginBottom: 8, wordBreak: 'break-word' }}>
            ✓ {pt}
          </div>
        ))}
      </div>
    </div>
  );
};

const BrollHudGraphic: React.FC<{ spec?: VisualSpec; accent: string }> = ({ spec, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const bars = [0.45, 0.82, 0.65, 0.94, 0.58, 0.88, 0.72, 0.96, 0.62, 0.78];
  const cardSpring = spring({ frame: Math.max(0, frame - 6), fps, config: { damping: 14, stiffness: 125 } });
  const metric = spec?.metric || '60 FPS';
  const label = spec?.metric_label || 'TELEMETRY LOCK';

  return (
    <div
      style={{
        width: '100%',
        maxWidth: 780,
        marginTop: 28,
        padding: '22px 26px',
        borderRadius: 24,
        backgroundColor: 'rgba(9, 11, 18, 0.78)',
        border: `1px solid ${d}{accent}66`,
        opacity: cardSpring,
        transform: `translateY(${d}{(1 - cardSpring) * 24}px)`,
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 }}>
        <span style={{ color: accent, fontSize: 20, fontWeight: 800, letterSpacing: 2 }}>{label}</span>
        <span style={{ color: '#F8FAFC', fontSize: 32, fontWeight: 900 }}>{metric}</span>
      </div>
      <svg width="700" height="84" viewBox="0 0 700 84" style={{ width: '100%', height: 'auto' }}>
        {bars.map((baseH, idx) => {
          const wave = 0.5 + 0.5 * Math.sin(frame * 0.22 + idx * 0.75);
          const h = Math.max(14, Math.round(74 * baseH * (0.45 + 0.55 * wave)));
          return (
            <rect
              key={idx}
              x={idx * 70 + 8}
              y={80 - h}
              width="48"
              height={h}
              rx="8"
              fill={idx % 2 === 0 ? PRIMARY : ACCENT}
              opacity="0.9"
            />
          );
        })}
      </svg>
    </div>
  );
};

const TakeawayListGraphic: React.FC<{ spec?: VisualSpec; accent: string }> = ({ spec, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const items = spec?.items && spec.items.length > 0
    ? spec.items.slice(0, 3)
    : ['Clean spoken narration', 'Custom spring motion', 'Auto-ducked audio mix'];

  return (
    <div style={{ width: '100%', maxWidth: 820, marginTop: 26, display: 'flex', flexDirection: 'column', gap: 14 }}>
      {items.map((item, idx) => {
        const s = spring({ frame: Math.max(0, frame - idx * 7), fps, config: { damping: 14, stiffness: 130 } });
        return (
          <div
            key={idx}
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: 16,
              padding: '16px 22px',
              borderRadius: 18,
              backgroundColor: 'rgba(15, 23, 42, 0.84)',
              border: `1px solid ${d}{accent}55`,
              opacity: s,
              transform: `translateY(${d}{(1 - s) * 26}px)`,
              textAlign: 'left',
            }}
          >
            <div
              style={{
                width: 34,
                height: 34,
                borderRadius: 999,
                backgroundColor: idx % 2 === 0 ? PRIMARY : ACCENT,
                color: '#090B12',
                fontSize: 20,
                fontWeight: 900,
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                flexShrink: 0,
              }}
            >
              {idx + 1}
            </div>
            <span style={{ color: '#F8FAFC', fontSize: 28, fontWeight: 700, wordBreak: 'break-word', overflowWrap: 'anywhere' }}>
              {item}
            </span>
          </div>
        );
      })}
    </div>
  );
};

const HookClockBadge: React.FC<{ spec?: VisualSpec; accent: string }> = ({ spec, accent }) => {
  const frame = useCurrentFrame();
  const { fps } = useVideoConfig();
  const pop = spring({ frame: Math.max(0, frame - 6), fps, config: { damping: 13, stiffness: 140 } });
  const sweepDeg = interpolate(frame, [0, 60], [0, 360], { extrapolateRight: 'extend' });
  const metric = spec?.metric || 'AI';
  const label = spec?.metric_label || 'DIRECTOR ACTIVE';

  return (
    <div style={{ marginTop: 28, display: 'flex', alignItems: 'center', gap: 22, padding: '16px 26px', borderRadius: 24, backgroundColor: 'rgba(9,11,18,0.78)', border: `1px solid ${d}{accent}66`, opacity: pop, transform: `scale(${d}{0.9 + 0.1 * pop})` }}>
      <svg width="86" height="86" viewBox="0 0 86 86">
        <circle cx="43" cy="43" r="36" fill="none" stroke="rgba(255,255,255,0.16)" strokeWidth="6" />
        <circle
          cx="43"
          cy="43"
          r="36"
          fill="none"
          stroke={accent}
          strokeWidth="6"
          strokeDasharray="140 230"
          strokeLinecap="round"
          transform={`rotate(${d}{sweepDeg} 43 43)`}
        />
        <line x1="43" y1="43" x2="43" y2="20" stroke="#F8FAFC" strokeWidth="4" strokeLinecap="round" transform={`rotate(${d}{sweepDeg * 0.5} 43 43)`} />
      </svg>
      <div style={{ textAlign: 'left' }}>
        <div style={{ color: accent, fontSize: 40, fontWeight: 900, lineHeight: 1 }}>{metric}</div>
        <div style={{ color: '#CBD5E1', fontSize: 18, fontWeight: 700, letterSpacing: 2, marginTop: 4 }}>{label}</div>
      </div>
    </div>
  );
};

const SceneView: React.FC<{ scene: StoryScene; clipPath: string; index: number; isPortrait: boolean }> = ({
  scene,
  clipPath,
  index,
  isPortrait,
}) => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();

  const enter = spring({ frame, fps, config: { damping: 14, stiffness: 125, mass: 0.9 } });
  const expo = easeOutExpo(Math.min(1, frame / 20));
  const exitAlpha = interpolate(frame, [Math.max(1, durationInFrames - 8), durationInFrames], [1, 0], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  });

  const motion = scene.camera_motion || 'ken-burns-in';
  const brollScale = motion === 'ken-burns-out'
    ? interpolate(frame, [0, Math.max(1, durationInFrames)], [1.14, 1.0])
    : motion === 'punch-in'
      ? interpolate(frame, [0, Math.min(18, durationInFrames), durationInFrames], [1.0, 1.12, 1.18])
      : interpolate(frame, [0, Math.max(1, durationInFrames)], [1.0, 1.12]);
  const brollTranslateY = motion === 'parallax-up'
    ? interpolate(frame, [0, Math.max(1, durationInFrames)], [18, -18])
    : 0;

  const accentColor = index % 2 === 0 ? PRIMARY : ACCENT;
  const vtype = scene.visual_type || 'kinetic_hook';

  return (
    <AbsoluteFill style={{ opacity: exitAlpha, overflow: 'hidden' }}>
      {clipPath ? (
        <AbsoluteFill style={{ transform: `scale(${d}{brollScale}) translateY(${d}{brollTranslateY}px)`, opacity: 0.56 }}>
          <OffthreadVideo
            src={staticFile(clipPath)}
            muted
            style={{ width: '100%', height: '100%', objectFit: 'cover' }}
          />
        </AbsoluteFill>
      ) : null}

      <AbsoluteFill
        style={{
          background: 'linear-gradient(180deg, rgba(9,11,18,0.68) 0%, rgba(9,11,18,0.42) 45%, rgba(9,11,18,0.86) 100%)',
          pointerEvents: 'none',
        }}
      />

      <AbsoluteFill
        style={{
          justifyContent: 'center',
          alignItems: 'center',
          paddingLeft: 56,
          paddingRight: 56,
          paddingTop: isPortrait ? 130 : 64,
          paddingBottom: isPortrait ? 310 : 170,
        }}
      >
        <div
          style={{
            width: '100%',
            maxWidth: '90%',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            textAlign: 'center',
            opacity: enter,
            transform: `translateY(${d}{(1 - expo) * 44}px) scale(${d}{0.93 + enter * 0.07})`,
          }}
        >
          <div
            style={{
              display: 'inline-block',
              padding: '8px 22px',
              borderRadius: 999,
              border: `2px solid ${d}{accentColor}`,
              color: accentColor,
              fontSize: 21,
              fontWeight: 800,
              letterSpacing: 3,
              marginBottom: 20,
              backgroundColor: 'rgba(9, 11, 18, 0.72)',
            }}
          >
            {`0${d}{index + 1} · ${d}{vtype.split('_').join(' ').toUpperCase()}`}
          </div>

          <h1
            style={{
              color: '#F8FAFC',
              fontSize: isPortrait ? 74 : 68,
              fontWeight: 900,
              lineHeight: 1.06,
              margin: 0,
              maxWidth: '92%',
              wordBreak: 'break-word',
              overflowWrap: 'anywhere',
              textShadow: '0 10px 32px rgba(0, 0, 0, 0.72)',
            }}
          >
            {scene.headline}
          </h1>

          {scene.subtext ? (
            <p
              style={{
                color: '#E2E8F0',
                fontSize: isPortrait ? 32 : 28,
                fontWeight: 500,
                lineHeight: 1.3,
                marginTop: 16,
                marginBottom: 0,
                maxWidth: '86%',
                wordBreak: 'break-word',
                overflowWrap: 'anywhere',
                opacity: interpolate(frame, [6, 18], [0, 1], { extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }),
              }}
            >
              {scene.subtext}
            </p>
          ) : null}

          {vtype === 'svg_diagram' && <AnimatedSvgDiagram spec={scene.visual_spec} accent={accentColor} index={index} />}
          {vtype === 'split_comparison' && <SplitComparisonGraphic spec={scene.visual_spec} />}
          {vtype === 'broll_hud' && <BrollHudGraphic spec={scene.visual_spec} accent={accentColor} />}
          {vtype === 'takeaway_list' && <TakeawayListGraphic spec={scene.visual_spec} accent={accentColor} />}
          {vtype === 'kinetic_hook' && <HookClockBadge spec={scene.visual_spec} accent={accentColor} />}
        </div>
      </AbsoluteFill>
    </AbsoluteFill>
  );
};

export const MainVideo: React.FC = () => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames, width, height } = useVideoConfig();
  const isPortrait = height >= width;
  const sb = storyboardRaw as StoryboardData;
  const manifest = manifestRaw as ManifestEntry[];
  const scenes = sb.scenes || [];

  const hasVoiceover = Boolean(sb.has_voiceover);
  const hasBgm = Boolean(sb.has_bgm);

  let cursor = 0;
  const scheduled = scenes.map((scene, idx) => {
    const durFrames = Math.max(30, Math.round((scene.duration_sec || 4) * fps));
    const from = cursor;
    cursor += durFrames;
    const m = manifest[idx];
    const clipPath = m?.clipPath || scene.broll_file || '';
    const sfxPath = m?.sfxPath || '';
    return { scene, from, durFrames, clipPath, sfxPath };
  });

  const driftX = Math.sin(frame / 26) * 16;
  const driftY = Math.cos(frame / 32) * 12;

  return (
    <AbsoluteFill style={{ backgroundColor: BG, fontFamily: FONT_STACK, overflow: 'hidden' }}>
      {hasVoiceover ? <Audio src={staticFile('voiceover.mp3')} volume={1} /> : null}
      {hasBgm ? <Audio src={staticFile('bgm.mp3')} volume={0.72} /> : null}

      {scheduled.map((item, idx) => (
        <React.Fragment key={item.scene.id || idx}>
          <Sequence from={item.from} durationInFrames={item.durFrames}>
            <SceneView
              scene={item.scene}
              clipPath={item.clipPath}
              index={idx}
              isPortrait={isPortrait}
            />
          </Sequence>
          {item.sfxPath ? (
            <Sequence from={item.from} durationInFrames={Math.min(45, Math.max(15, item.durFrames))}>
              <Audio src={staticFile(item.sfxPath)} volume={0.55} />
            </Sequence>
          ) : null}
        </React.Fragment>
      ))}

      <div
        style={{
          position: 'absolute',
          inset: -80,
          transform: `translate(${d}{driftX}px, ${d}{driftY}px)`,
          background: `radial-gradient(circle at 50% 35%, ${d}{PRIMARY}1F 0%, ${d}{ACCENT}14 42%, rgba(0,0,0,0.48) 100%)`,
          pointerEvents: 'none',
          zIndex: 10,
        }}
      />

      <div
        style={{
          position: 'absolute',
          top: isPortrait ? 64 : 36,
          left: 52,
          padding: '9px 20px',
          borderRadius: 999,
          backgroundColor: 'rgba(9, 11, 18, 0.72)',
          border: '1px solid rgba(255, 255, 255, 0.22)',
          color: '#F8FAFC',
          fontSize: 20,
          fontWeight: 800,
          letterSpacing: 3,
          zIndex: 25,
        }}
      >
        {WATERMARK}
      </div>

      <KineticCaptions isPortrait={isPortrait} />

      <div style={{ position: 'absolute', top: 0, left: 0, right: 0, height: 8, backgroundColor: 'rgba(255,255,255,0.12)', zIndex: 30 }}>
        <div
          style={{
            width: `${d}{interpolate(frame, [0, Math.max(1, durationInFrames - 1)], [0, 100])}%`,
            height: '100%',
            background: `linear-gradient(90deg, ${d}{PRIMARY}, ${d}{ACCENT})`,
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
