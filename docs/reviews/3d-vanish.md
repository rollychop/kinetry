# 3D view: body vanishes after a drag (release-18) — fix on `wip/3d-vanish`

Report (Rohit, real phone, release-18): "I was able drag and hide model this is pushup". Screenshot
(research/3d-ref/bug-pushup-vanished.jpeg): full screen, Push-up, playing, Back preset; no body, only the shadow's
thin edge at the horizon.

## Root cause
The eye went **under the floor**. The orbit pitch floor was a fixed −5°. A lying move's fit (push-up, plank, knee
push-up, high plank) is low (cylinder centre 0.2-0.4 m) and wide (0.8-0.95 m), so it is framed from 4-8 m; at −5°
the eye sank `d·sin 5°` = 0.35-0.75 m, i.e. **6-55 cm below the floor** (measured with the real fits of both bodies,
full-screen insets: push-up 1x −6 / −8 cm, 0.6x −34 / −36 cm; forearm plank 1x −23 / −25 cm). The floor quad is drawn
opaque with depth test + depth write, no culling, before the body; from under it, every ray to the body crosses the
floor and the body fails the depth test. The shadow sits on the floor plane, so only its edge showed at the horizon:
exactly the screenshot. Standing moves never got below +14 cm (centre ≈ 0.86 m), which is why squats were fine.

Found on the way (same "out of frame" family):
- The −/+ zoom buttons (and TalkBack zoom) zoomed toward NDC (0, 0) of the *whole* view; full screen frames the body
  in the band between the bars, whose centre is higher, so each tap walked the target down toward the feet/floor
  (big text: 73 % of the half-band below the middle).
- At 3x with the home target, the fit's middle can be air: lunge (start) and front raise from the side, portrait:
  0 % of the body in frame.
- NaN/inf input (a bad velocity sample) stuck in yaw/pitch/zoom and survived Reset (wrap180(NaN) = NaN).

## Fix (minimal, camera + one renderer step)
- `OrbitCamera.floorPitch()` / `keepAboveFloor()`: the lowest pitch at which the eye is `EYE_FLOOR_CLEAR` = 10 cm
  above the floor for the current fit, zoom, target, yaw and insets (first safe whole degree up from −5°, then a
  12-step bisection; allocation-free). Applied in `drag`, every `step` (glides, fling), `zoomAt`/`setZoom`, `goTo`
  (presets, reset, turns) and `setFit` (the renderer's `aim()` sets the fit every frame right before the
  view-projection, so the drawn view is always safe whatever the order). Standing moves keep −5° (unchanged views,
  goldens untouched: no golden uses a pitch under 6°). 10 cm also keeps the near plane (0.1 m) from cutting the floor
  at the bottom edge under big-text insets.
- NaN guards: `drag`, `fling`, `zoomAt`, `setZoom`, `goTo`, target goals drop non-finite input; `reset` restores any
  non-finite yaw/pitch/zoom/offset/velocity, so Reset always brings the body back.
- `zoomBy` (buttons, TalkBack) zooms about the free band's centre; `ViewerController.zoom` uses it
  (`qZoomY = NaN` marks a button zoom). Pinch is unchanged (point under the fingers).
- `HumanRenderer.aim`: above 1x (zoom and its goal), no follow, no pick pending, if no pose joint projects inside
  the band, the target moves to the joint nearest the current target (a jump when the camera is still, else a glide).

## Tests
- `CameraFloorTest` (pure, 7 tests): every preset dragged −500° in one swipe and frame by frame, 4 view shapes
  (inline 4:3, full screen, full screen big text, landscape), 0.6-3x, push-up / plank / knee push-up / squat fits:
  eye ≥ 10 cm, whole clip cylinder in the band at ≤ 1x; standing fits still reach −5°; floor pitch is the lowest safe
  one (half a degree lower is under, every pitch above is safe); pinch-out and zoom glide at the floor; standing →
  lying fit switch; 3,000-step fuzz per view (drags, flings, NaN/inf, presets, fits, targets) then Reset frames the
  whole clip; buttons and controller zoom keep the target at the framed middle.
- `VanishSweepTest` (packs, through `HumanRenderer.aim` on FakeGles, LOD1): all 18 clips (17 exercises + box squat)
  × both bodies × 3 clip times × 3 views × 5 presets × 3 zooms × 4 gestures (swipe down, slow drag + turn, fling at
  the bottom, ± zoom glide) = 19,440 views: eye finite and ≥ 10 cm, ≥ 99.9 % of posed vertices in frame at ≤ 1x,
  ≥ 0.3 % above 1x; Reset glides home (target 0, 1x) with the whole body in frame.
- Mutation checks: the old camera fails 5 of 6 floor tests (eye −5 cm at FRONT 0.6x inline, −21 cm after a fit
  switch, NaN eye); without the joint step the sweep fails (0.28 % in frame at 3x).
- render-test `vanish` block (CI, Mesa): 7 moves (4 lying, squat, lunge, front raise) × both bodies × full screen
  normal + big text × Front/Angle/Side/Back dragged to the floor × 0.6/1/3x (button zoom): fails if under 0.1 % of
  pixels are body; least share in the report; frames in `ci-render-<branch>/vanish/`.
- Core 1333/0 (1 old skip) with packs.
- CI (d52297d6): 3D render goldens green: 63 goldens identical (no golden changes), vanish check least body share
  0.469 % (f plank, big text, Back, 0.6x; threshold 0.1 %). First run (5efd58d6) failed 4 vanish views by the old
  colour-only body metric: 3x close-ups of dark clothes have no colour; the check now also counts pixels darker or
  lighter than any dark-look studio pixel (`bodyFractionDark`). Screens: screens/3d-vanish/ (Back views of push-up,
  plank, squat at 0.6/1/3x both bodies; front raise 3x; sheet-before-after.jpg with the phone screenshot).

## Not changed / notes
- No golden or poster change (render CI: 63/63 identical).
- Seen, not changed: a lying move from Front/Back at 0.6-1x is small in portrait (the fit cylinder is yaw-invariant,
  sized for its long side view); a framing follow-up, not a vanish.
- A lying move's lowest pitch is now about −3° to −1° at 0.6-1x (was −5°, under the floor); the presets (6° and up)
  and every standing move's views are as before.

## Recheck 1 (independent, code + visual) — PASS
Checked `origin/wip/3d-vanish` e7aef1b8 (code d52297d6) against main 399e0d81 (branch is on main; nothing to merge).
- **Root cause confirmed.** Old `drag` clamped pitch at a fixed −5° with no floor check; with the floor drawn opaque
  with depth before the body, an eye under y = 0 hides the body and leaves only the shadow edge at the horizon (matches
  Rohit's screenshot). Mutation (`keepAboveFloor` made a no-op): the sweep fails on `f push_up`, inline, Front, 0.6x,
  eye y −0.044 at pitch −5°; CameraFloorTest fails 4/7 (eye −0.051 Front 0.6x; −0.212 after a standing → lying fit
  switch; 0.002 under fuzz; pinch-out 0.091). So the tests really fail on the old camera.
- **Fix.** `keepAboveFloor` is called in `drag`, `step` (glides + fling), `zoomAt`/`zoomBy`/`setZoom`, `goTo`
  (presets, reset, turns) and both `setFit`s (the renderer's `aim` sets the fit each frame before the view-projection,
  so the drawn view is always clamped). Pitch velocity and goal clamped too, so a glide can't pull it back under.
  `floorPitch` scans whole degrees then bisects (handles a non-monotonic eye height), returns `MAX_PITCH` if nothing
  is safe; no allocations. Standing moves still reach −5° (test). NaN: drag/fling/zoomAt/setZoom/goTo/targetGoal drop
  it; `reset` repairs yaw/pitch/zoom/offsets/velocities. Zoom buttons + TalkBack go through `zoomBy` about the band
  centre (`qZoomY = NaN` marker; both fields are set on every queue call, so no stale marker). Mutation (`zoomBy` back
  to (0, 0)): button test fails (target y −0.278). Joint step in `HumanRenderer.aim` only above 1x with the zoom goal
  above 1x, no follow, no pick; preallocated buffers. Mutation (step off): the sweep fails.
- **Drag direction unchanged:** yaw path untouched (`drag` only adds finite checks); DragDirectionTest 5/5.
- **Tests (local, fresh packs fetched + SHA-checked, `KINETRY_H3D_REQUIRED=1`, cleanTest):** core 1333 / 0 failures
  / 1 old skip (GlyphSheetTest); CameraFloorTest 7/7, VanishSweepTest 1/1 (23 s, really ran on packs). CI on d52297d6:
  Debug build + 3D render goldens green (goldens 63/63 identical, vanish check least body 0.469 %).
- **Visual:** screens/3d-vanish: push-up and plank, Back, 0.6/1/3x, both bodies: body always on screen above the
  floor with its shadow; squat unchanged; front raise 3x Back frames the thighs (body in frame, not a vanish).
- Nits (non-blocking, TODO): (n1) the comment above the joint step in `HumanRenderer.aim` ends mid-sentence ("else a
  glide with the zoom's own"); (n2) `targetGoal` guards NaN but not ±inf (only finite joints/hits reach it today);
  (n3) front raise 3x from Back looks at the thighs (nearest joint to the fit centre), a face/hands pick might read
  better; (n4) lying moves small from Front/Back at 0.6-1x in portrait (already noted).
Verdict: **PASS**, merge to main.
