# 3D human M2: UI/UX and 3D look critique

Branch `wip/3d-viewer` at 36bfa504 (human3d-v3 packs). Critic: fresh agent, Dec 29.

What I looked at: everything in `screens/3d-viewer/` (renders/, closeups/, zoom-focus, tones, orbit + orbit-close frames and sheets, ui/ 16 and 80–89 in light, dark, big text and Hindi), `screens/3d/look-gnm-{f,m}.jpg`, and Rohit's reference stills in `research/3d-ref/` (used for the quality bar only, not the look). I pulled 16 stills from `orbit.mp4` (frames 60–75, squat bottom) and measured frame-to-frame change over all 180 frames. I also read `docs/design.md`, the human3d strings (EN and HI), `Human3dUi.kt` and the body shader in `Shaders.kt`, read-only.

## Verdict: FAIL

The motion, the 360° turn, the framing, floor contact and the UI flow are good. Movement is smooth: frame-to-frame change across `orbit.mp4` stays between 0.9 and 3.1 (mean 2.0) with no spikes, and the squat bottom frames are continuous. The person does not yet read as a realistic, smooth human from every angle, though. The same assets look clearly better in the pack's own Blender sheet (`look-gnm-m.jpg`, "face close" and "face 3/4") than in the viewer, so the largest gap is the app's shading, not the mesh. Next to the reference the viewer looks like a lit paper doll.

**Must fix before merge:** 1, 2, 3, 12. **Should fix:** 4–9, 13–15. **Nits:** the rest.

## Findings

| # | Sev | What | Image(s) | Fix | Side |
|---|---|---|---|---|---|
| 1 | High | **Flat, washed-out shading.** The body is lit only by SH irradiance and the prefiltered env (`Shaders.kt` surfaceFs). There is no direct key light and no occlusion, so the skin reads near-white peach. The face has no shadow under the nose or brows, in the eye sockets or under the chin, and the arms don't darken the torso. The same assets in Blender under the same HDRI have form. | closeups/closeup-f-face.png, closeup-m-face.png vs look-gnm-m.jpg "face close"; orbit-close-sheet.jpg; renders/f-front-top.png | (a) Add a directional key light along the shadow key (KEY_YAW 30°, el 62°) with a wrapped-diffuse skin term (wrap ≈ 0.3, slight warm terminator). Lower SH ambient so key:fill ≈ 3:1. Try exposure ≈ 0.85. (b) Bake rest-pose AO (face, ears, eye sockets, nostrils, lips line, armpits, groin, between fingers/toes) into a spare channel (mask G or normal.ktx alpha) and multiply it into diffuse and spec. (c) Add a CI tile that puts the viewer render and the Blender sheet tile side by side for face close and squat 3/4, so drift shows. | (a) app, (b) pack + app, (c) CI |
| 2 | High | **Puffy shoulders and upper arms from behind at the squat bottom.** Both bodies balloon into a "T"/bat silhouette above the arms-forward pose. The male tee makes it worse. This is the first thing people see when they turn to the back. | closeups/closeup-m-back.png, closeup-f-back.png, orbit-frames/f075.png, f090.png, renders/f-back-bottom.png, m-back-bottom.png | Add posterior deltoid / scapular protraction volume to the shflex90 and shpush correctives (keys at arms forward 80–100° seen from behind). Add a gate: the shoulder silhouette width from the back at the squat bottom stays ≤ rest width + 8 %. | pack |
| 3 | High | **Male tee neckline is jagged and torn.** At the front it is a ragged V with a notch at the sternum. At the back there is a notch on the right. The front doesn't match the Blender sheet's smooth scoop, so check the shipped `albedo.ktx` itself. | closeups/closeup-m-face.png, closeup-m-face34.png, renders/m-front-top.png, m-front-bottom.png, m-back-top.png | Decode the shipped KTX and crop the neckline against the bake PNG. If the KTX is fine, check UV seam welding in the viewer. Most likely pack: redraw the neckline as a smooth curve measured on the body (as v3 did for the female top), with a 6 mm binding, and dilate the cloth edge across the UV seam. | pack first (confirm app) |
| 4 | Med-High | **Faceted silhouettes close up.** The thigh and knee outline steps in straight segments, and the shoulder outline on the male back is polygonal. At 2–3× zoom this breaks "smooth". | closeups/closeup-f-knee.png, full-f-doubletap-knee (zoom-focus-sheet.jpg), closeup-m-back.png | Decimate LOD0 with silhouette weight. Spend more triangles on thigh, knee, shoulder cap and calf: about 22–24k tris on LOD0 on the high tier, keeping the size cap. GLES 3.0 has no tessellation, so this has to be done in the pack. | pack |
| 5 | Med | **Squat-bottom hip mass.** Glute, hamstring and calf merge into one ball, and the dark groin fold reads as a slit at 2.5× focus. | closeups/closeup-f-knee.png, zoom-focus-sheet.jpg (knee) | Add a hip-flexion 120° key with a hamstring/calf contact shape that flattens the contact. Fill the groin fold (the v3 two-sided draw hides the hole, not the crease). | pack |
| 6 | Med | **Hair: hard, ragged hairline.** The fringe edge is a razor cut with notches. The male hair is a black mottled cap with no strand direction. The female ponytail reads well from the back. | closeups/closeup-m-face.png, closeup-m-face34.png, closeup-m-hair-back.png, closeup-f-face.png | Feather the hairline alpha over 3–5 mm. Paint a scalp-tone underlay (darker skin under the hair) so gaps don't show bright skin. Give the male cards strand direction and a lighter tip colour. On a real phone, check that the alpha-to-coverage MSAA path is the one that runs (llvmpipe shots may hide it). | pack (+ app check) |
| 7 | Med | **Eyes stare.** The sclera is bright blue-grey, with no lid shadow and no wet highlight in the right place, so the eyes read as stuck on. | closeups/closeup-f-face.png, zoom-focus-sheet.jpg | Use a warmer, darker sclera albedo (~0.72 linear, slightly warm). Lower EYE env spec and keep one small key highlight. Lid and socket AO from item 1b. | app + pack |
| 8 | Med | **Lips are a flat salmon rectangle with blurred edges.** They stand out more than in the Blender sheet. | closeups/closeup-f-face.png, full-f-3x-face (zoom-focus-sheet.jpg) | Repaint the lip shape: cupid's bow, a darker line between the lips, lower saturation, and lip colour as a ratio of the skin so it follows the tone. Check tone 3 (Deep) close up. | pack |
| 9 | Low-Med | **Cloth/skin edges stair-step with colour fringe** (pink/blue specks, ETC2 blocks on hard edges) on the straps, the racerback and the waistband at 2–3×. | closeups/closeup-f-back.png, closeup-f-face.png (strap edges) | Soften hard colour edges by 1–2 texels before ETC2, or give the torso region more texels. Keep the edge sharpness in the normal map instead. | pack |
| 10 | Low | **Skin micro-detail reads as stubble/dirt** at 3× (lower back, shoulders, neck). | closeups/closeup-f-back.png, closeup-f-shoulder.png, orbit-close-frames/f075.png | Lower albedo micro-contrast by about half. Let `normal.ktx` carry the pores. | pack |
| 11 | Low | **Lots of empty space above the head at the squat bottom.** The framing holds the standing cylinder for the whole clip. That is right (no zoom pumping), but the camera target sits high. | orbit-frames/f075.png, renders/f-front-bottom.png | Aim the target about 10 % lower than the cylinder centre and keep the head margin. | app |
| 12 | High | **Full screen: the controls cover the body.** Preset chips, the play row and a 3-line hint sit over the legs. At 1.0× they touch the feet and shadow. With big text and in Hindi the chips wrap into two rows and cover everything from the knees down, which defeats the "feet and floor contact" goal the inline view keeps. | ui/86-h3d-full-screen-light.png, -big-text.png, -hindi.png | Fit the camera into the free rect between the top bar and the measured bottom controls (projection offset / viewport inset in OrbitCamera). Put the presets in one scrolling row. Fade the hint after the first gesture, or move it behind a small "?". | app |
| 13 | Med | **"¾" chip.** The label is unclear to most people, the chip is narrower than its neighbours, and TalkBack reads "Show from: three quarters" while the description says "front-left". | ui/86-*, Hindi too | Use a word for the visible label: "Angle" or "¾ view" (HI "तिरछा"). Build the chip description from the facing words ("Show from the front-left"). | app |
| 14 | Med | **GL-failed state still shows 3D selected** while the drawing is on screen. | ui/87-h3d-gl-failed-*.png | Show Drawing selected and 3D disabled, with the message under the switch. Or hide the switch on this phone. | app |
| 15 | Med | **Zoom is pinch-only.** TalkBack has Zoom in/out actions, but one-hand and Switch Access users have no visible zoom. The reference has +/− buttons. | ui/86-* | Add 48dp + / − buttons in full screen, next to Reset. | app |
| 16 | Low | **Screenshots don't match the app.** ScreenshotsTest3d (line 133) passes no `onCheckForm`, so 80–86 lose the Check form button that 16 has. `Fakes.kt` reports 659 kB for both bodies, but the real pins are ~1.2 MB (F) / ~1.0 MB (M) plus the probe. The app itself reads the pins, so this only matters for README/listing shots. | ui/16 vs 80–86, 83, 88 | Pass `onCheckForm = {}`. Fake bytes from the pinned manifest sizes, per body. | test |
| 17 | Low | Waiting for Wi-Fi card doesn't say which body or how big. | ui/82-* | "Female body, 1.2 MB, waits for Wi-Fi." | app |
| 18 | Low | Copy: Settings intro "The 3D person in squat moves." → "The 3D person shows squat moves." HI quality "ऊँची" reads as tall → "बेहतर" (or "हाई"). | ui/88-*, 88-hindi | Strings. | app |
| 19 | Low | Credits name MakeHuman only for "Skin detail", but the eyes, brows and hair cards also come from it (CC0, so this is accuracy, not a licence gap). | strings h3d_credit_skin | "Skin detail, eyes, brows and hair: MakeHuman system assets, CC0." | app |

## What passes

- **Motion:** smooth through the whole orbit, with no pops at the squat turn. The feet stay planted and the soft contact shadow sits under the feet from every angle, including Top.
- **360°:** the turn is consistent. Presets and Reset glide (critically damped). Zoom focus settles in about 50 frames and frames the face and knee well.
- **Skin tones:** all four read as distinct and natural on both backdrops (tones-dark-sheet.jpg). Dark theme backdrop is good.
- **UI flow:** Drawing | 3D switch is clear. The first-open card is calm and honest ("One download, then it works offline"). Female is preselected, Wi-Fi only is on, download is tap-only, there's a Not now, and the failure copy is plain ("didn't pass its safety check, so nothing was kept"). Settings → 3D view is complete (body, tone, quality, Wi-Fi only, Delete, credits).
- **Big text:** cards wrap without clipping. **Hindi:** natural and complete; labels fit at 1.0×.
- **TalkBack:** the view has a description (exercise, side, play state) plus actions to turn, zoom, pick a preset and play/pause. Half speed is a Switch with On/Off. Reduce motion starts paused.
- **Tone:** no claims, no sound, nothing pushy.

## Fix round 1 (Dec 29, app side; fixer)

Pack-side items (2, 3, 4, 5, 6 hair, 8, 9, 10, and 1b's bake) belong to the human3d-v4 work on wip/3d-human; the viewer reads `ao.ktx` as soon as a pack has one (every tier). v4 was not published when this round ended, so the viewer still runs on human3d-v3. Screens re-shot in screens/3d-viewer/ (renders and closeups from ci-render e75d5f03; UI 80–89 from the debug build's screenshots).

| # | Fix | Commit |
|---|---|---|
| 1a | A key light on every surface: the shadow's side, lower for shading (45° to the front-left, 35° up), 4.5× the ambient it leaves (ambient 0.22 of the probe's SH; the SH keeps its own direction), wrapped diffuse on skin (wrap 0.3) with a warm terminator band, Lambert on eyes, a softer wrap on hair; the key's own Blinn-Phong highlight with Fresnel; a cool fill from behind the other side (0.3 of the key) so the back and far side keep form; body exposure 0.82 so the lit side sits below the tone map's shoulder. Face close-up: cheeks now 189–216 sRGB red (were 243–247, clipped). | 23ab37c4, 1ad04e7d, bd957b39 |
| 1b | AO: `HumanRenderer.Assets.ao` (one-channel KTX, linear) multiplies the ambient and env specular, and the key at 60 %; the loader and render-test read `ao.ktx` when the pack lists it; a 1×1 white without one. Bake: pack side (v4). | 23ab37c4, 7a3a32c0 |
| 1c | Not done (CI tile next to the Blender sheet): left for the pack loop, since only the pack job has the sheet. | — |
| 7 | App part: bright sclera texels warmer and darker (× 0.86/0.80/0.74), the room's reflection in the eyes × 0.55, one small key highlight; lid AO comes with 1b. | 23ab37c4 |
| 11 | Not changed (Low): the standing cylinder still frames the whole clip. | — |
| 12 | Full screen frames the body in the band between the top bar and the bottom controls: an off-centre projection from measured insets (`OrbitCamera.insetTop/Bottom`, fit, pinch, pick and the frustum all use the band); presets in one sideways-scrolling row (no wrap with big text or Hindi); the hint fades after the first gesture but keeps its place, so the framing never jumps. Poster for the screenshots framed the same way. | 42e30edf, 7a3a32c0, 3c4be0fe |
| 13 | Chip label "Angle" (HI "तिरछा"); every "Show from" description and TalkBack action uses the facing words ("Show from: the front-left"). | 7a3a32c0 |
| 14 | GL failed: Drawing stays selected and the reason shows right under the drawing ("The 3D view couldn't start on this phone, so the drawing is shown."); a tap on 3D changes nothing. | 7a3a32c0, (round-1 tail) |
| 15 | Full screen: 48dp − and + zoom buttons next to Reset (same step as TalkBack's, 1.5×). | 7a3a32c0 |
| 16 | Screenshot fixtures: `onCheckForm = {}`; sizes from the pinned manifest (body zip + probe). New shots 82b (waiting for a connection) and 84b (files removed, Try again). | 7a3a32c0 |
| 17 | Waiting card: "Female body, 1.2 MB, waits for Wi-Fi." (and connection / free space), Settings too. | 7a3a32c0 |
| 18 | "The 3D person shows squat moves."; HI quality "बेहतर". | 7a3a32c0 |
| 19 | "Skin detail, eyes, brows and hair: MakeHuman system assets, CC0." (EN/HI), Licences row and txt too; GNM named "GNM Body v4". | 7a3a32c0, 44babfda |

## Recheck 1 (Dec 30; fresh critic; `wip/3d-viewer` 3f13a306, human3d-v4 packs with ao.ktx)

Looked at: all of `screens/3d-viewer/` as re-shot (renders incl. back at squat bottom and Deep, closeups incl. -deep, zoom-focus, back-squat-bottom, deep-tone, views, orbit and orbit-close sheets and mp4s, ui 80–89 + 16 in light, dark, big text, Hindi) and `screens/3d/look-gnm-{f,m}.jpg` (v4 tiles). Measured: frame-to-frame change over `orbit.mp4` 1.06–3.22 (mean 2.24), largest step between neighbours 0.22, so no pops; `orbit-close.mp4` ramps smoothly through its eased zoom-in (no single-frame spike). Back silhouette width just below the shoulders (same framing, head width equal): F rest 126 px vs squat bottom 123 px, M 141 vs 134, so the bottom pose is no wider than rest.

### Verdict: PASS (first merge, for Rohit to try)

All four must-fixes are done. The figure reads as a lit, solid person from every preset and through the whole 360° turn, on both bodies and on Deep. The motion is smooth. What is left only shows at 2–3× zoom, so it can go to v5.

| # | Was | Now | Status |
|---|---|---|---|
| 1 | Flat, washed-out shading | Key + wrap + cool fill + AO give form: shading under the jaw, along the nose, neck and torso sides, and the far side of the back. Cheeks no longer clip. Deep reads deep brown with form, and the pale edge ring is gone. Still a little lighter and flatter than the Blender tile at face close (mostly the eye sockets). | Fixed |
| 2 | Puffy shoulders and arms from behind at the squat bottom | No balloon at normal distance (views-sheet, back-squat-bottom-sheet); width ≤ rest (above). Close up from behind, the male tee still shows a trapezius hump with the neck sunk into it, and faceted shoulder caps on both bodies. The Blender v4 tile shows the same shape, so this is in the pack. | Fixed for merge; v5 for the close-up shape |
| 3 | Male tee neckline jagged | Smooth scoop at the front and 3/4, clean back neckline, on Light and Deep. | Fixed |
| 12 | Controls cover the body | The body sits in the band above the controls with the feet and shadow clear, in light, dark, big text and Hindi. The presets are one row (big text scrolls, and the cut "Back" chip shows there is more). The hint keeps its place. | Fixed |
| 4 | Faceted silhouettes | Better at LOD0 22k. Still a few straight segments on the back of the knee and thigh at double-tap knee, and on the shoulder caps from behind. | Improved; v5 |
| 5 | Squat hip mass | The glute and thigh contact is softer; the groin slit no longer reads at focus. | OK |
| 6 | Hair | Female ponytail and side are good. Both bodies still have a hard, slightly notched front hairline at face zoom, and the male cap is still mottled with little strand direction. This is the most visible thing left in the default face close-up. | Open; v5 priority 1 |
| 7 | Eyes stare | Warmer sclera, small highlight, lid shadow. The eyes sit in the face now. | Fixed |
| 8 | Lips | Lip line and shape now. The female lips are still a little pale-salmon at 3×. | OK |
| 9 | ETC2 fringes | Small purple and green specks along the bra's lower edge and the waistband (clearest on Deep, closeup-f-back-deep), and a faint fringe on the strap edges at 3×. | Open; v5 |
| 10 | Skin micro-detail | Reads as skin, not dirt. | Fixed |
| 13–19 | Angle chip, GL failed, zoom buttons, fixtures, waiting card, copy, credits | All as in the Fix round 1 table; checked in ui 80–89. Nit on 14: the 3D segment still looks enabled (not greyed) when the drawing is shown. A tap does nothing, so this is cosmetic. | Fixed |

**v5 follow-ups (pack side, none blocks merge):** (1) feather the front hairline 3–5 mm and give the male cards strand direction; (2) back-of-shoulder shape at the squat bottom: smaller trapezius hump, rounder deltoid caps (pose clavicles); (3) ETC2 specks at garment edges (dilate cloth into skin, or give the torso more texels); (4) silhouette triangles at the back of the knee; (5) grey out the 3D segment in the GL-failed state (app nit). On a real phone, check that the hair alpha-to-coverage path runs.

## Fix round 2 (Dec 30, integrator; 8cb6094e)
- Item 14 nit / v5 follow-up (5): the 3D segment is greyed and not selectable when the 3D view can't start (ui 87). Done.
