# 3D human M2: renderer and 360° viewer, squat family (implementer report)

Date: 2026-12-29. Branch `wip/3d-viewer` (rollychop/kinetry), from `wip/3d-human` 9b397db5 (M1), with
`origin/wip/3d-human` merged in (pack v2 pipeline work, no app or manifest change yet). Plan:
reviews/3d-human-critique.md (R8, R10, R11, R17, M2, Plan v2: lighting from the probe, zoom to 3×, no audio).
First user-visible 3D. No sound anywhere in the view.

## What's in

**Renderer, pure Kotlin in `:core` (`core/render3d/`)**, so the phone and the llvmpipe goldens run the same code
and the same GLSL (R11b):

| File | What |
|---|---|
| `Gles.kt` | The thin GLES 3.0 interface (≈70 calls) + enums; buffer positions go through `java.nio.Buffer` (Java 9 covariant overrides aren't on every Android release). |
| `Shaders.kt` | 5 programs, GLSL ES 3.00, in the APK (never in packs): backdrop, floor, body, planar shadow mask, separable blur. Linear lighting, Khronos PBR Neutral tone map, sRGB encoded in the shader (no EGL colour-space dependency). No `discard`. |
| `HumanRenderer.kt` | Studio: seamless cyclorama (the floor takes the backdrop's own colour per pixel, so no horizon line), soft planar shadow (body projected along the key light into a 256² R8 mask, `GL_MAX` blend, darker for low parts, 2 × separable 9-tap blur, faded at its edges), contact shading blobs under ankles/toes (and wrists near the floor), body lit by the pinned probe: L2 SH diffuse (27 floats) + GGX-prefiltered RGB9E5 cube (6 levels) with Karis' analytic split-sum, horizon occlusion. ETC2 albedo uploaded as `COMPRESSED_SRGB8_ETC2` (hardware sRGB decode), full mip chain. Winding from the mesh's signed volume. A camera-only frame re-draws without re-posing, re-uploading or re-shadowing. |
| `PosedBody.kt` | **CPU skinning per the M1 carry**: Motion3d → BodyDeformer (LBS + correctives + contact = `runtime.py` to 0.0001 mm) → floats. Normals: posed area-weighted geometric normal, welded across UV seams, plus the pack normal's rest detail turned by the vertex's LBS rotation (the pack normals carry the full-resolution detail; correctives and contact change the geometry, so their shading follows). Auto-fit bounds (sphere + upright cylinder) over 24 samples of the clip. |
| `OrbitCamera.kt` | Yaw unlimited with fling inertia (τ 0.45 s), pitch −5…85°, zoom 0.6–3× of the fit distance, never inside the clip's bounding sphere; presets Front · ¾ · Side · Back · Top taking the short way; reset; glides (or jumps with Reduce motion). **Framing**: the clip's upright cylinder must project inside the view at the current pitch (rim sampling), so the size never changes as you turn round (yaw-invariant) and a standing body fills ~90 % of the height. |
| `ViewerController.kt` | Thread-safe input queue (UI) → one `frame(vsyncNanos)` per vsync (GL thread): time from the vsync stamp, ½× speed, play/pause, frame cap with 2 ms slack (60 fps on 120 Hz screens = every other vsync), draws only when something changed and then stops asking for vsyncs. `FramePolicy`: 30 fps on the low tier, Battery saver or thermal ≥ MODERATE; at SEVERE the motion holds still (touch still turns it). `RenderTier`: HIGH = LOD0, 4× MSAA, 60 fps; LOW = LOD1, 2× MSAA, 30 fps; Auto = LOW under 3 GB or on a low-RAM device. Reduce motion: starts paused at the bottom of the move. |

**App side, new module `:feature:human3d`:**

- `GlRenderThread`: one HandlerThread + EGL14 context per surface; config tries the tier's samples, then 2, then 0,
  depth 24 then 16, never crashes; Choreographer on the GL thread; swap interval 1; a GL-error **watchdog** every 30
  frames; any EGL/GL/shader failure ends the thread and the screen falls back to the drawing ("The 3D view couldn't
  start on this phone…", once per process). `stop()` waits (≤ 500 ms) for the GL thread to let go of the window, as
  `surfaceDestroyed` requires.
- `Human3dSurface`: inline card on `AndroidEmbeddedExternalSurface` (TextureView, scrolls with the page), full screen
  on `AndroidExternalSurface` (SurfaceView), R10. Draws only while active, resumed and on screen; Battery saver and
  thermal listeners set the cap. One controller shared by both views (the camera carries over to full screen and
  back; only one surface draws at a time).
- `Human3dHeader` (detail screen): **Drawing | 3D** switch over the existing glyph tile for the squat family
  (`SquatClips.BY_ARCHETYPE`: Bodyweight squat, Goblet squat, Dumbbell sumo squat, Chair pose). Every other exercise,
  phones without GLES 3 (`reqGlEsVersion`) and builds without pinned packs show only the drawing, unchanged. First 3D
  tap: setup card (body, **Female preselected** per O2; the download's size; Wi-Fi only on; Download / Not now).
  Waiting for Wi-Fi (Use mobile data this time), downloading with bytes and Cancel, failed check / network / space /
  other with Try again. Ready: the 3D view (4:3), controls under it (play/pause, ½×, reset, full screen), "Shown
  without the weight." for goblet and sumo (props come in M3), "Drag sideways to turn. Open full screen to zoom."
- Inline: only horizontal drags turn (with fling), so the page still scrolls (R8). Full screen: drag turns both ways,
  pinch zooms to 3×, double-tap resets, preset chips, play/pause, ½×, reset.
- **TalkBack**: the view reads "3D view of Bodyweight squat, seen from the front-left. Playing." and has actions
  Turn left / Turn right (45°), Show from: Front / ¾ / Side / Back / Top, Pause/Play. ½× is a switch with a state.
  Big text: everything wraps (screenshots at 1.6×). EN + HI strings (77, parity checked).
- `Human3dPacks` + `Human3dWorker`: the manifest the APK carries is **copied at build time** from
  `tools/human3d/human3d-manifest.json` (AGP generated assets), so pins never drift from the pipeline. Download only
  from a tap (WorkManager, unique work, Wi-Fi only → UNMETERED), through `PackDownloader` (URL guard, GitHub hosts
  only, size caps, SHA-256 against the pin, atomic install). The body zip is checked before install: plain entry
  names only, every pinned LOD present with its SHA-256 and readable, albedo readable. It stays a zip; the renderer
  reads LOD + albedo from it and checks the LOD's pin again on every load (2 ms). Only the chosen body is fetched;
  the other downloads on switch. Delete removes everything. Offline after download.
- Settings → **3D view**: body, skin tone (4 swatches, by shader, R6), quality (Auto / High / Battery saver), Wi-Fi
  only, files on the phone with size, Download / Delete, privacy line, credits. Settings → Licences: new "3D view
  (downloaded)" section: GNM Body (Apache 2.0, NOTICE "modified": shape sampled, skin only, decimated, re-rigged,
  correctives baked, G7), MakeHuman skin detail (CC0), Poly Haven studio light (CC0) with their notice files.

## Decisions for the reviewers

1. **CPU skinning, not GPU.** Measured: 0.18 ms per frame (LOD0, 8,726 verts, JVM desktop), 6.6 ms per animated
   frame on the CI runner's llvmpipe including upload and shadow mask. Exact parity with the reference by
   construction (no second skinning path to keep in sync, including the contact step the GPU path would lack).
   Upload: one 210 KB STREAM_DRAW buffer, orphaned each animated frame.
2. **The studio probe downloads with the body pack**, not in APK assets as Plan v2 wrote: same pinned release, 32.9 KB
   more on the first download only, nothing in the APK (R17 budget) and it can never mismatch a pack bump. The view
   can't draw without a body anyway, so nothing is lost.
3. **No hair shader**: v1 packs have no hair cards (M1 report: "only if the M0 review asks"); the painted short-hair
   cap is in the albedo. The skin tone shader finds skin by colour (warm, red over blue, bright) until the pack
   carries a skin mask (v2 task); clothes, hair, brows and lips keep their colours (tone sheet below).
4. **The orbit target stays at the fit centre** (R8 says follow the pelvis horizontally): for in-place moves a
   following target makes the planted feet appear to slide on screen. Follow is for walk/jog later.
5. **Zoom only in full screen**; the inline card keeps pinch for the page. Plan's 3× limit is kept; the camera is
   never inside the clip's bounding sphere, so 3× of a standing fit is about 1.3 m away.
6. **15 % less skin saturation** in the shader: the baked albedo read orange under the probe.
7. **ART has no escape analysis**: `BodyDeformer.addCorrectives` iterated a `List` and `IntArray.withIndex()`; both
   are now index loops (one iterator per frame on JDK 17 CI was enough to fail the zero-allocation test).
   `animatedFramesAllocateNothing`: 0 B over 300 pose + draw frames.
8. `tools/human3d/fetch_test_packs.sh` also fetches the probe (core tests need it).

## Tests

- **Goldens on Mesa llvmpipe** (`.github/workflows/render3d.yml`, `tools/render-test`, LWJGL 3.3.6 EGL + GLES, test
  tool only): 27 goldens committed in `tools/render-test/goldens` (5 views × squat top/bottom × both bodies, dark look ×
  2, 4 skin tones, low tier LOD1 2× MSAA); compare ≤ 0.5 % of pixels over 8/255: runs bit-identical so far
  (0.000 %, max 0). Every frame must be drawn (body pixels ≥ 1 %), GL errors checked. Output branch
  `ci-render-<branch>`: goldens, review renders 800×600 (both bodies, 5 views × top/mid/bottom, zoom 3×, every
  squat-family clip), posters, **orbit.mp4 + orbit.gif** (one full turn in 6 s, squat playing in real time, 540×720).
  Runner: "EGL 1.5, llvmpipe (LLVM 20.1.2), OpenGL ES 3.2 Mesa 25.2.8".
- Core (`render3d`, JVM): KTX/probe parsing and fuzzing (cut, bent fields, trailing bytes), posed body = reference
  deformation (float upload ≤ 1 µm), unit normals, rest normals = pack normals, UV-seam twins shade alike, clip
  bounds hold every vertex of 40 off-sample frames (sphere and cylinder), renderer passes through a fake GL (5 shadow
  passes + 3 draw passes, camera-only frames upload nothing, GL error surfaces, shader compile error carries its log),
  zero allocation per frame, shaders GLSL ES 3.00 with the uniforms the renderer sets; camera limits, never inside the
  sphere, cylinder fit yaw-invariant and filling the frame, presets short way, fling settles, 60/120 Hz pacing,
  30 fps cap, idle stops ticking and an input wakes it, ½× speed, Reduce motion still at the bottom, heat and
  Battery saver policy, tiers.
- Feature (Robolectric): tile states (first open with Female preselected and the size, unavailable, waiting,
  downloading, failed, ready, switching to an undownloaded body asks again), squat family only, error mapping;
  bundled manifest pins GitHub release files only; **no network before a tap** (fake fetcher, 0 requests); worker
  installs body + light, only the chosen body, the light not twice, offline load of LOD0 and LOD1, Delete; a pin
  mismatch is never kept; a cut download isn't installed and the next try finishes; a zip with `../` or no LOD fails;
  header UI: drawing only without GLES 3, first open asks and downloads only on tap with Female, Not now remembers,
  progress Cancel, ready view has the description and Turn/Pause actions, ½× and full screen open.
- Roborazzi (`ScreenshotsTest3d*`, the view shows the llvmpipe poster, R11c): 80–89 × light, dark, 1.6× text and
  Hindi.
- Final CI on 889489f7 (after merging origin/wip/3d-human): Debug build green (all unit tests, release APK/AAB, size
  gate, manifest network checks, screenshots), 3D render goldens green (27/27 at 0.000 %), 3D human bodies green.

## Size (R17: M1 + M2 ≤ 200 KB)

Size gate on 3a0619d8 (M1 + M2): **APK +189,602 B, AAB +175,981 B over release-16** (main has neither). After merging
the latest wip/3d-human (889489f7, adds the walk/jog gait JSON as `:core` resources): **APK +207,521 B, AAB +195,143 B**:
the AAB (what Play serves) is inside 200 KB, the universal APK 7.5 KB over the 200 KB target (well inside the 600 KB
gate). Total vs release-6: APK +2,537,013 B, AAB +2,624,763 B of the 3 MB cap (≈ 375 KB left on the AAB).

## Look (from the goldens job; screens/3d-viewer/)

Clearly human, both bodies; feet planted with a soft shadow and contact under them; the loop is smooth in the orbit
video; tones change skin only. Pack-side items seen (v2 on `wip/3d-human` already targets them): a bulge at the front
of the shoulder with the arms forward at ~140° (shoulder RBF), a hairline crack at the armpit in 3× views, no eyes or
brows yet. Goblet and sumo show empty hands at the chest (M3 props).

## Not done / next

- R11d emulator smoke (swiftshader, manual dispatch): not built.
- Glyph auto path for non-hero archetypes: not switched on (only the 4 hero clips; the 13 auto-passing archetypes
  wait for the M3 per-exercise QA grid).
- Real-phone 74–77 and 81–83 added to docs/real-phone-tests.md (78/79 stay with M4).
- When packs v2 publish (kmesh v3), the copied manifest follows automatically; KMesh/Human3dManifest readers are the
  pack agent's change; the goldens and posters then need a refresh (`render3d.yml` → Run workflow with
  write_goldens, copy `goldens-new/` after a look).

## How to run

Core: `/opt/gradle/bin/gradle --no-daemon -q -p tools/core-test test` (packs: `bash tools/human3d/fetch_test_packs.sh
build/h3d-test`). Goldens: push to a `wip/` branch touching render3d or `tools/render-test`, or run "3D render
goldens"; output on `ci-render-<branch>`.

## v2 packs in the viewer (2026-12-29)

Branch `wip/3d-viewer`: `origin/wip/3d-human` merged (c33b6f4c: human3d-v2 pins 612eeb84, KMesh v3, two-pass
contact in BodyDeformer, Human3dManifest v2), then:

- **Parts drawn** (c1d57105): eyes and hair `.kmesh` are rigid on the head bone (checked: same skeleton, every vertex
  weight 1 on one bone, else RenderException). Static VBOs in bind space; each frame only the head's skinning matrix
  goes in as `uModel` (nothing uploaded). Eyes: opaque, back-face culled (winding from signed volume), roughness 0.12,
  diffuse ×0.85. Hair: two-sided, roughness 0.7, specular ×0.35; **alpha-to-coverage** under MSAA with sharpened alpha
  (`(a-0.5)/fwidth(a)+0.5`) and mip coverage kept (`a × (1 + 0.25·lod)`); writes depth, so no sorting; window alpha
  untouched (`colorMask` a = false). Without MSAA (EGL fallback) a separate `HAIR_CUT_FS` cuts at 0.5: only that
  program has `discard` (R10 holds for every MSAA path; test checks). Hair also casts into the floor shadow; parts count
  in the framing (sphere + cylinder hold the ponytail; test).
- **Skin tint from the pack's mask** (R11 `skinmask.ktx`): the colour guess is gone. Tone = target / the albedo's own
  skin (`skinSrgb`, F 196/148/120, M 182/134/106), target = Light (sRGB ≈ 225/180/152, the Settings swatch) × the
  tone's multiplier, so a tone looks the same on either body; cloth, hair, brows keep theirs (tones sheet). The 15 %
  skin desaturation stays (skin only).
- **KTX**: R11 EAC, RGBA8 ETC2 EAC and their sRGB twins (hair uploads as SRGB8_ALPHA8_ETC2_EAC, the mask stays linear).
- **App loading** (3d1ac160): `Human3dPacks.load` reads LOD, albedo, mask, eyes, hair and their maps, each checked
  against its pin; `validate` checks every pinned part and map before install (tests: a zip without the hair, or with a
  bent hair map, fails).
- **0 B per frame** kept: `PosedBody.contactPoints` used `withIndex()` (an iterator per frame on ART; the JVM had been
  hiding it), now an index loop; the camera's review-only `focus` uses plain ifs (no boxed Float).
- **Size**: gait JSON moved to `core/src/test/resources` (only tests read it; it goes into the pack download when
  walk/jog plays, M3), and the APK now carries only the manifest keys the app reads (3ceb229f). Size gate on 417f44b9
  (before the manifest trim): **APK +208,134 B, AAB +192,682 B** over release-16; the trim takes ~3.3 KB more off the
  APK. The AAB (what Play serves) is inside 200 KB; the universal APK stays ~5 KB over (no further cut without
  dropping code). **Decided: the studio probe stays in the body download** (not APK assets).
- **Goldens**: refreshed with write_goldens (run 52531649398), committed 86286253; app screenshot posters refreshed.
- Core tests 1233 / 0 failed locally (new: v2 map formats, parts rigid + in the framing, non-rigid part refused, tone
  equal on both bodies, A2C on only for the hair draw, cut hair without MSAA).

**Look (screens/3d-viewer, re-shot)**: closeups/ (face, ¾ face, hair back/side, knee, shoulder, armpit; camera at the
3× zoom distance aimed at the part, rendered 1600×1200), renders/, orbit.mp4/gif + 12 orbit frames, tones sheet.
Looked at each:
- Good: the female reads female (ponytail cards clean from back and side, no halo or grey layering at this distance);
  the male's short crop is full and sits on the scalp; eyes show iris and catchlight; brows read; tones change skin
  only (Deep reads natural, lips and nails follow); squat shoulders normal with arms forward (no bulge), armpit closed
  at 3× (no crack seen); knee crease clean; hair shadow joins the floor shadow; orbit smooth.
- Pack-side, not the viewer: the female top is a strapless bandeau with a sharp V front and back (v3 racerback straps
  are on wip/3d-human); the male tee's neckline has a jagged notch at the front with a pinkish patch (albedo); faceted
  thigh silhouette on LOD0 at close range; skin smooth up close (no detail normal); Light tone is pale on the female
  (her painted skin is darker than the Light target).
- App: the in-app 3× zoom aims at the clip's centre, so at 3× a standing body shows the midsection, not the face.
  Proposal for the review: let full-screen zoom drift the target toward the upper body (or a two-finger pan).
- **Final CI on 3ceb229f**: Debug build green (unit + Robolectric tests incl. the v2 pack checks, screenshots, size
  gate **APK +204,862 B, AAB +189,408 B** over release-16), 3D render goldens green (27 refreshed), bodies green.
  UI screens 80–89 refreshed into screens/3d-viewer/ui. `human3d-v3` (female straps) not published yet: merge it then.

## v3 packs, normal map, hair, zoom focus (2026-12-29)

Branch `wip/3d-viewer`: `origin/wip/3d-human` merged (43aa38d7: human3d-v3 pins caf2ffbb, Human3dManifest VERSION 3),
then (7a608a29 … 67ef78e5):

- **Normal map** (`normal.ktx`, v3): drawn on the high tier only. The loader reads it for LOD0 when the pack pins
  it; LOD1 (low tier) and v2 packs pass none, and the skin then uses `BODY_FS` without any map code (no cost).
  Uploaded as `COMPRESSED_RGB8_ETC2` (linear, never the sRGB twin; any other format is a RenderException). Tangent
  frame per pixel from the screen derivatives of the position and the pack's own (u, v): T along +u made normal to
  N, B = N × T on +v's side (green = +v, as baked), strength 1. Texels far from the map's small tilts (z < 0.6 or a
  short vector, i.e. a gutter blended in at an island edge) fade to flat.
- **Hair plates**: own vertex shader (`HAIR_VS`) gives each card a direction out from the head's centre (bind space:
  2 cm above, 8.5 cm behind the eyes' centroid; hair box middle without eyes). The fragment shader lights both sides
  of a card like the side facing out and bends the flat card normal 55 % toward that round direction, so
  neighbouring cards no longer light as separate plates; roughness 0.78 (was 0.7), specular ×0.22 (was 0.35), and
  the grazing Fresnel rim fades (`smoothstep(0, 0.45, n·v)`). Alpha-to-coverage under MSAA as before; cut at 0.5
  only without MSAA.
- **Body two-sided**: the deep squat folds a few groin triangles inside out on the v3 female LOD0 (its crotch is now
  full resolution); culled, they opened backdrop-coloured slits along the inner-thigh crease at 2.5× (sampled
  215/216/219 = backdrop). The body now draws without culling (back faces' normals turned); slits gone (0 backdrop
  pixels in the knee close-up). Eyes keep culling.
- **Zoom focus** (`OrbitCamera`): the camera looks at a target that may sit off the fit centre (kept inside the
  clip's cylinder). Pinch zooms toward the fingers' centroid (the point under them stays put: test, ±0.02 NDC over
  8 steps); zooming out pulls the target home, the fit centre again at 1×. **3× frames a face**: above 1× the
  distance glides log-linearly from the fit distance to the nearer of fit/3 and the distance where the view is
  0.4 m tall (head and neck), so portrait full screen frames the face too (test: top of head, chin and both cheeks
  in view at aspect 0.46, 4:3 and 2:1, face > 45 % of the height). **Double-tap on the body**: a ray through the
  tap hits the posed body (Möller–Trumbore over LOD0's triangles, once per tap, on the GL thread at the next draw);
  the focus turns round the part's middle (the tapped skin point pulled 80 % onto the nearest skeleton segment; on
  the head, the head's centre) and follows it while the move plays; 3× on the head, 2.5× on other parts. A second
  double-tap on the part in focus, or one off the body, glides back to the default view; Reset does the same.
  Glides are a critically damped spring (ω 12/s: no overshoot, smooth start, settle ≈ 0.85 s; first frame ≈ 2 ×/s
  instead of the old exponential's ≈ 15). Reduce motion jumps. The camera never enters the body: it stays 0.15 m
  outside the clip's cylinder or above its top (4,000 random views tested); the old sphere floor is gone (it kept
  3× too far for a face). TalkBack gets Zoom in / Zoom out actions (EN/HI); hint text updated (EN/HI).
- **0 B per frame** kept, measured while the camera follows a part through the goblet squat (the alloc test's
  warm-up is 1,000 frames: with 200, JIT compilation of new code left 100–400 B of noise in the window).
- **Render test**: close-ups now go through the app's own 3× path (`setZoom(3)` + `setTarget`, no review-only
  `focus`); new portrait shots: 3× face, double-tap on the face, double-tap on the knee at the squat's bottom
  (driven through `ViewerController` until it settles: 51 / 50 frames); a second orbit close up (double-tap on the
  face, then a full turn while the squat plays: `orbit-close.mp4/gif`).

**Tests**: core 1242 / 0 failed locally (new: pinch keeps the point, zoom out comes home, 3× frames a face,
cylinder floor, spring glide, double-tap queue, normal map tier/format, hair centre, double-tap face → follow → back
→ off-body reset → knee 2.5× at the knee's middle, raycast nearest side).
**Goldens** refreshed with write_goldens (run 52579843191), committed d13fee99; push run on d13fee99 green (27/27);
posters refreshed (67ef78e5). **CI on 67ef78e5**: Debug build green (unit + Robolectric + screenshots + size gate);
3D render goldens green. Two earlier Debug runs failed only in `:core:update` PlayAppUpdater tests (5 s awaitUi
timeouts; same flake on wip/3d-human at 15:58) and passed on rerun / the next push.
**Size gate on 67ef78e5**: APK +222,406 B, AAB +197,680 B over release-16 (AAB inside 200 KB; APK 22 KB over the
200 KB target, inside the 600 KB gate). Total vs release-6: APK +2,551,898, AAB +2,627,300 (≈ 373 KB left).

**Look (screens/3d-viewer, cleared and re-shot)**: closeups/ (16 close-ups through the app's 3× path + 3 portrait
zoom-focus shots), renders/, orbit.mp4/gif + 12 frames, orbit-close.mp4/gif + 12 frames, sheets (face-hair,
knee-shoulder, zoom-focus, orbit, orbit-close, tones-dark), ui/ 80–89 + 16 from ci-screens (67ef78e5).
Looked at each:
- Good: the racerback top reads from every side, straps hold in the squat; hair reads as hair from back, side and
  3/4 with no plates or dark card edges; a double-tap on the face frames it in portrait and the camera stays on
  the head through the whole squat and a full turn; the knee double-tap shows thigh, knee and shin; glides smooth;
  hint fits on 3 lines in Hindi and at 1.6× text.
- Normal map: subtle, as the pack says (mean tilt 1°): skin and knit a touch less plastic up close; no seams seen.
- Pack-side, not the viewer: male tee neckline still jagged (front notch with a pinkish patch, and a step at the back
  right) in the viewer's close-ups; upper arms/shoulders look puffy from behind with the arms forward at the squat's
  bottom (both bodies, "back" close-ups); female lips a flat pink patch with a hard edge; faceted LOD0 thigh
  silhouette close up; the groin folds inside out at the squat's bottom (now hidden by two-sided drawing).
- App, left: a tap on the ponytail cards misses the body (hits only the body mesh) and resets; double-tap zoom is
  full screen only (the inline card keeps drag to turn; TalkBack can zoom in both).

## v4 integration (wip/3d-viewer, Dec 30)

- **Merge**: origin/wip/3d-human (f7b02572, human3d-v4 pins 4f89090d, kmesh unchanged v3, manifest
  `human3dVersion` 4) merged as b7ba5bca (docs/HANDOFF.md conflict only). The viewer, render test and APK manifest
  take their pins from tools/human3d/human3d-manifest.json, so the switch to v4 needed no code; Licences/BuildConfig
  read `human3d-v4`. ManifestEdgeTest (from the tests branch) refused version 4: now refuses `VERSION + 1`.
- **ao.ktx** (R11 EAC 512, linear): ambient (diffuse and spec) × ao, key and fill × mix(1, ao, 0.5) as the pack
  notes say (was 0.6), on every tier (c43dd688).
- **Deep tone check**: reads as deep brown with form under the key light and AO (lit cheek sRGB ≈ 86/48/29, p5–p95
  luma 42–67; Light 200/162/138). No exposure change. Found and fixed an app-side bug that the dark tone showed:
  a **pale ring along every skin-mask edge** (brows, hairline, straps, band, waistband; the mask is half the
  albedo's size and soft, so painted-skin texels at its edge kept part of the light painted colour). Now a texel
  next to the skin with the painted skin's hue and lightness counts as skin, a part-skin texel recolours only its
  skin part (capped by what the texel holds), and an edge texel is never lighter than the plain scale (473c6bca,
  5b27bf6f; new uniform `uSkinPaint`; checked first on the v4 albedo/mask PNGs in numpy, then in the CI renders).
- **Goldens**: write_goldens run 52639904709 on 5b27bf6, committed 9de16684; push run on 5f34cffc green, 27/27 at
  0.000 % difference. Posters refreshed (5f34cffc). Render review adds Deep close-ups (face 3/4, shoulder, back at
  the squat bottom) and Deep full views (3/4 and back at the bottom).
- **Tests/CI**: core 1295 / 0 failed (1 old skip) locally on the v4 packs; 0 B per frame (alloc test unchanged and
  passing; the tone change is shader + one uniform set per draw). CI on 5f34cffc: Debug build green (unit +
  Robolectric + screenshots + size gate), 3D render goldens green, 3D human bodies green.
- **Size gate on 5f34cffc**: APK 91,991,602 B, +241,010 B; AAB 49,884,476 B, +226,836 B over release-16 (e75d5f03:
  +240,918 / +225,868; the v4 manifest adds ~0.1–1 KB). S11 (200 KB target) still the owner's call.
- **Screens** (screens/3d-viewer cleared and re-shot from ci-render 5f34cff and ci-screens 5f34cff): closeups/ (25,
  incl. `-deep`), renders/ (45 incl. back at the squat bottom, Deep 3/4 and back, posters), orbit + orbit-close
  mp4/gif + 12 frames each, sheets (views, face-hair, knee-shoulder-back, back-squat-bottom, deep-tone, zoom-focus,
  orbit, orbit-close), ui/ 80–89 + 16.
- **Looked at each**: v4 faces better (lips at the slit, warmer eyes, softer hairline); male tee neckline smooth
  front and back; AO darkens armpits, under the chin, ears and hair line without dirtying open skin; LOD0 outlines
  rounder; double-tap face/knee settle in 51/50 frames and follow; orbit smooth, no popping. Pack-side, left:
  ETC2 blocks along garment edges on the skin side (yellow/purple/dark-red specks at the female waistband and band
  bottom, male shorts hem; at 3×, stronger on dark tones; TODO v5), deltoids still faceted/puffy from behind at the
  squat bottom, female hair cards' hard dark front edge, grey env sheen on the shoulder tops reads stronger on
  Deep (physically from the bright studio top; left as is).
