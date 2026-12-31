# 3D packs P2 — moves, prop, mappings, credits and captions as data (motion pack v1)

Branch `wip/3d-motion-pack` (from main 6634f85a, release-22), head efaa3456. Not merged. Needs code reviewer + UI/UX
critic + tester, then merge. All commits Rohit/Rohit.

## What changed
- **Formats in `:core`**: `.kmove` format 1 (`core/human3d/KMove.kt`, `BakedMove : Move3d`) and `.kprop` format 1
  (`core/render3d/KProp.kt`). Moves are periodic uniform cubic B-splines per channel (joint rotations as base quat ×
  exp(rotvec), root, bell rotation/position), contact events, key times, still time, prop, grip, maxAccel, hand profile.
  Caps: file ≤ 64 KB, ≤ 512 control points per channel, ≤ 96 channels, ≤ 32 tracks, ≤ 64 keys/events; rig = SHA-256
  of the body LOD's `.kmesh` (a move only plays on the mesh it was baked for). Uncompressed so the bake is byte-exact.
- **Generator out of the app**: Clip/gait/glyph code (ArmClips, BodyFrame, Clip3d, Curve, GaitClip, GaitMove, GlyphAuto,
  LungeClips, Motion3d, Moves3d, PlankClip, Profile, PushClips, SplitClip, SquatClips, PropMesh) and the Bath gait JSON
  moved (`git mv`) to the standalone `tools/motion` Gradle build with their tests. `PosedBody` plays only baked moves.
- **Baker** (`tools/motion/.../motion/MoveBaker.kt`, `Bake.kt`): one file per move per body **per LOD** (LOD1's frame
  differs from LOD0 by up to 85 mm on some vertices), dumbbell `.kprop`, `tools/content/moves-src.json` (exercise map,
  archetype map, captions EN/HI, credits incl. Bath gait CC BY 4.0). 17 moves × f/m × LOD0/1 = 68 `.kmove` + 1 `.kprop`,
  399,465 B raw (~252 KB gzip for both bodies).
- **Generator glitch bridged**: female LOD1 push-up family had a ~13 ms left elbow IK spin (up to 1,900°/s) in the
  solver. The baker finds it (angular accel > 10× maxAccel) and bridges it with a Hermite in rotvec, widening until the
  bridge stays ≤ 0.8× maxAccel (~210 ms windows); hands stay within 1 mm (gate). Parity skips those windows (+30 ms).
  The source bug stays in the generator (TODO for P3 batches).
- **Index**: `build_index.py` merges `moves-src.json` into `index-payload.json` (bundled `assets/packs/index.json`,
  22,145 B raw, 6.6 KB gzip; trusted via the APK signature, so it works with K1 still empty). Move files keyed `f`, `m`,
  `f_lod1`, `m_lod1`; files on the new **`content-files` prerelease** (69 assets, publish dispatch 52929326843;
  `moves3d.yml` refuses main, never overwrites an asset). `ContentFormats.APP` moves {1}, props {1}.
  `ContentIndex.moveFor(exercise, archetype)` → `MoveRef` (id, props, caption, credit).
- **App**: `Human3dPacks` treats the chosen body's moves + prop as part of the body set (downloaded with it under the
  P1 auto rules, sha + rig checked on load, bent file → pack error → re-download; `installed` needs them; gc keeps them
  and waits for the chosen body's moves). Viewer loads the move per body/LOD; no move for the body → keeps the drawing.
  Caption and credit come from the index; Settings credits list the index's move credits. Strings `h3d_in_place` and
  `h3d_credit_gait` removed (now index text).
- **Content-file GC** (plan item, was missing): `tools/content/gc_files.py` keeps every file named at any `release-N`
  tag, HEAD, origin/main payload, `moves-src.json` and the live content-index indexes; `--delete` only on
  `content-files`, warns at ≥ 800 assets; `moves3d.yml` gc job (dispatch input `gc_delete`). `pinned_releases.py --check`
  verifies every named asset exists. Never touches human3d/muscles releases.

## Decision: no bundled move fallback (differs from the plan)
The plan bundled the 17 moves × 2 bodies (estimate 60-80 KB). Measured: both bodies, both LODs = ~252 KB gzip; even
LOD0 of one body = ~63 KB, more than the ~42 KB left under the cap. So moves download **with the body** (~0.2 MB per
body, both LODs). First launch on a new install is unchanged (no body = no 3D until Get 3D/auto, as before). Only
regression: a phone that already has a body and upgrades **offline** shows the drawing until the ~0.2 MB moves arrive
(test phones only; no Play release yet). Older apps (release-17..22) are untouched: their pins (human3d-v5/v7,
muscles3d-v3) and releases are not changed.

## Gates (CI: Debug build step "3D moves", and `moves3d.yml` before publish)
`BakedMovesTest` on f0/f1/m0/m1: mapping + rig = body pack's kmesh sha; committed bytes == fresh bake (`bake --check`,
deterministic on CI); parity ≤ 0.05° per joint / ≤ 0.1 mm root at 4,096 samples + contacts identical; app deformer on the
baked move vs the generator ≤ 0.5 mm, bridged hands ≤ 1 mm; smoothness: no pops/jumps, angular accel ≤ 1.02×
maxAccel, knee ≤ 150°, loop seam continuous; floor ≥ −0.5 mm and sole slide ≤ 1 mm until lift. The old per-exercise
generator tests (props/hands 2 mm band, BellHold, gait fidelity, M3 moves/breaks, deformer extremes) run in
`tools/motion`. Not done from the plan list: frozen old-reader jar (format 1 is the first), muscles outside-skin gate per
move, CoM check, `MuscleMap.kt` tags into the index (kept in the app: they are catalog tags, not motion).

## Results
- Local: tools/motion 48/0 (BakedMovesTest 6/6), core-test 1383/0 (1 skip), python tools/content 40/0, `build_index.py
  --check` OK.
- CI on efaa3456: Debug build 52933548200 **green** (unit tests incl. feature/app, APK, release check, no gait data in
  APK/AAB, no BY-SA, size gate, screenshots). 3D render goldens 52927265144 green on 63942c08, **unchanged** (no core
  main code changed after). moves3d 52928297198 green (bake --check).
- **Size vs release-22: APK 92,184,146 B (−78,883 B), AAB 50,073,315 B (−112,842 B)**; AAB +2,845,295 B over release-6
  → **~155 KB left** of the 3 MB cap (was ~42 KB). New exercises now cost 0 APK bytes.

## Owner / next notes
- A new body mesh (any kmesh change) needs a rebake (rig hash), and the index must keep the old files for old pins.
- Renderer still has one prop slot (P3: goblet bell/other props).
- Fix the generator's LOD1 push-up IK spin at the source before P3 batches.
- First signed index (after Rohit's key) must list the move files too.
