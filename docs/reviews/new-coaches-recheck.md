# Re-check: wip/new-coaches fix (278ffb6..5c3dcc0)

**Verdict: PASS.** No blockers or majors are left. Two minor notes are below.

Tests: `tools/core-test` on 5c3dcc0 ran 604 tests with 0 failures and 1 skip (the older skip). All 7 `@Ignore("BUG")` tests are enabled and pass. New tests cover glute bridges for leg raise and V-up, and the RDL with the far ankle hidden. CI run 51064031250 is green.

## Earlier findings
| # | Was | Now |
|---|-----|-----|
| 1 Major | V-up counted sit-ups and chair sits | Fixed. `gateOnlyAtSetup` is gone. `ready` needs lying within 1 s (`vUpLyingGraceMs`) or a rep already under way. `windowValid` needs the legs to lift 25° or more (leg raise: 20°). `legLift` is signed, so ankles below the hips (sitting, standing, a bridge) never pass. `lastLyingMs` resets in `reset()` and is guarded against clock jumps. |
| 2 Major | Sumo squat and side lunge "Chest up" could never fire | Fixed. It is removed from both coaches, from `Coaches.checks` and from the unused thresholds. The exercise JSON lists "Chest up" only for squat, lat pulldown, chair pose and cossack squat, not these two. A test checks that neither the check list nor the cues include it. |
| 3 Medium | Side-lying leg raise: noise gave no-reps | Fixed. The thigh angle is now signed against the body line (shoulder mid to hip mid). The sign stays right whichever way the head points, as I checked by hand. The thresholds are start 160 and minRom 20. The noise and lying-still tests pass. |
| 4 Medium | Crunch counted glute bridges | Fixed. `trunkLift` is signed. The lying gates use `abs()`, so they behave as before. |
| 5 Minor | RDL went silent when the far ankle was hidden | Fixed. With no ankle seen during the rep, a rep counts on the lean plus the hips being 30° or more apart, with the standing knee straight if it can be seen. A two-footed bend or a squat has equal hip angles, so it is dropped. |
| 6 Minor | Leg raise and V-up gave a no-rep for each bridge | Fixed by the leg-lift check. A test covers it. |
| 7 Minor | Floor setup text | Fixed. New `coach_setup_floor_front` and `camera_setup_step2_floor_front` strings in en and hi. `side_leg_raise` is added to FLOOR. |
| 8 Minor | LEGS_STRAIGHT marked the wrong knee | Fixed. In front view the higher knee is marked (`liftedLeg`). |

## New minor notes (do not block)
- RDL fallback: if the far hip angle is also missing (far knee or hip hidden), `split` is null and a window counts when the standing knee is 130° or more. A two-footed stiff-leg bend with the far leg fully hidden could then count. This is unlikely because side view usually sees both hips. You could require `split != null`, or show a framing hint.
- RDL: `liftSeen` is set by a single frame where the ankle can be seen. If the ankle shows at the start and then hides at the bottom, the rep is judged on the lift alone and may still be dropped silently. This is an edge case.
