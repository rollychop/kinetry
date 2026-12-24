# Tester report: guided mode G-A (wip/guided c0eed8f)

Branch: `wip/guided-tests` at **95b5709** (from wip/guided c0eed8f), tests only. CI **green** (run 51431994961: `:core:test`, `:app:testDebugUnitTest`, debug APK, release check). Core tests also green locally (`tools/core-test`).
Bug check: `wip/guided-tests-bugcheck` (ca1e124, not for merge; safe to delete) ran the app BUG test un-ignored: it failed as expected (run 51432510485, 558 tests, 1 failed). The 8 core BUG tests were run un-ignored locally: all 8 failed as expected.
Note: the commit title says "11 known bugs"; the real count is **9** (8 core + 1 app).

## Files added
- `core/src/test/kotlin/app/klabs/kinetry/core/cue/GuidedModeBreakTest.kt` (40 tests, 8 `@Ignore` BUG)
- `app/src/test/java/app/klabs/kinetry/ui/player/HandsFreeBreakTest.kt` (Robolectric, 14 tests, 1 `@Ignore` BUG)
- `app/src/test/java/app/klabs/kinetry/ui/player/HandsFreeHindiTest.kt` (Robolectric, Hindi screen, 2 tests)
- `app/src/test/java/app/klabs/kinetry/data/GuidedSettingsBreakTest.kt` (level migration, 3 tests)

## Bugs (each `@Ignore("BUG: …")`, failed once un-ignored)
| # | Test | Bug | Severity |
|---|---|---|---|
| B1 | `aCameraSetHandedBackResumesTheGuide` | Opening the camera coach stops the player screen → `vm.background()` holds the guide; `logCameraSet` doesn't clear `held` (Log set does), so in Auto the next move never starts by itself after a camera set. | major |
| B2 | `inAskALongPressOnAWaitingHoldDoesNotStartIt` | In Ask, the 1 s hold (Pause) on a hold waiting for Done starts its lead-in: `togglePause` calls `resumeGuide` whenever `readyAt == null`. Pause must not start anything. | major |
| B3 | `skippingARestBeforeAHoldInAutoStillGivesALeadIn` | In Auto, Skip rest (or −15 s to zero) before a hold starts the hold's timer at once (`startsAfterRest`), with no 3-2-1 to get into the pose (design rule 9). Expected: Ready with a lead-in. | major |
| B4 | `airPlusToneHasTheToneWellUnderTheAir` | Air + tone's tone is ~+1 dB above the noise (30 % of the power in the tone's band; −12 dB would be ~3 %), not "−12 dB under" as documented. Same as UI critique S1. | major |
| B5 | `theLongestCycleRendersWithinALowEndPhoneBudget` | 16 s AIR_TONE cycle: best of 3 = 73 ms on desktop JVM (≈ 0.4–1 s on a 2 GB A53 phone; budget 150 ms), and it renders on the audio thread. Same as S2. | major |
| B6 | `floorASlidingPalmIsNotAPause` (app) | Floor: a palm sliding across the screen for 1 s toggles pause (no touch-slop check in the long-press detector). | minor |
| B7 | `theFinishSheetRepCountIsAPlural` | `finish_guided_reps` is a plain "%d reps": a 1-rep set shows "1 reps". | minor |
| B8 | `thePickerPointsToTheSettingsAsTheyAreNamed` | `hf_pick_sub` names "Sound and voice, More" (EN) / "सेटिंग्स, आवाज़, और" (HI, reads "and"), not the real "Sound & voice › More sound options". | minor |
| B9 | `hindiPaceSecondsAreSpelledOut` | Hindi pace stepper "%s से." (reads as "from"); use सेकंड. | minor |

Not covered by a test (found while testing):
- **Finish-sheet order after Undo:** `Player.restoreSet` appends the set to the end of the list; the finish sheet's hands-free group iterates `state.sets` in list order, so after delete + Undo it lists "set 3" before "set 2". Sort the group by entry and set number. (minor)
- **`SessionAudio`** (stop/start, pace change mid-hold, CPU) needs a real AudioTrack: not testable on Robolectric; covered by the render tests and real-phone checks 57–64.
- **Earphone keys on real Bluetooth** stay real-phone check 60; the opt-in default and key mapping are tested.

## What passes (no bug)
- **Modes × kinds:** bodyweight and weighted rep sets never log by timeout in Auto/Ask/Manual (60 min run); interval blocks with `restSec 0` auto-start in Auto only, each block after a fresh lead-in, and run to Done; Ask needs exactly one Done per pose, a second Done in a lead-in does nothing; Manual is today's player for holds, planks, blocks and reps; a mixed workout in Auto needs a Done only for the rep set; a camera set logs as CAMERA (not GUIDED) and the next move gets its lead-in (when not held).
- **restSec 0:** a hold after a rep set gets an 8 s lead-in and its timer starts on the clock at the lead-in's end, even when the tick is late; no lead-in shorter than the 3-2-1.
- **Process death / Home:** held mid-lead-in survives the draft, starts nothing 3 h later, plans no GO; restored during a rest or a running hold finishes that part but starts nothing after; `restored` is idempotent; the first Done after a restore resumes and logs nothing, and the 2 s guard applies to the fresh anchor.
- **Pause / +15 s:** pause in a lead-in holds; resume gives a full fresh lead-in; +15 s on a rest moves the auto-start exactly; a paused rest never runs out; a paused hold has no breath bed and the bed's zero moves by the pause.
- **Done / GUIDED:** early-tap guard is exactly 2,000 ms (also after a rest); Done logs the stepper's numbers (7 × 37.5 kg) as GUIDED; Done in a running hold, an Auto rest or a side switch (Ask) is ignored; edit/delete/undo keep GUIDED and set numbers; GUIDED survives `toSession`, export → import, and a backup without `source` reads as manual; switching Auto → Manual mid-lead-in stops the countdown, back to Auto waits for Resume.
- **Breath:** custom paces clamp/snap for 0, negatives, huge values and broken text, cycle ≤ 16 s over a 0–20 s grid; holds of 1–8 s get no bed; a 60 s hold's bed stops at 57 s; a pace change keeps the hold clock; Bell/Off/plank/reps never get a bed; every rate 8–96 kHz × extreme paces × both styles renders the right length, peak ≤ −1 dBFS, silent turn and loop; a different seed keeps the level within 0.5 dB.
- **Hands-free screen (Robolectric):** Floor single tap does nothing; triple tap = one Done; two taps 1.5 s apart are not a double tap; status lines per phase ("Set 1 of 3 / Double-tap when done", "Starts in 3 s / Hold to pause", "Double-tap to start", "Paused · hold to resume"); TalkBack node reads the status; Pocket ignores a 30 % two-finger swipe, a two-finger swipe down, a full one-finger swipe up and a one-finger swipe down, has no Exit and no double-tap hint, and has exactly one "Unlock" TalkBack action; the picker comes first, has no gesture layer, records the pick, and "Not now" exits without a Done.
- **Hindi:** hands-free screen shows "सेट 1, कुल 3", "हो जाने पर दो बार टैप करें", "बाहर", the Pocket lock line; every `strings_guide.xml` key exists in Hindi with the same format arguments, none blank or left in English; no first-person verbs.
- **Settings / level migration:** every earlier Voice detail keeps its value and `picked` flag, nothing auto-starts after the update, Guided → Bell only when no breath style was saved, a later pick wins, an unknown level reads as the default, earphone buttons stay off.

## For the fixer
Merge `wip/guided-tests`, fix B1–B9 (B4/B5 together with UI critique S1/S2; B8/B9 with U4/U5), remove each `@Ignore`, and re-pin `PINNED_AIR_48K` only if the Air (not Air + tone) maths changes. Delete `wip/guided-tests-bugcheck` when the proxy allows.

## Fix round 1 (wip/guided affb774, CI green run 51469892189)
All 9 bugs fixed and un-ignored; core 1,064+ tests and app tests green.

| # | Status | Fix |
|---|---|---|
| B1 | Fixed | `logCameraSet` clears `held` (like Log set). |
| B2 | Fixed | `togglePause` never starts a waiting Ask hold. |
| B3 | Fixed | Skip rest / −15 s to zero before a hold or block in Auto → Ready with a full lead-in (`endRestEarly`); test for −15 s added. |
| B4 | Fixed | Tone ≈ −12 dB under the noise. |
| B5 | Fixed | Render ≤ 30 ms desktop (cheaper DSP) and off the audio thread. |
| B6 | Fixed | Floor long press needs stillness. |
| B7 | Fixed | `finish_guided_reps` is a plural. |
| B8 | Fixed | Picker path names the real screens (EN/HI). |
| B9 | Fixed | Hindi pace "%s सेकंड". |
| Note | Fixed | Finish sheet order after delete + Undo: `PlayerState.guidedSets()` sorts by move, then set; test added. |
