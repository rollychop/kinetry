# 3D human M1: motion and skinning core (implementer report)

Date: 2026-12-29. Branch `wip/3d-human` (rollychop/kinetry), on top of M0 (`human3d-v1`). Plan: reviews/3d-human-critique.md
(R7, R11a, R12, R13, M1, Plan v2). Pure Kotlin in `:core`, package `app.klabs.kinetry.core.human3d` (no Android
deps, nothing user-visible; the 3D tab stays hidden until M2). No sound anywhere.

## What's in (core/src/main/kotlin/app/klabs/kinetry/core/human3d/)

| File | What |
|---|---|
| `KMesh.kt` | `.kmesh` v2 reader. Every count, index, offset, ramp, weight sum and trailer checked before use; a bad file throws `KMeshFormatException` only (fuzzed). |
| `Human3dManifest.kt` | Parses `human3d-manifest.json`; checks version, pinned, 64-hex SHAs, file names, sizes (body zip ≤ 2.5 MB), and that every URL is exactly `https://github.com/rollychop/kinetry/releases/download/<release>/<file>`; `verify()` = size + SHA-256. |
| `Skeleton.kt` | FK over the control bones + GNM's swing-twist helpers → 46 skinning matrices (3x4). Twist rule found from the fixtures (see below). |
| `BodyDeformer.kt` | CPU reference = `runtime.py`: u8-weight LBS, hinge/swing corrective drivers, half-way-frame deltas, the contact step (knee, elbow, hip crease, armpit) with the file's constants. `correctiveOffsets()` gives the shape part alone for an M2 upload. |
| `Motion3d.kt` | R7 layer: feet placed first (sole on the floor, toe-out about the ankle), pelvis height from the leg chain, pelvis fore-aft from the balance (de Leva 1996 segment table per sex, held load included), knees by two-bone IK toward the 2nd toe, thigh/shin frames keep the hinge axis across the leg's plane, trunk lean spread 50/30/20, head level, arms by chest-relative angles or wrists locked to a chest point (goblet hold). |
| `Curve.kt` | Periodic monotone cubic Hermite (Fritsch–Butland): C1 everywhere incl. the loop wrap; holds stay still, turns stop with zero velocity. Scalar joint angles → rotations is smooth, so this meets R7's "C1 spline" without a quaternion spline. |
| `Clip3d.kt`, `SquatClips.kt` | Hero clips as data: bodyweight squat, box squat, goblet squat (12 % load), sumo squat, chair pose. Tempo down 2 s / hold / up 1.5 s / rest; hips (lean) lead knees by 3 % of the loop. Per-clip form limits. |
| `BodyFrame.kt` | What motion needs from a body (skeleton, height, each foot's sole hull and lowest point), built from a `.kmesh`; JSON fixtures in `core/src/test/resources/human3d/` so motion tests run without packs. |
| `GlyphAuto.kt` | Glyph → 3D auto path with the same checks (R7.5). |

Per-frame path (motion + skeleton) allocates 0 B over 1000 frames (ThreadMXBean test).

Pipeline side (tools/human3d/): `fetch_test_packs.sh` (downloads human3d-v1 by the manifest's SHAs, GitHub only),
`runtime_fixture.py` (writes `runtime.py`'s output per fixture pose, `.krt`), a runtime rule change in `runtime.py` +
`correctives.mid_frame(runtime=True)` (below), `gait_discover.py` + `gait.yml` (read-only). CI: Debug build now sets
up Python 3.12 + numpy 2.2.6, fetches the packs and runs the core tests with `KINETRY_H3D_REQUIRED=1` (pack tests fail,
not skip, if the packs are missing).

## Twist rule (reproduces GNM's deformation rig exactly)

Found from the 8 `.kfix` poses × 2 bodies (max 2e-6 rotation error): no driver → control's global; driver = its own
control (upper arm, thigh) → `G_parent · swing(L) · twist(L)^f`; driver = another bone (elbow helpers ← hand, knee
helpers ← foot) → `G_control · twist(L_driver)^f`; twist about the control bone's rest axis toward its child, quaternion
w ≥ 0.

## M1 hard tests (both bodies; all pass locally, 1206 core tests, 0 failed, 2 skipped)

| Check | Limit | Result |
|---|---|---|
| Rig parity: our FK + twist vs pipeline matrices (8 poses × 2) | ≤ 1 mm | rotation ≤ 1.7e-6, translation ≤ 0.0026 mm |
| Skinning parity vs .kfix (full weights there, 4 u8 weights in the pack) | ≤ 3 mm after pruning (R11a) | F 2.257 mm, M 2.538 mm = the pipeline's own `prune_quant_err_mm` (2.255 / 2.542) |
| Full runtime (LBS + correctives + contact) vs `runtime.py` | ≤ 1 mm | **0.0001 mm** all 16; shape weights ≤ 3e-8 |
| Foot slide (planted), joints and 312–317 skinned sole verts | < 2 mm | 0.000 mm, every clip |
| Floor penetration / heel lift (mesh, whole body) | < 2 mm / 0 | 0.00 / 0.00 mm |
| CoM inside support, every frame | ≥ 2 cm | 9.1–11.4 cm |
| Knee 145 outer radius (R13, LOD0, 9-ray median) | ≥ 0.85 | F 0.979 / 0.977, M 0.981 / 0.975 |
| Knee outer radius at each clip's bottom (mesh) | ≥ 0.85 | F 0.903–0.986, M 0.954–0.973 |
| Angular-velocity jump at keys and loop wrap (no pops) | < 2 °/s | ≤ 0.027 °/s; loop pop < 0.01 mm |
| Angular acceleration (any joint) | < 800 °/s² | 257–509 °/s² |
| Knee in the hip–ankle–2nd-toe plane | ≤ 2 cm | 0.0 mm (by construction) |
| Knee never inside the hip–2nd-toe line in front view (flexion ≥ 45°) | ≥ −2 cm | +4.6 … +187 mm (always outside) |
| Joint limits: knee / dorsiflexion (from the rest ankle angle) / hip flexion | 150 / 38 / 130 | max 134 / 36.7 / 125.4 |
| Depth / lean at the bottom (per clip) | squat thigh 0–10° below, lean 30–45° | F 3.3° / 40.8°, M 6.1° / 42.1° (box, goblet, sumo, chair in their own ranges) |
| L/R symmetry, mirror-symmetric bodies | ≤ 1° | 0.000° |
| Per-frame allocation | 0 | 0 B / 1000 frames |
| `.kmesh` fuzz (400 cut/flipped files + header blow-ups) | only `KMeshFormatException` | yes; manifest: foreign/http URL, unpinned, `../`, short SHA, wrong version all rejected |

## Decisions and findings for the reviewers

1. **Hinge shapes turn with the parent's twist helper (runtime rule, M1).** With toe-out the thigh twists (15–35°), and
   GNM gives the knee-side skin only 75 % of it (`leg_twist_3`); turning knee/elbow deltas by the control bone's frame
   cost up to 18 % of the knee's outer radius at the squat bottom (F right 0.822, toe-out 30°: 0.66). Rule now: a hinge
   shape's parent frame = the bone with the same control and the largest twist fraction (F right → 0.904; toe-out 30°
   → 0.85). Bake poses have no twist there, so packs and bake are unchanged; `runtime.py` and the Kotlin side match to
   0.0001 mm. Reviewer: confirm the rule (kmesh.py docstring frame field unchanged; rule documented in runtime.py).
2. **Leg-length asymmetry in the GNM female.** Her left leg is ~7 mm shorter and her left sole sits 9.5 mm up at
   rest. Motion puts each sole on the floor and rolls the pelvis 3–4.5° (male ≤ 0.4°) so both knees get the same
   angle. R12 symmetry is therefore checked on mirror-symmetric copies of the bodies (0.000°); real bodies ≤ 2° and roll
   ≤ 4.5°. M0 follow-up option: symmetrise the skeletal identity in `gnm_body.py` (mirror-average), then the roll goes.
3. **Right elbows on LOD0 (open, M0 pipeline).** Elbow 145 outer radius on the shipped LOD0: F left 0.971 / right
   **0.849**, M left 0.917 / right **0.745** (runtime.py on the same LOD0 agrees; the M0 report measured 0.98–1.00 on
   the full-resolution mesh). Strict test kept as `@Ignore` (`DeformationTest.elbowKeepsR13VolumeOnLod0`), interim
   floor 0.70. Fix belongs in pack.py (run R13 on LOD0; check the elbow's LOD transfer/decimation).
4. **R12 knee check, defined twice.** (a) 3D: knee within 2 cm of the hip–ankle–2nd-toe plane (0 by construction:
   the IK pole is ankle → 2nd toe). (b) Front view: never > 2 cm inside the hip–2nd-toe line in flexion (no valgus).
   The plan's "±2 cm" both ways can't hold at depth: a knee forward over toes turned out projects 10–19 cm outside the
   line in a front view (foreshortening, not varus). Reviewer: confirm.
5. **Dorsiflexion** is measured from the rest ankle angle (GNM's rest shin already tilts ~6° forward). The balance
   target is mid-foot = 45 % from heel to 2nd toe.
6. Corrective normals: the CPU reference recomputes nothing yet (positions only); the packed oct normals stay unused.
   M2 decides (recompute normals in the corrective region on CPU, or LBS normals + shape normal blend).
7. The `[h3d-gait]` job adds a new workflow (`gait.yml`) with `contents: write` for its report branch only.

## Glyph → 3D auto path (all 186 archetypes, female body; male same)

**13 pass:** squat, squat_back, hinge, good_morning, deadlift, rdl, rdl_db, kb_swing, row_barbell, row_db,
triceps_ext, chair, shoulder_car. Fail, by reason: floor moves 98 (M3), front-view moves 27 (M3), pins/contacts 20
(lunges, splits, stretches; M3), single-leg/asymmetric 17, leave the floor 7, checks failed 4: squat_front
(dorsiflexion 46°), squat_goblet (39°; has its hero clip), wall_sit (needs the wall: 40°, hip off by 46°),
standing_backbend (hip 26° off). Hero clips map: squat, squat_goblet, squat_sumo, chair (`SquatClips.BY_ARCHETYPE`).

## Not done / next

- **Walk/jog clips:** not built. Bath and figshare can't be reached from this sandbox, so a read-only CI job was
  added (`gait.yml`, `[h3d-gait]` or manual; output branch `ci-output-gait-wip-3d-human`, runs 52491463298 and
  52493837397). Findings:
  - Bath 1341 (Carter 2024) page: "Creative Commons: Attribution 4.0". 49 per-runner zips (0.46–0.61 GB, ~28 GB in
    all), `FileNaming_Convention.txt`, `Participant_Info.csv` (sex, norm speed 7.5–15.3 km/h, mass, height, age).
  - Each zip holds 11 C3D trials, e.g. P002: `Static_1`, `walk_slow_1` (3 km/h) and `walk_fast_1` (5 km/h) on both
    belts, and runs `flatrun_{slow,norm,fast,fixed}` (90/100/110 % of norm speed, fixed 12 km/h, +1 %), uphill (+6 %)
    and downhill (−4 %). ~60 MB per C3D; one trial can be fetched alone by HTTP range from the central directory.
  - **Proposal (plan change, reviewer/coordinator to confirm):** take the walk clip from the same CC BY 4.0 Bath set
    (`walk_fast_1`, 5 km/h) instead of Van Criekinge, so walk is no longer blocked by G6. The figshare search found
    neither Van Criekinge nor Fukuchi (those two stay blocked).
  - Next: `gait.py` in CI: range-fetch `flatrun_slow_1` (easy jog) and `walk_fast_1` for ~10 runners (≈1.2 GB),
    C3D → joint angles → per-stride mean curves (101 points) → Kotlin clip data, credited "Carter et al. 2024, CC BY
    4.0", derived averages only; then the plan's gait checks (stance slide < 2 mm, cadence/stride ±10 %, arm swing
    opposite, C1 wrap) on top of Motion3d with per-stance foot locks.
- Hair cards: not started (only if the M0 review asks).
- Optional breathing (chest 1 %), CMU: not in M1.
- Allocation test covers motion + skeleton; `BodyDeformer.deform` allocates nothing by design but isn't measured.

## How to run

`bash tools/human3d/fetch_test_packs.sh build/h3d-test` (numpy), then
`/opt/gradle/bin/gradle --no-daemon -q -p tools/core-test test`. Without the packs, pack tests skip locally;
`KINETRY_H3D_WRITE_FRAMES=1` refreshes the body-frame fixtures.
