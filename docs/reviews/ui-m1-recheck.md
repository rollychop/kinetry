# Kinetry M1: UI/UX re-check (wip/ui @ 01ce79d)

**Verdict: FAIL.** There are 0 blockers, 6 majors and 17 minors.

Scope: all 133 screenshots in `screens/m1b/` (light, dark, 1.6× and Hindi), the code under `ui/**`, and `docs/design.md` sections B9 and B10. Screenshot names below drop the `.png`.

This build is a big step up. All four earlier blockers are gone:
- No primary action is a dead end now.
- The licences screen is user-facing.
- The accent is scarce.
- Most glyphs read as their exercise.

The token voice holds in both themes. Dark mode contrast is good everywhere I sampled; the done-day check on the week strip measures about 8:1. What is left is a handful of glyphs, one drawing-order bug, one hidden selected state, Hindi content, licence notices and one confusing "next session" concept.

---

## Earlier findings: status

| # | Finding | Status | Notes |
|---|---|---|---|
| 1 | Pose glyphs don't read | **Partly** | Squats now differ (props for bar, plate and dumbbell). Benches, step boxes and the incline bench are drawn. The tree foot touches the standing leg. Mountain pose is drawn front-on. Savasana and stand-with-bottle vignettes are real. Plan collages are 3 separate tiles. A few glyphs still fail; see Major A. Downgraded from blocker. |
| 2 | Dead ends and developer copy | **Fixed** | "Open today's session" leads to a real overview. "Add to next session" changes to "In your next session" (16b). The camera setup ends in a disabled, calm note. The copy still needs a polish; see minor 1. |
| 3 | Licences dump | **Partly** | The screen now has rows and a wrapped reader (32, 32b, 32c). The software components still have no readable notice; see Major E. |
| 4 | Accent scarcity | **Fixed** | The angle arc, ring and label are ink (16, 19). The 04 dashed line is muted. "THIS WEEK" uses an ink plumb rule (26). One small leftover: minor 9. |
| 5 | Mono tokens break at 1.6× | **Fixed** | Tokens now wrap whole (10-big, 23-big, 26-big, 19-big). |
| 6 | Two-column cards at large text | **Fixed** | Lists at 1.6× (11-big, 14-big). Stacked plan cards (23-big). One full-width detail button. "Plate increment (kg)". The form-check card stacks (08-big). |
| 7 | Sheets not tested at 1.6× | **Fixed** | 13, 27 and 31 big now scale. |
| 8 | Detail top bar has no surface | **Fixed** | The title fades into the bar with a hairline (17, 17b, 20). |
| 9 | Hero composition | **Partly** | The label sits within 40dp of the vertex and a leader line is coded. Two problems remain: the label plate is drawn over the figure (Major B), and the squat hero still leaves the top third empty at the bottom frame (minor 15). |
| 10 | Today repetition and rest day | **Fixed** | The top line reads "WED 16 DEC · WEEK 3/8". The plan name appears once. The rest day has the bottle vignette, an Outlined "Try a short mobility flow" and a text-style "Train anyway", with the next session folded into the card. |
| 11 | Today missing content | **Partly** | The last-session card is present (an honest placeholder). The no-plan strip collapses and has "Pick a plan". Done days still show only a check; see minor 4. |
| 12 | Library chips | **Partly** | Filters is pinned with an edge fade. The selected chip has a container fill and a check. The selected chip can now be hidden under the fade; see Major C. |
| 13 | Markers without labels | **Fixed** | — |
| 14 | Plans copy and status | **Mostly fixed** | New intro line. "Continue" on the active plan and an ACTIVE tag on its list card. Upper/Lower now starts with "Upper body · UPPER 1". "Stop plan" is in the overflow menu. Past weeks still have no done state; see minor 5. |
| 15 | Copy and translation | **Partly** | Fixed: letter-spacing is 0 on Devanagari, the units match, day names are localised and the Progress intro is rewritten. Still open: plan and exercise content is English in Hindi (Major D); Title Case and mixed cue punctuation (minor 7); Devanagari word gaps (minor 8). |
| 16 | Segmented tabs | **Fixed** | — |
| 17 | Detail meta repeats BEGINNER | **Fixed** | — |
| 18 | Cue cards | **Fixed** | — |
| 19 | About section | **Fixed** | — |
| 20 | Settings coverage | **Fixed** | 29b and 29c added. |
| 21 | Gear icon | **Fixed** | — |
| 22 | First-run tiles | **Fixed** | — |
| 23 | Week toggles | **Not fixed** | Minor 3. |
| 24 | Rest ruler | **Fixed** | — |
| 25 | Library result count | **Fixed** | — |
| 26 | No-results state | **Fixed** | — |
| 27 | Welcome screen | **Fixed** | — |
| 28 | Motion code | **Fixed** | `calmSpec` is used everywhere, the accordion honours reduced motion, and the setting is observed live. |
| 29 | Nav label | **Fixed** | — |

---

## Major (remaining)

**A. A few glyphs still don't read as their move.**

Screens: 11-library, 14-library-filtered, 12-library-yoga, 12-big, 27-start-plan-sheet, 10b-session-upper, 25-plan-detail.

The problems:
- **Goblet squat:** the arms still form a broken "N" spike above the dumbbell.
- **Barbell bent-over row:** the plate sits on the chest with a blue arm triangle above it, so it reads as holding something at the chest, not rowing a hanging bar.
- **Chair pose and Warrior I:** the raised arm line starts inside the head circle (12-big, 27 collage).

**Fix:**
- **Goblet squat:** draw the forearms vertical from elbow to dumbbell. The elbows sit inside the knees and the hands meet at the dumbbell.
- **Bent-over row:** draw the arms straight down from the shoulders, with the bar and plates below the shoulder line at about knee height.
- **Chair pose and Warrior I:** offset the overhead-arm root by ±0.06h from the neck, as already done for tree pose.
- Add all three to `GlyphSheetTest` and check them by eye at 72dp and at hero size.

**B. The angle label plate is drawn on top of the figure.**

Screens:
- 16b-detail-back-squat-added-big-text: the head circle is cut to a "C".
- 16-detail-squat and 01-welcome: the plate covers the hand.

Cause: in `PoseGlyph.drawAngle` the label is placed only along the bisector, then clamped. Nothing checks it against the limbs.

**Fix:** try candidate positions in order:
1. the bisector;
2. the bisector ±45°;
3. below the vertex;
4. beside the ground line.

Keep the first one whose plate rectangle, inflated by 4dp, misses every limb segment, the head circle and any prop. Draw the leader line whenever the chosen spot is more than 24dp from the bisector spot.

**C. The selected discipline chip can be scrolled out of sight.**

Screens: 12-library-yoga (light, dark), 12-big.

With Yoga selected, the chip sits under the edge fade beside Filters. It shows only "✓ ●" with no label, so the current filter is shown by colour and shape alone (B9.4).

**Fix:**
- On selection, and on entry, call `listState.animateScrollToItem(index)` on the chip row so the selected chip is fully visible.
- Alternatively, move the selected chip to the front of the row.

**D. Hindi mode shows English for the core content.**

Screens: 16-detail-squat-hindi, 23-plans-hindi, 26-plan-detail-weeks-hindi, 05-today-hindi, 11-library-hindi.

Exercise names, How steps, plan names, plan descriptions and "How it progresses" are all English under Hindi chrome. The step text includes safety wording such as "or as low as feels comfortable".

**Fix:** add `values-hi` content for:
- exercise steps, cues and mistakes;
- plan names, descriptions and progression text.

If full translation is scheduled for a later milestone, show a one-line Hindi note on the detail and plan screens until it lands: "यह जानकारी अभी अंग्रेज़ी में है।" Translate the safety note first.

**E. Licence notices for the software components are not readable in the app.**

Screens: 32-licences, 32b-licences-software.

Only the 3 font rows open a reader. The MediaPipe, Pose Landmarker model, CameraX, Compose, AndroidX, Room, DataStore and Kotlin rows can't be tapped (`LicenceRow(comp, onClick = null)`).

The page then:
- points to "apache.org/licenses/LICENSE-2.0", in an app with no internet permission;
- paraphrases the BSD 3-Clause licence instead of reproducing its notice.

Apache 2.0 §4(a) and BSD-3 require the licence text or notice to ship with the app.

**Fix:**
- Bundle the full Apache 2.0 text and each BSD component's copyright notice and conditions as raw resources.
- Make every software row open `LicenceReaderScreen` with the right text.
- Drop the URL-only note.

**F. "Your next session" competes with today's session.**

Screens: 08b-today-next-session (light, dark, big), and the primary CTA on every detail screen (16–22).

Today shows "SESSION 2 OF 3 · 6 EXERCISES · Open today's session" and, below it, a separate "Your next session · 3 EXERCISES" list. It is unclear whether the added moves join today's session, Friday's session, or a standalone list. That makes the primary action on 151 detail pages ambiguous.

**Fix:** name the target concretely and show it in one place:
1. Rename the CTA "Add to today's session" (or "Add to Fri 18 Dec" when today is a rest day).
2. Show the added moves inside the session overview (10) under an "ADDED BY YOU" header.
3. On Today, fold them into the session card's meta ("6 + 3 EXERCISES") instead of a second card.

If the list is really meant to be standalone, call it "Your own list" and don't use the word "session".

---

## Minor

1. **09-camera-setup:** "Camera coach is being finished." reads like a build note. Use "The camera coach comes in a later update." and keep the button disabled.
2. **10, 10b:** the accent "Begin with Bodyweight squat" only opens the move's How page. Label it "Open Bodyweight squat" until the player exists.
3. **03-first-run-basics (light, dark):** the weekend S/S toggles are still clipped under the sticky Next button at 1.0×.
   - Add bottom content padding equal to the bar height plus 16dp, or use one row of 7.
4. **Week strip (05, 06):** done days show a bare check. B8.4 and B9.4 ask for the filled discipline marker plus the check.
5. **26-plan-detail-weeks:**
   - Past weeks read "PAST WEEK · 3 SESSIONS" with no done state. Show a check and "3 of 3 done".
   - The session numbers "01/02/03" touch the plumb rule. Add a 12dp inset.
6. **23-plans at 1.0×:** descriptions are cut to "Alternate …". Allow 4 lines.
7. **English copy.**
   - Title Case remains in "Mountain Pose", "Tree Pose", "Chair Pose", "Downward-Facing Dog" and "Beginner Yoga: 4 Weeks" (12, 19, 27, 08b). Use sentence case.
   - Squat cues and goblet mistakes have no full stops, but tree and Warrior II cues and mistakes do. Pick one rule.
8. **Devanagari annotations (05, 11, 16, 26 hindi).**
   - Word gaps are wide ("किस  पर  असर", "इस  हफ़्ते  का  सेशन") because the mono space glyph is used. Use the Devanagari face for the whole run, including spaces.
   - "3/8" on the top line but "3 / 8" on the plan card. Make them the same.
   - "पैर· कैमरा" has uneven dot spacing.
9. **31-rest-sheet:** the ruler's position tick is accent-coloured. B2 doesn't list it as an accent use. Draw it in `ink` (3dp).
   - At 1.6× (31-big) the "1:00 … 5:00" labels crowd the sheet edge. Show every second label when `largeText()` is true.
10. **13-filters-big:** the "Full body" chip is cut by the sticky bar with no fade. Add a 24dp `surface` fade above the bar.
11. **11-library-big:** the search placeholder is cut to "Search moves, muscle…". Use the shorter "Search" when `largeText()` is true.
12. **29b-settings-camera-appearance:** only "Mirror preview" has a leading icon, so its text is out of line with "Show skeleton" and "Keep screen on". Drop the icon, or give every row the same icon slot.
13. **32c-licence-reader-big:** the "SIL OPEN FONT LICENSE 1.1" annotation in the top bar wraps to 2 lines against the title. Drop the annotation from the bar at 1.6×; the body already says it.
14. **22-detail-history, 28-progress-empty:** "Log this once to see your trend." invites an action that isn't possible in M1. Use "Your history will show here." until logging ships.
15. **16-detail-squat hero:** at the bottom frame the figure fills the lower half, leaving about 35% of the tile empty above it, because the fit uses the whole loop's bounds. Fit to the 80th-percentile bounds of the loop, or centre on the key frame.
16. **10b-session-upper:** "Dumbbell biceps curl" is a thin vertical "1" with a tiny dumbbell. Show the legs apart (front view) or give the side view a hip and knee break.
17. **04, 09 setup diagram:** the standing figure's leg is in the Strength blue, which puts a discipline colour on a neutral diagram. Draw the whole figure in `ink`.

## B10 instant-fail sweep

- No Material purple or teal, no Roboto, no photos or emoji.
- No two accents in one region. Checked 01–33 in light and dark: each screen has one accent CTA or none.
- No progress ring, no guilt copy, and reduced motion is honoured in code.
- No text under 12sp seen.
- Status by colour only: one case, the hidden selected chip (Major C).
