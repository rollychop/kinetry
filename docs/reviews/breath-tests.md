# Real breath: tester report (wip/breath 663cb3a → wip/breath-tests)

Tests only, nothing in src/main touched. Bugs are `@Ignore("BUG: …")`; each was seen failing once (core: locally with the ignores lifted, 6 failed / 26 passed; app: the M2 test ran un-ignored on CI first, see CI below).

Files:
- `core/src/test/kotlin/app/klabs/kinetry/core/cue/RealBreathBreakTest.kt` (32 tests, 6 ignored)
- `app/src/test/java/app/klabs/kinetry/data/BreathSettingsBreakTest.kt` (6 tests, 1 ignored)

Core suite locally (`tools/core-test`): 1146 tests, 0 failed, 7 skipped (6 new + 1 older).

## Bugs found (ignored tests)

| # | Test | What fails | Severity | Fix hint |
|---|---|---|---|---|
| T1 | `theDefaultPaceRotatesSeveralShippedTakes` | With the shipped lengths (in 1.44–1.59 s, out 2.73–2.81 s), `fitting` returns **1 inhale** at 4·6, 5·5 and 3·3 (and 1 exhale at 4·6 / 5·5 / 8·8): "4 · 6 inhales 1". The 4-cycle round-robin plays the same take every breath | **Must** (critique M1) | Out of range: return all takes sorted by distance (or all within ln 1.15 of the best) |
| T2 | `aTakeWithTheShippedLeadInStillTurnsWithin350Ms` | A take shaped like the shipped cuts (~250 ms at −15 dB, then a growing breath) turns at **475 ms** at 4·6 (item 9: ≤ 350). The existing audibility test passes only because its synthetic takes rise in 150 ms | Should (S1) | Cut takes 120–150 ms later in cuts.json; keep this test as the guard |
| T3 | `theRepExhaleDoesNotSitOnTheSpokenNumber` | The rep exhale starts on the same ms as the count number "1"/"2"/"3" (and isn't ducked) | Should (S3) | Offset ~150 ms, or duck shots under speech, or drop the number on those reps |
| T4 | `aShotIsNeverStartedTwiceAcrossReplans` | `ShotMixer.plan` drops a started shot from `started` when a re-plan omits it; planned again within `LATE_MS` it starts a second voice on top (level doubled: 2000 vs 1000). Happens when `shots(emptyList())` comes for a moment (sounds briefly off) | Minor | Keep `started` for times still in the future/sounding, or key started by time regardless of plan |
| T5 | `aHoldOnAirStaysOnAirAfterAPause` | A hold that fell back to Air plays Real breath after pause/resume: `zeroMs` moves by the pause and `BedChoice` keys the hold by `zeroMs` (doc says never a switch mid-hold) | Minor | Key by the entry/set (or keep the Air choice until the phase leaves Timing), or relax the doc: the bed fades out/in at resume anyway |
| T6 | `loopsStayUnderSixMegabytesAtHighOutputRates` | `cyclesFor` floors at 2: 96 kHz 8·8 loop = 6,144,000 B; 192 kHz = 12.3 MB | Minor (N3) | Render at min(rate, 48 kHz) or allow 1 cycle |
| T7 | `anAutoUserFromRelease13StillHearsAirUntilRealBreathIsApproved` (app) | A release-13 user with stored `breath_style = AUTO` resolves to Real breath after updating | Must until Rohit answers D-B2 (M2) | Keep Auto → Air until D-B2 yes |

## What passes (covered now)

- **Paces and custom extremes** 4·6, 4·4, 5·5, 3·3, 8·8, 3·10, 8·3, 6·10, 7.5·8.5 with shipped-length takes: loop = K × cycle exactly, no NaN, exact silence at every turn and the loop point, A-weighted loudest 400 ms = target ±0.3 dB, peak ≤ −1 dBFS, every phase above −20 dB to ≥ 85 % with onset ≤ 350 ms (fast-rise takes). Clamping of out-of-range custom paces and broken stored text.
- **Stretch bounds**: `phase` at n = 0, 1, 2, 7, 10 ms, 100 ms, 0.3 s (×0.2), 10 s (×6.9): exact length, finite, zero edges, peak ≤ 1.6 × source; middle level within ±1 dB of source at ×2.5 / ×3.6 / ×6.9; any output rate 8–96 kHz gives the right length; same seed = same loop.
- **Bed changes and fades** (BedMixer on a constant bed): pace change mid-hold fades out to silence and in with no step over the 30 ms fade slope; Real (12 dB) → Air (8 dB) fallback mid-duck and a depth change while ducked ramp with no step and settle at −8 dB; a bed that starts ducked ramps to −12 dB; pause (null bed), close and a +3 s skip fade to exact silence within fade + one chunk, `audible` false after.
- **Decode failure → Air**: `realFailed` wins over a cached loop on both routes, for Real and Auto; Bell/Off untouched; the grace edge is exact (null 1 ms before, Air at the edge); a resume long after the first breath with nothing ready gives Air at once; `render` without inhales or exhales throws (caught by SessionAudio's `runCatching`).
- **Hold too short for its first breath** (3–8 s holds, with and without first minute): the bed never sounds, and never into the last-3-s countdown.
- **First minute only**: stops after exactly 6 cycles for all 9 paces, at the end of an exhale; nothing after it.
- **Rep exhales**: 6/7/12/30-rep sets give exactly 3 at both tempos, spaced by the tempo's rep; 1–5 reps none; a one-set move and the next move's first set each get theirs; a tempo change re-plans the times; a shot already sounding keeps playing through a re-plan; a shot planned on a chunk edge plays whole and continuous across chunks; exactly `LATE_MS` late still plays; overlapping loud shots clip at 32767, never wrap; `clear` stops everything; volume 0 adds nothing. (Existing tests already cover set 2 = none, weighted/plank/lower guide levels = none, ±40 ms at 40–250 ms latency.)
- **Memory**: loops ≤ 6 MB at 44.1/48 kHz for all paces incl. 8·8; decoded Deeper takes (FloatArray at 24 kHz) ≤ 3 MB (≈ 2.7 MB).
- **Sound lab out of release**: its only nav entry is gated by `BuildConfig.DEBUG`; `check_release_strip.py` lists `SoundLab`/`SoundLabKt` and fails on `assets/breath-candidates/`; no breath OGG outside `assets/breath` in src/main; shipped OGGs = `BreathPins` ids exactly.
- **Settings migration** (app): release-13 users on Air, Air + tone, Bell, Off keep their style and pace and get Deeper / first minute off / rep breath off; a save after updating keeps the old style; unknown style / pace / voice read as defaults; out-of-range pace clamped on read; pre-G-A installs still get Bell (Guided) or Off.

## Not testable here (left for real-phone checks 66–73)

MediaCodec decode of the OGGs and its 3 s timeout (Android only), AudioTrack timestamp lead on real outputs, real ducking against TTS, CPU on a low-end phone.

## CI

- Branch `wip/breath-tests` (from wip/breath 663cb3a): 11198156 (M2 test un-ignored) → Debug build run 51590015050 **failed only on** `anAutoUserFromRelease13StillHearsAirUntilRealBreathIsApproved` (567 app tests, 1 failed): bug confirmed.
- efbb11a9 (re-ignored): Debug build run 51591675261 **green**. No 429 rerun needed.
- Fixer: merge wip/breath-tests, fix T1–T7 (or close T5/T6/T7 by decision), un-ignore.

## Fix round 1 (wip/breath, Dec 24 2026)

wip/breath-tests merged; every @Ignore removed (core 6, app 1). Core suite 1191 / 0 failed; app unit tests green on CI.

| # | Status | Fix |
|---|---|---|
| T1 | Fixed | `fitting` keeps ≥ 3 takes (every take within ln 1.25 of the closest outside 0.75–1.8); pools shuffled per seed, a new seed each hold. |
| T2 | Fixed | Cuts start (onset − 100 ms) later (CI, onset ≤ 150 ms per take); the renderer also skips any lead-in before (onset − 150 ms) (`TakePcm.lead`). |
| T3 | Fixed | Rep exhale 200 ms after the number and ducked 12 dB under speech. Test kept as written; `RealBreathPlayTest` expects lifts + 200 ms. |
| T4 | Fixed | `ShotMixer` keeps started times across re-plans (pruned after 60 s). |
| T5 | Fixed | `BreathBed.hold` (uid, move, logged sets, side) keys the Air fallback, stable across pause/resume. Test now uses `REAL` (Auto is Air until D-B2, so `AUTO` would pass trivially). |
| T6 | Fixed | Track ≤ 48 kHz (`RealBreath.rateFor`), `cyclesFor` ≥ 1. Test now checks via `rateFor` at 44.1/48/96/192 kHz for 8·8, 8·10, 3·10. |
| T7 | Fixed | Auto stays Air until Rohit's D-B2 (`AUTO_IS_REAL = false`). |

New tests: `closingWithAShotSoundingFadesItAndLetsTheTrackClose`, `speechDucksARepExhale12Db`, `theLoopRotatesTheShippedTakesAtEveryPreset`, `aTakeWithALongQuietEndStillFillsThePhase`, `aSlowStartIsSkippedSoTheTurnIsHeardEarly`, `loopIsLevelledOnAirsWeightedLeq`, `theTargetsAreAirsOwnLevels`, `streamedLeqMatchesTheArrayFilters`, `LoopRendersTest` (3), pipeline `FixRound1` (5). Render pins re-pinned (DSP change on purpose).
