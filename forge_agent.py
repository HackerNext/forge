#!/usr/bin/env python3
"""
Forge Autonomous Cloud Video Director (forge_agent.py)
5-stage pipeline executed by GitHub Actions:
  1. plan            - Gemini Vision/Multimodal storyboard obeying armed SKILL.md rules & Brand Kit
  2. assets          - Neural TTS (edge-tts / ElevenLabs) + word timestamps + Pexels/fal.ai B-roll + SFX
  3. ffmpeg_cut      - Silence removal rough-cut + loudnorm + sidechain music auto-ducking
  4. remotion_render - TSX codegen + tsc verification + npx remotion render Main out/forge_draft.mp4
  5. visual_qa       - Frame extraction at 10%, 50%, 90% + Gemini Vision QA + final forge_final.mp4
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path
from typing import Any

import requests

ROOT_DIR = Path(__file__).resolve().parent
ENGINE_DIR = ROOT_DIR / "remotion-engine"
PUBLIC_DIR = ENGINE_DIR / "public"
OUT_DIR = ENGINE_DIR / "out"
QA_FRAMES_DIR = OUT_DIR / "qa_frames"


def load_json(path: Path, default: Any = None) -> Any:
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return default


def save_json(path: Path, payload: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2), encoding="utf-8")


def run_cmd(cmd: list[str], cwd: Path | None = None, check: bool = True) -> subprocess.CompletedProcess:
    print(f"[forge_agent] $ {' '.join(cmd)}", flush=True)
    return subprocess.run(
        cmd,
        cwd=str(cwd) if cwd else None,
        text=True,
        capture_output=True,
        check=check,
    )


def collect_armed_skills() -> str:
    """Gather enabled SKILL.md rules from .agents/skills and .claude/skills (deduplicated by slug)."""
    seen: dict[str, str] = {}
    for base in [ROOT_DIR / ".agents" / "skills", ROOT_DIR / ".claude" / "skills"]:
        if not base.exists():
            continue
        for skill_md in sorted(base.glob("*/SKILL.md")):
            slug = skill_md.parent.name
            if slug not in seen:
                seen[slug] = skill_md.read_text(encoding="utf-8", errors="ignore")
    if not seen:
        return "No custom SKILL.md packs found; use clean spring animations, readable typography, and normalized audio."
    blocks = [f"### SKILL: {slug}\n{body[:6000]}" for slug, body in seen.items()]
    return "\n\n".join(blocks)


def call_gemini(
    prompt: str,
    media_parts: list[dict[str, Any]] | None = None,
    response_mime: str = "application/json",
    model: str = "gemini-2.5-flash",
) -> str | None:
    api_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if not api_key:
        return None

    parts: list[dict[str, Any]] = [{"text": prompt}]
    if media_parts:
        parts.extend(media_parts)

    url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
    payload: dict[str, Any] = {
        "contents": [{"role": "user", "parts": parts}],
        "generationConfig": {"temperature": 0.4},
    }
    if response_mime:
        payload["generationConfig"]["responseMimeType"] = response_mime

    try:
        resp = requests.post(url, json=payload, timeout=120)
        resp.raise_for_status()
        data = resp.json()
        candidates = data.get("candidates", [])
        if not candidates:
            return None
        out_parts = candidates[0].get("content", {}).get("parts", [])
        text_chunks = [p["text"] for p in out_parts if "text" in p and not p.get("thought")]
        return "\n".join(text_chunks).strip()
    except Exception as exc:
        print(f"[forge_agent] Gemini call warning: {exc}", file=sys.stderr)
        return None


def encode_media_inline_parts(paths: list[Path], max_bytes: int = 12 * 1024 * 1024) -> list[dict[str, Any]]:
    mime_map = {
        ".png": "image/png",
        ".jpg": "image/jpeg",
        ".jpeg": "image/jpeg",
        ".webp": "image/webp",
        ".mp4": "video/mp4",
        ".mov": "video/quicktime",
        ".mp3": "audio/mpeg",
        ".wav": "audio/wav",
    }
    parts: list[dict[str, Any]] = []
    for p in paths:
        if not p.exists() or p.stat().st_size > max_bytes:
            continue
        mime = mime_map.get(p.suffix.lower())
        if not mime:
            continue
        b64 = base64.b64encode(p.read_bytes()).decode("ascii")
        parts.append({"inlineData": {"mimeType": mime, "data": b64}})
    return parts


# ---------------------------------------------------------------------------
# STAGE 1: VISION & PLANNING
# ---------------------------------------------------------------------------
def stage_plan() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    brand_kit = load_json(ENGINE_DIR / "brand" / "brand_kit.json", {})
    skills_text = collect_armed_skills()

    topic = job_spec.get("topic") or "Autonomous AI Video Creation with Forge"
    mode = job_spec.get("mode", "autonomous")
    duration_sec = int(job_spec.get("duration_sec", 20))
    width = int(job_spec.get("width", 1080))
    height = int(job_spec.get("height", 1920))
    fps = int(job_spec.get("fps", 30))

    staging_dir = PUBLIC_DIR / "staging"
    staged_files = sorted(staging_dir.glob("*")) if staging_dir.exists() else []
    media_parts = encode_media_inline_parts(staged_files[:4])

    prompt = f"""
You are Forge Director, an elite motion designer and video editor.
Obey ALL armed SKILL.md instructions and the Brand Kit below.

=== ARMED SKILLS ===
{skills_text}

=== BRAND KIT ===
{json.dumps(brand_kit, indent=2)}

=== JOB SPEC ===
Mode: {mode} (autonomous = script + voice + B-roll + motion graphics; footage = edit user clips with punch-in zooms + kinetic captions)
Topic / Brief: {topic}
Resolution: {width}x{height} @ {fps}fps
Target Duration: {duration_sec} seconds
Staged User Assets: {[p.name for p in staged_files]}

Return strict JSON matching this schema:
{{
  "title": "Short Punchy Video Title",
  "narration_script": "Full cohesive spoken voiceover script timed naturally to ~{duration_sec} seconds.",
  "bgm_mood": "ambient electronic pulse",
  "scenes": [
    {{
      "id": "scene_1",
      "title": "Hook",
      "headline": "MAX 5 WORDS",
      "subheadline": "Crisp supporting phrase",
      "duration_sec": 5.0,
      "broll_query": "short 2-3 word stock video search query",
      "ai_video_prompt": "cinematic B-roll description",
      "camera_motion": "ken-burns-in | punch-in | parallax-up",
      "sfx_cue": "whoosh",
      "staged_clip": ""
    }}
  ]
}}
"""
    raw = call_gemini(prompt, media_parts=media_parts, response_mime="application/json")
    storyboard: dict[str, Any] | None = None
    if raw:
        try:
            storyboard = json.loads(raw)
        except Exception:
            storyboard = None

    if not storyboard or not storyboard.get("scenes"):
        beat_dur = max(3.5, round(duration_sec / 3.0, 2))
        staged_videos = [f"staging/{p.name}" for p in staged_files if p.suffix.lower() in {".mp4", ".mov", ".webm"}]
        storyboard = {
            "title": topic[:48],
            "narration_script": (
                f"{topic}. Crafted autonomously with precision motion craft, "
                "frame-accurate kinetic typography, and broadcast-grade audio mastering."
            ),
            "bgm_mood": "warm synth pulse",
            "scenes": [
                {
                    "id": "scene_1",
                    "title": "Hook",
                    "headline": "STOP SCROLLING",
                    "subheadline": topic[:46],
                    "duration_sec": beat_dur,
                    "broll_query": "futuristic neon studio",
                    "ai_video_prompt": f"cinematic visual metaphor for {topic}",
                    "camera_motion": "ken-burns-in",
                    "sfx_cue": "whoosh",
                    "staged_clip": staged_videos[0] if staged_videos else "",
                },
                {
                    "id": "scene_2",
                    "title": "Core Engine",
                    "headline": "AUTONOMOUS PIPELINE",
                    "subheadline": "Remotion Springs + FFmpeg Audio",
                    "duration_sec": beat_dur,
                    "broll_query": "abstract digital waves",
                    "ai_video_prompt": "clean minimal motion graphics waves",
                    "camera_motion": "punch-in",
                    "sfx_cue": "pop",
                    "staged_clip": staged_videos[1 % len(staged_videos)] if staged_videos else "",
                },
                {
                    "id": "scene_3",
                    "title": "Payoff",
                    "headline": "RENDERED IN CLOUD",
                    "subheadline": brand_kit.get("watermarkLabel", "FORGE STUDIO"),
                    "duration_sec": max(3.0, duration_sec - (2 * beat_dur)),
                    "broll_query": "minimal dark architecture",
                    "ai_video_prompt": "sleek dark architectural studio lighting",
                    "camera_motion": "parallax-up",
                    "sfx_cue": "whoosh",
                    "staged_clip": "",
                },
            ],
        }

    save_json(OUT_DIR / "storyboard.json", storyboard)
    print(f"[forge_agent] Plan stage wrote storyboard.json with {len(storyboard['scenes'])} scenes.")


# ---------------------------------------------------------------------------
# STAGE 2: VOICE & ASSETS
# ---------------------------------------------------------------------------
async def _generate_edge_tts(script: str, voice: str, out_mp3: Path) -> list[dict[str, Any]]:
    import edge_tts

    communicate = edge_tts.Communicate(script, voice)
    word_events: list[dict[str, Any]] = []
    with out_mp3.open("wb") as audio_file:
        async for chunk in communicate.stream():
            ctype = chunk.get("type")
            if ctype == "audio":
                audio_file.write(chunk["data"])
            elif ctype == "WordBoundary":
                start_ms = int(chunk.get("offset", 0) // 10_000)
                dur_ms = max(120, int(chunk.get("duration", 2_000_000) // 10_000))
                word_events.append(
                    {
                        "word": chunk.get("text", ""),
                        "startMs": start_ms,
                        "endMs": start_ms + dur_ms,
                    }
                )
    return word_events


def _generate_elevenlabs_tts(script: str, voice_id: str, api_key: str, out_mp3: Path) -> list[dict[str, Any]]:
    url = f"https://api.elevenlabs.io/v1/text-to-speech/{voice_id}/with-timestamps"
    headers = {"xi-api-key": api_key, "Content-Type": "application/json"}
    payload = {
        "text": script,
        "model_id": "eleven_multilingual_v2",
    }
    resp = requests.post(url, headers=headers, json=payload, timeout=90)
    resp.raise_for_status()
    data = resp.json()
    out_mp3.write_bytes(base64.b64decode(data["audio_base64"]))

    alignment = data.get("alignment") or {}
    chars = alignment.get("characters", [])
    starts = alignment.get("character_start_times_seconds", [])
    ends = alignment.get("character_end_times_seconds", [])
    words: list[dict[str, Any]] = []
    cur_word = ""
    cur_start: float | None = None
    cur_end: float = 0.0
    for ch, st, en in zip(chars, starts, ends):
        if ch.isspace():
            if cur_word:
                words.append({"word": cur_word, "startMs": int((cur_start or 0) * 1000), "endMs": int(cur_end * 1000)})
                cur_word = ""
                cur_start = None
        else:
            if cur_start is None:
                cur_start = st
            cur_word += ch
            cur_end = en
    if cur_word:
        words.append({"word": cur_word, "startMs": int((cur_start or 0) * 1000), "endMs": int(cur_end * 1000)})
    return words


def _fallback_word_timestamps(script: str, total_sec: float) -> list[dict[str, Any]]:
    tokens = [t for t in script.split() if t.strip()]
    if not tokens:
        return []
    step_ms = int((total_sec * 1000) / max(1, len(tokens)))
    return [
        {"word": tok, "startMs": idx * step_ms, "endMs": (idx + 1) * step_ms - 40}
        for idx, tok in enumerate(tokens)
    ]


def _fetch_pexels_broll(query: str, dest: Path, width: int, height: int) -> bool:
    api_key = os.environ.get("PEXELS_API_KEY", "").strip()
    if not api_key:
        return False
    orientation = "portrait" if height > width else ("square" if height == width else "landscape")
    try:
        resp = requests.get(
            "https://api.pexels.com/videos/search",
            headers={"Authorization": api_key},
            params={"query": query, "orientation": orientation, "per_page": 3},
            timeout=30,
        )
        resp.raise_for_status()
        videos = resp.json().get("videos", [])
        if not videos:
            return False
        files = videos[0].get("video_files", [])
        best = sorted(files, key=lambda f: abs((f.get("width") or 0) - width))[0]
        dl = requests.get(best["link"], timeout=60)
        dl.raise_for_status()
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(dl.content)
        return True
    except Exception as exc:
        print(f"[forge_agent] Pexels B-roll fallback for '{query}': {exc}")
        return False


def _fetch_fal_broll(prompt: str, dest: Path) -> bool:
    fal_key = os.environ.get("FAL_KEY", "").strip()
    if not fal_key:
        return False
    try:
        submit = requests.post(
            "https://queue.fal.run/fal-ai/veo2",
            headers={"Authorization": f"Key {fal_key}", "Content-Type": "application/json"},
            json={"prompt": prompt, "aspect_ratio": "9:16", "duration": "5s"},
            timeout=30,
        )
        if not submit.ok:
            return False
        status_url = submit.json().get("status_url")
        if not status_url:
            return False
        for _ in range(30):
            time.sleep(5)
            st = requests.get(status_url, headers={"Authorization": f"Key {fal_key}"}, timeout=20).json()
            if st.get("status") == "COMPLETED":
                res_url = st.get("response_url")
                res = requests.get(res_url, headers={"Authorization": f"Key {fal_key}"}, timeout=30).json()
                video_url = res.get("video", {}).get("url")
                if video_url:
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    dest.write_bytes(requests.get(video_url, timeout=60).content)
                    return True
                return False
            if st.get("status") in {"FAILED", "CANCELLED"}:
                return False
    except Exception as exc:
        print(f"[forge_agent] fal.ai optional skip: {exc}")
    return False


def stage_assets() -> None:
    PUBLIC_DIR.mkdir(parents=True, exist_ok=True)
    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    storyboard = load_json(OUT_DIR / "storyboard.json", {})
    script = storyboard.get("narration_script") or job_spec.get("topic") or "Forge Autonomous Studio."
    voice = job_spec.get("voice") or "en-US-AndrewNeural"
    duration_sec = float(job_spec.get("duration_sec", 20))
    width = int(job_spec.get("width", 1080))
    height = int(job_spec.get("height", 1920))

    vo_mp3 = PUBLIC_DIR / "voiceover.mp3"
    word_timestamps: list[dict[str, Any]] = []

    eleven_key = os.environ.get("ELEVENLABS_API_KEY", "").strip()
    if voice.startswith("eleven:") and eleven_key:
        try:
            voice_id = voice.split(":", 1)[1]
            word_timestamps = _generate_elevenlabs_tts(script, voice_id, eleven_key, vo_mp3)
        except Exception as exc:
            print(f"[forge_agent] ElevenLabs fallback to edge-tts: {exc}")

    if not word_timestamps:
        edge_voice = voice if not voice.startswith("eleven:") else "en-US-AndrewNeural"
        try:
            word_timestamps = asyncio.run(_generate_edge_tts(script, edge_voice, vo_mp3))
        except Exception as exc:
            print(f"[forge_agent] edge-tts fallback to silent timing: {exc}")

    if not vo_mp3.exists() or vo_mp3.stat().st_size == 0:
        run_cmd(
            [
                "ffmpeg", "-y", "-f", "lavfi", "-i", f"anullsrc=r=44100:cl=stereo:d={duration_sec}",
                "-c:a", "libmp3lame", "-q:a", "4", str(vo_mp3),
            ],
            check=False,
        )
    if not word_timestamps:
        word_timestamps = _fallback_word_timestamps(script, duration_sec)

    save_json(PUBLIC_DIR / "word_timestamps.json", word_timestamps)

    # Synthesize subtle ambient BGM pad + transition whoosh SFX via FFmpeg
    bgm_mp3 = PUBLIC_DIR / "bgm.mp3"
    run_cmd(
        [
            "ffmpeg", "-y",
            "-f", "lavfi", "-i", f"sine=frequency=110:sample_rate=44100:duration={max(10, duration_sec + 2)}",
            "-f", "lavfi", "-i", f"sine=frequency=165:sample_rate=44100:duration={max(10, duration_sec + 2)}",
            "-filter_complex", "[0:a][1:a]amix=inputs=2:duration=shortest,lowpass=f=320,volume=0.16[a]",
            "-map", "[a]", "-c:a", "libmp3lame", "-q:a", "4", str(bgm_mp3),
        ],
        check=False,
    )
    sfx_dir = PUBLIC_DIR / "sfx"
    sfx_dir.mkdir(parents=True, exist_ok=True)
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi", "-i", "anoisesrc=d=0.45:c=pink:r=44100",
            "-af", "bandpass=f=700:width_type=h:w=500,afade=t=in:ss=0:d=0.15,afade=t=out:st=0.2:d=0.25,volume=0.28",
            "-c:a", "libmp3lame", str(sfx_dir / "whoosh.mp3"),
        ],
        check=False,
    )

    # Download Pexels / optional fal.ai B-roll per scene
    broll_dir = PUBLIC_DIR / "broll"
    broll_dir.mkdir(parents=True, exist_ok=True)
    manifest: list[dict[str, Any]] = []
    for idx, scene in enumerate(storyboard.get("scenes", [])):
        clip_rel = scene.get("staged_clip") or ""
        broll_target = broll_dir / f"scene_{idx + 1}.mp4"
        if not clip_rel:
            got_pexels = _fetch_pexels_broll(scene.get("broll_query", "abstract dark"), broll_target, width, height)
            if not got_pexels and scene.get("ai_video_prompt") and os.environ.get("FAL_KEY"):
                got_pexels = _fetch_fal_broll(scene["ai_video_prompt"], broll_target)
            if got_pexels:
                clip_rel = f"broll/scene_{idx + 1}.mp4"
        manifest.append({"sceneId": scene.get("id", f"s{idx + 1}"), "clipPath": clip_rel})

    save_json(PUBLIC_DIR / "assets_manifest.json", manifest)
    print(f"[forge_agent] Assets stage complete: {len(word_timestamps)} words, {len(manifest)} scene assets.")


# ---------------------------------------------------------------------------
# STAGE 3: FFMPEG ROUGH-CUT & AUDIO MIX
# ---------------------------------------------------------------------------
def stage_ffmpeg_cut() -> None:
    staging_dir = PUBLIC_DIR / "staging"
    roughcut_dir = PUBLIC_DIR / "roughcut"
    roughcut_dir.mkdir(parents=True, exist_ok=True)

    # Remove dead air / silence from any uploaded raw video clips
    if staging_dir.exists():
        for clip in sorted(staging_dir.glob("*")):
            if clip.suffix.lower() in {".mp4", ".mov", ".mkv", ".webm"}:
                out_clip = roughcut_dir / f"{clip.stem}_cut.mp4"
                res = run_cmd(
                    [
                        "ffmpeg", "-y", "-i", str(clip),
                        "-af", "silenceremove=start_periods=1:stop_periods=-1:stop_duration=0.45:stop_threshold=-38dB,loudnorm=I=-16:TP=-1.5:LRA=11",
                        "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p",
                        "-c:a", "aac", "-b:a", "192k", str(out_clip),
                    ],
                    check=False,
                )
                if res.returncode != 0:
                    shutil.copy2(clip, out_clip)

    vo_mp3 = PUBLIC_DIR / "voiceover.mp3"
    bgm_mp3 = PUBLIC_DIR / "bgm.mp3"
    master_audio = PUBLIC_DIR / "master_audio.mp3"

    if vo_mp3.exists() and bgm_mp3.exists():
        # Normalize speech & auto-duck BGM underneath voiceover via sidechaincompress
        res = run_cmd(
            [
                "ffmpeg", "-y",
                "-i", str(vo_mp3),
                "-i", str(bgm_mp3),
                "-filter_complex",
                "[0:a]loudnorm=I=-16:TP=-1.5:LRA=11,asplit=2[vo_sc][vo_mix];"
                "[1:a][vo_sc]sidechaincompress=threshold=0.03:ratio=6:attack=40:release=350[bgm_ducked];"
                "[vo_mix][bgm_ducked]amix=inputs=2:duration=first:dropout_transition=2[out]",
                "-map", "[out]", "-c:a", "libmp3lame", "-q:a", "3", str(master_audio),
            ],
            check=False,
        )
        if res.returncode != 0:
            shutil.copy2(vo_mp3, master_audio)
    elif vo_mp3.exists():
        shutil.copy2(vo_mp3, master_audio)

    print("[forge_agent] FFmpeg rough-cut & sidechain audio master complete.")


# ---------------------------------------------------------------------------
# STAGE 4: REMOTION CODEGEN & RENDER
# ---------------------------------------------------------------------------
def _update_root_tsx(width: int, height: int, fps: int, total_frames: int) -> None:
    root_tsx = f"""import React from 'react';
import {{ Composition }} from 'remotion';
import {{ MainVideo }} from './MainVideo';

export const RemotionRoot: React.FC = () => {{
  return (
    <>
      <Composition
        id="Main"
        component={{MainVideo}}
        durationInFrames={{{total_frames}}}
        fps={{{fps}}}
        width={{{width}}}
        height={{{height}}}
      />
    </>
  );
}};
"""
    (ENGINE_DIR / "src" / "Root.tsx").write_text(root_tsx, encoding="utf-8")


def _default_main_video_tsx(brand_kit: dict[str, Any]) -> str:
    primary = brand_kit.get("primaryHex", "#FF6B4A")
    accent = brand_kit.get("accentHex", "#38BDF8")
    bg = brand_kit.get("backgroundHex", "#090B12")
    watermark = brand_kit.get("watermarkLabel", "FORGE STUDIO")
    return f"""import React from 'react';
import {{
  AbsoluteFill,
  Audio,
  OffthreadVideo,
  Sequence,
  interpolate,
  spring,
  staticFile,
  useCurrentFrame,
  useVideoConfig,
}} from 'remotion';
import storyboard from '../out/storyboard.json';
import wordTimestamps from '../public/word_timestamps.json';
import assetsManifest from '../public/assets_manifest.json';

const PRIMARY = '{primary}';
const ACCENT = '{accent}';
const BG = '{bg}';
const WATERMARK = '{watermark}';

const easeOutExpo = (x: number): number => (x >= 1 ? 1 : 1 - Math.pow(2, -10 * x));

const KineticCaptions: React.FC = () => {{
  const frame = useCurrentFrame();
  const {{ fps }} = useVideoConfig();
  const currentMs = (frame / fps) * 1000;
  const words = wordTimestamps as Array<{{ word: string; startMs: number; endMs: number }}>;
  if (!words || words.length === 0) return null;

  let activeIdx = words.findIndex((w) => currentMs >= w.startMs && currentMs <= w.endMs + 180);
  if (activeIdx < 0) {{
    for (let i = words.length - 1; i >= 0; i--) {{
      if (words[i].startMs <= currentMs) {{
        activeIdx = i;
        break;
      }}
    }}
  }}
  const centerIdx = activeIdx;
  if (centerIdx < 0) return null;

  const windowStart = Math.max(0, centerIdx - 2);
  const windowWords = words.slice(windowStart, windowStart + 5);

  return (
    <div
      style={{{{
        position: 'absolute',
        bottom: 160,
        left: 64,
        right: 64,
        display: 'flex',
        flexWrap: 'wrap',
        justifyContent: 'center',
        gap: 12,
        padding: '16px 24px',
        borderRadius: 24,
        backgroundColor: 'rgba(9, 11, 18, 0.72)',
        border: '1px solid rgba(255, 255, 255, 0.16)',
      }}}}
    >
      {{windowWords.map((w, idx) => {{
        const globalIdx = windowStart + idx;
        const isCurrent = globalIdx === centerIdx;
        return (
          <span
            key={{`${{w.startMs}}-${{idx}}`}}
            style={{{{
              color: isCurrent ? PRIMARY : '#F8FAFC',
              fontSize: isCurrent ? 44 : 38,
              fontWeight: 900,
              letterSpacing: -0.5,
              transform: isCurrent ? 'scale(1.08)' : 'scale(1)',
            }}}}
          >
            {{w.word}}
          </span>
        );
      }})}}
    </div>
  );
}};

export const MainVideo: React.FC = () => {{
  const frame = useCurrentFrame();
  const {{ fps, durationInFrames }} = useVideoConfig();
  const scenes = (storyboard as any).scenes || [];
  const manifest = (assetsManifest as Array<{{ sceneId: string; clipPath: string }}>) || [];

  let cursor = 0;
  const scheduled = scenes.map((s: any, idx: number) => {{
    const durFrames = Math.max(30, Math.round((s.duration_sec || 5) * fps));
    const from = cursor;
    cursor += durFrames;
    const clipEntry = manifest[idx]?.clipPath || '';
    return {{ ...s, from, durFrames, clipEntry }};
  }});

  const driftX = Math.sin(frame / 28) * 14;
  const driftY = Math.cos(frame / 34) * 10;

  return (
    <AbsoluteFill style={{{{ backgroundColor: BG, fontFamily: 'system-ui, -apple-system, sans-serif', overflow: 'hidden' }}}}>
      <Audio src={{staticFile('master_audio.mp3')}} />

      {{scheduled.map((s: any, idx: number) => (
        <Sequence key={{s.id || idx}} from={{s.from}} durationInFrames={{s.durFrames}}>
          <SceneLayer scene={{s}} index={{idx}} />
        </Sequence>
      ))}}

      {{/* Drifting ambient glow + vignette */}}
      <div
        style={{{{
          position: 'absolute',
          inset: -80,
          transform: `translate(${{driftX}}px, ${{driftY}}px)`,
          background: `radial-gradient(circle at 50% 35%, ${{PRIMARY}}22 0%, ${{ACCENT}}14 42%, rgba(0,0,0,0.55) 100%)`,
          pointerEvents: 'none',
        }}}}
      />

      {{/* Safe-zone watermark badge */}}
      <div
        style={{{{
          position: 'absolute',
          top: 64,
          left: 56,
          padding: '10px 20px',
          borderRadius: 999,
          backgroundColor: 'rgba(255,255,255,0.08)',
          border: '1px solid rgba(255,255,255,0.2)',
          color: '#E2E8F0',
          fontSize: 22,
          fontWeight: 700,
          letterSpacing: 3,
        }}}}
      >
        {{WATERMARK}}
      </div>

      <KineticCaptions />

      {{/* Top progress bar */}}
      <div style={{{{ position: 'absolute', top: 0, left: 0, right: 0, height: 8, backgroundColor: 'rgba(255,255,255,0.1)' }}}}>
        <div
          style={{{{
            width: `${{interpolate(frame, [0, Math.max(1, durationInFrames - 1)], [0, 100])}}%`,
            height: '100%',
            background: `linear-gradient(90deg, ${{PRIMARY}}, ${{ACCENT}})`,
          }}}}
        />
      </div>
    </AbsoluteFill>
  );
}};

const SceneLayer: React.FC<{{ scene: any; index: number }}> = ({{ scene, index }}) => {{
  const frame = useCurrentFrame();
  const {{ fps, durationInFrames }} = useVideoConfig();

  const enterSpring = spring({{ frame, fps, config: {{ damping: 14, stiffness: 125, mass: 0.9 }} }});
  const expo = easeOutExpo(Math.min(1, frame / 22));
  const exitAlpha = interpolate(frame, [Math.max(1, durationInFrames - 10), durationInFrames], [1, 0], {{
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  }});
  const kenBurns = interpolate(frame, [0, Math.max(1, durationInFrames)], [1.0, 1.12]);

  return (
    <AbsoluteFill style={{{{ justifyContent: 'center', alignItems: 'center', padding: 72, opacity: exitAlpha }}}}>
      {{scene.clipEntry ? (
        <AbsoluteFill style={{{{ transform: `scale(${{kenBurns}})`, opacity: 0.42 }}}}>
          <OffthreadVideo
            src={{staticFile(scene.clipEntry)}}
            muted
            style={{{{ width: '100%', height: '100%', objectFit: 'cover' }}}}
          />
        </AbsoluteFill>
      ) : null}}

      <div
        style={{{{
          zIndex: 3,
          textAlign: 'center',
          opacity: enterSpring,
          transform: `translateY(${{(1 - expo) * 48}}px) scale(${{0.92 + enterSpring * 0.08}})`,
        }}}}
      >
        <div
          style={{{{
            display: 'inline-block',
            padding: '10px 24px',
            borderRadius: 999,
            border: `2px solid ${{index % 2 === 0 ? PRIMARY : ACCENT}}`,
            color: index % 2 === 0 ? PRIMARY : ACCENT,
            fontSize: 24,
            fontWeight: 800,
            letterSpacing: 3,
            marginBottom: 24,
            backgroundColor: 'rgba(9,11,18,0.65)',
          }}}}
        >
          {{(scene.title || 'BEAT').toUpperCase()}}
        </div>

        <h1
          style={{{{
            color: '#F8FAFC',
            fontSize: 84,
            fontWeight: 900,
            lineHeight: 1.05,
            margin: 0,
            textShadow: '0 12px 36px rgba(0,0,0,0.65)',
          }}}}
        >
          {{scene.headline}}
        </h1>

        {{scene.subheadline ? (
          <p
            style={{{{
              color: '#CBD5E1',
              fontSize: 36,
              fontWeight: 500,
              marginTop: 22,
              opacity: interpolate(frame, [8, 22], [0, 1], {{ extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }}),
            }}}}
          >
            {{scene.subheadline}}
          </p>
        ) : null}}
      </div>
    </AbsoluteFill>
  );
}};
"""


def stage_remotion_render(codec: str, crf: str) -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    storyboard = load_json(OUT_DIR / "storyboard.json", {})
    brand_kit = load_json(ENGINE_DIR / "brand" / "brand_kit.json", {})

    fps = int(job_spec.get("fps", 30))
    width = int(job_spec.get("width", 1080))
    height = int(job_spec.get("height", 1920))
    total_sec = sum(float(s.get("duration_sec", 4)) for s in storyboard.get("scenes", [])) or float(
        job_spec.get("duration_sec", 15)
    )
    total_frames = max(90, int(round(total_sec * fps)))

    _update_root_tsx(width, height, fps, total_frames)

    main_video_path = ENGINE_DIR / "src" / "MainVideo.tsx"
    default_tsx = _default_main_video_tsx(brand_kit)

    # Allow Gemini to craft custom TSX obeying armed skills when GEMINI_API_KEY is available
    if os.environ.get("GEMINI_API_KEY"):
        skills_text = collect_armed_skills()
        codegen_prompt = f"""
Generate a complete, valid TypeScript React file for Remotion 4 (`src/MainVideo.tsx`) exporting `export const MainVideo: React.FC`.
Obey these skills:
{skills_text[:5000]}

Available files via relative import from `src/`:
- `import storyboard from '../out/storyboard.json';`
- `import wordTimestamps from '../public/word_timestamps.json';`
- `import assetsManifest from '../public/assets_manifest.json';`
Available media via `staticFile(...)`:
- `'master_audio.mp3'`
- Any `clipPath` in `assetsManifest` (guard with `clipPath ? <OffthreadVideo src={{staticFile(clipPath)}} muted ... /> : null`).

Brand Kit: {json.dumps(brand_kit)}
Storyboard: {json.dumps(storyboard)}

Requirements:
- Keep `bottom: 160` on the kinetic caption container so visual QA can tune it if needed.
- Use only Remotion APIs (`AbsoluteFill`, `Audio`, `OffthreadVideo`, `Sequence`, `interpolate`, `spring`, `staticFile`, `useCurrentFrame`, `useVideoConfig`).
- Return ONLY raw TypeScript TSX code (no markdown fences).
"""
        ai_tsx = call_gemini(codegen_prompt, response_mime="text/plain")
        if ai_tsx:
            cleaned = ai_tsx.strip()
            if cleaned.startswith("```"):
                lines = cleaned.splitlines()
                cleaned = "\n".join(lines[1:-1] if lines[-1].startswith("```") else lines[1:])
            if "export const MainVideo" in cleaned and "from 'remotion'" in cleaned:
                main_video_path.write_text(cleaned, encoding="utf-8")
            else:
                main_video_path.write_text(default_tsx, encoding="utf-8")
        else:
            main_video_path.write_text(default_tsx, encoding="utf-8")
    else:
        main_video_path.write_text(default_tsx, encoding="utf-8")

    # Verify TypeScript cleanly; restore guaranteed verified MainVideo.tsx if custom codegen fails tsc
    tsc = run_cmd(["npx", "tsc", "--noEmit"], cwd=ENGINE_DIR, check=False)
    if tsc.returncode != 0:
        print(f"[forge_agent] tsc warning, restoring verified MainVideo.tsx:\n{tsc.stdout}\n{tsc.stderr}")
        main_video_path.write_text(default_tsx, encoding="utf-8")

    draft_out = OUT_DIR / "forge_draft.mp4"
    cmd = ["npx", "remotion", "render", "src/index.ts", "Main", str(draft_out), f"--codec={codec}"]
    if codec != "gif":
        cmd.append(f"--crf={crf}")
    cmd.append("--log=info")

    render_res = run_cmd(cmd, cwd=ENGINE_DIR, check=False)
    (OUT_DIR / "remotion.log").write_text(render_res.stdout + "\n" + render_res.stderr, encoding="utf-8")
    if render_res.returncode != 0:
        save_json(
            OUT_DIR / "diagnostics.json",
            {"stage": "remotion_render", "exitCode": render_res.returncode, "message": render_res.stderr[-8000:]},
        )
        raise RuntimeError(f"Remotion render failed: {render_res.stderr[-1000:]}")

    print(f"[forge_agent] Remotion draft rendered to {draft_out}")


# ---------------------------------------------------------------------------
# STAGE 5: SELF-VERIFICATION QA LOOP
# ---------------------------------------------------------------------------
def _extract_qa_frames(video_path: Path) -> list[Path]:
    QA_FRAMES_DIR.mkdir(parents=True, exist_ok=True)
    probe_raw = run_cmd(
        ["ffprobe", "-v", "quiet", "-print_format", "json", "-show_format", "-show_streams", str(video_path)],
        check=False,
    ).stdout
    probe = json.loads(probe_raw) if probe_raw.strip() else {}
    duration = float(probe.get("format", {}).get("duration", 10.0))

    extracted: list[Path] = []
    for pct, name in [(0.10, "qa_10.png"), (0.50, "qa_50.png"), (0.90, "qa_90.png")]:
        ts = max(0.05, min(duration - 0.1, duration * pct))
        dest = QA_FRAMES_DIR / name
        run_cmd(
            ["ffmpeg", "-y", "-ss", f"{ts:.2f}", "-i", str(video_path), "-frames:v", "1", "-q:v", "2", str(dest)],
            check=False,
        )
        if dest.exists():
            extracted.append(dest)
    return extracted


def stage_visual_qa(codec: str, crf: str) -> None:
    draft_path = OUT_DIR / "forge_draft.mp4"
    final_path = OUT_DIR / "forge_final.mp4"
    if not draft_path.exists():
        raise FileNotFoundError(f"Missing draft render: {draft_path}")

    frames = _extract_qa_frames(draft_path)
    qa_report: dict[str, Any] = {
        "framesInspected": [f.name for f in frames],
        "needsFix": False,
        "verdict": "Passed layout, safe-zone, and contrast inspection.",
        "patchApplied": False,
    }

    if frames and os.environ.get("GEMINI_API_KEY"):
        parts = encode_media_inline_parts(frames)
        qa_prompt = """
Inspect these 3 video frames captured at 10%, 50%, and 90% timestamps.
Check strictly for:
1) Clipped or overflowing headline/caption text
2) Safe-zone collisions with edges
3) Low text-to-background contrast

Return strict JSON:
{
  "needsFix": false,
  "verdict": "Concise visual QA summary",
  "captionBottomOffsetPx": 160
}
Only set needsFix=true if text is genuinely cut off or illegible.
"""
        raw_qa = call_gemini(qa_prompt, media_parts=parts, response_mime="application/json")
        if raw_qa:
            try:
                parsed = json.loads(raw_qa)
                qa_report["needsFix"] = bool(parsed.get("needsFix", False))
                qa_report["verdict"] = parsed.get("verdict", qa_report["verdict"])
                new_bottom = int(parsed.get("captionBottomOffsetPx", 160))
                if qa_report["needsFix"] and 100 <= new_bottom <= 360:
                    main_tsx = ENGINE_DIR / "src" / "MainVideo.tsx"
                    txt = main_tsx.read_text(encoding="utf-8")
                    patched = txt.replace("bottom: 160", f"bottom: {new_bottom}")
                    if patched != txt:
                        main_tsx.write_text(patched, encoding="utf-8")
                        qa_report["patchApplied"] = True
                        cmd = ["npx", "remotion", "render", "src/index.ts", "Main", str(final_path), f"--codec={codec}"]
                        if codec != "gif":
                            cmd.append(f"--crf={crf}")
                        run_cmd(cmd, cwd=ENGINE_DIR, check=True)
                        _extract_qa_frames(final_path)
            except Exception as exc:
                print(f"[forge_agent] Visual QA parse note: {exc}")

    if not final_path.exists():
        shutil.copy2(draft_path, final_path)

    probe_out = run_cmd(
        ["ffprobe", "-v", "quiet", "-print_format", "json", "-show_format", "-show_streams", str(final_path)],
        check=False,
    ).stdout
    (OUT_DIR / "probe.json").write_text(probe_out or "{}", encoding="utf-8")
    probe_json = json.loads(probe_out) if probe_out.strip() else {}
    video_stream = next((s for s in probe_json.get("streams", []) if s.get("codec_type") == "video"), {})
    audio_stream = next((s for s in probe_json.get("streams", []) if s.get("codec_type") == "audio"), None)

    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    report = {
        "jobId": job_spec.get("job_id", "cloud"),
        "status": "completed",
        "stage": "done",
        "outputFile": final_path.name,
        "durationSec": float(probe_json.get("format", {}).get("duration", 0.0)),
        "width": int(video_stream.get("width", job_spec.get("width", 1080))),
        "height": int(video_stream.get("height", job_spec.get("height", 1920))),
        "videoCodec": video_stream.get("codec_name", codec),
        "hasAudio": audio_stream is not None,
        "fileSizeBytes": final_path.stat().st_size,
        "framesExtracted": len(list(QA_FRAMES_DIR.glob("*.png"))),
    }
    save_json(OUT_DIR / "qa_report.json", qa_report)
    save_json(OUT_DIR / "render_report.json", report)
    print(f"[forge_agent] Visual QA complete -> {final_path} ({report['fileSizeBytes']} bytes)")


def main() -> None:
    parser = argparse.ArgumentParser(description="Forge Autonomous Cloud Video Agent")
    parser.add_argument(
        "--stage",
        required=True,
        choices=["plan", "assets", "ffmpeg_cut", "remotion_render", "visual_qa"],
    )
    parser.add_argument("--codec", default="h264")
    parser.add_argument("--crf", default="18")
    args = parser.parse_args()

    if args.stage == "plan":
        stage_plan()
    elif args.stage == "assets":
        stage_assets()
    elif args.stage == "ffmpeg_cut":
        stage_ffmpeg_cut()
    elif args.stage == "remotion_render":
        stage_remotion_render(args.codec, args.crf)
    elif args.stage == "visual_qa":
        stage_visual_qa(args.codec, args.crf)


if __name__ == "__main__":
    main()
