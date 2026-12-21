# :core tester report (branch wip/core-tests)

Commit on `wip/core-tests` (from `wip/core`), author Rohit. Only test files were added under `core/src/test/`; no main code was changed.

## Numbers

- Tests added: 106 (suite went from 151 to 257).
- Result: 243 pass, 0 fail, 14 skipped (13 new `@Ignore("BUG: …")` and 1 that was already skipped).
- Command: `gradle --no-daemon -q -p tools/core-test test` (about 20 s).

## Bugs found (each one has an @Ignore'd test that fails when the @Ignore is removed)

| # | Severity | Test | Bug |
|---|---|---|---|
| 1 | High | `RepCoachStressTest.jumpingJackCountsAtNormalTempo` | At a normal jumping-jack pace (0.6–0.8 s per rep) only 1 of 10 reps counts, even with no noise. The rest threshold is exactly 0.0 ("fully closed"), and the feet filter barely reacts to speed (`beta/100`), so the feet never read as fully closed. Each rep becomes a silent LOCKOUT no-rep. Losing 30% of frames at a 1.5 s pace also loses a rep. |
| 2 | Medium | `RepCoachStressTest.walkingPastTheCameraLogsNoNoReps` | Walking side-on past the camera (swing knee about 120°) logs a DEPTH no-rep on every stride (squat 17, lunge 35 in 20 s) and speaks "Go a bit lower". |
| 3 | Medium | `FramingStressTest.framingProblemFromTheFirstFrameIsSpoken` | A framing problem that is there from the very first frame (for example feet cut off) is shown but never spoken, so someone standing away from the phone never hears "Step back". |
| 4 | Medium | `HoldStressTest.holdTimerNeverCountsMoreThanWallTime` | HoldTimer trusts timestamps. One backwards timestamp makes the next frame's gap cover the jump: a 4 s plank counts 5.9 s, and in the direct test 2.2 s is counted in 1.2 s. |
| 5 | Medium | `HoldStressTest.plankAccruesWithHeavyNoise` | PlankCoach decides "in pose" from the raw, unsmoothed elbow angle. At 2% landmark noise a perfect forearm plank counts 0 s of 10 s at 30 and 60 fps, but 8.5 s at 15 fps (more frames make it worse). |
| 6 | Low–Med | `CueArbiterPropertyTest.looksGoodIsNotSpokenWhileAFaultIsPresent` | When one fault ends and another begins, "Looks good" flashes for about 300 ms and is spoken while the new fault is waiting out its 400 ms persistence. |
| 7 | Low | `RepCounterEdgeTest.backwardsTimestampOnTheFinishingFrameStillCounts` | One backwards timestamp on the frame that finishes a good rep turns it into a TOO_FAST no-rep (negative duration). |
| 8 | Medium (content) | `ContentIntegrityTest.exerciseNamesAreUnique` | Two pairs of exercises share a display name: "Side plank" (`side_plank`) and "Side Plank" (`side_plank_pose`); "Band pull-apart" and "Band Pull-Apart" (`band_pull_apart_flow`). The ids were renamed but the names weren't. |
| 9 | Medium | `TrainingEdgeTest.bodyweightRepsCanBeARecord` | Sets logged with no weight (bodyweight, `weightKg = null`) never give a most-reps PR, so push-ups and similar never show records. |
| 10 | Low | `TrainingEdgeTest.progressionNeverAddsMoreThanOneStep` | Double progression rounds the last load to the nearest 2.5 kg and then adds 2.5 kg: 61.25 kg becomes 65 kg (+3.75 kg). The same happens in lb (137.5 lb becomes 145 lb). |
| 11 | Low | `TrainingEdgeTest.oneMinuteIsSingular` | The insight reads "1 minutes of yoga this week". |
| 12 | Low | `TrainingEdgeTest.oneDataPointIsNotCalledSteady` | With one e1RM data point the insight says "estimate steady at 100 kg", which claims a trend from a single point. |
| 13 | Low | `TrainingEdgeTest.plateLoadBelowTheBarReportsTheShortfall` | `Plates.load(15, bar = 20)` returns total 20 with remainder 0, which says the target was met exactly. |

## Robustness limits seen (not marked as bugs; worth tuning on real clips)

- The rep counters are exact at 30 and 60 fps up to 1% noise for every tempo tried (0.6–5 s for squat, push-up and lunge; 1–5 s for bridge; 1.5–5 s for jacks).
- At 15 fps they need slower reps: squat ≥ 0.8 s, push-up ≥ 1.5 s at 1% noise, bridge ≥ 2 s at 1% noise. Dwell is counted in frames (2 frames), so the time it needs depends on frame rate.
- At 2% noise, standing still produces spurious no-reps and cues for push-up (11 in 60 s), bridge (7) and jacks (36). Squat and lunge stay clean.
- A timestamp that doesn't move forward restarts the One Euro filter at the raw value. So with re-delivered timestamps the signal is effectively unsmoothed, and the bridge picks up false no-reps at 1% noise.
- The bridge has the narrowest dead band (140/150/165°). Losing 50% of frames costs it reps.
- Jumping jacks are measured as `time` in content but counted as reps by the camera. This is probably intended, and a test now pins it.
- Volume insight with a tiny earlier week gives "up 39900%".
- Exercise names mix sentence case (strength) and Title Case (yoga and mobility).

## Covered

- Rep coaches: tempo × fps × noise envelope; bouncing at the bottom; 10 s pauses at the top; 11 s at the bottom (TOO_SLOW); standing still for 60 s; walking toward and past the camera; facing the other way and turning round mid-set; near-side visibility flicker; 300 ms and 800 ms out of frame; feet cut off; 10–50% frame drops; duplicated, jittered, irregular and backwards timestamps; NaN, ±Inf and out-of-range coordinates and visibility.
- RepCounter: invariants over random sequences; the DECREASING and INCREASING directions mirror each other.
- Holds: plank at 15, 30 and 60 fps with noise, mirrored, turning round mid-hold, hip wobble inside the band, grace (300 ms kept, 2 s dropped), slow sag (cue exactly 400 ms after the fault, spoken once, timer stops); all 7 coachable yoga poses on both sides and at all fps, drifting out of pose (cue timing exact, timer stops), sudden exit, person gone.
- CueArbiter: every priority pair; four faults at once; 200 ms alternation never shows or speaks; 600 ms alternation keeps the 1.5 s minimum; 60 random runs checking persistence, minimum display and voice.
- FramingCheck: every status, which one wins, side vs front leg rules, corrupt coordinates; session debounce and voice.
- Training: e1RM monotonic, capped and with null cases; PRs independent of history order, best per kind, lb weights, zero-rep sets; schedule checked against a day-by-day walk for 16 programs × 11 start dates (month, year, leap, 2099) × 8 masks; week numbers; all 127 bitmasks; kg↔lb round trip; rounding to odd increments; plate loads; progression; weekly stats across the new year; insight wording fuzzed for shaming words and broken text.
- Content: strings trimmed and single-spaced; no empty lists; unique program and day names; program items fit their exercise; phases cover every week; camera specs match their coaches; yoga targets in sensible ranges; side view never names both sides of a joint.
- Glyphs: every archetype and every exercise glyph at phases 0, 0.25, 0.5 and 1 (eased and linear) is finite, inside its bounds and above the ground; 998-step sampling stays inside the bounds; out-of-range phases wrap; fitted figures stay in the canvas.

## Still untested

- Cobra pose holds (the stick figure can't reach the cobra targets; this needs real landmarks).
- Knee push-up (`kneeMode`) and step-jack faults under stress; lunge back-knee and shin cues under noise.
- Squat heel-rise cue and the push-up pike cue under noise.
- Search and filter ranking beyond the existing tests; per-language content overrides with bad input.
- Real MediaPipe landmark recordings: all pose tests are synthetic stick figures with Gaussian noise. There is no occlusion model, no perspective and no 3D.
- `:app` integration: Room mapping, TTS and haptics on `spoken`, threading.
