# Aptura - Current State

> The current truth about the project, kept short so every agent can load it. **Correct lines in place** when your
> change makes them false; do not append contradicting notes. History lives in [`MEMORY.md`](MEMORY.md); decisions in
> [`spec/17`](../spec/17_RISKS_ASSUMPTIONS_AND_DECISIONS.md) (DEC) and [`spec/08`](../spec/08_TECHNOLOGY_EVALUATION_AND_ADRS.md) (ADR).

Only facts that stay true between pull requests belong here. Test counts and the last verified commit live in each
PR's Verification section and in CI, not here, so most pull requests never need to touch this hot file.

## Project

- **Product:** Aptura, an offline-first Android video player. Package `org.aptura.player`. Public repo
  `TejuBoricha/Aptura` (personal account), Apache-2.0.
- **Phase:** 1.0 pre-release polish. The 1.0 scope is feature-complete; hardware verification is the remaining gate.
- **Brand:** Fold is the owner-approved circular mark (DEC-027). Editable SVGs and PNG exports are in `docs/assets/`; the Android foreground and dedicated monochrome resource use the same silhouette. See `docs/BRANDING.md`.
- **Store artwork:** The owner approved the “Every frame. All yours.” campaign (Preview 02) on 2026-11-15. Canonical PNGs, self-contained SVG layouts, upload order and alt text are in `distribution/play-store/`; see its `README.md`.
- **Repository presentation:** The README uses responsive compositions under `docs/assets/showcase/`, with native UI sources and regeneration documented in `docs/PRESENTATION.md`. Local gate and CI run the integrity/failure-path tests in `tools/presentation/`.
- **Team:** one owner (Tejas) and AI coding agents coordinated through [`AGENTS.md`](../AGENTS.md) and
  [`docs/AGENT_WORKFLOW.md`](../docs/AGENT_WORKFLOW.md).
- **Owner's machine:** Windows, PowerShell. Use `;` not `&&` in commands meant for it. Python is `py -3` there.
- **Process cleanup (`DEV-03` completed):** legacy multi-agent stall bot, inbox polling, debate ceremony, and mandatory cross-model review loops have been removed. Remaining coordination gates: `tools/agents/pr_checks.py` (hot files, one PR per issue, commit attribution), `## Handoff` on open/draft PRs, `tools/gate.ps1`, and CI (`verify` + `connected`) with automated invariant and schema suites.

## Quality gate

- `tools/gate.ps1` (runs the Release R8 APK/AAB passes only when the branch changes a release-affecting file, decided by `tools/gate/release_scope.py` and run whenever unsure; `-Full` forces them, `-Quick` skips them) and CI (`.github/workflows/ci.yml`: `verify` = agent checks, security/SHA-pin guards, parallel unit tests + Kover 70% line / 55% branch floor verification, lint + Detekt, R8 release APK + `.aab` bundle with `verifyReleaseApk` / `verifyReleaseBundle`; `connected` = instrumented tests on an API 35 phone emulator; the tablet runs nightly).
- `.github/workflows/codeql.yml` runs static analysis (`java-kotlin` + `python`); `.github/workflows/nightly.yml` synthesizes the `tools/corpus/` suite (`ffmpeg`) and runs every instrumented test on API 26 and API 36, and its `release-smoke` job installs the signed R8 release APK on an API 35 emulator and exercises it with `tools/smoke/release_smoke.py` (instrumented tests cannot run against the minified build, see `docs/BUILDING.md`), and its `dependency-advisories` job checks every library of the release build against the OSV database with `tools/security/osv_check.py`; `.github/workflows/ffmpeg-audio.yml` builds the self-built LGPL FFmpeg audio libraries and the linked JNI on pull requests that touch `tools/ffmpeg/**`, holds them to `tools/ffmpeg/verify_lgpl_symbols.py`, and packages the pinned version as a bundle that is published as a release, which the app build downloads and links (`gradle/ffmpeg-bundle.properties`, DEC-024, DEC-025); `.github/workflows/release.yml` produces verified release APK/AAB + `SHA256SUMS.txt` on `v*` tags.
- `gradle/actions/setup-gradle` is pinned to the **v5** commit SHA on purpose (v6 pulls a proprietary build-cache component). All GitHub Actions are SHA-pinned and checked by `tools/security/test_workflow_pins.py`.

## Current audit

[`docs/audits/CURRENT_AUDIT.md`](../docs/audits/CURRENT_AUDIT.md) is the **only** active audit (commit `b4de60b`, 2026-11-05), and it holds the
backlog, roadmap and progress table. Older audits were removed from `main`; the audit says how to read them from git. Do not treat a
copy found elsewhere, such as an old branch or `.agents/MEMORY.md`, as current. Fix order follows its roadmap, starting with Phase 0.

## Open work (highest first)

1. **Hardware verification:** physical-device playback, TalkBack, Bluetooth latency and detection, HDR, thermal,
   Android 14+ selected-photos dialog (`UX-01`), process-kill during a SAF copy (and a running sleep timer,
   `FR-CTRL-009`). Run [DEVICE_CHECKLIST.md](../docs/DEVICE_CHECKLIST.md) before tagging 1.0.
2. **Release:** signed 1.0 tag when a signing key exists (`SEC-01`). The decoder swap (`LEG-02`, `DEC-025`) is done and AC-3 ships (`DEC-021`, bundle r2). E-AC-3 is held back on purpose, and DTS and TrueHD stay out; re-check DTS on or after 2027-02-07 (`spec/11B`). The legal research behind the decoder set (`spec/11B`) is the project's own, not counsel's.
## Facts that older notes get wrong

- **Sleep timer:** one monotonic deadline (`sleepTimerEndsAtElapsedRealtime`, injected clock) is authoritative; the UI
  derives the countdown only while it is visible and never polls the ViewModel. Expiry pauses and offers `+5 min`,
  which resumes playback with a fresh five minutes.
- **Audio sync sign:** a positive offset **delays** the sound. Bluetooth audio is already late, so its fix is
  negative ("Sound earlier"). The old "+150 ms / +250 ms Bluetooth presets" were wrong and were removed in `95231ca`.
  The player offers "Try −200 ms" only when Bluetooth output is connected and sync is at 0.
- **Per-video overrides (`DEC-015`, schema v9):** global defaults live in DataStore (`defaultPlaybackSpeed`, `defaultResizeMode`, `defaultDecoderStrategy`, `defaultAudioDelayMs`); each video keeps its own value in Room only when the matching `*Overridden` flag is true (`decoderOverridden` v6, `audioDelayOverridden` v8, `resizeModeOverridden` and `speedOverridden` v9). Explicit `0 ms`, `1.0x`, or `FIT` choices are overrides, not "unset". "Apply to all videos" (audio sync) saves the default and clears every override; "Use default" clears one.
- **Player sheets** are built from the shared controls in `ui/player/PlayerControls.kt` and
  `PlayerSheetChrome.kt` (DESIGN.md §5.6), not from per-sheet pills and steppers.
- **Theme and navigation:** the palette is a `CompositionLocal` (`LocalApturaPalette`), never a global; the always-dark
  player wraps itself in `ApturaTheme(DARK)`. The player route is never animated (its video is a `SurfaceView`): a cover
  above the picture opens and closes it (`NavigationTransitions.kt`, DESIGN.md §4.3). A global palette flipped a frame
  late was the cause of the back-navigation flicker; do not bring one back.
- **Library view choices** (layout, size, details, sort, folder browser layout) live in DataStore, not Room. The welcome
  guide's pictures are built from the library's and player's own composables, and tests check its claims against the
  real menus (DESIGN.md §6.5): change a menu action and `GuideAccuracyTest` says so.
- **Short windows:** layouts depend on height as well as width. The collection index needs 600 dp of height, the rail
  drops its labels below 480 dp, and a phone held sideways (891 x 411 and 740 x 360 dp) gets the rail with the folder bar
  (DESIGN.md §4). `LandscapePhoneGalleryTest` renders the screens at both sizes; do not measure a size inside a
  scrolling box (it is given unlimited height and never reads as short). Below 480 dp (`SHORT_WINDOW_HEIGHT`) Settings
  has no large title and the Continue watching cards shrink; the stats panel and the transport buttons are kept apart
  at every window shape (§5.3c).
- **Transitions never fade a screen** (`NavigationTransitions.kt`, DESIGN.md §4.3): Navigation 3's default is a 700 ms
  cross-fade and a shrink-then-vanish for the Back gesture, which is the flicker. Pages slide, solid, and a route must paint
  its own opaque background. `ScreenTransitionTest` fails on any blended pixel.
- **Audio decoders (`DEC-020`, `DEC-025`):** Android's own decoders do almost everything; the app adds only ALAC, AC-3 and G.711 A-law and mu-law (when the device has no decoder of its own) through a self-built LGPL FFmpeg (libraries from the pinned release bundle, Java classes vendored verbatim from AndroidX Media 1.11.2 and checked by `VendoredMedia3Test`). AAC, E-AC-3, DTS, TrueHD, FLAC and MP3 are the device's; E-AC-3 is held back on purpose (`DEC-021`: Dolby decoder patents to about 2030). Settings has an Open-source licences screen and `NOTICE` is held to the release classpath. Media3 moves only together with the vendored classes and the bundle's JNI. Not run on a physical device yet.
- **Playback is tested on a real codec in CI:** `PlaybackSmokeTest` (`connected` job) plays H.264, HEVC and a 558-item queue and
  taps a video in the library. The player never stays silently stuck: 8 s without starting tries the software decoder once,
  then shows "Playback Did Not Start" (DESIGN.md §5.5b). Not checked on a Samsung S24 yet.
- **Activity-result launchers:** the contract passed to `rememberLauncherForActivityResult` is a key of the launcher's
  registration, so `remember` it, or every recomposition unregisters and registers the launcher again. `MediaDeleteFlow`,
  `MediaMoveFlow`, and `MediaRenameFlow` launch the system dialog right after `withContext(Dispatchers.IO)`; under the Compose
  test dispatcher that code resumes on an IO worker thread, where a launch during a re-registration failed as "unregistered
  launcher" now and then on CI. Their `recomposing_keeps...RegisteredAsItWas` tests check the cause, and every remaining
  `rememberLauncherForActivityResult` call site across `Navigation.kt`, `MediaLibraryScreen.kt`, `MediaDeleteFlow.kt` (trash),
  and `PlayerFiles.kt` remembers its contract as well.
- **Video access** is read from the system every time the app comes to the front (`rememberVideoAccess`); a grant scans now
  and again after 5 s; Settings has a Video access row (DESIGN.md §4.2c).
- **Folder identity:** the folder key (`folderPath` in Room) is the folder's path on its storage volume, from `MediaFolderKey`;
  labels add the parent and then the storage only when two names collide (`folderLabels`). No schema change: a rescan
  rewrites the value. A SAF folder the person added keeps its own relative key. DESIGN.md §4.2.
- **Cold start:** the launch colour follows day/night and the first frame waits for the saved theme (`FirstFrameGate`,
  §4.3). Not checked on a real phone.
- **Delete:** "Move to trash" is the primary action where the platform supports it; "Delete permanently" is a red
  outlined alternative.
- **Merge queue is unavailable** (it needs an organization-owned repo). `main` has a ruleset (active since
  2026-10-28): PR required, `verify` and `connected` must pass on an up-to-date branch, linear history, no force-push
  or deletion. `verify` also runs the agent coordination checks (`tools/agents/pr_checks.py`).
- **Owner approval for changes to the checks (launch audit IMP-13):** `.github/workflows/owner-approval.yml` holds
  PRs that change `.github/`, `tools/` or the invariant tests until the owner approves (docs/AGENT_WORKFLOW.md §5). **Not in force yet
  (2026-12-30):** it holds nothing back until the owner is the required reviewer of the `owner-approval` environment
  and `owner-approval` is a required check in the ruleset. Correct this line when both are done.

## Hot files (one open PR at a time)

Enforced by CI from [`tools/agents/hot-files.txt`](../tools/agents/hot-files.txt): Room schema and database code,
`app/build.gradle.kts`, `gradle/libs.versions.toml`, `DESIGN.md`, `.github/`, `AGENTS.md`, this file and `tools/agents/`.
`CHANGELOG.md` is not on the list: Git already flags clashing edits to it.
