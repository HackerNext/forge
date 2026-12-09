# Forge — Autonomous AI Video Director & Cloud Studio

**Forge** is a native Android application built with **Kotlin** and **Jetpack Compose** implementing an Apple HIG + Claymorphism & Glassmorphism autonomous AI video creation and editing studio, backed by **GitHub Actions** (`forge-render-engine`) as a 5-stage cloud **Remotion v4 + FFmpeg + Gemini Multimodal** execution engine.

---

## Core Architecture

1. **Skill & Brand Vault (`SkillVaultScreen` & `SkillVaultRepository`)**
   - Full manager for `SKILL.md` Agent Skills (YAML frontmatter + `scripts/`, `templates/`, `references/`, `assets/` subfolders) and **Brand Kits** (Primary/Accent/Background hex colors, font families, watermark label & uploaded logo, safe-zone presets).
   - **3 Import Methods**:
     - **File / Archive Upload**: Multi-document picker (`ActivityResultContracts.OpenMultipleDocuments`) importing `.skill` / `.zip` archives via `ZipInputStream` or individual `.md`, `.py`, `.sh`, `.tsx`, `.json`, `.ttf`, `.mp3` files.
     - **GitHub Repo Importer**: Fetches skills directly from any GitHub repository (including quick presets for `remotion-dev/skills` and `haidrrrry/claude-remotion-skill`).
     - **In-App Markdown & Script Editor**: Inspect and edit `SKILL.md` and subfolder scripts/templates with ON/OFF switches per skill.
   - **4 Pre-Seeded Production Skills**:
     - `remotion-motion-craft` — spring physics, `easeOutExpo`, 3-property staggered entrances, drifting ambient gradients/vignettes, Ken Burns zooms, and faster exits.
     - `autonomous-director-assets` — autonomous scriptwriting, neural TTS voiceover + word-level timestamps JSON, Pexels/fal.ai B-roll, and transition SFX.
     - `ffmpeg-roughcut-audio` — dead-air silence removal, `-16 LUFS` loudness normalization, and speech-sidechained BGM auto-ducking.
     - `visual-qa-loop` — post-render frame extraction at `10%`, `50%`, and `90%` timestamps + Gemini Vision QA inspection & auto-patching.

2. **Forge Director Studio (`AgentScreen`)**
   - **Armed Skills & Brand Kit Bar** showing active `SKILL.md` rules and active brand styling.
   - **Mode Toggle**:
     - **100% Autonomous Mode**: Enter a topic or attach reference style media; Forge scripts, generates voiceover, sources B-roll & SFX, authors Remotion TSX, and masters the final video.
     - **Footage & Assets Mode**: Stage raw camera clips, screen recordings, voiceovers, or logos into `public/staging/` for rough-cutting, punch-in zooms, and word-synced kinetic captions.
   - **Format & Voice Controls**: `9:16` / `16:9` / `1:1`, `30` / `60` FPS, `15s–90s` duration slider, and Edge Neural / ElevenLabs voice selector.

3. **5-Stage GitHub Cloud Engine (`forge_agent.py` + `.github/workflows/forge-render.yml`)**
   - **Engine Settings (`CloudEngineScreen` & `SettingsDataStore`)**: Stores GitHub Token, Username, Engine Repo (`forge-render-engine`), Gemini API Key, and optional Pexels / ElevenLabs / fal.ai keys encrypted inside **Jetpack DataStore**, with one-tap **Bootstrap / Sync Engine** pushing enabled skills to `.agents/skills/` and `.claude/skills/`, `forge_agent.py`, `remotion-engine/`, and `.github/workflows/forge-render.yml`.
   - **Pipeline Stages**:
     1. *Vision & Planning*: Gemini Multimodal analysis + scene-by-scene `storyboard.json` obeying armed skills & Brand Kit.
     2. *Voice & Assets*: `edge-tts` / ElevenLabs TTS + `word_timestamps.json` + Pexels / fal.ai B-roll + SFX.
     3. *FFmpeg Rough-Cut & Audio Mix*: Silence removal, `-16 LUFS` loudnorm, and sidechain music ducking.
     4. *Remotion Codegen & Render*: TypeScript `src/MainVideo.tsx` & `src/Root.tsx` generation -> `npx remotion render Main out/forge_draft.mp4`.
     5. *Self-Verification QA Loop*: `10%` / `50%` / `90%` frame extraction + Gemini Vision QA -> final `out/forge_final.mp4`.

4. **Live Pipeline Monitor, QA Preview & Exports (`StudioScreen`)**
   - Stage-by-stage progress tracker (`Planning` -> `Voice & B-Roll` -> `FFmpeg Cut` -> `Remotion Render` -> `Visual QA` -> `Done`), `qa_10.png` / `qa_50.png` / `qa_90.png` visual QA preview strip, **Media3 ExoPlayer** playback, NLE timeline, Code & FFmpeg FX editor, **Save to `Movies/Forge/`**, and Android Share intent.

5. **Automated APK Build (`.github/workflows/build-apk.yml`)**
   - Runs `gradle testDebugUnitTest` and `gradle assembleDebug` on every push to `main` and uploads `app-debug.apk`.
