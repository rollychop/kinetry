# Kinetry M1 + M2: UI/UX re-check (wip/integrate @ 8bbf074)

**Verdict: FAIL.** There are 0 blockers, 3 majors and 24 minors.

Scope:
- All 246 screenshots in `screens/int/` (76 screens × light, dark, 1.6×, plus 19 Hindi). Each screen was viewed as a 3- or 4-up sheet, with crops at full size where detail mattered.
- The code under `ui/**`: `kit/Inputs.kt`, `player/*`, `screens/PlanBuilderScreen.kt` and `ExerciseDetailScreen.kt`.
- `docs/design.md` sections B2 and B7–B10.

This round is a large step up. Every earlier blocker is closed, and 22 of the 24 earlier blockers and majors are fixed or nearly fixed.

**The player now works one-handed:**
- One filled 64dp primary per state (Log set; Pause in ink; Resume in accent), with a Ghost secondary.
- +15 s on hold and interval, and Pause on rest.
- 56dp vector steppers that step on release, check `touchSlop`, repeat after a 400ms hold, and announce politely.

**Charts now interpret:**
- A "so far" week, scoped and paced sentences, and monthly 1Y bars with a year mark.
- Marker column heads at 1.6×.
- Latest vs best, plus an insight and "View all" on History.

**Other fixes:** Hindi content and licences are done properly, and the "next workout" model is coherent ("6 + 3 EXERCISES", ADDED BY YOU).

What still fails is mostly layout at the edges: things drawn on top of other things, and content parked under sticky bars.

---

## Earlier findings: status

### M1 re-check majors

| # | Finding | Status | Notes |
|---|---|---|---|
| A | Glyphs don't read | **Partly** (now minor) | Fixed: goblet squat (forearms to the bell, 11, 45) and bent-over row (arms hang to a bar at knee height, 25). Still open: the Warrior I and Chair overhead arm grows out of the head circle's edge (36, 27, 12-big), and the biceps curl is still a thin "1" (10b). See minors 1–2. |
| B | Angle label on the figure | **Partly** | At 1.0× the label clears the figure (01, 16, 19, 36). At 1.6× it now runs under the hero's pause button. See **Major 1**. |
| C | Selected chip hidden under the fade | **Fixed** | 12 (light, dark, big): Yoga is scrolled fully into view with its check and label. |
| D | Hindi shows English content | **Fixed** | Names, steps, plans, insights, cues and units are all Hindi (16-, 23-, 26-, 34–38-, 41-, 45-, 46-hindi). Residue: minor 14. |
| E | Software licences unreadable | **Fixed** | Every row in 32b opens a reader. 32d shows the full Apache 2.0 text with the copyright line. |
| F | "Next session" ambiguity | **Fixed** | The CTA reads "Add to my next workout". The overview has an ADDED BY YOU section with remove (10c), and Today folds it into "6 + 3 EXERCISES" (08b). |

### M2 blockers

| # | Finding | Status | Notes |
|---|---|---|---|
| 1 | Two accents on empty History | **Fixed** | "Log it now" is Outlined (22). |
| 2 | Block bar shows status by colour only | **Fixed** | Done blocks have an ink check, rest blocks are dashed, the current block has an ink outline, and a WORK / REST / DONE legend sits below (37, all variants). |

### M2 majors

| # | Finding | Status | Notes |
|---|---|---|---|
| 1 | Rest can't pause | **Fixed** | A 56dp Pause circle, plus a paused state (35b). |
| 2 | Hold and interval primary | **Fixed** | Ink Pause / accent Resume at 64dp. Ghost "End hold" / "End round", and +15 s (36, 36b, 37). |
| 3 | Steppers fire on press; too small | **Fixed** | `Inputs.kt` checks `touchSlop`, repeats after 400ms and sets `LiveRegionMode.Polite`. Icons are vectors on 56dp discs. |
| 4 | History headline mislabelled | **Fixed** | LATEST 81.5 / BEST 84.5, an ellipse on the best row, an insight sentence and "View all" (49). |
| 5 | Insights don't interpret | **Fixed** | "so far this week, on pace with your weekly average"; 4W says "in 4 weeks"; 1Y says "this month". Residue on Today: minor 16. |
| 6 | 1Y unreadable | **Fixed** | 12 monthly bars, `DEC '26`, month initials on the calendar, "5 YOGA DAYS". The new "SO FAR" collision is **Major 2**. |
| 7 | Table headers break at 1.6× | **Fixed** | Marker column heads (42b-big). |
| 8 | Builder loses work | **Fixed** | `BackHandler` guards a dirty draft; Remove day and remove move show an undo toast. |
| 9 | Plans card contradictions | **Fixed** | "3×/WEEK", 6 of 18, not duplicated under YOUR PLANS (46). The Today-vs-Plans fixture mismatch remains (minor 22). |
| 10 | M1-A glyphs | **Partly** | See A. |
| 11 | M1-D Hindi | **Fixed** | See D. |
| 12 | M1-F naming | **Fixed** | See F. |

### Earlier minors still open

These are folded into the minor list below:
- M1: 3, 5, 6 (partly), 7 (punctuation), 10, 12 (29b), 15, 16, 17.
- M2: 1 (1.6× auto-scroll), 8, 9 (partly), 13 (partly), 14 (Add moves), 18, 20 (partly).

Fixed:
- M1: 1, 2, 4, 8, 9, 11, 13 and 14.
- M2: 2–7, 10–12, 15–17, 19, 21 and 22.

---

## Major

**1. At 1.6× the hero's angle label runs under the pause button.**

Screens: 16-detail-squat-big-text, 16b-detail-back-squat-added-big-text. At 1.0× the label already sits within about 8dp of the button.

"KNEE 58°" is cut at the "8°" by the 56dp pause disc in the tile's bottom-end corner. The angle annotation is the product's signature, it appears on all 151 detail pages, and B9.3 forbids clipped critical text at 1.6×. The candidate search added for M1-B avoids limbs and props, but not this button.

**Fix:**
- Pass the pause button's bounds, inflated by 8dp, into `PoseGlyph`'s obstacle list (for example an `avoid: List<Rect>` parameter), so the candidate search skips that spot.
- Alternatively, move the pause control to the top-end corner of the tile, where no annotation ever goes.
- Add a 1.6× hero case to `GlyphSheetTest`.

**2. The chart's "SO FAR" annotation is drawn on top of the neighbouring bar.**

Screens:
- 43b-progress-year-yoga and 43c-progress-year-volume, in light, dark and big-text, at 1.0×.
- 40-progress-e1rm-big-text and 41-progress-volume-minutes-big-text.

At 1Y, "SO FAR / 11,390" and "SO FAR / 44" start over the November bar, so ink digits sit on the solid Strength blue or the Yoga dot pattern. Ink on the blue fill is well under 4.5:1 for 12sp text (B9.5), and the pattern breaks the glyphs. At 4W and 1.6× the label overlaps the 7 Dec bar the same way.

**Fix:**
- End-align the label to the current bar's right edge, so it never extends left of that bar.
- Lift the label above `max(current, left neighbour)` plus 6dp.
- Give it a `surface` plate with a 2dp inset, the same as the glyph angle plates.
- When the label is wider than the column, use only the number ("44") and put "so far" in the axis tick ("DEC · SO FAR").

**3. Scrollable content stops under sticky bars. This is systemic, and has now been raised in three rounds.**

| Screen | Content under the bar | Bar |
|---|---|---|
| 03-first-run-basics (light, dark) | weekend S/S toggles | Next |
| 36-player-hold (light, dark, Hindi) | "Next pose" card, cut in half | bottom action bar |
| 37-player-interval-big-text | "Up next" | bottom action bar |
| 45-plan-builder (all) | "Add moves" pill, cut in half | Save plan |
| 34-player-strength-big-text | current set row 3 | Log set |
| 38-finish-summary-pr-big-text | the feel tiles | Save session |

Each is small. Together they mean the last actionable thing on a screen is routinely hidden at the default scale, and two of them were flagged before (M1 minor 3, M2 minors 1 and 14).

**Fix:**
- Add one kit helper, for example `Modifier.stickyBarPadding(barHeight)` or a `KtStickyScaffold` that measures its bar and adds `contentPadding(bottom = barHeight + 16.dp)` to the scrolling column.
- Use it on every screen with a sticky bar.
- In the player, also `bringIntoView` the next set row when the cursor moves, keeping it at least 16dp above the bar.
- Add a screenshot assertion that the last child's bottom edge is at or above the bar's top edge.

---

## Minor

1. **Warrior I / Chair pose (36, 50, 27, 12-big):** the overhead arm still grows out of the head circle's edge. Root it at the shoulder, offset ±0.06h from the neck (M1-A).
2. **Biceps curl (10b):** still a thin vertical "1" with a tiny dumbbell (M1 minor 16). Draw the legs apart (front view), or give the side view a hip and knee break.
3. **16 hero framing:** the figure still sits in the lower half, leaving about 40% of the tile empty above it (M1 minor 15). Fit to the key frame, or to the 80th-percentile bounds.
4. **04, 09 camera setup diagram:** the standing figure's leg is still Strength blue on a neutral diagram (M1 minor 17). Draw it in `ink`.
5. **26 plan weeks:** past weeks still have no done state, and "01/02/03" still touch the plumb rule (M1 minor 5).
6. **23 plans at 1.0×:** descriptions still end in "on th…" at 4 lines (M1 minor 6). Allow 5 lines, or shorten the copy.
7. **Cue punctuation (17b):** goblet squat mistakes have no full stops, but Warrior II mistakes do (M1 minor 7). Pick one rule.
8. **13-filters-big:** the "Full body" chip is still hard-cut by the sticky bar with no fade (M1 minor 10).
9. **29b:** only "Mirror preview" has a leading icon, so its text is out of line with the other rows (M1 minor 12). 47 was fixed this way; do the same here.
10. **Chip rows hard-clipped:** "Mobilit", "Barbell bent-over", "Mob" (39, 40, 43b, 45b). Add the Library's 24dp edge fade (M2 minor 8). In 43b-big the "All" chip is also cut at the start edge.
11. **40 e1rm chart:** only the first and last x labels show (M2 minor 9, partly). Label every week at 4W.
12. **44 session detail:** the header still isn't a plumb card, and a past session with sets can't be edited or deleted (M2 minor 13, partly).
13. **34b:** the light and dark shots look identical to 34. Only big-text shows the scrolled table (M2 minor 20, partly).
14. **38-hindi:** the finish sheet's plan line is still "BARBELL STARTER · DAY A" in English. 50-hindi already localises it, so reuse that string. The `BW`/`BB` kit codes in 11-hindi are also English; acceptable if intended as symbols.
15. **1.6× buttons (16b, 49, 50):** when the label wraps to 2 lines, the leading "+" or ▷ icon is left floating at the start. Centre the icon on the text block, or drop it when `largeText()` is true.
16. **48 Today, last session card:** still says "26 minutes of cardio this week", which isn't about the session (M2 minor 18). Use "Your longest jog so far" or "4 min longer than last time".
17. **10c-big:** "Downward-f / acing dog" breaks mid-word (B9.3). Use `Hyphens.Auto` or `LineBreak.Heading`.
18. **42-big:** the table header truncates to "ESTIMATE…". Use "EST." or "KG" at `largeText()`.
19. **39-big:** the calendar row labels lose their month ("23, 30, 7, 14"). Keep "NOV/DEC" on the first row and wherever the month changes.
20. **43b/43c at 1Y:** the section is still titled "WEEKLY VOLUME" over monthly bars. Use "MONTHLY VOLUME" at 1Y.
21. **38d-big:** the error toast wraps to 5 lines and covers the PR row. At `largeText()`, put "Try again" on its own line below the message, or show the toast above the sheet.
22. **Fixtures disagree:**
    - Today (05, 48b) says Bodyweight basics, week 3/8; Plans (46) says Morning strength, week 3/6.
    - 24 shows "0 of 24 sessions done" in week 3, while the week strip shows done days.
    - In 05 the done days show a bare check (no marker) while the Last session card is a placeholder.

    Make the shared fixture consistent, so screenshots can't hide real logic bugs.
23. **50 unfinished prompt:** the shot shows the prompt over a hold already at 0:18. Capture it over the new session at its start, and confirm in `PlayerRoute` that no timer runs while the prompt is open.
24. **Hindi number format:** the top line uses "3/8", but the plan cards use "3 / 6" (M1 minor 8 residue). Use one form.

## B10 instant-fail sweep

- No Material purple or teal, no Roboto, no photos or emoji, no confetti, streaks or guilt copy. Missed days are hairline dots.
- One accent per region: checked every screen in light and dark, and it holds. The player's ruler tick is ink now.
- No generic progress ring: the rest arc, plan arc and tick ruler are all used.
- No text under 12sp seen.
- Status by colour only: none found. The block bar, set rows and the week strip in 48b all use a shape as well.
- Reduced motion is honoured in code. The camera screen is next milestone; its explainer is honest ("The camera coach comes in a later update.", Start disabled), which is acceptable.

## To pass

Fix majors 1–3: obstacle-aware angle labels, collision-free "so far" labels, and one sticky-bar inset helper used everywhere. Then re-shoot 16-big, 36, 43b, 43c and 45. The minors can roll into the next milestone, but minors 1–3 (glyphs and hero framing) have now been open for three rounds.
