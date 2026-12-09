package com.forge.studio.data.templates

import com.forge.studio.domain.model.AgentSkillPack
import com.forge.studio.domain.model.BrandKit
import com.forge.studio.domain.model.SafeZonePreset
import com.forge.studio.domain.model.SkillFileEntry

object BuiltInSkills {

    fun defaultBrandKits(): List<BrandKit> = listOf(
        BrandKit(
            id = "forge-obsidian",
            name = "Forge Obsidian",
            primaryHex = "#FF6B4A",
            accentHex = "#38BDF8",
            backgroundHex = "#090B12",
            fontFamily = "Inter",
            watermarkLabel = "FORGE STUDIO",
            safeZonePreset = SafeZonePreset.REELS_9_16
        ),
        BrandKit(
            id = "apple-glass-indigo",
            name = "Midnight Glass",
            primaryHex = "#6366F1",
            accentHex = "#10D9A1",
            backgroundHex = "#0B0F1A",
            fontFamily = "SF Pro Display",
            watermarkLabel = "MIDNIGHT LABS",
            safeZonePreset = SafeZonePreset.YOUTUBE_16_9
        )
    )

    fun preSeededSkills(): List<AgentSkillPack> {
        val d = '$'
        return listOf(
            AgentSkillPack(
                id = "builtin-remotion-motion-craft",
                slug = "remotion-motion-craft",
                name = "Remotion Motion Craft",
                description = "Enforces spring physics, easeOutExpo curves, 3-property staggered entrances, drifting grain/vignette backgrounds, Ken Burns zooms, and faster exits.",
                enabled = true,
                isBuiltIn = true,
                sourceLabel = "Built-in Production Skill",
                files = listOf(
                    SkillFileEntry(
                        relativePath = "SKILL.md",
                        content = """
---
name: remotion-motion-craft
description: High-craft Remotion v4 motion graphics engineering rules for tactile spring physics, layered depth, and readable kinetic typography.
---

# Remotion Motion Craft Rules

1. **Spring Physics First**: Use `spring({ frame, fps, config: { damping: 14, stiffness: 125, mass: 0.9 } })` for primary entrances instead of flat linear fades.
2. **easeOutExpo Curves**: Apply `easeOutExpo = (x) => x >= 1 ? 1 : 1 - Math.pow(2, -10 * x)` for headline translational settling.
3. **3-Property Staggered Entrances**: Every hero card animates opacity, `translateY`, and subtle scale (`0.92 -> 1.0`) with staggered frames (`+6` frames between badge, headline, subheadline).
4. **Atmospheric Depth**: Render subtle drifting radial gradients / film grain and soft vignette edges so frames never look flat.
5. **Ken Burns on Stills & B-Roll**: Animate background imagery/video continuously with slow scale (`1.0 -> 1.12`) across scene duration.
6. **Faster Exits**: Exit transitions complete in `8–10` frames (`2x` faster than entrances) so pacing stays snappy.
""".trimIndent() + "\n"
                    ),
                    SkillFileEntry(
                        relativePath = "templates/MotionPrimitives.tsx",
                        content = """
import React from 'react';
import { interpolate, spring, useCurrentFrame, useVideoConfig } from 'remotion';

export const easeOutExpo = (t: number): number =>
  t >= 1 ? 1 : 1 - Math.pow(2, -10 * t);

export const useKineticEntrance = (delayFrames = 0) => {
  const frame = Math.max(0, useCurrentFrame() - delayFrames);
  const { fps } = useVideoConfig();
  const spr = spring({ frame, fps, config: { damping: 14, stiffness: 125, mass: 0.9 } });
  const expo = easeOutExpo(Math.min(1, frame / 20));
  return {
    opacity: spr,
    transform: `translateY(${d}{(1 - expo) * 44}px) scale(${d}{0.92 + spr * 0.08})`,
  };
};
""".trimIndent() + "\n"
                    )
                )
            ),
            AgentSkillPack(
                id = "builtin-autonomous-director-assets",
                slug = "autonomous-director-assets",
                name = "Autonomous Director & Assets",
                description = "Autonomous scriptwriting, neural TTS voiceover + word-level timestamp JSON, Pexels/fal.ai B-roll sourcing, and transition SFX placement.",
                enabled = true,
                isBuiltIn = true,
                sourceLabel = "Built-in Production Skill",
                files = listOf(
                    SkillFileEntry(
                        relativePath = "SKILL.md",
                        content = """
---
name: autonomous-director-assets
description: End-to-end autonomous storyboarding, neural TTS with word boundaries, stock/AI B-roll sourcing, and SFX cues.
---

# Autonomous Director & Asset Pipeline

1. **Hook-First Scripting**: Open with a pattern-interrupt hook in the first 2.5 seconds; write pure spoken prose (`clean_narration`) ~145 WPM without markdown, stage directions, or echoed prompt instructions.
2. **Word-Level Timing**: Always generate `public/captions.json` (`[{word, startSec, endSec}]`) via `edge-tts` WordBoundary or ElevenLabs `with-timestamps`.
3. **B-Roll Grounding**: Provide concrete 2–3 word Pexels queries plus `broll_style` so `public/broll_0.mp4`, `broll_1.mp4`, etc. always exist (with procedural FFmpeg motion backdrops when `PEXELS_API_KEY` is empty).
4. **SFX & Pacing**: Place `bass_drop`, `whoosh`, `pop`, or `riser` cues at major scene cuts via `sfx_*.wav` without masking speech clarity.
""".trimIndent() + "\n"
                    ),
                    SkillFileEntry(
                        relativePath = "references/asset-guidelines.md",
                        content = """
# Asset Sourcing & Word Timing Contract

- Voiceover output: `remotion-engine/public/voiceover.mp3`
- Word captions: `remotion-engine/public/captions.json` (`[{word, startSec, endSec}]`)
- B-roll clips: `remotion-engine/public/broll_<n>.mp4`
- Ducked synth BGM: `remotion-engine/public/bgm.mp3`
- Sound effects: `remotion-engine/public/sfx_whoosh.wav`, `sfx_bass_drop.wav`, `sfx_pop.wav`, `sfx_riser.wav`
""".trimIndent() + "\n"
                    )
                )
            ),
            AgentSkillPack(
                id = "builtin-ffmpeg-roughcut-audio",
                slug = "ffmpeg-roughcut-audio",
                name = "FFmpeg Rough-Cut & Audio Master",
                description = "Automatic silence/dead-air removal, -16 LUFS loudness normalization, and speech-sidechained background music auto-ducking.",
                enabled = true,
                isBuiltIn = true,
                sourceLabel = "Built-in Production Skill",
                files = listOf(
                    SkillFileEntry(
                        relativePath = "SKILL.md",
                        content = """
---
name: ffmpeg-roughcut-audio
description: FFmpeg dead-air silence removal, broadcast loudnorm (-16 LUFS), and sidechain music ducking.
---

# FFmpeg Rough-Cut & Audio Mastering

1. **Dead-Air Removal**: Strip silence longer than `0.45s` below `-38dB` using `silenceremove=start_periods=1:stop_periods=-1:stop_duration=0.45:stop_threshold=-38dB`.
2. **Broadcast Loudness**: Normalize dialogue to `-16 LUFS` (`loudnorm=I=-16:TP=-1.5:LRA=11`).
3. **Auto-Ducking BGM**: Route voiceover into `sidechaincompress=threshold=0.03:ratio=6:attack=40:release=350` so music ducks cleanly beneath speech and swells in pauses.
""".trimIndent() + "\n"
                    ),
                    SkillFileEntry(
                        relativePath = "scripts/roughcut.sh",
                        content = """
#!/usr/bin/env bash
set -euo pipefail
IN_CLIP="${d}1"
OUT_CLIP="${d}2"
ffmpeg -y -i "${d}IN_CLIP" \
  -af "silenceremove=start_periods=1:stop_periods=-1:stop_duration=0.45:stop_threshold=-38dB,loudnorm=I=-16:TP=-1.5:LRA=11" \
  -c:v libx264 -preset veryfast -crf 20 -pix_fmt yuv420p -c:a aac -b:a 192k "${d}OUT_CLIP"
""".trimIndent() + "\n"
                    )
                )
            ),
            AgentSkillPack(
                id = "builtin-visual-qa-loop",
                slug = "visual-qa-loop",
                name = "Visual QA Verification Loop",
                description = "Mandatory post-render FFmpeg frame extraction at 15%, 50%, and 85% timestamps + Gemini Vision inspection to auto-fix overlapping/clipped text or blank frames.",
                enabled = true,
                isBuiltIn = true,
                sourceLabel = "Built-in Production Skill",
                files = listOf(
                    SkillFileEntry(
                        relativePath = "SKILL.md",
                        content = """
---
name: visual-qa-loop
description: Post-render FFmpeg keyframe sampling at 15%, 50%, and 85% + Gemini Vision layout/contrast self-healing.
---

# Mandatory Visual QA Gate

1. Never ship `draft.mp4` blindly.
2. Sample 3 verification PNG frames at **15%**, **50%**, and **85%** of video duration into `out/qa_frames/`.
3. Inspect all 3 frames via Gemini Vision checking:
   - Overlapping, clipped, overflowing, or scrambled text
   - Blank or missing visual frames
   - Platform UI safe-zone collisions (`1080x1920` top/bottom margins) & contrast legibility
4. If any defect is detected, feed the critique to Gemini to patch `src/MainVideo.tsx`, run `tsc --noEmit`, re-render `out/final_reel.mp4`, and re-verify.
""".trimIndent() + "\n"
                    ),
                    SkillFileEntry(
                        relativePath = "scripts/qa_extract.sh",
                        content = """
#!/usr/bin/env bash
set -euo pipefail
VIDEO="${d}1"
OUT_DIR="${d}2"
mkdir -p "${d}OUT_DIR"
DUR=$(ffprobe -v error -show_entries format=duration -of default=noprint_wrappers=1:nokey=1 "${d}VIDEO")
for PCT in 0.15 0.50 0.85; do
  TS=$(awk "BEGIN {printf \"%.2f\", ${d}DUR * ${d}PCT}")
  NAME="qa_${d}{PCT#0.}.png"
  ffmpeg -y -ss "${d}TS" -i "${d}VIDEO" -frames:v 1 -q:v 2 "${d}OUT_DIR/${d}NAME"
done
""".trimIndent() + "\n"
                    )
                )
            )
        )
    }

    fun parseYamlFrontmatter(markdown: String): Pair<String?, String?> {
        val trimmed = markdown.trimStart()
        if (!trimmed.startsWith("---")) return null to null
        val endIdx = trimmed.indexOf("\n---", startIndex = 3)
        if (endIdx < 0) return null to null
        val yamlBlock = trimmed.substring(3, endIdx)
        var name: String? = null
        var desc: String? = null
        yamlBlock.lines().forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim().trim('"', '\'')
                when (key) {
                    "name" -> if (value.isNotBlank()) name = value
                    "description" -> if (value.isNotBlank()) desc = value
                }
            }
        }
        return name to desc
    }
}
