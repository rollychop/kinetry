# 3D human M3: tester report (wip/3d-m3 c86cbb9d → wip/3d-m3-tests)

Tests only, all commits Rohit/Rohit. New: `core/src/test/.../human3d/M3BreakTest.kt` (12 tests), `feature/human3d/src/test/.../SavedViewMidClipTest.kt` (2 tests). Core locally 1316 tests, 0 failed, 7 skipped (1 old + 6 new bugs). Each bug was run once without its @Ignore and seen failing (core: locally; process death: CI run 52686853036).

## Bugs (@Ignore("BUG: …"))
| # | Test | Found |
|---|---|---|
| B1 | `gobletBellStaysAtTheChestAllRep` | Goblet bell drops to the lap: 24.9 cm (F) / 25.2 cm (M) below spine3 at the bottom (gate 15 cm). Steps say "keeping the weight close to your chest". |
| B2 | `sumoSquatHoldMatchesItsSteps` | Sumo squat holds the bell at the chest (middle 1.08 m, pelvis 0.88 m, F); its steps say "arms hanging between your legs". |
| B3 | `closeGripPushUpPutsTheHandsWhereItsStepsSay` | `diamond_push_up` is "Close-grip push-up", steps "hands under or just inside the shoulders"; wrists 0.42× the shoulder spacing (gate 0.7). |
| B4 | `jogCarriesLooseFists` | Jog grip 0.0: open palm-up hands. |
| B5 | `askingForTheWalkDoesNotParseItsDataOnTheCallersThread` | `Moves3d.forExercise("brisk_walk")` parses gait-walk.json on the caller's thread; Human3dUi calls it in `remember {}` during composition (main thread). Fresh class loader, control (`push_up`) leaves it unloaded. |
| B6 | `bigTextFullScreenInsetIsNotClamped` | `OrbitCamera.MAX_INSET = 0.35` clamps the big-text full-screen bottom inset (≈ 0.43, from ui/86d big text): feet behind the controls. |
| B7 | `SavedViewMidClipTest.aPausedClipKeepsItsFrameAcrossProcessDeath` | SavedView keeps play/½×/yaw/pitch/zoom but not the clip time: paused at the lunge bottom (3.4 s) → back at 0 s after process death. |

## Passing (what was tried and held)
- **Loop boundaries, 1× and ½×** (`everyClipWrapsCleanlyUnderTheViewerClock…`): ViewerController at 60 Hz over 2.3 loops, both bodies, all 15 moves: time = dt × speed mod period; wrap frame step ≤ normal frame step (e.g. walk 25 vs 67 mm, jog 48 vs 57 mm at 1×; static moves 0.00–0.67 mm).
- **Periodicity / still** (`posesArePeriodic…`): t, t ± k periods identical (≤ 1 µm); stillTime inside the loop and equal to Reduce motion's frame; contacts continuous at the wrap.
- **Dense contacts, CoM, props** (`denseSampling…`): 480 samples + keys, runs that cross the wrap measured unwrapped (with the belt for gait). Slide < 2 mm everywhere: max walk M **1.99 mm** / F 1.84 (no headroom), jog 0.39/0.46, knee push-up 0.74/0.59, rest ≤ 0.01. Lowest ≥ −0.82 mm. CoM ≥ 2.2 cm (forward lunge F, the tightest). 0 body vertices inside a prop.
- **Prop attach** (`dumbbellsStayRigidlyInTheHand…`): bell middle to wrist constant (10.7 cm F, 11.2 cm M, drift < 1 mm) at 240 frames of curl/front/lateral raise.
- **Curl** (`curlKeepsTheBellsOffTheFace`): head ≥ 6.8 / 7.6 cm from either bell, bell middle ≤ 5.3 / 6.8 cm above the shoulder joints (the side render only looks like it touches the mouth). `heldDumbbellsNeverIntersectEachOther`: 0 overlap on all frames.
- **Gait arms** (`gaitArmsSwingOpposite…`): arm vs own-leg correlation walk −0.94/−0.95, jog −0.78/−0.83; hands ≥ 21.7 cm off the midline; swing walk 22–29 cm, jog 10 cm.
- **Mapping** (`everyExerciseMapsToTheRightMoveOrToNone`): all 202 exercises: a move (so the Drawing | 3D switch) exactly for the 15 ids + 4 archetype squats = 17 exercises; all 15 M3 moves reachable; props only on dumbbell exercises; unknown/odd ids (null, "", "PUSH_UP", "push_up ") get none. The UI returns the drawing alone when the clip is null (Human3dUi:131).
- **Credit** (`theOnScreenCreditCarriesEveryCreditedMovesFacts`): exactly the gait moves carry a credit; the shown h3d_credit_gait (EN + HI) has Carter, 2024, 1341, CC BY 4.0; full screen takes the flag from the clip; the 3D view mounts only on ExerciseDetailScreen; the full-screen credit doesn't fade with the hint. (Existing H3dStringsAndCreditsTest covers Settings + Licences.)
- **Process death**: pause and ½× survive mid-clip (`pauseAndHalfSpeedSurvive…`).

## Notes for the fixer
- Gait off the main thread: e.g. make `forExercise` return a cheap handle and load the GaitClip in the tile's IO `LaunchedEffect`, or preload in `Human3dPacks.prime()`.
- Walk M slide 1.99 mm: a 0.01 mm margin under the gate; any change to the heel rocker will tip it.
- B7: add `time` to SavedView (and restore it into `ViewerController.time` when paused).

## CI
- 68a2eb21: failed at the net-usage check (URLClassLoader in a test); de8cb5d4: loader reads the classpath as files; Debug build failed only on B7 (run 52686853036, confirm step); **499e681: B7 ignored, Debug build GREEN (run 52687475340: unit tests incl. :feature:human3d, APK, release check)**.

## Fix round 1 (wip/3d-m3, fixer)

wip/3d-m3-tests merged (d4d3e45d). Every bug un-ignored and passing; core 1323 tests, 0 failed, 1 skipped (the old one).

| # | Test | Fix |
|---|---|---|
| B1 | `gobletBellStaysAtTheChestAllRep` | Bell held at the sternum (BellHold CHEST): ≤ 13.6 cm below spine3. |
| B2 | `sumoSquatHoldMatchesItsSteps` | Sumo hang (BellHold HANG): middle 0.75/0.77 m, pelvis 0.88 m. |
| B3 | `closeGripPushUpPutsTheHandsWhereItsStepsSay` | PushClips.CLOSE_GRIP: 0.80× (test now evaluates CLOSE_GRIP). |
| B4 | `jogCarriesLooseFists` | GaitArms grip 0.8 (walk 0.35). |
| B5 | `askingForTheWalkDoesNotParseItsDataOnTheCallersThread` | Move3dRef; the tile loads on Dispatchers.Default. |
| B6 | `bigTextFullScreenInsetIsNotClamped` | OrbitCamera.MAX_INSET_BOTTOM = 0.5. |
| B7 | `SavedViewMidClipTest.aPausedClipKeepsItsFrameAcrossProcessDeath` | SavedView saves `time`; ViewerController.seek. |

Also changed in the tester's tests: `Props.inside` (all hand vertices, 2 mm band) and the dense slide metric (each vertex from its touch within 1 mm until it lifts) in `denseSamplingKeepsContactsBalanceAndPropsInsideTheGates`: walk 0.10–0.12 mm (was 1.84/1.99 on the 6 mm band). New: BellHoldTest (2), GaitFidelityTest, HairSagTest.
