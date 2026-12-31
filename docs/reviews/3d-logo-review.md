# 3D logo (human3d-v6) — code review + UI/UX critique + tests

Branch `wip/3d-logo` head cb2585a0 (base main 3c77f625), prerelease `human3d-v6`. Reviewer, critic and tester in one
pass (independent of the implementer). Tests branch: `wip/3d-logo-tests` dc180ab5 (from cb2585a0, Rohit/Rohit).

## Verdict: FAIL (1 must-fix, 5 should-fix)

The pack, pins and pipeline are sound and the male prints look good. One must: the print shows on the muscles in
Muscles mode. The female prints are the weak side (small, ETC2 fringe, gutter).

## Checked and OK
- **Commits**: 12 on the branch, all author + committer Rohit <rollychop@gmail.com>, no attribution lines.
- **v6 pack integrity** (downloaded both zips of v5 and v6 and compared them): zip SHA-256 = the pins (F ee68b4a7…,
  M 0d372aff…); release `human3d-manifest.json` is byte-identical to the repo's (72f753b1…). Inside the zips only
  `albedo.ktx`, `normal.ktx`, `body.json` (those 2 SHAs + normal tilt p99 4.74→4.75) and `ATTRIBUTION.md` differ.
  Every kmesh (LOD0/1, eyes, hair), skinmask, ao, eyes/hair textures and the probe are byte-identical to v5; the kfix
  assets on v6 have v5's SHAs. Muscles `skin_sha256` (index payload) = the v6 LOD SHAs, so muscles3d-v3 stays bound.
  v4/v5 releases untouched (v5 published 2026-12-30, assets unchanged).
- **Pins**: `index-payload.json` human3d = v6 (format 6), only albedo/normal/zip fields changed; `Human3dManifest.VERSION`
  6, VERSIONS {1..6}; ContentIndexTest now follows VERSION. Old apps (formats {1..5}) keep their bundled v5 entry.
- **Tests run here**: python tools/human3d 47/0; core 1413/0 (56 skipped) without packs, and **1413/0 (1 old skip)
  with the v6 packs fetched** (`fetch_test_packs.sh`, all SHA checks OK, KINETRY_H3D_REQUIRED=1). New review tests
  7 pass, 1 skipped as BUG.
- **CI**: no workflow file changed (the `[h3d-build]` commit tag is the existing trigger). Debug build green on
  db78998b (d6dd97a5's red was the hard-coded v5 test, fixed in 4923586c); render goldens green; bodies publish run
  52867435786 green.
- **Size gate**: release APK 92,218,633 B = release-21 exactly; AAB 50,111,980 (−31,899 vs release-21, signing
  variance); +2.88 MB over release-6, under the cap. Pack zips +1,884 / +2,980 B (cap 2.5 MB).
- **Placement / orientation** (renders, goldens, decoded atlas): male chest on the wearer's left (image right from
  the front, also in the walk golden), backs centred; the arm points to the viewer's right on the front and from
  behind on the back, as on the launcher icon — not mirrored. Clear of collar, hems, straps, binding and band in
  every render (bake gate 8 mm). Mark geometry = the XML path data (test_logo).
- **Stretch and folds**: squat bottom (back) the print follows the fold, ground line bends gently, no tearing;
  three-quarter squat chest fine; push-up/plank: the print is out of view or sheared with the cloth, no artefact.
- **Contrast** (figure ink at 0.8 over the tops, WCAG ratio): tee 6.4, racerback 4.6; accent 2.8 / 2.0, ground
  3.2 / 2.3 (accents, fine). Skin tone has no effect on the print (Deep renders identical on the shirt).
- **Seam**: the two halves of the female back print match texel for texel along the spine seam except at the shin
  crossing (ETC2), so the stroke step seen at 4x zoom is compression + texel size, not misplacement.
- ATTRIBUTION (zip + release notes): logo © Kitewise, outside the Apache licence.

## Must-fix
| # | Finding | Fix |
|---|---|---|
| M1 | **The print shows on the muscles in Muscles mode.** The glass skin draws the albedo at 16 % (+ rim), so the white ink reads as a pink "tattoo" on the trapezius in the back close-up (screens/3d-logo/muscles/mus-closeup-m-back.png) — clearly readable, not faint. In an anatomy view it looks like a marking on the muscle and pulls focus from the highlighted groups. (The shorts' white stripes show the same way.) | In `Shaders.kt` XRAY path, don't take cloth colour from the albedo: where the skin mask says cloth (skin < 0.5), use a flat glass tint (e.g. the toned skin paint, or cap the cloth's lightness at the garment base). Rewrite the Muscles goldens; add a check that a Muscles render's print area matches the same render on v5's albedo within a few levels. |

## Should-fix
| # | Finding | Fix |
|---|---|---|
| S1 | **Gutter next to the female back print is not dilated far enough.** The zone is 12 texels on the 2x bake grid = 6 output texels; beyond it push-pull's 16x16 blocks now average the white ink in: right of the right half (cols 500-511, rows 672-735) the gutter got lighter by 33-86 luma vs v5. Mip 2-4 pull that light grey into the spine seam (light line at small/inline sizes). | Push-pull from the colours *before* `print_logo` (keep v5's gutter), and keep the 12-texel dilation only right next to the island; or dilate the whole gutter near a print (≥ 16 output texels). |
| S2 | **Female chest accent is specks.** Arc 2.45 mm on ~1.7 mm texels (~1.4 texels); figure 3.3 mm. Decoded ETC2: 24 % of the print's changed texels are > 16/255 off any tee/ink mix (88 of 360), max 59. In renders the red arc is 2-3 red pixels. (Test `test_every_printed_layer_is_at_least_one_and_a_half_texels` skipped as BUG L-S2.) | Print small chest prints in one colour (figure ink, no accent), or make the female chest ~6.5 cm like the male. |
| S3 | **ETC2 fringe on the female back print**: salmon/pink blocks round the red arc and along the ground line at 3-4x (renders/closeup-f-logo-back.png). Off-palette texels (> 16/255): female back 257 of 3,233 changed (36 > 32, max 66); male back 96 of 4,116 (7 > 32, max 39); male chest 21 of 299. | Same lever as S2 for the female back (drop or thicken the accent), and S1 (cleaner blocks at the seam). Optional: a numeric fringe gate in the build (decode the ETC2 output, as done here: tools are ~150 lines of numpy). |
| S4 | **Female back reads only a little bigger** (7.8 cm vs 5 cm chest: 1.56x tall; male 2.3x). It sits mid-panel under the strap junction, not really "upper back", limited by panel height (binding 6 mm + 8 mm margin each side). | Owner call. Options: drop the ground line on the female back (+5 %), margin 5 mm past the binding (~8.8 cm), or keep. Pair with S2 (5 → 4.5 cm chest keeps the ratio if the back can't grow). |
| S5 | **First signed index**: format 6 entries are ignored by release-17..21 (formats {1..5}); they fall back to the bundled v5 section. | When the signed index is first published, list v5 beside v6 (P1/publish note, already in the report's open list). |

## Nits
- `texel_m` is the median spacing over the whole top, used as the anti-alias width for every print; real texels
  differ by print (female back ~1.2 mm, male chest ~1.9 mm). Per-print local spacing would be more exact.
- The `zone` growth uses `np.roll` (wraps at the atlas border); harmless today (masked by `~filled` + dilation), worth a
  comment.
- `cand` keeps only texels facing ≥ 0.1 towards the print's side; a print on a strongly curved place would be clipped
  silently (not today). A count check (printed ink texels vs expected box coverage) would catch it.
- Report says "no ETC2 fringe visible at 3x": true for the male, not for the female back (S3).

## Tests added (`wip/3d-logo-tests`, tools/human3d/tests/test_logo_review.py)
- one chest + one back print per body, sides right; chest ≤ 7 cm and back ≥ 1.5x chest (Rohit's ask); male chest on
  the wearer's left, backs centred;
- print ink = the app's Graphite theme (`ink`, `accent`, `inkMuted` in Color.kt);
- figure ink contrast > 4.5 over both tops at OPACITY;
- ATTRIBUTION names the logo as Kitewise's, outside Apache;
- figure strokes ≥ 1.5 texels on every print; every layer ≥ 1.5 texels: **skipped, BUG L-S2** (fails on the female
  chest accent, 2.45 mm < 3.0 mm).

## How measured
ETC2 RGB8 decoded with a small numpy decoder (all modes; atlas looks right); v6 minus v5 isolates the print; each
changed texel's distance (sRGB) to the nearest mix of the v5 colour and the three inks counts as off-palette.
Mip levels decoded the same way for S1. Renders/goldens viewed at 1x and enlarged crops.

## Fix round 1
Branch `wip/3d-logo` (merged `origin/wip/3d-logo-tests` dc180ab5 first). **`human3d-v7` PUBLISHED** (prerelease, dispatch
52897608526: build + look sheet, verify rebuilt every file identical, publish, pins 6c602aac incl. index-payload);
v6/v5/v4 untouched. Zips F 1,366,855 B (+585 vs v6) / M 1,218,125 B (+409); only albedo.ktx/normal.ktx change (meshes,
kfix, skinmask, ao = v5/v6, so muscles3d-v3 stays bound). `Human3dManifest.VERSION = 7` (b47445c), goldens rewritten
d5739b60 (write run 52908162024). All commits Rohit/Rohit.

| # | Fix | Check |
|---|---|---|
| M1 | `Shaders.kt` XRAY (Muscles glass): the cloth part of a texel is the flat toned skin paint (`mix(sp*uTone, albedo, skin)`, not where the skin stays opaque), so no print, stripe or garment edge shows on the muscles (46ee3cb9). | Render test check (4f0d9c37): Muscles close-ups on the f back, m back and m chest prints rendered again with the albedo swapped for flat magenta; shirt area (centre 16 % x 20 %) must match: 0 of 15,240 px over 3/255 on all three (max 1). Old shader took 16 % of the cloth colour, so magenta vs slate fails by tens of levels. 21 Muscles goldens rewritten; screens/3d-logo/muscles: no print. |
| S1 | `bake.py`: the gutter is pushed/pulled from the colours **before** the print; next to a print it is dilated from the islands for `GUTTER_ZONE` = 16 output texels (was 6, now past mip 4's 16x16 blocks) (7ade9f20). | Decoded atlases vs v5: gutter texels > 17 texels (Chebyshev) from any island changed by > 3: **0 both bodies** (v6: 272 each, up to 87-95). The seam gutter now carries the print's own continuation, so mips 2-4 see print, not a grey block (atlas-f-decoded-v6-top-v7-bottom.png). |
| S2 | Female chest prints the figure alone in one ink (`accent: False`); 4.6 cm (smallest size with ≥ 1.5-texel figure strokes) (50d84e9e). L-S2 un-skipped (test reads the flag). | No red specks (renders/closeup-f-logo-chest*). Decoded ETC2 on the chest print: error > 32 on 21 texels (v6 34), off-palette > 32 on 17 (v6 21), max 51 (v6 59). |
| S3 | Female back bigger (strokes 1.13x wider in texels), chest accent dropped, cleaner seam blocks (S1). Encoder already at effort 100 / numeric; no other change. | Female back (both halves): off-palette > 16 on 26 % of changed texels (v6 32 %), ETC2 error > 16 on 37 % (v6 47 %); > 32 counts about the same (23 vs 18 on 25 % more ink). Male islands = v6 but 40 border texels off by 1/255 (only the gutter changed). Remaining fringe is the 4x4-block limit where white, red and teal meet; at 3x zoom it reads as a soft edge (renders/closeup-f-logo-back.png). Numeric build gate not added (measured locally with a numpy decoder). |
| S4 | Female back 8.8 cm (was 7.8), 5 mm lower on the panel; with the 4.6 cm chest = **1.91x** (male 2.3x). Max that keeps the gate (8 mm past the 6 mm binding, band seam): 9.0 cm with 0.4 mm to spare; 8.8 keeps 1.2 mm. New test `test_back_about_twice_the_chest` (≥ 1.85x). | Bake gate passed in CI; renders and look sheet: clear of straps, binding and band. |
| S5 | Recorded in the packs plan (L, "Fix round 1") and HANDOFF: the first signed index lists `human3d-v5` (format 5, release-17..21) beside the newest (format 7); never delete v5 (f065ffc5). | — |

Tests: python tools/human3d 56/0 (L-S2 and the new ratio test run); core 1413/0 (56 skipped, no local packs). CI: bodies
dry build 52892547196 green (verify identical), publish 52897608526 green, render goldens write 52908162024 green; on d5739b60: Debug build 52909336189 and render goldens 52909336207 green.
Screens/3d-logo re-shot (renders, muscles, orbit videos, v7 look sheets, decoded atlas crop); every image looked at.
Open: ETC2 fringe on the female back's red arc is reduced, not gone; v6 prerelease now unused (keep; nothing pins it).

## Recheck 1 (2026-12-31, independent; `wip/3d-logo` head 5cd42828, diff cb2585a0..5cd42828): **PASS**
- **M1 Muscles mode hides the print:** XRAY path takes the cloth part of a texel from the flat toned skin paint (`mix(sp*uTone, albedo, skin)`, opaque parts unchanged). Render-test magenta-albedo check on f back / m back / m chest close-ups (0 px > 3/255). Looked at muscles/mus-closeup-m-logo-back.png: no print or stripe on the trapezius. OK. (Not mutation-run locally; the check compares against a flat magenta albedo, so the old 16 % cloth colour can't pass it.)
- **S1 gutters:** push-pull now runs on the pre-print colours; only `GUTTER_ZONE` = 16 output texels next to a print take the dilated print colours (round count = reach/4 of a 9x9 box = reach). Decoded atlas crop (v6 top / v7 bottom): the grey blocks round the spine-seam halves are gone, the seam gutter carries the print's continuation. OK.
- **S2 female chest:** figure alone in one ink at 4.6 cm (`accent: False`), readable in renders/closeup-f-logo-chest.png, no red specks. L-S2 test un-skipped and passing. OK.
- **S4 female back 8.8 cm ≈ 1.91x chest: acceptable.** Reads clearly bigger from behind at full body (f-back-top.png) and in the close-up; Rohit's ask was "small on chest, bigger on upper back", and the panel can't take more than 9.0 cm with the 8 mm gate. `test_back_about_twice_the_chest` (≥ 1.85x) guards it.
- **S3 fringe:** reduced, not gone: a soft orange halo on the red arc at 3x close-up; fine at normal sizes. Accepted as the ETC2 4x4 limit.
- **v7 pack:** downloaded v5/v6/v7 release assets. Zip SHA-256 = pins (F 36a45e95…, M 4e4cfce4…); release manifest = repo `tools/human3d/human3d-manifest.json` byte for byte (eb3c0d96…). Inside the zips every kmesh (LOD0/1, eyes, hair), skinmask, ao, eyes/hair textures and the Apache licence are byte-identical to v5 and v6; kfix and probe assets identical across v5/v6/v7; only albedo.ktx, normal.ktx (female; male normal = v6), body.json (just those SHAs) and ATTRIBUTION (= v6) differ. Muscles `skin_sha256` = the unchanged LOD SHAs, so muscles3d-v3 stays bound. v4/v5/v6 untouched.
- **Pins:** index payload human3d-v7 (format 7) + muscles3d-v3 (format 1), `build_index.py --check` up to date; `Human3dManifest.VERSION = 7`, VERSIONS {1..7}. S5 (list v5 in the first signed index) recorded in the plan.
- **Tests run here:** python tools/human3d 56/0; core 1424/0 (56 skipped) on the integration merge. CI on d5739b60: Debug 52909336189 + render goldens 52909336207 green.
- **Commits:** all Rohit/Rohit, no attribution lines.
