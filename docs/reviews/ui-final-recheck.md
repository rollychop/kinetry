# Kinetry final UI/UX re-check (wip/rc @ dcb230a)

**Verdict: PASS.** There are 0 blockers, 0 majors and 14 minors.

**What I checked:**
- **Camera shots.** All 44 shots in `screens/fix-cam/`, including the new ones: front setup, landscape fault, landscape at 1.6×, landscape setup, bright room, cannot-start retry, denied settings, and the Hindi tree explainer.
- **Other screens.** From `screens/fix-polish/`, every numbered screen in light, dark and 1.6×, plus every `-hindi` shot. Each was viewed as a 3- or 4-up sheet, with full-size crops where detail mattered.
- **Code.** `ui/camera/*` (layering, scrims, rail, meter, cue card semantics), `kit/StickyBar.kt` and its call sites, `ExerciseDetailScreen.cameraChecks`, and the content (`cueShort*`, `hi/cues.json`).

**Caveat.** The fix-polish set was shot on the polish branch *before* the camera merge. For example, 18 shows "Stand all the way up", which no longer exists on wip/rc. Camera rulings below come from fix-cam. See minor 14.

## Earlier majors: status

### Camera (ui-m3-critique)

| # | Finding | Status | Evidence |
|---|---|---|---|
| M1 | Cue too small at 2 m | **Fixed** | A ~44sp condensed cue in every live shot (52, 52b, 52d, 53, 54, 57b, 58). The setup line uses the same size ("Step back: head not visible"). |
| M2 | Cues are sentences | **Fixed** | `cueShortIfLow/High` exists on all 84 targets, all ≤4 words and ≤24 chars (checked). Live and voice use the short form ("Go a bit lower", "Chest up", "सीना ऊपर"). The long form is kept for the summary and explainer. |
| M3 | Meter looks like a signal icon | **Fixed** | A vertical 5-segment body ruler with mono labels `IN FRAME` / `HEAD OUT` / `FEET OUT` / `LOW LIGHT`. All segments are hollow while paused (52c). Hints name the part ("Step back: feet not visible"). The Hindi label "फ़्रेम में" is legible. |
| M4 | Landscape covers the body | **Fixed** | A 240dp trailing rail holds the count, cue, End, flip and voice (57, 57b, 57c, 57d). The person's column is clear. The flagged knee ring is the only vermilion mark, and the card diamond is a white outline. |
| M5 | Hindi explainer shows English checks | **Fixed** | 09c-tree-hindi lists the checks in Devanagari ("खड़ा पैर सीधा करें।"). `cameraChecks` returns `Cue`s rendered through `CueText`. |
| M6 | Summary chart at 1.6× | **Fixed** | At 1.6× it switches to a REP / ANGLE / RESULT table (55-big). At 1.0×: `DEEPER ↑`, `TARGET ≤100°`, rep numbers, angles on top, upright footnote markers `A` / `B` (Hindi `कम`), and a COUNTED / NO REP legend. |
| M7 | Where to stand and which way to face | **Fixed** | 09 has a top-down plan (phone, `≈ 2 m`, footprints with a facing arrow). Front coaches get a facing figure (09c-tree). Step 2 comes from `placementStep()`. The ghost is 60% with 4dp strokes and a floor tick just above the card (51, 57d). The setup line says "Either side to the phone". |

### Integration (ui-int-recheck)

| # | Finding | Status | Evidence |
|---|---|---|---|
| 1 | Hero angle label under the pause button at 1.6× | **Fixed** | 16-big: `KNEE 58°` sits above-right of the knee, clear of the disc. 16b-big: the label drops below on a leader, clear of the disc. Detail 19 and 22 are clear too. |
| 2 | "SO FAR" label over the neighbouring bar | **Fixed** | 40-big, 41-big, 43b and 43c (light, dark and big): the label is stacked above the current bar, end-aligned, and never over the November bar. 1Y now says "MONTHLY VOLUME". |
| 3 | Content parked under sticky bars | **Fixed** | `kit/StickyBar.kt` has `stickyBarPadding` / `stickyBarContentPadding`, used by Player, FirstRun, PlanBuilder, ExerciseDetail, Plans and the Kit scaffold. The finish sheet scrolls with a fade above its actions. 36 / 36-hindi "Next pose", 34-big row 3 and the 45 "Add moves" pill (now in the bar) are all clear. |

### Camera minors from M3

| # | Status |
|---|---|
| m1 | White diamond on the cue card: fixed. |
| m2 | Bigger double flag ring: fixed. |
| m3 | **Open**: see minor 1. |
| m4 | **Partly**: the cue and setup card scrim is now 88%, but bones still show through the 72% controls and meter (minor 2). |
| m5 | Bright-room shots added: fixed, with a weak ghost (minor 3). |
| m6 | Short chip, and "Hold still, starting…" only: fixed. |
| m7 | **Partly**: there is a goal bar, but no switch countdown (minor 4). |
| m8 | Performance tag at the bottom-start: fixed. |
| m9 | COUNTED / NO REP: fixed. |
| m10 | "दाईं तरफ़": fixed. |
| m11 | Plain check list, single privacy line, "Open settings": fixed. |
| m12 | EN badge; the live region sits on the card and is skipped while TTS is on; graphite error screen with a back bar: fixed. |

## B10 instant-fail sweep

**Pass** on every check:
- **One live cue.** Exactly one cue at a time.
- **One accent per region.** Live and landscape show a single vermilion mark, on the joint. The app screens show one primary per region.
- **No colour-only status.** Paused uses dashes, a 40% numeral and `PAUSED`. Charts use hatch plus a letter. The week strip uses a marker plus a check.
- **Angle-arcs.** Angle-arcs are used, not generic rings.
- **Type and imagery.** No text under 12sp, no Roboto, no photos, no confetti and no guilt copy.

## Blockers

None.

## Majors

None.

## Minors

1. **Angle pill doesn't match the cue** (52b, 57b; `SkeletonOverlay.drawKeyAngle`).
   - With "Chest up" showing, the pill still reads `KNEE 94°`.
   - The pill also changes side between 54 and 54b.
   - **Fix:** during a fault, show the angle that drives the cue (`TORSO 52°`). Add 500 ms hysteresis before the pill changes side.
2. **Bones show through the 72% scrims during setup** (51, 58b, 57d; `CoachScreen` passes `ChromeInsets` only to the pill).
   - The user's dashed skeleton is visible over Close, flip and the `HEAD OUT` meter.
   - **Fix:** clip the overlay to exclude the chrome rects, or use `CameraChrome.card` (88%) for the controls and meter while the phase is not LIVE.
3. **Weak ghost on a bright wall** (58b; `Ghost`).
   - The 60% white figure is faint on the light wall.
   - **Fix:** give the ghost the same 60% dark halo as the skeleton.
4. **"Switch sides" has no countdown** (54b; `HoldCount`).
   - It shows `LEFT SIDE NEXT · GOAL 0:30`, but no countdown to the second side (B9.9).
   - **Fix:** show `LEFT SIDE NEXT · 3`.
5. **Two placement diagrams disagree** (04 first-run; `FirstRunScreen.SetupDiagram`).
   - First-run still uses the old side elevation (tripod plus profile figure). The explainer now uses the top-down plan.
   - **Fix:** reuse the 09 plan, with a hip-height note.
6. **Hero framing** (16, 16b, 19): the figure still sits low, with about 30% empty grid above it. Fit to the key-frame bounds. This is int minor 3 and has been open for 4 rounds.
7. **Warrior I arm** (36, 36b, 50): the overhead arm still grows out of the head circle. Root it at the shoulder. This is int minor 1.
8. **Plans copy truncated** (23, 46 at 1.0×): descriptions are cut at "three non-consecutiv…". Allow 5 lines or shorten the copy.
9. **Last session card repeats itself** (48, 48b): "26 minutes of cardio" duplicates `26 MIN · 9 SETS`. Use a comparison such as "4 min longer than last time".
10. **Chip rows hard-clipped at the start edge** (12-big: "gth"): add the 24dp edge fade at the start as well as the end.
11. **Rest arc at 1.6×** (35b-big): the arc stroke touches the `PAUSED` label. Inset the label by the stroke width plus 4dp.
12. **Feel tiles at 1.6×** (38-big): the tiles become a full-width stack, with tile 1 half under the fade at open. Use a 5-up row of numerals only, with labels under them.
13. **Fixtures still disagree** (05 vs 48b; 46): Today shows done day 14 with a placeholder Last session, and Plans shows Morning strength while Today shows Bodyweight basics. Align the shared fixture.
14. **Screenshot provenance.** The non-camera set (`fix-polish`) predates the cam merge. Re-shoot the full set on wip/rc (dcb230a) before release, especially 18 and 21, so the README screenshots match the code.

## To keep it passing

Re-shoot the whole set on wip/rc. Fix minors 1–2 in the next camera touch. Close 6–7 (glyphs) rather than carrying them a fifth round.
