# M3 code review: camera form coach

Branch `wip/m3` at `75cf523`, diffed against `origin/wip/integrate`. Read against plan.md (Pose checking), design.md B7–B9, research-pose.md §2–§5 and real-phone-tests.md.

## Verdict: FAIL

1 blocker, 4 majors, 12 minors, 8 nits. The blocker and the majors must be fixed and re-reviewed before M3 can close.

## Checked and OK

- **ImageProxy:** always closed (`image.use {}`), and conversion runs inside `offer`, before the close.
- **Bitmap reuse:** safe, but for a different reason than the code comment gives. I checked MediaPipe's source (`BaseVisionTaskApi.sendLiveStreamData` → `AndroidPacketCreator.createImage` → `nativeCreateRgbaImage` → `CreateImageFrameFromBitmap`). It copies the pixels with `memcpy`, synchronously, inside `detectAsync`. So reusing `raw` and `upright` on the next frame is safe, even after the 600 ms busy timeout lets a second detection start.
- **Timestamps:** strictly increasing. `lastTs + 1` is used when the clock hasn't moved, and `lastTs` only advances on frames that were actually sent. The analyzer instance lives in the ViewModel, so this holds across camera flips.
- **Rotation:** the matrix is correct for 90, 180 and 270 (translate by h, by (w, h), and by w). `ViewMapper` covers FILL_CENTER correctly (max scale, equal crop on both sides). Mirroring happens only at draw time; the bitmap is never mirrored, so anatomical sides stay correct. The PreviewView `scaleX = -1` for "mirror off" matches the overlay's `mirror` flag.
- **Threading:** `CoachSession` and `SetupGate` are only touched on the single `kinetry-coach` executor. Results hop there through `onThread`, and a `RejectedExecutionException` after shutdown is swallowed.
- **Back-pressure:** KEEP_ONLY_LATEST, one detection at a time, and the feed is throttled to 33 ms while events are never throttled.
- **Saving:** standalone saves are idempotent (`savedUid` plus `idOf(uid)` inside one transaction). Camera results are linked to sets by (order, setIndex), with `source = CAMERA`. The player hand-back goes through the previous entry's SavedStateHandle and is cleared after use.
- **Strings:** en/hi parity is 666/666 (`app_name` is untranslatable), and every format argument matches.
- **Network and manifest:** INTERNET and ACCESS_NETWORK_STATE are removed with `tools:node="remove"`, and CI greps the merged manifest. `camera.any` is `required=false`. With one camera the coach flips to it; with none, it offers logging by hand.
- **R8:** `-keep class com.google.mediapipe.** { *; }` and `com.google.protobuf.**` cover what MediaPipe reaches through JNI (`FindClass` / field lookups) and protobuf-lite reflection. CI builds the minified release (see n5 for what is still missing).

## Findings

### Blocker

**B1. The landmarker's close and create are not confined to the frame thread: native use-after-free, and a leak.**
- **Where:** `CameraCoachRoute.kt:137-145`, `:191-194`; `CoachPipeline.kt:150`, `:159-179`, `:314-318`.
- **Problem, part 1 (crash):** `onCleared()` calls `pipeline.close()` on the main thread, while `PoseAnalyzer.analyze` → `offer` → `detectAsync` can be running on `kinetry-coach`. `clearAnalyzer()` does not wait for an `analyze()` call already in progress. In MediaPipe, `TaskRunner.close()` is not synchronized with `send()`. It ends in `graph.tearDown()`, which sets `nativeGraphHandle = 0`. A `detectAsync` racing with it calls `createImage` → `nativeCreateRgbaImage(0, bitmap)` before any started check. That is a SIGSEGV, which the `catch (e: Exception)` cannot catch. The stale-bind case in m6 widens the window.
- **Problem, part 2 (leak):** `landmarker` is a plain field, written on the main thread and read on the executor.
  - If the user leaves while the model is still loading, `close()` finds `landmarker == null`.
  - The queued `create` then finishes and `attach()`es a live graph that nobody closes.
  - Each quick open and close leaks one graph: about 6 MB of model, plus XNNPack threads.
- **Fix:**
  - In `onCleared`, run `executor.execute { pipeline.close() }` and then `executor.shutdown()`, so the close is ordered after any in-flight `analyze()` and after `create`.
  - In `attach()`, close the new landmarker at once if `stopped`.
  - Make `landmarker` `@Volatile` or confine it to the executor.
  - Bonus: MediaPipe's `close()` (`waitUntilGraphDone`) then no longer blocks the main thread.
  - Add a unit test with a fake `Landmarker` that records calls from different threads: close during `offer`, and close before `attach`.

### Major

**M1. Keep-screen-on is cleared when the coach is opened from the player, and again on the way back.**
- **Where:** `CameraCoachRoute.kt:314-318`; `PlayerScreen.kt:181-183`.
- **Problem:** both screens set `keepScreenOn` on the same `LocalView`, the activity's root ComposeView, and both reset it to `false` in `onDispose`. Navigation Compose disposes the outgoing destination after the transition, so the last `onDispose` wins:
  - Player → coach: the coach sets it to true, then the player's dispose sets it to false. The screen sleeps mid-set.
  - Coach → player: the same happens in reverse, so the screen sleeps during rest timers.
- **Fix:** use a reference-counted keep-on, for example Compose UI's `Modifier.keepScreenOn()` (1.8+). Or use a small helper that counts holders and sets the window's `FLAG_KEEP_SCREEN_ON` only while the count is above 0. Add it to real-phone-tests.md.

**M2. A 180° display rotation (landscape to reverse landscape) is never applied to analysis.**
- **Where:** `CameraCoachRoute.kt:445-451`, `:465`.
- **Problem:**
  - `MainActivity` handles `orientation|screenSize` itself, so `targetRotation` is updated only by `LaunchedEffect(orientation)`.
  - A 90° → 270° turn doesn't change `Configuration.orientation`, so the effect doesn't run. The analysis `rotationDegrees` is then 180° off: MediaPipe gets an upside-down person (detection collapses) and the skeleton is drawn upside down.
  - The first rotation is also read from `previewView.display`, which can be null before attach. It then falls back to ROTATION_0, which is wrong when the coach opens in landscape.
- **Fix:**
  - Register a `DisplayManager.DisplayListener` (or an `OrientationEventListener`, as the CameraX rotation guide shows) in a `DisposableEffect`, and set `targetRotation` on both use cases from `view.display.rotation`.
  - Read the initial rotation from `LocalView.current.display`, or `context.display` on API 30+.
  - Add "rotate 180° in landscape" to real-phone-tests.md row 7.

**M3. The whole coach screen recomposes on every feed update (up to 30 a second).**
- **Where:** `CameraCoachRoute.kt:295`, `:365-417`; `CoachScreen.kt:182-205`; `SkeletonOverlay.kt:62-78`.
- **Problem:**
  - `val feed by ...collectAsStateWithLifecycle()` is read at the top of `CoachContent`. Each publish rebuilds `CoachUi`, a new anonymous `CoachActions`, the `preview` lambda (so `CameraPreview` recomposes) and every chrome composable.
  - It also runs `CoachJoints.keyTriple` and `flagged` (with angle math) in composition, and passes `pose` to the `Canvas` as a parameter.
  - On a low-end phone, that composition work competes with detection on the CPU. The brief requires the overlay to read state in the draw phase.
- **Fix:**
  - Hand the overlay a `State<CoachFeed>` or a `() -> PoseFrame?` and read it inside the `Canvas` draw lambda, so only draw is invalidated.
  - Split the slow UI state (phase, countdown, reps, cue key, framing, segments, switchSides, holdSeconds rounded to seconds) through `derivedStateOf` or `feed.map { … }.distinctUntilChanged()`.
  - `remember` the actions and the preview lambda.
  - Compute `keyTriple` and `flagged` on the executor and put them in `CoachFeed`.
  - Check with Layout Inspector recomposition counts: the chrome should recompose only on a rep, cue or phase change.

**M4. A double tap on a leaving action pops the back stack twice.**
- **Where:** `CameraCoachRoute.kt:375-377`, `:405-412`; `KinetryApp.kt:429-437`.
- **Problem:** Save (player origin), Save (standalone, after the save returns), Discard, Close and "log by hand" each call `nav.popBackStack()`. A second tap during the exit animation is still delivered to the outgoing destination:
  - `onPlayerSet` would write the set into the screen under the player and pop the player itself, throwing the user out of the workout.
  - The standalone save is idempotent, so the second tap reaches `onClose()` again and pops the screen under the coach.
- **Fix:** guard every leave with `dropUnlessResumed { … }` (lifecycle-runtime-compose 2.8+), or keep a one-shot `left` flag in the ViewModel. Keep Save disabled once the save has succeeded. Add a navigation test that taps Save twice.

### Minor

**m1. TTS audio focus is abandoned while the next cue is speaking.**
- **Where:** `CueSpeaker.kt:95-100`, `:111-115`.
- **Problem:** `QUEUE_FLUSH` stops the previous utterance. Its `onStop` arrives on a binder thread after the new `speak()` has started, and `release()` then abandons the focus the new cue needs, so music stops ducking. Every utterance uses the same id, `"cue"`.
- **Fix:** give each utterance an increasing id, abandon focus only when the finished id is the latest one, and check what `requestAudioFocus` returns.

**m2. A failed TTS start is silent.**
- **Where:** `CueSpeaker.kt:84-105`; `CameraCoachRoute.kt:340-346`.
- **Problem:** if there is no engine or init fails, `ready` stays false. The voice control still reads On, so the user gets no voice cue. The cue haptic is also skipped, because it fires only when `!voiceOn` (and `tick()` is Full-level only).
- **Fix:** expose a `failed` state. Show a line in the setup card ("Voice isn't available on this phone"), and treat voice as off for the haptic fallback.

**m3. Detector errors latch the wrong way.**
- **Where:** `CameraCoachRoute.kt:300`; `CoachPipeline.kt:198-201`.
- **Problem:** a single transient error before the first result shows the error screen for good, because `_error` is never cleared. Once a pose has been seen, continuous errors never show at all.
- **Fix:** clear the error on each result, and show the error screen when there has been no result for about 3 s and the last error is recent.

**m4. A detection in flight at End is thrown away.**
- **Where:** `CoachPipeline.kt:182-186` against the comment at `:204` and commit 91e1fff.
- **Problem:** `onResult` returns when `stopped`, so a frame handed over before End but answered after it is dropped. That can lose the return frame of the last rep.
- **Fix:** let `process()` decide (it already ignores frames when ENDED, and `end()` is queued behind them), or keep a separate `closed` flag for `close()`.

**m5. A camera can be bound after the effect was disposed.**
- **Where:** `CameraCoachRoute.kt:454-498`.
- **Problem:** if `onDispose` runs before the provider future's listener (quick flip, or Close during the first CameraX init), `provider` is still null, so nothing is unbound. The listener then binds anyway; while the entry is still alive, the camera keeps streaming.
- **Fix:** set a `disposed` flag in `onDispose` and check it at the start of the listener.

**m6. The permission retry picks Settings too eagerly.**
- **Where:** `CameraCoachRoute.kt:255-266`.
- **Problem:** `shouldShowRequestPermissionRationale` is also false after a one-time grant expires, or when the system dialog was dismissed. The user is then sent to Settings when a plain request would have worked.
- **Fix:** always `launcher.launch()` first. Only if the result is denied and the rationale is false, show the "open Settings" button.

**m7. The player hand-back doesn't name the move.**
- **Where:** `CameraLog.kt:23-30`; `Player.kt` (`logCameraSet`); `PlayerRoute.kt:96-100`.
- **Problem:** the set is logged to whatever `s.current` is when the player resumes.
- **Fix:** carry `entryKey` and `exerciseId` in the hand-back, and drop it (or ask) if they don't match.

**m8. The standalone camera set for `goblet_squat` is saved without its weight.**
- **Where:** `CameraCoachRoute.kt:178`.
- **Problem:** the only weighted move with a camera spec is logged as bodyweight (`weightKg = null`), which skews volume and PRs.
- **Fix:** prefill the last weight and allow an edit on the summary, or offer the camera for goblet squat only from the player.

**m9. Process death loses an unsaved set.**
- **Where:** `CameraCoachRoute.kt:100-195`.
- **Problem:** the ViewModel has no SavedStateHandle. If the app is killed while the summary is up, the coach comes back at setup with no trace of the set.
- **Fix:** keep the `CameraSet` JSON and an "ended" flag in the SavedStateHandle, and restore the summary from it.

**m10. Time in the background counts as active time.**
- **Where:** `CoachSession.kt:196`; `Player.kt` (`logCameraSet`, INTERVAL `durationSec = activeSec`).
- **Problem:** `totalSeconds = lastMs - firstMs` includes time with the app in the background or paused. `SetupGate` also jumps straight to LIVE after a background spell during the countdown, because its timer runs on frame time.
- **Fix:** sum frame-to-frame deltas capped at `gapMs`, and reset the countdown after a frame gap longer than `loseMs`.

**m11. Live regions are chatty.**
- **Where:** `CoachScreen.kt:539`, `:588`.
- **Problem:**
  - The live region sits on the `Text` inside `Crossfade`, so two nodes carry it during a cross-fade.
  - The setup framing line can re-announce every 300 ms, far more often than the 1.5 s cue debounce B9 asks for.
  - With voice on, TalkBack and TTS read the same cue over each other.
- **Fix:**
  - Put the live region on the card container, with `contentDescription` set to the current words.
  - Debounce the setup announcements to 1.5 s.
  - When voice is on and TalkBack is running, skip the cue's live region (TTS already says it) or skip TTS.

**m12. Allocations every frame.**
- **Where:** `PoseEngine.kt:101-120`; `SkeletonOverlay.kt:77-81`, `:150`.
- **Problem:**
  - `proxy.toBitmap()` allocates on every frame whenever `rowStride != width * 4`, which is common on some SoCs.
  - `Canvas(out)` is created per frame.
  - Each draw creates a `ViewMapper`, an `Array(33)` of offsets and a `PathEffect`.
  - `TextMeasurer.measure` runs on every new angle label, which misses its 8-entry cache.
- **Fix:**
  - Copy into a bitmap `rowStride / 4` pixels wide and crop with the rotation matrix's source rect.
  - Keep one `Canvas`.
  - `remember` the dash effect.
  - Round the label to whole degrees and cache its layout.

### Nits

- **n1. Misleading comment** (`PoseEngine.kt:77-81`). The comment says reuse is safe because "the result comes back before the next frame is converted". That is false once the 600 ms busy timeout lets a second frame through. Replace it with the real reason: MediaPipe copies the bitmap synchronously in `detectAsync`, as verified above.
- **n2. GPU setting missing** (`CameraCoachRoute.kt:130-132`). `vm.gpu` is never set and there is no GPU opt-in, though research-pose §2 says "opt-in GPU delegate". The performance tag always reads CPU. Either add the setting or drop the field.
- **n3. TTS details** (`CameraCoachRoute.kt:308`). The TTS engine is created and bound even when voice cues are off. `usesEnglish` is not snapshot state, so it only shows up because the screen recomposes every frame; it would be missed once M3 is fixed.
- **n4. Close blocks the main thread.** `landmarker.close()` blocks the main thread until the graph is done. The B1 fix removes this.
- **n5. Minified build never runs.** CI assembles the minified release but never runs it. Add a real-phone row ("release APK: open the coach, count 3 squats") or a minified instrumented smoke test that creates the landmarker. The keep rules keep all of MediaPipe and protobuf: safe, at some size cost.
- **n6. Preview and analysis can frame differently.** They are not tied with a `ViewPort` / `UseCaseGroup` (research §4.3 note). This is fine where both are 4:3 full-sensor; real-phone row 7 and the 16:9 phone should confirm.
- **n7. Back on an empty summary.** With nothing worth saving, Back still toggles the discard confirmation (`CameraCoachRoute.kt:356`). It should simply leave when there is no work.
- **n8. Missing real-phone checks.** real-phone-tests.md should add:
  - a 180° landscape flip (M2);
  - opening the coach from the player and returning, with the screen staying on (M1);
  - closing during model load, ten times, while watching memory (B1);
  - a phone with no TTS engine (m2).
