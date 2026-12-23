# 3D skeleton: feasibility (research only, no implementation)

Date: 2026-12-23. Repo checked: `rollychop/kinetry` main.

## Verdict

**Feasible, if we keep it small.** The smallest version worth building is a **rotatable 3D stick figure of the user's own replay**, drawn with **our own projection on a Compose Canvas**. It adds no new libraries and roughly 50 KB to the APK. To get there, `.krec` must also store MediaPipe **world landmarks**. These already come out of the same inference, so it costs no extra model time. The second step is a **3D demo per exercise built from our own glyph keyframes**, which keeps licensing clean. A skinned avatar (Filament) is possible but adds about 3 MB to the download plus real retargeting work. Park it.

Two caveats to show users honestly:
- Single-camera depth is the weak axis, at about 4–6 cm of error.
- Rotating the figure 90° away from the filmed view shows guessed depth. The UI must label it as an estimate and never present it as a measurement.

---

## 1. Data

### What the repo stores today
- `core/.../replay/ReplayFormat.kt`: `.krec` v1 keeps **23 image landmarks** (nose + 11–32) as x, y (×10 000), visibility and presence (×100). The comment says it directly: "Face points 1–10 and **z are dropped**." The format also stores the image size, coach state, and rep, cue and camera events.
- `app/.../camera/PoseEngine.kt`: it reads only `result.landmarks()` (normalised image coordinates). `Landmark.z` is carried in memory but never recorded, and **`worldLandmarks()` is not read at all**.
- So **existing v1 replays cannot become true 3D**. They have no depth. Lifting 2D to 3D with bone lengths would be ambiguous (front and back mirror), so it isn't worth doing.

### MediaPipe world landmarks
- The Pose Landmarker outputs, from the same inference, "33 3D keypoints per pose in real-world **meters** with the **midpoint of the hips** as the origin" ([guide](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/index)). The Android guide lists `WorldLandmarks` in `PoseLandmarkerResult` ([Android guide](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/android?authuser=7)). Image `z` is only "depth relative to the hips", with no stated unit.
- **Accuracy:** the BlazePose GHUM paper gives **3D MAE of 45 mm for Lite**, 39 mm for Full and 36 mm for Heavy, on a yoga set with the person 2–4 m from the camera ([arXiv 2206.11678](https://ar5iv.labs.arxiv.org/html/2206.11678)). The paper also notes that one 2D pose can match several 3D poses (depth ambiguity).
- **Independent check against Qualisys** (one subject, so treat as indicative) ([thesis](https://mouwrice.github.io/thesis-typst/thesis.pdf)):
  - Lateral (in-image) error is 5–11 mm. Depth error is **40–65 mm**, with spikes up to 100 mm.
  - Frame-to-frame depth jitter is about 8 mm for Lite, versus 1–2 mm for x and y.
  - World landmarks: depth is slightly better (40 mm) and steadier, but x and y are 2–5 mm worse.
  - Metric scale depends on body size: 0.9× for a 170 cm subject, 1.1× for 184 cm.
  - Post-filtering improved **stability but not accuracy**.
- **Joint-angle validity:** published work backs the side (sagittal) view. Frontal and rotated views were not validated, and rotating the camera changed knee angles "substantially" ([arXiv 2608.24384](https://arxiv.org/pdf/2608.24384)).

### Depth reliability per exercise (follows from the filmed view)

| Header `view` | Example moves | Reliable in 3D | Guessed (depth) |
|---|---|---|---|
| SIDE | squat, push-up, lunge, RDL, glute bridge, plank | sagittal plane: hip/knee flexion, trunk lean, bar path | left–right width, knee valgus, which limb is near or far (can swap when limbs overlap) |
| FRONT | jumping jack, overhead press, lateral raise, side bend | frontal plane: abduction, symmetry, knee valgus | forward lean, hip hinge depth, arm forward/back |
| either | yoga twists, rotations, lying moves | weakest: rotation lives mostly in depth | most of the motion |

Implication: open the 3D view **at the filmed angle**. Allow free rotation, but fade or label the figure as "estimated depth" past about ±45°.

### What `.krec` would need
- **Option A (preferred): a new optional record tag `WORLD` (0x08)** right after each pose FRAME. It would hold 23 × (x, y, z) in **millimetres** as zigzag-varint deltas, with the first frame of each chunk absolute, the same as now.
  - The format already says "unknown tags are skipped by length", so older app builds still read the file.
  - Either bump the version byte to 2 (clearer, and the reviewers may prefer it) or keep v1 with the optional tag. The decision belongs in code review.
- **Size** (my Python simulation, same scheme as `docs/reviews/recording-design.md` §5: 15 fps, deflate, 2 s chunks):

| Variant | KB/min |
|---|---|
| v1 today (image only) | ~64 |
| + world at 1 mm | ~120 (+85 %) |
| + world at 5 mm | ~106 |

  The CI budget in that doc is 100 KB/min, so it would move to about 150. The 50 MB auto-prune then holds about 7 hours of replays instead of about 12. World data at 5 mm, or at half rate, is fine for display.
- A 3D-capable replay should also record `bodyHeightCm`, if the user entered one, to correct scale.

### Smoothing
- MediaPipe already applies a One-Euro-style smoother in stream modes ([MediaPipe group](https://groups.google.com/g/mediapipe/c/3Xkewnq4_gU)).
- A replay is a whole file, so we can use **zero-phase smoothing** (forward-backward Butterworth or Savitzky–Golay, about 4–6 Hz cutoff, stronger on z). There is no lag cost.
- Then apply a **bone-length lock**: take the median length of each segment over the set and rescale every frame to it, which stops "rubber limbs".
- Optional: fit a **floor plane** from the lowest foot points across the set so feet sit on a grid.
- All of this is pure Kotlin in `:core` and unit-testable on the JVM, like today's replay code.

---

## 2. What "3D example" can mean

1. **Rotatable 3D stick figure of the user's own replay.** Needs world landmarks (above). This is the most valuable and the cheapest. It is the user's own data and never leaves the phone.
2. **3D demo of each exercise.** Needs reference motion:

| Source | Licence | Usable? |
|---|---|---|
| **Our glyph keyframes** (`core/glyph`, 11 joint angles per pose for side and front views, 202 exercises) | ours | **Yes, best.** Combine side-view flexion and front-view abduction per limb into 3D forward kinematics. Good for sagittal and frontal moves, weak for twists. |
| **Record our own** with the app (v2 `.krec`; the owner or consenting performers) | ours (get a written release from any performer other than the owner) | **Yes.** Real motion, but Lite jitter means cleanup per clip. |
| **CMU Graphics Lab MoCap** | "free for all uses"; may be in commercially-sold products; **no resale, even converted**; attribution requested; don't crawl ([PapersWithCode summary of CMU terms](https://paperswithcode.com/dataset/cmu-motion-capture), [CMU](https://mocap.cs.cmu.edu/resources.php)) | **Yes, with attribution.** Exercise-like clips exist: 13_29–31 and 14_06/14 (jumping jacks, squats, side twists), 22_14/23_14 (squats), 111_38–41 and 113_28–29 (yoga), 144_11/12/17/18 (lunges), stretches ([clip list](https://huggingface.co/datasets/gbionics/cmu-fbx/blob/main/metadata.csv)). Needs retargeting from the 31-joint BVH to our 23 points. Amateur form, so only a few clips are usable as "good form" demos. |
| **Mixamo** | royalty-free in projects, but "the only thing you can't do is distribute the raw character and animation files" ([Adobe FAQ](https://helpx.adobe.com/ca/creative-cloud/faq/mixamo-faq.html), [Adobe community FAQ](https://community.adobe.com/questions-696/mixamo-faq-licensing-royalties-ownership-eula-and-tos-589400)) | **Avoid.** The Kinetry repo is public, so committing the clips, even converted, risks counting as distribution. It also needs an Adobe account. |
| **AMASS** | non-commercial research only; no training ([licence](https://amass.is.tue.mpg.de/license.html)) | No |
| **Fit3D** (fitness-specific) | "any use for commercial purposes is prohibited" ([licence](https://fit3d.imar.ro/legal)) | No |
| **Bandai Namco Research Motion** | CC BY-NC 4.0 ([README](https://github.com/BandaiNamcoResearchInc/Bandai-Namco-Research-Motiondataset/blob/master/README.md)) | No |

3. **Skinned avatar vs stick figure:**
   - A stick figure matches today's skeleton overlay and PoseGlyph look, is honest about the data, and is cheap.
   - An avatar looks nicer but needs a rigged mesh, for example Quaternius Universal Base Characters: CC0, glTF, humanoid rig, about 13k triangles ([Quaternius](https://quaternius.com/packs/universalbasecharacters.html)).
   - The avatar also needs **retargeting from 23 positions to joint rotations**. Forearm, spine and neck twist aren't in the data, so the mesh will twist wrongly.
   - It also needs a 3D engine (below). **Stick figure first.** A "mannequin" look (tapered limbs, shaded joints, a ground shadow) gets most of the visual appeal.

---

## 3. Rendering options on Android

Measured from Maven Central artifacts (download size = gzip of the arm64 `.so`, install size = the raw `.so`):

| Option | Licence | APK delta (arm64) | Low-end performance | Fit |
|---|---|---|---|---|
| **Compose Canvas + own 4×4 projection** | ours | ~0 deps; ~30–60 KB code after R8 | 23 points and ~20 bones per frame is trivial, 60 fps on a 2 GB phone; reuses the replay `withFrameNanos` loop | **Recommended.** Painter's sort of bones by depth, width and shade by depth, floor grid, shadow ellipse. Works in Roborazzi screenshot tests and TalkBack like the current replay. |
| OpenGL ES directly (GLSurfaceView) | n/a | ~0 | fastest, real depth buffer | Only if Canvas ever falls short. More code, harder to screenshot-test. Not needed for a stick figure. |
| **Filament** (`filament-android` 1.82.0) | Apache 2.0 | **+1.2 MB download / +2.9 MB install**; with `gltfio` for an avatar **+2.9 MB / +6.1 MB** | good PBR engine; needs OpenGL ES 3.0+ or Vulkan ([Filament](https://google.github.io/filament/dup/intro.html)); materials built with `matc` at build time | Only for a skinned avatar, as an **on-demand dynamic feature module** so the base APK doesn't grow. |
| **SceneView** | Apache 2.0, Compose `SceneView{}` composable, built on Filament ([GitHub](https://github.com/sceneview/sceneview)) | about the same as Filament + gltfio, ~3 MB download | same as Filament | Convenient, but the current release asks for compileSdk 37, AGP 9.4 and Kotlin 2.4. The repo is on compileSdk 36, AGP 8.13 and Kotlin 2.2.20, so adopting it means a toolchain bump. Avoid the AR variant (ARCore). |
| Lottie (6.7.1) | Apache 2.0 | ~430 KB AAR (JVM only) + a JSON file per exercise | fine | 2.5D, hand-animated per exercise. Can't show the user's own data or rotate freely. No. |
| Rive (11.17.2) | MIT runtime | **+3.0 MB download / +7.8 MB install** (native + libc++) | fine | Same limits as Lottie and heavier. No. |

---

## 4. UX

- **Entry point:** a "3D" toggle on the motion replay screen, shown only for replays that contain world data. Default camera = the filmed view (`header.view`).
- **Gestures:**
  - one-finger drag orbits (yaw clamped to 360°, pitch to −10…+80°);
  - pinch zooms;
  - double-tap resets;
  - the playhead and scrubber keep working while rotated.
- **Camera presets:** Front · Side · Top · Filmed. These are 48dp chips with text, not just icons.
  - Top view is good for knee tracking and stance width, but it is depth-heavy, so label it "estimate".
- **Honesty cue:** when the orbit is more than ~45° from the filmed view, show a quiet caption: "Depth is estimated from one camera". Optionally reduce the figure's opacity. No numbers in degrees for the depth axis.
- **Compare with the demo:**
  - ghost the reference figure, a different line style and not just a different colour;
  - align at the hip centre, scale to the user's height, time-align per rep using the rep start/bottom/end times `.krec` already records;
  - "side by side" or "overlay" switch.
  - Copy must stay at "compare your form with the demo", with no medical or injury claims. Keep the app's existing safety note.
- **Accessibility:**
  - TalkBack: rotation is also reachable through custom actions (Rotate left/right 45°, View: front/side/top) and announces the current view;
  - the existing reps list and rep jumps still work;
  - "Reduce motion": no auto-spin, no animated preset transitions;
  - contrast and line width as in today's replay plate (design.md "Motion replay"); works at 1.6× text;
  - colour is never the only cue (near limb solid, far limb dashed, as well as shaded).
- **Performance:** the 3D view stays opt-in, and turning off motion replay turns off world capture too.

---

## 5. Effort and APK size

| Milestone | Work | Effort | APK delta |
|---|---|---|---|
| M0 | Read `worldLandmarks()` in `PoseEngine`; optional `world` on `PoseFrame`; no UI | 0.5 day | 0 |
| M1 | `.krec` WORLD record (mm or 5 mm deltas), reader and encoder, fuzz/codec tests, budget test → ~150 KB/min, privacy copy ("about 110 KB a minute") | 2–3 days | ~5 KB |
| M2 | Canvas 3D viewer: projection, orbit and presets, depth sort, floor and shadow, zero-phase smoothing + bone-length lock, TalkBack actions, Roborazzi screenshots | 3–4 days | ~30–60 KB |
| M3 | 3D demos from glyph keyframes (side flexion + front abduction → 3D FK), for the 37 camera-coached moves first; compare overlay with per-rep time alignment | 3–4 days | ~20–50 KB data |
| M4 (optional) | 5–10 reference clips: CMU (squat, jumping jack, lunge, side twist, yoga) retargeted, or the owner's own recordings; attribution in THIRD_PARTY_LICENSES.md | 3–5 days | ~40 KB per clip (could go in an asset pack) |
| M5 (park) | Skinned avatar: Filament + gltfio in a dynamic feature module, Quaternius CC0 mesh, IK retargeting | 2–3 weeks | +~3 MB download / ~6 MB install on demand (+ ~0.5–1 MB mesh) |

Each milestone goes through the usual critic, UI/UX and test loop. Real-phone checks needed:
- jitter of world z on a low-end phone;
- whether near and far limbs swap in side-view squats;
- 60 fps orbit on a 2 GB device.

---

## 6. Recommendation (smallest valuable version)

**M0 + M1 + M2**: world landmarks saved in replays and a rotatable Canvas stick figure, opening at the filmed view and labelled as estimated depth when turned. About 6–8 days, roughly 50 KB, no new dependency, fully offline, and nothing leaves the phone. Then do **M3** (3D demos from our own glyph data, licence-clean) if users like it. Skip Mixamo, AMASS, Fit3D and Bandai Namco data, and the Rive and Lottie routes. Revisit an avatar only as an on-demand module.

### Sources
- https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/index
- https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/android?authuser=7
- https://ar5iv.labs.arxiv.org/html/2206.11678
- https://mouwrice.github.io/thesis-typst/thesis.pdf
- https://arxiv.org/pdf/2608.24384
- https://groups.google.com/g/mediapipe/c/3Xkewnq4_gU
- https://paperswithcode.com/dataset/cmu-motion-capture
- https://mocap.cs.cmu.edu/resources.php
- https://huggingface.co/datasets/gbionics/cmu-fbx/blob/main/metadata.csv
- https://amass.is.tue.mpg.de/license.html
- https://fit3d.imar.ro/legal
- https://github.com/BandaiNamcoResearchInc/Bandai-Namco-Research-Motiondataset/blob/master/README.md
- https://helpx.adobe.com/ca/creative-cloud/faq/mixamo-faq.html
- https://community.adobe.com/questions-696/mixamo-faq-licensing-royalties-ownership-eula-and-tos-589400
- https://quaternius.com/packs/universalbasecharacters.html
- https://google.github.io/filament/dup/intro.html
- https://github.com/sceneview/sceneview
- Maven Central artifacts measured: filament-android 1.82.0, gltfio-android 1.82.0, lottie 6.7.1, rive-android 11.17.2
