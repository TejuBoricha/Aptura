# 17 — Consolidated Registers, DoR/DoD, and Change Process

**Version:** 1.1 (draft; v1.1 records owner approval of the Fold brand mark, DEC-027; v1.0 records the **brand name decision under OD-6 (Part 41)** — **Aptura** (working title & primary launch target; `applicationId` pinned to `org.aptura.player`) with candidate clearance shortlist (**Aptura**, **Caelis**, **Pellucis**), resolving priority item 4; v0.9 updates **ASM-005** and **ASM-006** to reflect the owner's explicit directive on **OD-4** in **Part 40** — **Solo AI Developer (Antigravity) + Product Owner (User)**, zero human engineers on staff, zero engineering payroll, sequential build execution; v0.8 updated ASM-009 for global launch under OD-5; v0.7 recorded Part 38 delegated decisions; v0.6 added fifth error class; v0.5 added fourth error class; v0.4 added step 6; v0.3 added rule; v0.2 added RSK-015)
**Date:** 2026-11-15
**Status:** Draft — **this document is the canonical home** for the DEC / ASM / RSK / DEP registers and for the Definition of Ready/Done. Where earlier documents hold originals (00 §3, 08, 16 §3), this register supersedes for lookup while preserving the original context. IDs are frozen; nothing is silently renumbered (change rules §7).
**Consumes:** every prior document.
**Feeds:** 18 (readiness verdict consumes risk/decision status).

---

## 1. Decision register (canonical)

### 1.1 Product & boundary decisions (DEC)

Status legend: **Active** = working default in force (owner silent → 00 §5 default applied); **Pending OD** = an owner answer could still change it before build phase; decisions once exercised in code become expensive to reverse (noted).

| ID | Decision | Rationale (one-line) | Status |
|---|---|---|---|
| DEC-001 | R1 = local-file player (type A); SMB/NAS/HTTP = R2 candidate; C/D/E out of scope | Evidence-strong pain area; bounded ops/legal surface | Active (OD-2 confirmed — Part 38) |
| DEC-002 | Android-first; iOS at an evidence-gated R1.x decision (RQ-09) | Market/likelihood + custom-engine feasibility | Active (OD-1 confirmed — Part 38) |
| DEC-003 | Engine hypothesis: Media3 core + self-built LGPL-2.1 FFmpeg **audio** extension; no bundled video decode; libVLC fallback only if spikes fail | Licensing-clean + platform-native; finalized by B0 spikes | Active (spike-pending) |
| DEC-004 | Free, no ads, no account at launch; monetization hypotheses only | Trust positioning; billing deferred | Active (OD-3 confirmed — Part 38) |
| DEC-005 | Android phones + tablets from R1; TV/foldables/car/wearables out of R1 | Input-model and test-matrix discipline | Active |
| DEC-006 | No DRM/protected playback; honest failure UI | Keeps scope/licensing/security small | Active |
| DEC-007 | No AI features in R1; any R3+ AI feature must be on-device-first, opt-in, never silently upload | Privacy boundary | Active |
| DEC-008 | Telemetry: none by default; local-only diagnostics; any upload would be explicit user action | Privacy product principle | Active |
| DEC-009 | LGPL-clean store build; GPL/FOSS channel (F-Droid) deferred as separate build decision | Prevents incompatible obligations | Active |
| DEC-010 | No universal format/device support promised anywhere | Master prompt §2.5; tier system is the contract | Active |
| DEC-011 | File access via MediaStore + Photo Picker + SAF; `MANAGE_EXTERNAL_STORAGE` never requested | Play policy + user trust; degrades honestly (FR-PLAT-006) | Active (declaration gate doc 10) |
| DEC-012 | R1 ships **without** the `INTERNET` permission (strengthens DEC-008) | Strongest possible privacy proof; no network features in R1 scope | Active (see ADR-011) |
| DEC-013 | R1 distribution is store-only (Play); no direct-APK sideload channel | Update integrity/security; noted as a risk if store friction occurs (RSK-005) | Active |
| DEC-014 | The prebuilt Jellyfin FFmpeg decoder (1.5.0+1) is **not cleared for a public store release as shipped.** Its publisher labels it GPL-3.0; it links FFmpeg statically into `libffmpegJNI.so`, where ADR-010 wants shared libraries; and it includes decoders (AAC, AAC-LATM, AC-3, E-AC-3, DTS, TrueHD, MLP; read from the shipped library on 2026-11-14) outside the approved set in `tools/ffmpeg/approved_decoders.txt` (and FLAC and MP3, which every Android device already decodes). **Decided 2026-11-14 (the owner delegated the choice): route (a),** the self-built, LGPL-only, shared-library audio extension of ADR-010, tracked as LEG-02. Its guard is `tools/ffmpeg/verify_lgpl_symbols.py`, a real check on the FFmpeg build record and the built libraries (an earlier version audited a list inside itself and always passed). Route (b), relying on the publisher's GPL-3.0 package, is dropped: it conflicts with DEC-009 and ADR-010 and cannot be trimmed. Shipping no extension at all was weighed and is the fallback if the self-built route proves unmaintainable; it would give up the wider decoder list this decision wants. Until the replacement ships, v1.0.0 is a pre-release and nothing goes to Play. **The wider decoder list is wanted, not a defect:** it is why Aptura plays E-AC-3 and DTS audio where some popular players do not. The block is on the package's licence and on records that disagree with what ships, not on the formats. When cleared, widen the approved list in `verify_lgpl_symbols.py` and spec 07 to match what is deliberately shipped, per codec: spec 07 already treats AC-3 and E-AC-3 as candidate add-backs (patents reported expired, legal recheck pending) and DTS, DTS-HD and TrueHD as pass-through only until a licence is found. | Audit finding LEG-01, 2026-11-05. This is an engineering decision, not legal advice. ADR-010, ASM-007 and DEP-003 already gate AC-3 and E-AC-3 on counsel, and this does not change that | Active. Route (a) is implemented (DEC-025, 2026-11-14): the prebuilt decoder is removed. Open: DEC-021 (AC-3 and E-AC-3), the owner's device pass, and any counsel review the owner later chooses |
| DEC-015 | **Global vs per-video audio sync (`ISSUE-012`):** Store `defaultAudioDelayMs` globally in DataStore and `audioDelayOverridden: Boolean` per video in Room (v7 -> v8 migration sets `audioDelayOverridden = 1` where `audioDelayMs != 0`). Videos without an override inherit `defaultAudioDelayMs`; `AudioEnhancementSheet` offers explicit `"Apply to all videos"` (promotes current offset to Settings and clears per-video overrides) and `"Use default"` actions. | Eliminates ambiguity between "0 ms chosen" and "follow default" without losing Bluetooth global sync workflows | Active (implemented) |
| DEC-016 | **Long-transfer durability without permission creep (`DATA-03`):** File transfers MUST NOT introduce a non-media foreground-service notification that would break the `FR-PLAT-002` exemption and require `POST_NOTIFICATIONS` (DEC-008/DEC-011). When implementing long-transfer resilience, retain and resume verified partial destination files by byte length/fsync checkpoint rather than adding a foreground-service notification. | Preserves Aptura's zero-notification-permission guarantee while protecting slow SD/USB copies | Active |
| DEC-017 | **Play-first distribution (`PROD-G2`):** R1 targets Google Play first (DEC-013), strictly gated on resolving `LEG-02` (`DEC-014`), physical `DEVICE_CHECKLIST.md`, and external upload keystore setup (`SEC-01`). F-Droid / IzzyOnDroid distribution is deferred to Phase 4 (`R1.x`) as a reproducible pure-FOSS build flavor after the self-built LGPL FFmpeg extension lands. | Prevents store/licensing coupling from delaying R1 quality gates while keeping F-Droid cleanly achievable post-launch | Active |
| DEC-018 | **Code-based visual regression posture (`QA-03`):** Enforce unconditional Robolectric `ComposePixels` pixel/bounds and surface hierarchy assertions (`KeyScreenVisualRegressionTest`, phone/tablet layout suites) in PR CI instead of committing binary Roborazzi `.png` baselines to git. `APTURA_GALLERY_DIR`-gated `*GalleryTest` suites remain for human visual review and store screenshots. | Gives deterministic layout/theme/modal-exclusivity regression signal on every PR without binary image churn in git | Active |
| DEC-019 | **Pre-release labeling & localization wave (`SHIP-03`, `I18N-01`):** Keep `v1.0.0` marked pre-release until `LEG-02`, hardware verification, and Play release signing clear (`release.yml` verifies R8 APKs/AABs + `SHA256SUMS.txt` on release tags). First UI localization wave after hardware validation (`I18N-01`): Spanish (`es`), Portuguese-Brazil (`pt-rBR`), Arabic (`ar`, validating RTL end-to-end), Hindi (`hi`), and Indonesian (`in`). | Aligns public release status with real readiness gates and prioritizes highest-impact global locales first | Active |
| DEC-020 | **Codec bundle policy (`LEG-02`, researched in `spec/11B_LEGAL_RESEARCH_FINDINGS.md`):** the self-built extension bundles only what is free and not already guaranteed by every Android device (Compatibility Definition 5.1.3): `alac`, `pcm_alaw`, `pcm_mulaw`. FLAC, MP3, Vorbis and Opus are left to the platform. AAC is left to the platform: the Via LA pool is active and device makers hold the licence. DTS, TrueHD and MLP are excluded (US 7,548,853 is live to 2027-02-06 with unproven reach on a decoder; no expiry evidence for TrueHD/MLP); pass-through only. A paid patent licence cannot be combined with a redistributed LGPL FFmpeg (LGPL-2.1 section 11), so the choice per codec is free and clear, or not bundled. | Research without counsel, decided under the owner's delegation 2026-11-14. Not legal advice. Re-check DTS on or after 2027-02-07 and every codec row at each release gate | Active |
| DEC-021 | **AC-3 is the first add-back; E-AC-3 is held (`LEG-02`, decided by the owner 2026-11-15):** `ac3` is added to `approved_decoders.txt` because (C1) the self-built extension exists and passes `verify_lgpl_symbols.py`, (C2) the ETSI IPR declarations for TS 102 366 were checked and every declared family is confirmed expired (`spec/11B` Appendix C.1), and (C3) the check is recorded in `spec/11B` with its date. **`eac3` stays out:** Dolby decoder patents filed 2010 to 2011 that name E-AC-3 (for example US 8,891,776, in force to about 2030) are not on ETSI's list and describe decoding the adaptive hybrid transform, which FFmpeg implements; re-open E-AC-3 only with counsel's reading of those claims or when they expire. | Evidence: Dolby's single ETSI declaration (2,927 rows, latest application 2002-10-03), Dolby's FY2011 10-K, the USPTO records of the later patents and the FFmpeg n9.0.2 source (the E-AC-3 code, including the hybrid transform, compiles only with the `eac3` decoder). Research without counsel, not a clearance. | Active; AC-3 ships under DEC-026 |
| DEC-022 | **Withdraw the `v1.0.0` binaries and correct its notes (decided and done 2026-11-14):** the public pre-release bundled a prebuilt decoder with AAC, AC-3, E-AC-3, DTS, TrueHD and MLP, FFmpeg linked statically and no LGPL notice, while its notes claimed 'LGPL-clean via dynamically linked FFmpeg (FLAC, Opus, Vorbis)'. The five binaries were deleted from the release and the notes replaced with an accurate text; the tag and source remain, it is still a pre-release. The release had been downloaded 4 times, so copies exist. Re-publish only from a build that passes `verify_lgpl_symbols.py` with the LGPL compliance package of `spec/11B` D7 in place. | `spec/11B` sections 2 and 3.6 and appendix A. Reversible: the tag and the source remain | Active |
| DEC-023 | **FFmpeg pin for the self-built extension (`LEG-02`):** FFmpeg **n9.0.2**, commit `946fcce07b6dcd0331c8cc609192aeff5e1924f8` (committed 2026-09-17), built as shared libraries with only the decoders in `tools/ffmpeg/approved_decoders.txt`. Chosen as the newest release that, in CI run 43605271370, built for arm64-v8a, armeabi-v7a and x86_64, passed `verify_lgpl_symbols.py` (FFmpeg's own `config.h` records `LGPL version 2.1 or later`), and compiled AndroidX Media 1.5.1's JNI source against its headers. n7.1.5 and n8.0.3 passed the same checks and stay in the workflow as canaries. The pin is by commit, so a moved tag stops the build. | Re-evaluate at each release gate and when FFmpeg publishes a security fix: the shipped libraries are native code parsing untrusted files. The JNI was compiled, not yet linked or run on a device | Active |
| DEC-024 | **How the native libraries reach the app (`LEG-02`):** CI builds them, packages them with the exact FFmpeg source, the build records, the licence texts and a README as one zip, and publishes that zip as a GitHub release (`ffmpeg-audio-<tag>-r<revision>`, with a provenance attestation). The app's own Gradle build downloads it by a SHA-256 pinned in the repository and unpacks it into `jniLibs`, so no NDK is needed on any developer machine and the source sits on the same server as the binaries (LGPL checklist item 8). Every library, including `libffmpegJNI.so`, must pass `verify_lgpl_symbols.py`: LGPL licence recorded by FFmpeg, approved decoders only, 16 KB pages, names an APK can carry, and every dependency a system library or a sibling. | The first real bundle's JNI needed `libc++_shared.so`, which Android does not provide and the APK would not carry; found by reading the finished artifact, fixed by linking the runtime statically, and now enforced by the guard. Binaries are never committed to git | Active; implemented by DEC-025 |
| DEC-025 | **The swap, and what ships with it (`LEG-02`, 2026-11-14):** the prebuilt Jellyfin decoder is gone. (1) The five Java classes of AndroidX Media 1.5.1's FFmpeg audio extension are **vendored byte for byte** into `app/src/main/java/androidx/media3/decoder/ffmpeg`; `VENDORED.md` records the tag and each SHA-256, and `VendoredMedia3Test` fails on an edit, an added file (the software video renderer is left out on purpose, ADR-010) or a Media3 version that no longer matches the tag. (2) The native libraries come from the pinned bundle: `gradle/ffmpeg-bundle.properties` holds URL and SHA-256, and the build refuses a zip with any other checksum (a cached copy is re-checked every run). (3) R8: `app/proguard-rules.pro` keeps the renderer and the names the JNI finds by name; `verifyReleaseApk` and `verifyReleaseBundle` read R8's mapping and fail when a name the shipped `libffmpegJNI.so` exports was renamed or removed, because that loss is silent (`isAvailable()` turns false, nothing crashes). (4) **Licence notice inside the app:** Settings has an Open-source licences screen (LGPL-2.1 section 6: notice that FFmpeg is used, the licence texts, a link to the exact source); the texts are packaged from the bundle itself, NOTICE and `licenses/`, so they cannot drift from the libraries. (5) **NOTICE is held to the resolved release classpath** (`NoticeCoverageTest`), which found library groups NOTICE never named (Guava, Okio, Accompanist, JSpecify, JetBrains' Compose and AndroidX builds) and DataStore's repackaged Protocol Buffers (BSD-3-Clause, whose notice must be reproduced with a binary); all are now covered. (6) `LgplBuildVerificationTest` reads the bundle's real build records instead of a list typed into the test, and `FfmpegAudioPlaybackTest` plays ALAC and G.711 through a player whose only renderer is FFmpeg's. Media3 now moves only together with the vendored classes and the bundle's JNI (`.github/dependabot.yml`). | The prebuilt AAR could not be trimmed, was labelled GPL-3.0 and was linked statically (DEC-014). Maven Central has no Media3 FFmpeg module that is not prebuilt, so vendoring five Apache-2.0 files is the smallest honest way to own the Java half. Not verified: any physical device; whether `ffmpeg_jni.cc` needs a change when Media3 moves | Active |
| DEC-026 | **How a decoder is added back, and AC-3 as the first (`LEG-02`, 2026-11-15):** `tools/ffmpeg/approved_decoders.txt` says what a bundle MAY contain; `gradle/ffmpeg-bundle.properties` (`decoders=`) says what the pinned bundle DOES contain. The unit tests hold each ABI's build records to the pin and the pin to the policy, so a decoder is allowed first, then built and published from `main` (the only ref the workflow publishes from), then declared by the pin, and `main` stays green in between. AC-3 (`ac3`, DEC-021) follows that order: (1) policy, verifier and tests; (2) a new bundle revision `r2` built from the same pinned FFmpeg n9.0.2 and published; (3) the pin, an AC-3 playback test on a device, and the notices. `verify_lgpl_symbols.py` now allows the AC-3 parser FFmpeg selects with the AC-3 decoder, and fails a library built without `eac3` that holds the tables only the E-AC-3 build links (for example `ff_eac3_mantissa_vq`; not the `ff_eac3_*` tables the AC-3 decoder carries anyway, which the tests name). | The workflow publishes only from `main`, so changing policy and pin in one change would leave `main` red until the release existed. Evidence: FFmpeg n9.0.2 `configure` (`ac3_decoder_select="ac3_parser ac3dsp bswapdsp fmtconvert"`, `eac3_decoder_select="ac3_decoder"`), `ac3dec_float.c` (`eac3dec.c`, which holds the hybrid transform, is included only under `CONFIG_EAC3_DECODER`), `eac3_data.c`. **Checked on the CI-built libraries (2026-11-15, pull request #202, FFmpeg n9.0.2, all three ABIs):** the decoders are `ac3`, `alac`, `pcm_alaw`, `pcm_mulaw`; there is no `ff_eac3_decoder`; none of the tables only the E-AC-3 build links (`ff_eac3_mantissa_vq`, `ff_eac3_gaq_remap_*`, `ff_eac3_frm_expstr`, `ff_eac3_bits_vs_hebap`, `ff_eac3_spx_atten_tab`) is present; the `ff_eac3_*` tables that remain are the ones `ac3dec_data.c` and `ac3tab.c` give the AC-3 decoder. The hybrid transform's own functions are `static` and could have been inlined, so the evidence that they are absent is the source gating plus the missing E-AC-3-only data, not a symbol name. All nine builds (7.1.5, 8.0.3, 9.0.2 by three ABIs) passed `verify_lgpl_symbols.py` with `ac3` allowed | Active |
| DEC-027 | **Fold brand mark (owner-approved, 2026-11-15, #214):** replace the aperture/play symbol with the circular Fold mark after app, launcher, launch-screen and branding previews. Keep the current in-app dark tile, sizes and adaptive foreground safe bounds; use a dedicated flat monochrome drawable for themed icons. Canonical editable SVGs, PNGs, banner and repository store artwork must stay consistent. | Explicit owner approval after visual review. No runtime feature, privacy, permission or product-name change. Image generation informed the concept; final assets use native vector geometry. Preliminary similarity searches do not establish exclusivity or legal clearance. See `docs/BRANDING.md` for scope and change impact. | Active |
| DEC-028 | **No built-in network shares, casting or TV version (launch audit `ADD-06`, `ADD-07`, 2026-12-30):** Aptura keeps its promise of no `INTERNET` permission (DEC-012), so the SMB/NAS/HTTP candidate of DEC-001 is dropped, not postponed, for as long as that promise stands. A network drive is reached through another app's `DocumentsProvider` in Android's file picker. DEC-005 stays: phones and tablets, no Android TV launcher entry; every screen has to work with a keyboard, which is what a TV version would need first. Settings, `docs/FEATURES.md` and the store listing say so. Playing through a real share app is not verified yet (`docs/DEVICE_CHECKLIST.md`) | A clear answer costs less trust than a half-working client; a TV version needs its own input and test matrix | Active |
| DEC-029 | **Media3 moves to 1.11.2 and stays close (launch audit `IMP-02`, 2026-12-30):** Media3 had been held at 1.5.1 because the FFmpeg audio classes are vendored from the same tag (DEC-025). The rule from here on: never more than two minor versions behind the latest stable Media3, classes, JNI source and version in one step (`VENDORED.md`). The old native bundle (r2, built from the 1.5.1 glue) has the same native method names and signatures, so it runs with the 1.11.2 classes until bundle r3 is published. The app keeps its own VobSub parser and accepts SubRip timecodes that Media3 now refuses (`LenientSubripParser`). Media3's exported `BluetoothValidationActivity` is left out of the manifest: the app exports nothing unapproved, so Android 16 and 17 may not list it as a player on some Bluetooth devices, as before | Six versions of playback fixes were out of reach, and each skipped version made the next move bigger | Active |
| DEC-030 | **Agents merge changes to the checks without a second look: accepted risk (launch audit `IMP-13`, 2026-12-30):** agents merge on green checks (AGENTS.md), and that includes pull requests that change the checks themselves. A rule that held pull requests touching `.github/`, `tools/` or the invariant tests until the owner approved them in a GitHub environment was merged (#314) and withdrawn the same day, before it was ever in force: the owner runs the project through agents and asked the agent to manage approvals and decisions as lead developer. What still guards the checks: `verify` and `connected` are required on `main`; the invariant tests and the release checks run on every pull request; AGENTS.md forbids weakening a check, test or workflow to get green and asks a pull request that changes one to say so; checks carry tests for their own failure paths. Revisit when a second person joins the project. #314 holds a design for it (a `pull_request_target` workflow whose wait is an environment with a required reviewer, because required reviews cannot work while every pull request comes from the owner's account), but that workflow failed to start on every run and was never debugged, so treat it as a sketch | A rule that waits for a tap from an owner who does not review pull requests either blocks the work or is tapped unread; neither protects anything | Active |

### 1.2 Architecture decisions (ADR) — canonical in doc 08 §ADR

Pointer table (details, alternatives, consequences in doc 08; several are *provisional* until B0 spikes):

| ADR | One-line | Posture |
|---|---|---|
| ADR-001 | Media3 as playback core | Provisional until RQ-01 |
| ADR-002 | Kotlin + Compose with D1 spike gate | Provisional until RQ-13 |
| ADR-003 | Subtitle path Media3-native; libass gated by RQ-06 | Provisional until RQ-06 |
| ADR-004 | Room (library) + DataStore (settings) | Settled |
| ADR-005 | Hilt DI | Settled |
| ADR-006 | Coil images | Settled |
| ADR-007 | No third-party telemetry/crash SDK in R1 | Settled (product-level) |
| ADR-008 | minSdk 26; target API per Play deadlines (`recheck`) | Settled draft |
| ADR-009 | arm64 required; v7 decision at build spike (RQ-14) | Provisional until RQ-14 |
| ADR-010 | Self-built LGPL FFmpeg **audio** ext; no bundled video/AAC decode | Gated by L1 (legal) |
| ADR-011 | No network stack at all in R1 | Settled (mirrors DEC-012) |
| ADR-012 | Packaged flags; no remote config | Settled |
| ADR-013 | WorkManager for batch work | Settled |

### 1.3 Decision rule: industry practice first

**Rule (standing — binds every future decision).** Before a behaviour, default, interaction, or mechanism is designed from first principles, establish what shipping products in this category do and why. If practice is settled and our constraints do not conflict, **adopt it**. That is the default path, not a compromise, and it does not need further justification. If we deviate, the deviation is recorded with (a) the practice, (b) why it does not suit us, (c) who accepted it. Designing from scratch is legitimate only when practice is **absent**, **contradictory**, or **demonstrably worse** — and the entry must say which of the three applies.

**Why this rule exists.** It was adopted after the opposite approach produced three avoidable classes of error in one engagement:

1. **Auto-advance (Part 24).** The end-of-item default was set to *stop* by a reversibility argument. Research found every comparable product defaults auto-advance **ON** with a cancellable countdown, and that the one comparable which defaulted OFF reports the OFF default generates support load. The reasoning was not wrong in spirit — it applied the reversibility instinct to the wrong lever. See `research/autoplay_defaults.md`.
2. **Decoder labels (Part 26).** Q13 framed the question as technical *or* outcome language. Practice shows it is neither: every vendor pairs a technical term with a when-to-use sentence, and the one vendor shipping bare tokens carries a documented support cost. See `research/decoder_label_practice.md`.
3. **Invented constants (Part 27).** The rule had been applied to behaviour and mechanism, but not to *numbers* — which is where it is easiest to skip, because a plausible value does not feel like an invention. An audit of every constant found four invented ones (asymmetric 10 s/30 s seek steps, which turn out to be **Hulu's** ad-break pattern rather than the category default; a 3 s auto-hide timeout that overrode the documented default of the library we had already chosen; an undefined speed ladder; an unnamed sleep-timer ladder) plus one requirement that contradicted another about the same control. See `research/interface_defaults.md`.
4. **Platform contracts under-read (Part 28).** The rule had been applied to competitors and to our own library's *defaults*, but not to **the constraints the platform documents around the APIs we call**. PiP was specified as `setAutoEnterEnabled` plus an explicit path, without the documented 2.39:1–1:2.39 aspect clamp, the platform action truncation, or the source-rect/exit-transition behaviour. Layout was specified by *device* ("tablet: two-pane") where the framework documents *breakpoints by window width* — and "tablet" is not a breakpoint. Media3's documented rule that "previous" restarts the current item when position > 3 s was missing from the requirement entirely. **Reading the API name is not reading the contract.** See `research/platform_constants.md`.
5. **Gratuitous prompts (Part 29).** The rule had been applied to behaviour, to constants, and to API contracts — but never to **what we ask the user for**. Doc 05 specified requesting the notification permission "when background audio is enabled", while doc 04 correctly recorded that media-session notifications are *exempt* from it. We were about to show a system permission dialog that our own research file proves is unnecessary — precisely the cost our positioning exists to avoid (DH-3, DEC-008, DEC-012). **The adjacent lesson matters more than the fix: a platform exemption is a load-bearing invariant, not a fact.** The media-session exemption holds *only while we post no non-media notification*, so its condition is now written into the requirement — otherwise a future "scan complete" notification would silently convert a permission-free product into one that needs a permission. See `research/permissions_gestures_captions.md`.

**Method — how to establish "the practice" (desk-only, cheap):**
1. The vendor's **own help centre / official docs** `[V1]` — settings trees, option semantics, and, most importantly, **defaults**.
2. **Source, changelogs, prior art** `[V2]`.
3. **Reviews and forums** `[R]` — evidence of pain, never proof of behaviour.
4. Read the **option tree and its defaults**, not the marketing page.
5. **Count the vendor's own support burden.** If a vendor maintains support articles explaining its own labels, or third parties publish explainers, that is evidence *against* the pattern — not merely neutral.
6. **Audit our own constants, not just our behaviours.** The rule is easiest to skip on *numbers* — timeouts, step sizes, preset ladders, thresholds — because a plausible-looking value does not feel like an invention. Run a pass over every value in the specification (W8, Part 27: four were invented; one internally contradicted another requirement). The cheapest possible alignment is a number inherited from a stack we already chose: Media3's own `DEFAULT_SHOW_TIMEOUT_MS` is a better authority for our auto-hide timeout than any competitor's behaviour.
7. **Read the platform contract, not just the API name.** Every platform API we depend on documents constraints around its use — limits, clamps, truncation, defaults, and the *recommended* implementation. Audit those the same way as competitor defaults. Where the platform ships a **purpose-built implementation for our exact use case** (e.g. `androidx.core.pip.VideoPlaybackPictureInPicture` for video PiP), that is the sanctioned answer and hand-rolling becomes a deviation requiring justification. (W9, Part 28.)
8. **Classify the constant before inheriting or overriding it.** Two classes behave differently:
   - **Class A — invisible constants.** Timeouts, update intervals, tolerances, thresholds the user never forms an expectation about. **Inherit from the stack we already chose**; it was tested against real devices and we were not.
   - **Class B — learned interactions.** Seek increments, gesture step sizes, control placement — things the user has a **motor habit** for, learned in YouTube/VLC/Netflix rather than in our library. **Follow the product-level consensus**, even when our library defaults otherwise, and cite the consensus.
   Ask: *would a user notice this number, and would they already have an expectation about it?* This resolves what would otherwise look like inconsistency — we inherit Media3's 5 s auto-hide but deliberately do **not** inherit its 5 s/15 s seek increments.
9. **Ask what we require of the user, and check whether the platform exempts us.** Permission requests and dialogs are the most expensive thing a privacy-positioned product can spend. Before requiring anything, read the platform's **exemption list** — Android documents that media-session notifications are exempt from `POST_NOTIFICATIONS`, so the playback notification needs no permission and shows no prompt. Then **record the condition that keeps the exemption alive** (here: no non-media notifications in R1), because an exemption silently broken by a later feature is worse than a permission that was always required. (W10, Part 29.)

**Deviation protocol.** A deviation is not a defect, but it must be classified and visible. Use the table below; a deviation of material cost becomes an owner decision rather than a silent choice.

**Scope note — "best suited" ≠ "most common".** Where our constraints genuinely differ (licensing, Play policy, privacy posture, no-account architecture), copying practice would be wrong. The rule requires that the *conflict be named*, not that practice always win.

#### Classification of the current decision set

Reviewed 2026-10-19 against docs 02/02A and the W1–W8 research notes. "Deviating" rows are deliberate and are rechecked at each release gate.

| Decision | What shipping products do | Our choice | Classification |
|---|---|---|---|
| DEC-001 R1 = local-file player | VLC, Just, mpv-android, Nova are all local-first | same | **Aligned** |
| DEC-003 Media3 + self-built FFmpeg **audio** ext | Just Player ships exactly this stack (Media3 + FFmpeg audio extension) `[V1]` | same | **Aligned** (existence proof) |
| DEC-004 free / no ads | VLC, Just, Nova: free, no ads, donation-funded in this niche | same | **Aligned** |
| DEC-005 phones + tablets; TV out of R1 | VLC, mpv-android, Nova and Just all ship Android TV/box builds | deferred to R1.x | **Deviating — sequenced** (input model + test-matrix discipline; not refused) |
| DEC-008 no telemetry | VLC and Just position on "no ads, tracking or permissions" | stronger (no upload path at all) | **Aligned — exceeds** |
| DEC-011 MediaStore + SAF; never `MANAGE_EXTERNAL_STORAGE` | mpv-android ships a separate `allstorage` APK using it and keeps it off Play; Nova's all-files history is the cautionary case | never request it | **Deviating — justified** (Play policy + documented incumbent cost) |
| DEC-012 no `INTERNET` permission in R1 | VLC/Just include it for network playback | omitted entirely | **Deviating — deliberate differentiator** (verifiable trust proof) |
| DEC-013 store-only at R1; no sideload channel | This niche ships multi-channel (Play + F-Droid + GitHub + IzzyOnDroid + others) | Play only at R1 | **Deviating — sequenced** (DEC-009 defers the FOSS build; revisit at R1.x, see RSK-005) |
| FR-CTRL-017 end-of-item default | Auto-advance **ON** with cancellable countdown, scoped to a queue | adopted (Part 24) | **Aligned** (was deviating) |
| FR-LIB-015 resume semantics | Tri-state documented by Just Player; VLC ships an equivalent "Resume played videos" three-option setting `[V1]` | tri-state, Always default | **Aligned** |
| FR-PLAY-003 decoder labelling | Technical term **+** when-to-use description; `Auto` default; global setting + per-item override | adopted (Part 26) | **Aligned** (was open) |
| FR-PLAY-003 bounded fallback + restore | VLC does exactly this — one automatic fallback, previous setting restored | same | **Aligned** |
| File delete of user media | Just Player documents *delete file* as a post-playback action `[V1]` | R2 only; R1 is non-destructive | **Deviating — justified** (destructive capability deferred; R1 keeps "remove from library"; the ENDED surface keeps the action reachable per FR-CTRL-017) |
| FR-LIB-011 article-ignoring sort | Nova documents it | adopted, off by default | **Aligned** |
| FR-CTRL-001 auto-hide timeout | Media3 documents **5 s** (`DEFAULT_SHOW_TIMEOUT_MS`); other players do not publish theirs | now 5 s | **Aligned** (was deviating — Part 27) |
| FR-CTRL-002 seek steps | Symmetric **±10 s** default (VLC, YouTube, Netflix, Disney+); preset ladder 5/10/15/20/30/60 s; multi-tap accumulation | adopted (Part 27) | **Aligned** (was deviating). **Class B — learned interaction.** Note: Media3's *own* defaults are asymmetric (5 s back / 15 s forward), so asymmetry is not itself anomalous — what made our old 10/30 pairing Hulu's was the **1:3 ratio** (Part 28) |
| FR-CTRL-002 previous-item boundary | Media3 documents `DEFAULT_MAX_SEEK_TO_PREVIOUS_POSITION_MS = 3000`: "previous" restarts the current item past 3 s, jumps to the previous item within 3 s — near-universal media behaviour | adopted (Part 28) | **Aligned** (was missing entirely) |
| FR-PLAY-005 seek remapping | Media3 exposes `SeekParameters` with `toleranceBeforeUs`/`toleranceAfterUs`; documents the trade-off ("sync points faster but less accurate") | adopted as the mechanism; bespoke remap prose dropped | **Aligned** (was bespoke) |
| FR-PLAT-001 PiP | Platform ships a video-purpose-built implementation (`androidx.core.pip.VideoPlaybackPictureInPicture`); documents aspect clamp 2.39:1–1:2.39, action truncation, source-rect reuse on Android 12+ | adopted; hand-rolled params rejected | **Aligned — platform-sanctioned** |
| Layout & navigation component | M3 documents 600/840/1200/1600 with a navigation component per class; Android documents list-detail pane counts and state-preservation rules | adopted (Part 28) | **Aligned** (was device-based: "Tablet: two-pane") |
| FR-LIB-011 default sort | Platform **contradicts itself**: legacy `MediaStore.Video.Media.DEFAULT_SORT_ORDER` = `"title"`; modern `QUERY_ARG_MEDIA_STANDARD_SORT_ORDER` = `DATE_ADDED` **descending** | most-recently-added first — the modern path we actually query — with the contradicting constant recorded | **Deviating — justified** (Q14 closed, Part 28) |
| FR-LIB-011 default view density | M3 canonical **feed** layout: 1 column of cards at compact, 2 at medium, 3 at expanded, 4 at large | adopted | **Aligned** |
| Notification permission | Platform documents media-session notifications as **exempt** from `POST_NOTIFICATIONS`; no comparable local player is recorded requesting it for playback | not requested and not declared; R1 posts no non-media notifications | **Aligned — and it protects DH-3** (was deviating: doc 05 would have prompted) |
| FR-CTRL-013 edge gestures | Android documents `setSystemGestureExclusionRects` for precision edge gestures — capped at 200dp per side, uncapped while stickily hidden — and names SeekBar thumb dragging as the case that warrants it | mechanism adopted; the previous blanket ban removed | **Aligned** (was deviating from the platform's own solution) |
| FR-SUB-008 caption defaults | Netflix's published Timed Text Style Guides (42 cpl, 2-line max, white, language-specific cps) and professional subtitling houses | envelope-preserving defaults adopted; no claim of enforcement | **Aligned** (was unfalsifiable prose: "legibility-first") |
| FR-SUB-008 caption delegation | Just Player delegates styling to `CaptioningManager` — because Media3's `SubtitleView` does so automatically | adopted as the default for plain-text/CC tracks | **Aligned** (was hedged "where feasible", with no named conflict) |
| FR-PLAT-002 control surface | Platform derives media controls from `PlaybackState` on Android 13+; pre-13, up to five `MediaStyle` actions in insertion order | adopted; the action set is curated deliberately | **Aligned — platform-defined** |
| FR-CTRL-004 playback speed | YouTube documents the 0.25–2× ladder; Netflix caps at 1.5× and resets per title | ladder adopted; our custom range runs to 4× | **Aligned — deliberately wider** (no creator-relations constraint applies to a local-file player; YouTube's own blog records user requests for 3–4×) |
| FR-CTRL-009 sleep timer | YouTube: 10/15/20/30/45/60 min + end-of-item, with an **extend prompt** on expiry | adopted (Part 27) | **Aligned** (the ladder was missing) |
| ~~Default library sort order / view density~~ | Was **contradictory** across vendors — and the platform's own two APIs disagree with each other as well | **Resolved (Part 28):** most-recently-added first; M3 canonical feed column counts by breakpoint | **Closed** — see the two FR-LIB-011 rows above |

**Reading of the table.** Every *how* decision, every audited constant, every platform contract we depend on, and every thing we ask of the user is aligned, openly justified, or explicitly named as a deviation. The deviations are **scope sequencing** (TV, distribution, destructive file ops) or a **documented platform self-contradiction we resolved deliberately** (default sort order), rather than behaviour — so no deviation requires an owner decision at this time; each is sequenced in docs 15/16 or recorded above. After Part 29 **no item in the decision set is recorded as unsettled**, and the same holds for what we *require of the user*: no permission is requested that the platform exempts us from, and the condition preserving each exemption is written into the requirement that relies on it. That is not a claim that the specification is complete — it is the narrower claim that the **desk-research class of uncertainty is exhausted**: what remains (gesture swipe tuning, scrubber-preview behaviour, grid-density feel, resume thresholds, PiP and notification behaviour across OEM skins, foldable breakpoint behaviour) is **empirical**, and only device and beta work can settle it — and it is now routed, via RQ-15/RQ-16, rather than merely acknowledged (doc 17 §5; doc 18 Spec Gates).

---

## 2. Assumption register (canonical)

| ID | Assumption | Validation method | Status |
|---|---|---|---|
| ASM-001 | Primary users play personal local files (downloaded/recorded/copied) | W1 evidence; personas | Supported by research (provisional) |
| ASM-002 | Android-first economics favor R1 Android | W2/W4 evidence; DEC-002 | Provisional |
| ASM-003 | Local-first, no account, no mandatory backend | Doc 09 no-backend rationale | Validated by design (no server exists) |
| ASM-004 | Free/no-ads launch | DEC-004; W4 monetization analysis | Active (OD-3 confirmed — Part 38) |
| ASM-005 | **Solo AI Developer (Antigravity) + Product Owner (User)** — zero human engineers; AI executes all architecture, implementation, test suites, and scripts under pair-programming direction | OD-4 (owner directive, Part 40) | **Active (owner-validated — Part 40)** |
| ASM-006 | **No hard external date**; **minimal spend ceiling** ($0 engineering payroll; budget covers DEP-005 device lab + Play fees); sequential execution | OD-4 (owner directive, Part 40) | **Active (owner-validated — Part 40)** |
| ASM-007 | Shipping config uses platform/royalty-free decoders; unclear royalty → excluded/flagged | Doc 11 register | Active |
| ASM-008 | Incumbent pain clusters: ads/trust, reliability edges, subtitles, scan friction, low-end perf, bloat | W1 pain synthesis (doc 02 §5) | Supported |
| ASM-009 | **Targeted globally from Day 1 (Part 39, owner-validated): worldwide Google Play distribution, English UI baseline at launch + full multi-script subtitle support (Arabic RTL, CJK, Devanagari, Cyrillic), progressive UI translation additions; global compliance active** | W4; OD-5 | Active (owner-validated — Part 39) |
| ASM-010 | No DRM support; honest failure | DEC-006 | Active |
| ASM-011 | Target segment prioritizes trust/privacy/reliability over feature breadth | Positioning depends on it (docs 02/03); beta signals | **Core hypothesis to watch** |
| ASM-012 | Bundled audio decode is an enhancement; product survives its removal | Doc 11 §3.5 fallback design | Validated-by-design |
| ASM-013 | Typical large libraries ≈ ≤10k items; 50k is a stress case `[E]` | Doc 13 XL benchmark tier; support signals | Provisional |

---

## 3. Risk register (canonical, program-level)

Spike-scoped pre-registrations **RSK-08-01…04** remain authoritative in doc 08 §risks (Compose-on-D1, FFmpeg-legal gate, fallback readiness, ASS ceiling). This register adds program-level risks; L = likelihood, I = impact (L/M/H; `U` = unknown).

| ID | Risk | L×I | Mitigation | Owner | Status |
|---|---|---|---|---|---|
| RSK-001 | Engine conformance fails on mainstream corpus (RQ-01) | M×H | Time-boxed spike w/ pre-agreed thresholds; libVLC fallback pre-scoped; tier matrix absorbs gaps | eng | Open (B0) |
| RSK-002 | LGPL §6 relinking verdict negative (L1) | U×L | Doc 11 §3.5 fallback: ship without bundled audio decode; no launch dependency | owner+counsel | Open (legal) |
| RSK-003 | Expectation mismatch: "won't play my file" (HDR/DV/DTS-heavy content) → review damage despite honest tiers | M×H | Error taxonomy precision; Help pages; onboarding copy; claims discipline | product | Open (standing) |
| RSK-004 | D1 devices below UX bar on Compose/player | M×M | RQ-13 spike + hybrid fallback; de-scope ladder items | eng | Open (B0) |
| RSK-005 | Store friction: verification program, closed-testing clock, policy shifts, store-only distribution (DEC-013) | M×M | Start S1/S2/S8 early; "recheck before release" flags; appeal pack = compliance docs | owner | Open (ops) |
| RSK-006 | Name/trademark conflict (OD-6) | M×M | L6 legal clearance before listing; rename cost budgeted in spirit | owner | Open (legal) |
| RSK-007 | Incumbent copycat of positioning | M×L | Execution quality + documented trust proofs as the moat (doc 02 §8) | product | Accepted |
| RSK-008 | Subtitle edges (mojibake, ASS fidelity) erode the differentiator (see RSK-08-04) | M×M | RQ-06; corpus-driven testing; honest tiers; guided fixes | eng | Open |
| RSK-009 | Scope creep inflates R1 | M×H | One-way de-scope ladder (16 §5); R1.x gating; firewall rule | owner | Open (standing) |
| RSK-010 | Zero-telemetry blind spots delay defect discovery | M×M | Beta cohort, Play vitals, review mining, report bundles (14 §7) | quality | Accepted by design |
| RSK-011 | Annual OS behavior changes break storage/background/gesture flows | M×M | Maintenance model (15 §7); beta-season reviews; threat-model updates | eng | Standing |
| RSK-012 | Patent landscape shifts (HEVC terms, AV1 litigation) change cost calculus | L×M | Platform-decode-only posture insulates R1; quarterly rechecks (doc 11 §2) | owner | Accepted |
| RSK-013 | Storage variance (SD/portable) undermines scan expectations on low-end | M×M | MB-04 slow-storage profile; honest notes; degraded messaging | eng | Open |
| RSK-014 | Key-person concentration in small team | M×H | Docs-as-contract (this package); modular architecture; pairing on critical paths | owner | Open (standing) |
| RSK-015 | **Auto-advance default (FR-CTRL-017) is now evidence-based but the specific values are borrowed** — 10 s countdown and 2 h inactivity guard are adopted from Plex's documented defaults, not validated for our audience. A wrong countdown is mildly annoying; a missing inactivity guard would let the app play all night | M×M | Default ON only when a next item exists; countdown always cancellable; 2 h guard mandatory (not a setting default that can be silently dropped); both values configurable and covered by TST-QUEUE; re-check with beta cohort | product | Open (tuning only — **decision itself closed** 2026-10-19, research/autoplay_defaults.md) |

---

## 4. Dependency register (canonical)

Restated from doc 16 §3 (origin); canonical here for lookup.

| ID | Dependency | Blocks | Owner |
|---|---|---|---|
| DEP-001 | RQ-01/02/03 outcomes → ADR-001 lock | B3 start | eng |
| DEP-002 | Legal L1 (LGPL relinking) | Bundled audio ext | owner+counsel |
| DEP-003 | Legal L2 (AC-3/E-AC-3) | FR-AUD-007 add-back (R1.x) | counsel |
| DEP-004 | OD-4 (team/budget/time) | Calendar conversion of all sizes | owner |
| DEP-005 | Device-lab procurement | B6 benchmarks; TST-CMPT | owner |
| DEP-006 | Privacy-policy hosting + support channel | Store prereqs S4/S6 | owner |
| DEP-007 | Developer verification completion | Distribution | owner |
| DEP-008 | Closed-testing recruitment (12/14-day rule if applicable) | Production launch | owner |
| DEP-009 | RQ-06 ASS verdict | Subtitle tier commitment | eng |
| DEP-010 | RQ-08 billing-offline verdict | R1.x monetization option B | eng |
| DEP-011 | Designer engagement | B1 tokens/B5 polish/store assets | owner |
| DEP-012 | Patent/court watch (informational) | R2 planning only | owner |

---

## 5. Open-questions index

Detail lives in each source document; this index is for navigation. **Owner decisions gate the rest** — the top of the stack:

| Priority | Open item | Home |
|---|---|---|
| 1 | **DEP-005 device lab** (gates 11 spikes) + **B0.0 instrumentation** (`12A`) | 08B §3 / 12A |
| 2 | **L1** LGPL relinking verdict (gates only the optional audio ext) | 11 §5 / 11A |
| 3 | **B0 spike execution** (RQ-01/03/05/06/08/13/14…16) | 08 / 08A |
| 4 | ~~OD-6 candidate names~~ ✅ **Decided (Part 41)**: **Aptura** (pinned `applicationId = org.aptura.player`); clearance finalists: **Aptura**, **Caelis**, **Pellucis** | 00 §5 / 08B / 11A |
| 5 | Device budget (Q12-2), support staffing (Q14-5/Q16-3), hosting (OQ15-3/Q14-2) | 12/14/15/16 |

Full sets: doc 04 Q1–Q14 (Q12, Q13, Q14 closed) · doc 05 NQ1–NQ6 · doc 06 U1–U6 · doc 07 C1–C6 · doc 08 T1–T5 · doc 09 A1–A6 · doc 10 S1–S6 · doc 11 OQ-1…5 · doc 12 Q12-1…6 · doc 13 Q13-1…6 · doc 14 Q14-1…5 · doc 15 OQ15-1…5 · doc 16 Q16-1…5 · doc 02A CS-1…CS-7.

**Behavioural questions raised by W5 that are *not* owner decisions** (they need evidence, not preference): **CS-1, CS-2, CS-3, CS-5, CS-6, CS-7** (doc 02A §14). **Q12 and Q13 are both closed** — auto-advance was settled against six shipping products (`research/autoplay_defaults.md`, FR-CTRL-017), and decoder labelling against five (`research/decoder_label_practice.md`, FR-PLAY-003, which also resolves CS-4). Neither required an owner decision, because in both cases practice was settled and our constraints did not conflict (§1.3). **Q14 is also closed (Part 28)** — not by a consensus that does not exist, but by following the modern MediaStore path we actually query plus Material's canonical feed layout, with the contradicting legacy constant recorded rather than hidden. What remains open (CS-1/2/3/5/6/7, U2–U6, and the empirical items in doc 18) needs **device, beta, or brand input** — not more desk research.

---

## 6. Definition of Ready / Definition of Done

### 6.1 DoR — a feature may enter a build phase only with

1. FR(s) with acceptance criteria (doc 04); 2. UX states specified (doc 06); 3. tier honesty classification (doc 07) where capability-bearing; 4. architectural placement (doc 09); 5. privacy impact assessed against doc 10 inventory (no new data flow without doc 10 update first); 6. license impact clean or profiled (doc 11); 7. tests identified (doc 12); 8. benchmark method if claim-bearing (doc 13); 9. strings externalized-ready; 10. no unresolved dependency from §4 blocking it.

### 6.2 DoD — a feature is done only when

1. Implemented to spec incl. **all states** (empty/loading/error/limited per doc 06 §4); 2. tests green (unit + integration + UI where applicable) per doc 12; 3. accessibility checked (TalkBack label, font scale, contrast); 4. performance within budget or explicit waiver recorded; 5. no new dependency without license review entry (doc 11); 6. IDs preserved (no renumbering); 7. changelog line + help/annotation updated where user-visible; 8. evidence row created in doc 18; 9. registers updated if any DEC/ASM/RSK/DEP touched.

### 6.3 DoD — a release (R1) is done only when

Gate A + Gate B + staged Gate C (doc 12 §9); store prerequisites S1–S10 (doc 15 §4); claims audit (TST-VIS); benchmarks measured per doc 13; legal items resolved **or** their fallbacks executed (doc 11 §3.5); this register updated and ledger closed (doc 00).

---

## 7. Change process

**Trigger:** any change to scope, requirements, IDs, gates, or register entries.

**Change-impact template (mandatory fields):**

| Field | Content |
|---|---|
| Change | What changes (before → after) |
| Reason | Evidence or owner directive |
| IDs | FR/NFR/SCR/TST/ADR/DEC… touched; confirm none renumbered |
| UX | Screens/states affected (doc 06) |
| Data | Migration implications (doc 09) |
| Security/privacy | Doc 10 inventory/consent impact; if yes → doc 10 first then implement |
| Licensing | Doc 11 rows affected; forbidens database consulted |
| Tests | Suites added/amended (doc 12); fixtures needed |
| Claims | Copy/store impact (doc 07 §13 audit) |
| Risk | RSK updates; new RSK if applicable |
| Approvals | Owner (scope/DEC), eng lead (ADR/arch), quality lead (gates) |

**Versioning discipline:** document versions bump on material change; the 00 ledger's part log records each part of the engagement; **IDs are never reused** — deprecate with a note. "Recheck" flags (versions/policies/rates) must be re-verified at each release gate; failures to recheck block the gate, not the documentation.

**Register maintenance cadence:** updated at every release gate; full audit quarterly (per doc 15 §7); any silent scope change is a process defect (RSK-009).

---

## 8. Open questions (this doc)

None new. The register's own completeness is audited in doc 18 (gap audit), which also issues the final readiness verdict.
