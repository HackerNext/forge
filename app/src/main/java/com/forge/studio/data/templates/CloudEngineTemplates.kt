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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
        width: Int = 1080,
        height: Int = 1920,
        fps: Int = 30,
        durationSec: Int = 20,
        voiceId: String = "en-US-AndrewNeural"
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

        val brandJson = prettyJson.encodeToString(brandKit)
        textFiles["$dir/brand/brand_kit.json"] = brandJson

        val jobSpecJson = prettyJson.encodeToString(
            buildJsonObject {
                put("job_id", jobId)
                put("mode", directorMode.cliMode)
                put("topic", topic)
                put("width", width)
                put("height", height)
                put("fps", fps)
                put("duration_sec", durationSec)
                put("voice", voiceId)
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

    fun packageJsonTemplate(): String = """
{
  "name": "forge-render-engine",
  "version": "2.0.0",
  "private": true,
  "description": "Cloud Remotion v4 + FFmpeg autonomous video engine managed by Forge Android",
  "scripts": {
    "build": "remotion bundle src/index.ts",
    "typecheck": "tsc --noEmit",
    "render": "remotion render src/index.ts Main out/forge_final.mp4"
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
  interpolate,
  spring,
  useCurrentFrame,
  useVideoConfig,
} from 'remotion';

const easeOutExpo = (x: number): number => (x >= 1 ? 1 : 1 - Math.pow(2, -10 * x));

export const MainVideo: React.FC = () => {
  const frame = useCurrentFrame();
  const { fps, durationInFrames } = useVideoConfig();

  const enterSpring = spring({ frame, fps, config: { damping: 14, stiffness: 120 } });
  const expo = easeOutExpo(Math.min(1, frame / 24));
  const progress = interpolate(frame, [0, Math.max(1, durationInFrames - 1)], [0, 100]);

  return (
    <AbsoluteFill
      style={{
        backgroundColor: '#090B12',
        justifyContent: 'center',
        alignItems: 'center',
        fontFamily: 'system-ui, -apple-system, sans-serif',
      }}
    >
      <div
        style={{
          textAlign: 'center',
          padding: 72,
          opacity: enterSpring,
          transform: `translateY(${d}{(1 - expo) * 44}px) scale(${d}{0.92 + enterSpring * 0.08})`,
        }}
      >
        <h1 style={{ color: '#F8FAFC', fontSize: 84, fontWeight: 900, margin: 0 }}>
          FORGE STUDIO
        </h1>
        <p style={{ color: '#94A3B8', fontSize: 34, marginTop: 20 }}>
          Autonomous Remotion + FFmpeg Cloud Engine
        </p>
      </div>
      <div style={{ position: 'absolute', top: 0, left: 0, right: 0, height: 8, backgroundColor: '#1E293B' }}>
        <div
          style={{
            width: `${d}{progress}%`,
            height: '100%',
            background: 'linear-gradient(90deg, #FF6B4A, #38BDF8)',
          }}
        />
      </div>
    </AbsoluteFill>
  );
};
""".trimIndent() + "\n"
    }
}
