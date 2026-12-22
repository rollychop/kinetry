# Review: wip/fix-squat (fd3cbbc) vs main

**Verdict: CHANGES NEEDED**

Tests: `tools/core-test test` passes. 431 tests, 0 failures, 0 errors, 1 skipped.

The squat fix itself looks right: the gate only applies at setup, side is picked by leg visibility, and walking strides are rejected. The trouble is that the setup-gate relaxation sits in the base `RepCoach`, so every rep coach gets it.

## Findings

1. **HIGH: Coach.kt:173.** The mid-set gate relaxation applies to every rep coach. `effectiveReady = if (setActive) raw != null else rawReady` turns off `ready()` for PushUp (body horizontal), GluteBridge (lying) and JumpingJack (upright) once the counter arms. It stays off until the person has been out of frame for 1.5 s. Example: someone finishes push-ups, stands up in frame and bends their arms (drinking, fixing the phone). That now counts reps or no-reps and speaks rep cues. This breaks PushUpCoach's documented guarantee ("bending the arms while standing never counts or cues"). The same goes for a bridge user sitting up. None of these coaches has a `windowValid` to catch it.
   *Fix:* make it opt-in. Add `protected open val gateOnlyAtSetup = false` in RepCoach, override it to true in SquatCoach (and in LungeCoach if wanted), and use `effectiveReady = if (setActive && gateOnlyAtSetup) raw != null else rawReady`. Also add a regression test: push-up armed, then a standing pose with an elbow bend gives 0 reps and 0 no-reps.

2. **MEDIUM: RepCoaches.kt:118.** The `windowValid` deep exception lets lifted-foot movements through. `!unplanted || windowMin <= peak` accepts any unplanted window whose near knee goes to 100° or below. A high-knee march, a step-up, a jog or lifting a foot to tie a shoe can all reach that. During a set, nothing else stops them, because the gate is off. They count as reps.
   *Fix:* the exception should also require real squat evidence. Option (a): hip drop. The near hip y falls by at least about 0.25 of the standing leg length compared with the TOP baseline (you already record the leg baseline). Option (b): when both knees are usable, both bend past `start`. Add a test: a march with the near knee at 90° and the far ankle lifted gives 0 reps.

3. **MEDIUM: RepCoaches.kt:104–110.** `windowMin` uses the raw knee, but the counter uses the smoothed value. A noisy raw dip to 100° or below makes a stride window "valid" while the smoothed peak is never reached. The counter then reports `NoRep(DEPTH)` and says "Go a bit lower" to someone walking.
   *Fix:* track the minimum from the smoothed feature. Do it in `observe()`, which already gets the smoothed `feature`, or pass `value` through. Keep `feature()` free of side effects except the unplanted flag.

4. **LOW: RepCoaches.kt:104–105.** `startWindow()` runs on every idle or TOP frame, and the base also calls it when a window opens (Coach.kt `newWindow && event == null`). On the frame where a rep begins, the base call wipes the unplanted flag and minimum that `feature()` just set. Today this is harmless (that frame sits at about 139°), but the double reset is fragile.
   *Fix:* drop the per-frame `startWindow()` in `feature()` and rely on the base's window start. Or only accumulate when `counter.phase` is MOVING or BOTTOM after the update, for example in `observe()`.

5. **LOW: Coach.kt:219.** Faults use `rawReady`. For push-up and bridge, that correctly stops posture cues while standing between sets, so keep it. But for squat, the failure case (far-ankle drift at the bottom) makes `rawReady` false exactly at depth. "Chest up" and "Keep heels down" are then silenced on most deep reps, and so are heel-baseline updates during that time.
   *Fix:* once finding 1 is in, use `effectiveReady` for faults when `gateOnlyAtSetup` is true. For squat, base the fault gate on the near ankle only.

6. **LOW: Coach.kt:185–189.** The held key angle can stick when `keyAngle()` returns null while `value` is not null. The `?:` covers the whole expression, so a held value is also used when the feature is tracked but `keyAngle` is null. JumpingJackCoach does this: its arm is NaN, so `keyAngle` returns null. The value is then written back to `lastKeyAngle` each frame, so the HUD shows a stale angle forever. The traces' keyMin and keyMax are not affected, since it repeats a value already seen.
   *Fix:* hold only when `value == null`: `val key = if (value != null) keyAngle(...) else lastKeyAngle?.takeIf{...}`.

7. **LOW: Coach.kt:104.** Side-switch hold changes for every coach. The base default selector now uses `sideSwitchHoldMs = 1000`, where `SideSelector()` used 500 before. PushUp, Bridge and Jack now take twice as long to switch sides. It may be fine, but it isn't mentioned or tested. If unintended, keep 500 as the base default and use 1000 only for leg coaches.

8. **LOW: RepCoaches.kt:232.** Lunge now uses LEG side selection with a 1 s hold, but no lunge test was added. The owner reports split squats need tweaks, so run the lunge and split-squat archetype tests on a side view with the far leg dimmed before merging.

9. **INFO: tests.** The five new `RepCounterTest` cases only exercise `RepCounter`, which this commit doesn't change, so they would pass on main too. They are not regression tests for this bug. The real regression test is `squatCountsWhenFarAnkleDriftsAtBottomWithoutGetReadyCue`, which fails on main by reasoning (about 700 ms not-ready at the bottom leads to Abandoned). It uses the synthetic archetype depth, not the 56–94° range seen on the phone. Add one coach-level case with the knee at about 56° at the bottom and the far-leg ankle drifted. Also, a far leg that is truly hidden (null positions) makes `ready()` return true, so that case never failed. The fix is about a far ankle that is placed but drifts.

Clock reset (Coach.kt:161) and the leave-frame re-arm logic look correct.
