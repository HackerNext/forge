#!/usr/bin/env python3
"""
Forge Autonomous Cloud Video Director (forge_agent.py)
Universal, Genre-Agnostic Two-Stage Gemini Director + Multi-Source B-Roll + Mood-Matched DSP Sound Design + Remotion QA Loop:
  1. plan            - Stage A: Genre-adaptive Creative Direction + beat-locked JSON storyboard (creative_direction + 4-7 bespoke scenes)
  2. assets          - Neural TTS + word-reconciled continuous captions.json + beat alignment + multi-provider real B-roll + Python/FFmpeg musical score & SFX
  3. ffmpeg_cut      - Rough-cut silence removal, -16 LUFS loudnorm, and sidechaincompress BGM ducking
  4. remotion_render - Stage B: Bespoke genre-tailored Remotion TSX codegen + strict validation + 3-try tsc compile-fix loop + draft.mp4 render
  5. visual_qa       - Multi-frame PNG extraction + Gemini Vision QA + TSX patch + final_reel.mp4
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import difflib
import inspect
import json
import math
import os
import random
import re
import shutil
import subprocess
import sys
import time
import wave
from array import array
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
            "- Custom genre-authentic animated SVGs, kinetic typography, smooth B-roll motion, and safe-zone margins.\n"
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
        if isinstance(parsed, dict):
            return parsed
    except Exception:
        pass

    start = cleaned.find("{")
    if start >= 0:
        try:
            decoder = json.JSONDecoder()
            parsed, _ = decoder.raw_decode(cleaned[start:])
            if isinstance(parsed, dict):
                return parsed
        except Exception:
            pass
        end = cleaned.rfind("}")
        if end > start:
            try:
                parsed = json.loads(cleaned[start : end + 1])
                return parsed if isinstance(parsed, dict) else None
            except Exception:
                return None
    return None


PREFERRED_GEMINI_MODELS = [
    "gemini-3-flash-preview",
    "gemini-3.1-pro-preview",
    "gemini-2.5-flash-latest",
    "gemini-3.8-flash",
    "gemini-4-hydrogen",
    "gemini-4-neon",
    "gemini-3-flash",
    "gemini-3-pro",
    "gemini-3.5-flash-lite",
    "gemini-2.5-flash",
    "gemini-2.5-pro",
]
_RESOLVED_GEMINI_MODEL: str | None = None
_DISCOVERED_GEMINI_MODELS: list[str] | None = None


def _save_stage_diagnostics(stage: str, message: str, exit_code: int = 1) -> None:
    try:
        save_json(
            OUT_DIR / "diagnostics.json",
            {"stage": stage, "exitCode": exit_code, "message": message[-8000:]},
        )
    except Exception:
        pass


def _resolve_job_prompt(job_spec: dict[str, Any]) -> str:
    env_prompt = os.environ.get("INPUT_PROMPT", "").strip()
    if env_prompt:
        return env_prompt
    spec_prompt = str(job_spec.get("prompt") or "").strip()
    if spec_prompt:
        return spec_prompt
    spec_topic = str(job_spec.get("topic") or "").strip()
    if spec_topic:
        return spec_topic
    return "Modern Storytelling Reel"


def _resolve_job_duration(job_spec: dict[str, Any]) -> int:
    for raw in (
        os.environ.get("INPUT_DURATION_SEC", "").strip(),
        os.environ.get("FORGE_DURATION_SEC", "").strip(),
        job_spec.get("durationSec"),
        job_spec.get("duration_sec"),
    ):
        if raw not in (None, ""):
            try:
                val = int(float(str(raw)))
                if val > 0:
                    return val
            except (TypeError, ValueError):
                pass
    return 20


def _normalize_gemini_model(raw: str | None) -> str:
    candidate = (raw or "").strip()
    if candidate.lower().startswith("models/"):
        candidate = candidate[len("models/") :].strip()
    if not candidate or " " in candidate or not candidate.lower().startswith("gemini-"):
        return ""
    return candidate


def _is_non_text_gemini_model(model_id: str) -> bool:
    lower = model_id.lower()
    return any(
        tok in lower
        for tok in ("embedding", "imagen", "veo", "aqa", "tts", "live", "native-audio", "robotics", "image")
    )


def _rank_discovered_models(available: list[str]) -> list[str]:
    prioritized: list[str] = []
    for pref in PREFERRED_GEMINI_MODELS:
        if pref in available and pref not in prioritized:
            prioritized.append(pref)
    remaining_flash_pro = [
        m for m in available
        if m not in prioritized and ("flash" in m.lower() or "pro" in m.lower())
    ]
    remaining_other = [
        m for m in available
        if m not in prioritized and m not in remaining_flash_pro
    ]
    return prioritized + remaining_flash_pro + remaining_other


def _discover_gemini_models(api_key: str) -> list[str]:
    global _DISCOVERED_GEMINI_MODELS
    if _DISCOVERED_GEMINI_MODELS is not None:
        return _DISCOVERED_GEMINI_MODELS

    list_url = f"https://generativelanguage.googleapis.com/v1beta/models?key={api_key}"
    try:
        resp = requests.get(list_url, timeout=25)
    except Exception as exc:
        print(f"[forge_agent] Gemini ListModels request warning: {exc}", file=sys.stderr)
        _DISCOVERED_GEMINI_MODELS = []
        return []

    if not resp.ok:
        raise RuntimeError(
            f"Gemini ListModels failed with HTTP {resp.status_code}: {resp.text}"
        )

    models = resp.json().get("models", [])
    available: list[str] = []
    for m in models:
        name = str(m.get("name") or "").removeprefix("models/").strip()
        methods = m.get("supportedGenerationMethods") or []
        if (
            name.lower().startswith("gemini-")
            and "generateContent" in methods
            and not _is_non_text_gemini_model(name)
        ):
            available.append(name)

    ranked = _rank_discovered_models(available)
    print(f"[forge_agent] Discovered {len(ranked)} active Gemini models: {ranked[:10]}", flush=True)
    _DISCOVERED_GEMINI_MODELS = ranked
    return ranked


def call_gemini(
    prompt: str,
    media_parts: list[dict[str, Any]] | None = None,
    response_mime: str = "application/json",
    model: str | None = None,
    temperature: float = 0.4,
    max_output_tokens: int = 16384,
) -> str:
    global _RESOLVED_GEMINI_MODEL
    api_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if not api_key:
        raise RuntimeError("GEMINI_API_KEY is not set in environment; cannot invoke Gemini API.")

    parts: list[dict[str, Any]] = [{"text": prompt}]
    if media_parts:
        parts.extend(media_parts)

    discovered = _discover_gemini_models(api_key)
    candidates: list[str] = []
    explicit = _normalize_gemini_model(model or os.environ.get("GEMINI_MODEL", ""))
    if _RESOLVED_GEMINI_MODEL:
        candidates.append(_RESOLVED_GEMINI_MODEL)
    if explicit and explicit not in candidates and (not discovered or explicit in discovered):
        candidates.append(explicit)
    for m in discovered:
        if m not in candidates:
            candidates.append(m)
    if not candidates:
        candidates = list(PREFERRED_GEMINI_MODELS)

    tried: list[str] = []
    errors: list[str] = []

    for candidate in candidates:
        if candidate in tried:
            continue
        tried.append(candidate)

        url = f"https://generativelanguage.googleapis.com/v1beta/models/{candidate}:generateContent?key={api_key}"
        gen_cfg: dict[str, Any] = {"maxOutputTokens": max_output_tokens}
        if "flash-lite" not in candidate.lower():
            gen_cfg["temperature"] = temperature
        if response_mime:
            gen_cfg["responseMimeType"] = response_mime

        payload: dict[str, Any] = {
            "contents": [{"role": "user", "parts": parts}],
            "generationConfig": gen_cfg,
        }

        for attempt in range(1, 4):
            try:
                resp = requests.post(url, json=payload, timeout=160)
                if resp.status_code in {429, 500, 502, 503, 504} and attempt < 3:
                    wait_s = attempt * 3
                    print(f"[forge_agent] Gemini HTTP {resp.status_code} ({candidate}); retrying in {wait_s}s...", file=sys.stderr)
                    time.sleep(wait_s)
                    continue
                if resp.status_code == 400 and "temperature" in gen_cfg and "temperature" in resp.text.lower():
                    gen_cfg.pop("temperature", None)
                    resp = requests.post(url, json=payload, timeout=160)
                if not resp.ok:
                    err_line = f"[{candidate}] HTTP {resp.status_code}: {resp.text}"
                    errors.append(err_line)
                    print(f"[forge_agent] Gemini API error {err_line[:600]}", file=sys.stderr)
                    break

                data = resp.json()
                candidates_out = data.get("candidates", [])
                if not candidates_out:
                    err_line = f"[{candidate}] 0 candidates returned: {json.dumps(data)[:500]}"
                    errors.append(err_line)
                    print(f"[forge_agent] {err_line}", file=sys.stderr)
                    break
                out_parts = candidates_out[0].get("content", {}).get("parts", [])
                text_chunks = [p["text"] for p in out_parts if "text" in p and not p.get("thought")]
                result = "\n".join(text_chunks).strip()
                if not result:
                    finish_reason = candidates_out[0].get("finishReason", "unknown")
                    err_line = f"[{candidate}] Empty text response (finishReason={finish_reason})"
                    errors.append(err_line)
                    print(f"[forge_agent] {err_line}", file=sys.stderr)
                    break

                _RESOLVED_GEMINI_MODEL = candidate
                print(f"[forge_agent] Gemini call succeeded using model='{candidate}'.", flush=True)
                return result
            except Exception as exc:
                if attempt < 3:
                    time.sleep(attempt * 2)
                    continue
                err_line = f"[{candidate}] Exception: {exc}"
                errors.append(err_line)
                print(f"[forge_agent] Gemini call exception ({candidate}): {exc}", file=sys.stderr)
                break

    detail = "\n".join(errors) if errors else "No generateContent models responded."
    raise RuntimeError(f"All Gemini models failed ({tried}). Exact API errors:\n{detail}")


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
# COLOR, BRAND KIT & STAGED MEDIA HELPERS
# ---------------------------------------------------------------------------
def _normalize_hex(val: Any, default: str) -> str:
    raw = str(val or "").strip()
    if not raw:
        return default
    if not raw.startswith("#"):
        raw = "#" + raw
    if re.fullmatch(r"#[0-9A-Fa-f]{6}", raw):
        return raw.upper()
    if re.fullmatch(r"#[0-9A-Fa-f]{3}", raw):
        return ("#" + "".join(ch * 2 for ch in raw[1:])).upper()
    return default


def _hex_to_rgb(hex_color: str, default: tuple[int, int, int] = (255, 107, 74)) -> tuple[int, int, int]:
    s = hex_color.strip().lstrip("#")
    if len(s) == 6:
        try:
            return int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16)
        except Exception:
            pass
    return default


def _hex_luminance(hex_color: str) -> float:
    r, g, b = _hex_to_rgb(hex_color, (9, 11, 18))
    return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0


def _contrast_text_for_bg(bg_hex: str) -> tuple[str, str]:
    if _hex_luminance(bg_hex) > 0.52:
        return "#0F172A", "#475569"
    return "#F8FAFC", "#CBD5E1"


def _is_custom_brand_kit(brand_kit: dict[str, Any]) -> bool:
    if not isinstance(brand_kit, dict) or not brand_kit:
        return False
    kit_id = str(brand_kit.get("id") or "").strip().lower()
    if kit_id and kit_id not in {"default-brand", "forge-obsidian"}:
        return True
    if brand_kit.get("watermarkLogoBase64"):
        return True
    p = _normalize_hex(brand_kit.get("primaryHex"), "#FF6B4A")
    a = _normalize_hex(brand_kit.get("accentHex"), "#38BDF8")
    b = _normalize_hex(brand_kit.get("backgroundHex"), "#090B12")
    if (p, a, b) != ("#FF6B4A", "#38BDF8", "#090B12"):
        return True
    label = str(brand_kit.get("watermarkLabel") or "FORGE STUDIO").strip().upper()
    if label and label != "FORGE STUDIO":
        return True
    return False


def _extract_brand_logo(brand_kit: dict[str, Any]) -> bool:
    b64_raw = str(brand_kit.get("watermarkLogoBase64") or "").strip()
    if not b64_raw:
        return False
    if "," in b64_raw and b64_raw.lower().startswith("data:"):
        b64_raw = b64_raw.split(",", 1)[1]
    try:
        raw_bytes = base64.b64decode(b64_raw)
        if len(raw_bytes) < 32:
            return False
        dest = PUBLIC_DIR / "brand_logo.png"
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(raw_bytes)
        return True
    except Exception as exc:
        print(f"[forge_agent] Brand logo decode warning: {exc}", file=sys.stderr)
        return False


def _inspect_staged_media(staged_files: list[Path]) -> tuple[list[dict[str, Any]], list[Path]]:
    """Inspect staged user clips/images/audio and extract preview frames for large videos."""
    video_exts = {".mp4", ".mov", ".webm", ".mkv"}
    image_exts = {".png", ".jpg", ".jpeg", ".webp"}
    audio_exts = {".mp3", ".wav", ".m4a", ".aac", ".ogg"}

    catalog: list[dict[str, Any]] = []
    inline_candidates: list[Path] = []
    preview_dir = OUT_DIR / "staging_previews"

    for p in staged_files:
        if not p.is_file():
            continue
        ext = p.suffix.lower()
        rel = f"staging/{p.name}"
        if ext in video_exts:
            info = ffprobe_json(p)
            streams = info.get("streams", [])
            v_stream = next((s for s in streams if s.get("codec_type") == "video"), {})
            a_stream = next((s for s in streams if s.get("codec_type") == "audio"), None)
            dur = float(info.get("format", {}).get("duration", 0.0) or 0.0)
            catalog.append(
                {
                    "name": p.name,
                    "rel_path": rel,
                    "kind": "video",
                    "duration_sec": round(dur, 2),
                    "width": int(v_stream.get("width", 0) or 0),
                    "height": int(v_stream.get("height", 0) or 0),
                    "has_audio": a_stream is not None,
                }
            )
            if p.stat().st_size <= 10 * 1024 * 1024:
                inline_candidates.append(p)
            else:
                preview_dir.mkdir(parents=True, exist_ok=True)
                for pct in (0.15, 0.65):
                    ts = max(0.05, dur * pct) if dur > 0.2 else 0.1
                    thumb = preview_dir / f"{p.stem}_{int(pct * 100)}.jpg"
                    run_cmd(
                        ["ffmpeg", "-y", "-ss", f"{ts:.2f}", "-i", str(p), "-frames:v", "1", "-q:v", "4", str(thumb)],
                        check=False,
                    )
                    if thumb.exists() and thumb.stat().st_size > 0:
                        inline_candidates.append(thumb)
        elif ext in image_exts:
            catalog.append({"name": p.name, "rel_path": rel, "kind": "image"})
            inline_candidates.append(p)
        elif ext in audio_exts:
            dur = probe_duration_sec(p, default=0.0)
            catalog.append({"name": p.name, "rel_path": rel, "kind": "audio", "duration_sec": round(dur, 2)})
            if p.stat().st_size <= 8 * 1024 * 1024:
                inline_candidates.append(p)

    return catalog, inline_candidates[:6]


def _distill_topic_phrase(raw_topic: str) -> str:
    """Strip prompt wrapper metadata and meta-instructions so fallback never reads raw instructions."""
    cleaned = re.sub(r"\[Armed Skills:.*?\]", " ", raw_topic, flags=re.IGNORECASE | re.DOTALL)
    cleaned = re.sub(r"[`*_#>]+", " ", cleaned)
    cleaned = re.sub(
        r"^(please\s+)?(create|make|build|generate|produce|write)\s+(a|an|the)?\s*"
        r"(\d+\s*[- ]?(second|sec|s)\s*)?(vertical|horizontal|square|widescreen|short|reel|video|explainer|ad|commercial)?\s*"
        r"(video|reel|short|explainer|clip|ad|commercial)?\s*(about|on|explaining|showing|for)?\s*",
        "",
        cleaned.strip(),
        flags=re.IGNORECASE,
    )
    cleaned = re.sub(r"\s+", " ", cleaned).strip(" .,:;-")
    return cleaned if len(cleaned) >= 4 else "this story"


def _sanitize_narration(raw_script: str, topic: str, allow_short: bool = False) -> str:
    """Guarantee pure spoken voiceover prose without markdown, stage directions, or speaker labels."""
    text = raw_script.strip()
    text = re.sub(r"\[[^\]]*\]", " ", text)
    text = re.sub(r"\([^)]*\)", " ", text)
    text = re.sub(r"(?im)^\s*(narrator|voiceover|vo|speaker|hook|scene\s*\d+|beat\s*\d+)\s*:\s*", "", text)
    text = re.sub(r"[`*_#>~|]+", " ", text)
    text = re.sub(r"#\w+", "", text)
    text = re.sub(r"\s+", " ", text).strip()
    if not allow_short and len(text.split()) < 8:
        subject = _distill_topic_phrase(topic)
        text = (
            f"Take a closer look at {subject}. "
            "Every detail works together to create real momentum from the very first moment. "
            "When clarity, timing, and intention line up, the impact speaks for itself."
        )
    return text


def _split_text_across_scenes(full_text: str, num_scenes: int) -> list[str]:
    if num_scenes <= 0:
        return []
    sentences = [s.strip() for s in re.split(r"(?<=[.!?])\s+", full_text) if s.strip()]
    if len(sentences) >= num_scenes:
        buckets: list[list[str]] = [[] for _ in range(num_scenes)]
        for i, sent in enumerate(sentences):
            idx = min(num_scenes - 1, (i * num_scenes) // len(sentences))
            buckets[idx].append(sent)
        return [" ".join(b).strip() for b in buckets]

    words = full_text.split()
    if not words:
        return [""] * num_scenes
    chunks: list[str] = []
    for i in range(num_scenes):
        st = (i * len(words)) // num_scenes
        en = ((i + 1) * len(words)) // num_scenes
        chunks.append(" ".join(words[st:en]).strip())
    return chunks


# ---------------------------------------------------------------------------
# STAGE 1: GENRE-AGNOSTIC CREATIVE DIRECTOR (STAGE A)
# ---------------------------------------------------------------------------
ALLOWED_LAYOUT_MODES = {
    "hero_kinetic_type",
    "broll_full_bleed",
    "data_viz_focus",
    "diagram_flow",
    "split_comparison",
    "product_spotlight",
    "timeline_arc",
    "takeaway_checklist",
    "editorial_quote",
}

ALLOWED_GRAPHIC_ARCHETYPES = {
    "metric_counter",
    "line_chart",
    "bar_chart",
    "radial_gauge",
    "process_nodes",
    "split_cards",
    "timeline_milestones",
    "feature_callouts",
    "route_map",
    "waveform_pulse",
    "checklist_cards",
    "typography_kinetic",
    "none_broll_hero",
}

ALLOWED_BROLL_STYLES = {
    "editorial_light",
    "warm_bokeh",
    "ocean_gradient",
    "kinetic_streaks",
    "minimal_grid",
    "aurora_silk",
    "cinematic_smoke",
    "emerald_mesh",
    "starfield",
    "particles",
    "nebula",
    "wave",
    "grid",
}

ALLOWED_CAMERA_MOTIONS = {
    "ken-burns-in",
    "ken-burns-out",
    "punch-in",
    "parallax-up",
    "pan-left",
    "pan-right",
    "slow-tilt",
}

ALLOWED_TRANSITIONS = {
    "crossfade",
    "slide-up",
    "slide-left",
    "zoom-through",
    "wipe-right",
    "iris-reveal",
}

ALLOWED_SFX_CUES = {
    "bass_drop",
    "whoosh",
    "pop",
    "riser",
    "chime",
    "shutter",
    "tick",
    "impact",
}

ALLOWED_MOOD_ARCHETYPES = {
    "upbeat_commercial",
    "high_energy_pulse",
    "warm_acoustic_organic",
    "editorial_corporate_tech",
    "cinematic_documentary",
    "dark_minimal_tension",
}

ALLOWED_STORYBOARD_MOODS = {
    "cinematic_ambient",
    "energetic_pulse",
    "tech_minimal",
    "dramatic_tension",
}

_MOOD_ALIAS_MAP = {
    "cinematic_ambient": "cinematic_ambient",
    "cinematic_documentary": "cinematic_ambient",
    "warm_acoustic_organic": "cinematic_ambient",
    "energetic_pulse": "energetic_pulse",
    "high_energy_pulse": "energetic_pulse",
    "upbeat_commercial": "energetic_pulse",
    "tech_minimal": "tech_minimal",
    "editorial_corporate_tech": "tech_minimal",
    "dramatic_tension": "dramatic_tension",
    "dark_minimal_tension": "dramatic_tension",
}


def _resolve_canonical_mood(raw_mood: str, mood_archetype: str = "") -> str:
    for candidate in (raw_mood, mood_archetype):
        key = str(candidate or "").strip().lower().replace("-", "_").replace(" ", "_")
        if key in _MOOD_ALIAS_MAP:
            return _MOOD_ALIAS_MAP[key]
        if "pulse" in key or "energ" in key or "upbeat" in key or "hype" in key:
            return "energetic_pulse"
        if "tension" in key or "dramat" in key or "dark" in key or "suspense" in key:
            return "dramatic_tension"
        if "tech" in key or "minimal" in key or "corp" in key or "fin" in key:
            return "tech_minimal"
        if "ambient" in key or "cinem" in key or "warm" in key or "doc" in key:
            return "cinematic_ambient"
    return "cinematic_ambient"


def _infer_genre_defaults(topic: str, bgm_mood_hint: str = "") -> dict[str, Any]:
    """Genre-agnostic neutral fallback used ONLY if Stage A omits optional creative_direction subfields."""
    txt = f"{topic} {bgm_mood_hint}".lower()
    if any(k in txt for k in ("workout", "fitness", "hiit", "gym", "sprint", "run", "athlete", "sport", "muscle")):
        return {
            "mood": "energetic_pulse",
            "mood_archetype": "high_energy_pulse",
            "bpm": 128,
            "key_mood": "minor",
            "energy": "high",
            "broll_style": "kinetic_streaks",
            "fallback_query": "athlete training action",
        }
    if any(k in txt for k in ("travel", "kyoto", "paris", "tokyo", "mountain", "beach", "coffee", "recipe", "cook", "wellness", "yoga")):
        return {
            "mood": "cinematic_ambient",
            "mood_archetype": "warm_acoustic_organic",
            "bpm": 92,
            "key_mood": "major",
            "energy": "medium",
            "broll_style": "warm_bokeh",
            "fallback_query": "sunlit scenic landscape",
        }
    if any(k in txt for k in ("finance", "invest", "stock", "compound", "market", "wealth", "budget", "bank", "revenue", "economy")):
        return {
            "mood": "tech_minimal",
            "mood_archetype": "editorial_corporate_tech",
            "bpm": 108,
            "key_mood": "major",
            "energy": "medium",
            "broll_style": "emerald_mesh",
            "fallback_query": "modern city skyline architecture",
        }
    if any(k in txt for k in ("product", "launch", "skincare", "espresso", "watch", "brand", "shoe", "camera", "shop", "sale")):
        return {
            "mood": "energetic_pulse",
            "mood_archetype": "upbeat_commercial",
            "bpm": 118,
            "key_mood": "major",
            "energy": "high",
            "broll_style": "editorial_light",
            "fallback_query": "minimalist studio lighting",
        }
    if any(k in txt for k in ("history", "science", "cosmos", "ocean", "climate", "biology", "ancient", "documentary", "story")):
        return {
            "mood": "cinematic_ambient",
            "mood_archetype": "cinematic_documentary",
            "bpm": 82,
            "key_mood": "minor",
            "energy": "medium",
            "broll_style": "cinematic_smoke",
            "fallback_query": "cinematic natural light landscape",
        }
    if any(k in txt for k in ("crime", "thriller", "mystery", "crisis", "warning", "security", "cyber")):
        return {
            "mood": "dramatic_tension",
            "mood_archetype": "dark_minimal_tension",
            "bpm": 96,
            "key_mood": "minor",
            "energy": "medium",
            "broll_style": "cinematic_smoke",
            "fallback_query": "dramatic moody cityscape",
        }
    return {
        "mood": "tech_minimal",
        "mood_archetype": "editorial_corporate_tech",
        "bpm": 110,
        "key_mood": "major",
        "energy": "medium",
        "broll_style": "aurora_silk",
        "fallback_query": "cinematic lifestyle motion",
    }


def _normalize_storyboard(
    raw_sb: dict[str, Any],
    topic: str,
    duration_sec: int,
    brand_kit: dict[str, Any],
    staged_catalog: list[dict[str, Any]],
    mode: str = "autonomous",
) -> dict[str, Any]:
    subject = _distill_topic_phrase(topic)
    genre_defaults = _infer_genre_defaults(topic, str(raw_sb.get("bgm_mood") or ""))
    brand_locked = _is_custom_brand_kit(brand_kit)

    raw_cd = raw_sb.get("creative_direction") if isinstance(raw_sb.get("creative_direction"), dict) else {}
    raw_vt = raw_cd.get("visual_theme") if isinstance(raw_cd.get("visual_theme"), dict) else {}
    raw_ad = raw_cd.get("audio_direction") if isinstance(raw_cd.get("audio_direction"), dict) else {}
    raw_vd = raw_cd.get("voice_direction") if isinstance(raw_cd.get("voice_direction"), dict) else {}

    kit_primary = _normalize_hex(brand_kit.get("primaryHex"), "#FF6B4A")
    kit_accent = _normalize_hex(brand_kit.get("accentHex"), "#38BDF8")
    kit_bg = _normalize_hex(brand_kit.get("backgroundHex"), "#090B12")

    if brand_locked:
        primary_hex = kit_primary
        accent_hex = kit_accent
        bg_hex = kit_bg
    else:
        primary_hex = _normalize_hex(raw_vt.get("primary_hex"), kit_primary)
        accent_hex = _normalize_hex(raw_vt.get("accent_hex"), kit_accent)
        bg_hex = _normalize_hex(raw_vt.get("bg_hex"), kit_bg)

    surface_mode = str(raw_vt.get("surface_mode") or "").strip().lower()
    if surface_mode not in {"dark", "light", "high_contrast", "warm_film"}:
        surface_mode = "light" if _hex_luminance(bg_hex) > 0.52 else "dark"
    if surface_mode == "light" and _hex_luminance(bg_hex) <= 0.35 and not brand_locked:
        bg_hex = "#F5F2EB"
    elif surface_mode in {"dark", "high_contrast"} and _hex_luminance(bg_hex) > 0.55 and not brand_locked:
        bg_hex = "#0B0E14"

    text_hex, muted_hex = _contrast_text_for_bg(bg_hex)
    typography_style = str(raw_vt.get("typography_style") or "geometric_sans").strip().lower()
    if typography_style not in {"editorial_serif", "geometric_sans", "condensed_bold", "tech_mono"}:
        typography_style = "geometric_sans"

    scrim_style = str(raw_vt.get("scrim_style") or "lower_third_fade").strip().lower()
    if scrim_style not in {"subtle_vignette", "lower_third_fade", "clean_frosted", "moody_cinema"}:
        scrim_style = "lower_third_fade"

    mood_archetype = str(raw_ad.get("mood_archetype") or genre_defaults["mood_archetype"]).strip().lower()
    if mood_archetype not in ALLOWED_MOOD_ARCHETYPES:
        mood_archetype = genre_defaults["mood_archetype"]

    canonical_mood = _resolve_canonical_mood(
        str(raw_sb.get("mood") or raw_ad.get("mood") or ""),
        mood_archetype,
    )
    if canonical_mood not in ALLOWED_STORYBOARD_MOODS:
        canonical_mood = str(genre_defaults["mood"])

    try:
        bpm = max(70, min(145, int(float(raw_ad.get("bpm") or genre_defaults["bpm"]))))
    except Exception:
        bpm = int(genre_defaults["bpm"])

    key_mood = str(raw_ad.get("key_mood") or genre_defaults["key_mood"]).strip().lower()
    if key_mood not in {"major", "minor", "dorian", "lydian"}:
        key_mood = str(genre_defaults["key_mood"])

    energy = str(raw_ad.get("energy") or genre_defaults["energy"]).strip().lower()
    if energy not in {"low", "medium", "high"}:
        energy = str(genre_defaults["energy"])

    bgm_mood = str(
        raw_ad.get("bgm_mood_label") or raw_sb.get("bgm_mood") or f"{canonical_mood.replace('_', ' ')} {energy} score"
    ).strip()

    genre_broll_fallback = str(raw_cd.get("genre_broll_fallback") or genre_defaults["fallback_query"]).strip()
    if not genre_broll_fallback:
        genre_broll_fallback = str(genre_defaults["fallback_query"])

    creative_direction = {
        "genre": str(raw_cd.get("genre") or "cinematic_explainer").strip(),
        "tone": str(raw_cd.get("tone") or "engaging").strip(),
        "brand_locked": brand_locked,
        "visual_theme": {
            "surface_mode": surface_mode,
            "primary_hex": primary_hex,
            "accent_hex": accent_hex,
            "bg_hex": bg_hex,
            "text_hex": text_hex,
            "muted_hex": muted_hex,
            "typography_style": typography_style,
            "scrim_style": scrim_style,
        },
        "audio_direction": {
            "mood": canonical_mood,
            "mood_archetype": mood_archetype,
            "bpm": bpm,
            "key_mood": key_mood,
            "energy": energy,
            "bgm_mood_label": bgm_mood,
        },
        "voice_direction": {
            "recommended_style": str(raw_vd.get("recommended_style") or "conversational").strip(),
            "speaking_rate": str(raw_vd.get("speaking_rate") or "+0%").strip(),
        },
        "genre_broll_fallback": genre_broll_fallback,
    }

    scenes_in = raw_sb.get("scenes") if isinstance(raw_sb, dict) else None
    if not isinstance(scenes_in, list) or len(scenes_in) == 0:
        raise RuntimeError("Gemini Stage A returned storyboard with 0 scenes.")

    raw_scenes = [sc for sc in scenes_in[:7] if isinstance(sc, dict)]
    if not raw_scenes:
        raise RuntimeError("Gemini Stage A returned storyboard with no valid scene objects.")

    # Reconcile per-scene narration beats & clean_narration seamlessly
    beat_texts = [_sanitize_narration(str(sc.get("narration_beat") or ""), topic, allow_short=True) for sc in raw_scenes]
    has_all_beats = all(len(b.split()) >= 3 for b in beat_texts)

    narration_raw = str(raw_sb.get("clean_narration") or raw_sb.get("narration_script") or "").strip()
    if has_all_beats:
        clean_narration = _sanitize_narration(" ".join(beat_texts), topic)
    else:
        clean_narration = _sanitize_narration(narration_raw, topic)
        beat_texts = _split_text_across_scenes(clean_narration, len(raw_scenes))

    staged_visuals = [item for item in staged_catalog if item.get("kind") in {"video", "image"}]
    staged_rel_set = {item["rel_path"] for item in staged_visuals}

    normalized_scenes: list[dict[str, Any]] = []
    cursor = 0.0
    fallback_layout_cycle = [
        "hero_kinetic_type",
        "broll_full_bleed",
        "data_viz_focus",
        "split_comparison",
        "takeaway_checklist",
        "product_spotlight",
        "timeline_arc",
    ]
    fallback_archetype_cycle = [
        "metric_counter",
        "none_broll_hero",
        "line_chart",
        "split_cards",
        "checklist_cards",
        "feature_callouts",
        "timeline_milestones",
    ]
    fallback_sfx_cycle = ["bass_drop", "whoosh", "pop", "whoosh", "pop", "bass_drop", "whoosh"]
    fallback_motion_cycle = ["punch-in", "ken-burns-in", "pan-left", "ken-burns-out", "parallax-up", "pan-right"]

    for idx, sc in enumerate(raw_scenes):
        try:
            dur = max(2.0, float(sc.get("duration_sec") or round(duration_sec / max(1, len(raw_scenes)), 2)))
        except (TypeError, ValueError):
            dur = round(duration_sec / max(1, len(raw_scenes)), 2)

        layout_mode = str(sc.get("layout_mode") or sc.get("visual_type") or "").strip().lower()
        # Support legacy visual_type aliases cleanly
        legacy_map = {
            "kinetic_hook": ("hero_kinetic_type", "metric_counter"),
            "svg_diagram": ("diagram_flow", "process_nodes"),
            "split_comparison": ("split_comparison", "split_cards"),
            "broll_hud": ("broll_full_bleed", "waveform_pulse"),
            "takeaway_list": ("takeaway_checklist", "checklist_cards"),
        }
        mapped_archetype = None
        if layout_mode in legacy_map:
            layout_mode, mapped_archetype = legacy_map[layout_mode]
        if layout_mode not in ALLOWED_LAYOUT_MODES:
            layout_mode = fallback_layout_cycle[idx % len(fallback_layout_cycle)]

        graphic_archetype = str(sc.get("graphic_archetype") or mapped_archetype or "").strip().lower()
        if graphic_archetype not in ALLOWED_GRAPHIC_ARCHETYPES:
            graphic_archetype = fallback_archetype_cycle[idx % len(fallback_archetype_cycle)]

        broll_focus = str(sc.get("broll_focus") or "").strip().lower()
        if broll_focus not in {"hero_fullscreen", "textured_backdrop", "split_frame"}:
            broll_focus = "hero_fullscreen" if layout_mode in {"broll_full_bleed", "editorial_quote"} else "textured_backdrop"

        sfx = str(sc.get("sfx_cue") or "").strip().lower()
        if sfx not in ALLOWED_SFX_CUES:
            sfx = fallback_sfx_cycle[idx % len(fallback_sfx_cycle)]

        bstyle = str(sc.get("broll_style") or "").strip().lower()
        if bstyle not in ALLOWED_BROLL_STYLES:
            bstyle = str(genre_defaults["broll_style"])

        motion = str(sc.get("camera_motion") or "").strip().lower()
        if motion not in ALLOWED_CAMERA_MOTIONS:
            motion = fallback_motion_cycle[idx % len(fallback_motion_cycle)]

        transition_in = str(sc.get("transition_in") or "").strip().lower()
        if transition_in not in ALLOWED_TRANSITIONS:
            transition_in = "crossfade" if idx == 0 else ("slide-up" if idx % 2 == 1 else "wipe-right")

        headline = str(sc.get("headline") or f"CHAPTER {idx + 1}").strip()
        if len(headline) > 52:
            headline = " ".join(headline.split()[:6])
        subtext = str(sc.get("subtext") or sc.get("subheadline") or "").strip()
        if len(subtext) > 105:
            subtext = subtext[:102].rsplit(" ", 1)[0] + "..."

        vspec = sc.get("visual_spec") if isinstance(sc.get("visual_spec"), dict) else {}

        queries_raw = sc.get("broll_queries")
        broll_queries: list[str] = []
        if isinstance(queries_raw, list):
            for q in queries_raw:
                qs = str(q or "").strip()
                if qs and qs not in broll_queries:
                    broll_queries.append(qs)
        primary_q = str(sc.get("broll_query") or "").strip()
        if primary_q and primary_q not in broll_queries:
            broll_queries.insert(0, primary_q)
        if not broll_queries:
            broll_queries = [genre_broll_fallback]

        staged_clip = str(sc.get("staged_clip") or "").strip()
        if staged_clip and staged_clip not in staged_rel_set:
            candidate_rel = f"staging/{Path(staged_clip).name}"
            staged_clip = candidate_rel if candidate_rel in staged_rel_set else ""
        if not staged_clip and staged_visuals:
            if mode == "footage":
                staged_clip = staged_visuals[idx % len(staged_visuals)]["rel_path"]
            elif idx < len(staged_visuals):
                staged_clip = staged_visuals[idx]["rel_path"]

        use_clip_audio = bool(sc.get("use_clip_audio", False)) and mode == "footage" and bool(staged_clip)

        motion_brief = str(sc.get("motion_graphic_brief") or "").strip()
        if not motion_brief:
            motion_brief = (
                f"Render a {graphic_archetype.replace('_', ' ')} composition for '{headline}' "
                f"using {layout_mode.replace('_', ' ')} pacing."
            )

        normalized_scenes.append(
            {
                "id": str(sc.get("id") or f"scene_{idx + 1}"),
                "start_sec": round(cursor, 3),
                "duration_sec": round(dur, 3),
                "narration_beat": beat_texts[idx] if idx < len(beat_texts) else "",
                "headline": headline,
                "subtext": subtext,
                "layout_mode": layout_mode,
                "graphic_archetype": graphic_archetype,
                "visual_type": layout_mode,
                "visual_spec": vspec,
                "motion_graphic_brief": motion_brief,
                "broll_focus": broll_focus,
                "broll_query": broll_queries[0],
                "broll_queries": broll_queries[:3],
                "broll_style": bstyle,
                "camera_motion": motion,
                "transition_in": transition_in,
                "sfx_cue": sfx,
                "staged_clip": staged_clip,
                "use_clip_audio": use_clip_audio,
                "broll_file": f"broll_{idx}.mp4",
            }
        )
        cursor += dur

    title = str((raw_sb or {}).get("title") or subject[:48]).strip()

    return {
        "title": title,
        "mood": canonical_mood,
        "bgm_mood": bgm_mood,
        "creative_direction": creative_direction,
        "clean_narration": clean_narration,
        "scenes": normalized_scenes,
    }


def _persist_storyboard(storyboard: dict[str, Any]) -> None:
    save_json(OUT_DIR / "storyboard.json", storyboard)
    save_json(SRC_DIR / "storyboard.json", storyboard)
    save_json(PUBLIC_DIR / "storyboard.json", storyboard)


def stage_plan() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    SRC_DIR.mkdir(parents=True, exist_ok=True)
    PUBLIC_DIR.mkdir(parents=True, exist_ok=True)

    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    brand_kit = load_json(ENGINE_DIR / "brand" / "brand_kit.json", {})
    skills_text = collect_armed_skills()

    topic = _resolve_job_prompt(job_spec)
    mode = str(job_spec.get("mode") or os.environ.get("FORGE_RENDER_MODE") or "autonomous")
    duration_sec = _resolve_job_duration(job_spec)
    width = int(job_spec.get("width") or os.environ.get("FORGE_WIDTH") or 1080)
    height = int(job_spec.get("height") or os.environ.get("FORGE_HEIGHT") or 1920)
    fps = int(job_spec.get("fps") or os.environ.get("FORGE_FPS") or 30)
    title_hint = str(job_spec.get("title") or "").strip()
    active_skills = job_spec.get("activeSkills") or []
    brand_locked = _is_custom_brand_kit(brand_kit)

    print(
        f"[forge_agent] Stage A planning: prompt='{topic[:120]}' | duration={duration_sec}s | "
        f"canvas={width}x{height}@{fps}fps | mode={mode} | brand_locked={brand_locked}",
        flush=True,
    )

    staging_dir = PUBLIC_DIR / "staging"
    staged_files = sorted(staging_dir.glob("*")) if staging_dir.exists() else []
    staged_catalog, inline_paths = _inspect_staged_media(staged_files)
    media_parts = encode_media_inline_parts(inline_paths)

    target_words = max(28, min(240, int(round(duration_sec * 2.45))))
    scene_count_hint = "4 to 5" if duration_sec <= 24 else ("5 to 6" if duration_sec <= 45 else "6 to 7")

    brand_instruction = (
        "BRAND KIT IS CUSTOMIZED & LOCKED: Use the Brand Kit primaryHex, accentHex, and backgroundHex strictly in visual_theme."
        if brand_locked
        else "BRAND KIT IS DEFAULT: You have creative freedom to pick genre-authentic colors in visual_theme "
             "(e.g., sunlit cream/terracotta for travel/lifestyle, deep forest emerald/gold for finance, bright clean studio alabaster for luxury product ads, electric slate/lime for fitness, rich cinema obsidian/amber for documentaries), OR harmonize with Brand Kit when tech/bold works best."
    )

    brand_kit_clean_json = json.dumps(
        {k: v for k, v in brand_kit.items() if k != "watermarkLogoBase64"},
        indent=2,
    )
    staged_catalog_json = json.dumps(staged_catalog, indent=2)
    min_words = max(20, int(target_words * 0.8))
    max_words = int(target_words * 1.18)

    prompt = f"""
You are Forge Director Stage A: an elite, genre-agnostic Film & Motion Creative Director.
You direct videos across ALL genres (finance, tech, fitness, travel, luxury/consumer product ads, science, culinary, history, storytelling, education).
NEVER force sci-fi, cyber, dark-neon, or space motifs unless the user's prompt is genuinely about those subjects!
Obey ALL active SKILL.md rules below.

=== ACTIVE SKILLS (.agents/skills) ===
{skills_text}

=== BRAND KIT ===
{brand_kit_clean_json}
{brand_instruction}

=== JOB SPEC ===
Mode: {mode}
Project Title Hint: {title_hint or "Untitled"}
Active Skills: {active_skills}
User Topic / Prompt: {topic}
Canvas: {width}x{height} @ {fps}fps
Target Duration: {duration_sec} seconds (TARGET ~{target_words} total spoken words at ~2.45 words/sec)
Staged User Media Catalog: {staged_catalog_json}

=== CRITICAL RULES FOR `creative_direction` ===
1. Classify the prompt's true `genre` and `tone`, then pick an authentic `visual_theme` (`surface_mode`: "dark"|"light"|"high_contrast"|"warm_film", hex colors, `typography_style`: "editorial_serif"|"geometric_sans"|"condensed_bold"|"tech_mono", `scrim_style`: "subtle_vignette"|"lower_third_fade"|"clean_frosted"|"moody_cinema").
2. Choose top-level `mood` AND matching `audio_direction`:
   - top-level `"mood"`: MUST be one of `"cinematic_ambient"` | `"energetic_pulse"` | `"tech_minimal"` | `"dramatic_tension"`
   - `mood_archetype`: one of "upbeat_commercial" | "high_energy_pulse" | "warm_acoustic_organic" | "editorial_corporate_tech" | "cinematic_documentary" | "dark_minimal_tension"
   - `bpm`: integer 72..140 matching pace
   - `key_mood`: "major" | "minor" | "dorian" | "lydian"
   - `energy`: "low" | "medium" | "high"
   - `bgm_mood_label`: concise musical mood description
3. Provide `genre_broll_fallback`: a broad 2-3 word real-world stock footage search query tailored to THIS prompt's domain (never generic dark tech unless topic is tech).

=== CRITICAL RULES FOR BEAT-LOCKED `narration_beat` & `clean_narration` ===
1. Write each scene's `narration_beat` as pure spoken voiceover prose (1-2 punchy, conversational sentences). Together, all scenes' `narration_beat` values MUST sum to ~{target_words} words (minimum {min_words}, maximum {max_words}) so the spoken voice fills the entire {duration_sec}s runtime naturally with continuous captions.
2. `clean_narration` MUST equal the seamless concatenation of all scenes' `narration_beat` texts.
3. NEVER repeat meta-instructions (e.g. never say "Create a 20-second vertical reel..."). NEVER include markdown, stage directions `[Visual]`, `(pause)`, or labels (`Narrator:`).
4. Start with a strong pattern-interrupt hook, deliver concrete substance/story in the middle, and land a memorable closer.

=== CRITICAL RULES FOR `scenes` ({scene_count_hint} continuous scenes) ===
- Vary `layout_mode` and `graphic_archetype` across scenes so every cut feels visually fresh and tailored to the narrative beat:
  - `layout_mode`: "hero_kinetic_type" | "broll_full_bleed" | "data_viz_focus" | "diagram_flow" | "split_comparison" | "product_spotlight" | "timeline_arc" | "takeaway_checklist" | "editorial_quote"
  - `graphic_archetype`: "metric_counter" | "line_chart" | "bar_chart" | "radial_gauge" | "process_nodes" | "split_cards" | "timeline_milestones" | "feature_callouts" | "route_map" | "waveform_pulse" | "checklist_cards" | "typography_kinetic" | "none_broll_hero"
- Populate `visual_spec` with REAL domain numbers, series, labels, comparisons, or waypoints specifically relevant to the prompt (never generic placeholder stats). Example payloads by archetype:
  - line_chart / bar_chart: `{{"series": [{{"label": "2020", "value": 24}}, {{"label": "2024", "value": 68}}, {{"label": "2028", "value": 145}}], "unit": "%", "metric": "+145%", "metric_label": "GROWTH"}}`
  - metric_counter / radial_gauge: `{{"metric": "42g", "metric_label": "PROTEIN PER SERVING", "progress_pct": 84}}`
  - split_cards: `{{"left_title": "...", "left_points": ["...", "..."], "right_title": "...", "right_points": ["...", "..."]}}`
  - process_nodes / route_map: `{{"diagram_label": "...", "nodes": ["STEP 1", "STEP 2", "STEP 3"]}}`
  - checklist_cards / feature_callouts / timeline_milestones: `{{"items": ["...", "...", "..."]}}`
- Write a specific `motion_graphic_brief` (1-2 sentences) telling Stage B exactly what bespoke animated SVG / kinetic composition to render for THAT scene's subject.
- Set `broll_focus`: `"hero_fullscreen"` when real B-roll should shine brightly with clean lower-third/upper kinetic type, `"textured_backdrop"` when an animated chart/SVG diagram is the hero, or `"split_frame"`.
- Provide `broll_queries`: array of 2-3 concrete, photogenic stock video search queries grounded in the real world of this prompt (e.g. `["golden hour mountain trail", "runner lacing shoes"]`, `["espresso crema extraction", "barista pouring latte"]`, `["stock exchange trading floor", "financial charts screen"]`).
- Choose `broll_style` from: "editorial_light" | "warm_bokeh" | "ocean_gradient" | "kinetic_streaks" | "minimal_grid" | "aurora_silk" | "cinematic_smoke" | "emerald_mesh" | "starfield" | "particles".
- Choose `camera_motion` from: "ken-burns-in" | "ken-burns-out" | "punch-in" | "parallax-up" | "pan-left" | "pan-right" | "slow-tilt".
- Choose `transition_in` from: "crossfade" | "slide-up" | "slide-left" | "zoom-through" | "wipe-right" | "iris-reveal".
- Choose `sfx_cue` from: "bass_drop" | "whoosh" | "pop" | "riser" | "chime" | "shutter" | "tick" | "impact".

Return STRICT JSON matching this structure:
{{
  "title": "Short Punchy Title",
  "mood": "energetic_pulse",
  "creative_direction": {{
    "genre": "...",
    "tone": "...",
    "visual_theme": {{
      "surface_mode": "dark",
      "primary_hex": "#...",
      "accent_hex": "#...",
      "bg_hex": "#...",
      "typography_style": "geometric_sans",
      "scrim_style": "lower_third_fade"
    }},
    "audio_direction": {{
      "mood_archetype": "upbeat_commercial",
      "bpm": 116,
      "key_mood": "major",
      "energy": "medium",
      "bgm_mood_label": "warm upbeat commercial groove"
    }},
    "voice_direction": {{
      "recommended_style": "engaging",
      "speaking_rate": "+0%"
    }},
    "genre_broll_fallback": "concrete 2-3 word query"
  }},
  "clean_narration": "Concatenation of all scenes' narration_beat texts.",
  "scenes": [
    {{
      "id": "scene_1",
      "start_sec": 0.0,
      "duration_sec": 4.0,
      "narration_beat": "Pure spoken sentence(s) for this scene.",
      "headline": "2 TO 5 WORDS",
      "subtext": "Concise supporting phrase under 10 words",
      "layout_mode": "broll_full_bleed",
      "graphic_archetype": "metric_counter",
      "visual_spec": {{
        "metric": "...",
        "metric_label": "..."
      }},
      "motion_graphic_brief": "Specific animation description tailored to this exact topic and scene.",
      "broll_focus": "hero_fullscreen",
      "broll_queries": ["primary concrete query", "secondary broader query"],
      "broll_style": "warm_bokeh",
      "camera_motion": "punch-in",
      "transition_in": "crossfade",
      "sfx_cue": "impact",
      "staged_clip": "",
      "use_clip_audio": false
    }}
  ]
}}
"""
    try:
        raw = call_gemini(prompt, media_parts=media_parts, response_mime="application/json")
        raw_sb = _extract_json_object(raw)
        if not raw_sb or not isinstance(raw_sb.get("scenes"), list) or len(raw_sb["scenes"]) == 0:
            raise RuntimeError(
                f"Gemini Stage A returned invalid or empty storyboard JSON:\n{raw[:1200]}"
            )
        storyboard = _normalize_storyboard(raw_sb, topic, duration_sec, brand_kit, staged_catalog, mode=mode)

        # Verify spoken word count fits target duration cleanly; refine once if heavily under/over
        actual_words = len(storyboard["clean_narration"].split())
        if actual_words < max(16, int(target_words * 0.62)) or actual_words > int(target_words * 1.45):
            print(
                f"[forge_agent] Refining narration length ({actual_words} words vs target ~{target_words})...",
                flush=True,
            )
            current_beats_json = json.dumps(
                [{"id": s["id"], "headline": s["headline"], "narration_beat": s["narration_beat"]} for s in storyboard["scenes"]],
                indent=2,
            )
            rep_min = max(18, int(target_words * 0.85))
            rep_max = int(target_words * 1.15)
            repair_prompt = f"""
Adjust ONLY the `narration_beat` of each scene below so the combined spoken word count is close to {target_words} words (strictly between {rep_min} and {rep_max} words) for a natural {duration_sec}-second voiceover at ~2.45 words/sec.
Keep pure spoken prose with zero markdown, zero speaker labels, and zero stage directions.
Topic: {topic}
Current scenes: {current_beats_json}

Return STRICT JSON:
{{
  "beats": [
    {{"id": "scene_1", "narration_beat": "..."}}
  ]
}}
"""
            try:
                rep_raw = call_gemini(repair_prompt, response_mime="application/json", temperature=0.3)
                rep_obj = _extract_json_object(rep_raw)
                beats_list = rep_obj.get("beats") if isinstance(rep_obj, dict) else None
                if isinstance(beats_list, list) and len(beats_list) == len(storyboard["scenes"]):
                    new_beats: list[str] = []
                    for sc, b_item in zip(storyboard["scenes"], beats_list):
                        clean_b = _sanitize_narration(str((b_item or {}).get("narration_beat") or sc["narration_beat"]), topic, allow_short=True)
                        sc["narration_beat"] = clean_b
                        new_beats.append(clean_b)
                    combined = _sanitize_narration(" ".join(new_beats), topic)
                    if len(combined.split()) >= 14:
                        storyboard["clean_narration"] = combined
            except Exception as rep_exc:
                print(f"[forge_agent] Narration length refinement skipped: {rep_exc}", file=sys.stderr)

    except Exception as exc:
        _save_stage_diagnostics("plan", str(exc))
        raise

    _persist_storyboard(storyboard)
    cd = storyboard.get("creative_direction", {})
    print(
        f"[forge_agent] Stage A plan complete: genre='{cd.get('genre')}', "
        f"mood='{cd.get('audio_direction', {}).get('mood_archetype')}', "
        f"{len(storyboard['scenes'])} scenes, {len(storyboard['clean_narration'].split())} spoken words.",
        flush=True,
    )


# ---------------------------------------------------------------------------
# STAGE 2: VOICEOVER, CONTINUOUS CAPTIONS, MULTI-SOURCE B-ROLL & SOUND DESIGN
# ---------------------------------------------------------------------------
def _split_chunk_to_words(text: str, start_sec: float, end_sec: float) -> list[dict[str, Any]]:
    tokens = [tok for tok in text.strip().split() if tok.strip()]
    if not tokens:
        return []
    dur = max(0.10, end_sec - start_sec)
    if len(tokens) == 1:
        return [{"word": tokens[0], "startSec": round(start_sec, 3), "endSec": round(start_sec + dur, 3)}]

    total_chars = sum(max(1, len(t)) for t in tokens)
    cursor = start_sec
    out: list[dict[str, Any]] = []
    for tok in tokens:
        share = dur * (max(1, len(tok)) / total_chars)
        w_end = min(end_sec, cursor + max(0.07, share))
        out.append({"word": tok, "startSec": round(cursor, 3), "endSec": round(max(cursor + 0.07, w_end), 3)})
        cursor = w_end
    return out


async def _generate_edge_tts(script: str, voice: str, out_mp3: Path, rate: str = "+0%") -> list[dict[str, Any]]:
    import edge_tts

    sig = inspect.signature(edge_tts.Communicate.__init__)
    kwargs: dict[str, Any] = {}
    if "boundary" in sig.parameters:
        kwargs["boundary"] = "WordBoundary"
    if "rate" in sig.parameters and rate and rate != "+0%":
        kwargs["rate"] = rate

    communicate = edge_tts.Communicate(script, voice, **kwargs)
    word_events: list[dict[str, Any]] = []
    with out_mp3.open("wb") as audio_file:
        async for chunk in communicate.stream():
            ctype = chunk.get("type")
            if ctype == "audio":
                audio_file.write(chunk["data"])
            elif ctype in {"WordBoundary", "SentenceBoundary"}:
                start_sec = float(chunk.get("offset", 0)) / 10_000_000.0
                dur_sec = max(0.10, float(chunk.get("duration", 2_000_000)) / 10_000_000.0)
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
    usable_sec = max(0.8, total_sec - 0.16)
    weights = [max(2, len(t)) for t in tokens]
    total_w = sum(weights)
    cursor = 0.04
    captions: list[dict[str, Any]] = []
    for tok, w in zip(tokens, weights):
        dur = usable_sec * (w / total_w)
        end = cursor + max(0.08, dur)
        captions.append({"word": tok, "startSec": round(cursor, 3), "endSec": round(end, 3)})
        cursor += dur
    return captions


def _norm_tok(token: str) -> str:
    return re.sub(r"[^\w]", "", token.lower())


def _build_continuous_captions(
    clean_narration: str,
    raw_events: list[dict[str, Any]],
    total_sec: float,
) -> list[dict[str, Any]]:
    """
    Reconcile raw TTS boundary events with clean_narration punctuation & tokens,
    guaranteeing complete, monotonic, continuous word timings across [0, total_sec].
    """
    tokens = [t for t in clean_narration.split() if t.strip()]
    safe_total = max(1.0, total_sec)
    if not tokens:
        return []

    clean_events: list[dict[str, Any]] = []
    for e in raw_events:
        if not isinstance(e, dict) or not str(e.get("word") or "").strip():
            continue
        try:
            st_v = float(e.get("startSec") or 0.0)
            en_v = float(e.get("endSec") or 0.0)
        except (TypeError, ValueError):
            continue
        if en_v > st_v >= 0.0:
            clean_events.append({"word": str(e["word"]).strip(), "startSec": st_v, "endSec": en_v})

    if len(clean_events) < max(2, int(len(tokens) * 0.4)):
        captions = _fallback_captions(clean_narration, safe_total)
    else:
        src_norm = [_norm_tok(t) for t in tokens]
        evt_norm = [_norm_tok(str(e["word"])) for e in clean_events]
        matcher = difflib.SequenceMatcher(None, src_norm, evt_norm, autojunk=False)

        matched_start: list[float | None] = [None] * len(tokens)
        matched_end: list[float | None] = [None] * len(tokens)
        matched_count = 0
        for block in matcher.get_matching_blocks():
            for offset in range(block.size):
                si = block.a + offset
                ei = block.b + offset
                if si < len(tokens) and ei < len(clean_events):
                    matched_start[si] = float(clean_events[ei]["startSec"])
                    matched_end[si] = float(clean_events[ei]["endSec"])
                    matched_count += 1

        if matched_count < max(2, int(len(tokens) * 0.35)):
            captions = _fallback_captions(clean_narration, safe_total)
        else:
            # Interpolate any unmatched token gaps smoothly between nearest anchored neighbors
            i = 0
            while i < len(tokens):
                if matched_start[i] is not None:
                    i += 1
                    continue
                gap_start = i
                while i < len(tokens) and matched_start[i] is None:
                    i += 1
                gap_end = i  # exclusive

                t_left = matched_end[gap_start - 1] if gap_start > 0 else 0.04
                if t_left is None:
                    t_left = 0.04
                t_right = matched_start[gap_end] if gap_end < len(tokens) else max(t_left + 0.12 * (gap_end - gap_start), safe_total - 0.05)
                if t_right is None or t_right <= t_left:
                    t_right = t_left + 0.14 * (gap_end - gap_start)

                gap_tokens = tokens[gap_start:gap_end]
                weights = [max(2, len(t)) for t in gap_tokens]
                w_sum = sum(weights)
                span = t_right - t_left
                cur = t_left
                for k, w in enumerate(weights):
                    piece = span * (w / w_sum)
                    matched_start[gap_start + k] = cur
                    matched_end[gap_start + k] = cur + max(0.08, piece)
                    cur += piece

            captions = [
                {
                    "word": tok,
                    "startSec": round(float(matched_start[idx] or 0.0), 3),
                    "endSec": round(float(matched_end[idx] or 0.1), 3),
                }
                for idx, tok in enumerate(tokens)
            ]

    # Enforce strict monotonic order, clamping, and micro-gap bridging for continuous captions
    max_cap_end = max(0.5, safe_total - 0.02)
    for idx, cap in enumerate(captions):
        st = max(0.0, min(max_cap_end - 0.08, float(cap["startSec"])))
        if idx > 0:
            prev_st = captions[idx - 1]["startSec"]
            st = max(st, prev_st + 0.04)
        en = max(st + 0.08, min(safe_total, float(cap["endSec"])))
        cap["startSec"] = round(st, 3)
        cap["endSec"] = round(en, 3)

    # Bridge short pauses <= 0.35s so word highlights remain continuous without blank gaps
    for idx in range(len(captions) - 1):
        gap = captions[idx + 1]["startSec"] - captions[idx]["endSec"]
        if 0.0 < gap <= 0.35:
            captions[idx]["endSec"] = captions[idx + 1]["startSec"]
        elif gap < 0.0:
            captions[idx]["endSec"] = max(captions[idx]["startSec"] + 0.06, captions[idx + 1]["startSec"])

    return captions


def _rescale_scenes_to_audio(storyboard: dict[str, Any], audio_dur: float, target_dur: float) -> dict[str, Any]:
    scenes = storyboard.get("scenes", [])
    if not scenes:
        return storyboard
    plan_total = sum(float(s.get("duration_sec", 4.0)) for s in scenes)
    desired_total = round(max(2.0, float(audio_dur) if audio_dur > 0.5 else float(target_dur)), 3)
    if plan_total <= 0:
        plan_total = float(len(scenes) * 4)
    scale = desired_total / plan_total
    cursor = 0.0
    for idx, sc in enumerate(scenes):
        if idx == len(scenes) - 1:
            new_dur = round(max(1.2, desired_total - cursor), 3)
        else:
            new_dur = round(max(1.5, float(sc.get("duration_sec", 4.0)) * scale), 3)
            remaining_min = (len(scenes) - 1 - idx) * 1.2
            new_dur = min(new_dur, round(max(1.2, desired_total - cursor - remaining_min), 3))
        sc["start_sec"] = round(cursor, 3)
        sc["duration_sec"] = new_dur
        cursor += new_dur
    return storyboard


def _align_scenes_to_captions(
    storyboard: dict[str, Any],
    captions: list[dict[str, Any]],
    audio_dur: float,
    target_dur: float,
) -> dict[str, Any]:
    """Scale scene durations proportionally to exact audio_dur, snapping cuts cleanly to spoken word boundaries."""
    scenes = storyboard.get("scenes", [])
    if not scenes:
        return storyboard
    desired_total = round(max(2.0, float(audio_dur) if audio_dur > 0.5 else float(target_dur)), 3)
    if not captions or len(captions) < len(scenes):
        return _rescale_scenes_to_audio(storyboard, desired_total, target_dur)

    beat_counts = [max(1, len(str(sc.get("narration_beat") or "").split())) for sc in scenes]
    total_beat_words = sum(beat_counts)
    planned_durs = [max(1.5, float(sc.get("duration_sec") or 4.0)) for sc in scenes]
    total_planned = sum(planned_durs)
    n_caps = len(captions)

    # Blend proportional planned weights and spoken beat word share, then snap cuts cleanly inside [0, desired_total]
    weights = [
        0.72 * (bc / max(1, total_beat_words)) + 0.28 * (pd / max(1.0, total_planned))
        for bc, pd in zip(beat_counts, planned_durs)
    ]
    w_sum = sum(weights) or 1.0

    boundaries: list[float] = [0.0]
    cum_w = 0.0
    min_scene = 1.5 if desired_total >= len(scenes) * 1.8 else max(0.8, desired_total / (len(scenes) * 1.3))
    for idx in range(len(scenes) - 1):
        cum_w += weights[idx] / w_sum
        target_ts = cum_w * desired_total
        cap_idx = int(round(cum_w * n_caps))
        cap_idx = max(idx + 1, min(n_caps - (len(scenes) - 1 - idx), cap_idx))
        cap_ts = float(captions[cap_idx]["startSec"])
        # Snap to spoken word boundary only if close to proportional split
        ts = cap_ts if abs(cap_ts - target_ts) <= 1.25 else target_ts
        min_allowed = boundaries[-1] + min_scene
        remaining_min = (len(scenes) - 1 - idx) * min_scene
        max_allowed = max(min_allowed, desired_total - remaining_min)
        boundaries.append(round(max(min_allowed, min(max_allowed, ts)), 3))

    boundaries.append(round(max(boundaries[-1] + 0.6, desired_total), 3))

    for idx, sc in enumerate(scenes):
        sc["start_sec"] = boundaries[idx]
        sc["duration_sec"] = round(max(0.6, boundaries[idx + 1] - boundaries[idx]), 3)

    return storyboard


def _broll_dimensions(width: int, height: int) -> tuple[int, int, str]:
    if height > width:
        return 1080, 1920, "portrait"
    if width == height:
        return 1080, 1080, "square"
    return 1920, 1080, "landscape"


def _render_image_to_ken_burns_mp4(
    img_path: Path,
    dest: Path,
    broll_w: int,
    broll_h: int,
    fps: int,
    duration_sec: float,
    motion: str = "ken-burns-in",
) -> bool:
    """Convert any photo/still image into a buttery-smooth 60/30fps Ken Burns MP4."""
    dest.parent.mkdir(parents=True, exist_ok=True)
    target_t = max(3.0, duration_sec + 0.8)
    total_frames = max(30, int(round(target_t * fps)))
    upscale_w = max(2400, int(broll_w * 1.6))

    if motion == "ken-burns-out":
        z_expr = f"max(1.0,1.15-0.15*on/{total_frames})"
        x_expr = "iw/2-(iw/zoom/2)"
        y_expr = "ih/2-(ih/zoom/2)"
    elif motion == "pan-left":
        z_expr = "1.14"
        x_expr = f"(iw-iw/zoom)*(1-on/{total_frames})"
        y_expr = "ih/2-(ih/zoom/2)"
    elif motion == "pan-right":
        z_expr = "1.14"
        x_expr = f"(iw-iw/zoom)*(on/{total_frames})"
        y_expr = "ih/2-(ih/zoom/2)"
    elif motion == "parallax-up":
        z_expr = "1.14"
        x_expr = "iw/2-(iw/zoom/2)"
        y_expr = f"(ih-ih/zoom)*(1-on/{total_frames})"
    else:
        z_expr = f"min(1.16,1.0+0.16*on/{total_frames})"
        x_expr = "iw/2-(iw/zoom/2)"
        y_expr = "ih/2-(ih/zoom/2)"

    vf = (
        f"scale={upscale_w}:-2,"
        f"zoompan=z='{z_expr}':x='{x_expr}':y='{y_expr}':d={total_frames}:s={broll_w}x{broll_h}:fps={fps},"
        f"format=yuv420p"
    )
    res = run_cmd(
        [
            "ffmpeg", "-y", "-i", str(img_path),
            "-t", f"{target_t:.2f}",
            "-vf", vf,
            "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
            "-movflags", "+faststart", str(dest),
        ],
        check=False,
    )
    if res.returncode == 0 and dest.exists() and dest.stat().st_size > 0:
        return True

    # Safe fallback crop-scale without zoompan
    fallback = run_cmd(
        [
            "ffmpeg", "-y", "-loop", "1", "-framerate", str(fps), "-i", str(img_path),
            "-t", f"{target_t:.2f}",
            "-vf", f"scale={broll_w}:{broll_h}:force_original_aspect_ratio=increase,crop={broll_w}:{broll_h},format=yuv420p",
            "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21",
            "-movflags", "+faststart", str(dest),
        ],
        check=False,
    )
    return fallback.returncode == 0 and dest.exists() and dest.stat().st_size > 0


def _score_pexels_video(video: dict[str, Any], target_w: int, target_h: int, target_dur: float) -> float:
    vw = float(video.get("width") or 0)
    vh = float(video.get("height") or 1)
    vdur = float(video.get("duration") or 0)
    target_ar = target_w / max(1.0, float(target_h))
    vid_ar = vw / max(1.0, vh)
    ar_penalty = abs(vid_ar - target_ar) * 40.0
    hd_bonus = 20.0 if min(vw, vh) >= 720 else 0.0
    dur_bonus = 15.0 if vdur >= target_dur else max(-15.0, (vdur - target_dur) * 3.0)
    return hd_bonus + dur_bonus - ar_penalty


def _fetch_pexels_photo_broll(
    queries: list[str],
    dest: Path,
    broll_w: int,
    broll_h: int,
    orientation: str,
    fps: int,
    duration_sec: float,
    motion: str,
    used_photo_ids: set[int],
    api_key: str,
) -> bool:
    tmp_img = dest.with_suffix(".raw.jpg")
    for q in queries:
        if not q.strip():
            continue
        try:
            resp = requests.get(
                "https://api.pexels.com/v1/search",
                headers={"Authorization": api_key},
                params={"query": q.strip(), "orientation": orientation, "per_page": 8},
                timeout=25,
            )
            if not resp.ok:
                continue
            photos = resp.json().get("photos", [])
            if not photos:
                continue
            chosen = next((p for p in photos if p.get("id") not in used_photo_ids), photos[0])
            if chosen.get("id") is not None:
                used_photo_ids.add(int(chosen["id"]))
            src_dict = chosen.get("src") or {}
            img_url = src_dict.get("large2x") or src_dict.get("original") or src_dict.get("large")
            if not img_url:
                continue
            dl = requests.get(img_url, timeout=60)
            dl.raise_for_status()
            tmp_img.parent.mkdir(parents=True, exist_ok=True)
            tmp_img.write_bytes(dl.content)
            ok = _render_image_to_ken_burns_mp4(tmp_img, dest, broll_w, broll_h, fps, duration_sec, motion)
            tmp_img.unlink(missing_ok=True)
            if ok:
                return True
        except Exception as exc:
            print(f"[forge_agent] Pexels photo search warning for '{q}': {exc}")
            tmp_img.unlink(missing_ok=True)
    return False


def _fetch_pexels_broll(
    queries: list[str],
    dest: Path,
    width: int,
    height: int,
    fps: int,
    duration_sec: float,
    motion: str,
    used_video_ids: set[int],
    used_photo_ids: set[int],
) -> tuple[bool, str]:
    api_key = os.environ.get("PEXELS_API_KEY", "").strip()
    if not api_key:
        return False, ""
    broll_w, broll_h, orientation = _broll_dimensions(width, height)
    tmp_dl = dest.with_suffix(".raw.mp4")

    for q in queries:
        if not q.strip():
            continue
        try:
            resp = requests.get(
                "https://api.pexels.com/videos/search",
                headers={"Authorization": api_key},
                params={"query": q.strip(), "orientation": orientation, "per_page": 10},
                timeout=30,
            )
            resp.raise_for_status()
            videos = resp.json().get("videos", [])
            if not videos:
                continue

            unused = [v for v in videos if v.get("id") not in used_video_ids]
            pool = unused if unused else videos
            pool_sorted = sorted(
                pool,
                key=lambda v: _score_pexels_video(v, broll_w, broll_h, duration_sec),
                reverse=True,
            )
            chosen = pool_sorted[0]
            if chosen.get("id") is not None:
                used_video_ids.add(int(chosen["id"]))

            files = [f for f in chosen.get("video_files", []) if f.get("link")]
            if not files:
                continue
            best = sorted(files, key=lambda f: abs((f.get("width") or 0) - broll_w))[0]

            dl = requests.get(best["link"], timeout=90)
            dl.raise_for_status()
            tmp_dl.parent.mkdir(parents=True, exist_ok=True)
            tmp_dl.write_bytes(dl.content)

            target_t = max(3.0, duration_sec + 0.8)
            vf = (
                f"scale={broll_w}:{broll_h}:force_original_aspect_ratio=increase,"
                f"crop={broll_w}:{broll_h},fps={fps},format=yuv420p"
            )
            norm = run_cmd(
                [
                    "ffmpeg", "-y", "-stream_loop", "-1", "-i", str(tmp_dl),
                    "-t", f"{target_t:.2f}",
                    "-vf", vf,
                    "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21",
                    "-movflags", "+faststart", str(dest),
                ],
                check=False,
            )
            tmp_dl.unlink(missing_ok=True)
            if norm.returncode == 0 and dest.exists() and dest.stat().st_size > 0:
                return True, "pexels_video"
        except Exception as exc:
            print(f"[forge_agent] Pexels video fallback for '{q}': {exc}")
            tmp_dl.unlink(missing_ok=True)

    # Second chance via Pexels high-res photography + Ken Burns motion
    if _fetch_pexels_photo_broll(
        queries, dest, broll_w, broll_h, orientation, fps, duration_sec, motion, used_photo_ids, api_key
    ):
        return True, "pexels_photo"

    return False, ""


def _fetch_pixabay_broll(
    queries: list[str],
    dest: Path,
    width: int,
    height: int,
    fps: int,
    duration_sec: float,
    motion: str,
    used_ids: set[int],
) -> tuple[bool, str]:
    api_key = os.environ.get("PIXABAY_API_KEY", "").strip()
    if not api_key:
        return False, ""
    broll_w, broll_h, orientation = _broll_dimensions(width, height)
    tmp_dl = dest.with_suffix(".pix.mp4")

    for q in queries:
        if not q.strip():
            continue
        try:
            resp = requests.get(
                "https://pixabay.com/api/videos/",
                params={"key": api_key, "q": q.strip(), "per_page": 8, "safesearch": "true"},
                timeout=25,
            )
            if not resp.ok:
                continue
            hits = resp.json().get("hits", [])
            if not hits:
                continue
            chosen = next((h for h in hits if h.get("id") not in used_ids), hits[0])
            if chosen.get("id") is not None:
                used_ids.add(int(chosen["id"]))
            vids = chosen.get("videos") or {}
            link = (vids.get("large") or vids.get("medium") or vids.get("small") or {}).get("url")
            if not link:
                continue
            dl = requests.get(link, timeout=90)
            dl.raise_for_status()
            tmp_dl.parent.mkdir(parents=True, exist_ok=True)
            tmp_dl.write_bytes(dl.content)

            target_t = max(3.0, duration_sec + 0.8)
            vf = (
                f"scale={broll_w}:{broll_h}:force_original_aspect_ratio=increase,"
                f"crop={broll_w}:{broll_h},fps={fps},format=yuv420p"
            )
            norm = run_cmd(
                [
                    "ffmpeg", "-y", "-stream_loop", "-1", "-i", str(tmp_dl),
                    "-t", f"{target_t:.2f}", "-vf", vf,
                    "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21",
                    "-movflags", "+faststart", str(dest),
                ],
                check=False,
            )
            tmp_dl.unlink(missing_ok=True)
            if norm.returncode == 0 and dest.exists() and dest.stat().st_size > 0:
                return True, "pixabay"
        except Exception as exc:
            print(f"[forge_agent] Pixabay fallback warning for '{q}': {exc}")
            tmp_dl.unlink(missing_ok=True)

    # Pixabay photo fallback
    tmp_img = dest.with_suffix(".pix.jpg")
    pix_orient = "vertical" if orientation == "portrait" else "horizontal"
    for q in queries:
        if not q.strip():
            continue
        try:
            resp = requests.get(
                "https://pixabay.com/api/",
                params={"key": api_key, "q": q.strip(), "orientation": pix_orient, "image_type": "photo", "per_page": 6},
                timeout=25,
            )
            if not resp.ok:
                continue
            hits = resp.json().get("hits", [])
            if not hits:
                continue
            chosen = next((h for h in hits if h.get("id") not in used_ids), hits[0])
            if chosen.get("id") is not None:
                used_ids.add(int(chosen["id"]))
            url = chosen.get("largeImageURL") or chosen.get("webformatURL")
            if not url:
                continue
            dl = requests.get(url, timeout=60)
            dl.raise_for_status()
            tmp_img.write_bytes(dl.content)
            ok = _render_image_to_ken_burns_mp4(tmp_img, dest, broll_w, broll_h, fps, duration_sec, motion)
            tmp_img.unlink(missing_ok=True)
            if ok:
                return True, "pixabay"
        except Exception:
            tmp_img.unlink(missing_ok=True)

    return False, ""


def _simplify_wikimedia_query(query: str) -> str:
    stop = {
        "cinematic", "abstract", "dramatic", "futuristic", "modern", "background",
        "motion", "editorial", "aesthetic", "luxury", "dynamic", "vibrant",
        "lifestyle", "scene", "close", "up", "shot", "view", "of", "and", "the", "with",
    }
    words = [w for w in re.sub(r"[^a-zA-Z0-9\s]", " ", query).lower().split() if w not in stop and len(w) >= 3]
    if not words:
        words = [w for w in query.split() if len(w) >= 3]
    return " ".join(words[:3]).strip()


def _fetch_wikimedia_commons_broll(
    queries: list[str],
    dest_jpg: Path,
    width: int,
    height: int,
    used_page_ids: set[int],
) -> tuple[bool, str]:
    """
    Zero-API-key high-res Creative Commons photography fetcher via Wikimedia Commons API.
    Saves clean landscape/portrait JPEG into public/broll_*.jpg for Remotion Ken Burns animation.
    """
    api_url = "https://commons.wikimedia.org/w/api.php"
    headers = {
        "User-Agent": "ForgeVideoEngine/2.0 (https://github.com/forge-studio; contact@forge-studio.local) requests/2.32"
    }
    search_candidates: list[str] = []
    for q in queries:
        qs = str(q or "").strip()
        if qs and qs not in search_candidates:
            search_candidates.append(qs)
        simp = _simplify_wikimedia_query(qs)
        if simp and simp not in search_candidates:
            search_candidates.append(simp)

    broll_w, broll_h, _ = _broll_dimensions(width, height)
    target_ar = broll_w / max(1.0, float(broll_h))
    raw_tmp = dest_jpg.with_suffix(".wiki.raw")
    dest_jpg.parent.mkdir(parents=True, exist_ok=True)

    bad_mimes = {"image/svg+xml", "application/pdf", "image/vnd.djvu"}
    bad_title_tokens = (".svg", ".pdf", ".djvu", "flag_of_", "coat_of_arms", "logo", "icon", "diagram", "map_of")

    for q in search_candidates:
        try:
            params = {
                "action": "query",
                "generator": "search",
                "gsrnamespace": 6,
                "gsrsearch": f"filetype:bitmap {q}",
                "gsrlimit": 3,
                "prop": "imageinfo",
                "iiprop": "url|size|mime",
                "iiurlwidth": 1080,
                "format": "json",
            }
            resp = requests.get(api_url, params=params, headers=headers, timeout=25)
            if not resp.ok:
                continue
            pages_dict = (resp.json().get("query") or {}).get("pages") or {}
            if not isinstance(pages_dict, dict) or not pages_dict:
                continue

            scored: list[tuple[float, int, str]] = []
            for p in pages_dict.values():
                if not isinstance(p, dict):
                    continue
                pid = int(p.get("pageid") or 0)
                title_lower = str(p.get("title") or "").lower().replace(" ", "_")
                if any(bt in title_lower for bt in bad_title_tokens):
                    continue
                iis = p.get("imageinfo") or []
                if not iis or not isinstance(iis[0], dict):
                    continue
                ii = iis[0]
                mime = str(ii.get("mime") or "").lower()
                if mime in bad_mimes:
                    continue
                img_url = str(ii.get("thumburl") or ii.get("url") or "").strip()
                if not img_url:
                    continue
                iw = float(ii.get("width") or 1080)
                ih = float(ii.get("height") or 1080)
                if min(iw, ih) < 320:
                    continue
                ar = iw / max(1.0, ih)
                score = (100.0 if pid not in used_page_ids else -50.0) - abs(ar - target_ar) * 20.0
                if mime in {"image/jpeg", "image/jpg"}:
                    score += 12.0
                scored.append((score, pid, img_url))

            scored.sort(key=lambda x: x[0], reverse=True)
            for _, pid, img_url in scored:
                try:
                    dl = requests.get(img_url, headers=headers, timeout=45)
                    dl.raise_for_status()
                    if len(dl.content) < 4000:
                        continue
                    raw_tmp.write_bytes(dl.content)
                    conv = run_cmd(
                        [
                            "ffmpeg", "-y", "-i", str(raw_tmp),
                            "-vf", "scale='min(1440,iw)':-2,format=yuvj420p",
                            "-frames:v", "1", "-q:v", "2", str(dest_jpg),
                        ],
                        check=False,
                    )
                    if conv.returncode != 0 or not dest_jpg.exists() or dest_jpg.stat().st_size < 3000:
                        # If raw payload is already valid JPEG, preserve it directly
                        if dl.content[:3] == b"\xff\xd8\xff":
                            dest_jpg.write_bytes(dl.content)
                        else:
                            dest_jpg.unlink(missing_ok=True)
                    raw_tmp.unlink(missing_ok=True)
                    if dest_jpg.exists() and dest_jpg.stat().st_size >= 3000:
                        if pid:
                            used_page_ids.add(pid)
                        print(f"[forge_agent] Wikimedia Commons photo cached -> {dest_jpg.name} (query='{q}')", flush=True)
                        return True, "wikimedia_photo"
                except Exception as dl_exc:
                    print(f"[forge_agent] Wikimedia image download warning ({img_url[:80]}): {dl_exc}", file=sys.stderr)
                    raw_tmp.unlink(missing_ok=True)
                    dest_jpg.unlink(missing_ok=True)
        except Exception as exc:
            print(f"[forge_agent] Wikimedia Commons query warning for '{q}': {exc}", file=sys.stderr)
            raw_tmp.unlink(missing_ok=True)

    return False, ""


def _fetch_fal_broll(
    scene: dict[str, Any],
    creative_direction: dict[str, Any],
    dest: Path,
    width: int,
    height: int,
    fps: int,
    duration_sec: float,
) -> tuple[bool, str]:
    fal_key = os.environ.get("FAL_KEY", "").strip()
    if not fal_key:
        return False, ""

    broll_w, broll_h, orientation = _broll_dimensions(width, height)
    image_size = "portrait_16_9" if orientation == "portrait" else ("square_hd" if orientation == "square" else "landscape_16_9")
    model_id = os.environ.get("FAL_IMAGE_MODEL", "fal-ai/flux/schnell").strip() or "fal-ai/flux/schnell"
    query = str(scene.get("broll_query") or creative_direction.get("genre_broll_fallback") or scene.get("headline") or "").strip()
    genre = str(creative_direction.get("genre") or "cinematic").replace("_", " ")
    surface_mode = str(creative_direction.get("visual_theme", {}).get("surface_mode") or "dark")

    lighting_mode = "bright natural studio lighting" if surface_mode == "light" else "dramatic atmospheric lighting"
    prompt_txt = (
        f"Cinema-grade editorial photography, {query}, {genre} aesthetic, "
        f"{lighting_mode}, "
        "35mm lens, shallow depth of field, clean composition, no text, no watermarks, no words."
    )
    tmp_img = dest.with_suffix(".fal.jpg")
    try:
        resp = requests.post(
            f"https://fal.run/{model_id}",
            headers={"Authorization": f"Key {fal_key}", "Content-Type": "application/json"},
            json={"prompt": prompt_txt, "image_size": image_size, "num_images": 1},
            timeout=65,
        )
        if not resp.ok:
            return False, ""
        images = resp.json().get("images") or []
        img_url = images[0].get("url") if images and isinstance(images[0], dict) else ""
        if not img_url:
            return False, ""
        dl = requests.get(img_url, timeout=60)
        dl.raise_for_status()
        tmp_img.parent.mkdir(parents=True, exist_ok=True)
        tmp_img.write_bytes(dl.content)
        ok = _render_image_to_ken_burns_mp4(
            tmp_img, dest, broll_w, broll_h, fps, duration_sec, str(scene.get("camera_motion") or "ken-burns-in")
        )
        tmp_img.unlink(missing_ok=True)
        return (True, "fal_ai") if ok else (False, "")
    except Exception as exc:
        print(f"[forge_agent] fal.ai B-roll warning: {exc}")
        tmp_img.unlink(missing_ok=True)
        return False, ""


def _generate_procedural_broll(
    dest: Path,
    style: str,
    idx: int,
    width: int,
    height: int,
    fps: int,
    duration_sec: float,
    brand_kit: dict[str, Any],
    creative_direction: dict[str, Any] | None = None,
) -> bool:
    """Synthesize genre-adaptive atmospheric animated looping MP4 B-roll via FFmpeg (zero API keys)."""
    dest.parent.mkdir(parents=True, exist_ok=True)
    bw, bh = (540, 960) if height > width else ((540, 540) if height == width else (960, 540))
    dur = max(3.0, duration_sec + 0.8)

    vt = (creative_direction or {}).get("visual_theme") or {}
    primary_hex = _normalize_hex(vt.get("primary_hex") or brand_kit.get("primaryHex"), "#FF6B4A")
    accent_hex = _normalize_hex(vt.get("accent_hex") or brand_kit.get("accentHex"), "#38BDF8")
    bg_hex = _normalize_hex(vt.get("bg_hex") or brand_kit.get("backgroundHex"), "#090B12")

    pr, pg, pb = _hex_to_rgb(primary_hex, (255, 107, 74))
    ar, ag, ab = _hex_to_rgb(accent_hex, (56, 189, 248))
    br, bg_c, bb = _hex_to_rgb(bg_hex, (9, 11, 18))

    if style == "starfield":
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

    lw, lh = max(180, bw // 2), max(180, bh // 2)
    if style == "editorial_light":
        # Warm bright studio gradient sweep + soft highlight bloom
        lr, lg, lb = max(218, br), max(214, bg_c), max(206, bb)
        vf = (
            f"geq="
            f"r='clip({lr}-28*pow(0.5+0.5*sin(X*0.012-Y*0.009+T*0.7+{idx}),2)+0.16*{pr}*pow(0.5+0.5*cos(X*0.015+T*0.5),3),0,255)':"
            f"g='clip({lg}-26*pow(0.5+0.5*sin(X*0.012-Y*0.009+T*0.7+{idx}),2)+0.14*{pg}*pow(0.5+0.5*cos(X*0.015+T*0.5),3),0,255)':"
            f"b='clip({lb}-24*pow(0.5+0.5*sin(X*0.012-Y*0.009+T*0.7+{idx}),2)+0.16*{ab}*pow(0.5+0.5*sin(Y*0.014-T*0.6),3),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,noise=alls=2:allf=t,format=yuv420p"
        )
    elif style == "warm_bokeh":
        vf = (
            f"geq="
            f"r='clip({br}+0.62*{pr}*pow(0.5+0.5*sin(0.032*X+sin(T*0.6))*cos(0.032*Y-T*0.9+{idx}),5)+0.32*{ar}*pow(0.5+0.5*sin(0.018*X-0.02*Y+T*0.5),3),0,255)':"
            f"g='clip({bg_c}+0.52*{pg}*pow(0.5+0.5*sin(0.032*X+sin(T*0.6))*cos(0.032*Y-T*0.9+{idx}),5)+0.30*{ag}*pow(0.5+0.5*sin(0.018*X-0.02*Y+T*0.5),3),0,255)':"
            f"b='clip({bb}+0.36*{pb}*pow(0.5+0.5*sin(0.032*X+sin(T*0.6))*cos(0.032*Y-T*0.9+{idx}),5)+0.34*{ab}*pow(0.5+0.5*cos(0.024*X+T*0.4),3),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,gblur=sigma=3.2,noise=alls=2:allf=t,format=yuv420p"
        )
    elif style == "ocean_gradient":
        vf = (
            f"geq="
            f"r='clip({br}+0.24*{pr}*pow(0.5+0.5*sin(0.016*X+0.028*Y-1.4*T+sin(0.02*X+T)),3),0,255)':"
            f"g='clip({bg_c}+0.48*{ag}*pow(0.5+0.5*sin(0.016*X+0.028*Y-1.4*T+sin(0.02*X+T)),2)+0.22*{pg}*pow(0.5+0.5*cos(0.02*X-T),2),0,255)':"
            f"b='clip({bb}+0.66*{ab}*pow(0.5+0.5*cos(0.018*X-0.024*Y+1.2*T),2),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,gblur=sigma=2.0,noise=alls=2:allf=t,format=yuv420p"
        )
    elif style == "kinetic_streaks":
        vf = (
            f"geq="
            f"r='clip({br}+0.66*{pr}*pow(0.5+0.5*sin(0.045*(X+Y)-4.2*T+{idx}),5),0,255)':"
            f"g='clip({bg_c}+0.46*{pg}*pow(0.5+0.5*sin(0.045*(X+Y)-4.2*T+{idx}),5)+0.34*{ag}*pow(0.5+0.5*cos(0.038*(X-Y)+3.1*T),6),0,255)':"
            f"b='clip({bb}+0.58*{ab}*pow(0.5+0.5*cos(0.038*(X-Y)+3.1*T),6),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,noise=alls=3:allf=t,format=yuv420p"
        )
    elif style in {"grid", "minimal_grid", "emerald_mesh"}:
        vf = (
            f"geq="
            f"r='clip({br}+0.30*{pr}*pow(0.5+0.5*sin(Y*0.024-T*1.6),3)+48*gt(abs(sin(X*0.10))+abs(sin(Y*0.10+T*0.9)),1.93),0,255)':"
            f"g='clip({bg_c}+0.42*{ag}*pow(0.5+0.5*cos(X*0.022+T*1.2),3)+115*gt(abs(sin(X*0.10))+abs(sin(Y*0.10+T*0.9)),1.93),0,255)':"
            f"b='clip({bb}+0.46*{ab}*pow(0.5+0.5*sin((X+Y)*0.02-T*1.3),2)+135*gt(abs(sin(X*0.10))+abs(sin(Y*0.10+T*0.9)),1.93),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,noise=alls=2:allf=t,format=yuv420p"
        )
    elif style in {"wave", "aurora_silk"}:
        vf = (
            f"geq="
            f"r='clip({br}+0.52*{pr}*pow(0.5+0.5*sin(0.022*X+0.030*Y-1.9*T+sin(0.016*Y+T)),3),0,255)':"
            f"g='clip({bg_c}+0.42*{pg}*pow(0.5+0.5*sin(0.022*X+0.030*Y-1.9*T+sin(0.016*Y+T)),3)+0.30*{ag}*pow(0.5+0.5*cos(0.028*X-0.020*Y+1.4*T),3),0,255)':"
            f"b='clip({bb}+0.56*{ab}*pow(0.5+0.5*cos(0.028*X-0.020*Y+1.4*T),3),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,gblur=sigma=2.2,noise=alls=2:allf=t,format=yuv420p"
        )
    elif style == "particles":
        vf = (
            f"geq="
            f"r='clip({br}+0.58*{pr}*pow(0.5+0.5*sin(0.046*X+sin(T*0.9))*sin(0.046*Y+1.8*T),6),0,255)':"
            f"g='clip({bg_c}+0.44*{pg}*pow(0.5+0.5*sin(0.046*X+sin(T*0.9))*sin(0.046*Y+1.8*T),6)+0.32*{ag}*pow(0.5+0.5*cos(0.034*X-1.1*T)*cos(0.034*Y+1.4*T),5),0,255)':"
            f"b='clip({bb}+0.52*{ab}*pow(0.5+0.5*cos(0.034*X-1.1*T)*cos(0.034*Y+1.4*T),5),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,gblur=sigma=2.4,noise=alls=2:allf=t,format=yuv420p"
        )
    else:
        # cinematic_smoke / nebula
        vf = (
            f"geq="
            f"r='clip({br}+0.48*{pr}*pow(0.5+0.5*sin(X*0.014+Y*0.010+T*0.8+{idx}),2),0,255)':"
            f"g='clip({bg_c}+0.36*{pg}*pow(0.5+0.5*sin(X*0.014+Y*0.010+T*0.8+{idx}),2)+0.34*{ag}*pow(0.5+0.5*cos(X*0.012-Y*0.014-T*0.6+{idx}),2),0,255)':"
            f"b='clip({bb}+0.52*{ab}*pow(0.5+0.5*cos(X*0.012-Y*0.014-T*0.6+{idx}),2),0,255)',"
            f"scale={bw}:{bh}:flags=bicubic,gblur=sigma=1.8,noise=alls=2:allf=t,format=yuv420p"
        )

    res = run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi", "-i", f"color=c=black:s={lw}x{lh}:r={fps}:d={dur:.2f}",
            "-vf", vf,
            "-c:v", "libx264", "-preset", "ultrafast", "-crf", "22", "-pix_fmt", "yuv420p",
            "-movflags", "+faststart", str(dest),
        ],
        check=False,
    )
    if res.returncode == 0 and dest.exists() and dest.stat().st_size > 0:
        return True

    fallback = run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi",
            "-i", f"color=c=#{bg_hex.lstrip('#')}:s={bw}x{bh}:r={fps}:d={dur:.2f}",
            "-vf", "noise=alls=8:allf=t+u,gblur=sigma=5,format=yuv420p",
            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
            "-movflags", "+faststart", str(dest),
        ],
        check=False,
    )
    return fallback.returncode == 0 and dest.exists()


# ---------------------------------------------------------------------------
# PURE-PYTHON + FFMPEG MOOD-MATCHED MUSICAL SCORE & SFX ENGINE
# ---------------------------------------------------------------------------
def _midi_to_hz(midi: int) -> float:
    return 440.0 * (2.0 ** ((midi - 69) / 12.0))


def _render_note_mono(freq_hz: float, dur_sec: float, timbre: str, amp: float, sr: int = 44100) -> list[float]:
    n = max(1, int(round(dur_sec * sr)))
    out = [0.0] * n
    two_pi = 2.0 * math.pi
    inv_sr = 1.0 / sr

    if timbre == "pad":
        atk = max(0.05, dur_sec * 0.24)
        rel = max(0.08, dur_sec * 0.28)
        w1 = two_pi * freq_hz
        w2 = two_pi * (freq_hz * 1.0035)
        w3 = two_pi * (freq_hz * 2.0)
        for i in range(n):
            t = i * inv_sr
            env = 1.0
            if t < atk:
                env = t / atk
            elif t > dur_sec - rel:
                env = max(0.0, (dur_sec - t) / rel)
            val = 0.62 * math.sin(w1 * t) + 0.28 * math.sin(w2 * t) + 0.12 * math.sin(w3 * t)
            out[i] = val * env * amp
    elif timbre == "rhodes":
        atk = 0.014
        w1 = two_pi * freq_hz
        w2 = two_pi * (freq_hz * 2.0)
        w3 = two_pi * (freq_hz * 3.0)
        for i in range(n):
            t = i * inv_sr
            env = (t / atk if t < atk else 1.0) * math.exp(-2.6 * t)
            bell = 0.22 * math.exp(-9.5 * t) * math.sin(w3 * t)
            val = 0.72 * math.sin(w1 * t) + 0.18 * math.sin(w2 * t) + bell
            out[i] = val * env * amp
    elif timbre == "pluck":
        atk = 0.005
        w1 = two_pi * freq_hz
        w2 = two_pi * (freq_hz * 2.0)
        w3 = two_pi * (freq_hz * 3.0)
        for i in range(n):
            t = i * inv_sr
            env = (t / atk if t < atk else 1.0) * math.exp(-8.2 * t)
            val = 0.74 * math.sin(w1 * t) + 0.20 * math.sin(w2 * t) + 0.06 * math.sin(w3 * t)
            out[i] = val * env * amp
    elif timbre == "sub":
        atk = 0.010
        w1 = two_pi * freq_hz
        w2 = two_pi * (freq_hz * 2.0)
        for i in range(n):
            t = i * inv_sr
            env = (t / atk if t < atk else 1.0) * math.exp(-3.1 * t)
            out[i] = (0.82 * math.sin(w1 * t) + 0.18 * math.sin(w2 * t)) * env * amp
    elif timbre == "kick":
        phase = 0.0
        for i in range(n):
            t = i * inv_sr
            f_inst = 42.0 + 76.0 * math.exp(-24.0 * t)
            phase += two_pi * f_inst * inv_sr
            env = (t / 0.003 if t < 0.003 else 1.0) * math.exp(-12.5 * t)
            out[i] = math.sin(phase) * env * amp
    elif timbre == "boom":
        phase = 0.0
        for i in range(n):
            t = i * inv_sr
            f_inst = 36.0 + 44.0 * math.exp(-7.5 * t)
            phase += two_pi * f_inst * inv_sr
            env = (t / 0.008 if t < 0.008 else 1.0) * math.exp(-3.8 * t)
            out[i] = math.sin(phase) * env * amp
    elif timbre == "hat":
        rng = random.Random(int(freq_hz * 100) + 17)
        prev = 0.0
        for i in range(n):
            t = i * inv_sr
            white = rng.uniform(-1.0, 1.0)
            hp = white - 0.85 * prev
            prev = white
            env = math.exp(-52.0 * t)
            out[i] = hp * env * amp
    return out


def _mix_mono_into_stereo(
    left: list[float],
    right: list[float],
    buf: list[float],
    start_sample: int,
    pan: float = 0.0,
) -> None:
    total = len(left)
    if start_sample >= total or not buf:
        return
    # Constant-power pan (-1..1)
    angle = (max(-1.0, min(1.0, pan)) + 1.0) * (math.pi * 0.25)
    gl = math.cos(angle)
    gr = math.sin(angle)
    end = min(total, start_sample + len(buf))
    for i in range(max(0, start_sample), end):
        s = buf[i - start_sample]
        left[i] += s * gl
        right[i] += s * gr


def _synthesize_musical_loop_wav(
    dest_wav: Path,
    mood_archetype: str,
    bpm: int,
    energy: str,
    sr: int = 44100,
) -> bool:
    """Synthesize a seamless 4-bar studio stereo musical loop tailored to the mood archetype."""
    try:
        safe_bpm = max(70, min(144, int(bpm)))
        beat_sec = 60.0 / safe_bpm
        bar_sec = 4.0 * beat_sec
        loop_sec = 4.0 * bar_sec
        total_samples = int(round(loop_sec * sr))
        left = [0.0] * total_samples
        right = [0.0] * total_samples

        # Curated 4-bar chord palettes: (bass_midi, pad_midis, arp_midis)
        progressions: dict[str, list[tuple[int, list[int], list[int]]]] = {
            "upbeat_commercial": [
                (41, [53, 57, 60, 64], [65, 69, 72, 76]),
                (43, [55, 59, 62, 64], [67, 71, 74, 76]),
                (40, [52, 55, 59, 62], [64, 67, 71, 74]),
                (45, [57, 60, 64, 67], [69, 72, 76, 79]),
            ],
            "high_energy_pulse": [
                (40, [52, 55, 59, 64], [64, 67, 71, 76]),
                (36, [48, 52, 55, 59], [64, 67, 72, 76]),
                (38, [50, 54, 57, 62], [62, 66, 69, 74]),
                (35, [47, 50, 54, 57], [62, 66, 71, 74]),
            ],
            "warm_acoustic_organic": [
                (48, [60, 64, 67, 74], [64, 67, 72, 74]),
                (45, [57, 60, 64, 71], [60, 64, 69, 71]),
                (41, [53, 57, 60, 67], [57, 60, 65, 67]),
                (43, [55, 59, 62, 64], [59, 62, 67, 71]),
            ],
            "editorial_corporate_tech": [
                (38, [50, 54, 57, 61], [62, 66, 69, 73]),
                (37, [49, 52, 57, 64], [64, 69, 73, 76]),
                (35, [47, 50, 54, 57], [62, 66, 69, 74]),
                (43, [55, 59, 62, 66], [67, 71, 74, 78]),
            ],
            "cinematic_documentary": [
                (38, [50, 53, 57, 64], [62, 65, 69, 76]),
                (34, [46, 50, 53, 57], [62, 65, 70, 74]),
                (41, [53, 57, 60, 64], [60, 64, 65, 69]),
                (36, [48, 55, 60, 64], [60, 64, 67, 72]),
            ],
            "dark_minimal_tension": [
                (45, [57, 60, 64, 71], [69, 71, 72, 76]),
                (41, [53, 57, 60, 71], [65, 69, 71, 76]),
                (38, [50, 53, 57, 64], [62, 64, 65, 69]),
                (40, [52, 57, 59, 64], [64, 69, 71, 76]),
            ],
        }
        prog = progressions.get(mood_archetype, progressions["editorial_corporate_tech"])
        energy_gain = 1.15 if energy == "high" else (0.82 if energy == "low" else 1.0)

        # Pre-render single drum hits once for super-fast bar placement
        kick_buf = _render_note_mono(55.0, 0.22, "kick", 0.34 * energy_gain, sr)
        hat_buf = _render_note_mono(800.0, 0.055, "hat", 0.09 * energy_gain, sr)
        boom_buf = _render_note_mono(48.0, 0.75, "boom", 0.30 * energy_gain, sr)

        for bar_idx, (bass_m, pad_ms, arp_ms) in enumerate(prog):
            bar_start_sec = bar_idx * bar_sec
            bar_start_samp = int(round(bar_start_sec * sr))

            # 1. Warm chord pad or felt Rhodes chord layer
            pad_timbre = "rhodes" if mood_archetype in {"warm_acoustic_organic", "upbeat_commercial"} else "pad"
            pad_amp = (0.14 if pad_timbre == "rhodes" else 0.11) * energy_gain
            for n_idx, midi in enumerate(pad_ms):
                pan = -0.35 + 0.70 * (n_idx / max(1, len(pad_ms) - 1))
                p_buf = _render_note_mono(_midi_to_hz(midi), bar_sec * 0.96, pad_timbre, pad_amp, sr)
                _mix_mono_into_stereo(left, right, p_buf, bar_start_samp, pan=pan)

            # 2. Bassline movement
            if mood_archetype in {"high_energy_pulse", "dark_minimal_tension"}:
                # Driving 8th-note bass pulse
                for step in range(8):
                    st_samp = int(round((bar_start_sec + step * (beat_sec * 0.5)) * sr))
                    b_buf = _render_note_mono(_midi_to_hz(bass_m), beat_sec * 0.48, "sub", 0.24 * energy_gain, sr)
                    _mix_mono_into_stereo(left, right, b_buf, st_samp, pan=0.0)
            elif mood_archetype == "upbeat_commercial":
                for beat_offset, amp_mul in [(0.0, 0.22), (1.5, 0.16), (2.0, 0.20), (3.5, 0.15)]:
                    st_samp = int(round((bar_start_sec + beat_offset * beat_sec) * sr))
                    b_buf = _render_note_mono(_midi_to_hz(bass_m), beat_sec * 0.9, "sub", amp_mul * energy_gain, sr)
                    _mix_mono_into_stereo(left, right, b_buf, st_samp, pan=0.0)
            else:
                b_buf = _render_note_mono(_midi_to_hz(bass_m), bar_sec * 0.92, "sub", 0.22 * energy_gain, sr)
                _mix_mono_into_stereo(left, right, b_buf, bar_start_samp, pan=0.0)

            # 3. Melodic pluck / marimba / piano arpeggio
            arp_pattern = [0, 1, 2, 3, 2, 1, 3, 2]
            if mood_archetype in {"upbeat_commercial", "editorial_corporate_tech", "high_energy_pulse"}:
                for step in range(8):
                    note_midi = arp_ms[arp_pattern[step] % len(arp_ms)]
                    st_samp = int(round((bar_start_sec + step * (beat_sec * 0.5)) * sr))
                    pan = -0.25 if step % 2 == 0 else 0.25
                    a_buf = _render_note_mono(_midi_to_hz(note_midi), 0.42, "pluck", 0.13 * energy_gain, sr)
                    _mix_mono_into_stereo(left, right, a_buf, st_samp, pan=pan)
            elif mood_archetype == "warm_acoustic_organic":
                for step in range(4):
                    note_midi = arp_ms[step % len(arp_ms)]
                    st_samp = int(round((bar_start_sec + step * beat_sec + beat_sec * 0.5) * sr))
                    pan = -0.20 if step % 2 == 0 else 0.20
                    a_buf = _render_note_mono(_midi_to_hz(note_midi), 0.75, "rhodes", 0.12 * energy_gain, sr)
                    _mix_mono_into_stereo(left, right, a_buf, st_samp, pan=pan)
            elif mood_archetype == "cinematic_documentary":
                for step in (0, 2):
                    note_midi = arp_ms[(step + bar_idx) % len(arp_ms)]
                    st_samp = int(round((bar_start_sec + step * beat_sec) * sr))
                    a_buf = _render_note_mono(_midi_to_hz(note_midi), 1.35, "rhodes", 0.11 * energy_gain, sr)
                    _mix_mono_into_stereo(left, right, a_buf, st_samp, pan=0.18 if step == 0 else -0.18)

            # 4. Rhythm / Percussion groove tailored to mood
            if mood_archetype == "high_energy_pulse":
                for b in range(4):
                    _mix_mono_into_stereo(left, right, kick_buf, int(round((bar_start_sec + b * beat_sec) * sr)), pan=0.0)
                    _mix_mono_into_stereo(left, right, hat_buf, int(round((bar_start_sec + (b + 0.5) * beat_sec) * sr)), pan=0.15)
            elif mood_archetype == "upbeat_commercial":
                for b in range(4):
                    _mix_mono_into_stereo(left, right, kick_buf, int(round((bar_start_sec + b * beat_sec) * sr)), pan=0.0)
                for step in range(16):
                    if step % 2 == 1:
                        _mix_mono_into_stereo(
                            left, right, hat_buf,
                            int(round((bar_start_sec + step * (beat_sec * 0.25)) * sr)),
                            pan=-0.12 if step % 4 == 1 else 0.12,
                        )
            elif mood_archetype == "editorial_corporate_tech":
                for b in (0, 2):
                    _mix_mono_into_stereo(left, right, kick_buf, int(round((bar_start_sec + b * beat_sec) * sr)), pan=0.0)
                for b in range(4):
                    _mix_mono_into_stereo(left, right, hat_buf, int(round((bar_start_sec + (b + 0.5) * beat_sec) * sr)), pan=0.18)
            elif mood_archetype == "cinematic_documentary" and bar_idx in (0, 2):
                _mix_mono_into_stereo(left, right, boom_buf, bar_start_samp, pan=0.0)
            elif mood_archetype == "dark_minimal_tension":
                for b in range(4):
                    _mix_mono_into_stereo(left, right, hat_buf, int(round((bar_start_sec + b * beat_sec) * sr)), pan=-0.15 if b % 2 == 0 else 0.15)

        # Seamless 40ms circular loop crossfade + soft saturation
        xfade = min(total_samples // 10, int(0.04 * sr))
        for i in range(xfade):
            w = i / max(1, xfade)
            tail_idx = total_samples - xfade + i
            l_blend = left[i] * w + left[tail_idx] * (1.0 - w)
            r_blend = right[i] * w + right[tail_idx] * (1.0 - w)
            left[i] = l_blend
            right[i] = r_blend

        peak = max(0.01, max(max(abs(x) for x in left), max(abs(x) for x in right)))
        norm_gain = 0.86 / peak
        pcm = array("h")
        for l_val, r_val in zip(left, right):
            ls = math.tanh(l_val * norm_gain)
            rs = math.tanh(r_val * norm_gain)
            pcm.append(max(-32767, min(32767, int(ls * 31000.0))))
            pcm.append(max(-32767, min(32767, int(rs * 31000.0))))

        dest_wav.parent.mkdir(parents=True, exist_ok=True)
        with wave.open(str(dest_wav), "wb") as wf:
            wf.setnchannels(2)
            wf.setsampwidth(2)
            wf.setframerate(sr)
            wf.writeframes(pcm.tobytes())
        return dest_wav.exists() and dest_wav.stat().st_size > 1000
    except Exception as exc:
        print(f"[forge_agent] Musical loop synthesis warning: {exc}", file=sys.stderr)
        return False


def _write_stereo_wav(dest: Path, left: list[float], right: list[float], sr: int = 44100) -> None:
    peak = max(0.01, max(max((abs(x) for x in left), default=0.01), max((abs(x) for x in right), default=0.01)))
    gain = 0.90 / peak
    pcm = array("h")
    for l_val, r_val in zip(left, right):
        pcm.append(max(-32767, min(32767, int(math.tanh(l_val * gain) * 31000.0))))
        pcm.append(max(-32767, min(32767, int(math.tanh(r_val * gain) * 31000.0))))
    dest.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(dest), "wb") as wf:
        wf.setnchannels(2)
        wf.setsampwidth(2)
        wf.setframerate(sr)
        wf.writeframes(pcm.tobytes())


def _synthesize_bgm_and_sfx(
    total_sec: float,
    bgm_mood: str,
    audio_direction: dict[str, Any] | None = None,
    mood: str = "",
) -> None:
    """Synthesize mood-adaptive harmonic synth chord BGM + frame-accurate SFX library."""
    bgm_dur = max(10.0, total_sec + 1.8)
    bgm_loop_wav = PUBLIC_DIR / "bgm_loop.wav"
    bgm_raw = PUBLIC_DIR / "bgm_raw.mp3"
    bgm_mp3 = PUBLIC_DIR / "bgm.mp3"

    ad = audio_direction or {}
    mood_archetype = str(ad.get("mood_archetype") or "").strip().lower()
    canonical_mood = _resolve_canonical_mood(mood or str(ad.get("mood") or ""), mood_archetype or bgm_mood)
    if mood_archetype not in ALLOWED_MOOD_ARCHETYPES:
        mood_map_back = {
            "cinematic_ambient": "cinematic_documentary",
            "energetic_pulse": "high_energy_pulse",
            "tech_minimal": "editorial_corporate_tech",
            "dramatic_tension": "dark_minimal_tension",
        }
        mood_archetype = mood_map_back.get(canonical_mood, "editorial_corporate_tech")

    bpm = int(ad.get("bpm") or (124 if canonical_mood == "energetic_pulse" else 108 if canonical_mood == "tech_minimal" else 88))
    energy = str(ad.get("energy") or ("high" if canonical_mood == "energetic_pulse" else "medium"))
    cutoff = 2600 if canonical_mood == "energetic_pulse" else (1900 if canonical_mood == "tech_minimal" else 1400)
    fade_out_st = max(1.0, bgm_dur - 1.4)

    loop_ok = _synthesize_musical_loop_wav(bgm_loop_wav, mood_archetype, bpm, energy)
    if loop_ok:
        res_bgm = run_cmd(
            [
                "ffmpeg", "-y",
                "-stream_loop", "-1", "-i", str(bgm_loop_wav),
                "-t", f"{bgm_dur:.2f}",
                "-af", f"lowpass=f={cutoff},aecho=0.8:0.86:55|115:0.25|0.14,afade=t=in:ss=0:d=0.6,afade=t=out:st={fade_out_st:.2f}:d=1.3,volume=0.52",
                "-c:a", "libmp3lame", "-q:a", "3", str(bgm_raw),
            ],
            check=False,
        )
        bgm_loop_wav.unlink(missing_ok=True)
        if res_bgm.returncode != 0 or not bgm_raw.exists():
            loop_ok = False

    if not loop_ok:
        bgm_loop_wav.unlink(missing_ok=True)
        chord_exprs = {
            "cinematic_ambient": (
                "0.24*sin(2*PI*146.83*t)+0.20*sin(2*PI*220.00*t)+0.16*sin(2*PI*277.18*t)"
                "+0.12*sin(2*PI*329.63*t)*(0.6+0.4*sin(2*PI*0.25*t))"
            ),
            "energetic_pulse": (
                "(0.65+0.35*sin(2*PI*2.2*t))*(0.26*sin(2*PI*164.81*t)+0.20*sin(2*PI*246.94*t)"
                "+0.16*sin(2*PI*329.63*t)+0.10*sin(2*PI*493.88*t))"
            ),
            "tech_minimal": (
                "0.22*sin(2*PI*110.00*t)+0.18*sin(2*PI*220.00*t)+0.16*sin(2*PI*277.18*t)"
                "+0.14*sin(2*PI*329.63*t)*(0.55+0.45*cos(2*PI*0.5*t))"
            ),
            "dramatic_tension": (
                "0.28*sin(2*PI*65.41*t)+0.22*sin(2*PI*130.81*t)+0.18*sin(2*PI*155.56*t)"
                "+0.14*sin(2*PI*196.00*t)*(0.5+0.5*sin(2*PI*0.4*t))"
            ),
        }
        left_expr = chord_exprs.get(canonical_mood, chord_exprs["cinematic_ambient"])
        run_cmd(
            [
                "ffmpeg", "-y",
                "-f", "lavfi", "-i", f"aevalsrc={left_expr}|{left_expr}:s=44100:d={bgm_dur:.2f}",
                "-af", f"lowpass=f={cutoff},aecho=0.8:0.85:60|120:0.25|0.15,afade=t=in:ss=0:d=0.7,afade=t=out:st={fade_out_st:.2f}:d=1.3,volume=0.45",
                "-c:a", "libmp3lame", "-q:a", "3", str(bgm_raw),
            ],
            check=False,
        )

    if bgm_raw.exists():
        shutil.copy2(bgm_raw, bgm_mp3)

    # Full 8-cue Sample-Accurate SFX WAV Library
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi", "-i", "anoisesrc=d=0.50:c=pink:r=44100",
            "-af", "bandpass=f=950:width_type=h:w=800,afade=t=in:ss=0:d=0.14,afade=t=out:st=0.20:d=0.30,aecho=0.7:0.75:35:0.25,volume=0.88",
            "-c:a", "pcm_s16le", str(PUBLIC_DIR / "sfx_whoosh.wav"),
        ],
        check=False,
    )
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi",
            "-i", "aevalsrc=0.85*exp(-2.8*t)*sin(2*PI*(38*t+17*(1-exp(-6*t)))):s=44100:c=stereo:d=0.90",
            "-af", "lowpass=f=220,afade=t=in:ss=0:d=0.015,afade=t=out:st=0.55:d=0.35,volume=0.92",
            "-c:a", "pcm_s16le", str(PUBLIC_DIR / "sfx_bass_drop.wav"),
        ],
        check=False,
    )
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi",
            "-i", "aevalsrc=0.85*exp(-28*t)*sin(2*PI*(190*t+15*(1-exp(-24*t)))):s=44100:c=stereo:d=0.20",
            "-af", "highpass=f=80,afade=t=out:st=0.10:d=0.10,volume=0.82",
            "-c:a", "pcm_s16le", str(PUBLIC_DIR / "sfx_pop.wav"),
        ],
        check=False,
    )
    run_cmd(
        [
            "ffmpeg", "-y", "-f", "lavfi", "-i", "anoisesrc=d=0.80:c=pink:r=44100",
            "-af", "bandpass=f=1400:width_type=h:w=900,afade=t=in:ss=0:d=0.65,afade=t=out:st=0.68:d=0.12,volume=0.72",
            "-c:a", "pcm_s16le", str(PUBLIC_DIR / "sfx_riser.wav"),
        ],
        check=False,
    )

    # Pure Python crystal chime, tactile shutter, precision tick & cinematic impact
    sr = 44100
    chime_l = [0.0] * int(0.85 * sr)
    chime_r = [0.0] * int(0.85 * sr)
    for idx_n, m in enumerate((72, 76, 79, 83)):
        buf = _render_note_mono(_midi_to_hz(m), 0.72, "rhodes", 0.25, sr)
        _mix_mono_into_stereo(chime_l, chime_r, buf, int(idx_n * 0.032 * sr), pan=-0.3 + 0.2 * idx_n)
    _write_stereo_wav(PUBLIC_DIR / "sfx_chime.wav", chime_l, chime_r, sr)

    shut_l = [0.0] * int(0.18 * sr)
    shut_r = [0.0] * int(0.18 * sr)
    _mix_mono_into_stereo(shut_l, shut_r, _render_note_mono(900.0, 0.04, "hat", 0.45, sr), 0, pan=-0.1)
    _mix_mono_into_stereo(shut_l, shut_r, _render_note_mono(1100.0, 0.05, "hat", 0.35, sr), int(0.055 * sr), pan=0.1)
    _write_stereo_wav(PUBLIC_DIR / "sfx_shutter.wav", shut_l, shut_r, sr)

    tick_l = [0.0] * int(0.12 * sr)
    tick_r = [0.0] * int(0.12 * sr)
    _mix_mono_into_stereo(tick_l, tick_r, _render_note_mono(1320.0, 0.09, "pluck", 0.5, sr), 0, pan=0.0)
    _write_stereo_wav(PUBLIC_DIR / "sfx_tick.wav", tick_l, tick_r, sr)

    imp_l = [0.0] * int(0.85 * sr)
    imp_r = [0.0] * int(0.85 * sr)
    _mix_mono_into_stereo(imp_l, imp_r, _render_note_mono(52.0, 0.80, "boom", 0.65, sr), 0, pan=0.0)
    _mix_mono_into_stereo(imp_l, imp_r, _render_note_mono(400.0, 0.09, "hat", 0.25, sr), 0, pan=0.0)
    _write_stereo_wav(PUBLIC_DIR / "sfx_impact.wav", imp_l, imp_r, sr)


def _extract_footage_voiceover_and_transcript(
    staged_src: Path,
    vo_mp3: Path,
    topic: str,
) -> tuple[bool, str, list[dict[str, Any]]]:
    """For footage mode with spoken clips: rough-cut audio to voiceover.mp3 and transcribe via Gemini."""
    roughcut_dir = PUBLIC_DIR / "roughcut"
    roughcut_dir.mkdir(parents=True, exist_ok=True)
    cut_clip = roughcut_dir / f"{staged_src.stem}_cut.mp4"

    info = ffprobe_json(staged_src)
    has_audio = any(s.get("codec_type") == "audio" for s in info.get("streams", []))
    if not has_audio:
        return False, "", []

    res_cut = run_cmd(
        [
            "ffmpeg", "-y", "-i", str(staged_src),
            "-af", "silenceremove=start_periods=1:stop_periods=-1:stop_duration=0.45:stop_threshold=-38dB,loudnorm=I=-16:TP=-1.5:LRA=11",
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "192k", str(cut_clip),
        ],
        check=False,
    )
    src_for_audio = cut_clip if (res_cut.returncode == 0 and cut_clip.exists()) else staged_src
    res_vo = run_cmd(
        [
            "ffmpeg", "-y", "-i", str(src_for_audio),
            "-vn", "-af", "highpass=f=75,loudnorm=I=-16:TP=-1.5:LRA=11",
            "-c:a", "libmp3lame", "-q:a", "2", str(vo_mp3),
        ],
        check=False,
    )
    if res_vo.returncode != 0 or not vo_mp3.exists() or vo_mp3.stat().st_size < 1500:
        return False, "", []

    if not os.environ.get("GEMINI_API_KEY", "").strip():
        return False, "", []

    audio_parts = encode_media_inline_parts([vo_mp3])
    if not audio_parts:
        return False, "", []

    dur = probe_duration_sec(vo_mp3, default=15.0)
    trans_prompt = f"""
Transcribe all spoken words in this audio clip accurately with word-level timestamps (`startSec`, `endSec`) across its {dur:.2f}s duration.
Context topic: {topic}

Return STRICT JSON:
{{
  "has_speech": true,
  "transcript": "Full clean spoken prose...",
  "words": [
    {{"word": "First", "startSec": 0.08, "endSec": 0.35}}
  ]
}}
If the audio has no clear human speech (only background noise or music), return {{"has_speech": false, "transcript": "", "words": []}}.
"""
    try:
        raw = call_gemini(trans_prompt, media_parts=audio_parts, response_mime="application/json", temperature=0.1)
        parsed = _extract_json_object(raw)
        if not parsed or not parsed.get("has_speech"):
            return False, "", []
        transcript = _sanitize_narration(str(parsed.get("transcript") or ""), topic, allow_short=True)
        raw_words = parsed.get("words") if isinstance(parsed.get("words"), list) else []
        if len(transcript.split()) < 3:
            return False, "", []
        return True, transcript, raw_words
    except Exception as exc:
        print(f"[forge_agent] Footage speech transcription fallback to TTS: {exc}", file=sys.stderr)
        return False, "", []


def stage_assets() -> None:
    PUBLIC_DIR.mkdir(parents=True, exist_ok=True)
    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    brand_kit = load_json(ENGINE_DIR / "brand" / "brand_kit.json", {})
    storyboard = load_json(OUT_DIR / "storyboard.json") or load_json(SRC_DIR / "storyboard.json") or {}

    has_brand_logo = _extract_brand_logo(brand_kit)
    storyboard["has_brand_logo"] = has_brand_logo

    topic = _resolve_job_prompt(job_spec)
    script = str(storyboard.get("clean_narration") or storyboard.get("narration_script") or "")
    if not script.strip():
        script = _sanitize_narration("", topic)

    voice = str(job_spec.get("voice") or "en-US-AndrewNeural")
    duration_sec = float(_resolve_job_duration(job_spec))
    width = int(job_spec.get("width") or os.environ.get("FORGE_WIDTH") or 1080)
    height = int(job_spec.get("height") or os.environ.get("FORGE_HEIGHT") or 1920)
    fps = int(job_spec.get("fps") or os.environ.get("FORGE_FPS") or 30)
    mode = str(job_spec.get("mode") or os.environ.get("FORGE_RENDER_MODE") or "autonomous")

    cd = storyboard.get("creative_direction") if isinstance(storyboard.get("creative_direction"), dict) else {}
    vd = cd.get("voice_direction") if isinstance(cd.get("voice_direction"), dict) else {}
    speaking_rate = str(vd.get("speaking_rate") or "+0%").strip()
    if not re.fullmatch(r"[+-]\d{1,2}%", speaking_rate):
        speaking_rate = "+0%"

    vo_mp3 = PUBLIC_DIR / "voiceover.mp3"
    raw_events: list[dict[str, Any]] = []
    used_footage_speech = False

    if mode == "footage" and any(bool(s.get("use_clip_audio")) for s in storyboard.get("scenes", [])):
        primary_staged_rel = next(
            (str(s.get("staged_clip") or "").strip() for s in storyboard.get("scenes", []) if s.get("staged_clip")),
            "",
        )
        if primary_staged_rel:
            staged_src = PUBLIC_DIR / primary_staged_rel.lstrip("/")
            if staged_src.exists() and staged_src.suffix.lower() in {".mp4", ".mov", ".mkv", ".webm"}:
                used_footage_speech, footage_script, raw_events = _extract_footage_voiceover_and_transcript(
                    staged_src, vo_mp3, topic
                )
                if used_footage_speech and footage_script:
                    script = footage_script
                    storyboard["clean_narration"] = script
                    beats = _split_text_across_scenes(script, len(storyboard.get("scenes", [])))
                    for sc, b in zip(storyboard.get("scenes", []), beats):
                        sc["narration_beat"] = b

    eleven_key = os.environ.get("ELEVENLABS_API_KEY", "").strip()
    if not used_footage_speech and voice.startswith("eleven:") and eleven_key:
        try:
            voice_id = voice.split(":", 1)[1]
            raw_events = _generate_elevenlabs_tts(script, voice_id, eleven_key, vo_mp3)
        except Exception as exc:
            print(f"[forge_agent] ElevenLabs fallback to edge-tts: {exc}")

    if not used_footage_speech and not raw_events:
        candidate_voices = [voice] if not voice.startswith("eleven:") else []
        for fallback_v in ("en-US-AndrewNeural", "en-US-AvaNeural", "en-US-AriaNeural"):
            if fallback_v not in candidate_voices:
                candidate_voices.append(fallback_v)
        for edge_v in candidate_voices:
            for rate_try in ([speaking_rate, "+0%"] if speaking_rate != "+0%" else ["+0%"]):
                try:
                    raw_events = asyncio.run(_generate_edge_tts(script, edge_v, vo_mp3, rate=rate_try))
                    if vo_mp3.exists() and vo_mp3.stat().st_size > 1000:
                        print(
                            f"[forge_agent] edge-tts synthesized voice='{edge_v}' (rate={rate_try}) "
                            f"with {len(raw_events)} raw boundary events.",
                            flush=True,
                        )
                        break
                except Exception as exc:
                    print(f"[forge_agent] edge-tts warning ({edge_v}, rate={rate_try}): {exc}")
            if vo_mp3.exists() and vo_mp3.stat().st_size > 1000:
                break

    if not vo_mp3.exists() or vo_mp3.stat().st_size == 0:
        est_dur = max(duration_sec, len(script.split()) / 2.45)
        run_cmd(
            [
                "ffmpeg", "-y", "-f", "lavfi", "-i", f"anullsrc=r=44100:cl=stereo:d={est_dur:.2f}",
                "-c:a", "libmp3lame", "-q:a", "4", str(vo_mp3),
            ],
            check=False,
        )

    actual_vo_dur = probe_duration_sec(vo_mp3, default=duration_sec)
    captions = _build_continuous_captions(script, raw_events, actual_vo_dur)

    save_json(PUBLIC_DIR / "captions.json", captions)
    word_ms = [
        {
            "word": c["word"],
            "startMs": int(round(c["startSec"] * 1000)),
            "endMs": int(round(c["endSec"] * 1000)),
        }
        for c in captions
    ]
    save_json(PUBLIC_DIR / "word_timestamps.json", word_ms)

    # Lock scene durations proportionally to exact voiceover audio_dur and pre-compute ceil((audio_dur + 0.8) * fps) frames
    storyboard = _align_scenes_to_captions(storyboard, captions, actual_vo_dur, duration_sec)
    total_frames = max(90, math.ceil((actual_vo_dur + 0.8) * fps))
    storyboard["audio_dur_sec"] = round(actual_vo_dur, 3)
    storyboard["total_frames"] = total_frames
    _persist_storyboard(storyboard)
    total_video_sec = sum(float(s.get("duration_sec", 4.0)) for s in storyboard.get("scenes", [])) or actual_vo_dur

    # Synthesize mood-matched BGM + 8-cue SFX library
    ad = cd.get("audio_direction") if isinstance(cd.get("audio_direction"), dict) else {}
    _synthesize_bgm_and_sfx(
        total_video_sec + 0.8,
        str(storyboard.get("bgm_mood") or "cinematic ambient"),
        ad,
        mood=str(storyboard.get("mood") or ""),
    )

    # Clean any stale scene B-roll files (both .mp4 and .jpg/.png/.webp) before generating fresh assets
    for broll_pat in ("broll_*.mp4", "broll_*.jpg", "broll_*.jpeg", "broll_*.png", "broll_*.webp"):
        for old_broll in PUBLIC_DIR.glob(broll_pat):
            old_broll.unlink(missing_ok=True)

    # Source B-roll per scene: Staged Media -> Pexels (when PEXELS_API_KEY present) -> Wikimedia Commons CC Photos (zero API key) -> Pixabay -> fal.ai -> Genre Procedural
    manifest: list[dict[str, Any]] = []
    used_pexels_video_ids: set[int] = set()
    used_pexels_photo_ids: set[int] = set()
    used_wikimedia_ids: set[int] = set()
    used_pixabay_ids: set[int] = set()
    has_pexels_key = bool(os.environ.get("PEXELS_API_KEY", "").strip())
    genre_fallback_q = str(cd.get("genre_broll_fallback") or "cinematic lifestyle motion").strip()
    broll_w, broll_h, _ = _broll_dimensions(width, height)
    image_exts = {".png", ".jpg", ".jpeg", ".webp"}

    for idx, scene in enumerate(storyboard.get("scenes", [])):
        broll_mp4_name = f"broll_{idx}.mp4"
        broll_jpg_name = f"broll_{idx}.jpg"
        broll_target = PUBLIC_DIR / broll_mp4_name
        broll_jpg_target = PUBLIC_DIR / broll_jpg_name
        active_broll_name = broll_mp4_name
        scene_dur = float(scene.get("duration_sec") or 4.0)
        motion = str(scene.get("camera_motion") or "ken-burns-in")
        staged_rel = str(scene.get("staged_clip") or "").strip()

        got_clip = False
        clip_source = "procedural"

        if staged_rel:
            staged_src = PUBLIC_DIR / staged_rel.lstrip("/")
            if staged_src.exists() and staged_src.stat().st_size > 0:
                if staged_src.suffix.lower() in image_exts:
                    got_clip = _render_image_to_ken_burns_mp4(
                        staged_src, broll_target, broll_w, broll_h, fps, scene_dur, motion
                    )
                    if got_clip:
                        clip_source = "staged_image"
                        active_broll_name = broll_mp4_name
                else:
                    rough_cand = PUBLIC_DIR / "roughcut" / f"{staged_src.stem}_cut.mp4"
                    effective_src = rough_cand if (used_footage_speech and rough_cand.exists()) else staged_src
                    clip_dur = probe_duration_sec(effective_src, default=0.0)
                    seek_sec = 0.0
                    if used_footage_speech and clip_dur > 0.5:
                        seek_sec = min(max(0.0, clip_dur - scene_dur), float(scene.get("start_sec") or 0.0))
                    elif clip_dur > scene_dur * 1.5:
                        seek_sec = min(max(0.0, clip_dur - scene_dur - 0.5), idx * scene_dur * 0.75)
                    cmd_staged = ["ffmpeg", "-y"]
                    if seek_sec > 0.2:
                        cmd_staged.extend(["-ss", f"{seek_sec:.2f}"])
                    cmd_staged.extend(
                        [
                            "-stream_loop", "-1", "-i", str(effective_src),
                            "-t", f"{max(3.0, scene_dur + 0.8):.2f}",
                            "-vf", f"scale={broll_w}:{broll_h}:force_original_aspect_ratio=increase,crop={broll_w}:{broll_h},fps={fps},format=yuv420p",
                            "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
                            "-movflags", "+faststart", str(broll_target),
                        ]
                    )
                    res = run_cmd(cmd_staged, check=False)
                    got_clip = res.returncode == 0 and broll_target.exists() and broll_target.stat().st_size > 0
                    if got_clip:
                        clip_source = "staged_video"
                        active_broll_name = broll_mp4_name

        queries = list(scene.get("broll_queries") or [])
        primary_q = str(scene.get("broll_query") or "").strip()
        if primary_q and primary_q not in queries:
            queries.insert(0, primary_q)
        if genre_fallback_q and genre_fallback_q not in queries:
            queries.append(genre_fallback_q)

        if not got_clip and has_pexels_key:
            got_clip, pex_src = _fetch_pexels_broll(
                queries, broll_target, width, height, fps, scene_dur, motion, used_pexels_video_ids, used_pexels_photo_ids
            )
            if got_clip:
                clip_source = pex_src
                active_broll_name = broll_mp4_name

        if not got_clip:
            got_clip, wiki_src = _fetch_wikimedia_commons_broll(
                queries, broll_jpg_target, width, height, used_wikimedia_ids
            )
            if got_clip:
                clip_source = wiki_src
                active_broll_name = broll_jpg_name

        if not got_clip:
            got_clip, pix_src = _fetch_pixabay_broll(
                queries, broll_target, width, height, fps, scene_dur, motion, used_pixabay_ids
            )
            if got_clip:
                clip_source = pix_src
                active_broll_name = broll_mp4_name

        if not got_clip:
            got_clip, fal_src = _fetch_fal_broll(scene, cd, broll_target, width, height, fps, scene_dur)
            if got_clip:
                clip_source = fal_src
                active_broll_name = broll_mp4_name

        if not got_clip:
            got_clip = _generate_procedural_broll(
                broll_target,
                str(scene.get("broll_style") or "aurora_silk"),
                idx,
                width,
                height,
                fps,
                scene_dur,
                brand_kit,
                cd,
            )
            if got_clip:
                clip_source = "procedural"
                active_broll_name = broll_mp4_name

        scene["broll_file"] = active_broll_name if got_clip else ""
        scene["broll_source"] = clip_source if got_clip else "none"
        sfx_cue = str(scene.get("sfx_cue") or ("bass_drop" if idx == 0 else ("whoosh" if idx % 2 == 1 else "pop"))).strip().lower()
        sfx_file = f"sfx_{sfx_cue}.wav" if (PUBLIC_DIR / f"sfx_{sfx_cue}.wav").exists() else "sfx_whoosh.wav"
        media_type = "image" if (got_clip and active_broll_name.lower().endswith((".jpg", ".jpeg", ".png", ".webp"))) else "video"
        manifest.append(
            {
                "sceneId": scene.get("id", f"scene_{idx + 1}"),
                "clipPath": active_broll_name if got_clip else "",
                "sfxPath": sfx_file,
                "source": clip_source if got_clip else "none",
                "mediaType": media_type,
                "brollFocus": "hero_fullscreen" if clip_source == "wikimedia_photo" and scene.get("broll_focus") != "split_frame" else str(scene.get("broll_focus") or "textured_backdrop"),
            }
        )

    storyboard["has_voiceover"] = (PUBLIC_DIR / "voiceover.mp3").exists()
    storyboard["has_bgm"] = (PUBLIC_DIR / "bgm.mp3").exists()
    _persist_storyboard(storyboard)
    save_json(PUBLIC_DIR / "assets_manifest.json", manifest)
    src_counts = {m["source"] for m in manifest}
    print(
        f"[forge_agent] Assets stage complete: vo={actual_vo_dur:.2f}s, "
        f"{len(captions)} continuous captions, {len(manifest)} B-roll clips (sources={sorted(src_counts)}), mood BGM+SFX ready.",
        flush=True,
    )


# ---------------------------------------------------------------------------
# STAGE 3: FFMPEG ROUGH-CUT, LOUDNORM & SIDECHAIN BGM DUCKING
# ---------------------------------------------------------------------------
def stage_ffmpeg_cut() -> None:
    staging_dir = PUBLIC_DIR / "staging"
    roughcut_dir = PUBLIC_DIR / "roughcut"
    roughcut_dir.mkdir(parents=True, exist_ok=True)
    pipeline_spec = load_json(ENGINE_DIR / "ffmpeg" / "pipeline.json", {}) or {}

    if staging_dir.exists():
        grade = pipeline_spec.get("colorGrade") if isinstance(pipeline_spec.get("colorGrade"), dict) else {}
        brightness = float(grade.get("brightness", 0.0) or 0.0)
        contrast = float(grade.get("contrast", 1.04) or 1.04)
        saturation = float(grade.get("saturation", 1.08) or 1.08)
        vignette = bool(grade.get("vignette", False))
        vf_parts = [f"eq=brightness={brightness:.2f}:contrast={contrast:.2f}:saturation={saturation:.2f}"]
        if vignette:
            vf_parts.append("vignette=angle=PI/5")
        vf_chain = ",".join(vf_parts)

        for clip in sorted(staging_dir.glob("*")):
            if clip.suffix.lower() in {".mp4", ".mov", ".mkv", ".webm"}:
                out_clip = roughcut_dir / f"{clip.stem}_cut.mp4"
                res = run_cmd(
                    [
                        "ffmpeg", "-y", "-i", str(clip),
                        "-vf", vf_chain,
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

    if vo_mp3.exists():
        vo_norm = PUBLIC_DIR / "voiceover_norm.mp3"
        res_vo = run_cmd(
            [
                "ffmpeg", "-y", "-i", str(vo_mp3),
                "-af", "highpass=f=75,loudnorm=I=-16:TP=-1.5:LRA=11",
                "-c:a", "libmp3lame", "-q:a", "2", str(vo_norm),
            ],
            check=False,
        )
        if res_vo.returncode == 0 and vo_norm.exists() and vo_norm.stat().st_size > 0:
            shutil.move(str(vo_norm), str(vo_mp3))
        else:
            vo_norm.unlink(missing_ok=True)

    if vo_mp3.exists() and bgm_raw.exists():
        bgm_dur = probe_duration_sec(bgm_raw, default=0.0)
        duck_filter = (
            f"[0:a]apad=whole_dur={bgm_dur:.2f}[vo_pad];"
            "[1:a]volume=0.45[bgm_lvl];"
            "[bgm_lvl][vo_pad]sidechaincompress=threshold=0.025:ratio=6:attack=30:release=320:makeup=1[bgm_ducked]"
            if bgm_dur > 0.5
            else "[1:a]volume=0.45[bgm_lvl];"
                 "[bgm_lvl][0:a]sidechaincompress=threshold=0.025:ratio=6:attack=30:release=320:makeup=1[bgm_ducked]"
        )
        res_duck = run_cmd(
            [
                "ffmpeg", "-y",
                "-i", str(vo_mp3),
                "-i", str(bgm_raw),
                "-filter_complex",
                duck_filter,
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
# STAGE 4: STAGE B — UNIVERSAL GENRE-TAILORED REMOTION TSX CODEGEN + COMPILE LOOP
# ---------------------------------------------------------------------------
def _verify_tsc() -> tuple[bool, str]:
    res = run_cmd(["npx", "tsc", "--noEmit"], cwd=ENGINE_DIR, check=False)
    output = (res.stdout + "\n" + res.stderr).strip()
    return res.returncode == 0, output


def _validate_generated_tsx(
    root_tsx: str,
    main_tsx: str,
    composition_id: str,
    require_img_support: bool = False,
) -> tuple[bool, str]:
    if "RemotionRoot" not in root_tsx:
        return False, "Missing RemotionRoot in Root.tsx"
    if f'id="{composition_id}"' not in root_tsx and f"id='{composition_id}'" not in root_tsx:
        return False, f"Missing <Composition id=\"{composition_id}\" /> in Root.tsx"
    if "export const MainVideo" not in main_tsx:
        return False, "Missing export const MainVideo in MainVideo.tsx"
    if "from 'remotion'" not in main_tsx and 'from "remotion"' not in main_tsx:
        return False, "Missing remotion import in MainVideo.tsx"
    if "Math.random(" in main_tsx:
        return False, "Non-deterministic Math.random() forbidden in Remotion; use random('seed')"
    if re.search(r"""from\s+['"](?:node:)?(?:fs|path|child_process|os|crypto|@remotion/)""", main_tsx):
        return False, "Forbidden Node or uninstalled @remotion/* import found in MainVideo.tsx"
    if "KineticCaptions" not in main_tsx:
        return False, "Missing KineticCaptions component definition in MainVideo.tsx"
    mv_tail = main_tsx.split("export const MainVideo", 1)[-1]
    kc_pos = mv_tail.find("<KineticCaptions")
    if kc_pos < 0:
        return False, "Missing <KineticCaptions captions={captions} /> inside MainVideo render tree"
    before_kc = re.sub(r"//.*?$|/\*[\s\S]*?\*/", "", mv_tail[:kc_pos], flags=re.MULTILINE)
    if len(re.findall(r"<Sequence\b", before_kc)) > len(re.findall(r"</Sequence>", before_kc)):
        return False, "<KineticCaptions captions={captions} /> MUST be mounted in the root <AbsoluteFill> OUTSIDE all <Sequence> blocks"
    if "#FF5500" not in main_tsx.upper():
        return False, "KineticCaptions must highlight the active word with an electric-orange #FF5500 pill"
    if require_img_support and ("<Img" not in main_tsx):
        return False, "Workspace contains image B-roll (broll_*.jpg); MainVideo.tsx must render images with <Img src={staticFile(clipPath)} />"
    return True, ""


_TSX_STATIC_GUIDELINES = """
=== STRICT TYPESCRIPT & REMOTION v4 RULES ===
- TypeScript `"strict": true` is enabled! Define explicit interfaces for ALL JSON imports (`storyboardRaw`, `captionsRaw`, `manifestRaw`) and cast via `as unknown as StoryboardData`, `as unknown as CaptionWord[]`, `as unknown as ManifestEntry[]` so `tsc --noEmit` never throws TS2352 errors. Explicitly type EVERY component prop and `.map((item: ..., idx: number) => ...)` callback parameter (ZERO implicit `any`).
- Use ONLY standard React (`import React from 'react'`) and standard Remotion v4 APIs imported from `'remotion'`:
  `AbsoluteFill`, `Audio`, `OffthreadVideo`, `Sequence`, `Series`, `Img`, `Easing`, `interpolate`, `random`, `spring`, `staticFile`, `useCurrentFrame`, `useVideoConfig`.
- NEVER import Node modules (`fs`, `path`), NEVER call `Math.random()`, and NEVER import `@remotion/transitions`, `@remotion/shapes`, or `@remotion/google-fonts`.
- NEVER use `<canvas>` inside `useEffect` (Remotion headless seeks yield blank frames on async canvas). Instead, dynamically author rich **deterministic declarative `<svg>` + HTML/CSS animations** driven directly by `useCurrentFrame()`, `spring()`, `interpolate()`, and `Easing`.
- CRITICAL `interpolate()` SAFETY: Every `inputRange` passed to `interpolate(val, inputRange, outputRange, ...)` MUST be strictly monotonically increasing (never let two stops be equal — guard with `Math.max(a + 1, b)`!).
- CRITICAL MEDIA SAFETY (VIDEO + IMAGE B-ROLL):
  - Check extension on `clipPath`: `const isImg = /\\.(jpe?g|png|webp|avif)$/i.test(clipPath);`
  - NEVER pass `.jpg`/`.png`/`.webp` into `<OffthreadVideo>`! Render image B-roll (`wikimedia_photo`, etc.) with `<Img src={staticFile(clipPath)} style={{ width: '100%', height: '100%', objectFit: 'cover' }} />` inside a continuously animated Ken Burns container (`scale` `1.0 -> 1.16` + smooth `translateX`/`translateY` pan). Render `.mp4` with `<OffthreadVideo src={staticFile(clipPath)} muted ... />`. Always guard empty strings so `staticFile("")` is NEVER called.

=== UNIVERSAL GLOBAL CAPTIONS (`<KineticCaptions captions={captions} />`) ===
- You MUST define `KineticCaptions: React.FC<{ captions: CaptionWord[] }>` and mount `<KineticCaptions captions={captions} />` **directly inside the root `<AbsoluteFill>` OUTSIDE ALL `<Sequence>` blocks** (placed at high `zIndex: 40` right before the closing `</AbsoluteFill>`), NEVER inside a scene `<Sequence>`!
- Sync directly to `currentSec = frame / fps`:
  - Find `activeIdx = captions.findIndex((w: CaptionWord) => currentSec >= w.startSec && currentSec <= w.endSec)`.
  - If `< 0`, scan backward for latest `captions[i].startSec <= currentSec`.
  - If still `< 0` (`currentSec < captions[0].startSec`), set `activeIdx = 0` so chunk 0 renders immediately at `0.0s` (`frame = 0`) and captions remain visible continuously through the very last frame (NEVER disappearing after Scene 1!).
- Render **3-word chunks** (`chunkSize = 3`, `chunkStart = Math.floor(activeIdx / 3) * 3`) at `bottom: height >= 1400 ? 220 : 88` (`220px` on `1080x1920`).
- Style with bold condensed white text (`fontFamily: "'Arial Narrow', 'Impact', 'Inter', sans-serif"`, `color: '#FFFFFF'`, `fontWeight: 900`, `textTransform: 'uppercase'`, strong dark `textShadow: '0 4px 16px rgba(0,0,0,0.96)'`), with the active word wrapped in an **electric-orange (`#FF5500`) pill** (`backgroundColor: '#FF5500'`, `borderRadius: 12`, `padding: '6px 16px'`).

=== GENRE-AGNOSTIC VISUAL PRIMITIVES & ZERO-STATIC-FRAME LAW ===
1. **Dynamic Domain-Tailored SVG Visuals**: Inspect `storyboard.creative_direction` (`genre`, `visual_theme`, `typography_style`) AND each scene's `layout_mode`, `graphic_archetype`, `visual_spec`, and `motion_graphic_brief`. Dynamically author bespoke React `<svg>` motion graphics tailored specifically to this prompt's domain (e.g., animated Bezier line/bar charts for finance, coordinate grids/vector diagrams for science, kinetic spec/callout cards for products, route/telemetry overlays for travel & sports).
2. **Strict Zero-Static-Frame Rule**: Every scene MUST apply continuous `interpolate()` / `spring()` camera motion (`scale`, `translateX`/`translateY` pan, AND live SVG path/stroke/orbital animation) across its FULL duration (`0` to `durationInFrames`), layered over glowing multi-stop radial gradients, subtle animated film grain texture (`radial-gradient` / texture shift per frame), and crisp glassmorphic HUD cards (`rgba(..., 0.78)` with subtle `1px solid` luminous borders).
3. **Real Photography / B-Roll Clarity + Overlap Transitions**:
   - When real imagery/video exists (`"wikimedia_photo"`, `"pexels_video"`, `"pexels_photo"`, `"staged_video"`, `"pixabay"`, `"fal_ai"`), show it clearly (opacity `0.85–0.96`) with smooth Ken Burns `scale(1.0 -> 1.16)` + pan motion and a directional contrast gradient scrim (never an opaque black rectangle hiding the B-roll).
   - Scene 0 MUST be visible on frame 0 (`opacity: 1` outer wrapper). Extend non-final scene `<Sequence durationInFrames={durFrames + 8}>` while incoming `idx > 0` animates over 8 frames; set the final scene's `durationInFrames={Math.max(30, durationInFrames - from)}` so visuals fill all `ceil((audio_dur + 0.8) * fps)` frames with ZERO trailing blank frames!
4. **3-Zone Safe Layout Geometry & `brand_kit.safeZonePreset`**:
   - **Top Safe Zone**: Brand watermark pill (`brand_kit.watermarkLabel`, plus `<Img src={staticFile('brand_logo.png')} ... />` if `sb.has_brand_logo` is true) + thin top progress bar.
   - **Middle Content Zone**: Pad cleanly (`paddingTop: isPortrait ? 136 : 64`, `paddingBottom: isPortrait ? 330 : 175`, `paddingLeft: 52`, `paddingRight: 52`) so headlines (`maxWidth: '92%'`, `wordBreak: 'break-word'`), subtext, and bespoke SVG HUDs NEVER clip off-screen or collide with the bottom `bottom: 220px` caption zone!
5. **Broadcast Audio & Frame-Accurate SFX**:
   - Include `<Audio src={staticFile('voiceover.mp3')} volume={1} />` when `Boolean(sb.has_voiceover)`.
   - Include `<Audio src={staticFile('bgm.mp3')} volume={0.68} />` when `Boolean(sb.has_bgm)`.
   - Include `<Sequence from={item.from} durationInFrames={Math.min(45, Math.max(15, item.durFrames))}><Audio src={staticFile(item.sfxPath)} volume={0.5} /></Sequence>` at EVERY scene transition when `item.sfxPath` is non-empty (`sfx_whoosh.wav` / `sfx_bass_drop.wav` / `sfx_pop.wav`).
"""


def _request_gemini_tsx_codegen(
    topic: str,
    storyboard: dict[str, Any],
    brand_kit: dict[str, Any],
    skills_text: str,
    width: int,
    height: int,
    fps: int,
    total_frames: int,
    composition_id: str,
) -> tuple[str, str]:
    captions_sample = (load_json(PUBLIC_DIR / "captions.json", []) or [])[:12]
    manifest = load_json(PUBLIC_DIR / "assets_manifest.json", []) or []
    available_broll = sorted(
        p.name
        for pat in ("broll_*.mp4", "broll_*.jpg", "broll_*.jpeg", "broll_*.png", "broll_*.webp")
        for p in PUBLIC_DIR.glob(pat)
    )
    has_img_broll = any(name.lower().endswith((".jpg", ".jpeg", ".png", ".webp")) for name in available_broll)
    available_sfx = sorted(p.name for p in PUBLIC_DIR.glob("sfx_*.wav"))
    safe_brand = {k: v for k, v in brand_kit.items() if k != "watermarkLogoBase64"}

    has_logo_str = str(bool(storyboard.get("has_brand_logo")))
    safe_brand_json = json.dumps(safe_brand, indent=2)
    storyboard_json = json.dumps(storyboard, indent=2)
    captions_sample_json = json.dumps(captions_sample)
    manifest_json = json.dumps(manifest)

    header_block = f"""
You are Forge Director Stage B: an elite Remotion v4 + TypeScript Motion Graphics Engineer.
Author TWO complete, production-grade, STRICT-mode TypeScript React files (`src/Root.tsx` and `src/MainVideo.tsx`) crafted specifically for the user's prompt, `creative_direction`, storyboard scenes, B-roll sources, and Brand Kit.

=== USER PROMPT / TOPIC ===
{topic}

=== ACTIVE SKILLS ===
{skills_text[:4500]}

=== BRAND KIT ===
{safe_brand_json}

=== STORYBOARD (with creative_direction & per-scene visual_spec + motion_graphic_brief) ===
{storyboard_json}

=== ASSETS IN public/ (referenced via staticFile('...')) ===
- Voiceover: 'voiceover.mp3'
- Ducked BGM: 'bgm.mp3'
- Brand Logo PNG (present={has_logo_str}): 'brand_logo.png'
- B-Roll files (image_broll_present={has_img_broll}): {available_broll}
- SFX clips: {available_sfx}
- Captions JSON (`../public/captions.json` schema `Array<{{ word: string; startSec: number; endSec: number }}>`, sample): {captions_sample_json}
- Assets Manifest (`../public/assets_manifest.json` with `source`, `mediaType`, & `brollFocus`): {manifest_json}
- Storyboard importable from `src/`: `import storyboardRaw from './storyboard.json';`

=== CANVAS & COMPOSITION REQUIREMENTS ===
- `src/Root.tsx` MUST export `RemotionRoot` with `<Composition id="{composition_id}" component={{MainVideo}} durationInFrames={{{total_frames}}} fps={{{fps}}} width={{{width}}} height={{{height}}} />`.
- `src/MainVideo.tsx` MUST export `export const MainVideo: React.FC` and mount `<KineticCaptions captions={{captions}} />` at the root `<AbsoluteFill>` OUTSIDE all `<Sequence>` blocks.
"""

    footer_block = """
Return STRICT JSON with keys "rootTsx" and "mainVideoTsx" containing raw TypeScript strings:
{
  "rootTsx": "...",
  "mainVideoTsx": "..."
}
"""
    prompt = header_block + "\n" + _TSX_STATIC_GUIDELINES + "\n" + footer_block

    last_raw = ""
    last_err = ""
    for gen_attempt in range(1, 4):
        raw = call_gemini(
            prompt,
            response_mime="application/json",
            temperature=0.35 if gen_attempt == 1 else 0.15,
            max_output_tokens=32768,
        )
        last_raw = raw
        parsed = _extract_json_object(raw)
        if parsed:
            root_tsx = _strip_code_fences(str(parsed.get("rootTsx") or ""))
            main_tsx = _strip_code_fences(str(parsed.get("mainVideoTsx") or ""))
            ok, reason = _validate_generated_tsx(root_tsx, main_tsx, composition_id, require_img_support=has_img_broll)
            if ok:
                return root_tsx, main_tsx
            last_err = reason
            print(f"[forge_agent] Stage B validation warning (attempt {gen_attempt}/3): {reason}", file=sys.stderr)

    raise RuntimeError(
        f"Gemini Stage B failed to produce valid Root.tsx / MainVideo.tsx JSON ({last_err}). "
        f"Raw response snippet:\n{last_raw[:1200]}"
    )


def _request_gemini_tsx_fix(
    root_tsx: str,
    main_tsx: str,
    tsc_errors: str,
    composition_id: str,
    attempt: int,
    require_img_support: bool = False,
) -> tuple[str, str]:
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
- Add explicit TypeScript interfaces (`as unknown as ...` for JSON imports) and parameter types so `tsc --noEmit` passes with 0 errors.
- Preserve `<KineticCaptions captions={{captions}} />` mounted at the root `<AbsoluteFill>` OUTSIDE all `<Sequence>` blocks (`bottom: 220` in portrait, `#FF5500` active pill), bespoke SVG motion graphics, `<Img>` / `<OffthreadVideo>` B-roll, and `<Audio>` tracks.
- Never use `Math.random()` or Node modules.

Return STRICT JSON:
{{
  "rootTsx": "...",
  "mainVideoTsx": "..."
}}
"""
    raw = call_gemini(prompt, response_mime="application/json", temperature=0.2, max_output_tokens=32768)
    parsed = _extract_json_object(raw)
    if not parsed:
        raise RuntimeError(f"Gemini Stage B TSX fix attempt {attempt} returned invalid JSON:\n{raw[:1000]}")
    fixed_root = _strip_code_fences(str(parsed.get("rootTsx") or root_tsx))
    fixed_main = _strip_code_fences(str(parsed.get("mainVideoTsx") or main_tsx))
    ok, reason = _validate_generated_tsx(fixed_root, fixed_main, composition_id, require_img_support=require_img_support)
    if not ok:
        raise RuntimeError(f"Gemini Stage B TSX fix attempt {attempt} failed Remotion structure validation: {reason}")
    return fixed_root, fixed_main


def stage_remotion_render(codec: str, crf: str, composition_id: str = "Main") -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    SRC_DIR.mkdir(parents=True, exist_ok=True)

    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    storyboard = load_json(OUT_DIR / "storyboard.json") or load_json(SRC_DIR / "storyboard.json") or {}
    brand_kit = load_json(ENGINE_DIR / "brand" / "brand_kit.json", {})

    topic = _resolve_job_prompt(job_spec)
    fps = int(job_spec.get("fps") or os.environ.get("FORGE_FPS") or 30)
    width = int(job_spec.get("width") or os.environ.get("FORGE_WIDTH") or 1080)
    height = int(job_spec.get("height") or os.environ.get("FORGE_HEIGHT") or 1920)
    target_dur = float(_resolve_job_duration(job_spec))
    planned_sum = sum(float(s.get("duration_sec", 4.0)) for s in storyboard.get("scenes", [])) or target_dur

    vo_mp3 = PUBLIC_DIR / "voiceover.mp3"
    audio_dur = probe_duration_sec(vo_mp3, default=planned_sum) if vo_mp3.exists() else planned_sum
    if vo_mp3.exists() and abs(planned_sum - audio_dur) > 0.15 and storyboard.get("scenes"):
        captions_disk = load_json(PUBLIC_DIR / "captions.json", [])
        if isinstance(captions_disk, list) and len(captions_disk) >= len(storyboard.get("scenes", [])):
            storyboard = _align_scenes_to_captions(storyboard, captions_disk, audio_dur, target_dur)
        else:
            storyboard = _rescale_scenes_to_audio(storyboard, audio_dur, target_dur)

    total_frames = max(90, math.ceil((audio_dur + 0.8) * fps))
    storyboard["audio_dur_sec"] = round(audio_dur, 3)
    storyboard["total_frames"] = total_frames
    print(f"[forge_agent] Audio-locked pacing: audio_dur={audio_dur:.2f}s -> total_frames={total_frames} (@{fps}fps).", flush=True)

    root_path = SRC_DIR / "Root.tsx"
    main_path = SRC_DIR / "MainVideo.tsx"

    if not storyboard.get("scenes"):
        msg = "Missing storyboard scenes before Remotion render; Stage A must succeed first."
        _save_stage_diagnostics("remotion_render", msg)
        raise RuntimeError(msg)

    # Guard all staticFile() references against actual public/ files on disk
    storyboard["has_voiceover"] = vo_mp3.exists()
    storyboard["has_bgm"] = (PUBLIC_DIR / "bgm.mp3").exists()
    storyboard["has_brand_logo"] = (PUBLIC_DIR / "brand_logo.png").exists()
    for sc in storyboard.get("scenes", []):
        bf = str(sc.get("broll_file") or "").strip()
        if bf and not (PUBLIC_DIR / bf).exists():
            sc["broll_file"] = ""
    _persist_storyboard(storyboard)

    if not (PUBLIC_DIR / "captions.json").exists():
        save_json(PUBLIC_DIR / "captions.json", _fallback_captions(storyboard.get("clean_narration", ""), audio_dur))
    manifest_raw = load_json(PUBLIC_DIR / "assets_manifest.json", [])
    if not isinstance(manifest_raw, list):
        manifest_raw = []
    cleaned_manifest: list[dict[str, Any]] = []
    has_img_broll = False
    for entry in manifest_raw:
        if not isinstance(entry, dict):
            continue
        cp = str(entry.get("clipPath") or "").strip()
        sp = str(entry.get("sfxPath") or "").strip()
        exists_cp = bool(cp and (PUBLIC_DIR / cp).exists())
        if exists_cp and cp.lower().endswith((".jpg", ".jpeg", ".png", ".webp")):
            has_img_broll = True
        cleaned_manifest.append(
            {
                **entry,
                "clipPath": cp if exists_cp else "",
                "sfxPath": sp if (sp and (PUBLIC_DIR / sp).exists()) else "",
            }
        )
    save_json(PUBLIC_DIR / "assets_manifest.json", cleaned_manifest)

    used_custom_workspace = False
    preserve_custom_tsx = bool(job_spec.get("preserve_custom_tsx", False))
    try:
        if preserve_custom_tsx and root_path.exists() and main_path.exists():
            root_cur = root_path.read_text(encoding="utf-8")
            root_synced = re.sub(r"durationInFrames=\{?\d+\}?", f"durationInFrames={{{total_frames}}}", root_cur)
            if root_synced != root_cur:
                root_path.write_text(root_synced, encoding="utf-8")
            ok, tsc_err = _verify_tsc()
            if ok:
                used_custom_workspace = True
                print("[forge_agent] Preserving custom workspace src/Root.tsx & src/MainVideo.tsx (tsc passed).")
            else:
                for retry in range(1, 4):
                    print(f"[forge_agent] Custom TSX tsc error (fix attempt {retry}/3):\n{tsc_err[:1200]}")
                    fixed_root, fixed_main = _request_gemini_tsx_fix(
                        root_path.read_text(encoding="utf-8"),
                        main_path.read_text(encoding="utf-8"),
                        tsc_err,
                        composition_id,
                        retry,
                        require_img_support=has_img_broll,
                    )
                    root_path.write_text(fixed_root, encoding="utf-8")
                    main_path.write_text(fixed_main, encoding="utf-8")
                    ok, tsc_err = _verify_tsc()
                    if ok:
                        used_custom_workspace = True
                        break
                if not used_custom_workspace:
                    raise RuntimeError(f"Custom workspace TSX failed tsc --noEmit after 3 fix attempts:\n{tsc_err[-2000:]}")

        if not used_custom_workspace:
            skills_text = collect_armed_skills()
            gen_root, gen_main = _request_gemini_tsx_codegen(
                topic=topic,
                storyboard=storyboard,
                brand_kit=brand_kit,
                skills_text=skills_text,
                width=width,
                height=height,
                fps=fps,
                total_frames=total_frames,
                composition_id=composition_id,
            )
            root_path.write_text(gen_root, encoding="utf-8")
            main_path.write_text(gen_main, encoding="utf-8")

            ok, tsc_err = _verify_tsc()
            for retry in range(1, 4):
                if ok:
                    break
                print(f"[forge_agent] tsc error (fix attempt {retry}/3):\n{tsc_err[:1200]}")
                fixed_root, fixed_main = _request_gemini_tsx_fix(
                    root_path.read_text(encoding="utf-8"),
                    main_path.read_text(encoding="utf-8"),
                    tsc_err,
                    composition_id,
                    retry,
                    require_img_support=has_img_broll,
                )
                root_path.write_text(fixed_root, encoding="utf-8")
                main_path.write_text(fixed_main, encoding="utf-8")
                ok, tsc_err = _verify_tsc()

            if not ok:
                raise RuntimeError(f"Stage B generated TSX failed tsc --noEmit after 3 fix attempts:\n{tsc_err[-2000:]}")
            print("[forge_agent] Stage B custom Remotion TSX compiled cleanly.")
    except Exception as exc:
        _save_stage_diagnostics("remotion_render", str(exc))
        raise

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
# STAGE 5: STRICT VISUAL QA REJECTION GATE (15% / 50% / 85% + SELF-REPAIR)
# ---------------------------------------------------------------------------
def _extract_qa_frames(video_path: Path) -> list[Path]:
    QA_FRAMES_DIR.mkdir(parents=True, exist_ok=True)
    for old_png in QA_FRAMES_DIR.glob("*.png"):
        old_png.unlink(missing_ok=True)

    duration = probe_duration_sec(video_path, default=10.0)
    checkpoints = [
        (0.15, "qa_15.png"),
        (0.50, "qa_50.png"),
        (0.85, "qa_85.png"),
    ]
    extracted: list[Path] = []
    for pct, name in checkpoints:
        ts = max(0.05, min(max(0.05, duration - 0.1), duration * pct))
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
You are Forge Visual QA Engineer. Fix ALL visual, caption, layout, contrast, or empty-frame defects identified by the strict QA gate.

=== VISUAL QA CRITIQUE ===
{critique}

=== CURRENT src/Root.tsx ===
{root_tsx}

=== CURRENT src/MainVideo.tsx ===
{main_tsx}

Mandatory Requirements:
- Mount `<KineticCaptions captions={{captions}} />` directly inside the root `<AbsoluteFill>` OUTSIDE ALL `<Sequence>` blocks so captions remain visible continuously from `0.0s` through the final frame (`15%`, `50%`, AND `85%`)!
- Render 3-word caption chunks at `bottom: height >= 1400 ? 220 : 88`, condensed bold white `#FFFFFF` text with dark drop-shadow and an electric-orange (`#FF5500`) active-word pill synced to `frame / fps`.
- Fix any clipped/overflowing/overlapping text (`maxWidth: '88%'`, `wordBreak: 'break-word'`, safe middle padding).
- Ensure Zero Static/Empty/Flat frames: apply continuous camera Ken Burns motion (`<Img>` for `.jpg`/`.png`/`.webp` assets, `<OffthreadVideo>` for `.mp4`), glowing multi-stop radial gradients, subtle film grain, glassmorphic HUD cards, and domain SVG motion graphics.
- Keep `export const MainVideo: React.FC` and valid strict TypeScript (`tsc --noEmit` zero errors).

Return STRICT JSON:
{{
  "mainVideoTsx": "..."
}}
"""
    raw = call_gemini(prompt, response_mime="application/json", temperature=0.2, max_output_tokens=32768)
    parsed = _extract_json_object(raw)
    if not parsed:
        return None
    patched = _strip_code_fences(str(parsed.get("mainVideoTsx") or ""))
    if "export const MainVideo" in patched and ("from 'remotion'" in patched or 'from "remotion"' in patched):
        return patched
    return None


def stage_visual_qa(codec: str, crf: str, composition_id: str = "Main") -> None:
    draft_path = OUT_DIR / "draft.mp4"
    if not draft_path.exists() and (OUT_DIR / "forge_draft.mp4").exists():
        shutil.copy2(OUT_DIR / "forge_draft.mp4", draft_path)
    if not draft_path.exists():
        raise FileNotFoundError(f"Missing draft render: {draft_path}")

    final_path = OUT_DIR / "final_reel.mp4"
    main_path = SRC_DIR / "MainVideo.tsx"
    root_path = SRC_DIR / "Root.tsx"
    has_img_broll = any(
        True
        for pat in ("broll_*.jpg", "broll_*.jpeg", "broll_*.png", "broll_*.webp")
        for _ in PUBLIC_DIR.glob(pat)
    )

    frames = _extract_qa_frames(draft_path)
    qa_report: dict[str, Any] = {
        "framesInspected": [f.name for f in frames],
        "needsFix": False,
        "verdict": "Passed 15%, 50%, and 85% layout, continuous caption, and motion depth inspection.",
        "patchApplied": False,
        "repairPasses": 0,
    }

    job_spec = load_json(ENGINE_DIR / "job_spec.json", {})
    topic = _resolve_job_prompt(job_spec)
    active_video = draft_path
    has_gemini_key = bool(os.environ.get("GEMINI_API_KEY", "").strip())

    for repair_pass in range(2):
        static_ok = True
        static_reason = ""
        if main_path.exists() and root_path.exists():
            static_ok, static_reason = _validate_generated_tsx(
                root_path.read_text(encoding="utf-8"),
                main_path.read_text(encoding="utf-8"),
                composition_id,
                require_img_support=has_img_broll,
            )

        vision_needs_fix = False
        vision_verdict = ""
        vision_critique = ""

        if frames and has_gemini_key:
            parts = encode_media_inline_parts(frames)
            qa_prompt = f"""
Inspect these THREE rendered video frames extracted at 15% (qa_15.png), 50% (qa_50.png), and 85% (qa_85.png) for the prompt:
"{topic[:240]}"

STRICT REJECTION GATE — you MUST set `"needsFix": true` if ANY of the following defects occur:
1) MISSING CAPTIONS AT 15%, 50%, OR 85%: Check ALL THREE frames (`qa_15.png`, `qa_50.png`, `qa_85.png`) for visible 3-word kinetic captions near the lower safe zone with an electric-orange (`#FF5500`) highlighted word pill. If captions disappeared after Scene 1 (missing at 50% or 85%), REJECT (`needsFix: true`)!
2) TEXT CLIPPING / OVERFLOW / COLLISIONS: Any headline, chart label, SVG label, watermark, or caption is clipped at screen edges, cut off mid-word, overlapping another graphic, or colliding with the top badge / bottom safe area.
3) FLAT / EMPTY / BLANK VISUALS OR BAD CONTRAST: Any frame is blank/black, lacks visual depth/motion graphics/B-roll backdrop, appears flat/empty/unstyled, or has unreadable low-contrast text.

Return STRICT JSON:
{{
  "needsFix": false,
  "captionsVisible15": true,
  "captionsVisible50": true,
  "captionsVisible85": true,
  "textClipped": false,
  "visualsFlatOrEmpty": false,
  "verdict": "Concise visual QA summary across 15%, 50%, and 85%",
  "critique": "Exact actionable TSX repair instructions if needsFix is true, else empty string"
}}
"""
            try:
                raw_qa = call_gemini(qa_prompt, media_parts=parts, response_mime="application/json", temperature=0.15)
                parsed = _extract_json_object(raw_qa)
                if parsed:
                    cap_missing = (
                        not bool(parsed.get("captionsVisible15", True))
                        or not bool(parsed.get("captionsVisible50", True))
                        or not bool(parsed.get("captionsVisible85", True))
                    )
                    clipped = bool(parsed.get("textClipped", False))
                    flat_empty = bool(parsed.get("visualsFlatOrEmpty", False))
                    vision_needs_fix = bool(parsed.get("needsFix", False)) or cap_missing or clipped or flat_empty
                    vision_verdict = str(parsed.get("verdict") or "")
                    vision_critique = str(parsed.get("critique") or vision_verdict)
                    if cap_missing and "caption" not in vision_critique.lower():
                        vision_critique = (
                            f"Captions missing at 15%/50%/85% (15={parsed.get('captionsVisible15')}, "
                            f"50={parsed.get('captionsVisible50')}, 85={parsed.get('captionsVisible85')}). "
                            "Mount <KineticCaptions captions={captions} /> in root <AbsoluteFill> OUTSIDE all <Sequence> blocks. "
                            + vision_critique
                        )
            except Exception as exc:
                _save_stage_diagnostics("visual_qa", str(exc))
                raise

        combined_needs_fix = (not static_ok) or vision_needs_fix
        if repair_pass == 0 or qa_report["patchApplied"]:
            qa_report["needsFix"] = combined_needs_fix
            if vision_verdict:
                qa_report["verdict"] = vision_verdict
            elif not static_ok:
                qa_report["verdict"] = f"Static QA gate rejected: {static_reason}"

        if not combined_needs_fix:
            break
        if repair_pass >= 1 or not (has_gemini_key and main_path.exists()):
            break

        full_critique = "\n".join(x for x in (static_reason, vision_critique) if x).strip()
        print(f"[forge_agent] Strict Visual QA rejected render -> triggering TSX self-repair: {full_critique[:300]}", flush=True)

        orig_main = main_path.read_text(encoding="utf-8")
        root_tsx = root_path.read_text(encoding="utf-8") if root_path.exists() else ""
        patched = _request_gemini_qa_patch(orig_main, root_tsx, full_critique)
        if not patched or patched == orig_main:
            break

        main_path.write_text(patched, encoding="utf-8")
        ok, tsc_err = _verify_tsc()
        for retry in range(1, 4):
            if ok:
                break
            fixed_root, fixed_main = _request_gemini_tsx_fix(
                root_tsx,
                main_path.read_text(encoding="utf-8"),
                tsc_err,
                composition_id,
                retry,
                require_img_support=has_img_broll,
            )
            main_path.write_text(fixed_main, encoding="utf-8")
            ok, tsc_err = _verify_tsc()

        post_ok, post_reason = _validate_generated_tsx(
            root_tsx, main_path.read_text(encoding="utf-8"), composition_id, require_img_support=has_img_broll
        )
        if ok and post_ok:
            cmd = ["npx", "remotion", "render", "src/index.ts", composition_id, str(final_path), f"--codec={codec}"]
            if codec != "gif":
                cmd.append(f"--crf={crf}")
            re_res = run_cmd(cmd, cwd=ENGINE_DIR, check=False)
            if re_res.returncode == 0 and final_path.exists():
                qa_report["patchApplied"] = True
                qa_report["repairPasses"] = repair_pass + 1
                active_video = final_path
                frames = _extract_qa_frames(final_path)
                qa_report["framesInspected"] = [f.name for f in frames]
            else:
                main_path.write_text(orig_main, encoding="utf-8")
                break
        else:
            if not post_ok:
                print(f"[forge_agent] QA patch failed post-validation ({post_reason}); reverting.", file=sys.stderr)
            main_path.write_text(orig_main, encoding="utf-8")
            break

    if not final_path.exists() or active_video != final_path:
        shutil.copy2(draft_path, final_path)

    shutil.copy2(final_path, OUT_DIR / "forge_final.mp4")

    probe_json = ffprobe_json(final_path)
    save_json(OUT_DIR / "probe.json", probe_json)
    video_stream = next((s for s in probe_json.get("streams", []) if s.get("codec_type") == "video"), {})
    audio_stream = next((s for s in probe_json.get("streams", []) if s.get("codec_type") == "audio"), None)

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
