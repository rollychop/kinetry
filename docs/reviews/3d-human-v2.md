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

## v3 (human3d-v3): sports top, hair cards, normal map

Date: 2026-12-29. Branch `wip/3d-human`. Look fixes only; meshes, rig, correctives and the kmesh format are v2's
(male LODs byte-identical to v2; the female LODs changed only by the decimation keeping UV seam vertices, below).

**Published `human3d-v3` (prerelease)** from wip/3d-human by dispatch run 52558222244 (build fee22070): build, manifest gates
and look sheet green; verify rebuilt all 24 files on a fresh runner, every SHA the same; publish job re-downloaded the
assets and committed the pins (caf2ffbb, tools/human3d/human3d-manifest.json). Body zips **F 1,172,764 B, M 1,012,277 B** (cap 2.5 MB; v2 1,054,231 / 903,874).

| Item | Done | Result |
|---|---|---|
| Female top read as a floating triangle (no straps) | Our own racerback crop (bake.py `sports_top`, `TOP_F`): 3 cm straps centred at 0.56 x the shoulder joint's \|x\| (9.5 cm), going over the shoulder ridge; round front scoop (lowest 10.5 cm under the neck joint, vertical where it meets the straps); J armholes (vertical at the strap, flat at the side seam, 5.5 cm under the armpit); back straps turn in right behind the ridge (eased) and meet at the spine 3 cm under the armpit, rounded V; 3.5 cm under-bust band, a touch darker, with a seam line; 6 mm binding on every edge, measured on the body (3D distance to the edge, UV island borders are no edge), so it is the same width across UV seams. Every edge is a smooth curve of the rest position (mirrored x). | Front, back, 3/4 and the 3x close-ups (sheet rows 5-6) read as a sports top. Stretch in the poses (plain LBS, max edge ratio per vertex, p90): the straps stay where the skin stretches <= 1.2x in shflex135/170, shabd170 and squat (a first strap at x 0.10-0.12 on the back crossed a 1.5-1.6x zone behind the shoulder blade). |
| Straps stepped on the LODs | A decimated UV seam edge samples a straight UV chord on each side, and the two chords don't land on the same body points: the straps stepped about 1 cm where they cross the head/torso seam on the shoulders. The female LOD decimation now keeps every UV seam vertex in and within 3 rings of the top (116 small protect spheres, both LODs) and the crotch at full resolution on LOD0 only (the seam spheres moved the collapse order: a crease vertex went 14.7 mm off in the squat, gate 12; on LOD1 the crotch sphere cost the squat surface distance, 28 vs 25). Spheres may carry a 6th value, the last LOD they apply to. | Straps continuous at the seam on LOD0 and LOD1. Female gates as v2: LOD0 squat runtime 1.80 / 9.02 mm (p99 / max), hipflex125 1.26 / 8.17; surface distance squat LOD0 16.48, LOD1 24.71 mm (gate 25); R13 unchanged. |
| Hair grey layering up close | parts.py `retint`: colour and alpha resized apart (a premultiplied RGBA resize left every clear texel black, so filtered card edges drew dark outlines), texels no card maps cleared (the source's watermark and stray specks), colour pushed into every clear texel at the final size. | Dark card outlines gone. Left: at the 0.45 m face close-up the top cards still show as flat plates where the key light hits them (lighting on flat cards, not texture); the app should draw them with alpha-to-coverage or sorted blend, roughness ~0.7, low specular. |
| Skin smooth up close | `normal.ktx`: tangent-space normal map, ETC2 RGB8 (linear) 1024 + mips, 699,172 B. Heights: skin relief from the same MakeHuman CC0 detail block (bilinear, triplanar), knit on the clothes, the clothes standing 0.3 mm proud of the skin over 2.5 mm from every garment edge, raised binding, sunk band seam. Frame: T = dP/du made normal to N, B = N x T on dP/dv's side (green = +v, MikkTSpace-style). | Mean tilt 1.0 deg, p99 4.5-4.8 deg (subtle). body.json `skin.normal` names it; optional for a renderer (flat where unread). The sheet uses it (Blender Normal Map node, UVMap). |
| Male tee back neckline wavy (seen in the new back close-up) | Its cap under the head/torso label boundary is that boundary made smooth from below (running min, then running mean, 10 deg) and met with the crew curve by a smooth minimum. | Smooth back neckline (a wide shallow curve with soft corners at the shoulders); front close to v2. |

App side (`:core`): `Human3dManifest.VERSIONS = {1, 2, 3}`, `VERSION = 3` (v3 = v2's format plus an optional fifth
texture); PackReadingTest takes the release and the texture set from the pinned manifest. The 19 human3d JVM tests
pass on the v3 packs (local run on the CI-built files, frame-f/m.json unchanged).

Sheet: 6 new tiles (top front / back / back 3/4 / strap close, reach back, squat back). screens/3d/look-gnm-{f,m}.jpg
refreshed from this build. Critical look (front, back, 3/4): F reads as a racerback sports top from every side, edges
clean at 3x, straps hold in the reach and squat; the "face 3/4, LOD0" tile still shows a step in the strap because
the sheet decimates the full mesh itself without the seam spheres (the pack LODs keep them; checked by rendering
the pack's LOD0/LOD1 with the v3 albedo).

For the viewer (wip/3d-viewer): draw `normal.ktx` (GL_COMPRESSED_RGB8_ETC2, not sRGB) with a frame from the UVs
(screen derivatives work: T along +u, B along +v), strength 1; hair as above.

Not done: hair sway; ponytail cards still rigid; female face shape is GNM's.

## v4 (human3d-v4): AO map, squat correctives, LOD0 22k, neckline, face, edges

Date: 2026-12-29. Branch `wip/3d-human`. Fixes the pack-side items of reviews/3d-human-m2-ui-critique.md (#1b, #2-#10).

**Published `human3d-v4` (prerelease)** from wip/3d-human by dispatch run 52621253519 (build 863d30de): build, manifest gates,
look sheet green; verify rebuilt every file on a fresh runner with the same SHAs (also on the dry build 52615449976);
pins committed by the publish job (4f89090d). Body zips **F 1,327,855 B, M 1,184,793 B** (cap 2.5 MB; v3 1,172,764 / 1,012,277).

| Critique item | Done | Result |
|---|---|---|
| #3 male tee neckline jagged (front V + sternum notch, back notch) | Decoded the shipped `albedo.ktx` with our own numpy ETC2 decoder: it matches the bake PNG (43.6 dB), and the full mesh draws a smooth scoop. The cause was the LODs: the crew neck runs just under the head/torso UV seam and a decimated seam edge samples a different straight UV chord on each side. `pack.protect_spheres` now keeps every UV seam vertex within 3 rings of any garment edge (top, bottom, sleeves, hems) on both bodies (v3 did this for the female top only). | Male LOD0 front neckline is the smooth scoop of the full mesh; back the same shallow curve (local renders of the CI LOD0 with the decoded KTX). |
| #4 faceted thigh/shoulder outlines | LOD0 22,000 triangles (was 16,000; LOD1 8,000 unchanged). GLES 3.0 has no tessellation, so the budget is in the pack. | LOD0 F 623,291 B / M 635,309 B; R13, runtime-vs-full and surface-distance gates pass. |
| #2 puffy shoulders/upper arms from behind at the squat bottom; #5 hip mass | DQS (the swing keys' bake source) keeps a bent joint's volume by pushing the outer side out: behind the shoulder at arms-forward 135 deg (the squat arms) it pushed up to 39 mm, behind the hip at 125 deg up to 81 mm. `correctives.outer_relief`: behind each joint's frontal plane (rest position, 4 cm soft band) the source keeps 15 % (arm) / 25 % (hip) of DQS's outward push along the skinned rest normal; inward and tangential parts and everything in front (armpit, chest, groin, belly) stay DQS. Fixed per vertex, not per pose (a per-direction "outer side" made the source jumpy: sweep source speed 3.8 mm/deg, worse-than-LBS 8.2 mm); normals from the skinned rest normals (the posed surfaces' normals flip at folds: one female upper-arm vertex jumped 25 mm in 1 deg). The sweep gate compares with this same source. New gate `squat_back_bulge` (runtime vs LBS behind the joints at the squat bottom): p95 arm <= 22 mm, hip <= 40 mm. | Squat back bulge p95 arm F 26.4 -> 14.9 mm, M 28.5 -> 18.3; hip F 61.0 -> 35.3, M 52.6 -> 30.1 (v3 -> v4). Swing sweep: arm worse-than-LBS F 2.66 / M 2.69 mm (gate 3.5), exact at keys, speed within 2.5x source; R13 sections and penetration 0 mm as v3. From behind the shoulders read close to LBS (no bat outline); a moderate rounded deltoid stays. The female glute/hamstring mass is slimmer; the side stripe still hooks at the hip crease. |
| #1b no occlusion | `ao.py`: rest-pose AO, numpy only (3 mm voxel shell of body + eyes + opaque hair cards, 48 cosine-weighted rays per vertex to 10 cm, near hits weigh fully, far fade as 1-(t/d)^2), per vertex then per texel; `ao.ktx` R11 EAC 512 with mips (~175 KB per body) in body.json `skin.ao` (optional). Use: ambient (diffuse and spec) x ao, key light x mix(1, ao, 0.5). | Dark eye sockets, nostrils, under hair, ears, armpits, groin, between fingers; open skin ~1 (vertex mean 0.86 incl. hidden vertices). |
| #7 eyes stare | parts.py `eye_look`: sclera x (0.84, 0.80, 0.74) linear (warmer, darker), soft limbal ring, iris+pupil 8 % larger about each iris centre, and the eyeball's own AO from lids and socket (normalised to the open iris, 70 %) multiplied into eyes.ktx: the upper lid's shadow. Catchlight left to the shader (one small key highlight; a painted one would not turn with the light). | Less white around the iris, a shaded upper sclera (local face renders). |
| #8 lips flat salmon rectangle | The v3 ellipse sat 5 mm high (upper lip and skin above it, half the lower lip). The mouth slit is now measured on the face (deepest point of the midplane profile under the nose: 35.5 mm on both bodies); upper lip with a cupid's bow, fuller lower lip, about 1 mm soft edges, corners fade, a darker line between the lips, upper lip slightly darker; tint x skin (F 1.05/0.80/0.81, M 1.01/0.88/0.87, less saturated), so it follows the tone. | Lips sit on the lips and read as lips at 3x on both bodies. |
| #6 hard ragged hairline | Scalp paint fades over 2-8 mm (was 3-6) and its distance is broken up by strand-shaped noise; a scalp-tone underlay (skin x 0.72 over 4-12 mm of the cards) so gaps show shaded scalp. | Softer hairline edge; male hair card texture (strand direction, lighter tips) unchanged. |
| #9 ETC2 fringe on cloth edges | Cloth/skin and stripe colour edges softened over about 2 texels before ETC2 (the normal map keeps them sharp); the albedo is encoded at EtcTool effort 100 (was 60). | Edges smooth at 3x; straps a little softer. |
| #10 skin micro-detail read as stubble | `DETAIL_GAIN` 0.55 -> 0.28 (albedo only; the normal map's pores unchanged). | Calmer skin at 3x. |

Format: kmesh unchanged (v3); manifest `human3dVersion` 4 (v3 format plus `ao.ktx`; manifest.py requires it in v4
packs). Kotlin: `Human3dManifest.VERSION = 4`, `VERSIONS = {1, 2, 3, 4}`; ao.ktx is optional for the renderer.
JVM tests on the v4 pins (01a859f5): PackReadingTest expects ao.ktx, RigParityTest prune error F 2.57 / M 2.542 mm (LOD0 22k), frame-f/m.json regenerated from the v4 LOD0; core 1210 tests, 0 failed; Debug build green (run 52633449156).
Sheet: 5 new tiles (squat back shoulders, squat back 3/4 hips, eyes, lips, hairline close); screens/3d/look-gnm-{f,m}.jpg
refreshed. Critical look at the sheets: male LOD0 front neckline is a smooth scoop (local LOD0 render with the decoded KTX); lips sit on the lips with a soft line between them on both bodies; eyes are warmer with a shaded upper sclera; skin calmer. Still weak: from straight behind at the squat bottom both bodies keep rounded deltoid masses beside a dip at the base of the neck (smaller than v3, close to plain LBS: the shoulders sit high because the pose carries the clavicles with the 40 deg chest lean); the hairline close-up still shows the hair cards' own hard front edge (the scalp paint under it is softer); the male tee back neckline is v3's shallow V.

Not done / open: male hair cards' strand direction and lighter tips; the female scalp paint leaves a faint smudge on the
nape under the ponytail (visible only with the hair hidden); female shoulders still sit high at arms-forward (the pose's
clavicle, not the shape); hair sway; female face shape is GNM's.

For the viewer (wip/3d-viewer): merge wip/3d-human after the pins commit; read `ao.ktx` (GL_COMPRESSED_R11_EAC,
linear) in the albedo's UVs, ambient x ao, key x mix(1, ao, 0.5); LOD0 is now 22k triangles (about 11.5k vertices).

## v5 (human3d-v5): hairline, male hair strands, shoulder tops, skin mask at 1024, LOD0 knees and caps

Date: 2026-12-30. Branch `wip/3d-human` (origin/main release-17 merged first, fast-forward). Fixes the pack-side v5
follow-ups of reviews/3d-human-m2-ui-critique.md "Recheck 1" (items 2, 4, 6, 9). Dry build run 52661223673 (8f695af9:
build, gates, look sheet, verify green). **Published `human3d-v5` (prerelease)** by dispatch run 52670422371 (verify rebuilt every file with the same SHAs; zips identical to the dry build); pins 88e3b803.
Body zips **F 1,364,386 B, M 1,214,736 B** (cap 2.5 MB; v4 1,327,855 / 1,184,793).

| Critique item | Done | Result |
|---|---|---|
| #6 hard, notched front hairline (both); male cap mottled, no strand direction | parts.py `hair_look`: a strand field (white noise smeared along the hair's flow by line integral convolution; flow out from the crown for the male cut, back toward the tie for the ponytail) decides which texels of the front band stay, fewer toward the edge (band 6 mm F / 7 mm M). The viewer sharpens hair alpha to about a pixel, so a soft ramp would only draw a smooth hard line; this thins strand by strand instead. The hairline is found where opaque hair meets bare skin on the face side (arc test about the head centre: the male fringe stands 10-20 mm off the forehead, the female cap is layered cards), and the band grows over the cards' texels in 3D. Male colour: broad source shading ^0.45 (the photo blotches), strands x0.45 std laid in, tips in the band 18 % lighter. The scalp paint under the hair follows the thinner hairline (its opaque-vertex flags come from the new alpha). | Both hairlines end in single hairs over 5-7 mm with scalp between them, no straight card edge; no holes away from the hairline (a parting patch on the female cap is excluded by the bare-skin test). Male cap reads combed forward from the crown instead of mottled. |
| #2 trapezius hump, neck sunk, high deltoid caps from behind at the squat bottom | correctives.py `top_relief`: above the shoulder joint (from 3 cm below, full 5 cm higher) the arm keys' bake source keeps only 20 % (trapezius side, torso) / 25 % (deltoid cap, torso + upper arm) of DQS's offset from LBS, every component. | Local numpy renders and the sheet's "squat back, shoulders" tile: lower shoulder line, more neck, smaller hump in side view; overhead reach unchanged. Gates: back bulge p95 arm F 13.2 / M 18.3 mm (v4 14.9 / 18.3; gate 22), hip 35.3 / 30.1; arm sweep worse-than-LBS 2.66 / 2.69 mm, speed 4.0 / 4.1 vs source 3.9 / 3.2 mm/deg (within 2.5x), exact at keys. The rounded caps with a dip below them at the sides are smaller but still there. |
| #4 straight segments at the back of the knee/thigh, faceted caps (LOD0) | pack.protect_spheres: LOD0-only spheres behind each knee (r 6-10 cm) and on each deltoid cap (r 6-9 cm). | LOD0 gates pass: squat runtime-vs-full p99 1.17 / 1.10 mm, surface p99 1.32 / 1.27 mm; R13 knee145 LOD0 F 0.94-0.95, M 0.98, elbows 0.98-1.00; prune error 2.57 / 2.542 mm (as v4). LOD1 unchanged. |
| #9 ETC2 specks on the skin side of garment edges (clearest on Deep) | bake.py: skin mask at the albedo's 1024 (was 512: its soft edge fell below 1 on painted skin, and the viewer kept the compressed colour there); cloth/skin edges softened on the cloth side only (skin texels keep the painted skin up to the edge; stripes as v4); make_packs.sh: albedo ETC2 with the numeric error metric (rec709 favours luma, so straddling blocks shifted skin hue). skinmask.ktx now R11 1024 with 11 mips (+~35 KB zipped). | Measured on the decoded KTX with the viewer's tint emulated on Deep (numpy), texels in a 4-texel band at cloth edges whose final colour differs from the same pipeline on the uncompressed PNG by > 0.06 / > 0.10 (sRGB): F 2119 / 527 -> 1048 / 265, M 2457 / 232 -> 1589 / 163. Crops: v4's ragged pink/white fringe on the straps and yellow/pink specks on the waistband are mostly gone; a 1-texel blend line stays (also in the uncompressed render). Albedo PSNR F 44.77 dB (v4 44.91), M 45.96 (45.66). |

Format: kmesh unchanged (v3); manifest `human3dVersion` 5 = v4's format (same textures; skinmask at 1024). Kotlin:
`Human3dManifest.VERSION = 5`, `VERSIONS = {1..5}`; Render3dTest takes a 512 or 1024 mask with its full mip chain;
PackReadingTest accepts human3d-v5; frame-f/m.json regenerated from the v5 LOD0.
Sheets screens/3d/look-gnm-{f,m}.jpg refreshed (Blender, uncompressed PNG textures).

Looked at critically: male hairline in the sheet's "hairline, close" and "face close" tiles ends in wisps, no notched
card edge; the cap shows strand direction (in Blender the cap still reads flat grey under the studio light). Female
hairline: strands with darker scalp under them; the soft dark scalp paint at the forehead centre is smaller than v4.
Squat back: improved, not fixed: both bodies keep rounded deltoid caps with a dip below them from straight behind (the
pose raises the arms ~130 deg against the chest with no clavicle elevation). In the viewer (render-test on llvmpipe with
the v5 pins, write run 52679599955; goldens committed 7190fbdd): the front hairline ends in fine strands on both bodies
(female a little ragged at 3x, with less scalp paint than v4); garment edges on the Deep back close-up are cleaner (no
purple specks at the waistband); squat back shoulders a little lower, the cap outline still notched at the sides; knee
close-up about as v4. The male cap still reads mottled in the viewer although the map is smooth with strand lines at
mip 2: the blotches are the card geometry's shading (the viewer bends hair normals 55 % toward the head's round shape;
the rest varies card to card), so that fix is in the viewer (more rounding for the short cap, or smoothed hair
normals), not the pack.

Not done / open: male cap shading blotches (viewer side, above); rounder deltoid caps from behind (needs clavicle/scapula motion in the clips, M3 side), female lips
a touch pale at 3x, face flatter than the Blender tile around the eye sockets, nape smudge under the ponytail (hair
hidden only), hair sway. For the viewer (M3 merge): merge wip/3d-human after the pins commit, refresh goldens and
posters; the shader comment "the mask is half the albedo's size" is out of date (now the same size).
