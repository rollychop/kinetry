# Motion replay: tester report

Date: 2026-12-22. Branch: `wip/replay-tests` (it is `wip/replay` plus tests only; no main code changed).
Inputs: `recording-design.md`, `recording-design-critique.md`, `core.replay`, `ReplayRecorder`, `ReplayStore`, the repository and coach view model changes, and the existing replay tests.

## Result

- **77 new tests: 44 in core, 33 in the app.**
- **All pass, apart from 6 that are `@Ignore("BUG: …")`.** Each of the 6 shows one bug below. I ran each one with its ignore removed to check that it really fails.
- Core alone (local run of `tools/core-test`): all replay and log tests pass.
- CI on the final commit `452326d` (run 51046486044) is **green**: `testDebugUnitTest` passed, and core plus screenshots had 894 tests with 0 failures. Earlier runs had 3 mistakes in my own tests, which are fixed.
- The flaky test `CoachViewModelSaveTest.aModelThatCannotStart…` is explained in its own section. It flaked on one of my CI runs, which matches the race found.

## New test files

Core (`core/src/test/kotlin/app/klabs/kinetry/core/`):

- **`replay/ReplayFuzzTest`**, damaged files:
  - a cut at every chunk boundary (and +1/+4/+7/+8/+9 bytes past it) reads exactly the whole chunks before the cut;
  - a cut at about every byte never throws and never loses frames that a shorter cut had;
  - 1,500 random bit flips never throw, every frame read is a real frame in order, and "complete" means nothing was lost;
  - random bytes anywhere, the header included, plus junk files;
  - absurd chunk lengths (−1, MIN, MAX, MAX_CHUNK+1, the file size, 0);
  - a zero-length chunk;
  - all 256 version bytes;
  - tiny files, an empty file and a preamble with no chunks (the timeline and the CSV still work);
  - headers with missing or wrong-typed fields, and unknown header keys;
  - valid-CRC chunks with broken records (record past its chunk, varint too long, delta frame with no keyframe, zero image size, short REP or CUE): exactly that chunk is lost;
  - out-of-range points;
  - a frame-count "bomb" (bug 1).
- **`replay/ReplayAllExercisesTest`:**
  - all 22 camera exercises are present, and each one's coach is rebuilt the same from its header;
  - every rep exercise and every hold is recorded through its coach and re-run, three ways: plain, turned round (mirrored side) and with tracking gaps;
  - the re-run is compared with the live result on reps, no-reps and reasons, reps by side, hold seconds, seconds by side, active time and the top cue;
  - the replay's own REP sides and the count on the timeline are also checked;
  - the one-sided holds (tree, warrior 2, triangle) are done on both sides with the Switch-sides event, for HoldSide AUTO, LEFT and RIGHT;
  - two-sided lunges and split squats keep their sides;
  - a camera flip mid-set;
  - symmetric holds can flip side on a re-run (bug 4).
- **`replay/ReplayClockAndLengthTest`:**
  - duplicate and late frames are skipped exactly as the coach skips them;
  - clock restarts mid-set and mid-chunk;
  - the 10 s stale limit is exact;
  - a rep that spans a clock restart stays inside the timeline;
  - big uptime and epoch timestamps, and negative ones;
  - a 45-minute pause counts 2 s and doesn't trigger the cap;
  - a 35-minute set stops at 30:00 with TRUNCATED(2), stays ≤ 200 KB/min and ≤ 6 MB, and decodes in under 9 MB compact (a heap check too); its timeline and its re-run over 54k frames are right;
  - a 3-minute plank keeps the encoder's angle window bounded.
- **`replay/ReplayTimelineEdgeTest`:**
  - seek at every 7 ms from −500 to +500 past the end;
  - interpolation exactly at and between frames, and none past the end;
  - speeds 0.5×, 1× and 2×, including 60 Hz tick sums, and clamping at both ends and for an empty replay;
  - the rep count exactly at a rep's end, including a rep that ends on the last frame;
  - no-reps counted apart;
  - Previous and Next walk every attempt and stop at both ends, including an attempt that starts at 0;
  - the cue card follows shown cues, not spoken ones, and an empty cue hides it;
  - only fault cues are markers;
  - a 60 s gap is capped at 2 s and not interpolated across; the 150 ms boundary is exact;
  - a one-frame replay and a replay with nobody in it;
  - CSV: exact column names, every row complete, no-rep reasons, play time from 0, locale (German) still uses ".", hold seconds, two events on one frame, a 255-byte cue cut, and escaping (bug 3);
  - the Next-rep slack (bug 2).
- **`log/ReplayDraftLinkTest`:** a workout's draft JSON carries `"recordingId":"…"` exactly as the sweep's regex reads it, survives `fromJson`, and reaches `Player.cameraResults` at Finish.

App (`app/src/test/java/app/klabs/kinetry/`):

- **`camera/ReplayRecorderStressTest`:**
  - a slow disk (40 ms a write) within the bound loses nothing;
  - a tight queue (2) cuts the replay short but still writes TRUNCATED and END, with a prefix of the frames;
  - an unwritable folder is a write error with one callback, not a crash;
  - finish and abort raced from two threads, 60 rounds: no file left and exactly one callback;
  - every order of commit, discard, finish twice and abort after commit;
  - a shut-down I/O thread never throws on the coach thread;
  - nothing is recorded before start or after abort;
  - abort during start (bug 5).
- **`camera/CoachReplayEdgeTest`:**
  - killed mid-set: a readable `.part` that the sweep keeps at 24 h − 1 min and removes at 24 h + 1 min;
  - restored with the summary up but the file swept: Save logs the set with **no** dangling link;
  - restored and then discarded: the file is deleted;
  - with the disk held, the summary shows at once and the replay follows;
  - an empty set leaves no file;
  - the 50 MB prune after Save (55 MB of old replays → the two oldest go and their sets forget them);
  - the prune after a workout's hand-back (never its own replay), and the file kept after leaving.
- **`camera/CoachViewModelStartRaceTest`:** the race behind the flaky test (bug 6), shown deterministically, and the fix pattern.
- **`data/ReplayStoreEdgeTest`:**
  - the prune at the real 50 MB cap, using sparse files (`.part` files are ignored);
  - the kept replay is never pruned, even when it is the oldest or is alone over the cap;
  - the sweep's age limits are exact;
  - replays a draft refers to are kept however old;
  - other files, upper-case names and "..krec" are left alone, and a file from the future is not stale;
  - a missing folder;
  - commit replaces an old saved copy;
  - path-trick ids never touch a file;
  - usage versus ids.
- **`data/ReplayRepositoryEdgeTest`:**
  - deleting one set of many deletes only its replay, and Undo doesn't relink it;
  - deleting a missing session or set is harmless;
  - a row whose file is gone deletes cleanly;
  - Merge import keeps replays and never imports a link;
  - Replace drops only linked files (not a `.part` being recorded, not unlinked files);
  - Delete all replays keeps every set and clears every link;
  - 1,250 ids cleared, more than SQLite takes in one statement;
  - a camera result with no replay has a null id everywhere.
- **`data/db/ReplayMigrationEdgeTest`:**
  - a full v1 log (5 sessions, 15 sets, 10 camera results) migrates; every old row has no replay; deletes, a new linked save and Delete all data all work;
  - the v2 column is nullable TEXT with no default.

## Bugs (each has an ignored test that fails)

1. **Reader has no frame cap (memory).**
   - What happens: a chunk of empty FRAME records deflates about 1000:1, so a **6.6 KB file decodes to 629,145 frames** (about 95 MB held).
   - The 16 MB file limit doesn't bound memory. A damaged or hostile file could run the phone out of memory when the replay opens.
   - Fix: stop the read (or treat the chunk as bad) once frames exceed what 30 min can hold, e.g. 30 min × 60 fps.
   - Test: `ReplayFuzzTest.aTinyFileCannotDecodeToMoreFramesThanTheSetCapAllows`.
2. **Next rep skips an attempt that starts less than 300 ms ahead.**
   - What happens: `nextAttempt` uses `startMs > t + 300`, so tapping Next just before rep 2 begins lands on rep 3.
   - Fix: apply the slack only when the playhead is already at an attempt's start, or use a small slack (≤ 50 ms).
   - Test: `ReplayTimelineEdgeTest.nextRepNeverSkipsAnAttemptThatHasNotStarted`.
3. **The CSV cue column isn't escaped.**
   - What happens: a key with a comma, quote or line break shifts or splits the row. Low risk today, since content keys are plain, but the format allows any UTF-8.
   - Fix: RFC 4180 quoting for the `cue` and `rep_event` cells.
   - Test: `ReplayTimelineEdgeTest.csvEscapesACueKeyWithACommaQuoteOrNewline`.
4. **A re-run of a symmetric front hold can book its time to the other side.**
   - What happens: `PoseHoldCoach.chooseOrientation` takes `mir < asIs` on the first frame. For mountain and goddess pose the two sums differ only by noise, so the 1e-4 rounding flips the pick.
   - Result: live `{RIGHT=4.98}` versus re-run `{LEFT=4.98}`. The total hold time is the same.
   - Matters for tuning comparisons of `holdSecondsBySide`. One-sided poses (tree, warrior 2, triangle) were not affected in these runs.
   - Fix: break near-ties with a margin, keep the default orientation when `|asIs − mir|` is below a small epsilon. Or compare sides only for one-sided exercises.
   - Test: `ReplayAllExercisesTest.aSymmetricHoldPicksTheSameSideOnReRun`.
5. **abort() racing start() leaves an orphan `.krec.part`.**
   - What happens: `start()` checks `aborted`, then calls `header(id)` and sets `id`. An abort in that window (screen left as the countdown ends) sees `id == null`, deletes nothing, and start then opens the file. It stays until the 24 h sweep.
   - Fix: set `id` before the header call, or re-check `aborted` after posting the open, deleting on the I/O thread if it is set. Doing both under a small lock also works.
   - Test: `ReplayRecorderStressTest.anAbortDuringStartLeavesNoFile`, made deterministic by aborting from inside the header callback.
6. **Flaky `CoachViewModelSaveTest.aModelThatCannotStart…` is a test race.** The section below explains it.
   - Test: `CoachViewModelStartRaceTest.oneDrainDoesNotWaitForTheModelStartThatFails`.

## The flaky test (CoachViewModelSaveTest, around line 85)

- The view model's `init` posts task **A**, `switch().start()`, to the coach thread.
- `ProcessorSwitch.start()` doesn't open the detector itself. It posts task **B**, `open(...)`. B tries the GPU and then the CPU, both fail on the JVM, and only then is `startFailed` set.
- The test's `drain()` posts one latch task **L** and waits for it. Which order the queue ends up in depends on timing:
  - When the test thread is quicker than the coach thread, the queue is A, L, B. drain returns while B is still running, and `assertTrue(startFailed)` fails.
  - When A has already run, the queue is B, L, and the test passes.
- The new test holds A, through the `GpuMarks` read it does first, until L is queued, and holds B in the detector factory. That makes the failing order certain every time.
- The companion test passes. It drains again after B and shows the fix for the test: drain twice, or until idle.
- An alternative is a product fix: `ProcessorSwitch.start()` could call `open` directly when it is already on the executor.
- **This race flaked the real test once in my CI runs, on commit aaedb5a.**

## Checked and fine

- Things that never threw: random flips, cuts, junk, every version byte, and broken records inside a valid CRC. A bad chunk loses only itself, and a corrupt length ends the read there.
- Re-run equality holds for all 22 camera exercises:
  - facing either way, with tracking gaps, and with a camera flip;
  - for duplicate, late and restarted clocks;
  - for 30 minutes of squats;
  - for one-sided holds on both sides with the switch;
  - the only exception is bug 4.
- Size: 30 min stays under 6 MB, below the 200 KB/min budget. The decoded replay is compact at about 156 B a frame.
- The recorder:
  - never blocks the coach;
  - writes TRUNCATED and END even past the queue bound;
  - turns write errors into a null result;
  - gives exactly one finish callback under races;
  - runs every file operation in order on the I/O thread.
- Process death:
  - mid-set leaves a readable prefix that the sweep removes after a day;
  - with the summary up, the replay is kept, or the set is saved without a link if the file was swept.
- Data:
  - every delete path removes only its own files;
  - Merge never imports links, and Replace spares in-progress `.part` files;
  - Delete all replays and Delete all data work;
  - the sweep and the prune have exact limits, keep what is referenced, and never prune the kept replay;
  - v1 data migrates intact.

## How to run

- Core: `/opt/gradle/bin/gradle --no-daemon -q -p tools/core-test test`
- App: CI on `wip/replay-tests`; the results are on the `ci-output-wip-replay-tests` branch.
