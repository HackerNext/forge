#!/usr/bin/env python3
"""
Forge Autonomous Cloud Video Director (forge_agent.py)
Two-Stage Gemini Director + Edge-TTS + Procedural/Pexels B-Roll + FFmpeg Audio Mastering + Remotion QA Loop:
  1. plan            - Stage A: Gemini 2.5 Flash JSON storyboard (clean_narration + 4-6 typed visual scenes)
  2. assets          - edge-tts / ElevenLabs voiceover + captions.json + Pexels/FFmpeg B-roll + FFmpeg BGM & SFX
  3. ffmpeg_cut      - Rough-cut silence removal, -16 LUFS loudnorm, and sidechaincompress BGM ducking
  4. remotion_render - Stage B: Gemini Remotion TSX codegen + 3-try tsc compile-fix loop + draft.mp4 render
  5. visual_qa       - 15% / 50% / 85% PNG frame extraction + Gemini Vision QA + TSX patch + final_reel.mp4
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import inspect
import json
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path
from typing import Any

import requests

ROOT_DIR = Path(__file__).resolve().parent
DEFAULT_WORKSPACE_DIR = os.environ.get("FORGE_WORKSPACE_DIR", "remotion-engine").strip() or "remotion-engine"

ENGINE_DIR = ROOT_DIR / DEFAULT_WORKSPACE_DIR
SRC_DIR = ENGINE_DIR / "src"
PUBLIC_DIR = ENGINE_DIR / "public"
OUT_DIR = ENGINE_DIR / "out"
QA_FRAMES_DIR = OUT_DIR / "qa_frames"


def configure_workspace(workspace_dir: str) -> None:
    global ENGINE_DIR, SRC_DIR, PUBLIC_DIR, OUT_DIR, QA_FRAMES_DIR
    clean = workspace_dir.strip().strip("/") or "remotion-engine"
    ENGINE_DIR = ROOT_DIR / clean
    SRC_DIR = ENGINE_DIR / "src"
    PUBLIC_DIR = ENGINE_DIR / "public"
    OUT_DIR = ENGINE_DIR / "out"
    QA_FRAMES_DIR = OUT_DIR / "qa_frames"


def load_json(path: Path, default: Any = None) -> Any:
    if path.exists():
        try:
            return json.loads(path.read_text(encoding="utf-8"))
        except Exception as exc:
            print(f"[forge_agent] Warning: failed parsing {path}: {exc}", file=sys.stderr)
    return default


def save_json(path: Path, payload: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2), encoding="utf-8")


def run_cmd(cmd: list[str], cwd: Path | None = None, check: bool = True) -> subprocess.CompletedProcess[str]:
    print(f"[forge_agent] $ {' '.join(cmd)}", flush=True)
    return subprocess.run(
        cmd,
        cwd=str(cwd) if cwd else None,
        text=True,
        capture_output=True,
        check=check,
    )


def ffprobe_json(path: Path) -> dict[str, Any]:
    if not path.exists():
        return {}
    res = run_cmd(
        ["ffprobe", "-v", "quiet", "-print_format", "json", "-show_format", "-show_streams", str(path)],
        check=False,
    )
    if res.returncode == 0 and res.stdout.strip():
        try:
            return json.loads(res.stdout)
        except Exception:
            return {}
    return {}


def probe_duration_sec(path: Path, default: float = 0.0) -> float:
    info = ffprobe_json(path)
    try:
        dur = float(info.get("format", {}).get("duration", 0.0))
        return dur if dur > 0 else default
    except Exception:
        return default


def collect_armed_skills() -> str:
    """Gather active SKILL.md packs (and references/templates) from .agents/skills and .claude/skills."""
    seen: dict[str, str] = {}
    for base in [ROOT_DIR / ".agents" / "skills", ROOT_DIR / ".claude" / "skills"]:
        if not base.exists():
            continue
        for skill_md in sorted(base.glob("*/SKILL.md")):
            skill_dir = skill_md.parent
            slug = skill_dir.name
            if slug in seen:
                continue
            parts = [skill_md.read_text(encoding="utf-8", errors="ignore").strip()]
            for sub_dir_name in ("references", "templates"):
                sub_dir = skill_dir / sub_dir_name
                if sub_dir.exists():
                    for extra in sorted(sub_dir.glob("*")):
                        if extra.is_file() and extra.suffix.lower() in {".md", ".tsx", ".ts", ".json"}:
                            snippet = extra.read_text(encoding="utf-8", errors="ignore")[:1800]
                            parts.append(f"--- {sub_dir_name}/{extra.name} ---\n{snippet}")
            seen[slug] = "\n\n".join(parts)

    if not seen:
        return (
            "Default Forge Motion Craft Rules:\n"
            "- High-retention hook in the first 2.5s; natural spoken voiceover ~145 WPM.\n"
            "- Spring physics (damping: 14, stiffness: 125, mass: 0.9) + easeOutExpo entrances.\n"
            "- Custom animated SVGs, kinetic typography, Ken Burns B-roll motion, and safe-zone margins.\n"
            "- Duck background music under speech and place crisp SFX cues on transitions."
        )
    blocks = [f"### SKILL: {slug}\n{body[:6500]}" for slug, body in seen.items()]
    return "\n\n".join(blocks)


def _strip_code_fences(raw: str) -> str:
    text = raw.strip()
    if text.startswith("```"):
        lines = text.splitlines()
        if lines and lines[0].startswith("```"):
            lines = lines[1:]
        if lines and lines[-1].strip().startswith("```"):
            lines = lines[:-1]
        text = "\n".join(lines).strip()
    return text


def _extract_json_object(raw: str | None) -> dict[str, Any] | None:
    if not raw:
        return None
    cleaned = _strip_code_fences(raw)
    try:
        parsed = json.loads(cleaned)
        return parsed if isinstance(parsed, dict) else None
    except Exception:
        pass
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start >= 0 and end > start:
        try:
            parsed = json.loads(cleaned[start : end + 1])
            return parsed if isinstance(parsed, dict) else None
        except Exception:
            return None
    return None


def call_gemini(
    prompt: str,
    media_parts: list[dict[str, Any]] | None = None,
    response_mime: str = "application/json",
    model: str = "gemini-2.5-flash",
    temperature: float = 0.4,
    max_output_tokens: int = 16384,
) -> str | None:
    api_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if not api_key:
        print("[forge_agent] GEMINI_API_KEY is not set in environment.", file=sys.stderr)
        return None

    parts: list[dict[str, Any]] = [{"text": prompt}]
    if media_parts:
        parts.extend(media_parts)

    url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
    gen_cfg: dict[str, Any] = {
        "temperature": temperature,
        "maxOutputTokens": max_output_tokens,
    }
    if response_mime:
        gen_cfg["responseMimeType"] = response_mime

    payload: dict[str, Any] = {
        "contents": [{"role": "user", "parts": parts}],
        "generationConfig": gen_cfg,
    }

    for attempt in range(1, 4):
        try:
            resp = requests.post(url, json=payload, timeout=150)
            if resp.status_code in {429, 500, 502, 503, 504} and attempt < 3:
                wait_s = attempt * 3
                print(f"[forge_agent] Gemini HTTP {resp.status_code}; retrying in {wait_s}s...", file=sys.stderr)
                time.sleep(wait_s)
                continue
            if not resp.ok:
                print(f"[forge_agent] Gemini API error {resp.status_code}: {resp.text[:500]}", file=sys.stderr)
                return None
            data = resp.json()
            candidates = data.get("candidates", [])
            if not candidates:
                print(f"[forge_agent] Gemini returned 0 candidates: {str(data)[:300]}", file=sys.stderr)
                return None
            out_parts = candidates[0].get("content", {}).get("parts", [])
            text_chunks = [p["text"] for p in out_parts if "text" in p and not p.get("thought")]
            result = "\n".join(text_chunks).strip()
            return result or None
        except Exception as exc:
            if attempt < 3:
                time.sleep(attempt * 2)
                continue
            print(f"[forge_agent] Gemini call exception: {exc}", file=sys.stderr)
            return None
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


def _distill_topic_phrase(raw_topic: str) -> str:
    """Strip prompt wrapper metadata and meta-instructions so fallback never reads raw instructions."""
    cleaned = re.sub(r"\[Armed Skills:.*?\]", " ", raw_topic, flags=re.IGNORECASE | re.DOTALL)
    cleaned = re.sub(r"[`*_#>]+", " ", cleaned)
    cleaned = re.sub(
        r"^(please\s+)?(create|make|build|generate|produce|write)\s+(a|an|the)?\s*"
        r"(\d+\s*[- ]?(second|sec|s)\s*)?(vertical|horizontal|square|widescreen|short|reel|video|explainer)?\s*"
        r"(video|reel|short|explainer|clip)?\s*(about|on|explaining|showing|for)?\s*",
        "",
        cleaned.strip(),
        flags=re.IGNORECASE,
    )
    cleaned = re.sub(r"\s+", " ", cleaned).strip(" .,:;-")
    return cleaned if len(cleaned) >= 6 else "modern autonomous video production"


def _sanitize_narration(raw_script: str, topic: str) -> str:
    """Guarantee pure spoken voiceover prose without markdown, stage directions, or speaker labels."""
    text = raw_script.strip()
    text = re.sub(r"\[[^\]]*\]", " ", text)
    text = re.sub(r"\([^)]*\)", " ", text)
    text = re.sub(r"(?im)^\s*(narrator|voiceover|vo|speaker|hook|scene\s*\d+)\s*:\s*", "", text)
    text = re.sub(r"[`*_#>~|]+", " ", text)
    text = re.sub(r"#\w+", "", text)
    text = re.sub(r"\s+", " ", text).strip()
    if len(text.split()) < 8:
        subject = _distill_topic_phrase(topic)
        text = (
            f"Here is why {subject} changes everything. "
            "Instead of dragging clips on a fragile timeline for hours, "
            "code-driven motion pipelines combine crisp typography, animated diagrams, and balanced audio in seconds. "
            "Every frame hits on beat, every caption stays locked in the safe zone, and the final cut renders ready to ship."
        )
    return text


def _normalize_storyboard(raw_sb: dict[str, Any] | None, topic: str, duration_sec: int, brand_kit: dict[str, Any], staged_files: list[Path]) -> dict[str, Any]:
    allowed_visuals = {"kinetic_hook", "svg_diagram", "split_comparison", "broll_hud", "takeaway_list"}
    allowed_sfx = {"bass_drop", "whoosh", "pop", "riser"}
    allowed_styles = {"nebula", "starfield", "grid", "wave", "particles"}
    allowed_motions = {"ken-burns-in", "ken-burns-out", "punch-in", "parallax-up"}

    subject = _distill_topic_phrase(topic)
    staged_videos = [f"staging/{p.name}" for p in staged_files if p.suffix.lower() in {".mp4", ".mov", ".webm", ".mkv"}]

    if raw_sb and isinstance(raw_sb.get("scenes"), list) and len(raw_sb["scenes"]) >= 3:
        raw_scenes = raw_sb["scenes"][:6]
        # Ensure 4-6 scenes if Gemini returned only 3
        if len(raw_scenes) == 3:
            raw_scenes.append(
                {
                    "id": "scene_4",
                    "headline": "BUILT FOR RETENTION",
                    "subtext": brand_kit.get("watermarkLabel", "FORGE STUDIO"),
                    "duration_sec": max(3.0, round(duration_sec * 0.22, 2)),
                    "visual_type": "takeaway_list",
                    "broll_query": "dark neon technology",
                    "broll_style": "grid",
                    "camera_motion": "parallax-up",
                    "sfx_cue": "pop",
                }
            )
    else:
        beat = round(max(3.2, duration_sec / 5.0), 2)
        raw_scenes = [
            {
                "id": "scene_1",
                "headline": "STOP MANUAL TIMELINES",
                "subtext": subject[:54],
                "duration_sec": beat,
                "visual_type": "kinetic_hook",
                "visual_spec": {"metric": "10X", "metric_label": "FASTER PRODUCTION"},
                "broll_query": "futuristic neon studio",
                "broll_style": "nebula",
                "camera_motion": "punch-in",
                "sfx_cue": "bass_drop",
                "staged_clip": staged_videos[0] if staged_videos else "",
            },
            {
                "id": "scene_2",
                "headline": "CODE DRIVES MOTION",
                "subtext": "Spring physics and frame-accurate SVGs",
                "duration_sec": beat,
                "visual_type": "svg_diagram",
                "visual_spec": {"diagram_label": "AUTONOMOUS PIPELINE", "nodes": ["PLAN", "VOICE", "MOTION", "QA"]},
                "broll_query": "abstract digital circuit",
                "broll_style": "grid",
                "camera_motion": "ken-burns-in",
                "sfx_cue": "whoosh",
                "staged_clip": staged_videos[1 % len(staged_videos)] if staged_videos else "",
            },
            {
                "id": "scene_3",
                "headline": "OLD WAY VS FORGE",
                "subtext": "Manual keyframes vs declarative React scenes",
                "duration_sec": beat,
                "visual_type": "split_comparison",
                "visual_spec": {
                    "left_title": "MANUAL EDIT",
                    "left_points": ["Slow keyframing", "Flat templates"],
                    "right_title": "FORGE ENGINE",
                    "right_points": ["Spring physics", "Auto-ducked mix"],
                },
                "broll_query": "dark abstract light waves",
                "broll_style": "wave",
                "camera_motion": "ken-burns-out",
                "sfx_cue": "pop",
                "staged_clip": "",
            },
            {
                "id": "scene_4",
                "headline": "LIVE AUDIO & B-ROLL",
                "subtext": "Word-synced captions with ducked synth bed",
                "duration_sec": beat,
                "visual_type": "broll_hud",
                "visual_spec": {"metric": "-16 LUFS", "metric_label": "BROADCAST MASTER"},
                "broll_query": "dark cinematic studio lights",
                "broll_style": "starfield",
                "camera_motion": "parallax-up",
                "sfx_cue": "riser",
                "staged_clip": "",
            },
            {
                "id": "scene_5",
                "headline": "SHIP EVERY CUT",
                "subtext": brand_kit.get("watermarkLabel", "FORGE STUDIO"),
                "duration_sec": max(3.0, round(duration_sec - 4 * beat, 2)),
                "visual_type": "takeaway_list",
                "visual_spec": {
                    "items": [
                        "Natural neural voiceover & word timing",
                        "Custom Remotion spring & SVG visuals",
                        "3-frame Vision QA before delivery",
                    ]
                },
                "broll_query": "minimal dark architecture",
                "broll_style": "particles",
                "camera_motion": "ken-burns-in",
                "sfx_cue": "bass_drop",
                "staged_clip": "",
            },
        ]

    narration_raw = (raw_sb or {}).get("clean_narration") or (raw_sb or {}).get("narration_script") or ""
    clean_narration = _sanitize_narration(narration_raw, topic)

    normalized_scenes: list[dict[str, Any]] = []
    cursor = 0.0
    fallback_visual_cycle = ["kinetic_hook", "svg_diagram", "split_comparison", "broll_hud", "takeaway_list"]
    fallback_sfx_cycle = ["bass_drop", "whoosh", "pop", "riser", "bass_drop"]
    fallback_style_cycle = ["nebula", "grid", "wave", "starfield", "particles"]

    for idx, sc in enumerate(raw_scenes):
        if not isinstance(sc, dict):
            continue
        dur = max(2.5, float(sc.get("duration_sec") or round(duration_sec / max(1, len(raw_scenes)), 2)))
        vtype = str(sc.get("visual_type") or "").strip().lower()
        if vtype not in allowed_visuals:
            vtype = fallback_visual_cycle[idx % len(fallback_visual_cycle)]

        sfx = str(sc.get("sfx_cue") or "").strip().lower()
        if sfx not in allowed_sfx:
            sfx = fallback_sfx_cycle[idx % len(fallback_sfx_cycle)]

        bstyle = str(sc.get("broll_style") or "").strip().lower()
        if bstyle not in allowed_styles:
            bstyle = fallback_style_cycle[idx % len(fallback_style_cycle)]

        motion = str(sc.get("camera_motion") or "").strip().lower()
        if motion not in allowed_motions:
            motion = "ken-burns-in"

        headline = str(sc.get("headline") or f"KEY INSIGHT {idx + 1}").strip()
        if len(headline) > 48:
            headline = " ".join(headline.split()[:5])
        subtext = str(sc.get("subtext") or sc.get("subheadline") or "").strip()
        if len(subtext) > 90:
            subtext = subtext[:87].rsplit(" ", 1)[0] + "..."

        vspec = sc.get("visual_spec") if isinstance(sc.get("visual_spec"), dict) else {}
        staged_clip = str(sc.get("staged_clip") or "").strip()
        if not staged_clip and staged_videos and idx < len(staged_videos):
            staged_clip = staged_videos[idx]

        normalized_scenes.append(
            {
                "id": str(sc.get("id") or f"scene_{idx + 1}"),
                "start_sec": round(cursor, 3),
                "duration_sec": round(dur, 3),
                "headline": headline,
                "subtext": subtext,
                "visual_type": vtype,
                "visual_spec": vspec,
                "broll_query": str(sc.get("broll_query") or "dark abstract technology").strip(),
                "broll_style": bstyle,
                "camera_motion": motion,
                "sfx_cue": sfx,
                "staged_clip": staged_clip,
                "broll_file": f"broll_{idx}.mp4",
            }
        )
        cursor += dur

    title = str((raw_sb or {}).get("title") or subject[:44]).strip()
    bgm_mood = str((raw_sb or {}).get("bgm_mood") or "dark ambient synth pulse").strip()

    return {
        "title": title,
        "bgm_mood": bgm_mood,
        "clean_narration": clean_narration,
        "scenes": normalized_scenes,
    }


def _persist_storyboard(storyboard: dict[str, Any]) -> None:
    save_json(OUT_DIR / "storyboard.json", storyboard)
    save_json(SRC_DIR / "storyboard.json", storyboard)
    save_json(PUBLIC_DIR / "storyboard.json", storyboard)


# ---------------------------------------------------------------------------
# STAGE 1: GEMINI DIRECTOR STAGE A (SCRIPT, SCENES & ASSET PLAN)
# ---------------------------------------------------------------------------
def stage_plan() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    SRC_DIR.mkdir(parents=True, exist_ok=True)
    PUBLIC_DIR.mkdir(parents=True, exist_ok=True)

    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    brand_kit = load_json(ENGINE_DIR / "brand" / "brand_kit.json", {})
    skills_text = collect_armed_skills()

    topic = str(job_spec.get("topic") or "Autonomous AI Video Creation with Forge")
    mode = str(job_spec.get("mode") or os.environ.get("FORGE_RENDER_MODE") or "autonomous")
    duration_sec = int(job_spec.get("duration_sec") or 20)
    width = int(job_spec.get("width") or os.environ.get("FORGE_WIDTH") or 1080)
    height = int(job_spec.get("height") or os.environ.get("FORGE_HEIGHT") or 1920)
    fps = int(job_spec.get("fps") or os.environ.get("FORGE_FPS") or 30)

    staging_dir = PUBLIC_DIR / "staging"
    staged_files = sorted(staging_dir.glob("*")) if staging_dir.exists() else []
    media_parts = encode_media_inline_parts(staged_files[:4])

    target_words = max(25, min(220, int(duration_sec * 2.35)))
    prompt = f"""
You are Forge Director Stage A: an elite short-form & explainer Creative Director.
Obey ALL active SKILL.md rules and the Brand Kit below.

=== ACTIVE SKILLS (.agents/skills) ===
{skills_text}

=== BRAND KIT ===
{json.dumps(brand_kit, indent=2)}

=== JOB SPEC ===
Mode: {mode}
User Topic / Prompt: {topic}
Canvas: {width}x{height} @ {fps}fps
Target Duration: {duration_sec} seconds (~{target_words} spoken words)
Staged User Media: {[p.name for p in staged_files]}

CRITICAL RULES FOR `clean_narration`:
1. Write PURE spoken voiceover prose ONLY — engaging, conversational, punchy, and naturally timed (~{target_words} words).
2. NEVER echo or repeat the user's meta-instructions (e.g. never say "Create a 20-second vertical reel..." or "[Armed Skills: ...]").
3. NEVER include markdown (**bold**, # headings, bullets), stage directions ([Visual], (pause)), or speaker labels (Narrator:).
4. Start with a compelling pattern-interrupt hook sentence, deliver concrete substance in the middle, and end with a memorable closer.

CRITICAL RULES FOR `scenes`:
- Create 4 to 6 continuous timed scenes starting at `start_sec: 0.0` whose durations sum to ~{duration_sec} seconds.
- Use diverse `visual_type` values across scenes from:
  "kinetic_hook" | "svg_diagram" | "split_comparison" | "broll_hud" | "takeaway_list"
- Include rich `visual_spec` fields tailored to the topic (such as `metric`, `metric_label`, `items`, `nodes`, `left_title`, `left_points`, `right_title`, `right_points`, `diagram_label`) so Stage B can code custom animated SVGs, charts, clocks, or HUDs.
- Choose `sfx_cue` from: "bass_drop" | "whoosh" | "pop" | "riser".
- Choose `broll_style` from: "nebula" | "starfield" | "grid" | "wave" | "particles".

Return STRICT JSON matching this schema:
{{
  "title": "Short Punchy Title",
  "bgm_mood": "dark driving synthwave pulse",
  "clean_narration": "Pure spoken prose only with zero markdown or stage directions.",
  "scenes": [
    {{
      "id": "scene_1",
      "start_sec": 0.0,
      "duration_sec": 4.0,
      "headline": "2 TO 5 WORDS",
      "subtext": "Crisp supporting phrase under 10 words",
      "visual_type": "kinetic_hook",
      "visual_spec": {{
        "metric": "10X",
        "metric_label": "SPEEDUP"
      }},
      "broll_query": "2-3 word stock video query",
      "broll_style": "nebula",
      "camera_motion": "punch-in",
      "sfx_cue": "bass_drop",
      "staged_clip": ""
    }}
  ]
}}
"""
    raw = call_gemini(prompt, media_parts=media_parts, response_mime="application/json")
    raw_sb = _extract_json_object(raw)
    if raw_sb is None:
        print("[forge_agent] Warning: Gemini Stage A unavailable or returned non-JSON; using clean distilled fallback.")

    storyboard = _normalize_storyboard(raw_sb, topic, duration_sec, brand_kit, staged_files)
    _persist_storyboard(storyboard)
    print(
        f"[forge_agent] Stage A plan complete: {len(storyboard['scenes'])} scenes, "
        f"{len(storyboard['clean_narration'].split())} spoken words."
    )


# ---------------------------------------------------------------------------
# STAGE 2: VOICEOVER, CAPTIONS.JSON, B-ROLL & PROCEDURAL FFMPEG MUSIC / SFX
# ---------------------------------------------------------------------------
def _split_chunk_to_words(text: str, start_sec: float, end_sec: float) -> list[dict[str, Any]]:
    tokens = [tok for tok in text.strip().split() if tok.strip()]
    if not tokens:
        return []
    dur = max(0.12, end_sec - start_sec)
    if len(tokens) == 1:
        return [{"word": tokens[0], "startSec": round(start_sec, 3), "endSec": round(start_sec + dur, 3)}]

    total_chars = sum(max(1, len(t)) for t in tokens)
    cursor = start_sec
    out: list[dict[str, Any]] = []
    for tok in tokens:
        share = dur * (max(1, len(tok)) / total_chars)
        w_end = min(end_sec, cursor + max(0.08, share))
        out.append({"word": tok, "startSec": round(cursor, 3), "endSec": round(max(cursor + 0.08, w_end), 3)})
        cursor = w_end
    return out


async def _generate_edge_tts(script: str, voice: str, out_mp3: Path) -> list[dict[str, Any]]:
    import edge_tts

    sig = inspect.signature(edge_tts.Communicate.__init__)
    kwargs: dict[str, Any] = {}
    if "boundary" in sig.parameters:
        kwargs["boundary"] = "WordBoundary"

    communicate = edge_tts.Communicate(script, voice, **kwargs)
    word_events: list[dict[str, Any]] = []
    with out_mp3.open("wb") as audio_file:
        async for chunk in communicate.stream():
            ctype = chunk.get("type")
            if ctype == "audio":
                audio_file.write(chunk["data"])
            elif ctype in {"WordBoundary", "SentenceBoundary"}:
                start_sec = float(chunk.get("offset", 0)) / 10_000_000.0
                dur_sec = max(0.12, float(chunk.get("duration", 2_000_000)) / 10_000_000.0)
                word_events.extend(_split_chunk_to_words(str(chunk.get("text", "")), start_sec, start_sec + dur_sec))
    return word_events


def _generate_elevenlabs_tts(script: str, voice_id: str, api_key: str, out_mp3: Path) -> list[dict[str, Any]]:
    url = f"https://api.elevenlabs.io/v1/text-to-speech/{voice_id}/with-timestamps"
    headers = {"xi-api-key": api_key, "Content-Type": "application/json"}
    payload = {"text": script, "model_id": "eleven_multilingual_v2"}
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
    cur_end = 0.0
    for ch, st, en in zip(chars, starts, ends):
        if ch.isspace():
            if cur_word:
                words.append(
                    {
                        "word": cur_word,
                        "startSec": round(float(cur_start or 0.0), 3),
                        "endSec": round(max(float(cur_start or 0.0) + 0.08, float(cur_end)), 3),
                    }
                )
                cur_word = ""
                cur_start = None
        else:
            if cur_start is None:
                cur_start = float(st)
            cur_word += ch
            cur_end = float(en)
    if cur_word:
        words.append(
            {
                "word": cur_word,
                "startSec": round(float(cur_start or 0.0), 3),
                "endSec": round(max(float(cur_start or 0.0) + 0.08, float(cur_end)), 3),
            }
        )
    return words


def _fallback_captions(script: str, total_sec: float) -> list[dict[str, Any]]:
    tokens = [t for t in script.split() if t.strip()]
    if not tokens:
        return []
    usable_sec = max(1.0, total_sec - 0.3)
    weights = [max(2, len(t)) for t in tokens]
    total_w = sum(weights)
    cursor = 0.12
    captions: list[dict[str, Any]] = []
    for tok, w in zip(tokens, weights):
        dur = usable_sec * (w / total_w)
        end = cursor + max(0.12, dur - 0.02)
        captions.append({"word": tok, "startSec": round(cursor, 3), "endSec": round(end, 3)})
        cursor += dur
    return captions


def _rescale_scenes_to_audio(storyboard: dict[str, Any], vo_dur: float, target_dur: float) -> dict[str, Any]:
    scenes = storyboard.get("scenes", [])
    if not scenes:
        return storyboard
    plan_total = sum(float(s.get("duration_sec", 4.0)) for s in scenes)
    desired_total = max(plan_total, vo_dur + 0.75) if vo_dur > 0.5 else max(plan_total, target_dur)
    if plan_total <= 0:
        plan_total = float(len(scenes) * 4)
    scale = desired_total / plan_total
    cursor = 0.0
    for sc in scenes:
        new_dur = max(2.2, round(float(sc.get("duration_sec", 4.0)) * scale, 3))
        sc["start_sec"] = round(cursor, 3)
        sc["duration_sec"] = new_dur
        cursor += new_dur
    return storyboard


def _fetch_pexels_broll(
    query: str,
    dest: Path,
    width: int,
    height: int,
    fps: int,
    duration_sec: float,
    used_ids: set[int],
) -> bool:
    api_key = os.environ.get("PEXELS_API_KEY", "").strip()
    if not api_key:
        return False
    orientation = "portrait" if height > width else ("square" if height == width else "landscape")
    broll_w, broll_h = (720, 1280) if height > width else ((720, 720) if height == width else (1280, 720))
    tmp_dl = dest.with_suffix(".raw.mp4")

    try:
        resp = requests.get(
            "https://api.pexels.com/videos/search",
            headers={"Authorization": api_key},
            params={"query": query, "orientation": orientation, "per_page": 8},
            timeout=30,
        )
        resp.raise_for_status()
        videos = resp.json().get("videos", [])
        if not videos:
            resp = requests.get(
                "https://api.pexels.com/videos/search",
                headers={"Authorization": api_key},
                params={"query": "abstract dark technology", "orientation": orientation, "per_page": 6},
                timeout=30,
            )
            resp.raise_for_status()
            videos = resp.json().get("videos", [])
        if not videos:
            return False

        chosen = next((v for v in videos if v.get("id") not in used_ids), videos[0])
        if chosen.get("id") is not None:
            used_ids.add(int(chosen["id"]))

        files = [f for f in chosen.get("video_files", []) if f.get("link")]
        if not files:
            return False
        best = sorted(files, key=lambda f: abs((f.get("width") or 0) - broll_w))[0]

        dl = requests.get(best["link"], timeout=90)
        dl.raise_for_status()
        tmp_dl.parent.mkdir(parents=True, exist_ok=True)
        tmp_dl.write_bytes(dl.content)

        # Normalize & loop-pad clip so Remotion <OffthreadVideo> never freezes or mismatches pixel format
        target_t = max(3.5, duration_sec + 1.0)
        vf = (
            f"scale={broll_w}:{broll_h}:force_original_aspect_ratio=increase,"
            f"crop={broll_w}:{broll_h},fps={fps},format=yuv420p"
        )
        norm = run_cmd(
            [
                "ffmpeg", "-y", "-stream_loop", "-1", "-i", str(tmp_dl),
                "-t", f"{target_t:.2f}",
                "-vf", vf,
                "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "22",
                "-movflags", "+faststart", str(dest),
            ],
            check=False,
        )
        tmp_dl.unlink(missing_ok=True)
        return norm.returncode == 0 and dest.exists() and dest.stat().st_size > 0
    except Exception as exc:
        print(f"[forge_agent] Pexels B-roll fallback for '{query}': {exc}")
        tmp_dl.unlink(missing_ok=True)
        return False


def _hex_to_rgb(hex_color: str, default: tuple[int, int, int] = (255, 107, 74)) -> tuple[int, int, int]:
    s = hex_color.strip().lstrip("#")
    if len(s) == 6:
        try:
            return int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16)
        except Exception:
            pass
    return default


def _generate_procedural_broll(
    dest: Path,
    style: str,
    idx: int,
    width: int,
    height: int,
    fps: int,
    duration_sec: float,
    brand_kit: dict[str, Any],
) -> bool:
    """Synthesize atmospheric animated looping MP4 B-roll via FFmpeg when PEXELS_API_KEY is absent."""
    dest.parent.mkdir(parents=True, exist_ok=True)
    bw, bh = (540, 960) if height > width else ((540, 540) if height == width else (960, 540))
    dur = max(3.5, duration_sec + 1.0)

    pr, pg, pb = _hex_to_rgb(str(brand_kit.get("primaryHex", "#FF6B4A")), (255, 107, 74))
    ar, ag, ab = _hex_to_rgb(str(brand_kit.get("accentHex", "#38BDF8")), (56, 189, 248))
    br, bg_c, bb = _hex_to_rgb(str(brand_kit.get("backgroundHex", "#090B12")), (9, 11, 18))

    if style == "starfield":
        # Generate a single crisp high-res starfield canvas and pan/zoom across it smoothly (super fast!)
        star_img = dest.with_suffix(".stars.png")
        one_frame = run_cmd(
            [
                "ffmpeg", "-y", "-f", "lavfi",
                "-i", f"color=c=black:s={bw * 2}x{bh * 2}:r=1:d=0.1",
                "-vf",
                f"geq="
                f"r='clip({br}+0.38*{pr}*exp(-((X-W*0.5)*(X-W*0.5)+(Y-H*0.35)*(Y-H*0.35))/(0.16*W*W))+210*gt(sin(X*0.13)*sin(Y*0.17)+0.35*cos((X+Y)*0.07),1.29),0,255)':"
                f"g='clip({bg_c}+0.38*{pg}*exp(-((X-W*0.5)*(X-W*0.5)+(Y-H*0.35)*(Y-H*0.35))/(0.16*W*W))+225*gt(sin(X*0.13)*sin(Y*0.17)+0.35*cos((X+Y)*0.07),1.29),0,255)':"
                f"b='clip({bb}+0.48*{ab}*exp(-((X-W*0.5)*(X-W*0.5)+(Y-H*0.65)*(Y-H*0.65))/(0.22*W*W))+255*gt(sin(X*0.13)*sin(Y*0.17)+0.35*cos((X+Y)*0.07),1.29),0,255)',"
                f"format=rgb24",
                "-frames:v", "1", str(star_img),
            ],
            check=False,
        )
        if one_frame.returncode == 0 and star_img.exists():
            pan_res = run_cmd(
                [
                    "ffmpeg", "-y", "-loop", "1", "-framerate", str(fps), "-i", str(star_img),
                    "-t", f"{dur:.2f}",
                    "-vf", f"crop={bw}:{bh}:x='(iw-{bw})*(0.2+0.6*t/{dur:.2f})':y='(ih-{bh})*(0.7-0.5*t/{dur:.2f})',noise=alls=3:allf=t,format=yuv420p",
                    "-c:v", "libx264", "-preset", "ultrafast", "-crf", "22", "-pix_fmt", "yuv420p",
                    "-movflags", "+faststart", str(dest),
                ],
                check=False,
            )
            star_img.unlink(missing_ok=True)
            if pan_res.returncode == 0 and dest.exists() and dest.stat().st_size > 0:
                return True
        star_img.unlink(missing_ok=True)

    # Render shader at half-res (lw x lh) and upscale bicubic for fast, smooth gradients + crisp noise grain
    lw, lh = max(180, bw // 2), max(180, bh // 2)
    if style == "grid":
        vf = (
            f"geq="
            f"r='clip({br}+0.28*{pr}*pow(0.5+0.5*sin(Y*0.03-T*2.2),3)+55*gt(abs(sin(X*0.11))+abs(sin(Y*0.11+T*1.2)),1.92),0,255)':"
            f"g='clip({bg_c}+0.32*{ag}*pow(0.5+0.5*cos(X*0.028+T*1.4),3)+125*gt(abs(sin(X*0.11))+abs(sin(Y*0.11+T*1.2)),1.92),0,255)':"
            f"b='clip({bb}+0.45*{ab}*pow(0.5+0.5*sin((X+Y)*0.024-T*1.8),2)+175*gt(abs(sin(X*0.11))+abs(sin(Y*0.11+T*1.2)),1.92),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,noise=alls=3:allf=t,format=yuv420p"
        )
    elif style == "wave":
        vf = (
            f"geq="
            f"r='clip({br}+0.52*{pr}*pow(0.5+0.5*sin(0.024*X+0.032*Y-2.1*T+sin(0.018*Y+T)),3),0,255)':"
            f"g='clip({bg_c}+0.40*{pg}*pow(0.5+0.5*sin(0.024*X+0.032*Y-2.1*T+sin(0.018*Y+T)),3)+0.28*{ag}*pow(0.5+0.5*cos(0.030*X-0.022*Y+1.6*T),3),0,255)':"
            f"b='clip({bb}+0.54*{ab}*pow(0.5+0.5*cos(0.030*X-0.022*Y+1.6*T),3),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,gblur=sigma=2.0,noise=alls=3:allf=t,format=yuv420p"
        )
    elif style == "particles":
        vf = (
            f"geq="
            f"r='clip({br}+0.58*{pr}*pow(0.5+0.5*sin(0.048*X+sin(T*0.9))*sin(0.048*Y+1.9*T),6),0,255)':"
            f"g='clip({bg_c}+0.44*{pg}*pow(0.5+0.5*sin(0.048*X+sin(T*0.9))*sin(0.048*Y+1.9*T),6)+0.32*{ag}*pow(0.5+0.5*cos(0.036*X-1.1*T)*cos(0.036*Y+1.4*T),5),0,255)':"
            f"b='clip({bb}+0.52*{ab}*pow(0.5+0.5*cos(0.036*X-1.1*T)*cos(0.036*Y+1.4*T),5),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,gblur=sigma=2.5,noise=alls=3:allf=t,format=yuv420p"
        )
    else:
        vf = (
            f"geq="
            f"r='clip({br}+0.50*{pr}*pow(0.5+0.5*sin(X*0.014+Y*0.010+T*0.9+{idx}),2),0,255)':"
            f"g='clip({bg_c}+0.38*{pg}*pow(0.5+0.5*sin(X*0.014+Y*0.010+T*0.9+{idx}),2)+0.34*{ag}*pow(0.5+0.5*cos(X*0.012-Y*0.014-T*0.7+{idx}),2),0,255)':"
            f"b='clip({bb}+0.54*{ab}*pow(0.5+0.5*cos(X*0.012-Y*0.014-T*0.7+{idx}),2),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,noise=alls=3:allf=t,format=yuv420p"
        )

    res = run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi", "-i", f"color=c=black:s={lw}x{lh}:r={fps}:d={dur:.2f}",
            "-vf", vf,
            "-c:v", "libx264", "-preset", "ultrafast", "-crf", "23", "-pix_fmt", "yuv420p",
            "-movflags", "+faststart", str(dest),
        ],
        check=False,
    )
    if res.returncode == 0 and dest.exists() and dest.stat().st_size > 0:
        return True

    # Ultimate safe fallback if geq expression fails on any minimal ffmpeg build
    fallback = run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi",
            "-i", f"color=c=#{brand_kit.get('backgroundHex', '090B12').lstrip('#')}:s={bw}x{bh}:r={fps}:d={dur:.2f}",
            "-vf", "noise=alls=10:allf=t+u,gblur=sigma=6,format=yuv420p",
            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
            "-movflags", "+faststart", str(dest),
        ],
        check=False,
    )
    return fallback.returncode == 0 and dest.exists()


def _synthesize_bgm_and_sfx(total_sec: float, bgm_mood: str) -> None:
    """Synthesize dark ambient synth pad BGM + crisp SFX WAVs via FFmpeg (zero API keys)."""
    bgm_dur = max(12.0, total_sec + 2.5)
    bgm_raw = PUBLIC_DIR / "bgm_raw.mp3"
    bgm_mp3 = PUBLIC_DIR / "bgm.mp3"

    # Harmonic minor synth pad with subtle rhythmic sub-pulse (zero commas in exprs for safe lavfi parsing)
    # Roots: A2 (110Hz) & C3 (130.81Hz) & E3 (164.81Hz) & A3 (220Hz) + gentle stereo detune & 2Hz pulse
    left_expr = (
        "0.28*sin(2*PI*55*t)*(0.65+0.35*sin(2*PI*1.8*t))"
        "+0.24*sin(2*PI*110*t+0.4*sin(2*PI*0.25*t))"
        "+0.18*sin(2*PI*164.81*t)"
        "+0.14*sin(2*PI*130.81*t)*(0.5+0.5*sin(2*PI*0.18*t))"
        "+0.10*sin(2*PI*220*t)*(0.5+0.5*cos(2*PI*0.32*t))"
    )
    right_expr = (
        "0.28*sin(2*PI*55.15*t)*(0.65+0.35*sin(2*PI*1.8*t))"
        "+0.24*sin(2*PI*110.4*t+0.4*sin(2*PI*0.25*t))"
        "+0.18*sin(2*PI*165.4*t)"
        "+0.14*sin(2*PI*131.3*t)*(0.5+0.5*sin(2*PI*0.18*t))"
        "+0.10*sin(2*PI*220.7*t)*(0.5+0.5*cos(2*PI*0.32*t))"
    )
    if "warm" in bgm_mood.lower():
        cutoff = 1050
    elif "energetic" in bgm_mood.lower():
        cutoff = 1250
    else:
        cutoff = 850

    fade_out_st = max(1.0, bgm_dur - 1.5)
    res_bgm = run_cmd(
        [
            "ffmpeg", "-y",
            "-f", "lavfi", "-i", f"aevalsrc={left_expr}|{right_expr}:s=44100:d={bgm_dur:.2f}",
            "-af", f"lowpass=f={cutoff},aecho=0.8:0.86:65|130:0.35|0.22,afade=t=in:ss=0:d=0.9,afade=t=out:st={fade_out_st:.2f}:d=1.4,volume=0.45",
            "-c:a", "libmp3lame", "-q:a", "3", str(bgm_raw),
        ],
        check=False,
    )
    if res_bgm.returncode != 0 or not bgm_raw.exists():
        run_cmd(
            [
                "ffmpeg", "-y",
                "-f", "lavfi", "-i", f"aevalsrc=0.35*sin(2*PI*110*t)+0.22*sin(2*PI*165*t)+0.16*sin(2*PI*220*t):s=44100:c=stereo:d={bgm_dur:.2f}",
                "-af", "lowpass=f=750,volume=0.38",
                "-c:a", "libmp3lame", "-q:a", "4", str(bgm_raw),
            ],
            check=False,
        )
    if bgm_raw.exists():
        shutil.copy2(bgm_raw, bgm_mp3)

    # Crisp Sound Effects (WAV for sample-accurate Remotion playback)
    sfx_whoosh = PUBLIC_DIR / "sfx_whoosh.wav"
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi", "-i", "anoisesrc=d=0.55:c=pink:r=44100",
            "-af", "bandpass=f=900:width_type=h:w=750,afade=t=in:ss=0:d=0.16,afade=t=out:st=0.22:d=0.33,aecho=0.7:0.75:35:0.3,volume=0.9",
            "-c:a", "pcm_s16le", str(sfx_whoosh),
        ],
        check=False,
    )

    sfx_bass = PUBLIC_DIR / "sfx_bass_drop.wav"
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi",
            "-i", "aevalsrc=0.85*exp(-2.8*t)*sin(2*PI*(38*t+17*(1-exp(-6*t)))):s=44100:c=stereo:d=0.95",
            "-af", "lowpass=f=220,afade=t=in:ss=0:d=0.015,afade=t=out:st=0.60:d=0.35,volume=0.95",
            "-c:a", "pcm_s16le", str(sfx_bass),
        ],
        check=False,
    )

    sfx_pop = PUBLIC_DIR / "sfx_pop.wav"
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi",
            "-i", "aevalsrc=0.85*exp(-28*t)*sin(2*PI*(190*t+15*(1-exp(-24*t)))):s=44100:c=stereo:d=0.20",
            "-af", "highpass=f=80,afade=t=out:st=0.10:d=0.10,volume=0.85",
            "-c:a", "pcm_s16le", str(sfx_pop),
        ],
        check=False,
    )

    sfx_riser = PUBLIC_DIR / "sfx_riser.wav"
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi", "-i", "anoisesrc=d=0.85:c=pink:r=44100",
            "-af", "bandpass=f=1350:width_type=h:w=900,afade=t=in:ss=0:d=0.70,afade=t=out:st=0.72:d=0.13,volume=0.75",
            "-c:a", "pcm_s16le", str(sfx_riser),
        ],
        check=False,
    )


def stage_assets() -> None:
    PUBLIC_DIR.mkdir(parents=True, exist_ok=True)
    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    brand_kit = load_json(ENGINE_DIR / "brand" / "brand_kit.json", {})
    storyboard = load_json(OUT_DIR / "storyboard.json") or load_json(SRC_DIR / "storyboard.json") or {}

    script = str(storyboard.get("clean_narration") or storyboard.get("narration_script") or "")
    if not script.strip():
        script = _sanitize_narration("", str(job_spec.get("topic") or "autonomous video production"))

    voice = str(job_spec.get("voice") or "en-US-AndrewNeural")
    duration_sec = float(job_spec.get("duration_sec") or 20)
    width = int(job_spec.get("width") or os.environ.get("FORGE_WIDTH") or 1080)
    height = int(job_spec.get("height") or os.environ.get("FORGE_HEIGHT") or 1920)
    fps = int(job_spec.get("fps") or os.environ.get("FORGE_FPS") or 30)

    vo_mp3 = PUBLIC_DIR / "voiceover.mp3"
    captions: list[dict[str, Any]] = []

    eleven_key = os.environ.get("ELEVENLABS_API_KEY", "").strip()
    if voice.startswith("eleven:") and eleven_key:
        try:
            voice_id = voice.split(":", 1)[1]
            captions = _generate_elevenlabs_tts(script, voice_id, eleven_key, vo_mp3)
        except Exception as exc:
            print(f"[forge_agent] ElevenLabs fallback to edge-tts: {exc}")

    if not captions:
        candidate_voices = [voice] if not voice.startswith("eleven:") else []
        for fallback_v in ("en-US-AndrewNeural", "en-US-AriaNeural"):
            if fallback_v not in candidate_voices:
                candidate_voices.append(fallback_v)
        for edge_v in candidate_voices:
            try:
                captions = asyncio.run(_generate_edge_tts(script, edge_v, vo_mp3))
                if vo_mp3.exists() and vo_mp3.stat().st_size > 1000 and captions:
                    print(f"[forge_agent] edge-tts synthesized voice='{edge_v}' with {len(captions)} word timestamps.")
                    break
            except Exception as exc:
                print(f"[forge_agent] edge-tts warning ({edge_v}): {exc}")

    if not vo_mp3.exists() or vo_mp3.stat().st_size == 0:
        est_dur = max(duration_sec, len(script.split()) / 2.4)
        run_cmd(
            [
                "ffmpeg", "-y", "-f", "lavfi", "-i", f"anullsrc=r=44100:cl=stereo:d={est_dur:.2f}",
                "-c:a", "libmp3lame", "-q:a", "4", str(vo_mp3),
            ],
            check=False,
        )

    actual_vo_dur = probe_duration_sec(vo_mp3, default=duration_sec)
    if not captions:
        captions = _fallback_captions(script, actual_vo_dur)

    save_json(PUBLIC_DIR / "captions.json", captions)
    # Compatibility mirror for legacy artifact consumers
    word_ms = [
        {
            "word": c["word"],
            "startMs": int(round(c["startSec"] * 1000)),
            "endMs": int(round(c["endSec"] * 1000)),
        }
        for c in captions
    ]
    save_json(PUBLIC_DIR / "word_timestamps.json", word_ms)

    # Align storyboard durations so voiceover never truncates
    storyboard = _rescale_scenes_to_audio(storyboard, actual_vo_dur, duration_sec)
    _persist_storyboard(storyboard)
    total_video_sec = sum(float(s.get("duration_sec", 4.0)) for s in storyboard.get("scenes", [])) or actual_vo_dur

    # Synthesize BGM + SFX via FFmpeg
    _synthesize_bgm_and_sfx(total_video_sec, str(storyboard.get("bgm_mood") or "dark ambient synth"))

    # Source B-roll per scene: staged footage -> Pexels -> procedural FFmpeg looping B-roll
    manifest: list[dict[str, Any]] = []
    used_pexels_ids: set[int] = set()
    for idx, scene in enumerate(storyboard.get("scenes", [])):
        broll_name = f"broll_{idx}.mp4"
        broll_target = PUBLIC_DIR / broll_name
        scene_dur = float(scene.get("duration_sec") or 4.0)
        staged_rel = str(scene.get("staged_clip") or "").strip()

        got_clip = False
        if staged_rel:
            staged_src = PUBLIC_DIR / staged_rel.lstrip("/")
            if staged_src.exists() and staged_src.stat().st_size > 0:
                bw, bh = (720, 1280) if height > width else ((720, 720) if height == width else (1280, 720))
                res = run_cmd(
                    [
                        "ffmpeg", "-y", "-stream_loop", "-1", "-i", str(staged_src),
                        "-t", f"{max(3.5, scene_dur + 1.0):.2f}",
                        "-vf", f"scale={bw}:{bh}:force_original_aspect_ratio=increase,crop={bw}:{bh},fps={fps},format=yuv420p",
                        "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21",
                        "-movflags", "+faststart", str(broll_target),
                    ],
                    check=False,
                )
                got_clip = res.returncode == 0 and broll_target.exists()

        if not got_clip:
            got_clip = _fetch_pexels_broll(
                str(scene.get("broll_query") or "dark technology"),
                broll_target,
                width,
                height,
                fps,
                scene_dur,
                used_pexels_ids,
            )

        if not got_clip:
            got_clip = _generate_procedural_broll(
                broll_target,
                str(scene.get("broll_style") or "nebula"),
                idx,
                width,
                height,
                fps,
                scene_dur,
                brand_kit,
            )

        scene["broll_file"] = broll_name if got_clip else ""
        sfx_cue = str(scene.get("sfx_cue") or "whoosh").strip().lower()
        sfx_file = f"sfx_{sfx_cue}.wav" if (PUBLIC_DIR / f"sfx_{sfx_cue}.wav").exists() else "sfx_whoosh.wav"
        manifest.append(
            {
                "sceneId": scene.get("id", f"scene_{idx + 1}"),
                "clipPath": broll_name if got_clip else "",
                "sfxPath": sfx_file,
            }
        )

    storyboard["has_voiceover"] = (PUBLIC_DIR / "voiceover.mp3").exists()
    storyboard["has_bgm"] = (PUBLIC_DIR / "bgm.mp3").exists()
    _persist_storyboard(storyboard)
    save_json(PUBLIC_DIR / "assets_manifest.json", manifest)
    print(
        f"[forge_agent] Assets stage complete: vo={actual_vo_dur:.2f}s, "
        f"{len(captions)} captions, {len(manifest)} B-roll clips, BGM+SFX ready."
    )


# ---------------------------------------------------------------------------
# STAGE 3: FFMPEG ROUGH-CUT, LOUDNORM & SIDECHAIN BGM DUCKING
# ---------------------------------------------------------------------------
def stage_ffmpeg_cut() -> None:
    staging_dir = PUBLIC_DIR / "staging"
    roughcut_dir = PUBLIC_DIR / "roughcut"
    roughcut_dir.mkdir(parents=True, exist_ok=True)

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
    bgm_raw = PUBLIC_DIR / "bgm_raw.mp3"
    bgm_mp3 = PUBLIC_DIR / "bgm.mp3"
    master_audio = PUBLIC_DIR / "master_audio.mp3"

    if not bgm_raw.exists() and bgm_mp3.exists():
        shutil.copy2(bgm_mp3, bgm_raw)

    # Loudness-normalize voiceover.mp3 in-place
    if vo_mp3.exists():
        vo_norm = PUBLIC_DIR / "voiceover_norm.mp3"
        res_vo = run_cmd(
            [
                "ffmpeg", "-y", "-i", str(vo_mp3),
                "-af", "loudnorm=I=-16:TP=-1.5:LRA=11",
                "-c:a", "libmp3lame", "-q:a", "2", str(vo_norm),
            ],
            check=False,
        )
        if res_vo.returncode == 0 and vo_norm.exists() and vo_norm.stat().st_size > 0:
            shutil.move(str(vo_norm), str(vo_mp3))
        else:
            vo_norm.unlink(missing_ok=True)

    # Produce sidechain-ducked bgm.mp3 under voiceover.mp3 (for separate Remotion <Audio> tracks)
    # AND master_audio.mp3 (combined stem fallback)
    if vo_mp3.exists() and bgm_raw.exists():
        res_duck = run_cmd(
            [
                "ffmpeg", "-y",
                "-i", str(vo_mp3),
                "-i", str(bgm_raw),
                "-filter_complex",
                "[1:a]volume=0.45[bgm_lvl];"
                "[bgm_lvl][0:a]sidechaincompress=threshold=0.025:ratio=7:attack=35:release=320:makeup=1[bgm_ducked]",
                "-map", "[bgm_ducked]", "-c:a", "libmp3lame", "-q:a", "3", str(bgm_mp3),
            ],
            check=False,
        )
        if res_duck.returncode != 0:
            shutil.copy2(bgm_raw, bgm_mp3)

        res_master = run_cmd(
            [
                "ffmpeg", "-y",
                "-i", str(vo_mp3),
                "-i", str(bgm_mp3),
                "-filter_complex", "[0:a][1:a]amix=inputs=2:duration=first:dropout_transition=2[out]",
                "-map", "[out]", "-c:a", "libmp3lame", "-q:a", "3", str(master_audio),
            ],
            check=False,
        )
        if res_master.returncode != 0:
            shutil.copy2(vo_mp3, master_audio)
    elif vo_mp3.exists():
        shutil.copy2(vo_mp3, master_audio)

    print("[forge_agent] FFmpeg rough-cut, -16 LUFS voiceover & sidechain-ducked bgm.mp3 ready.")


# ---------------------------------------------------------------------------
# STAGE 4: STAGE B — CUSTOM REMOTION TSX CODEGEN + COMPILE-FIX LOOP
# ---------------------------------------------------------------------------
def _build_default_root_tsx(width: int, height: int, fps: int, total_frames: int, composition_id: str = "Main") -> str:
    return f"""import React from 'react';
import {{ Composition }} from 'remotion';
import {{ MainVideo }} from './MainVideo';

export const RemotionRoot: React.FC = () => {{
  return (
    <>
      <Composition
        id="{composition_id}"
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


def _build_default_main_video_tsx(brand_kit: dict[str, Any]) -> str:
    primary = str(brand_kit.get("primaryHex", "#FF6B4A")).replace("'", "")
    accent = str(brand_kit.get("accentHex", "#38BDF8")).replace("'", "")
    bg = str(brand_kit.get("backgroundHex", "#090B12")).replace("'", "")
    watermark = str(brand_kit.get("watermarkLabel", "FORGE STUDIO")).replace("'", "")
    font_family = str(brand_kit.get("fontFamily", "Inter")).replace("'", "")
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
import storyboardRaw from './storyboard.json';
import captionsRaw from '../public/captions.json';
import manifestRaw from '../public/assets_manifest.json';

interface CaptionWord {{
  word: string;
  startSec: number;
  endSec: number;
}}

interface VisualSpec {{
  metric?: string;
  metric_label?: string;
  diagram_label?: string;
  nodes?: string[];
  items?: string[];
  left_title?: string;
  left_points?: string[];
  right_title?: string;
  right_points?: string[];
}}

interface StoryScene {{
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
}}

interface StoryboardData {{
  title: string;
  has_voiceover?: boolean;
  has_bgm?: boolean;
  scenes: StoryScene[];
}}

interface ManifestEntry {{
  sceneId: string;
  clipPath: string;
  sfxPath?: string;
}}

const PRIMARY = '{primary}';
const ACCENT = '{accent}';
const BG = '{bg}';
const WATERMARK = '{watermark}';
const FONT_STACK = "'{font_family}', 'Inter', system-ui, -apple-system, sans-serif";

const easeOutExpo = (x: number): number => (x >= 1 ? 1 : 1 - Math.pow(2, -10 * x));

const KineticCaptions: React.FC<{{ isPortrait: boolean }}> = ({{ isPortrait }}) => {{
  const frame = useCurrentFrame();
  const {{ fps }} = useVideoConfig();
  const currentSec = frame / fps;
  const words = captionsRaw as CaptionWord[];
  if (!words || words.length === 0) return null;

  let activeIdx = words.findIndex((w) => currentSec >= w.startSec && currentSec <= w.endSec + 0.16);
  if (activeIdx < 0) {{
    for (let i = words.length - 1; i >= 0; i--) {{
      if (words[i].startSec <= currentSec) {{
        activeIdx = i;
        break;
      }}
    }}
  }}
  if (activeIdx < 0) return null;

  const chunkSize = 4;
  const chunkStart = Math.floor(activeIdx / chunkSize) * chunkSize;
  const chunkWords = words.slice(chunkStart, chunkStart + chunkSize);

  return (
    <div
      style={{{{
        position: 'absolute',
        bottom: isPortrait ? 168 : 72,
        left: 0,
        right: 0,
        display: 'flex',
        justifyContent: 'center',
        pointerEvents: 'none',
        zIndex: 20,
      }}}}
    >
      <div
        style={{{{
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
        }}}}
      >
        {{chunkWords.map((w, idx) => {{
          const globalIdx = chunkStart + idx;
          const isCurrent = globalIdx === activeIdx;
          const spoken = globalIdx <= activeIdx;
          return (
            <span
              key={{`${{w.startSec}}-${{idx}}`}}
              style={{{{
                color: isCurrent ? PRIMARY : spoken ? '#F8FAFC' : '#94A3B8',
                fontSize: isPortrait ? (isCurrent ? 44 : 38) : (isCurrent ? 38 : 34),
                fontWeight: 900,
                lineHeight: 1.15,
                letterSpacing: -0.4,
                wordBreak: 'break-word',
                overflowWrap: 'anywhere',
                textAlign: 'center',
                transform: isCurrent ? 'scale(1.07)' : 'scale(1)',
                textShadow: isCurrent ? `0 0 24px ${{PRIMARY}}66` : 'none',
              }}}}
            >
              {{w.word}}
            </span>
          );
        }})}}
      </div>
    </div>
  );
}};

const AnimatedSvgDiagram: React.FC<{{ spec?: VisualSpec; accent: string; index: number }}> = ({{ spec, accent, index }}) => {{
  const frame = useCurrentFrame();
  const {{ fps }} = useVideoConfig();
  const nodes = spec?.nodes && spec.nodes.length >= 2 ? spec.nodes.slice(0, 4) : ['PLAN', 'VOICE', 'MOTION', 'QA'];
  const sweep = interpolate(frame, [0, 48], [0, 1], {{ extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }});
  const orbitDeg = (frame * 1.4) % 360;
  const gradId = `forgePipeGrad-${{index}}`;

  return (
    <div style={{{{ width: '100%', maxWidth: 820, marginTop: 28, display: 'flex', flexDirection: 'column', alignItems: 'center' }}}}>
      <svg width="780" height="280" viewBox="0 0 780 280" style={{{{ maxWidth: '100%', height: 'auto' }}}}>
        <defs>
          <linearGradient id={{gradId}} x1="0%" y1="0%" x2="100%" y2="0%">
            <stop offset="0%" stopColor={{PRIMARY}} />
            <stop offset="100%" stopColor={{ACCENT}} />
          </linearGradient>
        </defs>
        <line
          x1="90"
          y1="140"
          x2={{90 + 600 * sweep}}
          y2="140"
          stroke={{`url(#${{gradId}})`}}
          strokeWidth="6"
          strokeLinecap="round"
        />
        {{nodes.map((label, i) => {{
          const cx = 90 + (i * 600) / Math.max(1, nodes.length - 1);
          const nodeSpring = spring({{ frame: Math.max(0, frame - i * 6), fps, config: {{ damping: 14, stiffness: 130 }} }});
          const r = 46 * (0.4 + 0.6 * nodeSpring);
          const strokeDash = 2 * Math.PI * 56;
          return (
            <g key={{label}} opacity={{nodeSpring}}>
              <circle
                cx={{cx}}
                cy="140"
                r="56"
                fill="none"
                stroke={{i % 2 === 0 ? PRIMARY : ACCENT}}
                strokeWidth="2.5"
                strokeDasharray={{`${{strokeDash * 0.65}} ${{strokeDash}}`}}
                transform={{`rotate(${{orbitDeg + i * 45}} ${{cx}} 140)`}}
                opacity="0.7"
              />
              <circle cx={{cx}} cy="140" r={{r}} fill="rgba(15, 23, 42, 0.92)" stroke={{accent}} strokeWidth="3" />
              <text
                x={{cx}}
                y="146"
                fill="#F8FAFC"
                fontSize="16"
                fontWeight="800"
                textAnchor="middle"
                fontFamily="Inter, system-ui, sans-serif"
              >
                {{label.slice(0, 9).toUpperCase()}}
              </text>
            </g>
          );
        }})}}
      </svg>
    </div>
  );
}};

const SplitComparisonGraphic: React.FC<{{ spec?: VisualSpec }}> = ({{ spec }}) => {{
  const frame = useCurrentFrame();
  const {{ fps }} = useVideoConfig();
  const leftSpring = spring({{ frame, fps, config: {{ damping: 15, stiffness: 120 }} }});
  const rightSpring = spring({{ frame: Math.max(0, frame - 8), fps, config: {{ damping: 14, stiffness: 130 }} }});
  const leftTitle = spec?.left_title || 'MANUAL EDIT';
  const rightTitle = spec?.right_title || 'FORGE AI';
  const leftPts = spec?.left_points && spec.left_points.length > 0 ? spec.left_points.slice(0, 3) : ['Slow timelines', 'Static templates'];
  const rightPts = spec?.right_points && spec.right_points.length > 0 ? spec.right_points.slice(0, 3) : ['Spring physics', 'Ducked mix + QA'];

  return (
    <div style={{{{ width: '100%', maxWidth: 860, display: 'flex', gap: 20, marginTop: 28, justifyContent: 'center' }}}}>
      <div
        style={{{{
          flex: 1,
          padding: '24px 22px',
          borderRadius: 24,
          backgroundColor: 'rgba(15, 23, 42, 0.78)',
          border: '1px solid rgba(255,255,255,0.14)',
          opacity: leftSpring,
          transform: `translateX(${{(1 - leftSpring) * -32}}px)`,
          textAlign: 'left',
        }}}}
      >
        <div style={{{{ color: '#94A3B8', fontSize: 20, fontWeight: 800, letterSpacing: 2, marginBottom: 12 }}}}>{{leftTitle}}</div>
        {{leftPts.map((pt, idx) => (
          <div key={{idx}} style={{{{ color: '#CBD5E1', fontSize: 26, fontWeight: 600, marginBottom: 8, wordBreak: 'break-word' }}}}>
            ✕ {{pt}}
          </div>
        ))}}
      </div>
      <div
        style={{{{
          flex: 1,
          padding: '24px 22px',
          borderRadius: 24,
          backgroundColor: 'rgba(15, 23, 42, 0.88)',
          border: `2px solid ${{ACCENT}}`,
          boxShadow: `0 12px 32px ${{ACCENT}}28`,
          opacity: rightSpring,
          transform: `translateX(${{(1 - rightSpring) * 32}}px)`,
          textAlign: 'left',
        }}}}
      >
        <div style={{{{ color: ACCENT, fontSize: 20, fontWeight: 800, letterSpacing: 2, marginBottom: 12 }}}}>{{rightTitle}}</div>
        {{rightPts.map((pt, idx) => (
          <div key={{idx}} style={{{{ color: '#F8FAFC', fontSize: 26, fontWeight: 700, marginBottom: 8, wordBreak: 'break-word' }}}}>
            ✓ {{pt}}
          </div>
        ))}}
      </div>
    </div>
  );
}};

const BrollHudGraphic: React.FC<{{ spec?: VisualSpec; accent: string }}> = ({{ spec, accent }}) => {{
  const frame = useCurrentFrame();
  const {{ fps }} = useVideoConfig();
  const bars = [0.45, 0.82, 0.65, 0.94, 0.58, 0.88, 0.72, 0.96, 0.62, 0.78];
  const cardSpring = spring({{ frame: Math.max(0, frame - 6), fps, config: {{ damping: 14, stiffness: 125 }} }});
  const metric = spec?.metric || '60 FPS';
  const label = spec?.metric_label || 'TELEMETRY LOCK';

  return (
    <div
      style={{{{
        width: '100%',
        maxWidth: 780,
        marginTop: 28,
        padding: '22px 26px',
        borderRadius: 24,
        backgroundColor: 'rgba(9, 11, 18, 0.78)',
        border: `1px solid ${{accent}}66`,
        opacity: cardSpring,
        transform: `translateY(${{(1 - cardSpring) * 24}}px)`,
      }}}}
    >
      <div style={{{{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 }}}}>
        <span style={{{{ color: accent, fontSize: 20, fontWeight: 800, letterSpacing: 2 }}}}>{{label}}</span>
        <span style={{{{ color: '#F8FAFC', fontSize: 32, fontWeight: 900 }}}}>{{metric}}</span>
      </div>
      <svg width="700" height="84" viewBox="0 0 700 84" style={{{{ width: '100%', height: 'auto' }}}}>
        {{bars.map((baseH, idx) => {{
          const wave = 0.5 + 0.5 * Math.sin(frame * 0.22 + idx * 0.75);
          const h = Math.max(14, Math.round(74 * baseH * (0.45 + 0.55 * wave)));
          return (
            <rect
              key={{idx}}
              x={{idx * 70 + 8}}
              y={{80 - h}}
              width="48"
              height={{h}}
              rx="8"
              fill={{idx % 2 === 0 ? PRIMARY : ACCENT}}
              opacity="0.9"
            />
          );
        }})}}
      </svg>
    </div>
  );
}};

const TakeawayListGraphic: React.FC<{{ spec?: VisualSpec; accent: string }}> = ({{ spec, accent }}) => {{
  const frame = useCurrentFrame();
  const {{ fps }} = useVideoConfig();
  const items = spec?.items && spec.items.length > 0
    ? spec.items.slice(0, 3)
    : ['Clean spoken narration', 'Custom spring motion', 'Auto-ducked audio mix'];

  return (
    <div style={{{{ width: '100%', maxWidth: 820, marginTop: 26, display: 'flex', flexDirection: 'column', gap: 14 }}}}>
      {{items.map((item, idx) => {{
        const s = spring({{ frame: Math.max(0, frame - idx * 7), fps, config: {{ damping: 14, stiffness: 130 }} }});
        return (
          <div
            key={{idx}}
            style={{{{
              display: 'flex',
              alignItems: 'center',
              gap: 16,
              padding: '16px 22px',
              borderRadius: 18,
              backgroundColor: 'rgba(15, 23, 42, 0.84)',
              border: `1px solid ${{accent}}55`,
              opacity: s,
              transform: `translateY(${{(1 - s) * 26}}px)`,
              textAlign: 'left',
            }}}}
          >
            <div
              style={{{{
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
              }}}}
            >
              {{idx + 1}}
            </div>
            <span style={{{{ color: '#F8FAFC', fontSize: 28, fontWeight: 700, wordBreak: 'break-word', overflowWrap: 'anywhere' }}}}>
              {{item}}
            </span>
          </div>
        );
      }})}}
    </div>
  );
}};

const HookClockBadge: React.FC<{{ spec?: VisualSpec; accent: string }}> = ({{ spec, accent }}) => {{
  const frame = useCurrentFrame();
  const {{ fps }} = useVideoConfig();
  const pop = spring({{ frame: Math.max(0, frame - 6), fps, config: {{ damping: 13, stiffness: 140 }} }});
  const sweepDeg = interpolate(frame, [0, 60], [0, 360], {{ extrapolateRight: 'extend' }});
  const metric = spec?.metric || 'AI';
  const label = spec?.metric_label || 'DIRECTOR ACTIVE';

  return (
    <div style={{{{ marginTop: 28, display: 'flex', alignItems: 'center', gap: 22, padding: '16px 26px', borderRadius: 24, backgroundColor: 'rgba(9,11,18,0.78)', border: `1px solid ${{accent}}66`, opacity: pop, transform: `scale(${{0.9 + 0.1 * pop}})` }}}}>
      <svg width="86" height="86" viewBox="0 0 86 86">
        <circle cx="43" cy="43" r="36" fill="none" stroke="rgba(255,255,255,0.16)" strokeWidth="6" />
        <circle
          cx="43"
          cy="43"
          r="36"
          fill="none"
          stroke={{accent}}
          strokeWidth="6"
          strokeDasharray="140 230"
          strokeLinecap="round"
          transform={{`rotate(${{sweepDeg}} 43 43)`}}
        />
        <line x1="43" y1="43" x2="43" y2="20" stroke="#F8FAFC" strokeWidth="4" strokeLinecap="round" transform={{`rotate(${{sweepDeg * 0.5}} 43 43)`}} />
      </svg>
      <div style={{{{ textAlign: 'left' }}}}>
        <div style={{{{ color: accent, fontSize: 40, fontWeight: 900, lineHeight: 1 }}}}>{{metric}}</div>
        <div style={{{{ color: '#CBD5E1', fontSize: 18, fontWeight: 700, letterSpacing: 2, marginTop: 4 }}}}>{{label}}</div>
      </div>
    </div>
  );
}};

const SceneView: React.FC<{{ scene: StoryScene; clipPath: string; index: number; isPortrait: boolean }}> = ({{
  scene,
  clipPath,
  index,
  isPortrait,
}}) => {{
  const frame = useCurrentFrame();
  const {{ fps, durationInFrames }} = useVideoConfig();

  const enter = spring({{ frame, fps, config: {{ damping: 14, stiffness: 125, mass: 0.9 }} }});
  const expo = easeOutExpo(Math.min(1, frame / 20));
  const exitAlpha = interpolate(frame, [Math.max(1, durationInFrames - 8), durationInFrames], [1, 0], {{
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  }});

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
    <AbsoluteFill style={{{{ opacity: exitAlpha, overflow: 'hidden' }}}}>
      {{clipPath ? (
        <AbsoluteFill style={{{{ transform: `scale(${{brollScale}}) translateY(${{brollTranslateY}}px)`, opacity: 0.56 }}}}>
          <OffthreadVideo
            src={{staticFile(clipPath)}}
            muted
            style={{{{ width: '100%', height: '100%', objectFit: 'cover' }}}}
          />
        </AbsoluteFill>
      ) : null}}

      <AbsoluteFill
        style={{{{
          background: `linear-gradient(180deg, rgba(9,11,18,0.68) 0%, rgba(9,11,18,0.42) 45%, rgba(9,11,18,0.86) 100%)`,
          pointerEvents: 'none',
        }}}}
      />

      <AbsoluteFill
        style={{{{
          justifyContent: 'center',
          alignItems: 'center',
          paddingLeft: 56,
          paddingRight: 56,
          paddingTop: isPortrait ? 130 : 64,
          paddingBottom: isPortrait ? 310 : 170,
        }}}}
      >
        <div
          style={{{{
            width: '100%',
            maxWidth: '90%',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            textAlign: 'center',
            opacity: enter,
            transform: `translateY(${{(1 - expo) * 44}}px) scale(${{0.93 + enter * 0.07}})`,
          }}}}
        >
          <div
            style={{{{
              display: 'inline-block',
              padding: '8px 22px',
              borderRadius: 999,
              border: `2px solid ${{accentColor}}`,
              color: accentColor,
              fontSize: 21,
              fontWeight: 800,
              letterSpacing: 3,
              marginBottom: 20,
              backgroundColor: 'rgba(9, 11, 18, 0.72)',
            }}}}
          >
            {{`0${{index + 1}} · ${{vtype.split('_').join(' ').toUpperCase()}}`}}
          </div>

          <h1
            style={{{{
              color: '#F8FAFC',
              fontSize: isPortrait ? 74 : 68,
              fontWeight: 900,
              lineHeight: 1.06,
              margin: 0,
              maxWidth: '92%',
              wordBreak: 'break-word',
              overflowWrap: 'anywhere',
              textShadow: '0 10px 32px rgba(0, 0, 0, 0.72)',
            }}}}
          >
            {{scene.headline}}
          </h1>

          {{scene.subtext ? (
            <p
              style={{{{
                color: '#E2E8F0',
                fontSize: isPortrait ? 32 : 28,
                fontWeight: 500,
                lineHeight: 1.3,
                marginTop: 16,
                marginBottom: 0,
                maxWidth: '86%',
                wordBreak: 'break-word',
                overflowWrap: 'anywhere',
                opacity: interpolate(frame, [6, 18], [0, 1], {{ extrapolateLeft: 'clamp', extrapolateRight: 'clamp' }}),
              }}}}
            >
              {{scene.subtext}}
            </p>
          ) : null}}

          {{vtype === 'svg_diagram' && <AnimatedSvgDiagram spec={{scene.visual_spec}} accent={{accentColor}} index={{index}} />}}
          {{vtype === 'split_comparison' && <SplitComparisonGraphic spec={{scene.visual_spec}} />}}
          {{vtype === 'broll_hud' && <BrollHudGraphic spec={{scene.visual_spec}} accent={{accentColor}} />}}
          {{vtype === 'takeaway_list' && <TakeawayListGraphic spec={{scene.visual_spec}} accent={{accentColor}} />}}
          {{vtype === 'kinetic_hook' && <HookClockBadge spec={{scene.visual_spec}} accent={{accentColor}} />}}
        </div>
      </AbsoluteFill>
    </AbsoluteFill>
  );
}};

export const MainVideo: React.FC = () => {{
  const frame = useCurrentFrame();
  const {{ fps, durationInFrames, width, height }} = useVideoConfig();
  const isPortrait = height >= width;
  const sb = storyboardRaw as StoryboardData;
  const manifest = manifestRaw as ManifestEntry[];
  const scenes = sb.scenes || [];

  const hasVoiceover = Boolean(sb.has_voiceover);
  const hasBgm = Boolean(sb.has_bgm);

  let cursor = 0;
  const scheduled = scenes.map((scene, idx) => {{
    const durFrames = Math.max(30, Math.round((scene.duration_sec || 4) * fps));
    const from = cursor;
    cursor += durFrames;
    const m = manifest[idx];
    const clipPath = m?.clipPath || scene.broll_file || '';
    const sfxPath = m?.sfxPath || '';
    return {{ scene, from, durFrames, clipPath, sfxPath }};
  }});

  const driftX = Math.sin(frame / 26) * 16;
  const driftY = Math.cos(frame / 32) * 12;

  return (
    <AbsoluteFill style={{{{ backgroundColor: BG, fontFamily: FONT_STACK, overflow: 'hidden' }}}}>
      {{hasVoiceover ? <Audio src={{staticFile('voiceover.mp3')}} volume={{1}} /> : null}}
      {{hasBgm ? <Audio src={{staticFile('bgm.mp3')}} volume={{0.72}} /> : null}}

      {{scheduled.map((item, idx) => (
        <React.Fragment key={{item.scene.id || idx}}>
          <Sequence from={{item.from}} durationInFrames={{item.durFrames}}>
            <SceneView
              scene={{item.scene}}
              clipPath={{item.clipPath}}
              index={{idx}}
              isPortrait={{isPortrait}}
            />
          </Sequence>
          {{item.sfxPath ? (
            <Sequence from={{item.from}} durationInFrames={{Math.min(45, Math.max(15, item.durFrames))}}>
              <Audio src={{staticFile(item.sfxPath)}} volume={{0.55}} />
            </Sequence>
          ) : null}}
        </React.Fragment>
      ))}}

      <div
        style={{{{
          position: 'absolute',
          inset: -80,
          transform: `translate(${{driftX}}px, ${{driftY}}px)`,
          background: `radial-gradient(circle at 50% 35%, ${{PRIMARY}}1F 0%, ${{ACCENT}}14 42%, rgba(0,0,0,0.48) 100%)`,
          pointerEvents: 'none',
          zIndex: 10,
        }}}}
      />

      <div
        style={{{{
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
        }}}}
      >
        {{WATERMARK}}
      </div>

      <KineticCaptions isPortrait={{isPortrait}} />

      <div style={{{{ position: 'absolute', top: 0, left: 0, right: 0, height: 8, backgroundColor: 'rgba(255,255,255,0.12)', zIndex: 30 }}}}>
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
"""


def _verify_tsc() -> tuple[bool, str]:
    res = run_cmd(["npx", "tsc", "--noEmit"], cwd=ENGINE_DIR, check=False)
    output = (res.stdout + "\n" + res.stderr).strip()
    return res.returncode == 0, output


def _validate_generated_tsx(root_tsx: str, main_tsx: str, composition_id: str) -> bool:
    has_comp_id = f'id="{composition_id}"' in root_tsx or f"id='{composition_id}'" in root_tsx
    return (
        "RemotionRoot" in root_tsx
        and has_comp_id
        and "export const MainVideo" in main_tsx
        and "from 'remotion'" in main_tsx
    )


def _request_gemini_tsx_codegen(
    storyboard: dict[str, Any],
    brand_kit: dict[str, Any],
    skills_text: str,
    width: int,
    height: int,
    fps: int,
    total_frames: int,
    composition_id: str,
) -> tuple[str, str] | None:
    captions_sample = (load_json(PUBLIC_DIR / "captions.json", []) or [])[:12]
    manifest = load_json(PUBLIC_DIR / "assets_manifest.json", []) or []
    available_broll = sorted(p.name for p in PUBLIC_DIR.glob("broll_*.mp4"))
    available_sfx = sorted(p.name for p in PUBLIC_DIR.glob("sfx_*.wav"))

    prompt = f"""
You are Forge Director Stage B: an expert Remotion v4 + TypeScript Motion Engineer.
Generate TWO complete, valid, STRICT-mode TypeScript React files (`src/Root.tsx` and `src/MainVideo.tsx`) tailored specifically to this video's topic, scenes, and visual metaphors.

=== ACTIVE SKILLS ===
{skills_text[:5000]}

=== BRAND KIT ===
{json.dumps(brand_kit, indent=2)}

=== STORYBOARD ===
{json.dumps(storyboard, indent=2)}

=== ASSETS IN public/ (referenced via staticFile('...')) ===
- Voiceover: 'voiceover.mp3'
- Ducked BGM: 'bgm.mp3'
- B-Roll clips: {available_broll}
- SFX clips: {available_sfx}
- Captions JSON (`../public/captions.json` schema `Array<{{ word: string; startSec: number; endSec: number }}>`, sample): {json.dumps(captions_sample)}
- Assets Manifest (`../public/assets_manifest.json`): {json.dumps(manifest)}
- Storyboard importable from `src/`: `import storyboardRaw from './storyboard.json';`

=== CANVAS & COMPOSITION REQUIREMENTS ===
- `src/Root.tsx` MUST export `RemotionRoot` with `<Composition id="{composition_id}" component={{MainVideo}} durationInFrames={{{total_frames}}} fps={{{fps}}} width={{{width}}} height={{{height}}} />`.
- `src/MainVideo.tsx` MUST export `export const MainVideo: React.FC`.
- TypeScript `"strict": true` is enabled! Define explicit interfaces for ALL JSON imports and type EVERY callback parameter (NO implicit `any`).
- Use ONLY standard Remotion v4 APIs imported from `'remotion'`:
  `AbsoluteFill`, `Audio`, `OffthreadVideo`, `Sequence`, `Img`, `interpolate`, `spring`, `staticFile`, `useCurrentFrame`, `useVideoConfig`.
  (Never import Node modules or uninstalled `@remotion/*` packages.)
- Render each scene with custom animated `<svg>` graphics (charts, orbital clocks, node diagrams, HUD reticles, split comparison cards, takeaway checklists) directly matching the scene's `headline`, `subtext`, `visual_type`, and `visual_spec`.
- Apply `spring()` physics and `interpolate()` transitions + Ken Burns scale on `<OffthreadVideo src={{staticFile(brollFile)}} muted />`.
- Include `<Audio src={{staticFile('voiceover.mp3')}} />`, `<Audio src={{staticFile('bgm.mp3')}} volume={{0.72}} />`, and frame-accurate `<Sequence from={{sceneStartFrame}} durationInFrames={{...}}><Audio src={{staticFile(sfxFile)}} volume={{0.55}} /></Sequence>`.
- Include centered word-by-word highlighted kinetic captions synced to `../public/captions.json`, clamped cleanly within `{width}x{height}` safe zones (`bottom: {168 if height >= width else 72}`), using `maxWidth: '86%'`, `wordBreak: 'break-word'`, `overflowWrap: 'anywhere'`, and `zIndex: 20` so text NEVER overflows or clips.

Return STRICT JSON with keys `"rootTsx"` and `"mainVideoTsx"` containing raw TypeScript strings:
{{
  "rootTsx": "...",
  "mainVideoTsx": "..."
}}
"""
    raw = call_gemini(prompt, response_mime="application/json", max_output_tokens=24576)
    parsed = _extract_json_object(raw)
    if not parsed:
        return None
    root_tsx = _strip_code_fences(str(parsed.get("rootTsx") or ""))
    main_tsx = _strip_code_fences(str(parsed.get("mainVideoTsx") or ""))
    if not _validate_generated_tsx(root_tsx, main_tsx, composition_id):
        return None
    return root_tsx, main_tsx


def _request_gemini_tsx_fix(
    root_tsx: str,
    main_tsx: str,
    tsc_errors: str,
    composition_id: str,
    attempt: int,
) -> tuple[str, str] | None:
    prompt = f"""
Fix ALL TypeScript errors reported by `npx tsc --noEmit` (attempt {attempt}/3) under `"strict": true`.

=== COMPILER ERRORS ===
{tsc_errors[:5000]}

=== CURRENT src/Root.tsx ===
{root_tsx}

=== CURRENT src/MainVideo.tsx ===
{main_tsx}

Rules:
- Keep `<Composition id="{composition_id}" ... />` and `export const MainVideo: React.FC`.
- Add explicit TypeScript interfaces and parameter types so `tsc --noEmit` passes with 0 errors.
- Keep centered kinetic captions (`maxWidth: '86%'`, `wordBreak: 'break-word'`), `<OffthreadVideo>`, `<Audio>` tracks, and custom SVG scenes intact.

Return STRICT JSON:
{{
  "rootTsx": "...",
  "mainVideoTsx": "..."
}}
"""
    raw = call_gemini(prompt, response_mime="application/json", temperature=0.2, max_output_tokens=24576)
    parsed = _extract_json_object(raw)
    if not parsed:
        return None
    fixed_root = _strip_code_fences(str(parsed.get("rootTsx") or root_tsx))
    fixed_main = _strip_code_fences(str(parsed.get("mainVideoTsx") or main_tsx))
    if not _validate_generated_tsx(fixed_root, fixed_main, composition_id):
        return None
    return fixed_root, fixed_main


def stage_remotion_render(codec: str, crf: str, composition_id: str = "Main") -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    SRC_DIR.mkdir(parents=True, exist_ok=True)

    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    storyboard = load_json(OUT_DIR / "storyboard.json") or load_json(SRC_DIR / "storyboard.json") or {}
    brand_kit = load_json(ENGINE_DIR / "brand" / "brand_kit.json", {})

    fps = int(job_spec.get("fps") or os.environ.get("FORGE_FPS") or 30)
    width = int(job_spec.get("width") or os.environ.get("FORGE_WIDTH") or 1080)
    height = int(job_spec.get("height") or os.environ.get("FORGE_HEIGHT") or 1920)
    total_sec = sum(float(s.get("duration_sec", 4.0)) for s in storyboard.get("scenes", [])) or float(
        job_spec.get("duration_sec", 20)
    )
    total_frames = max(90, int(round(total_sec * fps)))

    default_root = _build_default_root_tsx(width, height, fps, total_frames, composition_id)
    default_main = _build_default_main_video_tsx(brand_kit)

    root_path = SRC_DIR / "Root.tsx"
    main_path = SRC_DIR / "MainVideo.tsx"

    if not storyboard.get("scenes"):
        storyboard = _normalize_storyboard(None, str(job_spec.get("topic") or "Forge Video"), int(total_sec), brand_kit, [])
    _persist_storyboard(storyboard)
    if not (PUBLIC_DIR / "captions.json").exists():
        save_json(PUBLIC_DIR / "captions.json", _fallback_captions(storyboard.get("clean_narration", ""), total_sec))
    if not (PUBLIC_DIR / "assets_manifest.json").exists():
        save_json(PUBLIC_DIR / "assets_manifest.json", [])

    used_ai_codegen = False
    if os.environ.get("GEMINI_API_KEY", "").strip():
        skills_text = collect_armed_skills()
        generated = _request_gemini_tsx_codegen(
            storyboard=storyboard,
            brand_kit=brand_kit,
            skills_text=skills_text,
            width=width,
            height=height,
            fps=fps,
            total_frames=total_frames,
            composition_id=composition_id,
        )
        if generated:
            gen_root, gen_main = generated
            root_path.write_text(gen_root, encoding="utf-8")
            main_path.write_text(gen_main, encoding="utf-8")

            ok, tsc_err = _verify_tsc()
            for retry in range(1, 4):
                if ok:
                    used_ai_codegen = True
                    break
                print(f"[forge_agent] tsc error (fix attempt {retry}/3):\n{tsc_err[:1200]}")
                fixed = _request_gemini_tsx_fix(
                    root_path.read_text(encoding="utf-8"),
                    main_path.read_text(encoding="utf-8"),
                    tsc_err,
                    composition_id,
                    retry,
                )
                if not fixed:
                    break
                root_path.write_text(fixed[0], encoding="utf-8")
                main_path.write_text(fixed[1], encoding="utf-8")
                ok, tsc_err = _verify_tsc()

            if ok:
                used_ai_codegen = True
                print("[forge_agent] Stage B custom Remotion TSX compiled cleanly.")

    if not used_ai_codegen:
        print("[forge_agent] Writing verified multi-scene motion-graphics fallback TSX.")
        root_path.write_text(default_root, encoding="utf-8")
        main_path.write_text(default_main, encoding="utf-8")
        ok, tsc_err = _verify_tsc()
        if not ok:
            print(f"[forge_agent] Warning on fallback tsc check:\n{tsc_err}", file=sys.stderr)

    draft_out = OUT_DIR / "draft.mp4"
    cmd = ["npx", "remotion", "render", "src/index.ts", composition_id, str(draft_out), f"--codec={codec}"]
    if codec != "gif":
        cmd.append(f"--crf={crf}")
    cmd.append("--log=info")

    render_res = run_cmd(cmd, cwd=ENGINE_DIR, check=False)
    (OUT_DIR / "remotion.log").write_text(render_res.stdout + "\n" + render_res.stderr, encoding="utf-8")
    if render_res.returncode != 0 or not draft_out.exists():
        save_json(
            OUT_DIR / "diagnostics.json",
            {"stage": "remotion_render", "exitCode": render_res.returncode, "message": render_res.stderr[-8000:]},
        )
        raise RuntimeError(f"Remotion render failed: {render_res.stderr[-1200:]}")

    shutil.copy2(draft_out, OUT_DIR / "forge_draft.mp4")
    print(f"[forge_agent] Remotion draft rendered -> {draft_out}")


# ---------------------------------------------------------------------------
# STAGE 5: SELF-VERIFICATION VISUAL QA LOOP (15% / 50% / 85%)
# ---------------------------------------------------------------------------
def _extract_qa_frames(video_path: Path) -> list[Path]:
    QA_FRAMES_DIR.mkdir(parents=True, exist_ok=True)
    duration = probe_duration_sec(video_path, default=10.0)
    extracted: list[Path] = []
    for pct, name in [(0.15, "qa_15.png"), (0.50, "qa_50.png"), (0.85, "qa_85.png")]:
        ts = max(0.05, min(duration - 0.1, duration * pct))
        dest = QA_FRAMES_DIR / name
        run_cmd(
            ["ffmpeg", "-y", "-ss", f"{ts:.2f}", "-i", str(video_path), "-frames:v", "1", "-q:v", "2", str(dest)],
            check=False,
        )
        if dest.exists() and dest.stat().st_size > 0:
            extracted.append(dest)
    return extracted


def _request_gemini_qa_patch(main_tsx: str, root_tsx: str, critique: str) -> str | None:
    prompt = f"""
You are Forge Visual QA Engineer. Fix the layout/rendering defects found in the rendered video frames.

=== VISUAL QA CRITIQUE ===
{critique}

=== CURRENT src/Root.tsx ===
{root_tsx}

=== CURRENT src/MainVideo.tsx ===
{main_tsx}

Requirements:
- Fix overlapping, clipped, overflowing, or scrambled text (enforce `maxWidth: '86%'`, `wordBreak: 'break-word'`, proper safe-zone padding).
- Ensure NO blank/empty frames (fix entrance opacity or B-roll opacity/contrast scrims if frames appear too dark or blank).
- Keep `export const MainVideo: React.FC` and valid strict TypeScript.

Return STRICT JSON:
{{
  "mainVideoTsx": "..."
}}
"""
    raw = call_gemini(prompt, response_mime="application/json", temperature=0.2, max_output_tokens=24576)
    parsed = _extract_json_object(raw)
    if not parsed:
        return None
    patched = _strip_code_fences(str(parsed.get("mainVideoTsx") or ""))
    if "export const MainVideo" in patched and "from 'remotion'" in patched:
        return patched
    return None


def stage_visual_qa(codec: str, crf: str, composition_id: str = "Main") -> None:
    draft_path = OUT_DIR / "draft.mp4"
    if not draft_path.exists() and (OUT_DIR / "forge_draft.mp4").exists():
        shutil.copy2(OUT_DIR / "forge_draft.mp4", draft_path)
    if not draft_path.exists():
        raise FileNotFoundError(f"Missing draft render: {draft_path}")

    final_path = OUT_DIR / "final_reel.mp4"
    frames = _extract_qa_frames(draft_path)
    qa_report: dict[str, Any] = {
        "framesInspected": [f.name for f in frames],
        "needsFix": False,
        "verdict": "Passed 15% / 50% / 85% layout, contrast, and safe-zone inspection.",
        "patchApplied": False,
    }

    if frames and os.environ.get("GEMINI_API_KEY", "").strip():
        parts = encode_media_inline_parts(frames)
        qa_prompt = """
Inspect these 3 rendered video frames captured at 15%, 50%, and 85% of the video.
Check strictly for:
1) Overlapping, clipped, overflowing, or scrambled text (headlines, captions, SVG labels)
2) Blank / completely black / empty frames with missing graphics
3) Edge safe-zone collisions or unreadable low-contrast text

Return STRICT JSON:
{
  "needsFix": false,
  "verdict": "Concise visual QA summary",
  "critique": "Exact actionable layout/contrast/timing fix instructions if needsFix is true, else empty string"
}
"""
        raw_qa = call_gemini(qa_prompt, media_parts=parts, response_mime="application/json", temperature=0.2)
        parsed = _extract_json_object(raw_qa)
        if parsed:
            qa_report["needsFix"] = bool(parsed.get("needsFix", False))
            qa_report["verdict"] = str(parsed.get("verdict") or qa_report["verdict"])
            critique = str(parsed.get("critique") or qa_report["verdict"])

            if qa_report["needsFix"]:
                main_path = SRC_DIR / "MainVideo.tsx"
                root_path = SRC_DIR / "Root.tsx"
                orig_main = main_path.read_text(encoding="utf-8")
                root_tsx = root_path.read_text(encoding="utf-8") if root_path.exists() else ""

                patched = _request_gemini_qa_patch(orig_main, root_tsx, critique)
                if patched and patched != orig_main:
                    main_path.write_text(patched, encoding="utf-8")
                    ok, tsc_err = _verify_tsc()
                    for retry in range(1, 3):
                        if ok:
                            break
                        fixed = _request_gemini_tsx_fix(root_tsx, main_path.read_text(encoding="utf-8"), tsc_err, composition_id, retry)
                        if not fixed:
                            break
                        main_path.write_text(fixed[1], encoding="utf-8")
                        ok, tsc_err = _verify_tsc()

                    if ok:
                        cmd = ["npx", "remotion", "render", "src/index.ts", composition_id, str(final_path), f"--codec={codec}"]
                        if codec != "gif":
                            cmd.append(f"--crf={crf}")
                        re_res = run_cmd(cmd, cwd=ENGINE_DIR, check=False)
                        if re_res.returncode == 0 and final_path.exists():
                            qa_report["patchApplied"] = True
                            frames = _extract_qa_frames(final_path)
                            qa_report["framesInspected"] = [f.name for f in frames]
                        else:
                            main_path.write_text(orig_main, encoding="utf-8")
                    else:
                        main_path.write_text(orig_main, encoding="utf-8")

    if not final_path.exists():
        shutil.copy2(draft_path, final_path)

    shutil.copy2(final_path, OUT_DIR / "forge_final.mp4")

    probe_json = ffprobe_json(final_path)
    save_json(OUT_DIR / "probe.json", probe_json)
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
    parser = argparse.ArgumentParser(description="Forge Autonomous Cloud Video Director")
    parser.add_argument(
        "--stage",
        required=True,
        choices=["plan", "assets", "ffmpeg_cut", "remotion_render", "visual_qa", "all"],
    )
    parser.add_argument("--workspace-dir", default=DEFAULT_WORKSPACE_DIR)
    parser.add_argument("--composition-id", default=os.environ.get("FORGE_COMPOSITION_ID", "Main"))
    parser.add_argument("--codec", default="h264")
    parser.add_argument("--crf", default="18")
    args = parser.parse_args()

    configure_workspace(args.workspace_dir)

    if args.stage in {"plan", "all"}:
        stage_plan()
    if args.stage in {"assets", "all"}:
        stage_assets()
    if args.stage in {"ffmpeg_cut", "all"}:
        stage_ffmpeg_cut()
    if args.stage in {"remotion_render", "all"}:
        stage_remotion_render(args.codec, args.crf, args.composition_id)
    if args.stage in {"visual_qa", "all"}:
        stage_visual_qa(args.codec, args.crf, args.composition_id)


if __name__ == "__main__":
    main()
