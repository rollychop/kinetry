# 3D human body packs v2 (human3d-v2): implementer report

Date: 2026-12-29. Branch `wip/3d-human` (rollychop/kinetry). Inputs: reviews/3d-human-m0-review.md (majors 1-5,
minors 6-12, M1 carry), reviews/3d-human-m1.md. Pipeline `tools/human3d/`, workflow `.github/workflows/human3d.yml`.
No sound anywhere; nothing user-visible (3D tab hidden until M2). Reddit not opened.

**Published `human3d-v2` (prerelease)** from wip/3d-human by dispatch run 52515837450 (build 74ed3323): build,
manifest gates and look sheet green; **verify rebuilt all 21 files on a fresh runner, every SHA the same**; the
publish job re-downloaded and checked every asset and committed the pins (612eeb84, tools/human3d/human3d-manifest.json:
runner `ubuntu24 20261129.29.1`, licence gate 15 files / 0 failed). Body zips: **F 1,054,231 B, M 903,874 B** (cap
2.5 MB; v1 626 / 591 KB): two .kmesh LODs + eyes + hair .kmesh, albedo / skin mask / eyes / hair .ktx, texts.
Core (:core) on v2 packs: 19 human3d tests pass locally, Kotlin runtime vs runtime.py **0.0001 mm** on all 16 fixture
poses (two-pass contact included), shape weights <= 3e-8; strict elbow test un-ignored and passing.

## Review items

| # | Item | Done | Result (both bodies) |
|---|---|---|---|
| 1 | Shoulder RBF cross-talk (hunched shoulders, arms forward) | 9 arm keys (+ shflex45/90/135, shabd135, shcross, shpush) and hipflex45; **normalised RBF** (kind 2, partition of unity incl. rest); sigma = largest with cond <= 5 and max\|A\| <= 2.5; swing keys baked **one side at a time** (a both-legs bake put 36 mm of the other leg into the groin); off-key sweep gate | arm sigma 0.33 (cond 3.78, \|A\| 2.40), hip 0.60 (2.42, 1.83). Squat arms (130 deg flexion in the chest frame) now take shflex135 = 1.0 and 0.02 overhead (v1: shflex170 0.87). Sweep (286 arm / 92 reachable thigh directions, vs the DQS source): exact at every key (0.000 mm), never worse than plain LBS by more than 1.4 / 2.7 mm (gate 3.5), shape speed along raises 3.7 / 4.1 mm/deg vs the source's 2.1 / 1.9 (gate 2.5x); left over: max 43-47 mm / p90 20-21 mm (the part of DQS-LBS a few keys can't hold; reported, not gated) |
| 2 | Corrective normals in the wrong frame | stored as the key pose's corrected normal turned into the shape frame (R_mid(key)^T n) | format field unchanged; docs in kmesh.py / KMesh.kt |
| 3 | Notch behind the male knee | contact step runs twice: the first pass's push smoothed over the mesh's edges (3 Jacobi rounds, lambda 0.5, contact segments only), then a second pass; in the file (smooth_rounds, smooth_lambda) | sheet: the dimple at the crease end is gone (screens/3d/look-gnm-m.jpg, "knee, squat, correctives"); all contact gates 0.00 mm |
| 4 | Face, eyes, hair (female read masculine) | MakeHuman CC0: high-poly eyeball + eye map (our iris colours), hair cards ponytail01 (F) / short02 (M) re-fitted to our heads by ICP and re-coloured, eyebrow010 alpha projected into the albedo; lash lines; scalp painted only under opaque cards | F reads female (ponytail, brows, lips), M clearly male (short crop); eyes have iris, pupil and a catchlight |
| 5 | Skin tone baked in, no mask | `skinmask.ktx` (EAC R11, 512, mips): 1 on skin, 0 on cloth, scalp, brows; body.json `skin.albedo_skin_srgb` | tint = albedo * mix(1, tone_lin / albedo_skin_lin, mask) |
| 6 | Male elbow-145 penetration, gates | knee145/elbow145 penetration gated <= 5 mm both sides, volume floor >= 0.80; penetration test needs its 4 nearest patches to agree (a far crease wall 58 mm away read a side-of-knee vertex as 50 mm deep) | all 0.00 mm; elbow volume 0.83-0.86, knee 0.93-0.95 |
| 7 | LOD1 / Hausdorff checks | runtime vs full on both LODs; surface distance both ways at rest and squat; R13 per LOD, all gated in manifest.py | table below |
| 8 | Texture gutters / mip bleed | push-pull fill of every empty texel (albedo, mask, eye and hair maps) | no background colour left in any mip |
| 9 | Reader checks | v3 reader keeps every v2 check, adds version, flags, kind-by-version, contact field count, smooth_rounds range; Python reader no longer uses assert, checks KEND at EOF | |
| 10 | Runner drift, pip hashes | `ubuntu-24.04` in both workflows, runner image recorded in the manifest, `requirements-gnm.lock` / `requirements-test.lock` installed with `--require-hashes` | |
| 11 | Card / etc2comp licence not hashed | model card and etc2comp LICENSE pinned by SHA-256 in inputs.lock.json, checked in fetch_and_build.sh | |
| M1-3 | Right elbow 145 on LOD0 (0.849 / 0.745) | the decimation keeps the elbows' full rings (Blender vertex group, weight 0.05 inside 3.5 cm, factor 1; the cause was flat facets across the bent elbow, every vertex was within 1.4 mm) | LOD0 0.980-0.996, LOD1 0.980-0.996; strict Kotlin test un-ignored |
| M1-2 | Female leg asymmetry | identity pick: of the 8 best builds, the first with leg length and sole height within 3 mm | F candidate 1 (0.36 mm, was 9.6), M unchanged (1.4 mm) |

R13 on the full mesh (rt): F knee 0.93/0.95, elbow 1.01/1.01, pronation 0.96; M knee 1.00/0.99, elbow 0.98/0.98,
pronation 0.96. Contact gates (calf/thigh, hip crease, armpit, knee145, elbow145): 0.00 mm everywhere.

| LOD (F / M) | verts | KB | runtime vs full max / p99 mm (8 poses) | R13 knee145 l/r | R13 elbow145 l/r | surface vs full, rest max / squat p99 mm |
|---|---|---|---|---|---|---|
| LOD0 F | 8,711 | 465 | 9.0 / 1.85 | 0.911 / 0.901 | 0.996 / 0.980 | 0.51 / 2.63 |
| LOD0 M | 8,704 | 472 | 9.3 / 1.53 | 0.981 / 0.975 | 0.989 / 0.990 | 0.76 / 2.38 |
| LOD1 F | 4,536 | 256 | 11.3 / 2.92 | 0.899 / 0.895 | 0.996 / 0.980 | 1.53 / 5.46 |
| LOD1 M | 4,525 | 261 | 9.7 / 2.73 | 0.931 / 0.913 | 0.989 / 0.990 | 1.50 / 4.70 |

Gates (manifest.py): runtime vs full p99 <= 2 / 3.5 mm, max <= 12 / 20 mm (the max is the calf/thigh crease, where
the full mesh folds between neighbours a decimated LOD can't hold); R13 >= 0.85 / 0.80; surface distance rest max
<= 6 / 10 mm, squat max <= 20 / 25 mm and p99 <= 3 / 6 mm. Prune + u8 error vs the .kfix: F 2.43, M 2.54 mm (<= 3).
Parts: eyes 552 verts (20.5 KB), hair F 3,902 verts (120 KB, ponytail01) / M 1,794 verts (61.6 KB, short02); min gap hair to
skin 1.5 mm.

## Format: kmesh v3 (Kotlin API notes for wip/3d-viewer)

- `KMesh.read` reads v3 (human3d-v2) and still v2 (human3d-v1). New: `KMesh.version`, `KMesh.READ_VERSIONS`,
  `CONTACT_FIELDS` + `smooth_rounds`, `smooth_lambda` (v2 files read them as 0), `KCorrective.kind` 2 =
  normalised swing (v3 only; 1 only in v2). Nothing removed or renamed.
- `BodyDeformer` handles kind 2 and the two-pass contact (CSR edge adjacency built once; still allocation-free per
  frame). Parity with runtime.py is the existing .krt test (regenerated from v2 packs by fetch_test_packs.sh).
- Parts: `body-<s>-eyes.kmesh`, `body-<s>-hair.kmesh` in each zip: same skeleton, every vertex weight 255 on the
  head bone, no shapes; draw with `eyes.ktx` (opaque, glossy) and `hair.ktx` (sRGB + alpha, two-sided, alpha test or
  sorted blend, roughness ~0.7, low specular).
- Textures per body: `albedo.ktx` (SRGB8 1024), `skinmask.ktx` (R11 EAC 512), `eyes.ktx` (SRGB8 512),
  `hair.ktx` (SRGBA8 512), all ETC2 KTX 1.1 with full mips.
- `Human3dManifest`: accepts human3dVersion 1 and 2; `Body` gains `parts`, `partTextures`, `textures`, `skinSrgb`
  (default empty, so old call sites compile); `verify(Inner, bytes)` for parts and textures.

## Gait (walk, jog)

- Source: Carter et al. 2024, University of Bath research data 1341, **CC BY 4.0** (licence read from the record
  by gait_discover.py). Van Criekinge / Fukuchi stay blocked (G6).
- `gait.py` (CI, `[h3d-gait2]`): fetches single trials out of the per-runner zips by HTTP range, reads the C3D with
  numpy (58 ISB-style markers, 250 Hz, Z up), fills gaps <= 0.2 s, low-passes (6 Hz walk / 10 Hz jog), derives
  joint angles (Bell hip centre, pelvis/thorax frames, knee, foot pitch, shoulder, elbow) and foot paths, cuts
  strides (walk: Zeni events; jog: foot contact from marker heights), averages per runner, then over runners.
  Only derived per-stride means are kept, with the credit in each file.
- 10 runners (5 F, 5 M; P009 lacks LSAJ, P036 instead): **walk** walk_fast_1 (5 km/h): stride 1.030 s, cadence
  116.5 spm, stance 0.647; **jog** flatrun_slow_1 (90 % of own pace): stride 0.732 s, cadence 164.0 spm, stance
  0.352 (flight phase). Knee peak 68 deg walk / 92 deg jog; arms swing against the legs (r < -0.5).
- `core/src/main/resources/human3d/gait-{walk,jog}.json` (25 KB each) + `GaitClip` (reader, contact phases,
  C1 loop) + `GaitClipTest` (credit, cadence/stance ranges, left strike at half stride, double support vs flight,
  opposite arm swing, C1 wrap). **Not yet:** driving Motion3d with per-stance foot locks and the stance-slide
  check (needs the treadmill-style root and foot locks in Motion3d; M2/M3). The app's credits must show the
  clip's `credit` wherever a gait clip plays.

## Look (screens/3d/look-gnm-{f,m}.jpg, refreshed)

Looked at critically (both 23-tile sheets):
- Better: the female now reads female at every distance (brown ponytail, brows, warmer lips); the male reads male
  (short dark crop). Eyes have iris, pupil and a catchlight; brows are hair-like, not bands. Squat shoulders sit
  normally (arms take the 135 deg key); overhead and elbow tiles clean; the male knee crease has no dimple; 360 deg
  views (front, side, back, 3/4, head side/back) have no holes or seams; hair cards sit on the scalp all round.
- Still weak: the female's top-of-head cards show faint grey layering at the temple in the 0.45 m close-up (matte
  material helps; the app shader should use alpha-to-coverage or sorted blend with low specular); the hair is a
  little "slicked" on top; skin is smooth up close (no normal map); the female face shape itself is soft/neutral
  (GNM identity) and reads female through hair, brows and lips. The viewer agent's M2 notes (shoulder bulge at
  ~140 deg arms forward, armpit crack at 3x) were seen on v1 packs; recheck them on v2 (the arms-forward pose now
  uses an exact 135 deg key).

## Not done / open

- Head normal map: not made (no CC0 source for face detail at our UVs; the cap had room). Skin still reads
  smooth up close; a triplanar detail normal in the shader is the cheaper route.
- Gait in Motion3d (foot locks, stance slide < 2 mm) and the gait sheet.
- Hair is rigid to the head (no ponytail sway).
- Female face shape is GNM's (our sampled identity); it reads female through hair, brows and lips, not bone
  structure.
