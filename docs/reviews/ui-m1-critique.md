# Kinetry M1: UI/UX critique

**Verdict: FAIL.** There are 4 blockers, 11 majors and 14 minors.

The token layer is right: the paper and graphite palette, Bricolage, Instrument and JetBrains Mono, the plumb card, the tick-ruler rest sheet and the week-strip plumb tick. Dark mode is solid. The pose glyphs are the brand and the only illustration system, and today too many of them don't read as the move. Three primary actions lead nowhere. Developer copy ships to users. The accent rule from B10 is broken on most screens.

Scope: all 103 screenshots in `screens/m1/` (light, dark, 1.6×, and Hindi for 4 screens), plus the code under `ui/**` and `res/values*/strings.xml`. Screenshot names drop the `.png`.

---

## Blockers

**1. Pose glyphs often don't read as the exercise.**
Screens: 11-library, 12-library-yoga, 14-library-filtered, 05-today, 06/07, 10-session, 19/22 detail, 23–27 plans, 02/08 quick start, 22/28 empty states.
- **Empty-state vignette.** The "resting" figure on 22-detail-history and 28-progress-empty is `Vignettes.rest = of("bridge")`, the glute-bridge archetype. With no arms and a flat torso, it reads as a lollipop and a tent.
- **Strength silhouettes are identical.** Bodyweight squat and barbell front squat draw the same figure. Barbell back squat and goblet squat draw the same figure, with the arms folded into a broken "N" and no bar or dumbbell.
- **Split squat, reverse lunge and the Day B card glyph** (05, 10, 14) draw the rear shin flat on the floor at 45% alpha, so they read as sitting on an invisible chair. Bulgarian split squat has no bench, step-up has no step, and incline push-up has no incline, so it reads as lying flat (10).
- **Yoga figures.**
  - Tree pose: the raised foot floats beside the standing leg instead of touching it (12, 19).
  - Warrior I and chair: the arm line passes straight through the head circle (12, 27).
  - Mountain pose side view reads as the digit "1".
  - Warrior II: the head is clipped by the top of the hero tile (22).
- **Collages.** Plan collages (23–27) overlap three figures into one tangle of strokes, and the Upper/Lower hero (25) has two ground lines of different lengths.
- **Cardio runner.** On 02 and 08 the torso and arms are a knot.

**Fix:**
- Add a `GlyphQA` screenshot sheet: every archetype at 72dp and at hero size, checked by eye. Every archetype must pass it before M2.
- Add a `props` layer to `GlyphArchetype`: barbell as a 3dp line plus two 6dp plates, dumbbell, bench and step boxes as 1.5dp `inkMuted` outlines. This makes back, front, goblet and bodyweight squat distinct.
- Draw a ground-contact knee for lunges (shin angle at least 20° off the floor, knee hovering about 8dp above it).
- Add a foot-contact constraint for tree pose, so the sole joint snaps to the standing leg's polyline.
- Route arms around the head: give overhead arms a shoulder joint offset of ±0.06h from the neck in side view.
- Write a real `savasana` archetype (supine, arms 20° from the torso, legs straight) and a `stand_bottle` archetype for rest day.
- Collage: lay out 3 figures at 60% with no overlap (x = 0, ⅓, ⅔ of the tile), or show one figure.
- Hero fit: add `padding = 24.dp` top and bottom so heads never clip.

**2. Primary actions are dead ends, and developer copy ships.**
Screens: 05→10, 16–22, 09.
- "Start session", the one accent CTA on Today, opens 10-session. That screen has no start control and ends in "Logging sets and the rest timer arrive in the next build."
- "Add to workout", the accent CTA on every exercise detail, opens "Workouts arrive with the training log".
- "Check form" opens "Camera coach arrives in the next build" (09).

"Next build" is engineering language. Users don't have builds.

**Fix:**
- Until M2, change Today's CTA to "See today's moves" in Outlined style. Remove "Add to workout" from the detail bar; make "Check form" Outlined and full width, or hide it.
- If a "soon" note must stay, word it as "Coming in the next update", with no promise of timing.
- Never put a primary accent fill on an action that can't complete.

**3. The licences screen dumps an internal markdown file and clips it off-screen.**
Screen: 32-licences-*.
- Users see "Update this file whenever a dependency is added." and "All allow use in a paid app."
- The headings stack four deep: "Open-source licences" › SOFTWARE AND MODELS › "Third-party licences and content sources" › "Software, models and fonts".
- The notice block uses `softWrap = false` (`SettingsScreens.kt:319`), so lines run off the right edge ("third-part", "(co"). Legal text is unreadable at every font scale.

**Fix:**
- Render a user-facing list: one 56dp row per component (name, licence, chevron) opening a full-screen reader.
- Strip the file's preamble at build time.
- Set `softWrap = true` on the reader's mono text (`annotation` style with letterSpacing 0, `bodyS` line height 20sp).

**4. Accent scarcity (B2) is broken, which is an instant fail under B10.**
- **Angle annotation on every hero.** The angle arc, the vertex ring (`c.accent`) and the `KNEE 80°` label (`accentInk`) are drawn on every hero glyph. They share the viewport with the accent "Add to workout" or "Get started" button (01, 16, 19, 22).
- **Camera diagram.** On 04-first-run-camera, the dashed distance line is accent, above the accent "Got it".
- **Plan status.** On 26-plan-detail-weeks, "THIS WEEK · 3 SESSIONS" is in `accentInk`, which uses the accent for status.

B2 allows the accent only for the CTA, the live rep bump, the PR stamp and the flagged camera joint.

**Fix:**
- In `PoseGlyph.drawAngle`, draw the arc and ring in `Kt.colors.ink` (1.5dp) and the label in `inkMuted` on a `surfaceSunk` plate. Keep accent for the camera's flagged joint only.
- Draw the 04 diagram line in `inkMuted`, dashed 4/4dp.
- Mark the current week with the plumb-line rule (3dp `ink`, inset 12dp) and an `ink` "THIS WEEK" annotation.

---

## Major

**5. At 1.6×, mono meta lines break inside tokens and leave orphans.**
Screens: 10-big ("REST 60 / S"), 23/24-big ("3×/ / WEEK ·"), 26-big ("THIS WEEK · 3 / SESSIONS"), 19/22-big ("HOLD 30 S · / EACH SIDE"), 05-big top line, 32 ("TAP TO / READ"). 10-light breaks "REST / 60 S" even at 1.0×.

**Fix:**
- Join each token's parts with U+00A0 ("60 S", "3×/WEEK"), and put a normal space plus "·" between tokens.
- Better: lay out tokens in a `FlowRow` with each token set to `softWrap = false`, so whole tokens wrap.

**6. Two-column cards don't restack at large text.**
- 23/24-plans-big: the collage keeps about 40% of the width, so the title wraps to 2–3 lines and the description is cut to "sessions at ho…".
- 08-today-lower-big: the form-check card squeezes its text into about 45% of the width ("VIDEO STAYS / ON THIS / PHONE"). The camera icon still takes a column.
- 16–22 big: the sticky bar buttons wrap to "Check / form" and "Add to / workout", the icon shrinks, and the bar grows to about 100dp.
- 29-settings-big: the plate segments wrap to "1.25 / kg".

**Fix:**
- When `largeText()` is true, stack the collage or glyph above the text at full width (aspect 16:9). Drop `maxLines` on plan descriptions, or allow 4 lines.
- Detail bar: stack the buttons, with the full-width 56dp primary on top and the Outlined button below.
- Plate increments: show the unit once in the row title ("Plate increment (kg)") and plain numbers in the segments.

**7. Bottom sheets were never tested at 1.6×.**
13-filters-big, 27-start-plan-sheet-big and 31-rest-sheet-big are pixel-identical to the light shots, although the content behind the sheet is scaled. The harness's `LocalDensity` override doesn't reach the sheet's window, so B9's 1.6× check is unverified for every sheet.

**Fix:** Set the font scale through the configuration (Robolectric `@Config(qualifiers = "+…")`, or `RuntimeEnvironment.setFontScale(1.6f)`), not a CompositionLocal. Then re-shoot all sheets.

**8. The detail screen's top bar has no surface.**
- Content scrolls under a transparent bar: the hero sits under it on 22, and on 22-big the "Warrior II" title is cut in half.
- After scrolling (17, 20), the bar shows only "YOGA · BEGINNER" and the exercise name is gone.

**Fix:**
- Give the bar a `Kt.colors.bg` background, plus a 1dp `hairline` bottom divider once `scrollState.value > 0`.
- Cross-fade the `title` into the bar (style `titleS`) once the H1 scrolls out of view.

**9. Hero composition: the figure is small and the angle label floats.**
- On 16 and 19, the figure fills about 35% of the 4:3 tile, with the top third empty.
- The label is clamped to the tile edge. On 22, `KNEE 100°` sits about 70dp from its vertex with nothing linking them. On 01 and 16, the label floats right of the torso.

**Fix:**
- Fit the figure to its bounds with 24dp padding and centre it vertically.
- Keep the label within 40dp of the vertex. When the label is pushed more than 24dp away, draw a 1dp `inkMuted` leader line to the vertex.

**10. Today repeats itself, and the hierarchy is wrong on rest days.**
- 05: the plan name appears 3 times (annotation, subtitle, plan card) and "Day B" twice. The annotation wraps to 2 lines.
- 06-rest-day:
  - The date of the next session appears twice (subtitle and card annotation).
  - The full accent "Start session" CTA still dominates, which contradicts "Recovery is part of the plan."
  - There is no rest vignette, which B6 and B8 require.

**Fix:**
- Top line: `WED 16 DEC · WEEK 3/8`. Drop the subtitle, and keep "Bodyweight Basics" only on the plan card.
- Rest day: show the standing-with-bottle vignette (120dp), one sentence, and a secondary Outlined "Train anyway". Fold "Next: Fri 18 Dec" into the plan card.

**11. Today is missing spec content.**
- There is no "Last session" card with an interpretive sentence (B8 Today item 7). That card is where the app's "interprets numbers" voice is meant to show.
- On the week strip, done days show a bare check instead of the discipline marker of what was done (B8 item 4).
- On 07-today-no-plan, the week strip is an empty card with about 60dp of dead space under the dates.

**Fix:**
- Add the last-session plumb card with its insight sentence.
- Done day: a filled discipline marker plus the check (B9.4).
- No-plan state: collapse the strip to a single row, and add a quiet "Pick a plan" text link.

**12. Library chip row hides Filters, and selected chips lose their colour.**
- 11-library at 1.0×: the row is cut off at "Mobility". Cardio and **Filters**, the only way into the filter sheet, are off-screen with no edge fade.
- A selected discipline chip fills with `ink` and repaints its marker in `bg`, so the discipline colour disappears.

**Fix:**
- Pin "Filters" (tune icon plus label, 48dp) at the trailing end, outside the scroll row. Add a 24dp `bg`-to-transparent fade on the scroll edge.
- Selected discipline chip: discipline `container` fill, `onContainer` text, marker in the `line` colour, plus a check (B9.4).

**13. Discipline markers appear without labels (B4: "always sit beside a text label").**
- Library tiles show a marker in a white badge on every card, and a Strength section repeats the same square on every tile (11, 12).
- Plan week rows read "20 MIN ■ DAY A" (25, 26).
- Session rows repeat the marker on all 5 exercises (10).

**Fix:**
- Drop the marker wherever the section or screen already names the discipline.
- Elsewhere, pair the marker with its label in the meta line (`■ STRENGTH · DB · LEGS`).

**14. Plans: confusing copy, missing status, and conflicting content.**
- 23: "No plan yet. Plans pace your weeks for you." sits above a full list of 16 plans, so it reads like an empty state that failed.
- 24: the active plan card has no action, and the same plan isn't marked in ALL PLANS.
- 26: past weeks show no completion state, and every session is titled "Full body".
- 25: Upper/Lower Week 1's first session is "Full body" with meta "UPPER 1", so the content contradicts itself.
- 26 bar: "Stop plan" is a ghost button in the thumb zone beside an Outlined "Change days", so a destructive action gets as much weight as a safe one.

**Fix:**
- Replace the line with "Pick one to pace your weeks."
- Active card: a "Continue" pill, and an "Active" annotation on the matching list card.
- Past weeks: a check plus "3 of 3 done". Session titles come from the day name ("Upper A").
- Move "Stop plan" into the overflow menu, behind a confirm dialog.

**15. Copy and translation.**
- **Hindi.**
  - Plan and day names stay English inside Hindi lines ("BODYWEIGHT BASICS का हफ़्ता 3" wraps to leave a lone "3"; "DAY B"; "Bodyweight Basics · Day B").
  - The annotation's +0.06em letter-spacing is applied to Devanagari (05-hindi, 29-hindi), which pulls conjuncts apart.
  - "विधा" (detail fact) is literary; prefer "प्रकार".
  - "अभ्यास" for Training means "practice"; prefer "ट्रेनिंग".
  - The plate unit stays "kg" while the units toggle says "कि.ग्रा.".
- **English.**
  - Title Case leaks in: "Beginner Yoga: 4 Weeks", "Tree Pose".
  - Punctuation is inconsistent: squat cues have no full stops, tree cues do.
  - The Progress intro is jargon: "estimated strength and minutes per discipline".

**Fix:**
- Set letterSpacing 0 for non-Latin scripts in `annotation`.
- Localise plan and day names, or keep them out of mono lines.
- Use sentence case throughout and pick one punctuation rule for cues.
- Progress intro: "Your progress, compared only with your own past."

---

## Minor

16. **Tabs (16–22)** are a stock M3 `TabRow` with a sliding underline. The spec asks for segmented tabs; build `KtSegmented` with an ink fill and 12dp corners, as Settings already uses.
17. **Detail meta (16, 19)** says "BEGINNER" 2–3 times: top bar, meta line and level. Keep the top bar as the discipline only.
18. **18/21 cues.**
    - The cue cards' rule is a 24dp stub, not the full-height plumb rule.
    - "CAMERA CHECKS THIS" repeats under every card in a section headed "What the camera checks". Drop the per-card label.
    - At 1.6× the section hairline floats misaligned beside the wrapped header. Use `Alignment.Bottom` on the header row.
19. **30-settings-about.**
    - "Arrives with the workout log" repeats 3 times. Use one note under the section header instead.
    - "Delete all data" looks the same as "Export". Give it the `error` colour with the Info icon when it is enabled.
    - The version reads "0.1.0-debug".
20. **Screenshot coverage.** The Camera, Appearance, Reduce motion and Language sections exist in code (`SettingsScreens.kt:165, 185`) but no screenshot shows them, so they are unreviewed. Add 29b and 29c.
21. **Today gear icon (05).** It is the filled Material Settings icon, heavier than the outlined 1.75dp nav icons. Draw an outlined gear in `KtIcons`.
22. **First-run tiles (02, 08).**
    - The Strength tile draws its glyph in an inset sunk plate, while the other three run their pattern full-bleed. Make all four the same.
    - The patterns (stripes, dots) run through the figures. Fade the pattern to 0 inside an 8dp halo around the figure, or put the pattern on the tile border only.
23. **Week toggles (03, 27).** They are split into Weekdays (5) and Weekend (2) rows. On 03 the weekend toggles are clipped under the sticky Next button with no fade.
    - Use one row of 7 circles at 44dp each, sized to the minimum 48dp target with 4dp gaps, or keep two rows but add bottom padding equal to the bar height plus 16dp.
    - At 1.6×, wrap the row with `FlowRow`.
24. **Rest sheet ruler (31).** The "5:00" label sits closer to "4:00" than the other gaps, so the scale looks uneven. Fix the label positions. Add "s" to the −15/+15 labels, or give them content descriptions "Minus 15 seconds" and "Plus 15 seconds".
25. **Library header (14).** It still reads "151 EXERCISES" when the filtered results are 5. Show the result count when a filter is active.
26. **15 no-results.** The shrug vignette's pelvis bar reads as a table. "Clear filters" leaves the search text in place; label it "Clear search and filters".
27. **01 welcome.**
    - The top annotation wraps, leaving "CARDIO" alone on the second line.
    - About 45% of the screen is empty between the copy and the CTA.
    - "SAY KIN-EH-TREE · KINETIC + GEOMETRY" reads like an internal note.
    - Fix: put the glyph at 4:3 full width, centred vertically, with the app icon mark above the wordmark.
28. **Motion code.**
    - `animateColorAsState` on chips, segments and buttons (`Controls.kt:85,195`, `Kit.kt:239`) uses the default spring, not `Kt.calmSpec()`, and ignores reduced motion.
    - The plan accordion's `expandVertically` ignores reduced motion (`PlansScreens.kt:333`).
    - `systemReducesMotion()` is computed once with `remember` and never observes changes to the setting.
29. **The bottom-nav label** uses a custom 13sp style with auto-size down to 12sp (`Surfaces.kt:194`) rather than a B3 token. Use `label` (15sp) and let it wrap to 2 lines (B9.3).

---

## TalkBack and code notes

These are positives, plus the gaps above.
- Tiles and rows use `clearAndSetSemantics` with a full description. Accordion headers carry an expanded or collapsed `stateDescription`. Glyphs have a role and a description. Icon buttons have descriptions. There is a focus ring.
- `PlumbCard`'s 12dp rule is clipped by the 20dp corner at the top and bottom, so it reads as a left border. Inset the line 16dp from the top and bottom.
- The day toggles show T/T and S/S. Check that each one's description is the full day name; the plan sheet does this at `PlansScreens.kt:401`, but verify the first-run toggles too.
- There is no `heading()` on the Today headline or the Plans and Library titles.

## Distinctiveness

The system has a voice: warm paper, mono annotations, rulers and plumb ticks. Next to Nike Training Club, Strong or Down Dog on Play, the palette and type would stand out. The illustrations wouldn't yet. Half the figures look like debug skeletons: identical squats, floating feet, chair-sitting lunges, tangled collages. The hero moments (detail hero, plan hero, Today card) are small figures in big grids. Fix the glyphs and the app becomes memorable; leave them and it looks unfinished rather than distinctive.

## Top 3 changes to raise the bar

1. **Make the glyphs worthy of being the brand.**
   - Run a per-archetype QA sheet.
   - Add props (bar, dumbbell, bench, step).
   - Enforce contact constraints for feet, knees and hands, and route arms around the head.
   - Write real savasana and rest vignettes.
   - Use collages with no overlap.
   - Fill the hero tile, and annotate one angle in ink with a leader line.
2. **Give every screen one honest primary action and a real interpretive voice.**
   - No accent fill on dead ends, and no "next build" copy.
   - Add Today's last-session insight card.
   - Make the rest day calm.
   - Reserve the accent strictly for the CTA, rep bump, PR and flagged joint, so that when it appears it means something.
3. **Make 1.6× and Hindi first-class, not tolerated.**
   - Keep mono tokens unbreakable.
   - Stack two-column cards at `largeText()`.
   - Fix the sheet font-scale harness and re-shoot.
   - Use no letter-spacing on Devanagari and localise all strings.
   - Rebuild the licences screen as user-facing rows.
