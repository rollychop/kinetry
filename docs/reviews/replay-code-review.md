# Code review: motion replays (`wip/replay` e5ea54c vs `origin/wip/rc2`)

Reviewer pass, 2026-12-22. 63 files, +5401/−66. Core tests: `gradle -p tools/core-test test` green (exit 0).

## Verdict: PASS (no blocker). Fix 1–3 in the same pass if cheap; the rest can go to TODO.md.

M1–M7 are all in, and correct:
- **M1**: every non-stale frame the coach judged is written. Stale rule = `FrameTime.isStale` against the last *written* frame, the same as `CoachSession`. Chunks are cut on 2 s, on a clock reset or at 48 KB. There is no `targetFps`. The budget test is ≤ 200 KB/min.
- **M2**: `CameraResultData.recordingId` is `@Transient`. It is copied in `CameraLog.result` and written in `insertCameraResults`. Tests cover the player hand-back + draft, and that the export has no `recordingId` key.
- **M3**: the frame `t` delta is zigzag. A clock reset forces a cut, so each chunk starts from an absolute `t`. A test covers a mid-recording reset.
- **M4**: REP feature min/max are float32, with a jumping-jack round-trip test.
- **M5**: hold tenths and phase are stored per frame. The header has `oneSided` and `holdTargetSec`. Lost-form spans and SWITCH_SIDES are drawn, and there is a hold replay screenshot.
- **M6**:
  - Every file operation is posted on the single `kinetry-rec-io` thread, FIFO behind the chunks.
  - Save awaits `commit()`, and `open()` falls back to `.part`.
  - The TRUNCATED chunk bypasses the AtomicInteger bound.
  - `abort()` is called from `pipeline.close()` before END and from `onCleared` when not done.
  - The replay id has its own SavedStateHandle key.
- **M7**: the files go with deleteSession, deleteSet (at once), import REPLACE (after commit), Delete all and Delete all replays. Tests cover each.

Also checked and fine:
- **Format:**
  - Chunk len/CRC framing, and per-chunk keyframes (a pose-less first frame is handled).
  - Reader limits: chunk 256 KB, inflated body 1 MB, file 16 MB.
  - Header ≤ 64 KB, and the version byte is the only truth (newer → `NewerFormat`).
  - Unknown tags are skipped by length.
  - A bad chunk rolls back only itself, and a corrupt length ends the read.
- **Schema:** `app/schemas/.../2.json` has `recordingId TEXT`, and the migration test asserts a v1 row reads null.
- **Privacy:**
  - The recorder only ever sees `PoseFrame` + `CoachState`, and a test asserts it.
  - Files are in `noBackupFilesDir`, and both backup XMLs use explicit includes.
  - There is no INTERNET permission (`tools:node="remove"`).
  - Export is user-initiated SAF only, as the critique's S1 allows, and the privacy policy and Data safety say so.
- **en/hi parity:** `strings_replay.xml` has the same keys and plural items, and the format args match.
- **Playback:** silent, stops on ON_PAUSE, and opens paused under reduced motion.

## Findings

1. **Medium: a replay that hit a write error is still saved and linked.** Files: `ui/camera/CameraCoachRoute.kt:304-305` (`replayId()`), `camera/ReplayRecorder.kt:197` (`commit`).
   - Problem: when `ioFailed`, `finish()` completes with `null`, so the summary hides Watch. But `replayId()` falls back to `recorder.id` once the pipeline has ended. `cameraSet()` then carries the id, and `commit()` renames the partial `.part` to `.krec`, so the set links a file that has no END and no TRUNCATED record. The same happens if the write error came before any chunk landed.
   - Fix: in `commit()`, on the IO thread (the finish task has already run there), return false when `done.getCompleted() == null`. Or make `replayId()` use only `_replay.value` / the saved key when a recorder exists, awaiting `recorder.finished` in save and hand-back.
   - Add a test: `ioFailed` → the saved set has no `recordingId`, and the file is gone.

2. **Medium-low: the sweep deletes a `.part` that is still referenced.** File: `data/ReplayStore.kt:82`.
   - Problem: `.part` files older than 24 h are deleted whatever `referenced` says. Hand-back posts `commit()` asynchronously. If the app dies before the rename, the workout draft (and later the DB row) refers to a `.part`. `open()` plays it until the sweep silently deletes it a day later. `prune()` also never counts it, so the replay sits outside the 50 MB cap.
   - Fix: in `sweep`, rename a referenced `.part` with `commit(id)` instead of deleting it. Delete only unreferenced ones.

3. **Low-medium: a Save cancelled mid-way deletes a replay that was already committed.** Files: `CameraCoachRoute.kt:942` (`scope.launch { vm.saveStandalone… }` in the composition scope), `:461-470` (`onCleared`).
   - Problem: Back or system back during Save cancels the coroutine after `commitReplay()` and before `markDone()`. `onCleared` sees `!done`, so it runs `abort()` + `discard()` and deletes the `.krec`. If `training.save` had already committed, the row points at a missing file. The button only hides, but the replay is lost.
   - Fix: run the save in `viewModelScope` with the DB write + `markDone` under `NonCancellable`. Or record a `committedId` and skip the delete in `onCleared` for it; the 1 h orphan sweep covers a real orphan.

4. **Low: deleting replay files can run on the main thread.** File: `data/TrainingRepository.kt` (`deleteSession`, `deleteSet`, `import`, `deleteAll`, `deleteAllReplays`).
   - Problem: `replays.delete/deleteAll` run on the caller's dispatcher after `withTransaction` returns. `KinetryApp`'s `scope.launch { log.deleteSet(…) }` is on Main, so this is disk I/O on the UI thread (StrictMode).
   - Fix: wrap the file calls in `withContext(Dispatchers.IO)` inside the repository.

5. **Low: prune can remove a replay that the workout in progress refers to.** File: `CameraCoachRoute.kt:318-326`.
   - Problem: `keep` holds only the current id, so an earlier set's replay in the same unfinished workout can be pruned. Its draft row keeps the id, and the replay silently disappears.
   - Fix: `keep = setOf(id) + ReplayStore.idsIn(training.draftNow())`.

6. **Low: a lost chunk can leave a stale cue on screen.** File: `core/replay/ReplayEncoder.kt:257-265` (`cut`).
   - Problem: cues are written only on change, and a chunk doesn't restate the shown cue. If a chunk fails its CRC, the cue from before it stays on screen until the next change, so the claim that every chunk reads alone doesn't hold for cues.
   - Fix: set `cueWritten = false` in `cut()`, which costs a few bytes per chunk.

7. **Low: playback runs 2–4 % slow.** File: `ui/replay/ReplayScreen.kt:253-257`.
   - Problem: `(now - last) / 1_000_000` truncates every frame to whole ms (16.67 → 16 at 60 Hz, 8.33 → 8 at 120 Hz).
   - Fix: carry the remaining nanoseconds, or advance from the nanos the playback started at.

8. **Low: `autoFrame()` is computed twice, the second time on the main thread.** Files: `ui/replay/ReplayRoute.kt:67` (result thrown away) and `ReplayScreen.kt:329` (`remember { tl.autoFrame() }` in the first composition).
   - Problem: the second pass runs O(frames × 23), about 1.2 M iterations for a 30-min set, on the main thread.
   - Fix: make it a `val` (lazy) on `ReplayTimeline`, filled on IO in `ReplayLoad.read`.

9. **Low: an abort/start race can leave an orphan `.part`.** File: `camera/ReplayRecorder.kt:87-107, 185-193`.
   - Problem: `onCleared` → `abort()` on main can run between the coach thread's `aborted` check and its file-open post, with `id` still null. Then `.part` is created after the delete. The 24 h sweep removes it.
   - Fix (optional): re-check `aborted` inside the IO open task and delete there.

10. **Info: copy mismatch.** TODO.md says "about 0.1 MB a minute"; the explainer and critique say "under 0.2 MB". Align on the measured figure after real-phone test 22.

11. **Flaky test: `CoachViewModelSaveTest.aModelThatCannotStartIsReportedSoTheScreenOffersManualLogging` (line 85). Pre-existing on rc2: same code at `CameraCoachRoute.kt:243`.**
    - Cause: a double hop on the coach executor.
      - `init` → `createLandmarker()` posts T1 (`switch().start()`).
      - The test's `drain()` posts T2 (the latch).
      - T1 then *posts* T3 (`ProcessorSwitch.start()` → `post { open(...) }`). That is the step that fails GPU → CPU → GiveUp → `startFailed = true`.
      - T2 always runs before T3, so the assert races T3: it passes only when MediaPipe's failing `create` (class loading / UnsatisfiedLinkError, twice) beats the main thread waking. It fails when that JVM is cold, so it depends on test order. The new replay tests changed the order and warmth.
    - Fix:
      - In the test: `drain(vm); drain(vm)`, or poll `startFailed` with a timeout.
      - Better, in the product: let `createLandmarker` call a `ProcessorSwitch.startNow()` that runs `open()` inline when already on the executor. That removes the extra hop for real starts too.
