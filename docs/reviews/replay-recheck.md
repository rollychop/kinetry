# Motion replay: re-check (code + UI)

`452326d..1e0145b` on `wip/replay` (3 commits, 36 files). CI run 51050577666 on 1e0145b is green.

## Verdict: PASS (no blockers, no majors)

## Code review findings

| # | Finding | Status |
|---|---------|--------|
| 1 | A replay with a write error was saved and linked | **Fixed.** `ReplayRecorder.commit()` deletes the file and returns false unless `finished` completed with this id. `result` is set under `synchronized(done)`, so finish (I/O thread) and abort (main) can't disagree. `replayId()` returns `result?.id` once finished. The ordering holds because `finishEnd` posts `recorder.finish` before `done(summary)`, so any commit from hand-back or save is queued behind it. |
| 2 | The sweep deleted a referenced `.part` | **Fixed.** A referenced `.part` is kept, and is committed once it is over 24 h old. Unreferenced parts behave as before. |
| 3 | A Save cancelled mid-way deleted the replay | **Fixed.** `vm.save()` runs in `viewModelScope`. The commit, DB write, `markDone` and prune run under `NonCancellable`, and `saveInFlight` makes `onCleared` skip abort/discard. Both run on Main, so `onCleared` can only run while the save is suspended, after `rec.commit()` was posted (before `recorder.shutdown()`). A cancel before the block, during the `lastWeight` IO hop, throws as before and nothing is saved. `onSaved` runs only while the scope `isActive`. |
| 4 | Replay file deletes on Main | **Fixed.** Repository `files { }` → `Dispatchers.IO`. |
| 5 | Prune could remove a draft's replay | **Fixed.** `keep` now includes `ReplayStore.idsIn(draftNow())`. |
| 6 | A lost chunk left a stale cue | **Fixed.** `cut()` resets `cueWritten`. The timeline and CSV de-duplicate restated cues. |
| 7 | Playback ran 2–4 % slow | **Fixed.** `advanceNanos` works from a base, which is reset on a seek or speed change. |
| 8 | `autoFrame()` ran twice, once on Main | **Fixed.** `lazy val frame` is warmed in `ReplayLoad.read` (IO). |
| 9 | An abort/start race left an orphan `.part` | **Fixed.** `aborted` is checked again after the header and inside the I/O open task. |
| 11 | Flaky start test | **Fixed.** `startNow()` calls `open()` inline on the coach thread. That is safe: `open` and `handle` are synchronous, with no post-and-wait, so there is no deadlock. `CoachViewModelStartRaceTest` covers it. |

## Tester bugs

All 6 `@Ignore("BUG…")` tests are un-ignored. The only remaining `@Ignore` text is a doc comment.

1. **Frame cap:** `MAX_FRAMES` (30 min × 60 fps) is enforced by the encoder (truncates) and by the reader. The reader's `count` is the total across chunks; on overflow it rolls back the chunk and stops. Per-chunk inflate was already capped at `MAX_BODY`. Fixed.
2. **Next-rep slack:** 30 ms for Next; Previous keeps 300 ms. Fixed.
3. **CSV escaping:** RFC 4180 `cell()` is used for the `rep_event` and `cue` columns. Fixed.
4. **Symmetric hold side:** `PoseHoldCoach.firstSide` is fed by `ReplayRerun.restoreSides`. This only affects the re-run harness, not the live coach. Fixed.
5. **abort/start orphan:** see finding 9 above. Fixed.
6. **Flaky test:** see finding 11 above. Fixed.

## UI critique

- **MAJOR 1, landscape (59e):** fixed. The count is top-left as `numeralL`, the cue card is bottom-left in a side column, and the figure gets the full stage height at a readable size. Reps and 0.5×/1×/2× share one row in the rail; nothing is clipped.
- **MAJOR 2, cue card covering the feet (59b Hindi, 1.6×):** fixed. The stage is now a Column, and the cue slot only grows, to the tallest height seen. In the shot, the two-line Hindi cue sits below the feet with no overlap.
- **MAJOR 3, partial notice (59d):** fixed.
  - The overline reads `MOTION REPLAY · PARTIAL`.
  - A muted line gives the reason, chosen by `partialReason` (damaged / busy / cap / cut).
  - The reason is added to `summaryWords` for TalkBack.
  - The summary row shows `· PARTIAL`.
  - English and Hindi strings are added.
- **Minors fixed:**
  - hold "Timer paused" (4)
  - the dead Previous/Next buttons are hidden on holds (5)
  - the elapsed time is mono (6)
  - the danger button has a Delete icon and wraps
  - the copy says "under 0.2 MB a minute" in both the string and TODO.md
- **44c:** unchanged and fine.

## Carry-over (minor, not blocking)

- Minor 7 is still open: the rep sheet marks the current row by brightness only, with no NOW tick and no `selected` semantics.
- Minor 8 is still open: the tuning export and Delete share one overflow sheet.
- `ReplayLoad` warms `frame` only on the IO path. A `Ready` built directly (only in tests and fixtures) computes it on first composition. That is fine for tests.

No new bugs found.
