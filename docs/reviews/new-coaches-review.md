# Review: wip/new-coaches (293c278): new camera coaches

**Verdict: FAIL.** There are 2 majors and no blockers. Fix the majors, then re-review.

Tests: branch `wip/new-coaches-tests` (278ffb6) adds `core/src/test/kotlin/app/klabs/kinetry/core/coach/NewCoachesAdversarialTest.kt`, with 22 tests: 15 pass and 7 are `@Ignore("BUG: …")`. The full core suite has 603 tests, 0 failures and 8 skipped (7 of the skips are new). No main code was changed.

## What passed
- **Angles match the movement and the camera view.** RDL uses the hip angle with a foot-lift and lean gate. Crunch uses the trunk lift. Reverse crunch, leg raise and V-up use the hip angle. Donkey kick uses signed hip extension. Front raise uses hip–shoulder–wrist. Sumo squat uses the mean knee angle, front view. Side lunge uses the more bent knee plus step width and the other knee. Side-lying leg raise uses the top leg's hip angle, front view.
- **No new coach counts a rep for another move filmed the same way.** This was checked for all 10 new rep coaches, at 30 and 15 fps, against each other and against squat, push-up, lunge, bridge and jumping jack. The only exception is sumo watching a wide squat, which is expected. The crunch and leg-raise coaches see nothing at all from each other.
- **These cases all pass:**
  - 1.5% landmark noise at 30 and 15 fps (all coaches except the side-lying leg raise)
  - 2% noise never over-counts
  - lying or kneeling still with 2% noise gives no reps (all except the side-lying leg raise)
  - 10% dropped frames at 15 fps
  - the far side dimmed to 0.3 visibility
  - a 1.5 s dropout mid-set
  - front raise with the legs hidden
- **Per-leg tallies are correct** when the legs alternate rep by rep: RDL, side lunge and donkey kick at 30 and 15 fps. The jump lunge also alternates correctly (existing test).
- **Holds stop counting when the pose drifts out:**
  - thunderbolt rising to a tall kneel
  - raised-leg pose with the legs lowered
  - reverse tabletop with the hips sagging
- **No regressions in the older coaches.** `timingConfig` and the other helpers only became `internal`. Lunge with `jump=false` keeps the 160° rest. `RepTarget` and `cameraChecks` now read from `Coaches.repRange` and `Coaches.checks` with the same values as before.
- **Replays still load.** The new threshold blocks all have defaults, the old recorded-set tests pass, and the replay header grew to about 2.5 KB, which is fine.
- **Content and cues:** 37 camera exercises with the right ids, views and variants. The en and hi cues are 2–4 words and the Hindi reads well.

## Findings

| # | Sev | Where | Problem | Fix |
|---|-----|-------|---------|-----|
| 1 | **Major** | MoreRepCoaches.kt:186, :194 | V-up checks that the user is lying only before the set (`gateOnlyAtSetup`) and counts on the hip angle alone. So a straight-leg sit-up counts as a V-up (5/5 in the test). After a set, standing up and sitting on a chair while still in the picture adds V-ups (3 extra in the test). | Add a `windowValid` that needs the legs to lift at the peak: the hip→ankle line at least 25° from horizontal. Keep the setup gate. Alternatively, check the lying gate again whenever the counter is in TOP/IDLE. |
| 2 | **Major** | MoreRepCoaches.kt:392–396 + :407 (sumo); :450 + :470–471 (side lunge); Thresholds.kt:317, :334 | `liveFaults` runs only when `rawReady` is true, and `ready()` needs a torso lean of 30° or less. "Chest up" fires above 35° for sumo and above 45° for side lunge, so it can never fire. It is still listed in `Coaches.checks`, so the exercise page promises a check the coach never gives. Also, in a front view `torsoLean` only measures a sideways tilt, not the chest dropping forward. | Remove CHEST_UP from both coaches and from `checks()`. If it is wanted, measure the forward lean from torso shortening against a standing baseline. Apply the lean gate only while the counter is IDLE/TOP. |
| 3 | Medium | Thresholds.kt:342 (SideLegRaise), MoreRepCoaches.kt:502–505 | The band is narrow: rest 165°, start 157°, peak 145°, applied to the smaller of two noisy hip angles near 180°. At 1.5% noise it gives spurious no-reps and lost reps. Lying still with 2% noise gives 6–9 no-reps in 10 s, each one saying "Lift your leg higher" while the user rests. | Use the top leg (fixed for the set) instead of the per-frame minimum, or smooth both legs before taking the minimum. Widen to start 152° and peak 140°, and add a short dwell before arming. |
| 4 | Medium | MoreRepCoaches.kt:36–44 | `trunkLift` is unsigned, so a glute bridge (hips above shoulders) reads as a curl. A crunch coach watching bridges gives 5 no-reps with "Curl up higher". | Count the lift only when the shoulder is above the hip (shoulder y < hip y). |
| 5 | Minor | MoreRepCoaches.kt:97–103, :128 | RDL: if the far ankle's visibility is below 0.25, `footLift` is NaN, every window is dropped silently and the user gets no feedback. | If the lift is unknown, fall back to the knee or ankle of the side that can be seen, or show a framing hint. |
| 6 | Minor | MoreRepCoaches.kt:192–203 | The leg-raise and V-up coaches give a no-rep for each glute bridge (the hip angle passes the start angle on the way down from the bridge top). | Covered if the fix for #1 adds a leg-lift check to `windowValid`. |
| 7 | Minor | CoachSession.kt:235 (FLOOR); CoachScreen placement text | `side_leg_raise` is a lying move but is not in FLOOR, so the setup text says "hip height … facing you". | Add a floor + facing-you setup string, or add it to FLOOR with suitable wording. |
| 8 | Minor | CoachJoints.kt:123 | LEGS_STRAIGHT highlights the knee on `angles.side`. For the side-lying leg raise (front view) that can be the bottom leg, not the lifted one. | Highlight the lifted leg (the same side as `windowSide`). |
| 9 | Nit | content `thunderbolt_pose` torso_lean target 5 ± 15 | `cueIfLow` can never fire, because a lean is never negative. | Harmless. You could drop it or set the target to 10 ± 10. |

## Bugs (`@Ignore` in NewCoachesAdversarialTest)
1. `straightLegSitUpIsNotAVUp`: V-up counts sit-ups (#1).
2. `sittingOnAChairAfterAVUpSetCountsNothing`: chair sits counted after a set (#1).
3. `sumoSquatLeaningGetsChestUp`: CHEST_UP never fires (#2).
4. `sideLungeLeaningGetsChestUp`: CHEST_UP never fires (#2).
5. `sideLegRaiseWithOneAndAHalfPercentNoise`: noise gives no-reps (#3).
6. `sideLegRaiseLyingStillWithTwoPercentNoise`: no-reps while lying still (#3).
7. `crunchCoachGivesNoNoRepsForGluteBridges`: a bridge reads as a crunch (#4).

When each bug is fixed, remove its `@Ignore` in the same commit.
