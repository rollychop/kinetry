# Critique: Motion replay design (recording-design.md)

Critic pass, 2026-12-22, against `wip/rc2` (d29748c). Checked against core `coach/`, `pose/`, `log/`, app `camera/CoachPipeline.kt`, `ui/camera/CameraCoachRoute.kt`, `data/TrainingRepository.kt`, `data/db/*`, `DbMigrationTest`, backup XMLs, design.md B6–B10.

## Verdict: PASS, with the required changes below

It meets what the owner asked for. Nothing but pose numbers is stored: the recorder only sees `PoseFrame` + `CoachState`, so it never gets an image. The file is small, stays on the phone and plays back as an animated skeleton. The file/DB/backup split is right, and so are the threading model and the privacy stance. None of the changes below needs a redesign. All of them are local. But M1–M7 must be in the design before an implementer starts, because each one would otherwise ship a real bug or defeat the tuning purpose.

I re-ran the author's size simulation (`/tmp/recsim`, same encoder, all frames vs every other frame):

| σ jitter | 15 fps (design) | 30 fps, all frames | 30 fps, coords at 1/2000 |
|---|---|---|---|
| 0.002 | 66 KB/min | 125 | 97 |
| 0.003 | 70 | 135 | 102 |
| 0.006 | 77 | 153 | 112 |

---

## MUST (fix in the design before building)

**M1. Drop the 15 fps decimation, because it breaks threshold tuning. Record every frame that goes into `session.update`.**
The rep logic counts frames, not milliseconds:
- `armFrames` 3, `peakFrames` 2, `returnFrames` 2 (Thresholds.kt:32-34);
- jumping jack uses 2/1/1 (RepCoaches.kt:576);
- `bothKneesBentFrames` 3;
- split squat averages over `deepSplitFrames`.

The One Euro filters also behave differently at another sample rate. So a 15 fps replay re-run through `CoachSession` doesn't reproduce what the coach decided live at about 30 fps, and thresholds tuned on it would be tuned for a different rate. That defeats the second purpose of the feature, and test 3 ("same reps") is not credible as written. The rate the coach really sees is already set by the busy gate (`CoachPipeline.offer`): about 10–20 fps on low-end phones and up to 30 fps on fast ones. Recording exactly that stream is both faithful and storage-proportional.

Exact changes:
- TL;DR "Rate": "every frame the coach used (stale frames skipped)".
- Delete the 60 ms rule and the "event frames always kept" rule.
- Chunk cut: every 2 000 ms only.
- Drop `targetFps` from the header.
- Test 4 becomes: every non-stale input frame is written, in order.
- Size budget (test 5, phase-1 accept): ≤ 200 KB/min on the 30 fps synthetic squat.
- The 30-min cap is now about 4.5 MB, and 50 MB is about 6 h of replays. Update §5 and §6.
- Explainer copy: "Under 0.2 MB a minute" instead of "About 70 KB a minute".

This is still about 0.3% of a 720p video. Keep coords at 1e-4: the faithful re-run is worth the extra ~30 KB/min.

**M2. `recordingId` is lost on the player path.**
Every camera-result insert goes through `CameraResultData`:
- Player: `Player.cameraResults` → `CameraLog.result` → `TrainingRepository.insertCameraResults`;
- the standalone and append paths use the same function.

The design gives `CameraSet` the field but explicitly not `CameraResultData`. So sets logged from a workout would never be linked, and the sweep would delete their replays after an hour.

Change:
- Add `@Transient val recordingId: String? = null` to `CameraResultData` (kotlinx `@Transient` keeps it out of the JSON export; import never sets it).
- Copy it in `CameraLog.result`.
- Write it in `insertCameraResults`.

Tests:
- a workout finished in the player keeps the link;
- the JSON export has no `recordingId` key (test 16 already covers this).

**M3. Frame timestamps can go backwards.**
FRAME `t` is an unsigned delta. After a clock reset (`FrameTime.isClockReset`: t jumps back by more than `CLOCK_RESET_MS`) the delta is negative, and the encoding breaks.

Change:
- Encode the `t` delta as zigzag.
- The recorder skips `FrameTime.isStale` frames, exactly as `CoachSession.update` does, so the re-run input is identical.

Add a test for a reset in the middle of a recording.

**M4. REP `min`/`max` aren't always degrees.**
They are the counter's *feature* values. For the jumping jack that is openness 0..1 (`restOpenness` 0.2, `peakOpenness` 0.85). Stored as tenths of a degree, 0.85 becomes 0.9 and 0.2 stays 0.2, so the jack's traces and any re-run comparison are wrong.

Change: store `min`/`max` as float32 (4 B each, negligible). Add a round-trip test on a jack trace.

**M5. Hold exercises have no replay design.**
Plank, wall sit, yoga and one-sided holds are camera coaches too, but:
- FRAME stores no `holdSeconds` or `holdPhase`;
- the mock-up's `7 / 10` needs a target the header doesn't have;
- the markers are rep-only.

Changes:
- Add `holdTenths` varint to FRAME when `kind == HOLD`, and HOLD_PHASE (WAITING/HOLDING/GRACE) records on change.
- Top numeral:
  - reps: the rep count only, no "/ target";
  - holds: `mm:ss` with the phase annotation.
- Hold markers: lost-form/GRACE spans as hatched segments, plus the SWITCH_SIDES marker.
- Add `oneSided` and `holdTargetSec` to the header (they also matter for re-runs, see S7).
- Add a plank replay to the screenshot tests.

**M6. File lifecycle has to be sequenced on the IO thread.**
- `finish()` is asynchronous, so a fast Save could rename `.part` while END/sync is still queued.
- `commit`, `delete` and `abort` must be posted to `kinetry-rec-io` behind the pending chunks.
- Save awaits the finish result (a Deferred), so it never renames early.

Also:
- Call `abort()` from the VM's `onCleared`, from back-out without saving, and from pipeline close when not finished. The design defines `abort()` but never calls it.
- `SummaryCodec` encodes `SessionSummary`, not `CameraSet`. Put `recordingId` under its own `SavedStateHandle` key; the §4 text that says it "rides SummaryCodec" is wrong.
- **Watch replay** on the summary runs before Save, so `ReplayStore.open(id)` must try `.krec` then `.part`.
- Truncated-file case: a TRUNCATED record must be written even when the queue is full (bypass the 8-chunk bound for that one record). Use an `AtomicInteger` counter for the bound; the executor's queue itself is unbounded.

**M7. Delete paths miss import Replace.**
`TrainingRepository.import(REPLACE)` calls `sessions.deleteAll()`, so camera_result rows cascade away and their files stay until the sweep (≥ 1 h).
- Collect the ids and delete the files there too, the same as for `deleteSession`, `deleteSet` and `deleteAll`.
- `deleteSet` can delete the file at once: its undo (`restoreSet`) doesn't restore the camera_result row anyway.
- Add these cases to test 14.

---

## SHOULD (small; do in the same pass)

**S1. Cut scope so it fits one implementer pass:**
- Drop the JSON tuning export. CSV (to look at) and raw `.krec` (for the harness) cover the need.
- Drop Share/FileProvider. SAF only, so no new manifest component.
- Drop the per-set setup toggle chip. When replays are on, the existing privacy chip reads `NO VIDEO · MOTION SAVED`; the user can delete a replay afterwards. This removes a toggle, its state plumbing and two screenshots.
- Defer the Exercise detail → History entry point. The summary and session detail are enough for v1; add it to TODO.md.
- Remove "FrameStats fps within 1 fps on the CI emulator" from the phase-1 acceptance: CI has no camera or MediaPipe frames. Move it to real-phone-tests.md.

**S2. Accent discipline (B10, more than one accent element in a region).**
In the control area only the playhead/thumb is vermilion:
- counted rep: solid **ink/white** bar;
- no-rep: hollow hatched bar;
- fault cue: ink diamond;
- the play button is white on graphite, not accent.

The key-angle arc on the skeleton stays accent, as live.

**S3. Reader robustness:**
- Reject chunk `len` above 256 KB.
- A corrupted `len` or `crc` field ends the read there (there is no resync marker): `complete = false`. That is acceptable, but reword test 7 as "flipped byte *inside chunk 3's payload* → 1, 2, 4… read" and add "corrupt length → earlier chunks read".
- Keep the version byte as the only format truth. Drop `"format"` from the header JSON, or assert that it is equal.

**S4. Replay memory on 2 GB phones.**
30 min at 30 fps is about 54 k frames. As FloatArrays that is ~20 MB. Instead:
- coords as `ShortArray` (clamped −10 000..20 000 fits);
- vis/presence as `ByteArray`.

That is about 7.5 MB. Or decode chunk by chunk around the playhead.

**S5. CUE record: add `priority` u8.**
The overlay marks skip INFO cues, and data-driven yoga cues (`pose.…`) can't be resolved by `CueKey.fromKey`. Resolution order:
1. `CueKey`;
2. `FramingStatus`;
3. the exercise's content cues;
4. anything else hides the card (never shows a raw key).

**S6. Test 10: drop the wall-clock bound (< 200 ms), because it is flaky on CI.**
Instead, assert that `onFrame` returns while the IO executor is held by a latch, that the file ends with TRUNCATED(1), and that coaching results equal a run without a recorder.

**S7. Re-run tests (3 and the harness).**
- The header must hold everything needed to rebuild the same coach: `coachId`, `variant`, `holdSide`, `oneSided`, `holdTargetSec` and the thresholds.
- Test 3: synthetic squat, push-up, jumping jack, split squat and plank, encoded at their native rate → decode → re-run. Assert equal reps, no-reps and reasons, and hold seconds within 0.1 s.
- The harness compares against the human `expected.json`, not the live outcome.

**S8. Discoverability without nagging.**
Off by default is right.
- Add a one-time, dismissible line on the camera summary while the setting is off: "Watch your sets back as a moving skeleton. Turn on motion replays", which opens the explainer. Never put it in the live coach.
- The explainer and the Settings row must say that the oldest replays are removed past 50 MB.

**S9. Session detail checks whether files exist.**
Read `ReplayStore.ids()` once on IO per screen and combine it with the rows. Don't call `exists(id)` per row on the main thread.

**S10. Playback is silent.** Say so explicitly: no TTS, no haptics, no rep sounds.
- Add a B7 row "Motion replay playback: user-started content; with reduced motion no autoplay, instant jumps, no rep bump". That way the critic's "motion that plays with reduced motion on" rule isn't misapplied.
- Stop the `withFrameNanos` loop when the screen leaves composition or is paused (lifecycle).

---

## Checked and fine

- **Owner intent.** No camera picture is stored: the recorder has no bitmap or ImageProxy input, and a test asserts it. The replay plays like a video. Storage is about 0.3% of a video.
- **Precision.** 1e-4 coords (≈0.06 px) and 0.01 vis/presence are well inside every gate (0.25/0.5/0.6).
- **Dropping z and face points 1–10 is safe.** `.z` is read nowhere. Only NOSE is used: RepCoaches:71, HoldCoaches:105, FramingMeter, overlay.
- **Self-contained CRC chunks.** Good for seeking and isolation. Mid-set process death loses the set anyway, so a `.part` with no restored summary is just garbage for the sweep. That is fine as designed.
- **`noBackupFilesDir`.** Correct. The backup XMLs use explicit includes, so this is belt and braces. The DB row restored on a new phone without its file hides the button, as designed.
- **DB v1 → v2.** A nullable `ADD COLUMN recordingId TEXT` matches Room's expected schema for `String? = null`.
  - Required: add `MIGRATION_1_2` to `KinetryDatabase.MIGRATIONS`.
  - Commit `app/schemas/.../2.json`; the generic test reads it from debug assets.
  - Add an explicit `helper.runMigrationsAndValidate(name, 2, true, MIGRATION_1_2)` test that asserts the v1 row reads `recordingId == null`. Test 13 says only "in DbMigrationTest".
- **Threading.** Encoding on `kinetry-coach` (~5 µs per frame) and deflate at MIN_PRIORITY on a separate thread is fine at 30 fps on low-end phones. Never blocking the coach is the right failure mode.
- **Replay UX.** It is good:
  - auto-frame letterbox with uniform scale (angles stay true);
  - the same overlay and marks;
  - scrubber with rep jumps;
  - 1.6× rep list;
  - TalkBack summary node and scrubber actions;
  - opens paused under reduced motion.
- **Privacy texts.** Opt-in, on-device and the Data safety reasoning are all correct. The Hindi strings are needed.
