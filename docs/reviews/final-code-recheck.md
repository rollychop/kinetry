# Kinetry final code re-check (wip/rc)

Branch `wip/rc` at `dcb230a`, which merges `wip/fix-polish` (`4d7599b`) and `wip/fix-cam` (`f91c08e`). The merge base is `42ab1ac`. The repo was not changed. The only throwaway copy is in `/tmp/kfinal`.

Paths are relative to `app/src/main/java/app/klabs/kinetry/`.

## Verdict: FAIL

**Counts:** 0 blockers, 1 major (new, at the camera's leave guard), 4 minors, 0 new nits.

One fix makes it PASS: the leave latch (X1 below). It is a small, local change.

## How this was checked

- **CI run 50739646958:** green, on head SHA `dcb230a`. It covers the unit tests, the debug APK, the shrunk release, the no-INTERNET check and the screenshots.
- **Core tests (run here, in a copy):** 423 tests, 0 failed, 1 skipped. The skipped test is `GlyphSheetTest.renderSheets`, which only runs on request.
- **Ignored tests:** no `@Ignore` is left in `app/src/test` or `core/src/test`. The 5 BUG tests from m3-tests.md now run, including the low-end tuning test.
- **The merge:** it was clean. `git show --remerge-diff` shows no conflict resolution. Six files were changed on both sides, and each was read for semantic seams:
  - `KinetryApp.kt`, `PlayerRoute.kt` and `PlayerScreen.kt`;
  - `ExerciseDetailScreen.kt`;
  - `values/strings.xml` and `values-hi/strings.xml`.

## Earlier findings

### m3-code-review.md

| # | Status | Notes |
|---|---|---|
| B1 Landmarker close/create off the frame thread | Fixed | The landmarker is closed on the coach thread. Details below the table. |
| M1 Keep-screen-on cleared on hand-over | Fixed | Holders are now counted. Details below the table. |
| M2 180° turn not applied | Fixed | A display listener updates the rotation. Details below the table. |
| M3 Whole screen recomposes per frame | Fixed | The skeleton reads the feed only while drawing. Details below the table. |
| M4 Double tap pops twice | Fixed, but the fix brings in X1 | `dropUnlessResumed` plus a one-shot `vm.leave()` and `done`. |

How each fix works:

- **B1:**
  - `onCleared` runs `executor.execute { pipeline.close() }` and then `shutdown()`.
  - The analyzer is bound to `vm.executor`, so the close is ordered after any `detectAsync` already running.
  - `landmarker`, `stopped` and `closed` are `@Volatile`.
  - `attach()` closes a late landmarker. It also covers the race where `close()` runs between attach's check and its write.
- **M1:**
  - `ui/kit/KeepScreenOn.kt` counts holders per root view.
  - The player and the coach both use it.
  - No raw `view.keepScreenOn` is left anywhere.
- **M2:**
  - A `DisplayManager.DisplayListener` sits in a `DisposableEffect(view)`. It is registered on the main looper and unregistered in `onDispose`, and it sets `targetRotation` on both use cases.
  - The first rotation comes from `view.display`, then `context.display` (API 30+), then `defaultDisplay`.
- **M3:**
  - The skeleton and the performance tag read `frames()` inside the `Canvas` draw lambda.
  - The chrome reads `feed.map { it.chrome() }.distinctUntilChanged()`, with hold seconds floored and the angles, pose and events left out.
  - Events arrive through a separate `SharedFlow`, so haptics and voice still fire.
  - The actions are `remember(vm)`.

**Minors m1–m12:**
- **Fixed (9):**
  - m1: utterance ids, with the focus held by the latest one;
  - m2: `voiceFailed`;
  - m3: a 3 s detector grace;
  - m5: a `disposed` flag;
  - m6: a plain request first;
  - m8: the last weight;
  - m9: the summary in the SavedStateHandle;
  - m10: gaps skipped;
  - m11: `announceCues`.
- **Partly (2):**
  - m7: the set now carries `exerciseId`, but not the entry key. It is dropped silently on a mismatch (see X3).
  - m12: the per-frame allocations are cached, but padded rows still call `toBitmap()` each frame.
- **Not fixed (1):** m4. `onResult` still returns when `stopped`, so a result that arrives after End is dropped (see X2).

**Nits n1–n8:** not re-checked one by one. n4 is fixed by B1, and n3 by the voice engine now being made only when voice is on.

### m3-tests.md bugs 1–4

All fixed:
- `make()` is now inside the try, and an OOM is caught too;
- the second Save does nothing;
- `SetupGate` ignores stale frames (`t <= last`);
- the low-end noise test runs and passes.

### int-code-recheck.md

| # | Status | Notes |
|---|---|---|
| N1 | Fixed | The disk draft is read when the player doesn't own the draft. `close()` clears only when it owns the draft and nothing is waiting. |
| N2 | Fixed | Save runs in `AppScope` (`saveScope`). Today and `load()` drop a draft whose uid is already saved. |
| N3 | Fixed | The SWITCH `TimerInfo` uses `pausedLeftMs == null`. |
| N4 | Fixed | `isTimed` skips a paused rest, and `restPaused` posts a paused notification. |
| N5 | Fixed | `PlayerSource.includesNext` is set when the workout is built and is used on save. |
| N6 | Fixed | `vm.useContent(content)`; the Today insight is keyed on `repo` and `names`. |
| M13 | Fixed (per commit `879f115`) | Not re-run here. |

Nits N7–N14 were not re-checked.

## Merge seams

- **Hand-back of the camera set:**
  - `KinetryApp` writes `encode(set, ex.id)`, and `PlayerRoute` reads `decodeFor(json, state.current.exerciseId)`. Both sides line up.
  - The set is logged through `act` → `persist`, so the draft and `ownsDraft` hold, and the polish side's `saveScope` save is unaffected.
  - The handle key is cleared after use.
  - Old JSON without `exerciseId` is still accepted.
- **Keep-screen-on:** `PlayerScreen` (polish side) has no leftover `DisposableEffect`, and the cam side's `KeepScreenOn()` is the only holder.
  - Player → coach: the count goes 1 → 2 → 1.
  - Coach → player: the count goes the same way.
- **The landmarker on the coach executor:** OK, as under B1. A restored summary closes the pipeline before any landmarker exists. See X4 for `retry()`.
- **DisplayListener:** registered and unregistered as a pair in one `DisposableEffect(view)`. The use-case holder is nulled on the camera effect's dispose.
- **Strings:**
  - Across `strings.xml`, `strings_camera.xml`, `strings_cues.xml` and `strings_data.xml`: 771 keys in `values`, 769 of them translatable, and 769 in `values-hi`.
  - None are missing or extra, and no untranslatable key is translated.
  - Placeholders match, and every plural has `one` and `other`.
- **Network:**
  - No HTTP clients, `URL(`, sockets or WebView anywhere in the code.
  - The only `https://` is the Play Store fallback in a VIEW intent.
  - INTERNET and ACCESS_NETWORK_STATE are removed with `tools:node="remove"`.
  - The model is the bundled asset `models/pose_landmarker_lite.task`.
  - CI's merged-manifest check is green.

## New findings

### Major

**X1. A leave tapped before the coach is RESUMED latches the one-shot guard and never pops. The user is then stuck on the coach.**
- **Where:**
  - `ui/camera/CameraCoachRoute.kt:471-475`: the route's `dropUnlessResumed`;
  - `:529-530`: `close` and `manual` = `{ if (vm.leave()) closeNow() }`;
  - `:686`: the player Save calls `vm.handBack()`, then `vm.leave()`, then the RESUMED check;
  - `:616-622`: the `BackHandler`, always enabled, which routes through `close()`.
- **Problem, the steps:**
  1. `vm.leave()` sets `left = true` before the route checks the lifecycle.
  2. Navigation Compose holds an incoming entry at STARTED until its enter transition ends: a `fadeIn` of `NAV_FADE_MS`. The same holds while the activity is paused.
  3. A Close, Back, "Log by hand" or error-screen Back in that window is dropped by `dropUnlessResumed`, but `left` is already true.
  4. Every later Close, Back or Discard then does nothing. The `BackHandler` swallows the system Back, so the user can't leave the screen, and the camera keeps running.
- **Problem, the save paths:**
  - **From the player:** `handBack()` marks the set done before the RESUMED check. If the check fails, the set is lost as well.
  - **Standalone:** if the app goes to the background while the save runs, `close()` is dropped after `done` is set. On return, Save returns false and every exit is latched.
- **How likely:** quickly pressing Back just after opening the coach by mistake is a common gesture.
- **Fix:**
  - Check `lifecycle.currentState.isAtLeast(RESUMED)` in `CoachContent` before `vm.leave()` and before `vm.handBack()`, or pass `dropUnlessResumed { if (vm.leave()) … }`, so the latch is set only when the pop really happens.
  - Optionally, have `onResume` reset `left` when the entry is still on screen.
  - **Test:** in a Robolectric nav test, tap Back while the entry is STARTED and then again after it is RESUMED. Expect one pop.

### Minor

**X2 (m4, carried). The final rep can be lost at End.** `CoachPipeline.onResult` returns on `stopped`, so a detection in flight when End is tapped is discarded. This can drop the return frame of the last rep.
- **Where:** `camera/CoachPipeline.kt:252-255`.
- **Fix:** check only `closed` there. `process()` already ignores ENDED, and `end()` is queued behind it.

**X3 (m7, partly). A mismatched hand-back is dropped silently, and a repeated move can take the wrong entry.**
- **Where:** `ui/player/PlayerRoute.kt:96-101`.
- **Problem:**
  - If the player moved on while the coach was open (for example, a between-move rest ran out in the background), the filmed set is dropped with no message.
  - The match is by `exerciseId` only, so a move that appears twice in one workout can take the set on the wrong entry.
- **Fix:** carry the `entryKey`, and show a toast ("Camera set not logged: you moved on") or ask.

**X4. `retry()` can load a second landmarker and leak the first.**
- **Where:** `ui/camera/CameraCoachRoute.kt:216-222`.
- **Problem:**
  1. The camera fails (`cameraFailed`) while the model is still loading. `attached` is still false.
  2. Retry queues a second `createLandmarker()`.
  3. The second `attach()` overwrites `landmarker` without closing the first, so one graph is leaked.
- **Fix:** keep a `creating` flag, or have `attach()` close the previous landmarker.

**X5 (m12, partly). Padded rows allocate every frame.** On devices where `rowStride != width * 4`, `proxy.toBitmap()` still allocates a bitmap per frame (`camera/PoseEngine.kt:112`). Real-phone check 6 or 7 should watch GC on such a device.

## Also checked and fine

- **Analyzer executor:** the analyzer runs on `vm.executor`. On dispose, `clearAnalyzer()` and `unbindAll()` run before the ViewModel is cleared.
- **Coach results:** results after `close()` are ignored, and work posted after `shutdown` is caught as a `RejectedExecutionException`.
- **Standalone save:** idempotent through `savedUid`, `done` and `_saving`, and it survives process death through the SavedStateHandle.
- **Player save:** `requestSave` runs in `AppScope` on `Main.immediate`. The draft writer has its own scope and drains after `writes.close()`, so `close()`'s `Clear` can't hang.
