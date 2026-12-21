# M3 tests: camera form coach (tester report)

Branch `wip/m3-tests` (copy of `wip/m3`), tests only, no main code changed. Commits authored as Rohit.

## Added

| File | What it breaks | Tests |
|---|---|---|
| `app/.../camera/CoachPipelineRobustnessTest.kt` (JVM) | Detector refusing duplicate/older timestamps, duplicate results, late results while live and during the countdown, a result > 10 s old (clock-reset rule), results/errors after End and close, frames queued before End, executor already shut down, no detector (init failure), errors mid-stream (busy gate released), malformed results (0×0 image, 20 landmarks), conversion that throws, nobody → somebody, single-frame bystander, two people swapping every 4 frames, 5 s detector stall then resume, camera flip mid-set (turned round, 800 ms gap), startNow during the countdown | 18 (2 @Ignore BUG) |
| `app/.../camera/CoachPipelineEndToEndTest.kt` (JVM) | Through the real gate (no startNow), 1% landmark noise, 30 fps: squat, push-up, knee push-up, lunge (both legs, per-side counts), glute bridge, jumping jack, low-impact jack, shallow squats; forearm and high plank; 7 yoga holds; tree done both sides logs the shorter side; summary → `CameraSet` mapping each time | 13 |
| `app/.../camera/CoachAnnouncementTest.kt` (JVM) | A messy minute (noise, leaning, occlusion, half out of frame), 5 seeds: cue-card (polite live region) changes ≤ 30/min and ≥ 400 ms apart; spoken cues ≤ 30/min, ≥ 300 ms apart, same fault never repeated within 4 s; each rep announced once | 3 |
| `app/.../camera/ViewMapperEdgeTest.kt` (JVM) | All rotations × mirror × 7 analysis sizes (4000×10, 10×4000, 1×1, 1×3000…) × 3 views: centre maps to centre, FILL_CENTER covers and crops evenly, mirroring is a pure flip about the centre, quarter turns compose, anatomical left on the mirrored preview, cropped landmarks not in view, rotation snapping and refusal | 8 |
| `app/.../camera/PoseAnalyzerTest.kt` (Robolectric, native graphics, ImageProxy as dynamic proxies) | Strictly increasing timestamps with the clock frozen; dropped frames don't use up timestamps; every frame closed (dropped, no detector, conversion failure); each sensor pixel lands where `ViewMapper.upright` says for 0/90/180/270; padded rows fall back to `toBitmap()`; size changes mid-stream | 8 (1 @Ignore BUG) |
| `app/.../camera/CameraVoiceHapticsTest.kt` (Robolectric TTS + AudioManager) | Not ready before init, init error, QUEUE_FLUSH, audio focus MAY_DUCK and abandon on stop, no Hindi voice → `usesEnglish` + English words, Hindi voice used when present, English phone not flagged, voice toggled off mid-set, calls after shutdown; Haptics OFF / LIGHT / FULL | 11 |
| `app/.../camera/CoachViewModelSaveTest.kt` (Robolectric, in-memory Room) | Model can't start → `startFailed` (manual log offered); nothing saved before End or for an empty set; End twice; double tap on Save saves one session with source CAMERA and its camera result; second Save after success adds nothing; player origin hands back (no save), codec round trip; hold saved as seconds; older/newer hand-back JSON | 9 (1 @Ignore BUG) |
| `app/.../camera/CueTextHindiTest.kt` (Robolectric, `hi`) | Every `CueKey`, every framing line, every yoga cue on both sides (mirrored text) resolves to Devanagari; mirrored Hindi differs; spoken words = screen words, or whole English with no Hindi voice; every `coach_/camera_/cue_/framing_` string has a Hindi text (format-only `coach_of_target`, `coach_perf` excepted); a language without cues.json keeps yoga cues English without crashing | 7 |
| `core/.../coach/CoachNoiseSeedsTest.kt` (core) | Every coach at 1% noise over 8 seeds: 30 fps exact; 30 fps with 10% lost frames and 15 fps within 1 per 10 (check #4's bar); holds at 30 and 15 fps with 10% lost; standing still at 1–2% noise never counts | 8 (1 @Ignore BUG) |

## Results

- Core (`tools/core-test`): 414 tests, 0 failed, 2 skipped (1 new @Ignore, 1 existing `renderSheets`).
- App CI (`:app:testDebugUnitTest`, run 50725514187 on 42ab1ac): green. 214 unit tests (77 new), 0 failed, 4 skipped (the 4 new @Ignore'd bug tests); screenshot job green too.
- First CI run failed only the rotation test: Robolectric's host graphics store ARGB_8888 as BGRA, so the check now encodes position in channels that survive a swap.
- New: 77 app tests + 8 core tests = 85, of which 5 @Ignore'd (bugs below).

## Bugs (each has an @Ignore'd test that fails when un-ignored)

1. **`CoachPipelineRobustnessTest.aFrameConversionThatThrowsIsAnErrorNotACrash`** and **`PoseAnalyzerTest.aFrameThatCannotBeConvertedDoesNotThrow`**: `CoachPipeline.offer` calls `make()` outside its try, so an exception from the frame conversion (`ImageProxy.toBitmap()` on an unexpected format, an OOM creating the bitmap) escapes `PoseAnalyzer.analyze` onto the CameraX analysis thread: an uncaught exception, which crashes the app on Android. The frame is still closed. Fix: wrap `make()` in the same try and report via `onError`.
2. **`CoachViewModelSaveTest.aSecondSaveAfterTheFirstDoesNotCloseAgain`**: `saveStandalone` returns true again for a tap after the first save finished (it re-saves the same uid, which adds nothing), so the route calls `onClose` → `nav.popBackStack()` a second time and pops the screen under the coach. The `_saving` guard only covers taps during the save. Same pattern on the player path: `onPlayerSet` has no guard at all, so a double tap sets the result on the player's predecessor and pops the player too (the workout in progress). Fix: remember "saved/handed back" in the VM and return false after; or guard the pops on the entry's lifecycle being RESUMED.
3. **`CoachPipelineRobustnessTest.lateResultsDuringTheCountdownNeverCountItBackUp`** (low): `SetupGate` has no stale-frame check, so a result older than the last one during the countdown makes it jump back (seen 3,2,3,2,1,2,1,2,1), each a haptic tick and a TalkBack announcement. MediaPipe answers in order, so only a misbehaving detector triggers it; one line (`if (t <= last) return`) fixes it.
4. **`CoachNoiseSeedsTest.lowEndPhoneLosingFramesStaysWithinOnePerTen`** (tuning): on a 15 fps phone that also loses 10% of frames, at 1% noise the lunge flags 2 of 6 good reps as DEPTH no-reps on 1 seed in 8 (bridge and jacks miss at most 1). Not a code bug; the thresholds have little margin at low frame rates. Decide with real-phone check #4 on the low-end phone.

## Findings without a test (code reading)

- **Error before the first result is permanent.** `CoachContent` shows `CoachErrorScreen` when `detectorError != null && feed.pose == null` and returns early, which disposes `CameraPreview` and unbinds the camera, so no frame can ever clear it. One transient MediaPipe error on the very first frame ends the session. Only an error that persists should do this (e.g. no result within N seconds after an error).
- **Bitmap reuse after the busy timeout.** `PoseAnalyzer` reuses `raw`/`upright` on the claim that "the result comes back before the next frame is converted", but after 600 ms without a result the pipeline converts the next frame into the same bitmap while the old detection may still run. Safe only because MediaPipe copies the bitmap into its packet inside `detectAsync`; worth a comment, or allocate on that path.
- `CoachViewModel.gpu` is never set, so the performance overlay always says CPU.
- Error after close still sets `pipeline.error` (harmless now, since the summary has a pose).

## Margins measured (not failures)

- 1% noise (≈ 7 px at 720p): every rep coach exact at 30 fps on 8 seeds; holds ≥ 8 of 10 s at 30 and 15 fps.
- 1.5%: warrior II drops to 7.8 s of 10. 2%: mountain, warrior II, chair, triangle, goddess count 0 s (faults flicker, nothing persists), planks ~8.5–9 s.
- Standing still: no counts up to 2% noise; at 3% a still user collects DEPTH no-reps.
- A messy minute produced 11–17 cue-card changes (min gap 533 ms) and 8–11 spoken cues.
- Cobra stays untested on synthetic poses (rigid stick spine can't reach its targets, as in core's tests).

## Needs a real phone (add to docs/real-phone-tests.md where missing)

- MediaPipe itself: real timestamps, result order, error callback, GPU fallback, model load on low-end (checks 1–3, 14).
- Real jitter and occlusion vs thresholds, especially lunge and jacks at 15 fps (check 4); yoga holds under real noise (check 5).
- CameraX: actual rotationDegrees per device and orientation, `toBitmap()` fallback on devices with padded rows, front/back flip rebinding time (checks 6, 7).
- Double tap on Save (standalone and from a workout): the screen under the coach must stay (bug 2) (check 15).
- One detector error on the first frame (cover the lens at start, or start under heavy load): the coach must not get stuck on "can't start".
- TTS voices, ducking with music, TalkBack polite live regions in practice (checks 9–11).
- Channel order: Robolectric's host graphics store ARGB_8888 as BGRA, so the rotation test can only check positions; real RGBA order is covered by check 6 (skeleton on the body).
