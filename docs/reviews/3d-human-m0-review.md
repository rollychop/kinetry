# 3D human M0: code review + visual critique

Date: 2026-12-29. Reviewed `wip/3d-human` at 5637caea (pins b64d7dd6), `tools/human3d/`, `.github/workflows/human3d.yml`,
the published `human3d-v1` data (report branch `ci-output-human3d-wip-3d-human` @ 4b18251, same SHAs as the release),
`screens/3d/look-gnm-{f,m}.jpg` and the 640 px tiles. No repo changes. Reddit not opened.
Checks run here: the GNM repo at 69a73d4e, the published manifest, the verify job log of run 52477201848, the packed
LOD0 files read back with `kmesh.read`, and a sweep of the swing drivers over all directions.

## Verdict: M0 acceptance PASS (with carry items; nothing blocks M1)

| M0 accept item | Result |
|---|---|
| `verify` reproduces every SHA | PASS. Run 52477201848: all 11 files `same` (2 zips, 4 kmesh, 2 kfix, 2 ktx, probe). Publish needs build + verify. |
| Each body ≤ 2.5 MB | PASS. body-f.zip 625,929 B, body-m.zip 591,104 B (kmesh LOD0 382 KB, LOD1 200 KB, albedo ETC2 699 KB). |
| Gate lists every input as allowed | PASS. 6 rows, 0 failed: 2 MakeHuman skins (CC0 by pack json), GNM LICENSE (Apache text by SHA, matches here), model card `license: apache-2.0`, Poly Haven HDRI (CC0), etc2comp (Apache, tool). |
| Bone count and twist bones reported | PASS. 46 bones kept (fingers merged), 28 with a twist driver; GNM 88 = 64 control + 24 twist. |
| Correctives for all 10 keys | PASS. 12 keys × 2 sides = 24 shapes per LOD (R1's 10 + knee120, elbow120). |
| Pins in `human3d-manifest.json` | PASS. Blender 4.5.18 + SHA, GNM commit, HF rev + npz SHA, MakeHuman zip SHA, HDRI SHA, etc2comp commit; `pinned: true`. |
| Tests (gate negative, budgets, weights, ≤ 4) | PASS. 21 tests incl. CC-BY asset/header fail; u8 weights sum to 255 checked on every pack. |

Licence: OK. No NOTICE file in GNM at the pinned commit or in the HF repo (files: README, checksums, 3 npz), so Apache
§4(d) needs nothing more; the zip carries the Apache text and an ATTRIBUTION.md that says "modified". Model card has no
extra use terms. No GPL-derived code left (`mpfb_body.py` gone; only comments mention MPFB). Blender is a tool only.
Publish gating: refused on main and on non-branch refs, manual `publish=false` default, refuses unpinned/failed gate,
idempotent, re-downloads and checks every SHA. Good.

## Findings

| # | Sev | Where | Finding | Fix |
|---|---|---|---|---|
| 1 | **Major** | correctives.py:26, :407-423; image `squat_3q.png` (both) | **Swing RBF cross-talk.** Arm samples shabd170 and shflex170 are only 14° apart (σ = 40°): Phi cond 16, coefficients up to 4.6, raw weights −0.97…1.6 before the clamp. Arms straight forward (squat pose, push-up, plank, front raise) get **shflex170 = 0.87** (metrics `driver_weights.squat`), i.e. ~46 mm of the overhead shape (max 53 mm) in a pose it was never baked for. Over the sphere, directions ≥ 45° from every sample still get up to 0.89 summed weight. Visible: hunched, boxy shoulders in both squat tiles. Hip is milder (cond 2.8, ≤ 0.53 far away). | Add keys shflex90 (and one across-chest / push-up bottom key); use a normalised RBF (partition of unity incl. rest) or per-key cones; gate cond(Phi) ≤ 5 and |A| ≤ 2. New check: sweep arm and hip directions in 10° steps + humeral twist ±60°, compare rt vs the DQS source at off-key poses (max error ≤ 10 mm). Needs `human3d-v2`. |
| 2 | **Major** | pack.py:247 | **Corrective normals in the wrong frame.** `vertex_normals(Vo + Fo)` adds a mid-frame-local delta (R_mid^T·d) to bind-space vertices; at knee145 R_mid is ~72° off, so the stored oct normals are wrong. Nothing reads them yet (runtime.py ignores them). | M1: do not use them. Recompute normals after deform (see M1-1). In v2 drop the field or store posed-target normals turned by R_mid^T. |
| 3 | Major | image `look-gnm-m` "knee, squat, correctives"; correctives.py:172-194 | **Notch behind the male knee** at the shorts hem: the contact weight is 0 on the thigh/shin label seam and 1 from 1.5 cm, so the seam row is not pushed while its neighbours are, leaving a groove. Hidden on the female by dark leggings, not fixed. | Make the contact push continuous across the seam: smooth the contact displacement over 2 rings of the posed mesh (CPU, cheap), or drive it by distance to the bisector plane instead of labels. Add a check: max normal jump between neighbours in the knee/hip region at squat. |
| 4 | Major (look) | look sheets: face, eyes, hair | **Face is the weakest part vs "best … 3D".** Eyes are flat grey ovals (no iris/sclera/catchlight); **no eye mesh or eye texture in the packs** (zip = 2 kmesh + albedo + texts; skin is closed over the eyes). Brows are flat painted bands, lips a flat patch, hairline a hard painted cap; the female reads masculine with a buzz cut (G2 said ponytail; Female is Rohit's preselected default). G3 face transfer and G4 eyes/brows not done (fallback used). | M1 (hair cards already planned): CC0 eye texture or a small eye mesh with iris + wet highlight; ponytail cards for F, short cards for M; soft hairline/brow alpha. Rohit's look check (76) must include face ¾ and close. |
| 5 | Major | bake.py docstring; R6 | **Skin tone baked into the albedo** ("our own base tone per body") and no skin mask, so R6's 4 tones by shader can't be done with v1 packs (clothes and hair would tint too). | v2: neutral skin albedo + a skin mask (EAC R11 512² or ETC2 RGBA alpha); shader tint. |
| 6 | Minor | elbow 145 metrics (male) | Male `forearm_upperarm_elbow145_l` penetration **36.5 mm (p99 20.5)**, right side 0; ungated (`limit None`, bakeoff.py:109-110). Cone volume ratio at elbow 145 is 0.84-0.88 (male 0.842/0.847 < 0.85) while the outer-radius proxy reads 0.98. Tile looks fine, so maybe a metric artefact, but the L/R asymmetry is unexplained. | Find the cause; gate both elbow/knee 145 penetrations (≤ 5 mm) and add a volume floor (≥ 0.80) next to outer radius, so a collapse off the outer ray can't hide. |
| 7 | Minor | pack.py:282-310 | **LOD checks only on LOD0.** LOD1 has no runtime-vs-full or fixture error, and no surface (Hausdorff) error vs the full mesh for either LOD. LOD0 numbers are good (max 6.06 mm F / 5.37 mm M, p99 ≤ 0.96 mm; prune+u8 2.26 / 2.54 mm ≤ 3). | Run runtime_vs_full on LOD1 too (looser limit), and a rest + squat Hausdorff for both LODs in the manifest gate. |
| 8 | Minor | bake.py:368; albedo PNG | Texture: one 1024² atlas, black outside islands, only 8 texels of dilation with 11 mip levels: from mip 4 the black bleeds into UV seams (dark seam lines on the small inline card / far orbit). Face gets few texels (no separate 512² head map, R5), soft at M2's 3× zoom. No normal map (R5's 512²): skin reads smooth/waxy. Triplanar skin detail is fine, no visible tiling at 640 px. | Push-pull fill every empty texel (free in ETC2). v2: head 512² + 512² normal map, or a face-weighted UV scale. |
| 9 | Minor | kmesh.py:128-203 | Format is sound (little-endian, versioned, 20 B vertex stride, 4-aligned vertex block, u8 weights sum 255, parents before children, ascending shape indices: all true in the v1 files). But there are no section lengths, and the Python reader uses `assert` (gone under `-O`) and doesn't check that `KEND` is at EOF. | M1 Kotlin reader must check: magic, version == 2, flags == 0, V ≤ 65535, I % 3 == 0, every index < V, joint < bones, weight sum 255, parent < own index or −1, control/twist_driver/logical/frame bones in range, nf == 25, kind ∈ {0,1}, n ≤ V and indices ascending, every read inside the buffer, `KEND` exactly at EOF. Add a fuzz/truncation test. |
| 10 | Minor | human3d.yml:43,58,189 | `ubuntu-latest` drifts, so a later rebuild of v1 may not match (verify only compares within a run). pip installs exact versions without `--require-hashes` (the vision pipeline uses hash-locked venvs). Actions not SHA-pinned. | Pin `ubuntu-24.04`, record the runner image in the manifest, hash-lock `requirements-gnm.txt`. |
| 11 | Nit | fetch_and_build.sh:29; gate.py extra | The mirrored model card (which the gate reads) isn't SHA-checked; the etc2comp licence is asserted, not compared with the Apache text. | Pin the card SHA in the lock; compare etc2comp LICENSE to `APACHE_SHA` (or record its SHA). |
| 12 | Nit | report job | The report branch holds GNM-derived `bodies/*.npz` publicly without the Apache text. | Copy LICENSE-Apache-2.0.txt + ATTRIBUTION-gnm.md into the report, or stop pushing the npz. |

## Visual (vs "best smooth correct 3d", 360°)

Good: proportions and heights (F 1.718 m, M 1.770 m), hands and feet read as real, feet flat with toe-out in the squat,
knee and elbow at 145° hold their volume with smooth outer contours, shoulder 170 and the armpit are clean (big step up
from LBS), forearm pronation has no candy-wrapper, LOD0 is indistinguishable from the full mesh at full-body framing,
the clothes edges are clean now, and the studio cyclorama + soft shadow match the reference mood. All 360° views (front,
side, back, ¾) are clean; no back-side defects.

Not there yet: it reads as a clean mannequin, not the reference's person. In order of impact: (1) the face and eyes
(#4), (2) painted hair caps (#4), (3) shoulders hunched whenever the arms point forward (#1, and that's most of the
exercise library), (4) the knee notch (#3), (5) waxy skin with no normal detail or specular variation (#8).
None of these block M0 (data pipeline); 1-3 must be fixed before Rohit's first look in M2.

## Carry into M1 / M2

- **M1-1 runtime shape:** the contact step runs in posed space after skinning, so "CPU deltas in bind space, then GPU
  skins" (R1) can't hold it, and a vertex shader can't recompute normals after the flattening. Suggest: CPU does the whole
  pose for LOD0 (8.7k verts: LBS + shapes + contact + normals; ~1-2 ms), uploads a dynamic VBO only when the pose
  changes; JVM parity against runtime.py + `.kfix` then tests exactly what ships.
- **M1-2:** off-key pose tests (#1) for every clip pose in the squat family before M2, including arms-forward;
  plus the R12 motion checks.
- **v2 packs (before M2):** extra swing keys + normalised RBF (#1), fixed/dropped corrective normals (#2), seam-
  continuous contact (#3), eyes + hair cards + brows (#4), neutral albedo + skin mask (#5), full gutter fill + head map
  + normal map (#8), LOD1 + Hausdorff checks (#7), gated elbow/knee penetration both sides (#6). Bump `human3dVersion`;
  never change v1.
- **M1 reader:** the checks in #9.
- **Kept:** GNM is a 3-day-old preview; a later Google release with trained correctives needs a new pin and a re-run of
  the R13 metrics, not an in-place update.
- Archive old `bakeoff-*` / `look-mpfb-*` sheets (already noted in HANDOFF; they are no longer in screens/3d).
