# 3D human M3: more exercises (implementer report)

Branch `wip/3d-m3` (from main release-17 06d36259). All commits Rohit, no AI lines. Plan: reviews/3d-human-critique.md "M3" + Plan v2; docs/TODO.md "3D human".

## What plays in 3D now
- 3D view on 17 of 202 exercises (was 4: squat, goblet, sumo, chair pose), the other 185 keep the drawing. New by exercise id (`Moves3d.forExercise`): split_squat, lunge, reverse_lunge, push_up, knee_push_up, diamond_push_up, plank_pose (high plank), plank (forearm), dumbbell_curl, front_raise, lateral_raise, goblet_squat, sumo_squat, brisk_walk, jog; squat and chair_pose stay by archetype (M2).
- Not mapped on purpose: jump_lunge, walking_lunge, bulgarian_split_squat, incline/decline/pike push-up, plank_jack, plank_shoulder_tap, side planks, back/front squat (barbell), sprint intervals.
- Props: our own hex dumbbell mesh (108 verts, steel handle + rubber heads), drawn by the renderer, casts shadow, fingers wrap the handle (procedural grip). Curl/raises hold one per hand; goblet and sumo hold one upright at the chest, so their "Shown without the weight" note is gone (it stays only where a move holds nothing).
- Walk and easy jog from the Bath averages (Carter J, et al. 2024, CC BY 4.0). Credit under the inline view and in full screen (EN/HI), in Settings → 3D view, on the Licences screen (new CC BY 4.0 row + licence text with the changes), THIRD_PARTY_LICENSES updated. Gait JSON moved to core main resources (21 KB raw, ~16 KB deflated in the APK).

## How the moves are built (core/human3d)
- `Move3d` base (Clip3d standing, `SplitClip` lunges, `PlankClip` push-ups/planks, `GaitMove` walk/jog), contact bits per time, still pose for goldens/turntable.
- Lunges: rear heel pitches about the ball, 2D balance on the pelvis, smooth reach limit; forward lunge = dynamic step (support = stance foot + landing footprint while the weight travels).
- Push-ups: rigid body line about the toes (or a rolling kneecap measured on the mesh), wrists fixed flat, depth solved in elbow space.
- Gait: treadmill frame (ground moves at the belt speed from the data). Stance rolls on the heel rocker without slip (foot depth profile measured on the mesh, rolled along the turned-out foot line), then turns on the ball. Swing height blends ball pivot → data clearance → heel rocker (same pitch in all three, so the lowest point stays on/above the floor); toes kept off the floor with a C1 bound.

## Hard tests (M3MovesTest, both bodies, on the v4 mesh)
| move | slide | lowest | CoM margin | max accel (limit) | knee/elbow at still |
|---|---|---|---|---|---|
| split squat | 0.00 | 0.00 | 3.6 / 3.7 cm | 205 (800) | 0.96–0.97 / ≥0.99 |
| lunge | 0.00 | 0.00 | 2.2 / 2.4 | 2070 (5000) | 0.96–0.97 |
| reverse lunge | 0.00 | 0.00 | 3.4 | 4039 (5000) | 0.97 |
| push-up / diamond / high plank / forearm plank | ≤ 0.01 | ≥ −0.09 | 15–27 | ≤ 384 (800) | ≥ 0.96 |
| knee push-up | 0.74 / 0.59 | −0.82 | 22–23 | 472 | 0.97 / 0.96 |
| curl, front/lateral raise | 0.00 | 0.00 | 11 | ≤ 562 | elbow ≥ 0.97; 0 verts inside the dumbbell |
| goblet / sumo | 0.00 | 0.00 | 9–11 | ≤ 482 | knee ≥ 0.93, elbow 0.905–0.93 |
| walk | **1.83 / 1.98** | −0.29 | (dynamic) | 16470 (24272) | 1.03–1.05 |
| jog | 0.38 / 0.45 | −0.29 | (dynamic) | 33820 (35984) | 0.97–1.00 |
Slide in mm (horizontal motion of planted vertices while within 6 mm of the floor), lowest in mm, accel deg/s². Velocity jump at keys/wrap ≤ 0.3 deg/s (step 1e-5 s so the gait's own acceleration isn't read as a kink). 0 B per frame. Core 1304 tests, 0 failed (1 old skip).
Definitions to review: dynamic-step support for the forward lunge; gait accel limit = 3× the data's own peak; gait balance not checked statically (it's a gait).

## Look (renders checked one by one: screens/3d-m3/renders, sheets/)
- Good: push-up chest a fist off the floor with a straight line; knee push-up shins up; forearm plank; lunges' back knee just over the floor; dumbbells in the hands with fingers round the handle; walk/jog read as human gait, heel strike visible.
- Weak (for the critic): walk slide 1.98 mm on the male is right under the 2 mm gate (heel-rocker phase; part is the metric counting rolling); goblet hold grips the handle rather than cupping the top bell; diamond hands ~14 cm apart (not touching); lateral raise shadow spreads wide at the top; no face/eye motion during effort.

## CI, size, goldens
- Goldens: 57 (27 squat unchanged bit for bit + 30 new: f/m × 15 moves, still pose, three-quarter), write run 52665750659. Review renders: still + start × three-quarter + side × both bodies, dark for prop moves.
- Screenshots: 86b curl (no "without the weight" note), 86c walk (credit on its own line under the hint), 86d walk full screen (credit under the hint); light/dark/big text/Hindi (ci-screens-wip-3d-m3, copied to screens/3d-m3/ui).
- Size gate f29a735e: APK +67,115 B / AAB +44,793 B over release-17 → ~2.73 MB of the 3 MB cap used (AAB), ~0.27 MB left.
- v5 body packs (wip/3d-human) not published yet → not merged.

## Open / next
- Critic + code review + tester loop on wip/3d-m3. Gait loads its JSON on first use on the main thread (~20 KB parse).
- More M3 batches: hinge/deadlift (barbell prop), presses/rows, jumping jack, glute bridge/floor moves, yoga standing poses; walking lunge and bulgarian split squat (bench prop).

## Gait accuracy (wip/3d-m3-gait, c782d7aa + goldens 32d22b3d; origin/main release-18 merged first, 1a7d44ec)
Goal: knee/hip RMS ≤ 3° vs the Bath (Carter 2024) averages with every existing gate passing. Done; not merged (recheck first).

**How.** The per-moment solver (FK legs from the data angles, stance feet on the belt, heel-up toe chain, swing joins) now only gives targets. On the first frame the whole cycle is fitted:
- Pelvis: periodic cubic B-spline (C2, 64 coefficients/axis), Gauss-Newton over 300 samples of every stance leg's terms: length (weighed up as the data's knee straightens below 12°, so a landing leg keeps its bend instead of going straight), direction at 1 % (hip angle), pull to the data's place, bending penalty (τ 14 ms). Unknowns also include each foot's fore plant and the belt speed (≥ 97.5 % of the data's own heel speed on our leg). Replaces the per-moment placement + Gaussian.
- Feet: ankle xyz, foot pitch, toe pitch = smoothing-spline fits of the solver's stance + swing (96 coeff., stance weighted 100×; τ 15 ms ankle/pitch, 20 ms toes). Frames play the loops (0 B/frame); the knee bends toward the data's FK knee.
- `PSpline` (GaitMove.kt): periodic B-spline eval, bend penalty, dense Cholesky.

**Numbers (both bodies; before → now).**
| check | walk | jog | gate |
|---|---|---|---|
| knee RMS | 3.0–3.4 → **2.04 / 2.10** | 1.6–1.8 → **1.00 / 1.20** | ≤ 3 |
| hip RMS | 1.3–1.6 → **1.11 / 1.12** | 0.7–0.8 → **0.42 / 0.54** | ≤ 3 |
| max angular accel | 169–178k → **22.7k / 23.0k** | 84–161k → **32.2k / 33.1k** | 24.3k / 36.0k |
| velocity jump at keys (toe-off incl.) | 2.8 → **0.17** | 5.0–5.3 → **0.19** | ≤ 2 |
| belt | 4.38 / 4.48 → **4.52 / 4.60 km/h** | 8.90 / 9.07 | walk ≥ 4.41 / 4.50 |
| slide / lowest | 0.10–0.12 → 0.70 / 0.79 mm; ≥ −0.31 mm | 0.10 / 0.14; ≥ −0.31 | < 2 / > −2 |
| swing knee peak | 67–68 vs 69 at the data's time | 90–91 vs 91 | now ≤ 4°, ≤ 2 % |
IK miss 0; CoM, dense contact, arms, wrap all pass. Core 1325/0 (1 old skip) with packs. First-frame solve ~50–65 ms warm on desktop JVM (was ~32; fitPelvis 10–20 ms).

**Test tightened.** GaitFidelityTest: knee and hip ≤ 3° RMS per leg (`RMS_MAX`), swing knee peak within 4° and 2 % of the stride (was 16° / 20° / 5 %).

**Self-check of the clips (stills, screens/3d-m3/sheets/gait-f-{walk,jog}-{1x,half}-stills.jpg; clips, goldens, renders refreshed).** Walk: heel strike, flat foot and push-off read clearly, knees never snap straight, arms opposite. Jog: flight phase, knee drive and fists fine; no pops at ½×. Weak: walk slide grew to ~0.8 mm (spline rounding at the heel strike, still far inside 2 mm); accel margin ~5 % (walk) / ~8 % (jog); the m-* walk/jog clips aren't made by the render CI (f only).

**Goldens.** 6 gait goldens rewritten (write run 52733394159), walk posters refreshed; the other 57 bit-identical.
