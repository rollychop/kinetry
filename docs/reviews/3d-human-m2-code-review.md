# 3D human M1 + M2: code review (wip/3d-viewer 36bfa504, incl. wip/3d-human)

Date: 2026-12-29. Scope: `git diff origin/main...origin/wip/3d-viewer` (151 files), focus core/human3d, core/render3d,
:feature:human3d, render3d.yml, manifest/pins, download/install. Read against reviews/3d-human-critique.md (R1, R8,
R10, R11, R12, R13, R17, M1/M2 accept), 3d-human-m1.md, m2.md, v2.md.

Ran locally: `fetch_test_packs.sh` (all 5 pins OK, runtime fixtures 8 poses, F 8,777 / M 8,704 verts, 38 shapes),
then core-test `*human3d*` + `*render3d*`: **pass** (exit 0, no failures).

## Verdict: FAIL (3 must-fix, then recheck)

The core is solid: deformer = runtime.py (LBS, hinge/swing correctives with the twist_3 parent rule, two-pass
contact with smoothing), KMesh/manifest/KTX/probe parsers check every count and bound (v ≤ 65535 so the u16 index
buffers are safe; RBF samples ≤ 255 fit the 256 scratch), 0 B per frame holds on the paths I traced, pins are
copied at build time and checked on download, install and every load, downloads only on tap, Wi-Fi only →
UNMETERED, resume/atomic install come from the tested PackDownloader, Delete is lock-safe against a running worker.
Two-sided body + `gl_FrontFacing` flip is consistent with the derivative TBN (back faces flip T, B and N together).
A2C keeps window alpha (colorMask a=false), cut shader only without MSAA. ETC2/EAC, RGB9E5 (filterable), R8 + MAX
blend are all core GLES 3.0, so no ETC2 fallback is needed; GLES 3 gate (`reqGlEsVersion`) + EGL fallback to the
drawing is in place. What fails is frame pacing on common panels and two robustness paths that turn a recoverable
problem into "3D off for this session".

## Must fix

| # | Sev | Where | Finding | Fix |
|---|---|---|---|---|
| F1 | Major | core/render3d/ViewerController.kt:136–138 | The cap is a min gap of 1/fps − 2 ms. On a **90 Hz** panel (very common on mid-range phones) the 60 cap draws every 2nd vsync = **45 fps**; on 144 Hz = 48 fps. Only 60/120 Hz are tested (ViewerTest:89–95). "Best smooth" misses on the phones most users have; real-phone 74's ≥ 45 is met only by luck. | Pace by vsync count from the measured period: n = max(1, round(refresh / cap)); if refresh/cap < 1.5 draw every vsync (90 fps on 90 Hz) or, better, call `Surface.setFrameRate(cap, FRAME_RATE_COMPATIBILITY_DEFAULT)` (API 30+) on the GL surface so the panel drops to 60. Add 90 and 144 Hz cases to ViewerTest. |
| F2 | Major | feature/human3d/…/Human3dUi.kt:287, 297 → Human3dUi.kt:177–180 | Any **load** failure (pin mismatch of a file on disk, zip read error, KTX/KMesh format error) calls `onFailed()` → `Human3d.failedThisSession = true` → "The 3D view couldn't start on this phone". It isn't a phone problem and there is no way back except finding Settings → Delete; it recurs every launch. Same for GL context loss (below). | Split the failure kinds: a `Human3dPackException`/`IOException`/format error from `load` removes that body's pack (`installedPacks.remove`) and shows the Setup card with `H3dError.CHECK` (Try again); only GL/EGL/shader errors set `failedThisSession`. Test: corrupt the installed zip → Setup with Try again, not Unavailable. |
| F3 | Major | core/render3d/ViewerController.kt:75–76, 129, 153; feature/human3d/…/Human3dSurface.kt:89–97, 104–106 | One controller serves two GL threads (inline TextureView + full-screen SurfaceView). `posed`, `time`, `lastFrame`, the camera and the single reused `Decision` are GL-thread state, but during a hand-over both threads can be in `frame()` (the old one stays visible until its surface is destroyed; `setVisible(true)` wakes via `hub` before `hub.target` switches). Effects: torn camera/time, and a fresh thread can get `pose = false` because the other thread consumed `posed = false`; while paused (Reduce motion starts paused, or SEVERE heat) its renderer has never posed and `draw()` throws "draw before pose" (HumanRenderer.kt:344) → 3D off for the session. | Make `frame()` single-owner: pass an owner token and return a no-draw decision unless it's the current owner (set when a thread becomes visible, cleared on stop), or guard `frame()` with the lock. Independently, force a pose per renderer: in GlRenderThread.doFrame `if (d.pose || !r.posed) r.pose(controller.time)` (expose `poseValid`). |

## Should fix (this round or TODO)

| # | Sev | Where | Finding | Fix |
|---|---|---|---|---|
| S1 | Medium | feature/human3d/…/GlRenderThread.kt:108–112, 119–120 | `EGL_CONTEXT_LOST` from `eglSwapBuffers`/`eglMakeCurrent` is treated as fatal → fallback for the whole process. It happens after some power events. | On 0x300E: release, recreate context + renderer once (assets are in memory), `controller.surfaceChanged()`; fail only if the second try fails. |
| S2 | Medium | feature/human3d/…/GlRenderThread.kt:139, 66 | `stop()` waits ≤ 500 ms; `start()`'s setup (8 programs + uploads) can exceed that on a low-end GPU, so surfaceDestroyed returns while EGL still holds the window (SurfaceView contract). `start()` also sets `running = true` after `stop()` cleared it. | Check `running` after setup (bail out if stop came); wait longer (e.g. 2 s) or split setup into steps that check a stop flag. |
| S3 | Medium | feature/human3d/…/Human3dPacks.kt:138, 262–263; Human3dUi.kt:169–173, 249; strings.xml:20 | Every ENQUEUED/BLOCKED state reads "Waiting for Wi-Fi…" with "Use mobile data this time": also when Wi-Fi only is off (no network at all), during retry backoff (up to 10 tries, hours), and when `setRequiresStorageNotLow` holds it (low storage: the SPACE error is never reached). | Report why it waits: Wi-Fi only → Wi-Fi text + mobile-data button; otherwise "Waiting for a connection…" (no button); storage low → the space text. `WorkInfo` constraints + `runAttemptCount` give this. Map "removed" to IDLE, not OTHER. |
| S4 | Medium | core/render3d/HumanRenderer.kt:457; PosedBody.kt:222 | Double-tap ray tests the body mesh only: a tap on the ponytail/hair (most of the back of the head) **resets** instead of zooming to the head (noted in m2.md as left). | Also test the hair cards (posed by `partM`, Möller–Trumbore in bind space with the inverse head matrix) or a head sphere at `hairCenter`; a hit focuses the head (segment 5). |
| S5 | Minor | feature/human3d/…/Human3dUi.kt:130; Human3dState.kt:316–318; Human3dSettingsScreen.kt:76, 158 | `tileFor` calls `installed()` / `downloadBytes()` in composition: each reads and JSON-decodes `installed.json` 2–4 times, on the main thread, on every recomposition (progress ticks every 250 ms). | Keep installed state in a StateFlow refreshed on IO (after install, delete, worker DONE). |
| S6 | Minor | core/render3d/HumanRenderer.kt:406 | `glGetIntegerv(GL_SAMPLES)` every frame (a sync point on some drivers). | Read once after `setup` (or pass `actualSamples`). |
| S7 | Minor | core/render3d/OrbitCamera.kt:417; GlRenderThread.kt:169 | Near 0.1 / far ≈ d + 12r + 20 with the 16-bit depth fallback gives ~2–3 mm depth steps at 3–4 m: soles vs floor (1.5 mm gap) and hair cards vs scalp can z-fight on that path. | Near = max(0.1, 0.3 × (distance − cylinder radius)) or tighter far; or prefer 24-bit depth without MSAA before 16-bit with it. |
| S8 | Minor | feature/human3d/…/Human3dUi.kt:290, 293 | Camera, play/pause and ½× live in `remember`: lost on rotation, process death and when the card scrolls out of the LazyColumn (TextureView torn down → full re-setup and camera reset on scroll back). | Save yaw/pitch/zoom/playing/half in `rememberSaveable` and restore into the controller; consider hoisting the controller above the LazyColumn item. |
| S9 | Minor | app/…/Licences.kt:108, 111; feature/human3d strings.xml:89; app/assets/licenses/3d-MakeHuman-CC0.txt | Stale credits: GNM entry says "human3d-v1" (packs are v3); MakeHuman is credited for "skin detail" only, but v2/v3 also ship its eyes, hair cards and brows (pack ATTRIBUTION.md and manifest credits say so). | Version "human3d-v3"; "MakeHuman system assets (skin detail, eyes, hair, brows)" in Licences, Settings credit and the txt. |
| S10 | Minor | THIRD_PARTY_LICENSES.md; tools/human3d licence gate | The repo now carries Bath CC BY 4.0 derived data (core/src/test/resources/human3d/gait-*.json, credit field without licence URL or "derived" note) and GNM-derived packs; THIRD_PARTY_LICENSES.md lists none of GNM, MakeHuman, Poly Haven, Bath. The gate never checks for an upstream GNM `NOTICE` file (Apache §4(d) requires reproducing it if present; I couldn't reach the repo from here). | Add the four to THIRD_PARTY_LICENSES.md (Bath: authors, title, DOI, CC BY 4.0 URL, "per-stride means derived"). Gate: record GNM NOTICE presence at the pinned commit and ship it in the zip + Licences if it exists. Before M3 plays gait: a test that any reachable GaitClip has a Licences entry and an in-view credit. |
| S11 | Minor | size gate 67ef78e5 | APK +222,406 B vs R17's 200 KB (AAB +197,680 inside). Gate (600 KB) passes. | Owner call: accept AAB as the R17 measure (what Play serves) or trim (e.g. strip Hindi/EN duplicate hint strings, move `bottomTime`/fit tables to the pack). Record the decision in HANDOFF. |
| S12 | Minor | core/update/src/test/…/PlayAppUpdaterTest.kt:96, PlayAppUpdaterBreakTest.kt:106 | Not in this diff, but it reddens this branch's CI: wall-clock 5 s `awaitUi` polling under Robolectric load. | 20 s budget, or drive with a TestDispatcher/`ShadowLooper.idleFor` instead of sleeping. |

## Nits

- Shaders.kt:126 → 130: `texture(uNormal)` after a non-uniform early `return` (implicit derivatives undefined in that quad); sample first or use `textureGrad`.
- OrbitCamera.kt:171: `zoomAt` uses `baseDistance`, not `distance()`; when the cylinder floor pushes the eye back the point under the fingers drifts.
- PosedBody.kt:58–61: a hash collision overwrites `key[k]`, so a later twin of the first vertex is not welded (rare; use the bits triple as key or chain).
- Human3dPacks.kt:164: the singleton `cache` keeps one body's assets (several MB of direct buffers) for the process lifetime; drop it on `onTrimMemory` or when the viewer leaves.
- WakeHub keeps the stopped thread (and its Surface) until replaced; clear `hub.target` in `onDestroyed` when it is that thread.
- ViewerUi starts `playing = true`; with Reduce motion the first 300 ms show Pause and TalkBack reads "Playing". Seed from `controller.playing`.
- debug-build.yml:72: `pip install numpy==2.2.6` is not hash-locked (the human3d pipeline is); use `--require-hashes` with a lock line.
- `actualSamples` is the requested count, not the config's (`eglGetConfigAttrib(EGL_SAMPLES)`).

## Checked, no finding

Deformer/correctives/contact vs runtime.py (code path + local parity tests); hinge parent-frame rule; swing RBF
normalisation (den ≥ 1); KMesh/manifest/KTX/probe fuzz bounds; URL pinning to the app's own release; zip entry
names; validate-before-install; worker lock vs Delete; no network before tap (fake fetcher test); offline load;
TalkBack description + Turn/Show from/Zoom/Play actions EN/HI; inline only horizontal drags; full-screen tap vs drag
(tap detector cancels on the outer handler's consumption in the Final pass); pick ray = view matrix basis and
current aspect; render3d.yml (boolean input only, persist-credentials false, output branch push).

## Fix round 1 (Dec 29, wip/3d-viewer; fixer)

Merged `origin/wip/3d-viewer-tests` (fast-forward to 5946cd32), un-ignored all 6 tester bugs. Core 1295 tests / 0 failed / 1 skipped (the older strict-elbow ignore). CI: Debug build unit tests green on e75d5f03; 3D render goldens 27/27 identical on e75d5f03 (goldens rewritten for the new light from bd957b3, bit-identical to its push run).

| # | Fix | Commit | Test |
|---|---|---|---|
| F1 | Pacing by whole vsyncs from the measured period (mean of the one-vsync gaps in a 16-tick window, so jitter averages out): every vsync when the screen is < 1.6× the cap (90 Hz under 60 → 90, never 45/60 mixed), else the nearest count (120 → 60, 144 → 72; 30 cap: 60/90/120 → 30, 144 → 28.8), min gap = n vsyncs − ½ vsync. API 30+: `Surface.setFrameRate(cap, COMPATIBILITY_DEFAULT)` on the GL surface whenever the cap changes. | e3e30f1f, 7a3a32c0 | PacingEdgeTest: `capsHoldAtEveryCommonScreenRate` (60/90/120/144 at both caps), `at90And144HzEveryDrawnGapIsTheSameWholeVsyncCountEvenWithJitter` (±0.7 ms), `aScreenThatDropsFrom120To60HzIsFollowedWithinTheWindow` |
| F2 | Load failures split: anything from `load` (pin, zip, KTX/KMesh format, missing file) → `discard(body)` (removes that body's pack, keeps the probe) → the 3D tab stays on the setup card with "The 3D files on this phone didn't pass their check, so they were removed. Download them again." (`H3dError.FILES`) and Try again. Only the GL thread's `onFailure` sets `failedThisSession`. | 7a3a32c0, 9fdf58ca | Human3dUiEdgeTest `aLoadThatFailsRemovesTheFilesAndOffersTheDownloadAgain` (replaces the old "falls back with a note"); TileTest |
| F3 | One clock owner: `ViewerController.claim/release(token)`, `frame(token, t)` returns a no-draw, no-tick decision to a non-owner; the frame body runs under a lock (camera, time, pose are owner-only). `GlRenderThread` claims when visible and set up, releases when hidden, stopped or failed; a renderer that never posed poses before its first draw (`r.posed`). The surface host no longer calls `surfaceChanged` across threads; `hub.target` set only for the visible thread, cleared on its destroy. | e3e30f1f, 7a3a32c0 | PacingEdgeTest `onlyTheOwnerMovesTheClockAndANewOwnerPosesFirst` (paused hand-over poses) |
| S1 | `EGL_CONTEXT_LOST` (0x300E) on swap: release, new context + renderer from the in-memory assets on the same window, `surfaceChanged`, frame again; a second loss fails as before. | 7a3a32c0 | no GL in Robolectric; real-phone 74 |
| S2 | `stop()` sets `stopping`; `start()` bails out after setup if it came, without taking the window; stop waits up to 2 s. | 7a3a32c0 | real-phone |
| S3 | `H3dWait` {WIFI, CONNECTION, SPACE} from WorkInfo (storage under Android's low line → SPACE; `UNMETERED` and no retry yet → WIFI; else CONNECTION); only WIFI offers "Use mobile data this time". Card: "Female body, 1.2 MB, waits for Wi-Fi." (and "…waits for a connection." / "…for free space on the phone."), Settings too. "removed" → IDLE. Work tagged with its body, so the card names the body being fetched. | 7a3a32c0 | Human3dPacksEdgeTest `aQueuedDownloadSaysWhyItWaits`; TileTest `fixRound1WaitReasonsTheFetchedBodyAndRemovedFiles` |
| S4 / T1 | Double-tap ray also tests the posed hair cards and eyes (`PosedBody.raycastPart`: ray into bind space by the bone's transpose, Möller–Trumbore both sides, 5 % barycentric margin: cards are thin); a nearer part hit focuses the head middle (segment 5, t 1, 3×). | 42e30edf | PickEdgeTest `aDoubleTapOnTheHairFocusesTheHead` un-ignored. Note: its side case tapped the ponytail's lowest point, which is behind the upper arm from the side (the ray meets the arm 0.2 m sooner, so a tap there is a tap on the arm); it now taps the ponytail's furthest-back point, which is in view |
| S5 | installed.json read once into a snapshot (dropped after install, delete, discard, worker DONE); the header primes it on IO; `load` still reads it fresh. | 7a3a32c0 | existing Delete/stale-cache tests |
| S6 | `GL_SAMPLES` read once per framebuffer. | 23ab37c4 | goldens |
| S7 | EGL configs try 24-bit depth at every sample count before 16-bit; near plane = max(0.1, min(0.3 × (distance − cylinder radius), ½ eye height)), far = d + 6r + 8. | 7a3a32c0, 42e30edf | CameraEdgeTest, CameraInsetTest, goldens |
| S8 / T5 | Play/pause, half speed, yaw, pitch, zoom saved with `rememberSaveable` (SavedView) and restored into a new controller (`restore`); `ViewerUi` seeded from the controller (the Reduce-motion "Playing" nit). | 42e30edf, 7a3a32c0 | Human3dUiEdgeTest `aPausedViewStaysPausedAcrossProcessDeath` un-ignored |
| S9 / T6 | Licences: "GNM Body v4 by Google (3D person)", version = `BuildConfig.H3D_RELEASE` read from the pinned manifest at build time (human3d-v3 now); MakeHuman row and txt name skin detail, eyes, brows, hair; Settings credits too (EN/HI). | 44babfda, 7a3a32c0 | Licences3dTest `theGnmRowNamesThePinnedRelease` un-ignored; H3dStringsAndCreditsTest |
| S10 | THIRD_PARTY_LICENSES.md: GNM Body v4 (Apache 2.0, modified), MakeHuman (CC0), Poly Haven (CC0), Carter 2024 Bath record 1341 (CC BY 4.0 URL, per-stride means derived). NOTICE: read-only job `licence-notice.yml` (run 52601831688) lists GNM's tree at 69a73d4e: no NOTICE file (LICENSE only), and the HF model has none (404): nothing to reproduce. | 49b9482c, 44babfda | — |
| S11 | Not changed: owner call (see HANDOFF). | — | — |
| S12 | PlayAppUpdaterTest/BreakTest on virtual time: `StandardTestDispatcher` + scheduler for the controller, store and timeouts; `drive {}` replaces `runBlocking`, `awaitUi` and the last-check wait step virtual time (10 ms × 2,000 rounds), no wall-clock deadline (1 ms real slack a round only past round 100). | bb91c5fe, 36a7700c | CI green |
| T2 | Manifest v2+: albedo.ktx and skinmask.ktx pinned, each part's texture pinned, no texture named twice. | ac94c2f3 | ManifestEdgeTest un-ignored |
| T3 | GaitClip: to_r, hs_l, to_l present, finite, in [0, 1). | ac94c2f3 | H3dStringsAndCreditsTest un-ignored |
| T4 | Worker: an IOException with ENOSPC / "No space left" (or its cause) fails at once as `space:` (no retries, tmp cleared); `errorOf` maps an ENOSPC message to SPACE too. | 7a3a32c0 | Human3dPacksEdgeTest `aDiskThatFillsMidDownloadSaysNotEnoughSpace` un-ignored |
| Nits | Normal map sampled before the early return; `actualSamples` from `eglGetConfigAttrib`; WakeHub cleared on destroy; ViewUi seeded. Left: `zoomAt` uses `baseDistance` (drift only when the cylinder floor pushes back), weld hash chain, assets cache on trim, numpy hash lock in debug-build.yml. | 7a3a32c0, 23ab37c4 | — |

## Recheck 1 (Dec 30, wip/3d-viewer 3f13a306; independent code reviewer)

Scope: `git diff 36bfa504..origin/wip/3d-viewer` (90 files: fix round 1, tests branch, v4 merge b7ba5bca, ao.ktx,
skin-edge paint). Ran locally: `fetch_test_packs.sh` (v4 pins: all 5 SHA OK, F 11,885 / M 11,889 verts), core-test
**1295 tests / 0 failed / 1 skipped** (old strict elbow). CI on 5f34cffc (last code commit; 3f13a306 is docs only):
Debug build (unit + Robolectric + screenshots + size gate) and 3D render goldens green.

### Verdict: PASS (no must-fix; 2 minor items for TODO or the merge commit)

| # | Status | Checked |
|---|---|---|
| F1 | Fixed | `vsyncsPerFrame`/`minGap` from the mean one-vsync gap (gaps < 1.5× the window minimum): 60 cap at 60/90/120/144 → 60/90/60/72, 30 cap → 30/30/30/28.8; every drawn gap the same whole count (min gap = n vsyncs − ½). A panel that switches rate after `setFrameRate` (90→60, 120→60) is followed: old short gaps make n = 1 or 2, so no frame is dropped while the window refills (worked through 11.1→16.7 ms and 8.3→16.7 ms by hand). `Surface.setFrameRate(cap, COMPATIBILITY_DEFAULT)` on API 30+ only when the cap changes, in runCatching (no effect on the inline TextureView's surface, harmless). PacingEdgeTest cases are real (±0.7 ms jitter, rate drop). |
| F2 | Fixed | Any `load` throwable → `discard(body)` (installed.json entry + file removed under the install lock, probe kept, cache and snapshot dropped) → Setup with `H3dError.FILES` + Try again; only GL `onFailure` sets `failedThisSession`. Test drives the real UI with a failing source. |
| F3 | Fixed | `claim/release/frame(token)` under `frameLock`; non-owner gets a shared all-false `idle` decision (never mutated). Claims happen on the GL thread when visible and set up (start, setVisible), release on hide/stop/fail; `release` ignores a non-owner. Inline `active = !full` hands over both ways; `hub.target` set only for the visible thread, cleared on its destroy (bound-reference equality is by receiver). A renderer that never posed poses before its first draw (`d.draw && !r.posed`). |
| S1 | Fixed | 0x300E on swap: renderer + EGL released, new context/surface from the cached config, `surfaceChanged`, frame re-posted; second loss fails. Assets reused safely (GL uploads don't move buffer positions). |
| S2 | Fixed | `stopping` checked after setup; stop's runnable runs after start's (same looper), so the window is always released; wait 2 s. |
| S3 | Fixed | WIFI/CONNECTION/SPACE from WorkInfo + `storageLow` (Android's 10 % / 500 MB line); body tag names the fetched body; "removed" → IDLE; card + Settings EN/HI. |
| S4/T1 | Fixed | `raycastPart`: column-major rigid inverse (transpose) is right, both-side Möller–Trumbore with 5 % margin, nearest of body vs part by distance (`hit[3]`); part hit → head segment, `focusPoint` pulls fully to the head anchor. Allocation-free. |
| S5 | Fixed | snapshot read once, primed on IO; `load` reads fresh. See R1-a. |
| S6 / S7 | Fixed | `GL_SAMPLES` once per framebuffer id (per renderer). 24-bit depth at every sample count before 16-bit; near = clamp(0.3 × (d − r), ≤ ½ eye height, ≥ 0.1), far = d + 6r + 8; off-centre band projection (rows 1 = b·y + c·w) matches `ray`/`zoomAt` (`bandY`, `fitAspect`). |
| S8/T5 | Fixed | SavedView via `rememberSaveable(clip)`, polled every 300 ms, restored with `restore` (jumps, target home). |
| S9/T6, S10 | Fixed | Licences row "GNM Body v4 by Google", version = BuildConfig.H3D_RELEASE parsed from the pinned manifest at build time (fails the build if missing) → human3d-v4; MakeHuman row/txt/Settings EN/HI name skin detail, eyes, brows, hair. THIRD_PARTY_LICENSES: GNM (Apache 2.0, modified, commit + HF revision), MakeHuman CC0, Poly Haven CC0, Carter 2024 Bath 1341 CC BY 4.0 with URL and "per-stride means derived", not yet in the app. `licence-notice.yml` is read-only on GNM (pinned commit + HF revision from inputs.lock, regex-checked SHAs, persist-credentials false); top-level NOTICE absent is what Apache §4(d) asks about. |
| S11 | Open (owner) | APK +241,010 / AAB +226,836 B over release-16 (v4 adds ~0.1–1 KB). |
| S12 | Fixed | PlayAppUpdater tests on virtual time; CI green. |
| T2–T4 | Fixed | Manifest v2+ pins albedo + skinmask + every part texture, unique names; GaitClip events present, finite, in [0, 1); ENOSPC (message or cause) → `space:` once, tmp cleared, `errorOf` maps it. |
| v4 | OK | Manifest VERSION 4 / VERSIONS {1..4}, ManifestEdgeTest refuses VERSION + 1; kmesh format unchanged (v3), so the fuzzed reader bounds stand; ao.ktx optional (pinned by SHA when listed, any tier, 1×1 white otherwise), released with the other textures, uniform per draw only; skin-edge paint: `skinLin` ≥ 1e-3 so the per-channel divides and the luma ratio are finite; highp FS. 0 B per frame holds (alloc test on v4). |

### Remaining (minor, not blocking)

| # | Sev | Where | Finding | Fix |
|---|---|---|---|---|
| R1-a | Minor | feature/human3d/…/Human3dUi.kt:~331 (`produceState … catch (e: Throwable)`) → `discard` | Every throwable from `load` deletes the body, including `OutOfMemoryError` (several MB of direct buffers on a low-RAM phone): good files are removed, the card asks for a download, and the next open fails the same way (download loop). | Discard only for `IOException`, `Human3dPackException`, KMesh/KTX format errors; an `Error` (OOM) → show the drawing with the unavailable note (or `failedThisSession`), keep the files. |
| R1-b | Minor | core/render3d/HumanRenderer.kt:364–371 | `draw()` writes the shared camera (aspect, fit, pick, follow point) outside `frameLock`. In a hand-over the old owner can still be mid-draw (its Decision came before the claim) while the new owner's `frame()` steps the camera: one torn frame on the surface being hidden, or the new surface's first frame using the old aspect. Rare and cosmetic. | Take `frameLock` (or a camera snapshot) for the camera part of `draw`, or skip the draw when `!controller.isOwner(this)` right before it. |
| Nits | — | — | (1) S5 snapshot: a disk read that straddles an install can store a stale list after `invalidate()` (a generation counter closes it). (2) S3: Wi-Fi only after a retry reads "waits for a connection" with no mobile-data button. (3) The watchdog's `glGetError` could see GL_CONTEXT_LOST (0x0507) before a swap reports it: count it as a context loss too. (4) ao.ktx format isn't checked like normal.ktx's (any ETC2/EAC uploads; the shader reads `.r`). Older nits as in fix round 1 (zoomAt baseDistance, weld hash chain, cache on trim, numpy lock). | TODO |

## Fix round 2 (Dec 30, integrator; wip/3d-viewer 8cb6094e, merged to main 7837ecb2)

| # | Status | Fix |
|---|---|---|
| R1-a | Fixed | `isPackFileError`: only `IOException` (incl. `ZipException`), `Human3dPackException`, `KMeshFormatException`, `TextureFormatException` remove the body's files (F2 path). Out of memory or any other throwable keeps the files and turns 3D off for the session (drawing + unavailable note). Tests: `aLoadThatRunsOutOfMemoryKeepsTheFilesAndShowsTheDrawing`, `fileAndFormatErrorsAreTheOnlyOnesThatRemoveTheFiles`. |
| R1-b | Fixed | `HumanRenderer.draw` = `aim` (camera writes: aspect, fit, pick, follow, view-projection; no GL) + `drawAimed` (GL). The GL thread calls `ViewerController.aim(token, renderer, w, h)`, which runs `aim` under `frameLock` only while the token owns the clock; otherwise the frame is skipped. 0 B per frame (no lambda). Test: `PickEdgeTest.onlyTheClockOwnerAimsTheSharedCamera`. |
| UI 14 nit | Fixed | `KtSegmented(disabledOptions = …)`: with GL failed the 3D segment is greyed (0.38) and not selectable. Test: `aGlFailureGreysTheThreeDSegment`. |

Core 1296/0 (1 old skip). CI green on 8cb6094e (Debug build: unit + Robolectric + screenshots + size gate; 3D render goldens).
