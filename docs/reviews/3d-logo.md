# 3D bodies: Kinetry logo on the tops (human3d-v6) — implementer report

Branch `wip/3d-logo` (from main 3c77f625, release-21). Plan: reviews/3d-packs-plan.md "L". Rohit: "Add the logo" (small on
the chest, bigger on the upper back, both bodies). Not merged; needs the review loop (code reviewer + UI/UX critic + tester).

## What was built
- `tools/human3d/logo.py` (new): the app's own launcher mark (`ic_launcher_foreground.xml`: head ring, squatting
  figure, hip-angle arc, ground line) drawn by signed distance, anti-aliased per texel. Printed in the app's dark-theme
  colours: figure ink F1EDE4, arc accent FF6A3D, ground muted ink ADA799; opacity 0.8, knit kept under it. Ground line
  dropped on the two chest prints (under two texels there), printed 2.5 units wide on the back.
- Placement in the rest pose (like every garment rule), baked into the albedo, so the print moves and folds with the
  fabric in every pose. Logo coordinates come from arc length on the body's own surface (depth profiles along a
  horizontal and a vertical line through the print's centre, integrated): no stretch on the curved chest/back. Back
  prints run their x to -x, so they read the right way from behind (never mirrored).
  - Male tee: chest on the wearer's left, 6.5 cm tall (4.5 cm wide), centre 12.5 cm under the neck joint; upper back
    15 cm tall (10.3 cm wide), centre 14 cm under the neck joint (top ~6 cm under the back collar).
  - Female racerback: chest centred between the front scoop and the under-bust band, 5 cm tall (3.4 cm wide); back on
    the panel under the strap junction, 7.8 cm tall (5.4 cm wide), as big as the panel allows.
- `bake.py`: `print_logo()` composites the print on the top and **stops the bake** if any texel within 8 mm of a stroke
  is not open fabric (garment edge, hem, band, band seam, or within binding + 8 mm on the female top). The back prints
  cross the spine UV seam: within 12 texels of a print the gutter is filled by dilation of its own island (not
  push-pull's block averages), and the edge softening no longer treats that island border as a garment edge, so the
  seam doesn't cut or blur the print. Normal map: the print stands 0.12 mm proud and smooth (no knit under it).
  Everything else is byte-identical to v5.
- `ATTRIBUTION-gnm.md`: the print is Kitewise's own mark, not under the Apache licence or any input's licence.
- `tests/test_logo.py` (6): mark equals the XML path data, SVG arc centre, coverage tight to the box, arm points right,
  front reads left-to-right from the front and from behind on the back, arc-length proportions on a curve, margin set.
- Render test: close-ups `logo-chest`, `logo-back` (standing), `logo-chest34`, `logo-back-bottom` (squat bottom),
  `logo-back-deep` (Deep tone).
- App: `Human3dManifest.VERSION = 6`, VERSIONS {1..6} (ManifestEdgeTest ties VERSION to the repo manifest, so it landed
  with the pins); PackReadingTest knows v6; ContentIndexTest expects the pinned release instead of a hard-coded v5.

## Published
`human3d-v6` prerelease (dispatch run 52867435786: build + look sheet, verify rebuilt every file identical, publish,
pins commit 9cb7067b incl. `tools/content/index-payload.json`). human3d-v5 and v4 untouched.
- Only `albedo.ktx` and `normal.ktx` differ from v5; every kmesh, kfix, skinmask, eyes, hair, ao and the probe are
  byte-identical, so muscles3d-v3 (bound by `skin_sha256`) stays valid.
- Zips: F 1,366,270 B (+1,884 vs v5), M 1,217,716 B (+2,980); cap 2.5 MB. All manifest gates (penetration, LOD,
  sizes) pass. APK/AAB unchanged apart from the pins (pack is download-only).

## Checks
- python tools/human3d tests 47/0 (+6 logo); core tests 1413/0 (56 skipped, no local packs).
- Render goldens rewritten (write run 52879622274, commit db78998b): 72 of 84 changed, every change on the shirt's
  print areas (largest m-top-bottom 0.155 % of pixels, max 139/255); 12 identical; Muscles-mode goldens change ≤ 34/255
  (the print faint under the glass skin).
- Looked at: look sheets (both bodies, rest/squat/overhead/close), close-ups chest + back standing, squat bottom,
  three-quarter at squat bottom, Deep tone, muscle view on/off, orbit stills. Print reads the right way front and back,
  follows the back's folds at the squat bottom, no seam line at the spine, no ETC2 fringe visible at 3x, unchanged by
  skin tone, stays clear of straps/band/binding on the female top.

## Screens (screens/3d-logo/)
sheet-look-f/m.jpg (Cycles look sheets), atlas-preview-front-back.png (rest-pose splat of the albedo), renders/
(closeup-{f,m}-logo-chest, -logo-back, -logo-chest34, -logo-back-bottom, -logo-back-deep, closeup-*-back(-deep),
{f,m}-{front,back,three_quarter}-top, *-back-bottom-deep), muscles/ (Muscles mode front/back + back close-ups),
orbit/ (orbit.mp4/gif, orbit-muscles(-m).mp4, 4 stills).

## Open / for the reviewers
- Muscle view: the glass skin shows the print faintly (single, in place, not doubled). Critic call: keep, or hide the
  print in Muscles mode (would be app code).
- Size calls (plan said chest ~7 cm wide, back ~18 cm wide): chose smaller ("small on the chest"); one constant each
  in logo.py PRINTS, needs a new human3d-vN.
- Not done from the plan: numeric ETC2 fringe measure around the print (no ETC2 decoder here; judged from 3x renders),
  render-crop orientation correlation (covered by test_logo + renders).
- Old apps (release-17..21) keep v5 by their own pins; a later downloaded index should list v5 next to v6 for them
  (P1's concern).
