# 3D human: design critique and final build plan

Date: 2026-12-27. Reviewed: `research/3d-human-v2.md`, `research/3d-human.md`, the stills in `research/3d-ref/`, and the glyph code in `core/glyph/` (local clone). No repo changes. Reddit was not opened.

Rohit's ask: "best smooth correct 3d", "user can see 360deg view".

## Verdict: CHANGES REQUIRED

The direction is right:
- MPFB/MakeHuman CC0 body;
- our own GLES 3 renderer, with data-only GitHub packs;
- anatomy later, behind a licence choice.

The plan doesn't yet deliver "smooth" or "correct", for four reasons:
1. **Skinning.** Plain linear skinning will collapse the knees and hips in a deep squat and the shoulders overhead.
2. **Motion.** Two glyph keyframes eased into each other give stop-start, sway-prone motion with no 3D form cues, such as toe-out or knees tracking over the toes.
3. **Muscle fit.** The muscle-fit method (a TPS warp from the anatomical pose to a T-pose) will shear the shoulders.
4. **Tests.** The screenshot strategy tests a hand-written rasteriser, not our shaders.

The milestone order also doesn't put a human body doing squats in front of Rohit first. All of these are fixed below.

### Licence check (re-verified today)

| Item | Finding | Status |
|---|---|---|
| MakeHuman / MPFB core assets | "All core assets (the base mesh, targets, skins…) are shared under CC0" ([MPFB FAQ](https://static.makehumancommunity.org/mpfb/faq/can_i_sell_models.html)). The GPL covers the add-on, "not … characters or assets you export" ([closed-source FAQ](https://static.makehumancommunity.org/mpfb/faq/use_in_closed_source.html), metadata line). MakeHuman licence page: core assets CC0, no attribution needed ([licence](https://static.makehumancommunity.org/about/license.html)). | OK |
| System assets pack (skins, eyes, brows, lashes, hair, `female_sportsuit01`, proxies) | Every listed asset is CC0, author makehuman_system, zip `makehuman_system_assets_cc0.zip`, 267 MB ([pack page](https://static.makehumancommunity.org/assets/assetpacks/makehuman_system_assets.html)) | OK. Gate per file (R2). |
| Third-party/community assets | The FAQ says another licence's obligations are "your responsibility" | Ban everything except the system pack and CC0-listed packs. |
| MPFB add-on | 2.0.16 (13 Jun 2026), GPL-3.0+, "Blender 4.2 LTS and newer" ([extensions](https://extensions.blender.org/add-ons/mpfb/)) | Tool only. Fine. |
| Blender 4.2 LTS | Its LTS window ended mid-2026 | **Change** to the current LTS (4.5), pinned by SHA (R3) |
| Écorché | Model and "any mesh derived from it" are CC BY-SA 4.0; tools MIT. Single adult male, anatomical pose, "no rig and no poses". 984,688 tris. The repo has one commit ([repo](https://github.com/Charleeh/ecorche)). | OK under O1. Mirror it (R14). |
| BodyParts3D | CC BY 4.0. Exact credit: "BodyParts3D, © The Database Center for Life Science licensed under CC Attribution 4.0 International" ([licence](https://dbarchive.biosciencedbc.jp/en/bodyparts3d/lic.html)) | Use that exact string in the credits (R15). |
| BY-SA "no Effective Technological Measures" | CC kept the no-ETM rule in 4.0, and **dropped the "parallel distribution" escape** ([CC wiki](https://wiki.creativecommons.org/4.0/Technical_protection_measures)). A public DRM-free GitHub copy does **not** excuse DRM on another channel. | Never put BY-SA bytes in the APK/AAB or any Play-delivered asset; CI checks it (R16) |
| SHA pinning of packs | An integrity check on our side. It doesn't stop anyone copying, adapting or sharing the file. | Not an ETM. OK. |
| CMU mocap (optional) | "free for all uses… may include this data in commercially-sold products… may not resell this data directly, even in converted form". Credit lines requested ([mocap.cs.cmu.edu](http://mocap.cs.cmu.edu/)). | Allowed later, for locomotion only (R9) |
| ETC2 encoder | No licence is shown on the etcpak README page | Use etc2comp (Apache 2.0), or verify etcpak's `LICENSE.txt` in the gate (R3) |

Not legal advice. The BY-SA reading stays a review checklist item.

## Required changes

**R1. Skinning that stays "smooth correct".**

Use linear blend skinning (LBS) + twist bones + **baked corrective shapes**. Don't use plain LBS, and don't default to dual-quaternion skinning (DQS).
- **Why not DQS:** it fixes the candy-wrapper twist but bulges at flexed knees and hips, and the reviewers would still see joint collapse at 140° knee flexion.
- **Rig.** Keep MPFB's GameEngine rig with its twist bones (upper arm, forearm, thigh, calf). Verify the bone count in M0. Add a forearm twist bone in the pipeline if the rig lacks one. Collapse the fingers to open/grip morphs, as v2 says.
- **Pose keys.** In the pipeline, pose the body at about 10 keys:
  - knee 90° and 145°;
  - hip flexion 90° and 125°;
  - hip abduction 45°;
  - elbow 90° and 145°;
  - shoulder abduction 90° and 170°;
  - shoulder flexion 170°.
- **Bake.** At each key, take the Corrective Smooth (delta-mush) result minus LBS, in bind space. Store sparse deltas (position int16 + normal oct8) as corrective shapes.
- **Runtime.** Each shape is driven by its joint angle (a linear ramp between the keys). The CPU applies the sparse deltas only when the pose changes, then the GPU skins.
- **Shared with muscles.** Muscles get the same deltas through a surface-deform transfer, so the layers stay aligned.
- **Why this way:** it needs no hand sculpting, so it runs headless in CI. It costs about 100–150 KB per body in the pack.
- **Palette.** Use a UBO of `mat3x4` (3 vec4 per bone). ES 3.0 guarantees a 16 KB uniform block, which is far more than about 60 bones need.
- **Weights.** Prune to 4 weights, then renormalise. Check the pruning error in the parity test (R11).

**R2. Licence gate per asset file.**
- Read the `license` line of every `.mhclo`, `.mhmat` and `.mhskel` file, and the base-mesh header, that the build touches. Fail on anything that isn't CC0.
- The allow-list is: the system pack, the CC0-listed packs, the pinned Écorché commit, and BodyParts3D only through Écorché. Nothing else.

**R3. Pipeline toolchain.**
- Blender: current LTS (4.5.x) tarball, pinned by SHA.
- MPFB: 2.0.16, pinned by SHA.
- Texture encoder: etc2comp at a pinned commit, or etcpak once its licence is verified.
- Mirror every CC0 input we use (base, skins, hair, clothes, rig) as a `human3d-inputs` release asset (CC0 allows it). CI downloads from GitHub only after the first fetch.
- Set `--threads 1` for decimation and baking.
- The `verify` job compares the quantised `.kmesh` and KTX SHAs, not raw glTF.

**R4. Sportswear without hand painting.**
"Paint garments into the albedo" can't be done headless.
- Instead, fit CC0 garments (`female_sportsuit01`, or CC0-listed tank/shorts) and do a **selected-to-active bake** of their colour, normal and AO onto the body textures. Then delete the garment meshes.
- Garments stay modest, as v2 says, and never morph to the user.

**R5. Texture budget is optimistic. Fix the numbers and the gate.**
- Mipmaps are needed for smooth minification, and mipped ETC2 doesn't deflate much.
- A 1024² normal map alone is about 1.3 MB with mips. Use a 512² normal map instead (body detail is low-frequency).
- Albedo 1024² + head 512² as `GL_COMPRESSED_SRGB8_ETC2` (hardware sRGB decode).
- Pack gate: **≤ 2.5 MB per body**.
- Download only the chosen body. The other body downloads on switch.

**R6. Skin tone by shader, not by texture.**
- Use one neutral albedo with a melanin/tint uniform, offering 4 tones at 0 KB.
- This removes v2's D3 and its extra textures.

**R7. Correct motion, not just eased glyphs.**

The `squat` archetype is 2 keyframes: standing → torso 40°, hip 120°, knee 100°. Easing between them leaves three problems:
- every joint stops at every key;
- the centre of mass (CoM) drifts forward and back mid-rep;
- nothing sets stance width, toe-out or knee tracking.

The fix is a new `Motion3d` layer in `:core`:
1. **Smooth curves.** Use a quaternion spline (squad / centripetal Catmull–Rom) with C1-continuous velocity, including across the loop wrap.
   - Tempo per clip, for example a squat goes down 2 s, holds 0.3 s, comes up 1.5 s and holds 0.5 s.
   - Per-joint phase offsets: the hips lead the knees by about 3 % on the way down.
2. **Ground-up kinematics for standing moves.**
   - Place the planted feet first.
   - Get the ankle from the shin angle, within limits (dorsiflexion ≤ 38°).
   - Then build pelvis height and position by FK up the leg chain.
   - This makes foot contact correct by construction. Two-bone IK only resolves the leftovers.
3. **CoM balance.** Use published segment-mass tables (de Leva / Dempster). Each frame, shift the pelvis and ankle within limits so the CoM projection stays over mid-foot, at least 2 cm inside the support polygon.
4. **3D form defaults for standing lower-body moves.**
   - Stance at shoulder width, toe-out 15–20°.
   - **Knee tracks the 2nd toe**: the thigh's flexion axis is rotated with the toe-out.
   - Heels down, neutral spine (lean spread pelvis 50 / spine 30 / chest 20), head level with the gaze forward.
   - Optional subtle breathing (chest 1 %, 0.25 Hz).
5. **Hero clips as Kotlin data.** Tunable 3D keys with timing, for the archetypes that cover the most exercises, starting with the squat family.
   - Not authored in Blender: agents can't pose by eye, and code data is reviewable and testable.
   - Other archetypes get the auto-upgraded glyph (defaults 1–4). That path is shown **only** if the same automatic checks pass. Otherwise the 2D glyph stays.

**R8. 360° viewer spec.**
- **Orbit:** yaw unlimited (360°), with fling inertia. Pitch −5…+85°.
- **Zoom:** pinch 0.6–2.5× of an auto-fit distance. Near-plane and distance clamps so the camera never enters the body.
- **Framing:** auto-fit to the whole clip's bounding sphere, so the body never leaves the frame at the bottom of a squat or in a lying move. The orbit target follows the pelvis horizontally with smoothing.
- **Controls:** double-tap resets. Preset chips: Front · Side · Back · ¾ · Top. Optional slow turntable, off with Reduce motion.
- **Studio look:** a seamless cyclorama like the reference, with the floor fading to the backdrop and no horizon line.
  - Soft planar shadow (projected, blurred 256² FBO).
  - Contact AO blobs under the feet and hands, so contact reads as real.
- **Gestures:** in the inline card, only horizontal drags orbit, so the page still scrolls. The full-screen viewer takes all gestures.

**R9. Mocap.** CMU stays optional and later, for walk and jog only:
- retarget it through MPFB's CMU MB rig;
- add the credit lines in Credits.

It is not needed for "correct" strength form.

**R10. Renderer details that v2 left open.**

| Area | Decision |
|---|---|
| Hosts | Compose `AndroidExternalSurface` (SurfaceView) for the full-screen viewer; `AndroidEmbeddedExternalSurface` (TextureView) only for the small inline card |
| Colour | Linear lighting, then a neutral tone-map, then sRGB encode in the final shader (no dependence on the EGL colourspace extension) |
| Shader set | 4 programs: skin, hair, shadow/floor, muscle (later). GLSL ES 3.00 in APK assets, never in packs. |
| Hair | Alpha-to-coverage with MSAA, not `discard` |
| MSAA | 4× (2× on the low tier). If no MSAA EGL config exists, fall back to no-AA, not a crash. |
| Pacing | Choreographer callback on the GL thread; animation time from `frameTimeNanos`; zero allocations per frame; render only when animating or orbiting; stop when not visible |
| Frame caps | 60 fps cap even on 120 Hz screens. 30 fps on the low tier, in Battery saver, or at thermal status MODERATE or worse (API 29+, guarded for minSdk 28). Turntable pauses at SEVERE. |
| Errors | A GL-error watchdog falls back to the 2D glyph |

**R11. Tests: real shaders, not a parallel rasteriser.**

Drop the hand-written software rasteriser, which is a parity risk: it would test itself, not our GLSL. Instead:
- **(a) Rig parity.**
  - The pipeline exports posed vertices from Blender for 8 fixed poses (armature applied, no correctives).
  - The JVM CPU skinning of the `.kmesh` must match within **≤ 1 mm max** (≤ 3 mm after 4-weight pruning).
  - This catches bind-matrix, bone-order and quantisation bugs.
- **(b) Real-shader goldens on the JVM.**
  - Write the renderer against a thin `Gles` interface: an Android impl, plus a test-only LWJGL impl in `tools/render-test` (BSD; never in the APK).
  - Run it in CI under Mesa llvmpipe EGL GLES 3 (apt in CI only).
  - Goldens: 5 views × squat top/bottom, both bodies, and the low tier. Tolerance: ≤ 0.5 % of pixels over a small colour difference.
  - The same job writes a 6-second **orbit MP4 + GIF** of the squat so the UI critic can judge smoothness by watching it, not from stills.
- **(c) Roborazzi.** UI states only (download card, chips, Settings, 1.6× text, dark mode, Hindi, errors). The 3D area shows a llvmpipe-rendered poster committed as a fixture.
- **(d) Emulator smoke** (swiftshader, manual dispatch): GL errors, non-empty frame, fallback path.

**R12. Motion metrics as JVM tests** (the definition of "smooth correct"):

| Check | Limit |
|---|---|
| Joint angular velocity at keys and loop wrap | Continuous (jump < 2°/s) |
| Angular acceleration | Under a per-joint bound |
| Foot slide in planted phases | < 2 mm |
| Floor penetration | < 2 mm |
| Heel lift in a squat | 0 |
| CoM margin inside the support polygon | ≥ 2 cm every frame |
| Knee in front view | Within ±2 cm of the hip–2nd-toe line (no valgus) |
| Joint limits | Respected |
| Squat depth | Thigh 0–10° below parallel at the bottom, torso lean 30–45° |
| Left/right symmetry | ≤ 1° |

**R13. Deformation metrics as JVM tests**, on CPU-skinned meshes with correctives:

| Check | Limit |
|---|---|
| Knee cross-section area at 145° | ≥ 85 % of rest |
| Elbow at 145° | ≥ 85 % |
| Forearm at 90° pronation | ≥ 85 % (candy-wrapper check) |
| Calf–thigh interpenetration at squat bottom | ≤ 5 mm |
| Self-intersection at the hip crease and armpit | ≤ 3 mm |

**R14. Muscle fit method.**
- Don't TPS-warp from Écorché's anatomical pose to the MPFB T/A-pose: the large shoulder and forearm rotations shear.
- Instead:
  1. Pose the MPFB body into Écorché's anatomical pose (arms down, palms forward).
  2. TPS on proportions only.
  3. Bind in that pose, with its own inverse bind matrices.
- Mirror the pinned `ecorche.glb` as a release asset (BY-SA allows this), because the source repo has one commit.
- The shrink-check runs on the corrected poses, not only the rest pose.

**R15. Translucency without sort artefacts.** Draw muscles and bones opaque first. Then draw the skin in two passes:
1. depth-only, colour masked;
2. colour with `GL_EQUAL`.

Only the nearest skin layer blends, once. This gives no double-darkening where an arm crosses the torso and no triangle-order popping as the view turns, at the cost of one extra depth pass.

**R16. BY-SA obligations become CI checks** (M4):
- an APK/AAB scan fails if any anatomy file, magic bytes or `groups.csv` content is inside;
- the pack zip must contain `ATTRIBUTION.md` (with a modifications line) and the licence text;
- the Credits screen shows the exact strings, plus the public release URL as text;
- the pack stays unencrypted;
- body textures and skin-mode highlights never derive from Écorché.

**R17. Size.**
- The base APK/AAB grows by ≤ 200 KB across M1+M2, including clips. Measured by the existing size gate.
- Shaders and clips go in APK assets.
- The other limits (Fixed rules size gate, 3 MB cap) are unchanged.

**R18. Owner decisions trimmed.** Rohit's "go ahead … best smooth correct 3d … 360deg" already settles v2's D5, D6 and D8. D3 is gone (R6). D4 follows the photo-model precedent (Wi-Fi only on). D7 is ours: a neutral MakeHuman face with full-body framing, judged at his look check. Two decisions stay his (below).

## Final build plan

Every milestone runs the full loop from HANDOFF: implementer → code reviewer + UI/UX critic + tester → fixer → recheck → merge → CI green.

The **first user-visible merge is M2**: a clearly human body you can turn through 360°, doing squats smoothly. Until then the 3D tab is hidden.

### M0: Body pipeline and packs (no app change)

**Work:**
- `human3d.yml`: manual dispatch, publish=false by default, refused on main, with a `verify` job.
- Licence gate (R2) and pinned toolchain (R3).
- `body.py`: female and male bodies, CC0 skins/eyes/brows/hair, GameEngine rig, garment bake (R4), finger morphs, LOD0 16k / LOD1 8k.
- Corrective bake (R1).
- `pack.py`: `.kmesh`, ETC2/EAC KTX with mips, and a manifest with rig hash, bones, correctives and licence block.
- `check.py`.
- Parity fixtures: 8 posed-vertex sets.
- Prerelease `human3d-v1` with `body-f.zip` and `body-m.zip`.

**Accept:**
- `verify` reproduces every SHA.
- Each body ≤ 2.5 MB.
- The gate lists every input file as CC0.
- Bone count and twist bones are reported.
- Correctives exist for all 10 keys.
- Pins are in `human3d-manifest.json`.

**Tests:** gate negative test (a CC-BY file must fail); budget checks; weights sum to 1; ≤ 4 influences per vertex.

### M1: Motion and skinning core (`:core`, JVM only)

**Work:**
- Logical rig → GameEngine rig map.
- `Motion3d` (R7): spline, ground-up FK, foot/hand lock, CoM balance, 3D defaults.
- Hero clips for the squat family: bodyweight squat, box squat, goblet squat, sumo squat, chair pose.
- Corrective drivers, CPU reference skinning.
- `.kmesh` and manifest parser with SHA checks and fuzzing.

**Accept:** every R12 and R13 check passes; rig parity (R11a) holds; no allocation in the per-frame path (allocation-counting test).

**Tests:** all of the above, plus glyph → 3D for all archetypes. The report lists which archetypes pass the auto path and which fail.

### M2: Renderer and 360° viewer, squat family live (FIRST USER-VISIBLE MERGE)

**Work:**
- `Gles` abstraction, Android impl, skin/hair/shadow shaders (R10), studio cyclorama, contact AO, MSAA, tiers.
- Viewer (R8): inline card plus full-screen.
- Download card (sizes, Wi-Fi only on, Download / Not now), Settings → 3D demo (Body, Skin tone ×4, Quality, Packs + Delete).
- 2D fallback for every other exercise and for no-GLES3 devices.
- TalkBack summary and custom actions (rotate ±45°, presets, play/pause). Reduce motion. EN + HI strings.

**Accept:**
- llvmpipe goldens and the orbit video pass the UI critic: clearly human, no joint collapse, feet planted, soft shadow, smooth loop.
- Size gate ≤ 200 KB for M1+M2.
- SHA-failure and partial-download paths are shown.
- No network outside GitHub.
- Roborazzi: all UI states at 1.6× text, dark mode and Hindi.

**Tests:** R11b–d; lifecycle (pause, rotate, back, scroll jank, start/stop); tier selection; watchdog fallback.

**Real-phone checks** (new numbers, numbered 74–81 as in v2):
- 74: FPS: ≥ 45 on a 2–3 GB phone, 30 accepted.
- 75: pack download and Delete.
- 76: Rohit's look check: face, hair, shadow.
- 77: squat deformation.
- 81: scrolling and rotation.

### M3: Content batches, then switch on per archetype

**Work:** hero clips and props (dumbbell, barbell, kettlebell, bench, box, mat, bar) in batches:
1. push-up / plank (hand lock);
2. lunge / split squat;
3. hinge / deadlift / good morning;
4. curls / presses / rows;
5. jumping jack / jog in place (CMU optional, R9);
6. glute bridge / floor moves;
7. yoga standing poses.

Each exercise switches to 3D only when its clip passes R12/R13 and the critic passes its grid.

**Accept:**
- A per-exercise QA grid (llvmpipe, key pose × 2 views) for every exercise switched on.
- No clipping through props or the floor.
- The report shows the count of exercises in 3D and in 2D.

### M4: Anatomy layer (only after Rohit's O1 yes)

**Work:**
- `anatomy.py` with the R14 fit and transferred correctives, about 50 groups.
- Muscles mode with R15 translucency.
- Highlights from our tags only (v2 §2.5), legend chips, tap to name.
- "Illustrative, not measured" always visible. No force bars or percentages.
- Credits screen. R16 CI checks.

**Accept:**
- The shrink-check passes in the 10 corrective poses on both bodies.
- Every tagged exercise lights at least 1 group.
- Muscles mode runs ≥ 30 fps on the low tier (LOD1).
- R16 checks are green.

**Real-phone checks:** 78 (female fit) and 79 (TalkBack, text size, Hindi).

### M5: 3D replays (later)

The WORLD `.krec` record and the solver from `3d-human.md` §2, on the same body, with the "Depth is estimated" label. Acceptance as in those docs, plus R12 foot checks on the replays.

**Estimate:** M0 4–5 days, M1 4–5, M2 6–7, M3 6–8, M4 5–6. Rohit sees M2 after about 2.5 weeks of loop time.

## Owner decisions (Rohit only)

- **O1. Anatomy licence.** Accept CC BY-SA 4.0 for the downloadable muscles pack? That means credits in the app and the pack never encrypted or bundled in the Play app. Alternatives: no anatomy layer, or painted region highlights on the skin, which are ours. Needed before M4 only.
- **O2. Default body:** Female, Male, or ask on first open (suggested: ask, Female preselected). Needed before M2.

**His checks, not decisions:** the look check after M2 (real-phone 76), and the existing real-phone list.

**Decided by us, with reasons:**
| Item | Decision | Why |
|---|---|---|
| Mannequin plan | Dropped | He asked for "best" |
| Budget | Inside the existing size gate | The Fixed rules gate already covers it |
| Order | Demos first, replays last | First merge is squats in 3D |
| Skin tones | 4, by shader | 0 KB |
| Downloads | Wi-Fi only on | Same as the photo model |
| Face | Neutral MakeHuman face, full-body framing | Avoids an uncanny close-up; he judges it at the look check |

## Sources
- https://static.makehumancommunity.org/mpfb/faq/can_i_sell_models.html
- https://static.makehumancommunity.org/mpfb/faq/use_in_closed_source.html
- https://static.makehumancommunity.org/about/license.html
- https://static.makehumancommunity.org/assets/assetpacks/makehuman_system_assets.html
- https://static.makehumancommunity.org/mpfb/docs/characters/rig.html
- https://extensions.blender.org/add-ons/mpfb/
- https://github.com/Charleeh/ecorche
- https://dbarchive.biosciencedbc.jp/en/bodyparts3d/lic.html
- https://wiki.creativecommons.org/4.0/Technical_protection_measures
- http://mocap.cs.cmu.edu/
- https://github.com/wolfpld/etcpak

---

## Plan v2 (after reference part 2)

Date: 2026-12-27. Input: Rohit's part-2 stills (`research/3d-ref/part2_sheet_1..3.jpg`) and the credits the coordinator quoted from the clip. Each credit was checked at its own source (list below); figshare could not be reached from here, so two dataset licences are marked "verify in gate". Reddit was not opened. No repo changes. **No sound in the 3D view** (Rohit).

What part 2 shows (look, not to copy): walk, jog, squat, side bend, push-up and dumbbell curl on one realistic female body; close-ups of knees, calves, feet and shoulders hold up; soft studio cyclorama; muscle mode = translucent skin over Écorché with left/right effort bars. Our person must be our own: own identity parameters, different hair, our own colours and UI. No effort bars (below).

### 1. Credits checked

| Credit | What it is | Licence (verified at) | Use for us |
|---|---|---|---|
| "Body and head: GNM by Google" | **GNM Body v4.0 (preview)**, Google's parametric human: body + articulated hands + GNM Head face in one mesh. File `gnm_body.npz`, SHA-256 `262c7a3f…6353`, on Hugging Face `google/gnm-v4`; code `github.com/google/GNM` (`google-gnm`, NumPy/JAX/PyTorch/TF). Preview announced 24 Dec 2026. | "This project and model weights are licensed under the Apache License, Version 2.0" (HF model card); site footer Apache 2.0; commercial use stated. | **Pick** (body shape, face, rig, weights). Apache: ship licence text + NOTICE (if any) in Credits and the pack; say "modified". No share-alike, no DRM clause. |
| "Ears and mouth: ICT-FaceKit (MIT)" | USC ICT light face model: 26,719 verts, 53 expression shapes, 100 identity modes, **no albedo**. The full model is "a different USC specific license". | Repo README: MIT. | **Not needed** (GNM face is stronger). Kept only as a fallback ear graft if the look check flags ears; light model only, full model banned. |
| "Hands and feet: MakeHuman (CC0)" | MakeHuman core assets | CC0 (already verified above) | Skin textures, hair, brows, eyes, sportsuit bake source; hand/foot graft only if GNM's fail the M0a check. |
| "Muscles and bones: Écorché …" | Same Écorché repo as R14 | Écorché README credits "Z-Anatomy by Gauthier Kervyn, CC BY-SA 4.0" and "Based on BodyParts3D, © The Database Center for Life Science, CC BY 4.0". | Unchanged (M4, O1). Add the Z-Anatomy line to the R16 credit strings. |
| "Running … Carter et al. 2024" | Bath dataset: full-body markers (250 Hz) + GRF, 50 runners, treadmill speeds and gradients, C3D | Each file "Creative Commons: Attribution 4.0" (researchdata.bath.ac.uk/1341) | **Jog clip** source (mean curves), attributed. |
| "… Fukuchi et al. 2017" | PeerJ walking set, 42 people, overground + 8 treadmill speeds | Article CC BY; figshare licence not readable from here → **verify in gate** | Cross-check only: **lower body + pelvis only**, no arms/trunk. |
| "… Van Criekinge et al. 2023" | Sci. Data full-body gait, 138 able-bodied adults (21–86), barefoot, self-selected speed; .mat with 3D full-body joint angles time-normalised to 1000 points per stride | Article CC BY 4.0; figshare dataset licence (credit says CC0) → **verify in gate** | **Walk clip** source (mean curves of the able-bodied group only). |
| "Muscle strength: OpenSim Gait2392 (CC BY 3.0)" | Muscle parameters for the effort bars | per credit | **Not used.** Live "effort" bars read as a measurement of the body (medical-claim risk, out of scope as in v2 §3). Highlights stay tag-based. |
| "Studio light: Poly Haven (CC0)" | HDRI | "Our assets are all licensed as CC0 … You do not need to give credit" (polyhaven.com/license). ToS bans scraping and has separate API terms. | **Pick** one studio HDRI by hand, mirror it as a release asset; no API use. |
| three.js (MIT) | Web renderer | — | Not used; our GLES 3 renderer stays (R10). |

### 2. Body source: GNM Body v4 (pick), MPFB fallback, Anny dropped

| | GNM Body v4.0 | MPFB / MakeHuman | Anny |
|---|---|---|---|
| Licence | Apache 2.0, code and weights | CC0 assets, GPL tool | Apache code, CC0 `mpfb2` data, smplx topology non-commercial |
| Face | Scan-learned head (GNM Head: 17,821 verts incl. eyes/teeth/tongue; 383 expression shapes shared) | Plain, the known weak point | MakeHuman face |
| Rig | 88 LBS joints = 64 control + **24 swing-twist limb twist helpers**; fixed joint centres; feet ground-planted | GameEngine rig, twist bones to verify | 104/163 bones |
| Weights | Learned from scans | Artist-generic | MakeHuman-derived |
| Pose-dependent deformation | **LBS only, no trained correctives in the preview** (Google says they come later without API change) | LBS | LBS |
| Textures | **None released** (UVs: 6 regions, UDIM 1001–1007) | CC0 skins, eyes, brows, hair, clothes | None of note |
| Vertex count | Body not published (head 17,821) → measure in M0a | ~13k base | 13k+ |
| Export | `.npz` → our script → Blender/glTF | Blender native | Python |
| Maturity | Preview, 3 days old | Stable | Stable |

**Pick GNM Body v4.0, pinned by SHA**, because the two things that make the reference look real are the face and the joint behaviour, and GNM is better at both: a scan-learned face we otherwise can't get under a commercial-OK licence, and a swing-twist rig with learned weights (candy-wrapper and shoulder issues start lower). Its gaps are ones our plan already covers or can cover headless:
- no correctives → our R1 delta-mush bake (same as for MPFB); if Google ships trained correctives later, re-evaluate on a pinned bump;
- no textures → transfer MakeHuman CC0 skin by bake (G3 below), shader skin tone (R6) unchanged;
- unknown size → decimate one fixed identity to the R5 budgets; drop teeth/tongue (mouth closed), keep eyes.

**Anny is dropped**: same MakeHuman mesh as MPFB with fewer assets, so it adds nothing. **MPFB stays the fallback**, chosen automatically if the M0a gate fails.

**New rules for GNM:**
- G1. Pin `gnm_body.npz` SHA-256 `262c7a3ff1a3b28926b3b251324a58c465eace7a8d1950c9da28f41db3556353` and the `google-gnm` commit. First fetch from Hugging Face in the pipeline only, then mirror both (Apache allows) as `human3d-inputs` release assets; later runs download from GitHub only (R3).
- G2. **Our own person.** Choose identity with GNM's `IdentitySampler` from a fixed seed, plus small hand-set skeletal scales toward healthy athletic proportions (v2 §1.2). Record seed and parameters in the manifest. Hair: ponytail (female), short (male); no bun. Never fit to, or match, the reference person.
- G3. **Skin texture transfer (headless).** Fit the MPFB body to the GNM shape (landmark-guided shrinkwrap; face landmarks at eye corners, mouth corners, nose tip, ear roots), then selected-to-active bake MakeHuman CC0 skin albedo + normal + AO onto GNM UVs. If the face bake misaligns, fall back to a neutral face albedo with shader masks (lips, brows) from GNM region labels.
- G4. Hair cards, brows, eyes from the CC0 system pack, fitted to the GNM head with Surface Deform. Sportsuit bake (R4) uses the same transfer.
- G5. Rig reduction: 64 control joints → keep spine, neck, head, limbs and all limb twist helpers; collapse fingers to open/grip morphs (v2 §1.3); expect 40–45 bones. Prune to 4 weights (R1).
- G6. Licence gate (R2) allow-list adds: GNM files by SHA (Apache 2.0), Poly Haven HDRI by SHA (CC0), gait files by SHA with the licence read from their record (Bath: CC BY 4.0; Van Criekinge and Fukuchi: the figshare licence field must be checked once by a person or a CI job that can reach figshare; until then those two are blocked).
- G7. Credits: Apache licence text + "GNM by Google, modified" in the in-app Credits screen and in each pack's `ATTRIBUTION.md`.

### 3. Changes to M0–M5

**M0 → M0a spike (2–3 days) + M0 build.**
- M0a: export one GNM body and one MPFB body; bake correctives on both; run the R13 deformation metrics on both; render a Blender headless sheet (front/side/back/¾, squat bottom, overhead reach, close-ups of knee, shoulder, face, hands, feet). The UI critic compares. **Gate for GNM:** all R13 metrics pass, G3 face bake acceptable, hands/feet acceptable, LOD0 ≤ 16k tris after decimation without visible faceting at full-body framing, pack ≤ 2.5 MB. Fail → MPFB (rest of the plan as written). Hands or feet alone fail → MakeHuman CC0 graft at wrist/ankle seams (normal-matched), then recheck.
- M0 build: as before, plus G1–G7; `gnm_export.py` (npz → Blender) runs in CI only.
- **Lighting probe (new):** one Poly Haven studio HDRI (CC0) → bake L2 spherical harmonics (27 floats) for diffuse + a 32² prefiltered specular cube with mips (RGB9E5 or RGBM), ≤ 40 KB, in APK assets. Shadow and contact AO (R8) unchanged.

**M1 adds walk and jog clips** (replaces CMU; R9 dropped):
- Walk: per-stride mean joint-angle curves of Van Criekinge's able-bodied group (after G6 verifies its licence); jog: Carter 2024 mean curves at one easy speed. Fukuchi only cross-checks walk at slow/fast speeds (lower body).
- Pipeline `gait.py` (CI) turns the C3D/.mat data into mean curves → 101 points per cycle → Kotlin clip data, retargeted by joint angles, played with ground-up FK and foot lock per stance phase (R7), in place (treadmill style) with an optional "walk around" path later.
- Credits lines for the datasets used. Only derived averages ship, never raw subject data. Plain data, never encrypted.
- New R12 checks: stance-phase foot slide < 2 mm, no floor penetration, cadence and stride length within ±10 % of the source means, arm swing opposite to legs, C1 loop wrap.

**M2:** lighting from the probe; closer zoom is allowed (to 3× auto-fit, near-plane clamps unchanged) because the GNM face holds up better; look check (76) now includes the face at ¾. No audio in the viewer. Rest unchanged.

**M3:** batch 5 (jumping jack / jog in place) uses the Carter jog clip; CMU removed. Push-up and curls (batches 1 and 4) are what the reference shows best: their clips must pass the hand-lock and prop checks first.

**M4:** fit Écorché to the GNM body (R14 method unchanged). Credit strings add Z-Anatomy. Highlights from our tags only; **no effort bars, no Gait2392**.

**M5:** unchanged.

**Estimate:** M0a 2–3 days + M0 5 days; M1 5–6 (gait clips); M2–M5 unchanged. Rohit sees M2 after about 3 weeks of loop time.

### 4. Owner decisions (Rohit)

- **O1. Anatomy licence:** unchanged (CC BY-SA 4.0 muscles pack, download-only, credits; needed before M4). Note: the reference uses the same Écorché data.
- **O2. Default body:** Female, Male, or ask on first open (suggested: ask, Female preselected). New: after M0a he may pick 1 of 3 sampled looks per body from the sheet, or leave it to us. Needed before M2.
- Not his: the body source (GNM, with the M0a gate) and dropping effort bars (medical-claim rule).

### Sources (part 2)
- https://huggingface.co/google/gnm-v4
- https://huggingface.co/google/gnm-v3
- https://google.github.io/GNM/body/index.html
- https://google.github.io/GNM/index.html
- https://raw.githubusercontent.com/google/GNM/main/README.md
- https://arxiv.org/pdf/2607.23687
- https://80.lv/articles/google-has-released-a-preview-of-its-3d-parametric-model-gnm-body/
- https://github.com/USC-ICT/ICT-FaceKit
- https://vgl.ict.usc.edu/Data/ICTFaceModel
- https://github.com/Charleeh/ecorche
- https://researchdata.bath.ac.uk/1341/
- https://peerj.com/articles/4640
- https://pmc.ncbi.nlm.nih.gov/articles/PMC10692332/
- https://polyhaven.com/license
