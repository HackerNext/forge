# Forge — Autonomous AI Video Studio (Antigravity & Warm Editorial UI)

**Forge** is a native Android Jetpack Compose application built around a calm, warm minimalist editorial interface (inspired by Claude Code) and an interactive Mission Control agentic workflow (inspired by Google Antigravity), backed by **GitHub Actions** (`HackerNext/forge-render-engine`).

---

## Architecture & Features

1. **Warm Editorial Design System (`Theme.kt`, `CommonComponents.kt`)**
   - **Dark (default)**: Background `#141413`, Surface `#1E1E1C`, Elevated `#262522`, Hairline `#2F2E2A`, Text `#F4F3EE`, Muted `#9C9A92`, Primary Terracotta `#D97757`.
   - **Light**: Paper `#F7F5F0`, Cards `#FFFFFF`, Ink `#1F1E1C`.
   - Fill-over-stroke tonal surface hierarchy on an 8pt grid, editorial serif display headings, clean sans-serif body text, and monospace logs/code.

2. **Mission Control Navigation (`ForgeApp.kt`, `MissionDrawerContent.kt`, `ArtifactsBottomSheet.kt`)**
   - Zero bottom navigation bar.
   - Minimal Top Bar with left drawer menu (`☰`), tappable mission title (Rename / Fork), and right **Artifacts** sheet button with artifact count badge.
   - Left `ModalNavigationDrawer`: `+ New Mission`, **Inbox** (active & past missions with status dots: `idle`, `researching`, `grilling`, `needs review`, `rendering`, `done`, `failed`), **Rules & Skills**, and **Settings** (GitHub Token/Owner/Repo, Gemini API Key, Cloudflare Workers AI credentials, Kaggle credentials, Engine Sync, Theme toggle).

3. **On-Device Gemini Slash Workflows (`OnDeviceGeminiService.kt`, `FloatingComposer.kt`)**
   - Free-tier fallback model sequence: `gemini-4-hydrogen` -> `gemini-3.8-flash` -> `gemini-3.6-flash` -> `gemini-3.5-flash-lite`.
   - **`/grill-me`**: Interactive question card docked directly above the composer asking one dependency-ordered question at a time (`2–4` choices with `(Recommended)` first, inline `Other`, `Skip`, `×`), ending with `Draft Plan` or `Render Now`.
   - **`/research`**: Calls Gemini with Google Search grounding (`tools: [{"google_search": {}}]`, with standard fallback) to build a tappable **Research Brief** Artifact.
   - **`/plan` & Inline Artifact Comments**: Generates a **Plan Artifact** (Character Bible, shot-by-shot beats, Shot Director framing, SFX cues). Tapping any beat in the Artifacts sheet attaches an inline comment surfaced as a dismissible `N Comments` chip above the composer; tap `Proceed` to dispatch to cloud.
   - **`/btw`**: Lightweight side-question overlay that never interrupts an active cloud render or alters mission context.
   - **`/learn`**: Distills feedback into a reviewable **Rule Proposal** card (`Save` / `Dismiss`) stored in Jetpack DataStore and injected into `/research`, `/grill-me`, `/plan`, and cloud render payloads.
   - **`/fork`**, **`/fast`**, **`/goal`**: Mission cloning across stacks, instant cloud dispatch, or autonomous end-to-end research -> plan -> render execution.

4. **Single Floating Composer & Timeline (`MissionThreadScreen.kt`, `ArtifactTimelineCards.kt`)**
   - Empty state with editorial greeting + quick-action pills (`/grill-me a dark history Short`, `/research a true crime story`, `Clone a YouTube reference`).
   - Collapsible pipeline steps (`Researched · N facts ▾`, `Planned · N beats ▾`, `Rendering · 2D Comic ▾`), human-readable error cards (`HumanErrorFormatter`), and interactive **Video Artifact** cards with inline 9:16 Media3 `ExoPlayer`, Download, Share, and **Fork to Another Stack**.
   - Single `24dp` rounded floating bottom composer with `/`, `+` (YouTube URL / media), `Stack` (`Auto`, `2D Comic`, `3D Three.js`, `HyperFrames`, `AI GPU`), `Model` (`Hydrogen`, `3.8 Flash`), `Mode` (`Fast`, `Review`, `Goal`), and terracotta send button.

5. **Cloud Workflow Dispatch (`GitHubActionsClient.kt`, `VideoAgentOrchestrator.kt`)**
   - Dispatches `HackerNext/forge-render-engine` passing `stack_mode`, `execution_mode`, `reference_url`, `model_id`, and a compact summary of the locked plan + active `/learn` rules.
