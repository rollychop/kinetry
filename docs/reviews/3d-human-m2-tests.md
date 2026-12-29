# 3D human M1+M2: tester report (wip/3d-viewer 36bfa504 → wip/3d-viewer-tests)

Tests only; nothing in src/main touched. Bugs are `@Ignore("BUG: …")`. Each one was run un-ignored once and failed: core ones locally, feature/app ones on CI (run 52589707495 attempt 2 on 7aaa0cad: exactly the 2 feature bugs failed, every other new feature test passed; run 52593144782 on ebab9438: only the Licences bug failed, the rest of `:app` passed).

Commits: 7aaa0cad (tests, feature/app bugs un-ignored), ebab9438 (2 feature bugs ignored), 5946cd32 (Licences bug ignored). **CI green on 5946cd32** (Debug build run 52595445097: all unit tests, APK, screenshots).

Core suite locally (`tools/core-test`, v3 packs in build/h3d-test): **1289 tests, 0 failed, 4 skipped** (3 new bugs + 1 older strict-elbow ignore). Before: 1242.

Files (all new):
- `core/src/test/kotlin/app/klabs/kinetry/core/human3d/KMeshFuzzTest.kt` (6 tests)
- `core/src/test/kotlin/app/klabs/kinetry/core/human3d/ManifestEdgeTest.kt` (6, 1 ignored)
- `core/src/test/kotlin/app/klabs/kinetry/core/human3d/DeformerExtremesTest.kt` (4)
- `core/src/test/kotlin/app/klabs/kinetry/core/human3d/H3dStringsAndCreditsTest.kt` (6, 1 ignored)
- `core/src/test/kotlin/app/klabs/kinetry/core/render3d/CameraEdgeTest.kt` (10)
- `core/src/test/kotlin/app/klabs/kinetry/core/render3d/PacingEdgeTest.kt` (10)
- `core/src/test/kotlin/app/klabs/kinetry/core/render3d/PickEdgeTest.kt` (3, 1 ignored)
- `feature/human3d/src/test/kotlin/app/klabs/kinetry/human3d/Human3dPacksEdgeTest.kt` (8, 1 ignored)
- `feature/human3d/src/test/kotlin/app/klabs/kinetry/human3d/Human3dUiEdgeTest.kt` (14, 1 ignored)
- `app/src/test/java/app/klabs/kinetry/ui/Licences3dTest.kt` (2, 1 ignored)

## Bugs found (ignored tests)

| # | Test | What fails | Severity | Fix hint |
|---|---|---|---|---|
| T1 | `PickEdgeTest.aDoubleTapOnTheHairFocusesTheHead` | Double-tap on hair never focuses the head. Female ponytail tip from BACK → focus on segment 3 (spine3→neck, the upper back); from SIDE → segment 8 (the left upper arm); male short hair at the crown (above the scalp) from FRONT → ray misses → reset. (Known "ponytail tap misses", now with a test.) | Should | Raycast the hair (and eyes) parts too (their posed triangles via `partMatrix`); a part hit = head focus (`isHead`, head centre, 3×) |
| T2 | `ManifestEdgeTest.aV2BodyMustPinEveryMapTheLoaderOpensOnce` | `Human3dManifest.parse` accepts a v2+ body with no `albedo.ktx` in `textures`, a part whose `texture` isn't in `textures`, and a texture listed twice. `load()` then throws "no pin for …" only when the view opens (3D off for the session) after the download | Minor | In parse: v ≥ 2 needs albedo + skinmask + each part texture in `textures`, names unique |
| T3 | `H3dStringsAndCreditsTest.aGaitClipWithBrokenEventsIsRefusedAsAFormatError` | `GaitClip.parse`: a missing event throws `NoSuchElementException` (not `IllegalArgumentException` like every other bad clip); `to_r: 1.7` (outside the stride) is accepted | Minor (matters once gait rides in the pack) | `require` the four events present and in [0, 1) |
| T4 | `Human3dPacksEdgeTest.aDiskThatFillsMidDownloadSaysNotEnoughSpace` | An IOException with ENOSPC during the body download is retried as a network drop, and after `MAX_ATTEMPTS` ends as `"paused: …"` → `H3dError.NETWORK` ("check your connection") instead of `SPACE`. Simulated with the stream's IOException (the real write throws the same type) | Should | In the worker, map an IOException whose message has ENOSPC / "No space left", or `usableSpace` < remaining bytes, to `"space: …"`, and don't retry it 10 times |
| T5 | `Human3dUiEdgeTest.aPausedViewStaysPausedAcrossProcessDeath` | After activity re-creation (process death), a paused view plays again; half speed and the camera angle/zoom also reset. `ViewerController` is in `remember(clip)`. Rotation is fine (MainActivity handles orientation config changes); full screen and the setup card's picked body do survive (tests pass) | Minor | Keep playing / half / yaw, pitch, zoom in `rememberSaveable` and seed the controller from them |
| T6 | `Licences3dTest.theGnmRowNamesThePinnedRelease` | Licences → "GNM Body (3D person)" row says version **human3d-v1**; the app downloads **human3d-v3** | Minor | Use the manifest's release (or drop the version) |

## What passes (covered now)

- **kmesh reader** (synthetic v2/v3 files built field by field): every truncation length (and cut + fake `KEND`), every single-byte flip to 00/ff/7f/80, versions 0/1/4/99/65535, flags, swing kind 1 in v3 / 2 in v2 / 3, counts 0/65536/2³¹/2³²−1 (vertices, indices, bones 0/256, correctives 513/65535, corrective verts > V or negative, contact field count), NaN/±Inf in bounds, bone bind, twist fraction, contact, smooth_rounds/lambda, corrective scale, hinge lo/key/hi, sigma, swing samples and coefs, out-of-range weights/joints/segments/indices/parents/hold/verts order, trailing bytes: always `KMeshFormatException`, never anything else, no large allocation.
- **Manifest**: versions 0/−1/4/1000/missing, zip over 2.5 MB/0/−1/2⁷⁰, probe over 64 KB, LOD over 16 MB/0 tris/256 bones, no LODs/bodies, heights 1.0/2.5, URLs (none, foreign mirror, other release, `..`, query, other repo), release name with a slash, key ≠ sex, third body, non-kmesh LOD, unknown part, missing hair, bad skin colour; 300 random structural edits only ever throw `Human3dPackException`.
- **Deformer at extremes** (F/M, LOD0/LOD1): knee 165, hip flexion 140 + abduction 30, arms straight up, arms across, elbow 160 + pronation 180, everything at once, a 180° antiparallel arm swing, all fixture poses: no NaN, normals unit (±1e−3), nothing over 1.6 m from the pelvis, shape weights in [0, 1]. Clip times −3, +1000 and +10⁶ periods give the wrapped pose (< 1e−6). Loop wrap on the mesh: no pop (one vsync each side agrees to 1 mm, step ≤ 5 mm). Sole vertices slide ≤ 4 mm through every squat clip.
- **Camera**: facing correct at −200…+200 turns; presets and reset take the short way (≤ 180°) after ±120 turns and land on their yaw/pitch; a 10,000°/s fling caps at 720, ≤ 12°/frame, stops < 5 s; 2,000 random pinches (factors 0, 1e−6, 1e6, +Inf, fingers off screen), drags, targets, presets, flings at aspects 0.45/1/2.2: zoom 0.6–3, pitch −5…85, target inside the cylinder, eye never inside it, all finite; pinch point stays under the fingers (≤ 5e−3 NDC, 40+ views); zooming out to 1× always comes home; reset from any state (follow, fling, zoom focus) in < 90 frames or instantly, and a late follow point moves nothing; a drag mid-glide holds yaw while zoom finishes; the pick ray hits its pixel at 0.5/2/5 m; aspects 1e−4…5000 keep the view finite.
- **Pick**: a knee picked mid-descent from the side is followed through 1.5 loops (segment 15/16/19/20), eye outside the cylinder every frame; Reduce motion picks jump (no glide).
- **Pacing/thermal**: 60 cap at 60/90/120/144 Hz draws 60/45/60/48 fps; 30 cap draws 28.8–30; ±0.9 ms vsync jitter at the 30 cap never leaves a 3-vsync gap; `FramePolicy` for thermal 0–6 × saver × tier; `RenderTier.auto` at 2.0/2.999/3.0/8 GB and low-RAM; SEVERE heat holds the time, the clock sleeps, a drag still draws, cooling resumes from the held time (≤ 0.1 s); a 10-minute background gap jumps ≤ 0.1 s; a backwards vsync clock neither rewinds nor stops drawing; 20,000 frames at half speed stay in [0, period); every input wakes the GL thread once; reset vs double-tap in the same frame; Reduce motion shows the deepest frame and jumps presets.
- **Packs (Robolectric, real v3 packs)**: a dropped connection retries and resumes with `Range` from the cut byte (probe not refetched, tmp empty); a pin mismatch on every try → retry once → `CHECK`, nothing kept; URL guard off → no request; Delete during a download → worker fails before the body request, no files left; Delete while the view has the body loaded → next load throws IOException (no stale cache), re-download fetches both files; Wi-Fi only = `UNMETERED` + storage-not-low, "Use mobile data" → `CONNECTED`, one unique work, Cancel → IDLE; nothing touches the network before a tap.
- **UI (Robolectric)**: a failing load falls back to the drawing, sets `failedThisSession`, the 3D tab then shows the note and doesn't retry; an earlier failure keeps other squats on the drawing; no GLES 3 → no tabs, no download; TalkBack has turn ±, zoom in/out, all 5 "Show from" presets and Pause, no duplicate labels, every action handled, the description then says "Paused." and the action says Play; full screen and the setup card's picked body survive process death; Settings: body switch asks (no download) then downloads on tap with the Wi-Fi setting, tone/quality/Wi-Fi saved, Delete removes and says so (None installed), Cancel while running, all 3 credits shown; the store reads unknown body/quality and tone 9/−4 as defaults/clamped.
- **Strings/credits**: EN/HI same 79 keys, same placeholders, Hindi has Devanagari everywhere but "3D" and "¾"; every `R.string` the module uses exists; EN and HI credits name GNM, MakeHuman, Poly Haven (as the manifest does); walk/jog carry the Carter 2024 CC BY 4.0 credit and parse refuses it missing; no exercise archetype maps to a non-squat clip unless the 3D credits name Carter (today: none), and no gait JSON is in main resources.

## Not testable here / notes

- GLES 3 missing on a real phone, EGL MSAA fallback, GL-thread watchdog, thermal listener on a device: not in Robolectric (no GL); covered only by logic tests above and real-phone checks 74–83.
- Storage full **before** the tap (the `2 × size` free-space refusal → `SPACE`) can't be faked from the worker (it doesn't pass `freeBytes`); the mapping itself is covered by TileTest.
- Not a test, a note: H3dProgress has no body, so switching body in Settings while the other body downloads shows that download under the new body's name, then asks again.
- Settings credits omit the eyes/hair/brows (MakeHuman CC0, no credit required) that the manifest credits; fine legally, small mismatch.
- CI: known flaky `:core:update` PlayAppUpdater test failed once on 7aaa0cad (rerun passed past it).

## Fix round 1 (Dec 29; fixer)

`origin/wip/3d-viewer-tests` merged into wip/3d-viewer (fast-forward, 5946cd32); every `@Ignore("BUG …")` removed. Core suite locally: 1295 / 0 failed / 1 skipped (older strict-elbow). CI Debug build unit tests green on e75d5f03.

| # | Fix | Commit | Test now |
|---|---|---|---|
| T1 | Pick tests the hair cards and eyes (posed, bind-space ray, 5 % edge margin); a part hit focuses the head. The SIDE case now taps the ponytail's furthest-back point: its lowest point is hidden behind the upper arm from the side (body hit 4.85 m, ponytail 5.06 m), so a tap there is a tap on the arm. | 42e30edf | passes |
| T2 | Manifest v2+ needs albedo.ktx and skinmask.ktx pins, each part's texture pinned, no duplicate names. | ac94c2f3 | passes |
| T3 | GaitClip refuses a missing or out-of-[0, 1) event with IllegalArgumentException. | ac94c2f3 | passes |
| T4 | ENOSPC (message or cause) → `space:` at once, no retries; `errorOf` maps an ENOSPC "paused" message to SPACE. | 7a3a32c0 | passes |
| T5 | Play/pause, half speed and the camera saved across process death (rememberSaveable + `ViewerController.restore`). | 42e30edf, 7a3a32c0 | passes |
| T6 | Licences GNM version = the pinned manifest's release (BuildConfig at build time). | 44babfda | passes |
| — | Changed by design: `aLoadThatFailsFallsBackToTheDrawingWithANote` → `aLoadThatFailsRemovesTheFilesAndOffersTheDownloadAgain` (F2: a bad file isn't a phone problem). TalkBack test expects "Show from: <facing words>". Pacing test expects whole-vsync rates (90 Hz → 90, 144 Hz → 72 under 60). Strings test: only "3D" stays in English ("¾" is now "Angle"/"तिरछा"). | 7a3a32c0, e3e30f1f | passes |
| — | New: PacingEdgeTest (90/144 Hz gaps with jitter, refresh drop, owner hand-over), CameraInsetTest (band framing, pick ray with insets), TileTest (wait reasons, fetched body, FILES), Human3dPacksEdgeTest `aQueuedDownloadSaysWhyItWaits`. | | pass |
| Note | The tester's note (a download under the other body's name): the work is now tagged with its body and the card names the body it fetches. | 7a3a32c0 | TileTest |
