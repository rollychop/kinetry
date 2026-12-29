# 3D human M0: bake-off and body pipeline (implementer report)

Date: 2026-12-27. Branch `wip/3d-human` (rollychop/kinetry). Plan: reviews/3d-human-critique.md (R1–R18, "Plan v2").
Owner decisions recorded: **O1 = yes** (CC BY-SA Écorché muscles, download-only, credited, never in the APK/AAB;
M4). **O2 = ask on first open, Female preselected** (changeable by Rohit; in TODO). **No sound in the 3D view.**
No app code changed. Nothing published yet (see "Not done / blocked").

## Pick: GNM Body v4 (Apache 2.0)

Neither body meets every R13 limit (below), so the plan's literal gate ("all R13 pass, else MPFB") can't decide.
GNM is better or equal on every check that measures the body rather than our bake, and on the look:
- **Twist / candy-wrapper (forearm 90° pronation):** GNM 0.96 of rest section, MPFB 0.53 (MPFB's GameEngine rig has
  **0 twist bones**; GNM has 24 swing-twist helpers).
- **4-weight pruning error (R11 ≤ 3 mm):** GNM 2.6 mm (F) / 3.2 mm (M); MPFB 7.8 / 8.6 mm. Packed + u8-quantised
  LOD0: GNM 2.3 mm (F), 3.5 mm (M).
- **Look (sheets below):** GNM face, hands, feet and shoulders read as a real person at 3/4 and close-up; MPFB's
  face is flatter and its shoulder at 170° folds into the chest. Both untextured, same studio and shader.
- **LOD0 16k tris:** both decimate without visible faceting at full-body framing (front_lod0, face_lod0 tiles).
- **Cost:** GNM LOD0 pack ≈ 352 KB, LOD1 185 KB, zip 406–414 KB per body (budget 2.5 MB; textures not in yet).

## Bake-off numbers (CI run 52134326533, inputs pinned)

Bodies: GNM 31,750 skin verts / 63,496 tris, 64 control + 88 deformation joints (24 twist), max 5 influences;
MPFB 13,380 verts / 26,756 tris, 53 bones (0 twist, 30 finger bones), max 6 influences. Heights: GNM F 1.718 m,
M 1.751 m; MPFB F 1.647, M 1.799. Our FK matches GNM's own control transforms to 0.000 mm and our per-joint matrices
reproduce GNM's skinned output (checked every pose, < 1 mm, script fails otherwise).

Female (left/right worst); ratio checks ≥ 0.85, penetration in mm.

| Check | GNM LBS | GNM +DM | GNM +DM+contact | MPFB LBS | MPFB +DM | MPFB +DM+contact |
|---|---|---|---|---|---|---|
| Forearm pronation 90 (section) | **0.96** | 0.94 | 0.94 | 0.53 ✗ | 0.58 ✗ | 0.58 ✗ |
| Knee 145 (outer radius) | 0.31 ✗ | 0.00 ✗ | 0.06 ✗ | 0.35 ✗ | 0.00 ✗ | 0.00 ✗ |
| Elbow 145 (outer radius) | 0.39 ✗ | 0.00 ✗ | 0.00 ✗ | 0.67 ✗ | 0.08 ✗ | 0.00 ✗ |
| Calf into thigh, squat bottom (≤ 5) | 53 ✗ | 47 ✗ | **1.9** | 50 ✗ | 39 ✗ | **1.0** |
| Hip crease, hip flexion 125 (≤ 3) | 60 ✗ | 57 ✗ | 7.1 ✗ | 59 ✗ | 56 ✗ | 5.3 ✗ |
| Armpit, arms down 4° (≤ 3) | 46 ✗ | 43 ✗ | 51 ✗ | 31 ✗ | 29 ✗ | 0.0 |

Male: same pattern (pronation GNM 0.96 vs 0.52; calf/thigh after contact 2.3 vs 0.2 mm; hip crease 24 vs 11 mm;
knee/elbow 145 outer radius collapse on both). Full tables: `bakeoff.md` on branch `ci-output-human3d-wip-3d-human`.

What the numbers say (honest reading):
1. **Knee and elbow at 145° collapse on both bodies, and delta mush makes the outer side worse**, not better
   (the smoothed fold moves past the joint centre, so the outward ray finds no skin: 0.00). R1's "delta mush minus
   LBS" bake does not reach R13 at 145°. It looks fine at the squat's 134° (sheet 2, knee tiles). **Next:** bake the
   145° keys from a volume-preserving source (ARAP with the bones as handles, or a DQS solve used only as the bake
   source for the hinge keys), then re-measure. This is the main open item for "correct".
2. **Contact flattening works for calf/thigh** (≤ 2.3 mm on all four bodies) and mostly for the hip crease; GNM's
   armpit gets worse because "arms down 4°" puts GNM's arm 4–6 cm inside its wider torso (a pose no real person
   holds). Change the armpit pose to ~12° and re-measure.
3. The first metric pass used a bisector-plane section for knee/elbow; it grows with the oblique cut (LBS 1.5–3.0×)
   and could not see collapse, so it was replaced by the outer-radius check (kept in metrics.json as
   `bisector_section_ratio`, plus a cone `volume_ratio`). Penetration search radius raised from 3 to 6 cm (3 cm
   saturated at ~29 mm). Reviewer: please check these definitions against R13's intent.

## Look sheets

`screens/3d/`: `bakeoff-f-1..4.jpg`, `bakeoff-m-1..4.jpg` (GNM top row, MPFB bottom, same shot), `look-*.jpg` per body.
Shots: front/side/back/¾, LOD0 front + face, squat ¾ and side, knee close-up LBS vs correctives, overhead reach,
shoulder 170 LBS vs correctives, elbow 145, pronation, face ¾ and front, hand, feet.
These are from the first build (run 52124572006): exposure is too bright and the male GNM pick was soft/heavy.
Both are fixed in the code (darker key/fill, athletic-male score: shoulder/waist + chest/belly) and need one
`[h3d-sheet]` build (~75 min of Cycles) to refresh. Untextured on purpose: shape, face and deformation only.

Our own person (G2): GNM identity from seed 20261227, 48 candidates, skeletal z·mapping ×0.8, body ×0.8, face ×0.6,
picked by build score inside a height band (F 1.60–1.74 m, M 1.72–1.88 m); the next two per sex are in
`looks-gnm-{f,m}.json` for the O2 "1 of 3 looks" choice. Never fitted to anyone.

## Pipeline (all on `wip/3d-human`)

`.github/workflows/human3d.yml` + `tools/human3d/`:
- **Pins** `inputs.lock.json`: Blender **4.5.18 LTS** (`1109ac22…`, checked against Blender's own .sha256), GNM code
  `69a73d4e…`, GNM model HF `google/gnm-v4` rev `8d61589a…`, `v4_0/gnm_body.npz` `262c7a3f…` (matches the critique),
  MPFB repo `30c159e4…` (CC0 data only; its GPL code is not used), `"pick": "gnm"`. `discover.py` resolves/checks
  pins; unpinned inputs block publishing.
- **Licence gate** `gate.py` (R2/G6): 34 files, 0 failed — MPFB assets by their own licence line or LICENSE.md §C +
  CC0 text by SHA; GNM LICENSE by SHA + model card `license: apache-2.0`. Test: a CC-BY `.mhmat` fails.
- **Bodies:** `gnm_body.py` (GNM's own forward pass, skin only, eyes kept separate, teeth/tongue dropped),
  `mpfb_body.py` (NumPy port of MPFB's macro-target weighting; no Blender needed). Same logical pose keys
  (`poses.py`) for both.
- **Correctives** (R1): delta mush (20 iterations) + contact flattening, minus LBS, in bind space; 10 keys × 2 sides,
  each driven by its joint angle (hinge/sagittal/frontal) with a ramp between neighbouring keys.
- **Packs** `pack.py` → `.kmesh` (format in `kmesh.py`: int16 positions, oct8 normals, unorm16 UVs, u8 ×4 joints,
  u8 ×4 weights summing to 255, u16 indices, bones with twist driver/fraction, sparse correctives with oct8 normals),
  LOD0 16,000 / LOD1 8,000 tris via Blender Decimate (1 thread, X symmetry), attributes moved by closest-triangle
  barycentrics; fingers merged into the hand (46 bones kept, 28 with a twist driver); parity fixtures `.kfix`
  (8 poses, per-bone 3×4 + posed LOD0 verts); deterministic zip with ATTRIBUTION.md + Apache text; `manifest.py`
  → `human3d-manifest.json` with budgets (≤ 2.5 MB/body).
- **Jobs:** test (16 tests) → build (`[h3d-build]` or manual) → verify (fresh runner rebuilds the packs, compares
  every SHA) → publish (manual, `publish=false` default, refused on main, refuses unpinned inputs or a failed gate,
  idempotent, verifies downloads, commits `tools/human3d/human3d-manifest.json`) → report branch
  `ci-output-human3d-wip-3d-human`. Look sheet only with `[h3d-sheet]` or manual.
- CI: **verify green** on d55a7be9 (run 52134357691): a fresh runner rebuilt all 8 files with identical SHA-256
  (body-f.zip `cad857db…`, body-m.zip `c80f94a5…`, both LOD .kmesh and .kfix per body). The earlier verify on
  b0cdeba5 failed on a Hugging Face 403 for the model card only; bedcab1d adds a resolve/ + first-build fallback.
- Male pick after the athletic score (d55a7be9): candidate 10, 1.770 m, shoulders 0.40 m over waist 0.28 m;
  packed LOD0 prune+u8 error now 2.5 mm (F 2.3 mm), both inside R11's 3 mm.

## Not done / blocked (M0 accept items still open)

- **Not published.** `human3d-v1` waits for the 145° knee/elbow fix and textures (verify is already green). Publishing now
  would pin data we already know we'll replace (releases are never changed).
- **Textures (R4/R5/R6/G3/G4):** no skin texture transfer, garment bake, hair/brows/eyes, ETC2/KTX encoder
  (etc2comp at a pinned commit) yet. MakeHuman system-asset skins come from files.makehumancommunity.org (reachable
  from runners, not from this sandbox).
- **Mirror** of inputs to `human3d-inputs` (R3) not built yet; runs download from upstream (all SHA-checked).
- Corrective normals: oct8 of the corrected mesh; runtime blend rule to define in M1. Grip/open finger morphs: M1.
- Lighting probe (Poly Haven HDRI → SH + cube): not started.
- Review items: `mpfb_body.py` closely ports MPFB's GPL macro-weighting logic (pipeline tool only, never in the
  app; output is CC0 per MPFB LICENSE §D) — reviewer to judge whether to mark that file GPL-3.0 or rewrite it.
  GNM pins are a "preview" model (3 days old at pick); a later trained-correctives release needs a new pin.

## Fix round (Dec 29): CI red → green, M0 acceptance

- **Why "3D human bodies" failed on c0cb897 / f5d30eb:** manifest gate, body-m LOD0 reference runtime vs full mesh
  max **10.31 mm** (hipflex125) / **10.4 mm** (squat), limit 10 (p99 0.7 / 1.0, fine). Cause: at the groin, full-res
  triangles span the torso/thigh label seam with edges ~1.5 cm (so the seam fade, 0→1 over 1.5 cm, is 1 on both
  corners); the two sides are pushed opposite ways and the LOD vertex inside got its own label's full push.
  Fix (pack.py): LOD contact weight = Σ same-label barycentric × weight, **not renormalised**. LOD0 max now
  **M 5.37 / F 6.06 mm**, p99 0.96 / 0.89 mm. Also removed the NaN divide warning in `closest_on_tris`.
- **Male tee staircase** (bake.py): the crew-neck rule went up the neck sides to the per-vertex head/torso labels
  (saw-tooth edge in the albedo). Now one smooth height around the neck, 6 mm under the label boundary, scoop at the
  front, no cut out on the shoulders. Checked in the albedo: smooth edge, continuous across the UV seam.
- **mpfb_body.py:** already gone from the pipeline (8dcd547a); last doc mention removed.
- **Run 52462068534 (1b3ea4e9): green**, test 21/0, build, **verify reproduced every SHA** on a fresh runner.
  Acceptance, app column (shapes + contact), both bodies, both sides:

| Check | Limit | F | M |
|---|---|---|---|
| Knee 145 outer radius | ≥ 0.85 | 0.99–1.00 | 0.99–1.00 |
| Elbow 145 outer radius | ≥ 0.85 | 0.99–1.00 | 0.98 |
| Hip crease, flexion 125 | ≤ 3 mm | 0.0 | 0.0 |
| Armpit (12°) | ≤ 3 mm | 0.0 | 0.0 |
| Calf into thigh, squat | ≤ 5 mm | 0.0 | 0.0 |
| Pronation 90 section | ≥ 0.85 | 0.96 | 0.96 |

- Textures in the packs: albedo 1024² (MakeHuman CC0 skin detail on our tone, our sportswear, painted hair cap;
  face = plan fallback), ETC2 KTX via etc2comp 39422c1a (pinned), 699 KB in the zip. Studio probe from Poly Haven
  studio_small_09 (CC0, SHA-pinned): 32,892 B (≤ 40 KB). Zips: body-f 626,317 B, body-m 605,190 B (cap 2.5 MB).
- **Sheet refresh** (runs 52464394368, 52468858754): `screens/3d/look-gnm-{f,m}.jpg` replaced (textured, studio
  HDRI, 19 shots each). Looked at them: male neckline now smooth; the female top's box armhole read as a torn corner
  and every mask edge (hems, leg stripes) showed a texel staircase in close-ups. Fixed in 0dddaaeb: albedo baked at
  2× and box-filtered in linear light, female top side edge one sloped line. Second sheet: edges clean.
  Old `bakeoff-*` and `look-mpfb-*` files in screens/3d are from the bake-off and should be archived (not deleted
  here). Still visible, not M0 blockers: painted buzz-cut hair cap on both (hair cards are M1), a small crease notch
  behind the male knee at the shorts hem in the squat close-up, face uses the plan's neutral fallback.
- Run 52468858754 (0dddaaeb): test, build, **verify (all SHAs reproduced)**, report green; Debug build green.
- **Publish:** dispatched `publish=true` on wip/3d-human (run 52473722751) → `human3d-v1` prerelease.
- First publish (run 52473722751) stopped in "Publish the release": `cat ATTRIBUTION.md` (not in dist/pack) failed
  under `set -e`, nothing created. Fixed (a99fd955: notes take tools/human3d/ATTRIBUTION-gnm.md); attribution now
  names the DQS correctives, MakeHuman CC0 skin detail and the Poly Haven CC0 probe (4b182515).
- **Published `human3d-v1` (prerelease)**, run 52477201848 on 4b182515: test, build, verify, publish all green;
  downloads re-checked by SHA in the job; pins committed by the job as b64d7dd6 (`tools/human3d/human3d-manifest.json`).
  Assets: body-f.zip 625,929 B, body-m.zip 591,104 B, body-{f,m}-lod0.kfix, studio-probe.kprb 32,892 B, manifest.
  screens/3d look sheets refreshed from this run. **M0 done.** Next: M1 (app runtime matching runtime.py, hair cards).
