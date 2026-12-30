# 3D human M4 (muscle view): UI/UX + anatomy look critique

Branch `wip/3d-muscles` 9cfd1a77 (report head 3a000bc8). Strict critic. Looked at, one by one: screens/3d-muscles/renders (all 46 incl. closeups and posters), goldens (17), **stills I extracted from orbit-muscles.mp4** (9 stills at 1.5 fps into /tmp, 540x720, 6 s, female only), UI 86e/86f (in screens/3d-muscles/ui) plus **86g, 86h, 88 from `ci-screens-wip-3d-muscles` b5b85ba8** (copied into screens/3d-muscles/ui by this critic), each in light, dark, big text, Hindi. Quality bar compared with Rohit's reference stills (research/3d-ref: muscle_panel, still_20, still_32), not its look. Code read where a screen didn't show enough (Human3dMuscles.kt, Human3dUi.kt full screen, Shaders.kt MUSCLE path, MuscleMap.kt, strings EN/HI).

## Verdict: **FAIL** (4 major, fix round needed; most is small)

The base is good: standing front/back read as a clean écorché, layer order fixed the back, quads + glutes light clearly at every angle, dark look fine, legend + "Illustrative, not measured" + credit always present inline, Hindi wraps. What fails is the one thing the view is for: telling Main from Also on the body, plus full screen losing the mode and the legend.

## Findings

| # | Sev | Where (image) | Finding | Fix |
|---|---|---|---|---|
| 1 | **Major** | renders/f-back-top, m-back-top, f-front-top, closeup-f-back; goldens mus-*-back-top | **Main and Also look the same on the body.** Hamstrings (Also) read as the same orange as the glutes (Main): sampled f-back-top glute (171,117,47) vs hamstring (136,82,20), a shading-level gap only. The legend promises a different look (Main filled, Also outlined) that the body doesn't have. Cause: `mix(albedo, uHighlight, 0.8*lv)` + emissive on the source colour, so 0.5 lands differently per base colour (on red muscle it's near Main; see #2 for the abdomen). | Draw levels from a fixed palette, not a mix with the source: Main = full orange (as now), Also = a clearly different, lighter/paler amber (e.g. #F7D9A8 at ~70 % coverage, lightness gap ≥ 15 L*) or a fine stripe so it isn't colour-only; keep the source shading as a multiplier. Add a render check: mean L*/hue of a Main group vs an Also group differ by a set margin on both bodies. Make the legend's Also pill show that same paler fill (not just an outline). |
| 2 | **Major** | renders/f-front-top, m-front-top, f-front-mid; goldens mus-f/m-front-top; video still 1 | **Abdomen reads as a white sheet with red blotches**, both bodies. The greyed (unlit) oblique aponeurosis covers the lit rectus abdominis, so Core (Also for squat) is invisible from the front and the red rectus pokes through in blobs (and a line of flecks low on the belly). It looks like a texture error, not anatomy. The reference shows the abs as muscle. | Draw the rectus abdominis (and linea alba) over the anterior aponeurosis (layer rank or skip the anterior sheath in the front ~4 cm); or make the aponeurosis a thin translucent pass. Greyed sheets: cap the lightening (`gl*1.5+0.02` turns pale sheets near-white: cap at ~0.55). |
| 3 | **Major** | ui 86h-*-full (all 4) | **Full screen has no Skin \| Muscles switch and no Main/Also legend.** Only the illustrative line + credit. You must leave full screen to switch, and in full screen nothing names which orange is Main or Also (colour-only meaning there). The report says the switch is in full screen too: the screenshots don't show it. | Add the Skin \| Muscles segmented under the presets and a one-line legend ("Main: Quads, Glutes · Also: …", pills or text) in full screen; keep the tapped name above it. |
| 4 | **Major** | ui 86h-h3d-muscles-full-big-text | **Big text, full screen: the hint + illustrative + credit block (6 lines at 200 %) sits over the body's legs**, i.e. over the very muscles highlighted (quads). Presets row also runs off ("Back" cut, "Top" hidden; scrolls, OK). | In full screen put the long lines in a bottom sheet/scroll area below the camera inset (camera inset grows with it), or collapse to "Illustrative, not measured · Credits" with the full credit behind a tap; fade the hint as the skin view does. |
| 5 | Minor | ui 86g (all), 86h; renders f/m-*-bottom | Body small: at squat bottom the figure fills ~35 % of the inline card's height and ~30 % of full screen, so muscles are hard to read (the reference fills ~80 %). Same fit as skin mode. | In Muscles mode frame tighter (fit the current pose's box, not the whole clip's cylinder) or start full screen at ~1.5×. |
| 6 | Minor | renders/closeup-f-shoulder, closeup-f-thigh, closeup-m-*; video stills 3-4 | Flecks at squat bottom: red and pale specks on the abdomen and chest/armpit with arms forward, patchy IT band and knee (white patches by the patella), thin muscle rim outside the glass at the hips. Visible at 1× in closeups, not at card size. | As planned: rank/shrink fix on chest + IT band; a 1-2 mm push under the skin at the hip in squat poses; recheck at 3× zoom. |
| 7 | Minor | renders all; video | Glass skin hardly reads: only a thin halo at the silhouette, so it reads as an écorché suit with real head/hands/feet. Reference: visible pale glass over every limb. Translucency itself is fine (no sorting errors, no z-fighting seen). | Raise the skin's fresnel/rim a bit (e.g. 0.12 → 0.2 at grazing) so "under see-through skin" (the offer card's words) is true at a glance. Taste call; optional. |
| 8 | Minor | ui 86g-big-text, 86e-big-text | Big text inline: illustrative line and credit go under the sticky bar (scroll, fine), but in the offer the **Download button is below the fold**: the card shows title + body only. | Put Download/Not now above the body text in big text, or shorten the body ("Muscles and bones under see-through skin. 0.98 MB, works offline after."). |
| 9 | Minor | code Human3dMuscles.kt `LaunchedEffect(loaded)` | A non-file load error (OOM, GL) flips back to Skin **silently**: the user tapped Muscles and nothing happened, no words. | Show a one-line note under the switch ("Muscles couldn't open on this phone"), live region. |
| 10 | Minor | ui 86f (all) | "Downloading… 380 kB of 0.97 MB": mixed units; and the button says 0.97 MB while the report says 0.98 MB (979,912 B). | Same unit both sides (0.38 of 0.98 MB); check the size shown matches the pin (round half up). |
| 11 | Minor | strings `h3d_side_left/right` | "Vastus lateralis, left side" is the body's left; seen from the front it's on the screen's right. | "…, her/your left" is wrong (no gender); use "body's left side" / "शरीर का बायाँ हिस्सा". |
| 12 | Minor | ui 88 (all) | Settings screenshot ends before the muscles credits / Delete row, so credits in Settings can't be checked from screens; it still says "The 3D person shows squat moves" (17 moves now) and big text clips "Battery saver" (both M2/M3 carry-overs). | Add a scrolled 88b screenshot (credits section, licence link, Delete); fix the sentence; let the 3-way segmented wrap or shorten to "Saver". |
| 13 | Minor | ui 86g, 86h | Legend chips do nothing on tap (report: not built). With #1 unresolved, a tap-to-flash is the only way to find "Inner thighs" on the body. | Tap a chip: flash its groups (2 × 300 ms, none when Reduce motion is on); TalkBack action per chip. |
| 14 | Nit | ui 86e, 86f | The Muscles segment is selected while the body still shows skin (offer/downloading). Readable thanks to the card, but the poster could dim. | Dim the view 20 % or show a "Muscles: not downloaded" chip over it. |
| 15 | Nit | renders f-top-* | Top view at the squat bottom shows mostly hair and glutes; fine, no fix. | - |

### Hindi muscle names (flag for Rohit's read-through; my picks, not checked by a native medical source)
| key | now | issue | suggest |
|---|---|---|---|
| h3d_mg_brachioradialis | ब्रैकियोरेडियालिस (बांह का ऊपरी हिस्सा) | **Wrong**: it is a forearm muscle, the gloss says "upper part of the arm" | (अग्रबाहु, कोहनी के पास) |
| h3d_mg_forearm_flexors / _extensors | बांह के अंदर/बाहर की मांसपेशियां | बांह = whole arm; reads as upper arm | अग्रबाहु के अंदर/बाहर की मांसपेशियां (पकड़) |
| h3d_mg_forearm_bones | बांह की हड्डियां (रेडियस, अल्ना) | same: humerus is also बांह | अग्रबाहु की हड्डियां (रेडियस, अल्ना) |
| h3d_mg_gluteus_maximus/medius/minimus | ग्लूटियस मैक्सिमस (कूल्हा) … | legend says Glutes = नितंब; gloss says कूल्हा (hip). Mismatch on the same screen | (नितंब), (नितंब के बगल), (नितंब में गहरी) |
| h3d_mg_patella | घुटने की टोपी | literal calque; common word is घुटने की कटोरी (चक्की) | घुटने की कटोरी |
| h3d_illustrative (HI) | …यह केवल उदाहरण है, मापा नहीं गया। | उदाहरण = "example"; "illustrative" is not "an example" | …यह सिर्फ़ अंदाज़े से दिखाया गया है, मापा नहीं गया। |
Others (रेक्टस फ़ेमोरिस (जांघ के आगे), हंसली, श्रोणि, पिंडली, कमर, रोटेटर कफ़, legend जांघ का अगला हिस्सा / भीतरी जांघ) read right.

### Checked and OK
- "Illustrative, not measured": inline under the legend and in full screen, every state where muscles show; no numbers, no force bars, no percentages.
- Credits placement: short line in the offer card, under the legend, in full screen; full text in strings (Écorché, BodyParts3D © DBCLS CC BY 4.0, Z-Anatomy CC BY-SA 4.0, "stays under CC BY-SA 4.0"). Not shown while downloading (nothing drawn yet: fine).
- TalkBack (code): Muscles mode adds "Muscles shown. Main muscles: … Also: …", "Works many muscles" when no tag lights, Show muscles / Show skin action, tapped name in a polite live region, offer title is a heading. OK. Gap: no way to hear a single muscle's name without sight (tap needs a target) — acceptable for now, note for later.
- Dark mode: highlight and legend contrast fine (dark text on the orange pill; outlined pill legible).
- Translucency: no sorting errors, no z-fighting, head/hands/feet opaque without seams at the wrist/ankle; low tier (mus-f-low-three_quarter-bottom) holds.
- vs reference quality bar: our muscles are smoother at standing; the reference reads more "muscle" (fibre shading, glass sheen). The gap is #1, #2, #7, not geometry.

### To pass (recheck)
Fix 1-4; 5, 8, 9, 10, 11 and the brachioradialis gloss strongly advised; add a scrolled 88b and a male orbit clip to screens/3d-muscles.

## Fix round 1

Branch `wip/3d-muscles`, pack `muscles3d-v3`. screens/3d-muscles cleared and re-shot: renders (38 review stills + 6 posters, render run 52783332182 on 7b5649f5), goldens (21), orbit-muscles-f.mp4 + **orbit-muscles-m.mp4**, ui (86e-86h, 88, **88b**) from the Debug build on the head; `LICENSE-muscle-renders.md` (CC BY-SA 4.0 + credit) beside them.

| # | Status | What changed |
|---|---|---|
| 1 | Fixed | Main = deep orange, Also = light peach with a little glow, from a fixed palette (source shading kept as a multiplier); render check: L* gap Main vs Also ≥ 12 on both bodies, back + side (f 15.5 / 13.7, m 15.2 / 12.3). Legend pills filled Main / Also in the same colours. |
| 2 | Fixed | v3 draws the rectus sheath behind the rectus abdominis; greyed sheets capped (no near-white). Front now reads as grey segmented rectus over the belly, no red blotches (goldens front-top/bottom). |
| 3 | Fixed | Full screen: Skin \| Muscles under the presets, one-line legend, tapped name, Credits tap. |
| 4 | Fixed | Full-screen big text: "Illustrative, not measured · Credits" with the full credit behind the tap; controls capped at 45 % of the height and scroll; camera inset follows; big-text Muscles poster. |
| 5 | Open (deferred) | Framing still fits the whole clip (standing to squat bottom), so the squat bottom is small. A per-pose fit would make the camera bounce every rep; pinch / double-tap focus works. Kept as a TODO for a "fit the current pose when paused" option. |
| 6 | Mostly fixed | v3 keeps every corrective pose and the squat bottom ≥ 1.5 mm under the skin (no muscle rim outside the glass at the hips). Close-ups still show pale tendon/aponeurosis flecks on the chest and front shoulder with arms forward; not visible at card size. |
| 7 | Fixed | Glass rim/fresnel raised: the skin reads as a pale shell over every limb (close-ups). |
| 8 | Fixed | Offer card: Download / Not now before the body text. |
| 9 | Fixed | File error keeps Muscles and the card says why (Try again); other open errors: Skin + one live-region line under the switch. |
| 10 | Fixed | MB on both sides ("0.38 of 0.98 MB"), rounded half up from the pinned size. |
| 11 | Fixed | "…, body's left side" / "शरीर का बायाँ हिस्सा". |
| 12 | Fixed | New scrolled 88b (credits, licence link, Delete); intro says "17 moves, from squats to planks, walking and jogging"; quality option "Saver". |
| 13 | Fixed | A legend chip flashes its groups (2 × 300 ms; one 1.2 s hold with Reduce motion). |
| 14 | Fixed | Muscles picked but not downloaded: view dimmed 20 % with a "Muscles: not downloaded" chip. |
| 15 | - | No fix (as advised). |
| Hindi | Fixed (all 6) | brachioradialis (अग्रबाहु, कोहनी के पास); forearm flexors/extensors अग्रबाहु के अंदर/बाहर की मांसपेशियां; forearm bones अग्रबाहु की हड्डियां; glutes (नितंब …); patella घुटने की कटोरी; illustrative "…सिर्फ़ अंदाज़े से दिखाया गया है, मापा नहीं गया।" Still for Rohit's read-through. |

## Recheck 1 (independent, UI/UX + anatomy look; wip/3d-muscles b89d98bb)

**Verdict: PASS** (merge OK).

Looked at screens/3d-muscles as re-shot: all 21 goldens, 38 renders + 6 posters, 6 close-ups, stills from orbit-muscles-m.mp4 (1.2 fps), ui 86e-86h and 88/88b in light, dark, big text, Hindi. Code read where the screens can't show (flash, errors, progress per body).

| # | Verdict | Seen |
|---|---|---|
| 1 Main vs Also | Fixed | Back views: glutes deep orange, hamstrings light peach, clearly apart at card size, both bodies; side: quads orange vs peach adductor strip. CI L* gaps 12.3-15.5. Legend pills filled in the same two colours, named in words. |
| 2 Abdomen | Fixed | Front-top/bottom goldens and renders: grey segmented rectus over the belly, no red blotches, sheets no longer near-white. |
| 3 Full screen | Fixed | 86h: Skin \| Muscles under the presets, one-line Main/Also legend (scrolls sideways), "Illustrative, not measured. Credits". |
| 4 Big text full screen | Fixed | 86h big text: controls stay in the bottom block, body framed above, nothing over the legs; preset row scrolls. |
| 5 Small at squat bottom | Open (accepted) | Inline card is square in Muscles mode (body a third bigger); full-screen squat bottom still smallish. Per-pose fit deferred (TODO). |
| 6 Flecks | Mostly fixed | No rim outside the glass at the hips; pale tendon flecks on chest/front shoulder still in close-ups only. |
| 7 Glass | Fixed | Close-ups show a pale shell over every limb; card size still reads as écorché with a soft outline (fine). |
| 8-14 | Fixed | Offer: Download first (big text: Download on screen, Not now just below); MB both sides "0.38 of 0.98 MB" (EN/HI); "body's left side"; 88b shows credits + Delete; Settings intro "17 moves"; "Saver"; chip flash (Reduce motion: one hold); dimmed view + "Muscles: not downloaded yet" chip. |
| Hindi | Fixed (6/6) | अग्रबाहु glosses, नितंब for glutes, घुटने की कटोरी, "सिर्फ़ अंदाज़े से दिखाया गया है". Still for Rohit's read-through. |

**Nit (TODO):** at big text the "Muscles: not downloaded yet" chip wraps to two lines and covers the body's head on the inline card (86e/86f big text); cap it to one line or put it at the bottom. Open for real phone: LOD1 ≥ 30 fps in Muscles mode (real-phone 78).
